package com.xyq.livetranslate

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import org.json.JSONObject
import kotlin.math.sqrt

/**
 * 前台服务：整条管线的宿主。
 *
 * 两种音频源共用同一翻译管线：
 * - video：AudioPlaybackCapture 内录 + 悬浮字幕（YouTube / 其他 App）
 * - mic：麦克风同传，App 内字幕为主，有悬浮窗权限时也挂悬浮窗
 *
 * 链路：AudioRecord → PcmProcessor → LiveTranslationClient → SubtitleStabilizer → Overlay / TranscriptLogger
 */
class CaptureService : Service() {

    companion object {
        const val ACTION_START = "com.xyq.livetranslate.START"
        const val ACTION_STOP = "com.xyq.livetranslate.STOP"
        const val ACTION_TOGGLE_PAUSE = "com.xyq.livetranslate.TOGGLE_PAUSE"
        const val EXTRA_RESULT_CODE = "resultCode"
        const val EXTRA_RESULT_DATA = "resultData"
        /** [StatusBus.MODE_VIDEO] 或 [StatusBus.MODE_MIC] */
        const val EXTRA_LIVE_PROVIDER = "liveProvider"
        const val EXTRA_LIVE_ENDPOINT = "liveEndpoint"
        const val EXTRA_LIVE_KEYS_ENC = "liveKeysEnc"
        const val EXTRA_LIVE_SETUP = "liveSetup"
        const val EXTRA_LIVE_PHRASES = "livePhrases"
        const val EXTRA_ECHO_TARGET = "echoTarget"
        const val EXTRA_ROTATE_MS = "rotateMs"
        const val EXTRA_STAB_IDLE_MS = "stabIdleMs"
        const val EXTRA_STAB_MAX_CHARS = "stabMaxChars"
        const val EXTRA_MODE = "mode"
        const val EXTRA_SESSION_PROMPT = "sessionPrompt"
        const val EXTRA_SOURCE_LANGUAGE = "sourceLanguage"
        const val EXTRA_TARGET_LANGUAGE = "targetLanguage"
        const val EXTRA_SCENE_PRESET = "scenePreset"
        const val EXTRA_SCENE_LABEL = "sceneLabel"
        const val EXTRA_SESSION_TITLE = "sessionTitle"
        const val EXTRA_SESSION_CONTEXT = "sessionContext"
        private const val TAG = "CaptureService"
        private const val NOTIF_ID = 1
        private const val CHANNEL = "livetranslate"
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var projection: MediaProjection? = null
    private var audioRecord: AudioRecord? = null
    private var captureThread: Thread? = null
    private var client: LiveTranslationClient? = null
    @Volatile private var sessionGeneration = 0
    private var overlay: SubtitleOverlay? = null
    private var logger: TranscriptLogger? = null

    @Volatile private var capturing = false
    @Volatile private var paused = false
    private var activeMode: String = ""
    private val jaTail = StringBuilder()
    private val zhLines = ArrayDeque<String>()
    private val sessionLines = ArrayDeque<String>()
    private var lastCommitSequence = 0L
    private var stabilizer: SubtitleStabilizer? = null
    private var sessionWakeLock: CaptureWakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> start(intent)
            ACTION_STOP -> stopEverything()
            ACTION_TOGGLE_PAUSE -> {
                paused = !paused
                StatusBus.paused = paused
            }
        }
        return START_NOT_STICKY
    }

    private fun start(intent: Intent) {
        if (capturing) {
            Log.w(TAG, "already capturing mode=$activeMode, ignore new start")
            return
        }

        val mode = intent.getStringExtra(EXTRA_MODE)
            ?.takeIf { it == StatusBus.MODE_MIC || it == StatusBus.MODE_VIDEO }
        val sessionPrompt = intent.getStringExtra(EXTRA_SESSION_PROMPT)?.takeIf { it.isNotBlank() }
        val translationMode = when (mode) {
            StatusBus.MODE_MIC -> TranslationMode.INTERPRETATION
            StatusBus.MODE_VIDEO -> TranslationMode.VIDEO
            else -> null
        }
        val sourceLanguage = intent.getStringExtra(EXTRA_SOURCE_LANGUAGE)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
        val targetLanguage = intent.getStringExtra(EXTRA_TARGET_LANGUAGE)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
        val scenePresetId = intent.getStringExtra(EXTRA_SCENE_PRESET)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
        val sessionSceneLabel = intent.getStringExtra(EXTRA_SCENE_LABEL)?.trim()?.takeIf { it.isNotEmpty() }
        val languageCodesValid = sourceLanguage != null && targetLanguage != null &&
            TranslationLanguageCatalog.sources.any { it.code == sourceLanguage } &&
            TranslationLanguageCatalog.targets.any { it.code == targetLanguage }
        if (
            mode == null || translationMode == null || sessionPrompt == null || sourceLanguage == null ||
            targetLanguage == null || scenePresetId == null || sessionSceneLabel == null ||
            !languageCodesValid
        ) {
            StatusBus.connState = "error:会话快照无效"
            Log.e(TAG, "reject start without valid complete session snapshot")
            stopSelf()
            return
        }
        val sessionPlan = TranslationPlan(
            mode = translationMode,
            sourceLanguageCode = sourceLanguage,
            targetLanguageCode = targetLanguage,
            scenePresetId = scenePresetId,
        ).normalized()
        val provider = LiveTranslationProvider.fromId(intent.getStringExtra(EXTRA_LIVE_PROVIDER))
        val baseUrlSnapshot = intent.getStringExtra(EXTRA_LIVE_ENDPOINT).orEmpty()
        val keysEncSnapshot = intent.getStringExtra(EXTRA_LIVE_KEYS_ENC).orEmpty()
        val setupSnapshot = intent.getStringExtra(EXTRA_LIVE_SETUP).orEmpty()
        val phrasesSnapshot = runCatching {
            val json = JSONObject(intent.getStringExtra(EXTRA_LIVE_PHRASES).orEmpty())
            json.keys().asSequence().associateWith { json.getString(it) }
        }.getOrNull()
        if (provider == null || baseUrlSnapshot.isBlank() || setupSnapshot.isBlank() || phrasesSnapshot == null) {
            StatusBus.connState = "error:会话连接快照无效"
            stopSelf()
            return
        }
        if (!provider.hasApiKey(KeystoreCrypto.decrypt(keysEncSnapshot))) {
            StatusBus.connState = "error:未配置 API Key"
            stopSelf()
            return
        }
        val echoSnapshot = intent.getBooleanExtra(EXTRA_ECHO_TARGET, true)
        val rotateMsSnapshot = intent.getLongExtra(EXTRA_ROTATE_MS, SettingsStore.DEFAULT_ROTATE_SECONDS * 1000L)
        val idleMsSnapshot = intent.getLongExtra(EXTRA_STAB_IDLE_MS, SettingsStore.DEFAULT_STAB_IDLE_MS.toLong())
        val maxCharsSnapshot = intent.getIntExtra(EXTRA_STAB_MAX_CHARS, SettingsStore.DEFAULT_STAB_MAX_CHARS)
        val config = LiveTranslationConfig(provider, baseUrlSnapshot, keysEncSnapshot, targetLanguage,
            sessionPrompt, echoSnapshot, rotateMsSnapshot, setupSnapshot, phrasesSnapshot)
        activeMode = mode
        StatusBus.captureMode = mode

        createChannel()
        val fgsType = when {
            mode == StatusBus.MODE_MIC && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R ->
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            mode == StatusBus.MODE_VIDEO ->
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            else -> 0
        }
        try {
            ServiceCompat.startForeground(this, NOTIF_ID, buildNotification(mode), fgsType)
        } catch (e: Exception) {
            Log.e(TAG, "startForeground failed: ${e.message}")
            StatusBus.connState = "error:前台服务启动失败"
            stopEverything()
            return
        }

        // CPU 保活。单次持有 4 小时，到期前续上，长会话不会在第 4 小时被休眠掐掉。
        val lock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "livetranslate:capture")
            .apply { setReferenceCounted(false) }
        sessionWakeLock = CaptureWakeLock(
            acquire = { timeoutMs -> lock.acquire(timeoutMs) },
            releaseLock = { if (lock.isHeld) lock.release() },
            postDelayed = { runnable, delayMs -> mainHandler.postDelayed(runnable, delayMs) },
            removeCallbacks = { runnable -> mainHandler.removeCallbacks(runnable) },
        ).also { it.start() }

        val record = if (mode == StatusBus.MODE_MIC) {
            createMicAudioRecord()
        } else {
            val proj = obtainProjection(intent) ?: return
            createPlaybackAudioRecord(proj)
        }
        if (record == null) {
            Log.e(TAG, "AudioRecord init failed mode=$mode")
            StatusBus.connState = if (mode == StatusBus.MODE_MIC) {
                "error:麦克风初始化失败"
            } else {
                "error:内录初始化失败"
            }
            stopEverything()
            return
        }
        audioRecord = record

        StatusBus.reset()
        StatusBus.captureMode = mode
        jaTail.setLength(0)
        zhLines.clear()
        sessionLines.clear()
        lastCommitSequence = 0L
        val generation = ++sessionGeneration
        StatusBus.startSession(sessionPlan, sceneLabel = sessionSceneLabel)
        val sessionContext = intent.getStringExtra(EXTRA_SESSION_CONTEXT).orEmpty()
        logger = TranscriptLogger(
            context = this,
            mode = translationMode,
            plan = sessionPlan,
            sceneLabel = sessionSceneLabel,
            title = intent.getStringExtra(EXTRA_SESSION_TITLE).orEmpty(),
            contextSummary = sessionContext,
        )
        StatusBus.activeHistoryId = logger?.sessionId
        StatusBus.transcriptPath = logger?.pathHint ?: ""

        val useOverlay = mode == StatusBus.MODE_VIDEO || Settings.canDrawOverlays(this)
        if (useOverlay) {
            overlay = SubtitleOverlay(this, mode)
        }
        stabilizer = SubtitleStabilizer(
            mainHandler,
            idleCommitMs = idleMsSnapshot,
            maxCurrentChars = maxCharsSnapshot,
            incremental = provider.preserveTextRepetitions,
        ) { confirmed, current ->
            overlay?.maybeReapplyStyle()
            overlay?.setLines(confirmed, current)
            updateZhPanel(confirmed, current)
        }
        if (useOverlay) {
            mainHandler.post {
                if (generation != sessionGeneration) return@post
                val shown = overlay?.show() == true
                if (!shown) {
                    overlay = null
                    if (mode == StatusBus.MODE_VIDEO) {
                        StatusBus.connState = "error:悬浮窗权限不可用"
                        stopEverything()
                    }
                }
            }
        }

        val liveListener = object : LiveTranslationClient.Listener {
                override fun onState(state: String) {
                    if (generation != sessionGeneration) return
                    StatusBus.connState = state
                    val color = when {
                        state == "ready" -> "#4CAF50"
                        state.startsWith("error") -> "#F44336"
                        state == "stopped" -> "#9E9E9E"
                        else -> "#FFC107"
                    }
                    mainHandler.post { if (generation == sessionGeneration) overlay?.setStateColor(color) }
                }

                override fun onInputText(text: String) {
                    if (generation != sessionGeneration) return
                    logger?.logJa(text)
                    mainHandler.post {
                        if (generation != sessionGeneration) return@post
                        appendTail(jaTail, text)
                        StatusBus.jaTail = jaTail.toString()
                        StatusBus.updateSessionSource(StatusBus.jaTail)
                    }
                }

                override fun onOutputText(text: String) {
                    if (generation != sessionGeneration) return
                    logger?.logZh(text)
                    mainHandler.post { if (generation == sessionGeneration) stabilizer?.onFragment(text) }
                }

            override fun onOutputComplete() {
                mainHandler.post { if (generation == sessionGeneration) stabilizer?.finishOutput() }
            }
        }
        val c = runCatching { provider.createClient(config, liveListener) }.getOrElse { error ->
            StatusBus.connState = "error:${AiTextClient.sanitizeError(error.message ?: "启动翻译客户端失败")}"
            Log.e(TAG, "createClient failed: ${error.message}")
            stopEverything()
            return
        }
        client = c
        c.start()

        val processor = PcmProcessor(
            record.sampleRate,
            record.channelCount,
        ) { chunk -> c.feedChunk(chunk) }

        paused = false
        StatusBus.paused = false
        capturing = true
        StatusBus.serviceRunning = true
        try {
            record.startRecording()
        } catch (e: Exception) {
            Log.e(TAG, "AudioRecord.startRecording failed: ${e.message}", e)
            StatusBus.connState = "error:音频采集启动失败"
            stopEverything()
            return
        }
        captureThread = Thread({
            var readFailed = false
            try {
                val buf = ShortArray(2048)
                while (capturing) {
                    val n = audioRecord?.read(buf, 0, buf.size) ?: break
                    if (n > 0) {
                        if (paused) {
                            StatusBus.audioLevelPct = 0
                        } else {
                            StatusBus.audioLevelPct = estimateLevelPct(buf, n)
                            processor.feed(buf, n)
                        }
                    } else if (n < 0) {
                        Log.w(TAG, "AudioRecord.read error $n")
                        StatusBus.connState = "error:音频采集已中断"
                        readFailed = true
                        break
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "capture loop failed: ${e.message}", e)
                StatusBus.connState = "error:音频采集异常"
                readFailed = true
            } finally {
                if (readFailed && capturing) {
                    mainHandler.post {
                        if (capturing) stopEverything()
                    }
                }
            }
        }, "capture").also { it.start() }

        Log.i(TAG, "pipeline started mode=$mode rate=${record.sampleRate} ch=${record.channelCount} overlay=$useOverlay")
    }

    /** 视频模式：从 Intent 取出 MediaProjection 授权。失败时会 stopEverything。 */
    private fun obtainProjection(intent: Intent): MediaProjection? {
        val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
        @Suppress("DEPRECATION")
        val data = intent.getParcelableExtra<Intent>(EXTRA_RESULT_DATA)
        if (resultCode != Activity.RESULT_OK || data == null) {
            Log.e(TAG, "no media projection grant")
            StatusBus.connState = "error:未获得屏幕捕获授权"
            stopEverything()
            return null
        }

        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val proj = try {
            mpm.getMediaProjection(resultCode, data)
        } catch (e: Exception) {
            Log.e(TAG, "getMediaProjection failed: ${e.message}")
            StatusBus.connState = "error:屏幕捕获启动失败"
            stopEverything()
            return null
        }
        projection = proj
        proj.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                if (projection !== proj) return
                Log.w(TAG, "projection revoked by system/user")
                // registerCallback 已指定主线程；旧投屏回调不能停止后来启动的会话。
                stopEverything()
            }
        }, mainHandler)
        return proj
    }

    private fun appendTail(sb: StringBuilder, t: String) {
        sb.append(t)
        if (sb.length > 100) sb.delete(0, sb.length - 100)
    }

    private fun updateZhPanel(confirmed: String, current: String) {
        val c = confirmed.trim()
        val sequence = stabilizer?.commitSequence ?: 0L
        if (c.isNotEmpty() && sequence != lastCommitSequence) {
            zhLines.addLast(c)
            sessionLines.addLast(c)
            logger?.commitTranslation(c)
            lastCommitSequence = sequence
            while (zhLines.size > 4) zhLines.removeFirst()
            while (sessionLines.size > 80) sessionLines.removeFirst()
        }
        StatusBus.updateSessionSubtitles(
            confirmed = sessionLines.toList(),
            current = current,
            source = jaTail.toString(),
        )
        StatusBus.zhTail = buildString {
            zhLines.forEachIndexed { index, line ->
                if (index > 0) append('\n')
                append(line)
            }
            if (current.isNotBlank()) {
                if (isNotEmpty()) append('\n')
                append('▏').append(current.trim())
            }
        }
    }

    private fun estimateLevelPct(buf: ShortArray, n: Int): Int {
        if (n <= 0) return 0
        var sum = 0.0
        for (i in 0 until n) {
            val v = buf[i] / 32768.0
            sum += v * v
        }
        val rms = sqrt(sum / n)
        return (rms * 180).toInt().coerceIn(0, 100)
    }

    /** 麦克风同传：优先语音识别源 + 16k mono，失败再回退。 */
    private fun createMicAudioRecord(): AudioRecord? {
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) return null

        val sources = listOf(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            MediaRecorder.AudioSource.MIC,
        )
        val combos = listOf(
            16000 to AudioFormat.CHANNEL_IN_MONO,
            48000 to AudioFormat.CHANNEL_IN_MONO,
            44100 to AudioFormat.CHANNEL_IN_MONO,
            48000 to AudioFormat.CHANNEL_IN_STEREO,
            44100 to AudioFormat.CHANNEL_IN_STEREO,
        )
        for (source in sources) {
            for ((rate, chMask) in combos) {
                try {
                    val minBuf = AudioRecord.getMinBufferSize(rate, chMask, AudioFormat.ENCODING_PCM_16BIT)
                    if (minBuf <= 0) continue
                    val rec = AudioRecord(
                        source,
                        rate,
                        chMask,
                        AudioFormat.ENCODING_PCM_16BIT,
                        minBuf * 4,
                    )
                    if (rec.state == AudioRecord.STATE_INITIALIZED) {
                        Log.i(TAG, "Mic AudioRecord ok: source=$source $rate Hz mask=$chMask")
                        return rec
                    }
                    rec.release()
                } catch (e: Exception) {
                    Log.w(TAG, "mic combo source=$source $rate/$chMask failed: ${e.message}")
                }
            }
        }
        return null
    }

    /** 视频模式：系统内录其他 App 播放声音。 */
    private fun createPlaybackAudioRecord(proj: MediaProjection): AudioRecord? {
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) return null

        val config = AudioPlaybackCaptureConfiguration.Builder(proj)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
            .build()

        val combos = listOf(
            48000 to AudioFormat.CHANNEL_IN_STEREO,
            44100 to AudioFormat.CHANNEL_IN_STEREO,
            48000 to AudioFormat.CHANNEL_IN_MONO,
            44100 to AudioFormat.CHANNEL_IN_MONO,
        )
        for ((rate, chMask) in combos) {
            try {
                val minBuf = AudioRecord.getMinBufferSize(rate, chMask, AudioFormat.ENCODING_PCM_16BIT)
                if (minBuf <= 0) continue
                val rec = AudioRecord.Builder()
                    .setAudioPlaybackCaptureConfig(config)
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(rate)
                            .setChannelMask(chMask)
                            .build()
                    )
                    .setBufferSizeInBytes(minBuf * 4)
                    .build()
                if (rec.state == AudioRecord.STATE_INITIALIZED) {
                    Log.i(TAG, "Playback AudioRecord ok: $rate Hz mask=$chMask")
                    return rec
                }
                rec.release()
            } catch (e: Exception) {
                Log.w(TAG, "playback combo $rate/$chMask failed: ${e.message}")
            }
        }
        return null
    }

    private fun stopEverything() {
        sessionGeneration++
        capturing = false
        paused = false
        runCatching { audioRecord?.stop() }
        runCatching { captureThread?.join(500) }
        captureThread = null
        runCatching { audioRecord?.release() }
        audioRecord = null
        jaTail.setLength(0)
        val oldProjection = projection
        projection = null
        runCatching { oldProjection?.stop() }
        client?.stop()
        client = null
        // generation 已失效，只提交停止前已显示的当前行，不接收网络迟到尾句。
        stabilizer?.finishOutput()
        logger?.close()
        logger = null
        StatusBus.activeHistoryId = null
        val oldStabilizer = stabilizer
        val oldOverlay = overlay
        stabilizer = null
        overlay = null
        mainHandler.post {
            oldStabilizer?.reset()
            oldOverlay?.hide()
        }
        sessionWakeLock?.stop()
        sessionWakeLock = null
        activeMode = ""
        StatusBus.serviceRunning = false
        StatusBus.paused = false
        StatusBus.captureMode = ""
        StatusBus.audioLevelPct = 0
        if (!StatusBus.connState.startsWith("error")) StatusBus.connState = "idle"
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        if (capturing) stopEverything()
        super.onDestroy()
    }

    private fun createChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.rt_notif_channel_name), NotificationManager.IMPORTANCE_LOW)
        )
    }

    private fun buildNotification(mode: String): Notification {
        val stopIntent = PendingIntent.getService(
            this, 1,
            Intent(this, CaptureService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val openIntent = PendingIntent.getActivity(
            this, 2,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val title = if (mode == StatusBus.MODE_MIC) {
            getString(R.string.rt_notif_title_mic)
        } else {
            getString(R.string.rt_notif_title_video)
        }
        val text = if (mode == StatusBus.MODE_MIC) {
            getString(R.string.rt_notif_desc_mic)
        } else {
            getString(R.string.rt_notif_desc_video)
        }
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_subtitle)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(0, getString(R.string.rt_notif_action_stop), stopIntent)
            .build()
    }
}
