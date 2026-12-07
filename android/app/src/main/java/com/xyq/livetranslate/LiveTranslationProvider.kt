package com.xyq.livetranslate

import android.content.Context

/** 实时服务的实际能力、独立配置与客户端入口集中在这里。 */
enum class LiveTranslationProvider(
    val id: String,
    val labelRes: Int,
    val descriptionRes: Int,
    val model: String,
    val endpointHintRes: Int,
    val endpointHelperRes: Int,
    val keyHintRes: Int,
    val keyHelperRes: Int,
    val setupGuideUrl: String?,
    val supportsInstructions: Boolean,
    val supportsPhraseHints: Boolean,
    val supportsSourceLanguage: Boolean,
    val preserveTextRepetitions: Boolean,
    val supportsConnectionTuning: Boolean,
) {
    GEMINI(
        id = SettingsStore.LIVE_GEMINI,
        labelRes = R.string.live_gemini,
        descriptionRes = R.string.gemini_live_description,
        model = GeminiLiveClient.MODEL,
        endpointHintRes = R.string.hint_api_base_url,
        endpointHelperRes = R.string.helper_api_base_url,
        keyHintRes = R.string.hint_gemini_api_key,
        keyHelperRes = R.string.helper_multiple_keys,
        setupGuideUrl = null,
        supportsInstructions = true,
        supportsPhraseHints = false,
        supportsSourceLanguage = true,
        preserveTextRepetitions = false,
        supportsConnectionTuning = true,
    ),
    QWEN(
        id = SettingsStore.LIVE_QWEN,
        labelRes = R.string.live_qwen,
        descriptionRes = R.string.qwen_live_description,
        model = QwenLiveClient.MODEL,
        endpointHintRes = R.string.qwen_host_hint,
        endpointHelperRes = R.string.qwen_host_helper,
        keyHintRes = R.string.qwen_key_hint,
        keyHelperRes = R.string.qwen_key_helper,
        setupGuideUrl = "https://help.aliyun.com/zh/model-studio/live-translator-client-events",
        supportsInstructions = false,
        supportsPhraseHints = true,
        supportsSourceLanguage = false,
        preserveTextRepetitions = true,
        supportsConnectionTuning = false,
    );

    companion object {
        fun fromId(id: String?): LiveTranslationProvider? = entries.firstOrNull { it.id == id }
        fun selected(context: Context): LiveTranslationProvider =
            requireNotNull(fromId(SettingsStore.liveProvider(context)))
    }

    fun supportsTargetLanguage(code: String): Boolean = when (this) {
        QWEN -> code != "zh-Hant"
        GEMINI -> true
    }

    fun hasApiKey(raw: String): Boolean = when (this) {
        QWEN -> raw.isNotBlank()
        GEMINI -> SettingsStore.extractFirstApiKey(raw).isNotEmpty()
    }

    fun apiKeysRaw(context: Context): String = when (this) {
        QWEN -> SettingsStore.qwenApiKey(context)
        GEMINI -> SettingsStore.apiKeysRaw(context)
    }

    fun saveApiKeys(context: Context, raw: String) = when (this) {
        QWEN -> SettingsStore.saveQwenApiKey(context, raw)
        GEMINI -> SettingsStore.saveApiKeys(context, raw)
    }

    fun endpointSetting(context: Context): String = when (this) {
        QWEN -> SettingsStore.qwenWorkspaceHost(context)
        GEMINI -> SettingsStore.baseUrl(context)
    }

    fun saveEndpoint(context: Context, raw: String) = when (this) {
        QWEN -> SettingsStore.saveQwenWorkspaceHost(context, raw)
        GEMINI -> SettingsStore.saveBaseUrl(context, raw.trim())
    }

    fun probe(endpointSetting: String, rawKey: String): String = when (this) {
        QWEN -> QwenLiveClient.probeLive(endpointSetting, rawKey.trim())
        GEMINI -> GeminiLiveClient.probeLive(endpointSetting, SettingsStore.extractFirstApiKey(rawKey))
    }

    /** 权限流程开始前加载一次；之后连接和重连只使用返回的不可变配置。 */
    fun freeze(context: Context, prompt: String, targetLang: String, manualContext: String): LiveTranslationConfig {
        val echo = SettingsStore.echoTargetLanguage(context)
        val rotateMs = if (supportsConnectionTuning) SettingsStore.rotateSeconds(context) * 1000L
            else QwenLiveClient.ROTATE_AFTER_MS
        val phrases = if (supportsPhraseHints) QwenSessionHints.parse(manualContext) else emptyMap()
        val endpoint = when (this) {
            QWEN -> QwenLiveClient.buildWebSocketUrl(endpointSetting(context))
            GEMINI -> endpointSetting(context)
        }
        val setup = when (this) {
            QWEN -> QwenLiveClient.buildSetupJson(targetLang, phrases)
            GEMINI -> GeminiLiveClient.buildSetupJson(targetLang = targetLang, echoTargetLanguage = echo, prompt = prompt)
        }
        return LiveTranslationConfig(
            provider = this,
            endpoint = endpoint,
            keysEnc = SettingsStore.liveApiKeysEncrypted(context, this),
            targetLanguageCode = targetLang,
            prompt = prompt,
            echoTargetLanguage = echo,
            rotateAfterMs = rotateMs,
            setupJson = setup,
            phrases = phrases,
        )
    }

    fun createClient(config: LiveTranslationConfig, listener: LiveTranslationClient.Listener): LiveTranslationClient {
        require(config.provider == this)
        val raw = KeystoreCrypto.decrypt(config.keysEnc)
        val keys = when (this) {
            QWEN -> listOf(raw.trim()).filter { it.isNotEmpty() }
            GEMINI -> raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        }
        require(keys.isNotEmpty()) { "未配置 API Key" }
        return when (this) {
            QWEN -> {
                StatusBus.currentKeyLabel = "Qwen"
                QwenLiveClient(config.endpoint, keys.first(), config.targetLanguageCode, listener,
                    phrases = config.phrases, setupJson = config.setupJson)
            }
            GEMINI -> GeminiLiveClient(
                keyProvider = {
                    keys.random().also { key ->
                        StatusBus.currentKeyLabel = "Gemini key#${keys.indexOf(key) + 1}/${keys.size}"
                    }
                },
                baseUrl = config.endpoint,
                prompt = config.prompt,
                targetLang = config.targetLanguageCode,
                echoTargetLanguage = config.echoTargetLanguage,
                rotateAfterMs = config.rotateAfterMs,
                listener = listener,
                setupJson = config.setupJson,
            )
        }
    }
}

/** Key 始终只以原加密值跨 Activity / Service 传递，实际 setup 同时冻结。 */
data class LiveTranslationConfig(
    val provider: LiveTranslationProvider,
    val endpoint: String,
    val keysEnc: String,
    val targetLanguageCode: String,
    val prompt: String,
    val echoTargetLanguage: Boolean,
    val rotateAfterMs: Long,
    val setupJson: String,
    val phrases: Map<String, String> = emptyMap(),
)
