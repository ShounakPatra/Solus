package com.shounak.localmeshai.ai.voice

import android.app.ActivityManager
import android.content.Context
import android.content.SharedPreferences
import com.shounak.localmeshai.ai.hub.HubCompatibleModels
import com.shounak.localmeshai.ai.hub.HubSttCandidate
import com.shounak.localmeshai.utils.DeviceUtils
import com.shounak.localmeshai.utils.ModelMemoryAssessment
import java.io.File
import org.json.JSONArray
import org.json.JSONException

/** A speech-to-text model the user imported from a folder on the phone. */
data class LocalSttModel(val id: String, val name: String)

/**
 * Registry of selectable speech-to-text (Whisper) models: the built-in catalog entries plus
 * models imported from a local folder. The selection and language live in their own
 * SharedPreferences file so voice settings stay inside the voice package.
 */
object VoiceSttModels {
    const val TINY_EN_ID = VoiceModelCatalog.WHISPER_TINY_EN_ID
    const val LOCAL_ID_PREFIX = "local-"

    const val LANGUAGE_AUTO = "auto"
    const val LANGUAGE_SPANISH = "es"
    const val LANGUAGE_ENGLISH = "en"
    val LANGUAGE_CODES: List<String> = listOf(LANGUAGE_AUTO, LANGUAGE_SPANISH, LANGUAGE_ENGLISH)

    /** Large-v3-turbo is only offered as a fast-enough choice on devices with at least this much RAM. */
    private const val LARGE_MODEL_MIN_TOTAL_RAM_GB = 6.0
    /** Free RAM needed before large-v3-turbo may load (the brief's 1.5 GB floor). */
    private const val LARGE_MODEL_MIN_FREE_BYTES = 1_610_612_736L

    private const val PREFS_NAME = "voice_stt_models"
    private const val KEY_SELECTED_ID = "selected_stt_model_id"
    private const val KEY_LANGUAGE = "stt_language"
    private const val KEY_LOCAL_IDS = "local_stt_model_ids"
    private const val KEY_HUB_MODELS = "hub_stt_models"
    private fun localNameKey(id: String) = "local_stt_name_$id"

    /** Built-in models in the order the picker shows them. */
    val builtIn: List<VoiceModelSpec> = listOf(
        VoiceModelCatalog.WHISPER_TINY_EN,
        VoiceModelCatalog.WHISPER_BASE,
        VoiceModelCatalog.WHISPER_SMALL,
        VoiceModelCatalog.WHISPER_LARGE_V3_TURBO
    )

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** Label shown in the picker; the spec's own displayName is used for progress text. */
    fun menuLabel(spec: VoiceModelSpec): String = when (spec.id) {
        VoiceModelCatalog.WHISPER_TINY_EN_ID -> "Whisper Tiny EN (43 MB, English only)"
        VoiceModelCatalog.WHISPER_BASE_ID -> "Whisper Base (77 MB, multilingual)"
        VoiceModelCatalog.WHISPER_SMALL_ID -> "Whisper Small (250 MB, multilingual, better quality)"
        VoiceModelCatalog.WHISPER_LARGE_V3_TURBO_ID -> "Whisper large-v3-turbo (760 MB, best quality, slow on phones)"
        else -> spec.displayName
    }

    /** English-only models (Tiny EN and Hub `.en` repos) get no language picker. */
    fun isMultilingual(spec: VoiceModelSpec): Boolean = spec.id != TINY_EN_ID && !spec.id.endsWith(".en")

    fun localModels(context: Context): List<LocalSttModel> {
        val p = prefs(context)
        return p.getStringSet(KEY_LOCAL_IDS, emptySet()).orEmpty()
            .sorted()
            .mapNotNull { id -> p.getString(localNameKey(id), null)?.let { LocalSttModel(id, it) } }
    }

    /** Whisper ONNX repos from the Hugging Face Hub that the user picked from the browser. */
    fun hubModels(context: Context): List<HubSttCandidate> {
        val raw = prefs(context).getString(KEY_HUB_MODELS, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let(HubCompatibleModels::sttFromJson) }
        } catch (_: JSONException) {
            emptyList()
        }
    }

    /** Spec for a Hub repo: remote, so it downloads through the normal voice downloader (pinned at download). */
    fun hubSpec(candidate: HubSttCandidate): VoiceModelSpec = VoiceModelSpec(
        id = candidate.id,
        displayName = "HF: ${candidate.repoId}",
        repository = candidate.repoId,
        revision = "main",
        description = "Whisper ONNX from the Hugging Face Hub" +
            if (candidate.englishOnly) " (English only)." else " (multilingual).",
        artifacts = candidate.artifacts.map { artifact ->
            VoiceRemoteArtifact(
                id = "${candidate.id}_${artifact.localName}",
                relativeUrl = artifact.relativeUrl,
                localFileName = artifact.localName,
                expectedSizeBytes = artifact.sizeBytes,
                expectedSha256 = ""
            )
        },
        resolveHashesAtDownload = true
    )

    /** Built-in models first, then imported ones, then Hub repos. */
    fun allSpecs(context: Context): List<VoiceModelSpec> =
        builtIn + localModels(context).map { localSpec(context, it) } + hubModels(context).map { hubSpec(it) }

    fun specFor(context: Context, id: String): VoiceModelSpec? {
        builtIn.firstOrNull { it.id == id }?.let { return it }
        hubModels(context).firstOrNull { it.id == id }?.let { return hubSpec(it) }
        return localModels(context).firstOrNull { it.id == id }?.let { localSpec(context, it) }
    }

    /** Saves a Hub Whisper repo (replacing the same repo), selects it and notifies observers. */
    fun registerHub(context: Context, candidate: HubSttCandidate): VoiceModelSpec {
        val kept = hubModels(context).filterNot { it.id == candidate.id } + candidate
        val arr = JSONArray()
        kept.forEach { arr.put(HubCompatibleModels.sttToJson(it)) }
        prefs(context).edit()
            .putString(KEY_HUB_MODELS, arr.toString())
            .putString(KEY_SELECTED_ID, candidate.id)
            .apply()
        VoiceModelCatalog.notifyChanged()
        return hubSpec(candidate)
    }


    fun selectedId(context: Context): String =
        prefs(context).getString(KEY_SELECTED_ID, TINY_EN_ID)?.takeIf { it.isNotBlank() } ?: TINY_EN_ID

    /** The chosen model, or Tiny EN when the saved choice no longer exists. */
    fun selectedSpec(context: Context): VoiceModelSpec =
        resolveSelection(selectedId(context), allSpecs(context))

    /** Pure fallback rule: the spec whose id matches [savedId], otherwise Tiny EN. */
    internal fun resolveSelection(savedId: String?, specs: List<VoiceModelSpec>): VoiceModelSpec =
        specs.firstOrNull { it.id == savedId } ?: VoiceModelCatalog.WHISPER_TINY_EN

    /** Returns false when [id] does not name a known model. */
    fun select(context: Context, id: String): Boolean {
        if (specFor(context, id) == null) return false
        prefs(context).edit().putString(KEY_SELECTED_ID, id).apply()
        VoiceModelCatalog.notifyChanged()
        return true
    }

    fun languageCode(context: Context): String =
        prefs(context).getString(KEY_LANGUAGE, LANGUAGE_AUTO)?.takeIf { it in LANGUAGE_CODES } ?: LANGUAGE_AUTO

    fun setLanguageCode(context: Context, code: String) {
        require(code in LANGUAGE_CODES) { "Unsupported speech language: $code" }
        prefs(context).edit().putString(KEY_LANGUAGE, code).apply()
        VoiceModelCatalog.notifyChanged()
    }

    /** Language to force on the recognizer, or null to auto-detect. */
    fun forcedLanguageFor(context: Context): String? =
        languageCode(context).takeUnless { it == LANGUAGE_AUTO }

    /**
     * Spec for an imported model. Sizes come from the files on disk, so the normal
     * installed-check (name + size) applies to them. Optional generation_config.json is
     * included only when it was copied at import time.
     */
    fun localSpec(context: Context, model: LocalSttModel): VoiceModelSpec {
        val dir = VoiceModelCatalog.directoryForId(context, model.id)
        val names = buildList {
            addAll(VoiceSttLocalImport.REQUIRED_FILES)
            if (File(dir, VoiceSttLocalImport.GENERATION_CONFIG_FILE).isFile) {
                add(VoiceSttLocalImport.GENERATION_CONFIG_FILE)
            }
        }
        return VoiceModelSpec(
            id = model.id,
            displayName = "Local: ${model.name}",
            repository = "",
            revision = "",
            description = "Imported from a folder on this phone. Not downloadable; re-import to replace it.",
            artifacts = names.map { name ->
                val file = File(dir, name)
                VoiceRemoteArtifact(
                    id = "${model.id}_$name",
                    relativeUrl = "",
                    localFileName = name,
                    expectedSizeBytes = if (file.isFile) file.length() else -1L,
                    expectedSha256 = ""
                )
            }
        )
    }

    /** Persists a freshly imported model and makes it the selected one. */
    internal fun registerLocal(context: Context, model: LocalSttModel) {
        val p = prefs(context)
        val ids = p.getStringSet(KEY_LOCAL_IDS, emptySet()).orEmpty() + model.id
        p.edit()
            .putStringSet(KEY_LOCAL_IDS, ids)
            .putString(localNameKey(model.id), model.name)
            .putString(KEY_SELECTED_ID, model.id)
            .apply()
        VoiceModelCatalog.notifyChanged()
    }

    /**
     * Deletes a model's files. Imported models are also unregistered; if the deleted model was
     * selected, the selection falls back to Tiny EN.
     */
    fun delete(context: Context, spec: VoiceModelSpec): Boolean {
        val removed = VoiceModelCatalog.delete(context, spec)
        if (!removed) return false
        val p = prefs(context)
        val editor = p.edit()
        if (localModels(context).any { it.id == spec.id }) {
            val ids = p.getStringSet(KEY_LOCAL_IDS, emptySet()).orEmpty() - spec.id
            editor.putStringSet(KEY_LOCAL_IDS, ids).remove(localNameKey(spec.id))
        }
        if (hubModels(context).any { it.id == spec.id }) {
            val kept = hubModels(context).filterNot { it.id == spec.id }
            val arr = JSONArray()
            kept.forEach { arr.put(HubCompatibleModels.sttToJson(it)) }
            editor.putString(KEY_HUB_MODELS, arr.toString())
        }
        if (selectedId(context) == spec.id) {
            editor.putString(KEY_SELECTED_ID, TINY_EN_ID)
        }
        editor.apply()
        VoiceModelCatalog.notifyChanged()
        return true
    }

    /** Non-blocking hint for the UI; null when no warning applies. */
    fun ramWarning(context: Context, spec: VoiceModelSpec): String? {
        if (spec.id != VoiceModelCatalog.WHISPER_LARGE_V3_TURBO_ID) return null
        val totalGb = DeviceUtils.getTotalRamGB(context)
        if (totalGb >= LARGE_MODEL_MIN_TOTAL_RAM_GB) return null
        return "large-v3-turbo needs roughly 1.5-2 GB of free RAM. This phone has %.1f GB in total, so it may fail to load or slow voice mode. Pick a smaller model."
            .format(java.util.Locale.US, totalGb)
    }

    /**
     * Pre-flight free-RAM guard, run before a Whisper session is created. Returns the
     * user-facing reason when the load should be refused, or null when it may proceed.
     * Tiny EN is exempt so the existing default keeps its behavior.
     */
    fun preflightMemoryError(context: Context, spec: VoiceModelSpec): String? {
        if (spec.id == TINY_EN_ID) return null
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return null
        val info = ActivityManager.MemoryInfo().also { activityManager.getMemoryInfo(it) }
        val (ok, message) = ModelMemoryAssessment.checkAvailableRam(
            availableBytes = info.availMem,
            lowMemory = info.lowMemory,
            modelBytes = spec.totalSizeBytes
        )
        if (!ok) return message
        if (spec.id == VoiceModelCatalog.WHISPER_LARGE_V3_TURBO_ID && info.availMem < LARGE_MODEL_MIN_FREE_BYTES) {
            return "Not enough free RAM to load large-v3-turbo: %.1f GB free, about 1.5 GB needed. Close background apps or pick a smaller model."
                .format(java.util.Locale.US, info.availMem / 1_073_741_824.0)
        }
        return null
    }
}
