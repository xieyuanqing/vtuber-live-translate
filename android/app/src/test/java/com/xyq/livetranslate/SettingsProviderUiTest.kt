package com.xyq.livetranslate

import android.content.Context
import android.view.View
import android.widget.AutoCompleteTextView
import android.widget.EditText
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import com.google.android.material.button.MaterialButton
import org.junit.After
import org.junit.Before
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import java.util.Base64

/** JVM 没有 AndroidKeyStore；仅为 UI 往返测试替代系统加解密边界。 */
@Implements(value = KeystoreCrypto::class, isInAndroidSdk = false)
class UiKeystoreShadow {
    @Implementation
    fun encrypt(plain: String): String =
        "enc:" + Base64.getEncoder().encodeToString(plain.toByteArray())

    @Implementation
    fun decrypt(encrypted: String): String =
        String(Base64.getDecoder().decode(encrypted.removePrefix("enc:")))

    @Implementation
    fun decryptResult(encrypted: String): KeystoreCrypto.DecryptResult =
        if (encrypted.startsWith("enc:")) {
            KeystoreCrypto.DecryptResult.Ok(String(Base64.getDecoder().decode(encrypted.removePrefix("enc:"))))
        } else {
            KeystoreCrypto.DecryptResult.Failed
        }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class, shadows = [UiKeystoreShadow::class])
class SettingsProviderUiTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Before fun disableUnrelatedNetworkChecks() {
        SettingsStore.saveAutoCheckUpdate(context, false)
    }

    @After fun cleanup() {
        context.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().clear().commit()
        StatusBus.serviceRunning = false
        StatusBus.reset()
    }

    @Test fun switchingServicesAndRestartingPreservesBothKeysAndAddresses() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            val activity = controller.get()
            val picker = activity.findViewById<AutoCompleteTextView>(R.id.liveProviderPicker)
            val key = activity.findViewById<EditText>(R.id.etApiKeys)
            val endpoint = activity.findViewById<EditText>(R.id.etQwenHost)
            fun select(provider: LiveTranslationProvider) {
                picker.onItemClickListener!!.onItemClick(null, null, LiveTranslationProvider.entries.indexOf(provider), 0L)
            }

            assertEquals(SettingsStore.LIVE_GEMINI, SettingsStore.liveProvider(activity))
            SettingsStore.saveApiKeys(activity, "key-to-clear")
            assertTrue(context.getSharedPreferences("settings", Context.MODE_PRIVATE).getString("apiKeysEnc", "").orEmpty().startsWith("enc:"))
            SettingsStore.saveApiKeys(activity, "   ")
            assertEquals("", context.getSharedPreferences("settings", Context.MODE_PRIVATE).getString("apiKeysEnc", null))
            context.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putString("apiKeysEnc", "corrupted-blob").commit()
            SettingsStore.saveApiKeys(activity, "  ")
            assertEquals("corrupted-blob", context.getSharedPreferences("settings", Context.MODE_PRIVATE).getString("apiKeysEnc", null))
            context.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().remove("apiKeysEnc").commit()

            key.setText("gemini-synthetic-ui-key")
            endpoint.setText("wss://gemini.example.test")
            select(LiveTranslationProvider.QWEN)
            key.setText("qwen-synthetic-ui-key")
            endpoint.setText("workspace.cn-beijing.maas.aliyuncs.com")
            select(LiveTranslationProvider.GEMINI)
            assertEquals("gemini-synthetic-ui-key", key.text.toString())
            assertEquals("wss://gemini.example.test", endpoint.text.toString())
            select(LiveTranslationProvider.QWEN)
            assertEquals("qwen-synthetic-ui-key", key.text.toString())
            assertEquals("workspace.cn-beijing.maas.aliyuncs.com", endpoint.text.toString())
            select(LiveTranslationProvider.GEMINI)
            assertFalse(context.getSharedPreferences("settings", Context.MODE_PRIVATE).all.values.contains("qwen-synthetic-ui-key"))

            controller.recreate()
            val recreated = controller.get()
            assertEquals(SettingsStore.LIVE_GEMINI, SettingsStore.liveProvider(recreated))
            assertEquals("gemini-synthetic-ui-key", recreated.findViewById<EditText>(R.id.etApiKeys).text.toString())
            assertEquals("qwen-synthetic-ui-key", SettingsStore.qwenApiKey(recreated))
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test fun switchingLiveProviderResetsAdvancedDisclosureIconAndState() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            val activity = controller.get()
            val picker = activity.findViewById<AutoCompleteTextView>(R.id.liveProviderPicker)
            val button = activity.findViewById<MaterialButton>(R.id.btnTranslateAdvanced)
            val content = activity.findViewById<View>(R.id.translateAdvanced)
            fun select(provider: LiveTranslationProvider) {
                picker.onItemClickListener!!.onItemClick(null, null, LiveTranslationProvider.entries.indexOf(provider), 0L)
            }

            val collapsedIcon = button.icon
            assertEquals(View.GONE, content.visibility)
            assertEquals(activity.getString(R.string.rt_state_collapsed), androidx.core.view.ViewCompat.getStateDescription(button))
            button.performClick()
            assertEquals(View.VISIBLE, content.visibility)
            assertTrue(button.icon !== collapsedIcon)
            assertEquals(R.drawable.ic_chevron_down_24, org.robolectric.Shadows.shadowOf(button.icon).createdFromResId)
            assertEquals(activity.getString(R.string.rt_state_expanded), androidx.core.view.ViewCompat.getStateDescription(button))

            select(LiveTranslationProvider.QWEN)
            val interpHeader = activity.findViewById<TextView>(R.id.tvInterpSessionContextHeader)
            val videoHeader = activity.findViewById<TextView>(R.id.tvVideoSessionContextHeader)
            assertEquals(activity.getString(R.string.rt_ctx_header_qwen), interpHeader.text.toString())
            assertEquals(activity.getString(R.string.rt_ctx_header_qwen), videoHeader.text.toString())

            select(LiveTranslationProvider.GEMINI)
            assertEquals(View.GONE, content.visibility)
            assertEquals(R.drawable.ic_chevron_right_24, org.robolectric.Shadows.shadowOf(button.icon).createdFromResId)
            assertEquals(activity.getString(R.string.rt_state_collapsed), androidx.core.view.ViewCompat.getStateDescription(button))
            assertEquals(activity.getString(R.string.rt_ctx_header_interp_collapsed), interpHeader.text.toString())
            assertEquals(activity.getString(R.string.rt_ctx_header_video_collapsed), videoHeader.text.toString())
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test fun switchingSecondAiServiceWithoutCachedModelsDoesNotShowStaleWarning() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            val activity = controller.get()
            val hint = activity.findViewById<TextView>(R.id.tvSecondAiModelsHint)
            activity.findViewById<View>(R.id.btnSecondAiServiceCustom).performClick()
            assertTrue(hint.visibility != View.VISIBLE || hint.text.isBlank())
            activity.findViewById<View>(R.id.btnSecondAiServiceGemini).performClick()
            assertFalse(hint.text.toString().contains(activity.getString(R.string.rt_settings_hint_config_modified)))
        } finally {
            controller.pause().stop().destroy()
        }
    }
}
