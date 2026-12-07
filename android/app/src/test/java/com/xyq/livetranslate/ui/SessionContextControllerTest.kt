package com.xyq.livetranslate.ui

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.View
import androidx.test.core.app.ApplicationProvider
import com.xyq.livetranslate.ContentAnalysisResult
import com.xyq.livetranslate.MainActivity
import com.xyq.livetranslate.QwenSessionHints
import com.xyq.livetranslate.R
import com.xyq.livetranslate.SettingsStore
import com.xyq.livetranslate.StatusBus
import com.xyq.livetranslate.TranslationMode
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Before
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class SessionContextControllerTest {
    @Before fun disableUnrelatedNetworkChecks() {
        SettingsStore.saveAutoCheckUpdate(ApplicationProvider.getApplicationContext(), false)
    }
    @After
    fun clearState() {
        StatusBus.serviceRunning = false
        StatusBus.captureMode = ""
        StatusBus.reset()
        val context = ApplicationProvider.getApplicationContext<Context>()
        listOf("settings", "translation_plans_v3", "scene_library_v1").forEach {
            context.getSharedPreferences(it, Context.MODE_PRIVATE).edit().clear().commit()
        }
    }

    @Test
    fun previewRequiresConfirmationAndAddsWithoutOverwritingOrDuplicatingManualInput() = withContext { activity, controller, interp, video ->
        val original = "我手写的现场资料\nパトラ = 我选择的译名"
        interp.sessionContext.setText(original)
        video.sessionContext.setText("另一模式的资料")
        SettingsStore.saveLiveProvider(activity, SettingsStore.LIVE_QWEN)
        controller.refreshConfiguration()
        val result = ContentAnalysisResult("整理后的背景", "资料已整理",
            linkedMapOf("パトラ" to "帕特拉", "ひなの" to "雏野"))

        controller.preview(TranslationMode.INTERPRETATION, result)
        assertEquals(original, interp.sessionContext.text.toString())
        assertEquals(View.VISIBLE, interp.analyzePreview.visibility)
        assertTrue(interp.analyzePreviewText.text.toString().contains("パトラ = 帕特拉"))
        assertTrue(interp.analyzePreviewText.text.toString().contains(activity.getString(R.string.rt_ctx_qwen_preview_note)))
        interp.analyzeApplyButton.performClick()
        val applied = interp.sessionContext.text.toString()
        assertTrue(applied.startsWith(original))
        assertTrue(applied.contains("整理后的背景"))
        assertEquals(mapOf("パトラ" to "我选择的译名", "ひなの" to "雏野"), QwenSessionHints.parse(applied))
        assertEquals("另一模式的资料", video.sessionContext.text.toString())

        controller.preview(TranslationMode.INTERPRETATION, result)
        interp.analyzeApplyButton.performClick()
        assertEquals(applied, interp.sessionContext.text.toString())
    }

    @Test
    fun inputChangesInvalidatePreviewAndUndoRestoresOriginal() = withContext { _, controller, interp, _ ->
        interp.sessionContext.setText("原手写资料")
        val result = ContentAnalysisResult("整理背景", "资料已整理", mapOf("name" to "名字"))
        controller.preview(TranslationMode.INTERPRETATION, result)
        interp.analyzeApplyButton.performClick()
        interp.analyzeUndoButton.performClick()
        assertEquals("原手写资料", interp.sessionContext.text.toString())

        controller.preview(TranslationMode.INTERPRETATION, result)
        interp.sessionContext.setText("分析之后新写的资料")
        assertEquals(View.GONE, interp.analyzePreview.visibility)
        interp.analyzeApplyButton.performClick()
        assertEquals("分析之后新写的资料", interp.sessionContext.text.toString())
    }

    @Test
    fun configuredCustomServiceCanAnalyzeWithoutApiKey() = withContext { activity, _, interp, _ ->
        val server = MockWebServer()
        server.start()
        try {
            SettingsStore.saveSecondAiService(activity, SettingsStore.SERVICE_CUSTOM)
            SettingsStore.saveSecondAiCustomBaseUrl(activity, server.url("/").toString())
            SettingsStore.saveSecondAiCustomModel(activity, "local-text-model")
            SettingsStore.saveSecondAiCustomFormat(activity, "openai")
            val resultJson = JSONObject().put("sessionContext", "可用的本场背景")
                .put("note", "资料已整理").put("phrases", JSONObject().put("name", "名字"))
            server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody(
                JSONObject().put("choices", JSONArray().put(JSONObject().put("message",
                    JSONObject().put("content", resultJson.toString())))).toString(),
            ))
            interp.sessionContext.setText("现场有 name")
            interp.analyzeContextButton.performClick()
            val request = server.takeRequest(5, TimeUnit.SECONDS)
            assertNotNull("无 Key 的自定义端点没有收到实际分析请求", request)
            assertEquals("/v1/chat/completions", request!!.path)
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            while (interp.analyzePreview.visibility != View.VISIBLE && System.nanoTime() < deadline) {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(10)
            }
            assertEquals(View.VISIBLE, interp.analyzePreview.visibility)
            assertEquals("现场有 name", interp.sessionContext.text.toString())
        } finally { server.shutdown() }
    }

    @Test
    fun customServiceWithMissingModelAndGeminiWithoutKeyShowConfigurationLink() = withContext { activity, _, interp, _ ->
        interp.sessionContext.setText("资料")
        SettingsStore.saveSecondAiService(activity, SettingsStore.SERVICE_CUSTOM)
        SettingsStore.saveSecondAiCustomBaseUrl(activity, "http://127.0.0.1")
        SettingsStore.saveSecondAiCustomModel(activity, "")
        interp.analyzeContextButton.performClick()
        assertEquals(View.VISIBLE, interp.analyzeConfigureButton.visibility)
        assertEquals(activity.getString(R.string.rt_ctx_status_no_ai_configured), interp.analyzeContextStatus.text.toString())

        SettingsStore.saveSecondAiService(activity, SettingsStore.SERVICE_GEMINI)
        interp.analyzeContextButton.performClick()
        assertEquals(View.VISIBLE, interp.analyzeConfigureButton.visibility)
    }

    private fun SessionContextController.preview(mode: TranslationMode, result: ContentAnalysisResult) {
        javaClass.getDeclaredMethod("showAnalysisPreview", TranslationMode::class.java, ContentAnalysisResult::class.java)
            .apply { isAccessible = true }.invoke(this, mode, result)
    }

    private fun withContext(block: (MainActivity, SessionContextController, ModeHomeViews, ModeHomeViews) -> Unit) {
        val activityController = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = activityController.get()
        val interp = ModeHomeViews.bind(activity.findViewById(R.id.pageInterp), TranslationMode.INTERPRETATION)
        val video = ModeHomeViews.bind(activity.findViewById(R.id.pageVideo), TranslationMode.VIDEO)
        val handler = Handler(Looper.getMainLooper())
        val controller = SessionContextController(activity, interp, video, {}, {},
            postToUi = { handler.post(it) }, isHostActive = { true }, toast = {})
        controller.setup()
        try { block(activity, controller, interp, video) }
        finally {
            controller.destroy()
            activityController.pause().stop().destroy()
        }
    }
}
