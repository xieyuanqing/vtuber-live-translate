package com.xyq.livetranslate

import android.content.Intent
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.Looper
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class,
    shadows = [TestProjectionManagerShadow::class, TestMediaProjectionShadow::class])
class CaptureServiceSnapshotTest {

    @After
    fun resetStatus() {
        StatusBus.serviceRunning = false
        StatusBus.captureMode = ""
        StatusBus.reset()
    }

    @Test
    fun rejectsStartWhenAnyRequiredSnapshotFieldIsMissing() {
        val requiredExtras = listOf(
            CaptureService.EXTRA_MODE,
            CaptureService.EXTRA_SESSION_PROMPT,
            CaptureService.EXTRA_SOURCE_LANGUAGE,
            CaptureService.EXTRA_TARGET_LANGUAGE,
            CaptureService.EXTRA_SCENE_PRESET,
            CaptureService.EXTRA_SCENE_LABEL,
        )

        requiredExtras.forEach { missingExtra ->
            assertRejected(missingExtra) { removeExtra(missingExtra) }
        }
    }

    @Test
    fun rejectsUnsupportedLanguageCodes() {
        assertRejected("invalid source") {
            putExtra(CaptureService.EXTRA_SOURCE_LANGUAGE, "not-supported")
        }
        assertRejected("invalid target") {
            putExtra(CaptureService.EXTRA_TARGET_LANGUAGE, "not-supported")
        }
        assertRejected("auto target") {
            putExtra(CaptureService.EXTRA_TARGET_LANGUAGE, "auto")
        }
    }

    @Test
    fun stoppingCommitsDisplayedUnpunctuatedTailBeforeClosingHistory() {
        val controller = Robolectric.buildService(CaptureService::class.java).create()
        val service = controller.get()
        val logger = TranscriptLogger(service, TranslationMode.INTERPRETATION,
            TranslationPlan(mode = TranslationMode.INTERPRETATION), "通用", title = "stop-tail-regression")
        val sessionId = field(TranscriptLogger::class.java, "sessionId").get(logger) as String
        val writer = field(TranscriptLogger::class.java, "historyWriter").get(logger) as ExecutorService
        val update = CaptureService::class.java.getDeclaredMethod("updateZhPanel", String::class.java, String::class.java)
            .apply { isAccessible = true }
        val stabilizer = SubtitleStabilizer(Handler(Looper.getMainLooper()), incremental = true) { confirmed, current ->
            update.invoke(service, confirmed, current)
        }
        field(CaptureService::class.java, "logger").set(service, logger)
        field(CaptureService::class.java, "stabilizer").set(service, stabilizer)
        try {
            // 首句确认会清空 logger 的原始缓冲，未加标点的尾句仍留在稳定器的当前行。
            logger.logZh("已确认。停止前显示的尾句")
            stabilizer.onFragment("已确认。停止前显示的尾句")
            assertTrue(StatusBus.zhTail.contains("▏停止前显示的尾句"))

            service.onStartCommand(Intent(service, CaptureService::class.java).setAction(CaptureService.ACTION_STOP), 0, 1)
            assertTrue(writer.awaitTermination(5, TimeUnit.SECONDS))

            val session = requireNotNull(HistoryStore.load(service, sessionId))
            assertEquals(listOf("已确认。", "停止前显示的尾句"), session.segments.map { it.translatedText })
            assertTrue(session.endedAt != null)
            assertEquals(2L, stabilizer.commitSequence)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(2, requireNotNull(HistoryStore.load(service, sessionId)).segments.size)
        } finally {
            logger.close()
            writer.awaitTermination(5, TimeUnit.SECONDS)
            HistoryStore.delete(service, sessionId)
            controller.destroy()
        }
    }

    @Test
    fun staleProjectionStopCannotCloseNewProjectionSession() {
        val controller = Robolectric.buildService(CaptureService::class.java).create()
        try {
            val service = controller.get()
            val obtain = CaptureService::class.java.getDeclaredMethod("obtainProjection", Intent::class.java)
                .apply { isAccessible = true }
            val grant = Intent().putExtra(CaptureService.EXTRA_RESULT_CODE, android.app.Activity.RESULT_OK)
                .putExtra(CaptureService.EXTRA_RESULT_DATA, Intent("projection-grant"))
            val old = obtain.invoke(service, grant) as MediaProjection
            val current = obtain.invoke(service, grant) as MediaProjection
            StatusBus.serviceRunning = true
            StatusBus.captureMode = StatusBus.MODE_VIDEO

            val oldShadow = Shadow.extract<TestMediaProjectionShadow>(old)
            oldShadow.handler!!.post { oldShadow.callback!!.onStop() }
            shadowOf(Looper.getMainLooper()).idle()
            assertSame(current, field(CaptureService::class.java, "projection").get(service))
            assertTrue(StatusBus.serviceRunning)

            val currentShadow = Shadow.extract<TestMediaProjectionShadow>(current)
            currentShadow.handler!!.post { currentShadow.callback!!.onStop() }
            shadowOf(Looper.getMainLooper()).idle()
            assertNull(field(CaptureService::class.java, "projection").get(service))
            assertFalse(StatusBus.serviceRunning)
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun rejectsStartWhenLiveProviderSnapshotIsInvalidOrKeyMissing() {
        fun startWithLiveExtras(mutate: Intent.() -> Unit) {
            resetStatus()
            val controller = Robolectric.buildService(CaptureService::class.java).create()
            try {
                val service = controller.get()
                val intent = Intent(service, CaptureService::class.java)
                    .setAction(CaptureService.ACTION_START)
                    .putExtra(CaptureService.EXTRA_MODE, StatusBus.MODE_MIC)
                    .putExtra(CaptureService.EXTRA_SESSION_PROMPT, "完整 Prompt")
                    .putExtra(CaptureService.EXTRA_SOURCE_LANGUAGE, "ja")
                    .putExtra(CaptureService.EXTRA_TARGET_LANGUAGE, "zh")
                    .putExtra(CaptureService.EXTRA_SCENE_PRESET, "general")
                    .putExtra(CaptureService.EXTRA_SCENE_LABEL, "通用")
                    .putExtra(CaptureService.EXTRA_LIVE_PROVIDER, SettingsStore.LIVE_GEMINI)
                    .putExtra(CaptureService.EXTRA_LIVE_ENDPOINT, SettingsStore.DEFAULT_BASE_URL)
                    .putExtra(CaptureService.EXTRA_LIVE_SETUP, """{"setup":{}}""")
                    .putExtra(CaptureService.EXTRA_LIVE_PHRASES, "{}")
                    .putExtra(CaptureService.EXTRA_LIVE_KEYS_ENC, "")
                intent.mutate()
                service.onStartCommand(intent, 0, 1)
            } finally {
                controller.destroy()
            }
        }

        val cases: List<Pair<String, Intent.() -> Unit>> = listOf(
            "missing provider" to { removeExtra(CaptureService.EXTRA_LIVE_PROVIDER) },
            "unknown provider" to { putExtra(CaptureService.EXTRA_LIVE_PROVIDER, "unknown") },
            "blank endpoint" to { putExtra(CaptureService.EXTRA_LIVE_ENDPOINT, "  ") },
            "blank setup" to { putExtra(CaptureService.EXTRA_LIVE_SETUP, " ") },
            "bad phrases json" to { putExtra(CaptureService.EXTRA_LIVE_PHRASES, "{not-json") },
        )
        cases.forEach { (label, mutate) ->
            startWithLiveExtras(mutate)
            assertEquals(label, "error:会话连接快照无效", StatusBus.connState)
            assertFalse(label, StatusBus.serviceRunning)
        }

        startWithLiveExtras { putExtra(CaptureService.EXTRA_LIVE_KEYS_ENC, "") }
        assertEquals("empty key", "error:未配置 API Key", StatusBus.connState)
        assertFalse("empty key", StatusBus.serviceRunning)
    }

    private fun field(type: Class<*>, name: String) = type.getDeclaredField(name).apply { isAccessible = true }

    private fun assertRejected(label: String, mutate: Intent.() -> Unit) {
        resetStatus()
        val controller = Robolectric.buildService(CaptureService::class.java).create()
        try {
            val service = controller.get()
            val intent = Intent(service, CaptureService::class.java)
                .setAction(CaptureService.ACTION_START)
                .putExtra(CaptureService.EXTRA_MODE, StatusBus.MODE_MIC)
                .putExtra(CaptureService.EXTRA_SESSION_PROMPT, "完整 Prompt")
                .putExtra(CaptureService.EXTRA_SOURCE_LANGUAGE, "ja")
                .putExtra(CaptureService.EXTRA_TARGET_LANGUAGE, "zh")
                .putExtra(CaptureService.EXTRA_SCENE_PRESET, "general")
                .putExtra(CaptureService.EXTRA_SCENE_LABEL, "通用")
            intent.mutate()

            service.onStartCommand(intent, 0, 1)

            assertEquals(label, "error:会话快照无效", StatusBus.connState)
            assertFalse(label, StatusBus.serviceRunning)
        } finally {
            controller.destroy()
        }
    }
}

/** 框架投屏对象的测试替身；只替代 Binder，不改变 Service 的生命周期逻辑。 */
@Implements(MediaProjectionManager::class)
class TestProjectionManagerShadow {
    @Implementation
    fun getMediaProjection(resultCode: Int, resultData: Intent): MediaProjection =
        Shadow.newInstanceOf(MediaProjection::class.java)
}

@Implements(MediaProjection::class)
class TestMediaProjectionShadow {
    var callback: MediaProjection.Callback? = null
    var handler: Handler? = null

    @Implementation
    fun registerCallback(callback: MediaProjection.Callback, handler: Handler?) {
        this.callback = callback
        this.handler = handler
    }

    @Implementation
    fun stop() = Unit
}
