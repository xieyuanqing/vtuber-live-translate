package com.xyq.livetranslate.ui

import android.content.Context
import android.view.View
import androidx.test.core.app.ApplicationProvider
import com.xyq.livetranslate.LiveTranslationProvider
import com.xyq.livetranslate.MainActivity
import com.xyq.livetranslate.R
import com.xyq.livetranslate.SettingsStore
import com.xyq.livetranslate.StatusBus
import com.xyq.livetranslate.TranslationLanguageCatalog
import com.xyq.livetranslate.TranslationMode
import com.xyq.livetranslate.TranslationPlan
import com.xyq.livetranslate.TranslationPlanStore
import org.junit.After
import org.junit.Before
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class ModeHomeProviderTest {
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
    fun qwenCapabilitiesKeepStoredSourceAndRestoreItWhenSwitchingToGemini() = withActivity { activity ->
        val draft = TranslationPlan(TranslationMode.INTERPRETATION, "ja", "zh-Hant")
        TranslationPlanStore.saveDraft(activity, draft)
        SettingsStore.saveLiveProvider(activity, LiveTranslationProvider.QWEN.id)
        val home = activity.home(TranslationMode.INTERPRETATION)
        home.refreshConfiguration()
        home.render(UiRuntimeStatus.capture(overlayAllowed = true))

        assertEquals(TranslationLanguageCatalog.source("auto").label, home.views.sourceLanguage.text.toString())
        assertFalse(home.views.sourceLanguage.isEnabled)
        assertFalse(home.views.languageSwapButton.isEnabled)
        val inputLayout = home.views.sessionContext.parent.parent as com.google.android.material.textfield.TextInputLayout
        assertEquals(activity.getString(R.string.live_qwen_context_label), inputLayout.hint.toString())
        assertEquals(TranslationLanguageCatalog.target("zh-Hant").label, home.views.targetLanguage.text.toString())
        assertTrue(home.views.profileSummary.text.toString().contains(activity.getString(
            R.string.rt_live_capabilities_qwen, activity.getString(LiveTranslationProvider.QWEN.labelRes), 0)))
        assertTrue(home.views.profileSummary.text.toString().contains(activity.getString(
            R.string.rt_live_unsupported_target, activity.getString(LiveTranslationProvider.QWEN.labelRes),
            TranslationLanguageCatalog.target("zh-Hant").label)))
        home.views.languageSwapButton.performClick()
        assertEquals(draft, TranslationPlanStore.loadDraft(activity, TranslationMode.INTERPRETATION))

        SettingsStore.saveLiveProvider(activity, LiveTranslationProvider.GEMINI.id)
        // 定时 render 也必须识别设置中刚切换的服务。
        home.render(UiRuntimeStatus.capture(overlayAllowed = true))
        assertEquals(TranslationLanguageCatalog.source("ja").label, home.views.sourceLanguage.text.toString())
        assertTrue(home.views.sourceLanguage.isEnabled)
        assertTrue(home.views.languageSwapButton.isEnabled)
        assertEquals(activity.getString(R.string.hint_session_context), inputLayout.hint.toString())
        assertEquals(View.GONE, home.views.profileSummary.visibility)
        assertEquals(draft, TranslationPlanStore.loadDraft(activity, TranslationMode.INTERPRETATION))
    }

    @Test
    fun phraseCountUpdatesFromEachModesOwnInputAndRunningDisablesLanguages() = withActivity { activity ->
        SettingsStore.saveLiveProvider(activity, LiveTranslationProvider.QWEN.id)
        val interpretation = activity.home(TranslationMode.INTERPRETATION)
        val video = activity.home(TranslationMode.VIDEO)
        interpretation.refreshConfiguration()
        video.refreshConfiguration()
        interpretation.views.sessionContext.setText("背景资料\nパトラ = 帕特拉\nひなの = 雏野")
        video.views.sessionContext.setText("视频资料\n作品 = work")
        assertEquals(activity.getString(R.string.rt_live_capabilities_qwen,
            activity.getString(LiveTranslationProvider.QWEN.labelRes), 2), interpretation.views.profileSummary.text.toString())
        assertEquals(activity.getString(R.string.rt_live_capabilities_qwen,
            activity.getString(LiveTranslationProvider.QWEN.labelRes), 1), video.views.profileSummary.text.toString())

        SettingsStore.saveLiveProvider(activity, LiveTranslationProvider.GEMINI.id)
        StatusBus.serviceRunning = true
        StatusBus.captureMode = StatusBus.MODE_VIDEO
        interpretation.render(UiRuntimeStatus.capture(overlayAllowed = true))
        assertFalse(interpretation.views.sourceLanguage.isEnabled)
        assertFalse(interpretation.views.targetLanguage.isEnabled)
        assertFalse(interpretation.views.languageSwapButton.isEnabled)
    }

    @Suppress("UNCHECKED_CAST")
    private fun MainActivity.home(mode: TranslationMode): ModeHomeController =
        (MainActivity::class.java.getDeclaredField("modeHomeControllers").apply { isAccessible = true }
            .get(this) as Map<TranslationMode, ModeHomeController>).getValue(mode)

    private fun withActivity(block: (MainActivity) -> Unit) {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try { block(controller.get()) } finally { controller.pause().stop().destroy() }
    }
}
