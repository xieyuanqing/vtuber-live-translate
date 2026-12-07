package com.xyq.livetranslate

import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class QwenLiveClientTest {
    private lateinit var server: MockWebServer
    private var client: QwenLiveClient? = null
    private val states = LinkedBlockingQueue<String>()
    private val outputs = LinkedBlockingQueue<String>()
    private val inputs = LinkedBlockingQueue<String>()
    private val completes = LinkedBlockingQueue<Boolean>()
    private val sockets = LinkedBlockingQueue<WebSocket>()
    private val requests = LinkedBlockingQueue<JSONObject>()

    @Before fun setup() { server = MockWebServer(); server.start() }
    @After fun cleanup() { client?.stop(); runCatching { server.shutdown() } }

    private fun enqueueSocket() {
        server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) { sockets.add(webSocket) }
            override fun onMessage(webSocket: WebSocket, text: String) { requests.add(JSONObject(text)) }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(code, null) }
        }))
    }

    private fun start(phrases: Map<String, String> = emptyMap()): WebSocket {
        enqueueSocket()
        client = QwenLiveClient(server.url("/api-ws/v1/realtime?model=${QwenLiveClient.MODEL}").toString(),
            "test-private-key", "zh-Hans", object : LiveTranslationClient.Listener {
                override fun onState(state: String) { states.add(state) }
                override fun onInputText(text: String) { inputs.add(text) }
                override fun onOutputText(text: String) { outputs.add(text) }
                override fun onOutputComplete() { completes.add(true) }
            }, phrases = phrases).also { it.start() }
        return take(sockets)
    }

    private fun <T> take(queue: LinkedBlockingQueue<T>): T =
        requireNotNull(queue.poll(5, TimeUnit.SECONDS)) { "未收到预期事件" }

    private fun ready(socket: WebSocket) {
        assertEquals("session.update", take(requests).getString("type"))
        socket.send("{\"type\":\"session.updated\"}")
        while (take(states) != "ready") { /* 等待真实 WebSocket 回调进入 ready */ }
    }

    @Test fun validatesWorkspaceAndSendsOnlySupportedSetupFields() {
        assertTrue(QwenLiveClient.buildWebSocketUrl("test.cn-beijing.maas.aliyuncs.com").startsWith("wss://"))
        assertTrue(QwenLiveClient.buildWebSocketUrl("test.ap-southeast-1.maas.aliyuncs.com").contains(QwenLiveClient.MODEL))
        for (host in listOf("", "https://example.com", "x.cn-beijing.maas.aliyuncs.com.evil.test", "x.cn-beijing.maas.aliyuncs.com/path")) {
            assertTrue(runCatching { QwenLiveClient.buildWebSocketUrl(host) }.isFailure)
        }
        assertTrue(runCatching { QwenLiveClient.buildSetupJson("zh-Hant") }.isFailure)
        val session = JSONObject(QwenLiveClient.buildSetupJson("zh-Hans")).getJSONObject("session")
        assertEquals(setOf("output_modalities", "translation"), session.keys().asSequence().toSet())
        assertEquals("text", session.getJSONArray("output_modalities").getString(0))
        assertEquals("zh", session.getJSONObject("translation").getString("language"))
    }

    @Test fun authorizationIsInHeaderAndAudioWaitsForSessionUpdated() {
        val socket = start()
        val request = requireNotNull(server.takeRequest(5, TimeUnit.SECONDS))
        assertEquals("Bearer test-private-key", request.getHeader("Authorization"))
        assertFalse(request.path.orEmpty().contains("test-private-key"))
        val setup = take(requests)
        assertEquals("session.update", setup.getString("type"))
        client!!.feedChunk(byteArrayOf(1, 2, 3, 4))
        assertNull(requests.poll(200, TimeUnit.MILLISECONDS))
        socket.send("{\"type\":\"session.updated\"}")
        val audio = take(requests)
        assertEquals("input_audio_buffer.append", audio.getString("type"))
        assertEquals("AQIDBA==", audio.getString("audio"))
    }

    @Test fun sessionPhrasePairsAreActuallySentInTheTranslationCorpus() {
        start(mapOf("エペ" to "APEX", "パトラ" to "帕特拉"))
        val translation = take(requests).getJSONObject("session").getJSONObject("translation")
        val phrases = translation.getJSONObject("corpus").getJSONObject("phrases")
        assertEquals("APEX", phrases.getString("エペ"))
        assertEquals("帕特拉", phrases.getString("パトラ"))
    }

    @Test fun preservesNaturalRepeatsAndDeduplicatesByEventAndResponseId() {
        val socket = start(); ready(socket)
        fun send(json: String) { assertTrue(socket.send(json)) }
        val first = """{"type":"response.text.delta","response_id":"r1","event_id":"e1","delta":"生日快乐。"}"""
        send(first); send(first)
        send("""{"type":"response.text.done","response_id":"r1","text":"生日快乐。"}""")
        send("""{"type":"response.text.done","response_id":"r1","text":"生日快乐。"}""")
        send("""{"type":"response.text.delta","response_id":"r1","event_id":"late","delta":"迟到文本"}""")
        send("""{"type":"response.text.done","response_id":"r2","text":"生日快乐。"}""")
        send("""{"type":"response.text.delta","response_id":"r3","delta":"很久"}""")
        send("""{"type":"response.text.delta","response_id":"r3","delta":"很久以前"}""")
        send("""{"type":"response.text.done","response_id":"r3","text":"很久很久以前。"}""")
        repeat(3) { take(completes) }
        assertEquals(listOf("生日快乐。", "生日快乐。", "很久", "很久以前", "。"), outputs.toList())
        assertTrue(completes.isEmpty())
    }

    @Test fun sourceCompletedDoesNotAppendTheEntireTranscriptAgain() {
        val socket = start(); ready(socket)
        socket.send("""{"type":"conversation.item.input_audio_transcription.delta","item_id":"i1","delta":"hello"}""")
        socket.send("""{"type":"conversation.item.input_audio_transcription.completed","item_id":"i1","transcript":"hello world"}""")
        assertEquals("hello", take(inputs))
        assertEquals(" world", take(inputs))
        socket.send("""{"type":"conversation.item.input_audio_transcription.completed","item_id":"i1","transcript":"hello world"}""")
        socket.send("""{"type":"conversation.item.input_audio_transcription.delta","item_id":"i1","delta":"迟到原文"}""")
        socket.send("""{"type":"conversation.item.input_audio_transcription.completed","item_id":"i2","transcript":"hello world"}""")
        assertEquals("hello world", take(inputs))
        assertNull(inputs.poll(150, TimeUnit.MILLISECONDS))
    }

    @Test fun oneResponseCanContainSeveralDistinctOutputItemsAndContentParts() {
        val socket = start(); ready(socket)
        val events = listOf(
            """{"type":"response.text.delta","response_id":"r1","item_id":"i1","output_index":0,"content_index":0,"delta":"相同"}""",
            """{"type":"response.text.done","response_id":"r1","item_id":"i1","output_index":0,"content_index":0,"text":"相同。"}""",
            """{"type":"response.text.done","response_id":"r1","item_id":"i2","output_index":1,"content_index":0,"text":"相同。"}""",
            """{"type":"response.text.done","response_id":"r1","item_id":"i2","output_index":1,"content_index":1,"text":"相同。"}""",
        )
        events.forEach { assertTrue(socket.send(it)) }
        assertTrue(socket.send(events.last()))
        repeat(3) { take(completes) }
        assertEquals(listOf("相同", "。", "相同。", "相同。"), outputs.toList())
        assertNull(completes.poll(150, TimeUnit.MILLISECONDS))
    }

    @Test fun rotationKeepsTailBeforeFinishedAndQueuesAudioForNextConnection() {
        val socket = start(); ready(socket)
        enqueueSocket()
        // 在真实调度线程触发到期，避免测试等待两分钟；不向产品添加测试专用轮换参数。
        val scheduler = QwenLiveClient::class.java.getDeclaredField("scheduler").apply { isAccessible = true }
            .get(client) as ScheduledExecutorService
        val rotate = QwenLiveClient::class.java.getDeclaredMethod("rotate").apply { isAccessible = true }
        scheduler.submit { rotate.invoke(client) }.get(5, TimeUnit.SECONDS)
        assertEquals("session.finish", take(requests).getString("type"))
        client!!.feedChunk(byteArrayOf(1, 2))
        assertNull(sockets.poll(150, TimeUnit.MILLISECONDS))
        socket.send("""{"type":"response.text.done","response_id":"tail","text":"尾句。"}""")
        assertEquals("尾句。", take(outputs))
        socket.send("{\"type\":\"session.finished\"}")
        val next = take(sockets)
        ready(next)
        assertEquals("input_audio_buffer.append", take(requests).getString("type"))
        client!!.stop()
        assertEquals("session.finish", take(requests).getString("type"))
        assertNull(sockets.poll(1200, TimeUnit.MILLISECONDS))
        assertEquals(2, server.requestCount)
    }

    @Test fun audioBacklogIsBoundedDuringHandshake() {
        val socket = start()
        take(requests)
        repeat(230) { client!!.feedChunk(byteArrayOf(it.toByte(), 0)) }
        socket.send("{\"type\":\"session.updated\"}")
        val audio = (1..200).map { take(requests) }
        assertEquals("HgA=", audio.first().getString("audio")) // 第 30 块起，保留最新 200 块。
        assertNull(requests.poll(150, TimeUnit.MILLISECONDS))
    }

    @Test fun probeLiveRejectsBlankKeyAndInvalidHost() {
        assertTrue(runCatching { QwenLiveClient.probeLive("valid.cn-beijing.maas.aliyuncs.com", " ") }.isFailure)
        assertTrue(runCatching { QwenLiveClient.probeLive("localhost", "test-key") }.isFailure)
    }

    @Test fun notReadyCloseEmitsSanitizedError() {
        val socket = start()
        take(requests)
        socket.close(1008, "Policy failure sk-AbCdEf1234567890")
        val err = generateSequence { take(states) }.first { it.startsWith("error:") }
        assertTrue(err.contains("code=1008"))
        assertFalse(err.contains("sk-AbCdEf1234567890"))
        assertTrue(err.contains("sk-***"))
    }

    @Test fun http401StopsReconnecting() {
        server.enqueue(MockResponse().setResponseCode(401).setBody("unauthorized"))
        client = QwenLiveClient(
            server.url("/api-ws/v1/realtime?model=${QwenLiveClient.MODEL}").toString(),
            "test-private-key",
            "zh-Hans",
            object : LiveTranslationClient.Listener {
                override fun onState(state: String) { states.add(state) }
                override fun onInputText(text: String) { inputs.add(text) }
                override fun onOutputText(text: String) { outputs.add(text) }
                override fun onOutputComplete() { completes.add(true) }
            },
        ).also { it.start() }
        assertEquals("error:千问连接失败（HTTP 401）", generateSequence { take(states) }.first { it.startsWith("error:") })
        assertNull(sockets.poll(1200, TimeUnit.MILLISECONDS))
        assertEquals(1, server.requestCount)
    }

    @Test fun repeatError1007DropsBacklogAndReconnects() {
        val socket = start(); ready(socket)
        enqueueSocket()
        client!!.feedChunk(byteArrayOf(7, 8, 9))
        socket.send("""{"type":"error","error":{"message":"Audio repeat detected"}}""")
        socket.close(1007, "repeat")
        val err = generateSequence { take(states) }.first { it.contains("重复语音") }
        assertTrue(err.contains("已跳过故障段并重连"))
        val next = take(sockets)
        ready(next)
        assertNull(requests.poll(200, TimeUnit.MILLISECONDS))
    }
}
