package com.xyq.livetranslate

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.xmlpull.v1.XmlPullParser

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ApiKeyPersistenceTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @After
    fun clearPrefs() {
        context.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun emptySaveKeepsCiphertextThatCannotBeDecrypted() {
        val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        prefs.edit()
            .putString("apiKeysEnc", "not-valid-ciphertext")
            .putString("qwenApiKeyEnc", "qwen-blob")
            .putString("secondAiGeminiApiKeyEnc", "gemini-blob")
            .putString("secondAiCustomApiKeyEnc", "custom-blob")
            .commit()

        SettingsStore.saveApiKeys(context, "")
        SettingsStore.saveApiKeys(context, "   ")
        SettingsStore.saveQwenApiKey(context, "  ")
        SettingsStore.saveSecondAiGeminiApiKey(context, "")
        SettingsStore.saveSecondAiCustomApiKey(context, "")

        assertEquals("not-valid-ciphertext", prefs.getString("apiKeysEnc", null))
        assertEquals("qwen-blob", prefs.getString("qwenApiKeyEnc", null))
        assertEquals("gemini-blob", prefs.getString("secondAiGeminiApiKeyEnc", null))
        assertEquals("custom-blob", prefs.getString("secondAiCustomApiKeyEnc", null))
        assertEquals("", SettingsStore.apiKeysRaw(context))
        assertTrue(KeystoreCrypto.decryptResult("not-valid-ciphertext") is KeystoreCrypto.DecryptResult.Failed)
    }

    @Test
    fun failedEncryptDoesNotStoreOrReplaceCiphertext() {
        val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        SettingsStore.saveApiKeys(context, "fresh-key")
        SettingsStore.saveQwenApiKey(context, "fresh-qwen-key")
        assertFalse(prefs.contains("apiKeysEnc"))
        assertFalse(prefs.contains("qwenApiKeyEnc"))

        prefs.edit()
            .putString("apiKeysEnc", "keep-me")
            .putString("qwenApiKeyEnc", "keep-qwen")
            .commit()
        SettingsStore.saveApiKeys(context, "replacement-key")
        SettingsStore.saveQwenApiKey(context, "replacement-qwen")
        assertEquals("keep-me", prefs.getString("apiKeysEnc", null))
        assertEquals("keep-qwen", prefs.getString("qwenApiKeyEnc", null))
    }

    @Test
    fun backupRulesExcludeSettingsAndHistoryAndDropRemovedGateway() {
        val cloud = xmlText(R.xml.backup_rules)
        val legacy = xmlText(R.xml.backup_rules_legacy)
        assertTrue(cloud.contains("settings.xml"))
        assertTrue(legacy.contains("settings.xml"))
        assertTrue(cloud.contains("history_v2"))
        assertTrue(legacy.contains("history_v2"))
        assertFalse(cloud.contains("friend_gateway"))
        assertFalse(legacy.contains("friend_gateway"))
    }

    private fun xmlText(resId: Int): String = buildString {
        val parser = context.resources.getXml(resId)
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG) {
                append(parser.name)
                for (index in 0 until parser.attributeCount) {
                    append(' ').append(parser.getAttributeValue(index))
                }
            }
            event = parser.next()
        }
    }
}
