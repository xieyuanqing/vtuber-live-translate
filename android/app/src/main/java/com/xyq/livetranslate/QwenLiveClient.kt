package com.xyq.livetranslate

import android.util.Base64
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** 千问实时翻译。连接、收包、发送、轮换全部串行，采集线程只写有界队列。 */
class QwenLiveClient(
    private val endpoint: String,
    private val apiKey: String,
    targetLang: String,
    private val listener: LiveTranslationClient.Listener,
    phrases: Map<String, String> = emptyMap(),
    private val setupJson: String = buildSetupJson(targetLang, phrases),
) : LiveTranslationClient {
    companion object {
        const val MODEL = "qwen3.8-livetranslate-flash-realtime"
        const val ROTATE_AFTER_MS = 120_000L
        private const val MAX_QUEUE = 200
        private const val MAX_BUFFERED_BYTES = 512 * 1024L

        /** 与浏览器扩展一致，仅接受北京或新加坡的完整百炼业务空间域名。 */
        fun buildWebSocketUrl(workspaceHost: String): String {
            val host = workspaceHost.trim().lowercase(java.util.Locale.ROOT)
            require(Regex("[a-z0-9-]+\\.(cn-beijing|ap-southeast-1)\\.maas\\.aliyuncs\\.com").matches(host)) {
                "请填写百炼完整业务空间域名，如 xxx.cn-beijing.maas.aliyuncs.com"
            }
            return "wss://$host/api-ws/v1/realtime?model=$MODEL"
        }

        fun buildSetupJson(targetLang: String, phrases: Map<String, String> = emptyMap()): String {
            require(targetLang != "zh-Hant") { "千问暂不支持繁体中文目标，请选择简体中文" }
            val language = if (targetLang == "zh-Hans") "zh" else targetLang
            val translation = JSONObject().put("language", language)
            if (phrases.isNotEmpty()) {
                translation.put("corpus", JSONObject().put("phrases", JSONObject(phrases)))
            }
            return JSONObject().put("type", "session.update").put("session", JSONObject()
                .put("output_modalities", JSONArray().put("text"))
                .put("translation", translation)).toString()
        }

        /** 复用实际客户端握手，收到 session.updated 才算通过；不采集或发送音频。 */
        fun probeLive(workspaceHost: String, apiKey: String, timeoutMs: Long = 10_000): String {
            require(apiKey.isNotBlank()) { "未填写千问 API Key" }
            val url = buildWebSocketUrl(workspaceHost)
            val latch = CountDownLatch(1)
            val success = AtomicBoolean(false)
            val failure = AtomicReference("千问连接超时，未收到 session.updated")
            val client = QwenLiveClient(url, apiKey, "zh",
                object : LiveTranslationClient.Listener {
                    override fun onState(state: String) {
                        if (state == "ready") { success.set(true); latch.countDown() }
                        if (state.startsWith("error:")) {
                            failure.set(state.removePrefix("error:"))
                            latch.countDown()
                        }
                    }
                    override fun onInputText(text: String) = Unit
                    override fun onOutputText(text: String) = Unit
                })
            try {
                client.start()
                check(latch.await(timeoutMs, TimeUnit.MILLISECONDS) && success.get()) { failure.get() }
                return "千问连接通过（未测试音频翻译）"
            } finally { client.stop() }
        }
    }

    private val http = OkHttpClient.Builder().pingInterval(15, TimeUnit.SECONDS)
        .connectTimeout(12, TimeUnit.SECONDS).build()
    private val scheduler = Executors.newSingleThreadScheduledExecutor()
    private val running = AtomicBoolean(false)
    private val queue = ArrayDeque<ByteArray>()
    private val sentRing = ArrayDeque<ByteArray>()
    private val events = LinkedHashSet<String>()
    private val completed = LinkedHashSet<String>()
    private val completedInputs = LinkedHashSet<String>()
    private val outputs = HashMap<String, StringBuilder>()
    private val inputs = HashMap<String, StringBuilder>()
    private var ws: WebSocket? = null
    private var ready = false
    private var finishing = false
    private var generation = 0
    private var retryMs = 1000L
    private var lastError = ""
    private var lifecycleTask: ScheduledFuture<*>? = null
    private var drainTask: ScheduledFuture<*>? = null

    override fun start() {
        if (!running.compareAndSet(false, true)) return
        dispatch {
            connect()
            drainTask = scheduler.scheduleWithFixedDelay({ drain() }, 0, 100, TimeUnit.MILLISECONDS)
        }
    }

    override fun feedChunk(chunk: ByteArray) {
        synchronized(queue) {
            if (!running.get()) return
            if (queue.size >= MAX_QUEUE) queue.removeFirst()
            queue.addLast(chunk)
        }
    }

    override fun stop() {
        if (!running.compareAndSet(true, false)) return
        scheduler.execute {
            generation++
            ready = false
            lifecycleTask?.cancel(false)
            drainTask?.cancel(false)
            synchronized(queue) { queue.clear() }
            val old = ws
            ws = null
            old?.send("{\"type\":\"session.finish\"}")
            old?.close(1000, "stop")
            // 停止后的旧回调不再修改界面；释放仍未完成关闭握手的 socket。
            scheduler.schedule({
                old?.cancel()
                http.connectionPool.evictAll()
                http.dispatcher.executorService.shutdown()
            }, 3, TimeUnit.SECONDS)
            scheduler.shutdown()
            listener.onState("stopped")
        }
    }

    private fun dispatch(block: () -> Unit) {
        if (!running.get()) return
        runCatching { scheduler.execute { if (running.get()) block() } }
    }

    private fun connect() {
        if (!running.get()) return
        lifecycleTask?.cancel(false)
        ready = false
        finishing = false
        val gen = ++generation
        ws?.cancel()
        events.clear(); completed.clear(); completedInputs.clear(); outputs.clear(); inputs.clear(); sentRing.clear()
        lastError = ""
        listener.onState(if (gen == 1) "connecting" else "reconnecting")
        val request = runCatching {
            require(apiKey.isNotBlank()) { "未填写千问 API Key" }
            Request.Builder().url(endpoint).header("Authorization", "Bearer $apiKey").build()
        }.getOrElse {
            listener.onState("error:千问连接配置无效")
            return
        }
        ws = http.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) = dispatch {
                if (gen == generation) webSocket.send(setupJson)
            }
            override fun onMessage(webSocket: WebSocket, text: String) = dispatch {
                if (gen == generation) handle(text)
            }
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) = onMessage(webSocket, bytes.utf8())
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                runCatching { webSocket.close(1000, null) }
                dispatch { if (gen == generation) disconnected(code, reason) }
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = dispatch {
                if (gen != generation) return@dispatch
                val code = response?.code
                listener.onState("error:千问连接失败" + (code?.let { "（HTTP $it）" } ?: "，请检查网络"))
                if (code == 401 || code == 403 || code == 400 || code == 404) {
                    generation++
                    ready = false
                    lifecycleTask?.cancel(false)
                    drainTask?.cancel(false)
                } else reconnect(overlap = true)
            }
        })
        lifecycleTask = scheduler.schedule({
            if (gen == generation && running.get() && !ready) {
                listener.onState("error:千问握手超时，正在重连")
                reconnect(overlap = true)
            }
        }, 12, TimeUnit.SECONDS)
    }

    private fun disconnected(code: Int, reason: String) {
        if (finishing) { listener.onOutputComplete(); connect(); return }
        if (!ready) {
            val safeReason = AiTextClient.sanitizeError(reason.replace(apiKey, "***"))
            val suffix = if (safeReason.isNotBlank()) "：$safeReason" else ""
            listener.onState("error:千问连接已关闭（code=$code）$suffix")
        }
        val repeat = code == 1007 && "$reason $lastError".contains("repeat", ignoreCase = true)
        if (repeat) {
            synchronized(queue) { queue.clear() }
            sentRing.clear()
            listener.onState("error:千问在重复语音处中断，已跳过故障段并重连")
        }
        reconnect(overlap = !repeat)
    }

    private fun reconnect(overlap: Boolean) {
        if (!running.get()) return
        generation++ // 在等待退避前就作废旧 socket，防止重复回调或迟到译文。
        ready = false
        finishing = false
        lifecycleTask?.cancel(false)
        ws?.cancel()
        ws = null
        listener.onOutputComplete()
        synchronized(queue) {
            if (overlap) sentRing.reversed().forEach { queue.addFirst(it) }
            while (queue.size > MAX_QUEUE) queue.removeFirst()
        }
        sentRing.clear()
        val delay = retryMs
        retryMs = (retryMs * 2).coerceAtMost(15_000)
        lifecycleTask = scheduler.schedule({ connect() }, delay, TimeUnit.MILLISECONDS)
    }

    private fun rotate() {
        if (!running.get() || !ready || finishing) return
        ready = false
        finishing = true
        listener.onState("rotating")
        if (ws?.send("{\"type\":\"session.finish\"}") != true) { listener.onOutputComplete(); connect(); return }
        // 仍接收这一代的尾部译文；收到 finished、关闭或三秒到期后才换连接。
        val gen = generation
        lifecycleTask = scheduler.schedule({
            if (running.get() && generation == gen) { listener.onOutputComplete(); connect() }
        }, 3, TimeUnit.SECONDS)
    }

    private fun remember(set: LinkedHashSet<String>, id: String, limit: Int): Boolean {
        if (id.isEmpty()) return true
        if (!set.add(id)) return false
        if (set.size > limit) set.remove(set.first())
        return true
    }

    private fun handle(text: String) {
        val event = runCatching { JSONObject(text) }.getOrNull() ?: return
        if (!remember(events, event.optString("event_id"), 1000)) return
        val item = event.optString("item_id").ifBlank { "current" } + ":" + event.optInt("content_index", 0)
        val output = listOf(event.optString("response_id"), event.optString("item_id"),
            event.optInt("output_index", 0), event.optInt("content_index", 0)).joinToString(":")
        val identifiableOutput = event.optString("response_id").isNotEmpty() || event.optString("item_id").isNotEmpty()
        when (event.optString("type")) {
            "session.updated" -> {
                if (ready || finishing) return
                ready = true
                retryMs = 1000
                lifecycleTask?.cancel(false)
                lifecycleTask = scheduler.schedule({ rotate() }, ROTATE_AFTER_MS, TimeUnit.MILLISECONDS)
                listener.onState("ready")
                drain()
            }
            "conversation.item.input_audio_transcription.delta" -> {
                if (completedInputs.contains(item)) return
                val delta = event.optString("delta")
                inputs.getOrPut(item) { StringBuilder() }.append(delta)
                if (delta.isNotEmpty()) listener.onInputText(delta)
            }
            "conversation.item.input_audio_transcription.completed" -> {
                if (event.optString("item_id").isNotEmpty() && !remember(completedInputs, item, 200)) return
                val sent = inputs.remove(item)?.toString().orEmpty()
                val full = event.optString("transcript").ifBlank { event.optString("text") }
                val suffix = if (full.startsWith(sent)) full.drop(sent.length) else ""
                if (suffix.isNotEmpty()) listener.onInputText(suffix)
            }
            "response.text.delta" -> {
                if (completed.contains(output)) return
                val delta = event.optString("delta")
                outputs.getOrPut(output) { StringBuilder() }.append(delta)
                if (delta.isNotEmpty()) listener.onOutputText(delta)
            }
            "response.text.done" -> {
                if (identifiableOutput && !remember(completed, output, 200)) return
                val sent = outputs.remove(output)?.toString().orEmpty()
                val full = event.optString("text")
                val suffix = if (full.startsWith(sent)) full.drop(sent.length) else ""
                if (suffix.isNotEmpty()) listener.onOutputText(suffix)
                listener.onOutputComplete()
            }
            "session.finished" -> { listener.onOutputComplete(); connect() }
            "error" -> {
                lastError = event.optJSONObject("error")?.optString("message").orEmpty()
                val safe = AiTextClient.sanitizeError(lastError.replace(apiKey, "***")).take(160)
                listener.onState("error:千问：$safe")
            }
        }
    }

    private fun drain() {
        if (!running.get() || !ready) return
        val socket = ws ?: return
        while (socket.queueSize() <= MAX_BUFFERED_BYTES) {
            val chunk = synchronized(queue) { if (queue.isEmpty()) null else queue.removeFirst() } ?: break
            val message = JSONObject().put("type", "input_audio_buffer.append")
                .put("audio", Base64.encodeToString(chunk, Base64.NO_WRAP)).toString()
            if (!socket.send(message)) {
                synchronized(queue) {
                    if (queue.size < MAX_QUEUE) queue.addFirst(chunk)
                }
                reconnect(overlap = true)
                break
            }
            sentRing.addLast(chunk)
            if (sentRing.size > 10) sentRing.removeFirst()
            StatusBus.chunksSent.incrementAndGet()
        }
    }
}
