package com.shounak.localmeshai.utils

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class AppSettingsData(
    val enableDarkMode: Boolean = true,
    val enableDynamicThemes: Boolean = true,
    val customTextColorArgb: Int? = null,
    val customColorSwatches: List<Int> = emptyList(),
    val chatBackgroundMode: String = AppSettings.CHAT_BG_AURORA,
    val chatBackgroundPath: String = "",
    val chatBackgroundDim: Float = AppSettings.DEFAULT_CHAT_BG_DIM,
    val chatBackgroundBlurDp: Float = AppSettings.DEFAULT_CHAT_BG_BLUR_DP,
    val pauseBackgroundWhenTypingOrBusy: Boolean = false,
    val enableTelemetryBar: Boolean = true,
    val showThermalGuard: Boolean = true,
    val showRamGuard: Boolean = true,
    val enableSuggestionPills: Boolean = false,
    val enablePersonaPresets: Boolean = true,
    val enableSolusBench: Boolean = true,
    val enableAutoHideBottomBar: Boolean = false,
    val autoUnloadMinutes: Int = 5,
    val huggingFaceToken: String = "",
    val autoCheckUpdates: Boolean = true,
    val llamaBackendPreference: String = "AUTO",
    val cpuThreadsOverride: Int = 0, // 0 = Auto (previous default)
    val cpuBatchThreadsOverride: Int = 0, // 0 = Match decode / Auto
    val enableToolCalling: Boolean = false,
    val warmupAfterLoading: Boolean = false,
    val runModelsInBackground: Boolean = false,
    val enabledToolSkills: Set<String> = emptySet(),
    val customToolSkills: String = "[]",
    val enableRag: Boolean = false,
    val enableVlmEnhancedRag: Boolean = true,
    val ragTopK: Int = 3,
    val ragMinSimilarity: Float = 0.35f,
    /** RAG embedder: "universal-fnv1a-384" (built-in lexical) or an EmbeddingModels id. */
    val ragEmbeddingModel: String = "universal-fnv1a-384",
    /** User chose "Later" on the Model Manager's document-search model card. */
    val embeddingModelPromptSkipped: Boolean = false,
    val enablePersistentMemory: Boolean = true,
    val autoExtractMemories: Boolean = true,
    val selectedPersonaId: String = "default",
    // Web Search
    val enableWebSearch: Boolean = false,
    val webSearchProvider: String = "DuckDuckGo",
    val braveApiKey: String = "",
    val tavilyApiKey: String = "",
    // Chat Defaults
    val defaultTemperature: Float = 0.7f,
    val defaultTopP: Float = 0.90f,
    val defaultTopK: Int = 40,
    val defaultMaxLength: Int = 0, // 0 = Auto
    val compactAutomaticallyAt: Int = 0, // 0 = Off
    val readEveryAnswerAloud: Boolean = false,
    val ttsVoice: String = "F2", // "F2" (Female) or "M2" (Male)
    val ttsSpeed: Float = 1.0f, // 1.0x, 1.25x, 1.5x
    val enableVoiceLiveHighlight: Boolean = true,
    // Local OpenAI-Compatible API Server
    val localApiEnabled: Boolean = false,
    val localApiAllowLan: Boolean = false,
    val localApiPort: Int = com.shounak.localmeshai.models.state.DEFAULT_LOCAL_API_PORT,
    val localApiBearerToken: String = "",
    // Model Context Protocol (MCP) Client
    val mcpEnabled: Boolean = false,
    val mcpEndpointsJson: String = "[]",
    val approvedMcpTools: Set<String> = emptySet(),
    // Ask for Allow/Deny in the chat before MCP, JavaScript, web search or image tools run
    val askBeforeSensitiveTools: Boolean = true,
    // Comma separated names of enabled SKILL.md packages (installed under filesDir/skills)
    val enabledSkillPackages: String = "",
    // USB serial, USB drive (SAF) and Bluetooth LE tools; every call still shows a permission card
    val enableHardwareTools: Boolean = false,
    val enableSelfLearning: Boolean = false,
    // Starter profile chosen at first launch: "" = not asked yet, "none" = skipped, otherwise the pack id
    val starterProfileId: String = ""
)

class AppSettings internal constructor(
    private val prefs: SharedPreferences,
    private val tokenStore: HuggingFaceTokenStore = HuggingFaceTokenStore(prefs)
) {
    constructor(context: Context) : this(context.applicationContext.getSharedPreferences("app_settings", Context.MODE_PRIVATE))

    private val braveKeyStore = EncryptedPrefStore(prefs, KEY_BRAVE_API_KEY_ENC, KEY_BRAVE_API_KEY, tokenStore.cipher)
    private val tavilyKeyStore = EncryptedPrefStore(prefs, KEY_TAVILY_API_KEY_ENC, KEY_TAVILY_API_KEY, tokenStore.cipher)
    private val localApiTokenStore = EncryptedPrefStore(prefs, KEY_LOCAL_API_BEARER_TOKEN_ENC, KEY_LOCAL_API_BEARER_TOKEN, tokenStore.cipher)
    private val mcpEndpointsStore = EncryptedPrefStore(prefs, KEY_MCP_ENDPOINTS_JSON_ENC, KEY_MCP_ENDPOINTS_JSON, tokenStore.cipher)

    private val _settings = MutableStateFlow(loadSettings())
    val settings: StateFlow<AppSettingsData> = _settings.asStateFlow()

    private fun loadSettings(): AppSettingsData {
        return AppSettingsData(
            enableDarkMode = prefs.getBoolean(KEY_DARK_MODE, true),
            enableDynamicThemes = prefs.getBoolean(KEY_DYNAMIC_THEMES, true),
            customTextColorArgb = if (prefs.contains(KEY_CUSTOM_TEXT_COLOR_ARGB)) {
                prefs.getInt(KEY_CUSTOM_TEXT_COLOR_ARGB, 0) or OPAQUE_ALPHA_MASK
            } else {
                null
            },
            customColorSwatches = decodeColorSwatches(prefs.getString(KEY_CUSTOM_COLOR_SWATCHES, "")),
            chatBackgroundMode = normalizeChatBackgroundMode(prefs.getString(KEY_CHAT_BG_MODE, CHAT_BG_AURORA)),
            chatBackgroundPath = prefs.getString(KEY_CHAT_BG_PATH, "")?.trim().orEmpty(),
            chatBackgroundDim = normalizeChatBackgroundDim(prefs.getFloat(KEY_CHAT_BG_DIM, DEFAULT_CHAT_BG_DIM)),
            chatBackgroundBlurDp = normalizeChatBackgroundBlurDp(prefs.getFloat(KEY_CHAT_BG_BLUR_DP, DEFAULT_CHAT_BG_BLUR_DP)),
            pauseBackgroundWhenTypingOrBusy = prefs.getBoolean(KEY_PAUSE_BG_ON_TYPING, false),
            enableTelemetryBar = prefs.getBoolean(KEY_TELEMETRY_BAR, true),
            showThermalGuard = prefs.getBoolean(KEY_THERMAL_GUARD, true),
            showRamGuard = prefs.getBoolean(KEY_RAM_GUARD, true),
            enableSuggestionPills = prefs.getBoolean(KEY_SUGGESTION_PILLS, false),
            enablePersonaPresets = prefs.getBoolean(KEY_PERSONA_PRESETS, true),
            enableSolusBench = prefs.getBoolean(KEY_SOLUS_BENCH, true),
            enableAutoHideBottomBar = prefs.getBoolean(KEY_AUTO_HIDE_BOTTOM_BAR, false),
            autoUnloadMinutes = prefs.getInt(KEY_AUTO_UNLOAD_MINS, 5),
            huggingFaceToken = tokenStore.read(),
            autoCheckUpdates = prefs.getBoolean(KEY_AUTO_CHECK_UPDATES, true),
            llamaBackendPreference = prefs.getString(KEY_LLAMA_BACKEND_PREF, "AUTO")?.let {
                if (it.uppercase() in listOf("AUTO", "NPU", "CPU", "VULKAN")) it.uppercase() else "AUTO"
            } ?: "AUTO",
            cpuThreadsOverride = prefs.getInt(KEY_CPU_THREADS_OVERRIDE, 0).let {
                val maxCores = maxOf(1, Runtime.getRuntime().availableProcessors())
                if (it <= 0) 0 else it.coerceIn(1, maxCores)
            },
            cpuBatchThreadsOverride = prefs.getInt(KEY_CPU_BATCH_THREADS_OVERRIDE, 0).let {
                val maxCores = maxOf(1, Runtime.getRuntime().availableProcessors())
                if (it <= 0) 0 else it.coerceIn(1, maxCores)
            },
            enableToolCalling = prefs.getBoolean(KEY_ENABLE_TOOL_CALLING, false),
            warmupAfterLoading = prefs.getBoolean("warmup_after_loading", false),
            runModelsInBackground = prefs.getBoolean(KEY_RUN_MODELS_IN_BACKGROUND, false),
            enabledToolSkills = prefs.getStringSet(KEY_TOOL_SKILLS, emptySet())?.toSet().orEmpty(),
            customToolSkills = prefs.getString(KEY_CUSTOM_SKILLS, "[]")?.takeIf {
                runCatching { com.shounak.localmeshai.ai.tools.CustomSkillCodec.decode(it) }.isSuccess
            } ?: "[]",
            enableRag = prefs.getBoolean(KEY_ENABLE_RAG, false),
            enableVlmEnhancedRag = prefs.getBoolean(KEY_ENABLE_VLM_ENHANCED_RAG, true),
            ragTopK = prefs.getInt(KEY_RAG_TOP_K, 3),
            ragMinSimilarity = prefs.getFloat(KEY_RAG_MIN_SIMILARITY, 0.35f).let {
                if (it.isFinite() && it in 0.25f..1f) it else 0.35f
            },
            ragEmbeddingModel = prefs.getString(KEY_RAG_EMBEDDING_MODEL, null) ?: "universal-fnv1a-384",
            embeddingModelPromptSkipped = prefs.getBoolean(KEY_EMBEDDING_PROMPT_SKIPPED, false),
            enablePersistentMemory = prefs.getBoolean(KEY_ENABLE_PERSISTENT_MEMORY, true),
            autoExtractMemories = prefs.getBoolean(KEY_AUTO_EXTRACT_MEMORIES, true),
            selectedPersonaId = prefs.getString(KEY_SELECTED_PERSONA, "default") ?: "default",
            enableWebSearch = prefs.getBoolean(KEY_ENABLE_WEB_SEARCH, false),
            webSearchProvider = prefs.getString(KEY_WEB_SEARCH_PROVIDER, "DuckDuckGo") ?: "DuckDuckGo",
            braveApiKey = braveKeyStore.read(),
            tavilyApiKey = tavilyKeyStore.read(),
            defaultTemperature = prefs.getFloat(KEY_DEFAULT_TEMPERATURE, 0.7f),
            defaultTopP = prefs.getFloat(KEY_DEFAULT_TOP_P, 0.90f),
            defaultTopK = prefs.getInt(KEY_DEFAULT_TOP_K, 40),
            defaultMaxLength = prefs.getInt(KEY_DEFAULT_MAX_LENGTH, 0),
            compactAutomaticallyAt = prefs.getInt(KEY_COMPACT_AUTOMATICALLY_AT, 0),
            readEveryAnswerAloud = prefs.getBoolean(KEY_READ_EVERY_ANSWER_ALOUD, false),
            ttsVoice = prefs.getString(KEY_TTS_VOICE, "F2") ?: "F2",
            ttsSpeed = prefs.getFloat(KEY_TTS_SPEED, 1.0f),
            enableVoiceLiveHighlight = prefs.getBoolean(KEY_ENABLE_VOICE_LIVE_HIGHLIGHT, true),
            localApiEnabled = prefs.getBoolean(KEY_LOCAL_API_ENABLED, false),
            localApiAllowLan = prefs.getBoolean(KEY_LOCAL_API_ALLOW_LAN, false),
            localApiPort = prefs.getInt(
                KEY_LOCAL_API_PORT,
                com.shounak.localmeshai.models.state.DEFAULT_LOCAL_API_PORT
            ).coerceIn(
                com.shounak.localmeshai.models.state.MIN_LOCAL_API_PORT,
                com.shounak.localmeshai.models.state.MAX_LOCAL_API_PORT
            ),
            localApiBearerToken = localApiTokenStore.read().ifBlank {
                com.shounak.localmeshai.models.state.LocalApiTokenGenerator.generateBearerToken().also { generated ->
                    runCatching { localApiTokenStore.write(generated) }
                }
            },
            mcpEnabled = prefs.getBoolean(KEY_MCP_ENABLED, false),
            mcpEndpointsJson = mcpEndpointsStore.read("[]").takeIf {
                runCatching { com.shounak.localmeshai.models.state.McpConfigCodec.decode(it) }.isSuccess
            } ?: "[]",
            approvedMcpTools = prefs.getStringSet(KEY_APPROVED_MCP_TOOLS, emptySet())?.toSet().orEmpty(),
            askBeforeSensitiveTools = prefs.getBoolean(KEY_ASK_BEFORE_SENSITIVE_TOOLS, true),
            enableHardwareTools = prefs.getBoolean(KEY_ENABLE_HARDWARE_TOOLS, false),
            enableSelfLearning = prefs.getBoolean(KEY_ENABLE_SELF_LEARNING, false),
            starterProfileId = (prefs.getString(KEY_STARTER_PROFILE_ID, "") ?: "").takeIf { it.length <= 32 }.orEmpty(),
            enabledSkillPackages = com.shounak.localmeshai.ai.tools.SkillPackageFormat.encodeEnabled(
                com.shounak.localmeshai.ai.tools.SkillPackageFormat.parseEnabled(prefs.getString(KEY_ENABLED_SKILL_PACKAGES, "") ?: ""))
        )
    }

    @Synchronized fun updateSettings(transform: (AppSettingsData) -> AppSettingsData) {
        val previous = _settings.value
        val updated = transform(previous).let {
            val normalizedSkills = if (it.enabledToolSkills == previous.enabledToolSkills) {
                previous.enabledToolSkills
            } else {
                it.enabledToolSkills.toSet().takeIf { skills ->
                    skills.size <= 64 && skills.all { id -> SKILL_ID_REGEX.matches(id) }
                } ?: run {
                    runCatching { android.util.Log.w("AppSettings", "Rejected invalid enabledToolSkills; preserving previous value") }
                    previous.enabledToolSkills
                }
            }
            val normalizedCustomSkills = if (it.customToolSkills == previous.customToolSkills) {
                previous.customToolSkills
            } else if (runCatching { com.shounak.localmeshai.ai.tools.CustomSkillCodec.decode(it.customToolSkills) }.isSuccess) {
                it.customToolSkills
            } else {
                runCatching { android.util.Log.w("AppSettings", "Rejected malformed customToolSkills; preserving previous value") }
                previous.customToolSkills
            }
            val normalizedMcp = if (it.mcpEndpointsJson == previous.mcpEndpointsJson) {
                previous.mcpEndpointsJson
            } else if (runCatching { com.shounak.localmeshai.models.state.McpConfigCodec.decode(it.mcpEndpointsJson) }.isSuccess) {
                it.mcpEndpointsJson
            } else {
                runCatching { android.util.Log.w("AppSettings", "Rejected malformed mcpEndpointsJson; preserving previous value") }
                previous.mcpEndpointsJson
            }
            it.copy(
                customTextColorArgb = it.customTextColorArgb?.let { argb -> argb or OPAQUE_ALPHA_MASK },
                customColorSwatches = it.customColorSwatches
                    .map { argb -> argb or OPAQUE_ALPHA_MASK }
                    .distinct()
                    .take(MAX_CUSTOM_COLOR_SWATCHES),
                chatBackgroundMode = normalizeChatBackgroundMode(it.chatBackgroundMode),
                chatBackgroundPath = it.chatBackgroundPath.trim(),
                chatBackgroundDim = normalizeChatBackgroundDim(it.chatBackgroundDim),
                chatBackgroundBlurDp = normalizeChatBackgroundBlurDp(it.chatBackgroundBlurDp),
                huggingFaceToken = it.huggingFaceToken.trim(),
                enabledToolSkills = normalizedSkills,
                customToolSkills = normalizedCustomSkills,
                mcpEndpointsJson = normalizedMcp,
                localApiPort = it.localApiPort.coerceIn(
                    com.shounak.localmeshai.models.state.MIN_LOCAL_API_PORT,
                    com.shounak.localmeshai.models.state.MAX_LOCAL_API_PORT
                ),
                localApiBearerToken = it.localApiBearerToken.trim().ifBlank {
                    com.shounak.localmeshai.models.state.LocalApiTokenGenerator.generateBearerToken()
                },
                approvedMcpTools = it.approvedMcpTools.toSet(),
                cpuThreadsOverride = if (it.cpuThreadsOverride <= 0) 0 else it.cpuThreadsOverride.coerceIn(1, maxOf(1, Runtime.getRuntime().availableProcessors())),
                cpuBatchThreadsOverride = if (it.cpuBatchThreadsOverride <= 0) 0 else it.cpuBatchThreadsOverride.coerceIn(1, maxOf(1, Runtime.getRuntime().availableProcessors()))
            )
        }
        if (updated == previous) return
        if (updated.huggingFaceToken != previous.huggingFaceToken) tokenStore.write(updated.huggingFaceToken)
        if (updated.braveApiKey != previous.braveApiKey) runCatching { braveKeyStore.write(updated.braveApiKey) }
        if (updated.tavilyApiKey != previous.tavilyApiKey) runCatching { tavilyKeyStore.write(updated.tavilyApiKey) }
        if (updated.localApiBearerToken != previous.localApiBearerToken) runCatching { localApiTokenStore.write(updated.localApiBearerToken) }
        if (updated.mcpEndpointsJson != previous.mcpEndpointsJson) runCatching { mcpEndpointsStore.write(updated.mcpEndpointsJson) }
        val editor = prefs.edit()
        var dirty = false
        if (updated.enableDarkMode != previous.enableDarkMode) { editor.putBoolean(KEY_DARK_MODE, updated.enableDarkMode); dirty = true }
        if (updated.enableDynamicThemes != previous.enableDynamicThemes) { editor.putBoolean(KEY_DYNAMIC_THEMES, updated.enableDynamicThemes); dirty = true }
        if (updated.customColorSwatches != previous.customColorSwatches) { editor.putString(KEY_CUSTOM_COLOR_SWATCHES, encodeColorSwatches(updated.customColorSwatches)); dirty = true }
        if (updated.chatBackgroundMode != previous.chatBackgroundMode) { editor.putString(KEY_CHAT_BG_MODE, updated.chatBackgroundMode); dirty = true }
        if (updated.chatBackgroundPath != previous.chatBackgroundPath) { editor.putString(KEY_CHAT_BG_PATH, updated.chatBackgroundPath); dirty = true }
        if (updated.chatBackgroundDim != previous.chatBackgroundDim) { editor.putFloat(KEY_CHAT_BG_DIM, updated.chatBackgroundDim); dirty = true }
        if (updated.chatBackgroundBlurDp != previous.chatBackgroundBlurDp) { editor.putFloat(KEY_CHAT_BG_BLUR_DP, updated.chatBackgroundBlurDp); dirty = true }
        if (updated.pauseBackgroundWhenTypingOrBusy != previous.pauseBackgroundWhenTypingOrBusy) { editor.putBoolean(KEY_PAUSE_BG_ON_TYPING, updated.pauseBackgroundWhenTypingOrBusy); dirty = true }
        if (updated.enableTelemetryBar != previous.enableTelemetryBar) { editor.putBoolean(KEY_TELEMETRY_BAR, updated.enableTelemetryBar); dirty = true }
        if (updated.showThermalGuard != previous.showThermalGuard) { editor.putBoolean(KEY_THERMAL_GUARD, updated.showThermalGuard); dirty = true }
        if (updated.showRamGuard != previous.showRamGuard) { editor.putBoolean(KEY_RAM_GUARD, updated.showRamGuard); dirty = true }
        if (updated.enableSuggestionPills != previous.enableSuggestionPills) { editor.putBoolean(KEY_SUGGESTION_PILLS, updated.enableSuggestionPills); dirty = true }
        if (updated.enablePersonaPresets != previous.enablePersonaPresets) { editor.putBoolean(KEY_PERSONA_PRESETS, updated.enablePersonaPresets); dirty = true }
        if (updated.enableSolusBench != previous.enableSolusBench) { editor.putBoolean(KEY_SOLUS_BENCH, updated.enableSolusBench); dirty = true }
        if (updated.enableAutoHideBottomBar != previous.enableAutoHideBottomBar) { editor.putBoolean(KEY_AUTO_HIDE_BOTTOM_BAR, updated.enableAutoHideBottomBar); dirty = true }
        if (updated.autoUnloadMinutes != previous.autoUnloadMinutes) { editor.putInt(KEY_AUTO_UNLOAD_MINS, updated.autoUnloadMinutes); dirty = true }
        if (updated.autoCheckUpdates != previous.autoCheckUpdates) { editor.putBoolean(KEY_AUTO_CHECK_UPDATES, updated.autoCheckUpdates); dirty = true }
        if (updated.llamaBackendPreference != previous.llamaBackendPreference) { editor.putString(KEY_LLAMA_BACKEND_PREF, updated.llamaBackendPreference); dirty = true }
        if (updated.cpuThreadsOverride != previous.cpuThreadsOverride) { editor.putInt(KEY_CPU_THREADS_OVERRIDE, updated.cpuThreadsOverride); dirty = true }
        if (updated.cpuBatchThreadsOverride != previous.cpuBatchThreadsOverride) { editor.putInt(KEY_CPU_BATCH_THREADS_OVERRIDE, updated.cpuBatchThreadsOverride); dirty = true }
        if (updated.enableToolCalling != previous.enableToolCalling) { editor.putBoolean(KEY_ENABLE_TOOL_CALLING, updated.enableToolCalling); dirty = true }
        if (updated.warmupAfterLoading != previous.warmupAfterLoading) { editor.putBoolean("warmup_after_loading", updated.warmupAfterLoading); dirty = true }
        if (updated.runModelsInBackground != previous.runModelsInBackground) { editor.putBoolean(KEY_RUN_MODELS_IN_BACKGROUND, updated.runModelsInBackground); dirty = true }
        if (updated.enabledToolSkills != previous.enabledToolSkills) { editor.putStringSet(KEY_TOOL_SKILLS, updated.enabledToolSkills.toSet()); dirty = true }
        if (updated.customToolSkills != previous.customToolSkills) { editor.putString(KEY_CUSTOM_SKILLS, updated.customToolSkills); dirty = true }
        if (updated.enabledSkillPackages != previous.enabledSkillPackages) { editor.putString(KEY_ENABLED_SKILL_PACKAGES, updated.enabledSkillPackages); dirty = true }
        if (updated.askBeforeSensitiveTools != previous.askBeforeSensitiveTools) { editor.putBoolean(KEY_ASK_BEFORE_SENSITIVE_TOOLS, updated.askBeforeSensitiveTools); dirty = true }
        if (updated.enableHardwareTools != previous.enableHardwareTools) { editor.putBoolean(KEY_ENABLE_HARDWARE_TOOLS, updated.enableHardwareTools); dirty = true }
        if (updated.enableSelfLearning != previous.enableSelfLearning) { editor.putBoolean(KEY_ENABLE_SELF_LEARNING, updated.enableSelfLearning); dirty = true }
        if (updated.starterProfileId != previous.starterProfileId) { editor.putString(KEY_STARTER_PROFILE_ID, updated.starterProfileId.take(32)); dirty = true }
        if (updated.enableRag != previous.enableRag) { editor.putBoolean(KEY_ENABLE_RAG, updated.enableRag); dirty = true }
        if (updated.enableVlmEnhancedRag != previous.enableVlmEnhancedRag) { editor.putBoolean(KEY_ENABLE_VLM_ENHANCED_RAG, updated.enableVlmEnhancedRag); dirty = true }
        if (updated.ragTopK != previous.ragTopK) { editor.putInt(KEY_RAG_TOP_K, updated.ragTopK); dirty = true }
        if (updated.ragMinSimilarity != previous.ragMinSimilarity) { editor.putFloat(KEY_RAG_MIN_SIMILARITY, updated.ragMinSimilarity); dirty = true }
        if (updated.ragEmbeddingModel != previous.ragEmbeddingModel) { editor.putString(KEY_RAG_EMBEDDING_MODEL, updated.ragEmbeddingModel); dirty = true }
        if (updated.embeddingModelPromptSkipped != previous.embeddingModelPromptSkipped) { editor.putBoolean(KEY_EMBEDDING_PROMPT_SKIPPED, updated.embeddingModelPromptSkipped); dirty = true }
        if (updated.enablePersistentMemory != previous.enablePersistentMemory) { editor.putBoolean(KEY_ENABLE_PERSISTENT_MEMORY, updated.enablePersistentMemory); dirty = true }
        if (updated.autoExtractMemories != previous.autoExtractMemories) { editor.putBoolean(KEY_AUTO_EXTRACT_MEMORIES, updated.autoExtractMemories); dirty = true }
        if (updated.selectedPersonaId != previous.selectedPersonaId) { editor.putString(KEY_SELECTED_PERSONA, updated.selectedPersonaId); dirty = true }
        if (updated.enableWebSearch != previous.enableWebSearch) { editor.putBoolean(KEY_ENABLE_WEB_SEARCH, updated.enableWebSearch); dirty = true }
        if (updated.webSearchProvider != previous.webSearchProvider) { editor.putString(KEY_WEB_SEARCH_PROVIDER, updated.webSearchProvider); dirty = true }
        if (updated.defaultTemperature != previous.defaultTemperature) { editor.putFloat(KEY_DEFAULT_TEMPERATURE, updated.defaultTemperature); dirty = true }
        if (updated.defaultTopP != previous.defaultTopP) { editor.putFloat(KEY_DEFAULT_TOP_P, updated.defaultTopP); dirty = true }
        if (updated.defaultTopK != previous.defaultTopK) { editor.putInt(KEY_DEFAULT_TOP_K, updated.defaultTopK); dirty = true }
        if (updated.defaultMaxLength != previous.defaultMaxLength) { editor.putInt(KEY_DEFAULT_MAX_LENGTH, updated.defaultMaxLength); dirty = true }
        if (updated.compactAutomaticallyAt != previous.compactAutomaticallyAt) { editor.putInt(KEY_COMPACT_AUTOMATICALLY_AT, updated.compactAutomaticallyAt); dirty = true }
        if (updated.readEveryAnswerAloud != previous.readEveryAnswerAloud) { editor.putBoolean(KEY_READ_EVERY_ANSWER_ALOUD, updated.readEveryAnswerAloud); dirty = true }
        if (updated.ttsVoice != previous.ttsVoice) { editor.putString(KEY_TTS_VOICE, updated.ttsVoice); dirty = true }
        if (updated.ttsSpeed != previous.ttsSpeed) { editor.putFloat(KEY_TTS_SPEED, updated.ttsSpeed); dirty = true }
        if (updated.enableVoiceLiveHighlight != previous.enableVoiceLiveHighlight) { editor.putBoolean(KEY_ENABLE_VOICE_LIVE_HIGHLIGHT, updated.enableVoiceLiveHighlight); dirty = true }
        if (updated.localApiEnabled != previous.localApiEnabled) { editor.putBoolean(KEY_LOCAL_API_ENABLED, updated.localApiEnabled); dirty = true }
        if (updated.localApiAllowLan != previous.localApiAllowLan) { editor.putBoolean(KEY_LOCAL_API_ALLOW_LAN, updated.localApiAllowLan); dirty = true }
        if (updated.localApiPort != previous.localApiPort) { editor.putInt(KEY_LOCAL_API_PORT, updated.localApiPort); dirty = true }
        if (updated.mcpEnabled != previous.mcpEnabled) { editor.putBoolean(KEY_MCP_ENABLED, updated.mcpEnabled); dirty = true }
        if (updated.approvedMcpTools != previous.approvedMcpTools) { editor.putStringSet(KEY_APPROVED_MCP_TOOLS, updated.approvedMcpTools.toSet()); dirty = true }
        if (updated.customTextColorArgb != previous.customTextColorArgb) {
            if (updated.customTextColorArgb != null) editor.putInt(KEY_CUSTOM_TEXT_COLOR_ARGB, updated.customTextColorArgb)
            else editor.remove(KEY_CUSTOM_TEXT_COLOR_ARGB)
            dirty = true
        }
        if (dirty) editor.apply()
        _settings.value = updated
    }

    @Synchronized fun regenerateLocalApiBearerToken(): String {
        val next = com.shounak.localmeshai.models.state.LocalApiTokenGenerator.generateBearerToken()
        updateSettings { it.copy(localApiBearerToken = next) }
        return next
    }

    fun setEnableVoiceLiveHighlight(enabled: Boolean) {
        updateSettings { it.copy(enableVoiceLiveHighlight = enabled) }
    }

    /** Every fresh app launch starts on Auto until the user picks a backend or opens an older chat. */
    @Synchronized internal fun resetBackendPreferenceToAutoForLaunch() {
        if (_settings.value.llamaBackendPreference != "AUTO" ||
            prefs.getString(KEY_LLAMA_BACKEND_PREF, "AUTO") != "AUTO"
        ) {
            prefs.edit().putString(KEY_LLAMA_BACKEND_PREF, "AUTO").apply()
            _settings.value = _settings.value.copy(llamaBackendPreference = "AUTO")
        }
    }

    /** Called off the UI thread before retiring the previous persisted RAG index. */
    @Suppress("UseKtx") // A checked, synchronous commit is required at this migration boundary.
    @Synchronized internal fun commitEmbeddingModel(modelId: String) {
        check(prefs.edit().putString(KEY_RAG_EMBEDDING_MODEL, modelId).commit()) {
            "Could not save document search model selection"
        }
        _settings.value = _settings.value.copy(ragEmbeddingModel = modelId)
    }

    companion object {
        const val CHAT_BG_AURORA = "AURORA"
        const val CHAT_BG_IMAGE = "IMAGE"
        const val CHAT_BG_GIF = "GIF"
        const val DEFAULT_CHAT_BG_DIM = 0.45f
        const val MIN_CHAT_BG_DIM = 0f
        const val MAX_CHAT_BG_DIM = 0.85f
        const val DEFAULT_CHAT_BG_BLUR_DP = 0f
        const val MIN_CHAT_BG_BLUR_DP = 0f
        const val MAX_CHAT_BG_BLUR_DP = 24f
        const val MAX_CUSTOM_COLOR_SWATCHES = 24
        internal const val OPAQUE_ALPHA_MASK = 0xFF000000.toInt()

        internal fun parseHexColorRgb(raw: String): Int? {
            val cleaned = raw.trim().removePrefix("#")
            if (cleaned.length != 6) return null
            val rgb = cleaned.toIntOrNull(16) ?: return null
            return rgb or OPAQUE_ALPHA_MASK
        }

        internal fun formatHexColorRgb(argb: Int): String {
            return String.format(java.util.Locale.US, "#%06X", argb and 0x00FFFFFF)
        }

        internal fun encodeColorSwatches(swatches: List<Int>): String {
            return swatches
                .map { it or OPAQUE_ALPHA_MASK }
                .distinct()
                .take(MAX_CUSTOM_COLOR_SWATCHES)
                .joinToString(",") { formatHexColorRgb(it) }
        }

        internal fun decodeColorSwatches(raw: String?): List<Int> {
            if (raw.isNullOrBlank()) return emptyList()
            return raw.split(',')
                .mapNotNull(::parseHexColorRgb)
                .distinct()
                .take(MAX_CUSTOM_COLOR_SWATCHES)
        }

        internal fun normalizeChatBackgroundMode(raw: String?): String {
            return when (raw?.trim()?.uppercase()) {
                CHAT_BG_IMAGE -> CHAT_BG_IMAGE
                CHAT_BG_GIF -> CHAT_BG_GIF
                else -> CHAT_BG_AURORA
            }
        }

        internal fun normalizeChatBackgroundDim(raw: Float): Float {
            return if (raw.isFinite()) raw.coerceIn(MIN_CHAT_BG_DIM, MAX_CHAT_BG_DIM) else DEFAULT_CHAT_BG_DIM
        }

        internal fun normalizeChatBackgroundBlurDp(raw: Float): Float {
            return if (raw.isFinite()) raw.coerceIn(MIN_CHAT_BG_BLUR_DP, MAX_CHAT_BG_BLUR_DP) else DEFAULT_CHAT_BG_BLUR_DP
        }

        private const val KEY_DARK_MODE = "enable_dark_mode"
        private const val KEY_DYNAMIC_THEMES = "enable_dynamic_themes"
        private const val KEY_CUSTOM_TEXT_COLOR_ARGB = "custom_text_color_argb"
        private const val KEY_CUSTOM_COLOR_SWATCHES = "custom_color_swatches"
        private const val KEY_CHAT_BG_MODE = "chat_background_mode"
        private const val KEY_CHAT_BG_PATH = "chat_background_path"
        private const val KEY_CHAT_BG_DIM = "chat_background_dim"
        private const val KEY_CHAT_BG_BLUR_DP = "chat_background_blur_dp"
        private const val KEY_PAUSE_BG_ON_TYPING = "pause_background_when_typing_or_busy"
        private const val KEY_TELEMETRY_BAR = "enable_telemetry_bar"
        private const val KEY_THERMAL_GUARD = "show_thermal_guard"
        private const val KEY_RAM_GUARD = "show_ram_guard"
        private const val KEY_SUGGESTION_PILLS = "enable_suggestion_pills"
        private const val KEY_PERSONA_PRESETS = "enable_persona_presets"
        private const val KEY_SOLUS_BENCH = "enable_solus_bench"
        private const val KEY_AUTO_HIDE_BOTTOM_BAR = "auto_hide_bottom_bar"
        internal const val KEY_AUTO_UNLOAD_MINS = "auto_unload_minutes"
        private const val KEY_AUTO_CHECK_UPDATES = "auto_check_updates"
        private const val KEY_LLAMA_BACKEND_PREF = "llama_backend_pref"
        internal const val KEY_CPU_THREADS_OVERRIDE = "cpu_threads_override"
        internal const val KEY_CPU_BATCH_THREADS_OVERRIDE = "cpu_batch_threads_override"
        private const val KEY_ENABLE_TOOL_CALLING = "enable_tool_calling"
        private const val KEY_RUN_MODELS_IN_BACKGROUND = "run_models_in_background"
        private const val KEY_TOOL_SKILLS = "enabled_tool_skills"
        private const val KEY_CUSTOM_SKILLS = "custom_tool_skills"
        private const val KEY_ENABLED_SKILL_PACKAGES = "enabled_skill_packages"
        private const val KEY_ENABLE_RAG = "enable_rag"
        private const val KEY_ENABLE_VLM_ENHANCED_RAG = "enable_vlm_enhanced_rag"
        private const val KEY_RAG_TOP_K = "rag_top_k"
        private const val KEY_RAG_MIN_SIMILARITY = "rag_min_similarity"
        private const val KEY_RAG_EMBEDDING_MODEL = "rag_embedding_model"
        private const val KEY_EMBEDDING_PROMPT_SKIPPED = "embedding_model_prompt_skipped"
        private const val KEY_ENABLE_PERSISTENT_MEMORY = "enable_persistent_memory"
        private const val KEY_AUTO_EXTRACT_MEMORIES = "auto_extract_memories"
        private const val KEY_SELECTED_PERSONA = "selected_persona"
        private const val KEY_ENABLE_WEB_SEARCH = "enable_web_search"
        private const val KEY_WEB_SEARCH_PROVIDER = "web_search_provider"
        private const val KEY_BRAVE_API_KEY = "brave_api_key"
        private const val KEY_TAVILY_API_KEY = "tavily_api_key"
        private const val KEY_DEFAULT_TEMPERATURE = "default_temperature"
        private const val KEY_DEFAULT_TOP_P = "default_top_p"
        private const val KEY_DEFAULT_TOP_K = "default_top_k"
        private const val KEY_DEFAULT_MAX_LENGTH = "default_max_length"
        private const val KEY_COMPACT_AUTOMATICALLY_AT = "compact_automatically_at"
        private const val KEY_READ_EVERY_ANSWER_ALOUD = "read_every_answer_aloud"
        private const val KEY_TTS_VOICE = "tts_voice"
        private const val KEY_TTS_SPEED = "tts_speed"
        private const val KEY_ENABLE_VOICE_LIVE_HIGHLIGHT = "enable_voice_live_highlight"
        private const val KEY_LOCAL_API_ENABLED = "local_api_enabled"
        private const val KEY_LOCAL_API_ALLOW_LAN = "local_api_allow_lan"
        private const val KEY_LOCAL_API_PORT = "local_api_port"
        private const val KEY_LOCAL_API_BEARER_TOKEN = "local_api_bearer_token"
        private const val KEY_LOCAL_API_BEARER_TOKEN_ENC = "local_api_bearer_token_encrypted_v1"
        private const val KEY_BRAVE_API_KEY_ENC = "brave_api_key_encrypted_v1"
        private const val KEY_TAVILY_API_KEY_ENC = "tavily_api_key_encrypted_v1"
        private const val KEY_MCP_ENABLED = "mcp_enabled"
        private const val KEY_MCP_ENDPOINTS_JSON = "mcp_endpoints_json"
        private const val KEY_MCP_ENDPOINTS_JSON_ENC = "mcp_endpoints_json_encrypted_v1"
        private const val KEY_APPROVED_MCP_TOOLS = "approved_mcp_tools"
        private const val KEY_ASK_BEFORE_SENSITIVE_TOOLS = "ask_before_sensitive_tools"
        private const val KEY_ENABLE_HARDWARE_TOOLS = "enable_hardware_tools"
        private const val KEY_ENABLE_SELF_LEARNING = "enable_self_learning"
        private const val KEY_STARTER_PROFILE_ID = "starter_profile_id"

        const val DEFAULT_TEMPERATURE = 0.7f
        const val DEFAULT_TOP_P = 0.90f
        const val DEFAULT_TOP_K = 40
        const val DEFAULT_MAX_LENGTH = 0
        const val DEFAULT_AUTO_UNLOAD_MINUTES = 5
        private val SKILL_ID_REGEX = Regex("[a-z][a-z0-9_]{0,63}")

        @Volatile
        private var INSTANCE: AppSettings? = null

        fun getInstance(context: Context): AppSettings {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: AppSettings(context).also {
                    it.resetBackendPreferenceToAutoForLaunch()
                    INSTANCE = it
                }
            }
        }
    }
}
