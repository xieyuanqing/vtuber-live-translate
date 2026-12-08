package com.xyq.livetranslate

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class LiveTranslationProviderTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val prefs get() = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    @Before fun clearBefore() { prefs.edit().clear().commit() }
    @After fun clearAfter() { prefs.edit().clear().commit() }

    @Test fun newInstallDefaultsToGeminiAndSwitchesBetweenProviders() {
        assertEquals(listOf(LiveTranslationProvider.GEMINI, LiveTranslationProvider.QWEN), LiveTranslationProvider.entries)
        assertEquals(LiveTranslationProvider.GEMINI, LiveTranslationProvider.selected(context))
        SettingsStore.saveLiveProvider(context, SettingsStore.LIVE_QWEN)
        assertEquals(LiveTranslationProvider.QWEN, LiveTranslationProvider.selected(context))
        prefs.edit().putString("apiKeysEnc", "existing-encrypted-gemini-key").commit()
        SettingsStore.saveLiveProvider(context, SettingsStore.LIVE_GEMINI)
        assertEquals(LiveTranslationProvider.GEMINI, LiveTranslationProvider.selected(context))
    }

    @Test fun switchingProvidersKeepsBothOriginalEncryptedCredentialSlotsAndEndpoints() {
        prefs.edit().putString("apiKeysEnc", "encrypted-gemini")
            .putString("qwenApiKeyEnc", "encrypted-qwen").commit()
        LiveTranslationProvider.GEMINI.saveEndpoint(context, "wss://gemini-proxy.example.test")
        LiveTranslationProvider.QWEN.saveEndpoint(context, "personal.cn-beijing.maas.aliyuncs.com")
        SettingsStore.saveLiveProvider(context, SettingsStore.LIVE_QWEN)
        SettingsStore.saveLiveProvider(context, SettingsStore.LIVE_GEMINI)
        assertEquals("encrypted-gemini", SettingsStore.liveApiKeysEncrypted(context, LiveTranslationProvider.GEMINI))
        assertEquals("encrypted-qwen", SettingsStore.liveApiKeysEncrypted(context, LiveTranslationProvider.QWEN))
        assertEquals("wss://gemini-proxy.example.test", LiveTranslationProvider.GEMINI.endpointSetting(context))
        assertEquals("personal.cn-beijing.maas.aliyuncs.com", LiveTranslationProvider.QWEN.endpointSetting(context))
    }

    @Test fun capabilitiesReflectProtocolRestrictions() {
        val qwen = LiveTranslationProvider.QWEN
        assertFalse(qwen.supportsSourceLanguage)
        assertFalse(qwen.supportsInstructions)
        assertFalse(qwen.supportsConnectionTuning)
        assertTrue(qwen.preserveTextRepetitions)
        assertFalse(qwen.supportsTargetLanguage("zh-Hant"))
        assertTrue(qwen.supportsTargetLanguage("zh-Hans"))
        val gemini = LiveTranslationProvider.GEMINI
        assertTrue(gemini.supportsSourceLanguage)
        assertTrue(gemini.supportsInstructions)
        assertTrue(gemini.supportsConnectionTuning)
        assertTrue(gemini.supportsTargetLanguage("zh-Hant"))
        assertNull(LiveTranslationProvider.fromId("unimplemented-provider"))
        assertFalse(gemini.hasApiKey(" , , "))
        assertTrue(gemini.hasApiKey(" , key-two "))
    }

    @Test fun freezeKeepsCiphertextEndpointAndActualSetupAfterSettingsChange() {
        prefs.edit().putString("qwenApiKeyEnc", "original-encrypted-key").commit()
        SettingsStore.saveQwenWorkspaceHost(context, "original.ap-southeast-1.maas.aliyuncs.com")
        val frozen = LiveTranslationProvider.QWEN.freeze(context, "自由场景提示词", "zh-Hans", "游戏背景\nエペ = APEX")
        SettingsStore.saveQwenWorkspaceHost(context, "changed.cn-beijing.maas.aliyuncs.com")
        prefs.edit().putString("qwenApiKeyEnc", "changed-encrypted-key").commit()
        assertEquals("original-encrypted-key", frozen.keysEnc)
        assertTrue(frozen.endpoint.contains("original.ap-southeast-1"))
        assertEquals(120_000L, frozen.rotateAfterMs)
        val session = JSONObject(frozen.setupJson).getJSONObject("session")
        assertEquals("APEX", session.getJSONObject("translation").getJSONObject("corpus").getJSONObject("phrases").getString("エペ"))
        assertFalse(frozen.setupJson.contains("自由场景提示词"))
    }

    @Test fun geminiFreezeIncludesItsInstructionsAndConnectionOptions() {
        SettingsStore.saveEchoTargetLanguage(context, false)
        SettingsStore.saveRotateSeconds(context, 450)
        val frozen = LiveTranslationProvider.GEMINI.freeze(context, "固定指令", "zh-Hant", "エペ = APEX")
        SettingsStore.saveEchoTargetLanguage(context, true)
        SettingsStore.saveRotateSeconds(context, 505)
        assertEquals(450_000L, frozen.rotateAfterMs)
        assertFalse(frozen.echoTargetLanguage)
        assertTrue(frozen.phrases.isEmpty())
        val setup = JSONObject(frozen.setupJson).getJSONObject("setup")
        assertEquals("models/gemini-4-live-translate", setup.getString("model"))
        assertEquals("AUDIO", setup.getJSONObject("generationConfig").getJSONArray("responseModalities").getString(0))
        assertEquals("固定指令", setup.getJSONObject("systemInstruction").getJSONArray("parts").getJSONObject(0).getString("text"))
        assertFalse(setup.getJSONObject("generationConfig").getJSONObject("translationConfig").getBoolean("echoTargetLanguage"))
    }
}
