package com.shounak.localmeshai.ai.tts

import android.app.ActivityManager
import android.content.Context
import android.content.SharedPreferences
import com.shounak.localmeshai.ai.hub.HubArtifact
import com.shounak.localmeshai.ai.hub.HubCompatibleModels
import com.shounak.localmeshai.ai.hub.HubPiperVoice
import com.shounak.localmeshai.ai.voice.VoiceModelCatalog
import com.shounak.localmeshai.ai.voice.VoiceModelSpec
import com.shounak.localmeshai.ai.voice.VoiceRemoteArtifact
import com.shounak.localmeshai.utils.ModelMemoryAssessment
import java.io.File
import org.json.JSONArray
import org.json.JSONException

/** An imported Piper voice folder, registered under `Local: <name>`. */
data class LocalPiperVoice(val id: String, val name: String)

/**
 * Chooses the read-aloud engine. TinyVoca (built-in, English) is the default; a Piper voice is
 * used only when it is selected and its files are installed. The choice lives in its own
 * SharedPreferences file so the TTS package does not depend on the Voice settings screen.
 */
object TtsEngineSettings {
    const val TINYVOCA_ID = "tinyvoca"
    const val LOCAL_PIPER_PREFIX = "piper-local-"

    private const val PREFS_NAME = "tts_engine_settings"
    private const val KEY_SELECTED_ID = "selected_tts_engine_id"
    private const val KEY_LOCAL_IDS = "local_piper_voice_ids"
    private const val KEY_HUB_VOICES = "hub_piper_voices"
    private fun localNameKey(id: String) = "local_piper_name_$id"
    private fun speakerKey(id: String) = "piper_speaker_$id"

    /** Built-in Piper voices in picker order. */
    val builtInPiper: List<VoiceModelSpec> = listOf(VoiceModelCatalog.PIPER_ES_MX_CLAUDE_HIGH)

    /**
     * Other Spanish Piper voices from rhasspy/piper-voices, offered in the picker without a Hub
     * search. Files are pinned to a commit and checksummed when they are downloaded.
     */
    val spanishPiperCatalog: List<HubPiperVoice> = listOf(
        HubPiperVoice(
            key = "es_AR-daniela-high", displayName = "daniela", languageFamily = "es", languageCode = "es_AR", quality = "high",
            onnx = HubArtifact("es/es_AR/daniela/high/es_AR-daniela-high.onnx", VoiceModelCatalog.PIPER_ONNX_LOCAL_NAME, 114199011L),
            config = HubArtifact("es/es_AR/daniela/high/es_AR-daniela-high.onnx.json", VoiceModelCatalog.PIPER_CONFIG_LOCAL_NAME, 7248L)
        ),
        HubPiperVoice(
            key = "es_MX-ald-medium", displayName = "ald", languageFamily = "es", languageCode = "es_MX", quality = "medium",
            onnx = HubArtifact("es/es_MX/ald/medium/es_MX-ald-medium.onnx", VoiceModelCatalog.PIPER_ONNX_LOCAL_NAME, 63221984L),
            config = HubArtifact("es/es_MX/ald/medium/es_MX-ald-medium.onnx.json", VoiceModelCatalog.PIPER_CONFIG_LOCAL_NAME, 6173L)
        ),
        HubPiperVoice(
            key = "es_MX-ald-x_low", displayName = "ald", languageFamily = "es", languageCode = "es_MX", quality = "x_low",
            onnx = HubArtifact("es/es_MX/ald/x_low/es_MX-ald-x_low.onnx", VoiceModelCatalog.PIPER_ONNX_LOCAL_NAME, 20986952L),
            config = HubArtifact("es/es_MX/ald/x_low/es_MX-ald-x_low.onnx.json", VoiceModelCatalog.PIPER_CONFIG_LOCAL_NAME, 4877L)
        ),
        HubPiperVoice(
            key = "es_ES-davefx-medium", displayName = "davefx", languageFamily = "es", languageCode = "es_ES", quality = "medium",
            onnx = HubArtifact("es/es_ES/davefx/medium/es_ES-davefx-medium.onnx", VoiceModelCatalog.PIPER_ONNX_LOCAL_NAME, 63221984L),
            config = HubArtifact("es/es_ES/davefx/medium/es_ES-davefx-medium.onnx.json", VoiceModelCatalog.PIPER_CONFIG_LOCAL_NAME, 6175L)
        ),
        HubPiperVoice(
            key = "es_ES-sharvard-medium", displayName = "sharvard", languageFamily = "es", languageCode = "es_ES", quality = "medium",
            onnx = HubArtifact("es/es_ES/sharvard/medium/es_ES-sharvard-medium.onnx", VoiceModelCatalog.PIPER_ONNX_LOCAL_NAME, 76753841L),
            config = HubArtifact("es/es_ES/sharvard/medium/es_ES-sharvard-medium.onnx.json", VoiceModelCatalog.PIPER_CONFIG_LOCAL_NAME, 6160L)
        ),
        HubPiperVoice(
            key = "es_ES-mls_10246-low", displayName = "mls_10246", languageFamily = "es", languageCode = "es_ES", quality = "low",
            onnx = HubArtifact("es/es_ES/mls_10246/low/es_ES-mls_10246-low.onnx", VoiceModelCatalog.PIPER_ONNX_LOCAL_NAME, 63104526L),
            config = HubArtifact("es/es_ES/mls_10246/low/es_ES-mls_10246-low.onnx.json", VoiceModelCatalog.PIPER_CONFIG_LOCAL_NAME, 4160L)
        ),
        HubPiperVoice(
            key = "es_ES-mls_9972-low", displayName = "mls_9972", languageFamily = "es", languageCode = "es_ES", quality = "low",
            onnx = HubArtifact("es/es_ES/mls_9972/low/es_ES-mls_9972-low.onnx", VoiceModelCatalog.PIPER_ONNX_LOCAL_NAME, 63104526L),
            config = HubArtifact("es/es_ES/mls_9972/low/es_ES-mls_9972-low.onnx.json", VoiceModelCatalog.PIPER_CONFIG_LOCAL_NAME, 4159L)
        ),
        HubPiperVoice(
            key = "es_ES-carlfm-x_low", displayName = "carlfm", languageFamily = "es", languageCode = "es_ES", quality = "x_low",
            onnx = HubArtifact("es/es_ES/carlfm/x_low/es_ES-carlfm-x_low.onnx", VoiceModelCatalog.PIPER_ONNX_LOCAL_NAME, 28130791L),
            config = HubArtifact("es/es_ES/carlfm/x_low/es_ES-carlfm-x_low.onnx.json", VoiceModelCatalog.PIPER_CONFIG_LOCAL_NAME, 4159L)
        )
    )

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun localVoices(context: Context): List<LocalPiperVoice> {
        val p = prefs(context)
        return p.getStringSet(KEY_LOCAL_IDS, emptySet()).orEmpty()
            .sorted()
            .mapNotNull { id -> p.getString(localNameKey(id), null)?.let { LocalPiperVoice(id, it) } }
    }

    /** Spanish Piper voices picked from the Hugging Face Hub (rhasspy/piper-voices). */
    fun hubVoices(context: Context): List<HubPiperVoice> {
        val raw = prefs(context).getString(KEY_HUB_VOICES, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let(HubCompatibleModels::piperFromJson) }
        } catch (_: JSONException) {
            emptyList()
        }
    }

    /** Spec for a Hub voice: remote, pinned and verified at download (see VoiceModelCatalog.resolveAtCommit). */
    fun hubSpec(voice: HubPiperVoice): VoiceModelSpec = VoiceModelSpec(
        id = voice.id,
        displayName = "Piper · ${piperRegion(voice.languageCode)} · ${voice.displayName} (${voice.quality.replace('_', ' ')})",
        repository = HubCompatibleModels.PIPER_REPO,
        revision = "main",
        description = "Piper voice from the Hugging Face Hub (rhasspy/piper-voices). Runs fully offline.",
        artifacts = listOf(
            VoiceRemoteArtifact(
                id = "${voice.id}_onnx",
                relativeUrl = voice.onnx.relativeUrl,
                localFileName = voice.onnx.localName,
                expectedSizeBytes = voice.onnx.sizeBytes,
                expectedSha256 = ""
            ),
            VoiceRemoteArtifact(
                id = "${voice.id}_config",
                relativeUrl = voice.config.relativeUrl,
                localFileName = voice.config.localName,
                expectedSizeBytes = voice.config.sizeBytes,
                expectedSha256 = ""
            )
        ),
        resolveHashesAtDownload = true
    )

    /** Italian Piper voices, read with [ItalianPhonemizer]. */
    val italianPiperCatalog: List<HubPiperVoice> = listOf(
        HubPiperVoice(
            key = "it_IT-serena-high", displayName = "serena", languageFamily = "it", languageCode = "it_IT", quality = "high",
            onnx = HubArtifact("it/it_IT/serena/high/it_IT-serena-high.onnx", VoiceModelCatalog.PIPER_ONNX_LOCAL_NAME, 114204024L),
            config = HubArtifact("it/it_IT/serena/high/it_IT-serena-high.onnx.json", VoiceModelCatalog.PIPER_CONFIG_LOCAL_NAME, 5252L)
        ),
        HubPiperVoice(
            key = "it_IT-serena-medium", displayName = "serena", languageFamily = "it", languageCode = "it_IT", quality = "medium",
            onnx = HubArtifact("it/it_IT/serena/medium/it_IT-serena-medium.onnx", VoiceModelCatalog.PIPER_ONNX_LOCAL_NAME, 63516051L),
            config = HubArtifact("it/it_IT/serena/medium/it_IT-serena-medium.onnx.json", VoiceModelCatalog.PIPER_CONFIG_LOCAL_NAME, 5254L)
        ),
        HubPiperVoice(
            key = "it_IT-paola-medium", displayName = "paola", languageFamily = "it", languageCode = "it_IT", quality = "medium",
            onnx = HubArtifact("it/it_IT/paola/medium/it_IT-paola-medium.onnx", VoiceModelCatalog.PIPER_ONNX_LOCAL_NAME, 63221984L),
            config = HubArtifact("it/it_IT/paola/medium/it_IT-paola-medium.onnx.json", VoiceModelCatalog.PIPER_CONFIG_LOCAL_NAME, 6114L)
        ),
        HubPiperVoice(
            key = "it_IT-riccardo-x_low", displayName = "riccardo", languageFamily = "it", languageCode = "it_IT", quality = "x_low",
            onnx = HubArtifact("it/it_IT/riccardo/x_low/it_IT-riccardo-x_low.onnx", VoiceModelCatalog.PIPER_ONNX_LOCAL_NAME, 28130791L),
            config = HubArtifact("it/it_IT/riccardo/x_low/it_IT-riccardo-x_low.onnx.json", VoiceModelCatalog.PIPER_CONFIG_LOCAL_NAME, 4161L)
        )
    )

    /** Every Piper voice offered in the picker without a Hub search. */
    val piperCatalog: List<HubPiperVoice> get() = spanishPiperCatalog + italianPiperCatalog

    private fun piperRegion(code: String): String = when (code) {
        "es_MX" -> "Español (México)"
        "es_ES" -> "Español (España)"
        "es_AR" -> "Español (Argentina)"
        "it_IT" -> "Italiano"
        else -> code
    }

    /** Built-in voices first, then imported ones, then Hub voices. */
    fun piperSpecs(context: Context): List<VoiceModelSpec> =
        builtInPiper +
            piperCatalog.map { hubSpec(it) } +
            localVoices(context).map { localSpec(context, it) } +
            hubVoices(context).filterNot { hub -> piperCatalog.any { it.id == hub.id } }.map { hubSpec(it) } +
            MmsTtsVoices.specs(context)

    fun specFor(context: Context, id: String): VoiceModelSpec? =
        piperSpecs(context).firstOrNull { it.id == id }

    /** Saves a Hub voice (replacing the same key), selects it and notifies observers. */
    fun registerHub(context: Context, voice: HubPiperVoice): VoiceModelSpec {
        val kept = hubVoices(context).filterNot { it.id == voice.id } + voice
        val arr = JSONArray()
        kept.forEach { arr.put(HubCompatibleModels.piperToJson(it)) }
        prefs(context).edit()
            .putString(KEY_HUB_VOICES, arr.toString())
            .putString(KEY_SELECTED_ID, voice.id)
            .apply()
        VoiceModelCatalog.notifyChanged()
        return hubSpec(voice)
    }

    fun selectedId(context: Context): String =
        prefs(context).getString(KEY_SELECTED_ID, TINYVOCA_ID)?.takeIf { it.isNotBlank() } ?: TINYVOCA_ID

    /** The selected Piper voice, or null when TinyVoca (or nothing valid) is selected. */
    fun selectedPiperSpec(context: Context): VoiceModelSpec? {
        val id = selectedId(context)
        if (id == TINYVOCA_ID) return null
        return specFor(context, id)
    }

    /** Returns false when [id] is neither TinyVoca nor a known Piper voice. */
    fun select(context: Context, id: String): Boolean {
        if (id != TINYVOCA_ID && specFor(context, id) == null) return false
        prefs(context).edit().putString(KEY_SELECTED_ID, id).apply()
        VoiceModelCatalog.notifyChanged()
        return true
    }

    private const val KEY_LANGUAGE = "read_aloud_language"

    /** Language of a read-aloud voice id: TinyVoca is English, Piper from its locale, MMS from its repo. */
    fun languageOf(context: Context, id: String): ReadAloudLanguage {
        if (id == TINYVOCA_ID) return ReadAloudLanguage.ENGLISH
        if (MmsTtsVoices.isMms(id)) {
            val code = MmsTtsVoices.languageFromRepo(id.removePrefix(MmsTtsVoices.ID_PREFIX))
            return ReadAloudLanguage.fromMmsCode(code) ?: ReadAloudLanguage.OTHER
        }
        val piper = (piperCatalog + hubVoices(context)).firstOrNull { it.id == id }
        if (piper != null) return ReadAloudLanguage.fromFamily(piper.languageFamily) ?: ReadAloudLanguage.OTHER
        // Built-in es_MX claude and folder imports (Spanish only) are Spanish.
        return ReadAloudLanguage.SPANISH
    }

    /** Language chosen above the voice menu. Defaults to the language of the selected voice. */
    fun selectedLanguage(context: Context): ReadAloudLanguage = try {
        prefs(context).getString(KEY_LANGUAGE, null)?.let { saved -> ReadAloudLanguage.entries.firstOrNull { it.name == saved } }
            ?: languageOf(context, selectedId(context))
    } catch (_: Throwable) {
        ReadAloudLanguage.SPANISH
    }

    /**
     * Saves the language. When the selected voice is in another language, selects the first
     * installed voice of the new language, else its first voice (TinyVoca for English).
     */
    fun setLanguage(context: Context, language: ReadAloudLanguage) {
        prefs(context).edit().putString(KEY_LANGUAGE, language.name).apply()
        if (languageOf(context, selectedId(context)) != language) {
            val options = voiceIdsFor(context, language)
            val installed = options.firstOrNull { id ->
                id == TINYVOCA_ID || specFor(context, id)?.let { VoiceModelCatalog.isInstalled(context, it) } == true
            }
            (installed ?: options.firstOrNull())?.let { select(context, it) }
        }
        VoiceModelCatalog.notifyChanged()
    }

    /** Voice ids offered for [language], TinyVoca first for English. */
    fun voiceIdsFor(context: Context, language: ReadAloudLanguage): List<String> {
        val engines = piperSpecs(context).map { it.id }.filter { languageOf(context, it) == language }
        return if (language == ReadAloudLanguage.ENGLISH) listOf(TINYVOCA_ID) + engines else engines
    }

    /** Speaker id chosen for the selected Piper voice (0 for single-speaker voices). */
    fun selectedSpeaker(context: Context): Int = try {
        prefs(context).getInt(speakerKey(selectedId(context)), 0)
    } catch (_: Throwable) {
        0
    }

    /** Remembers the speaker for the selected Piper voice. */
    fun setSelectedSpeaker(context: Context, speakerId: Int) {
        val id = selectedId(context)
        if (id == TINYVOCA_ID) return
        prefs(context).edit().putInt(speakerKey(id), speakerId.coerceAtLeast(0)).apply()
        VoiceModelCatalog.notifyChanged()
    }

    /** Config of the selected Piper voice when it is installed, so settings can list its speakers. */
    fun selectedVoiceConfig(context: Context): PiperVoiceConfig? = try {
        activePiperDirectory(context)?.let { dir ->
            val file = File(dir, VoiceModelCatalog.PIPER_CONFIG_LOCAL_NAME)
            if (file.isFile) PiperVoiceConfig.parse(file.readText()) else null
        }
    } catch (_: Throwable) {
        null
    }

    /**
     * Directory of the selected Piper voice when its files are installed, else null. Any storage
     * failure (for example in a bare JVM test context) counts as "not selected".
     */
    fun activePiperDirectory(context: Context): File? = try {
        selectedPiperSpec(context)?.let { spec ->
            val dir = VoiceModelCatalog.directory(context, spec)
            if (VoiceModelCatalog.isInstalled(dir, spec)) dir else null
        }
    } catch (_: Throwable) {
        null
    }

    /**
     * Spec for an imported voice. Sizes come from the files on disk, so the normal installed
     * check applies to them.
     */
    fun localSpec(context: Context, voice: LocalPiperVoice): VoiceModelSpec {
        val dir = VoiceModelCatalog.directoryForId(context, voice.id)
        return VoiceModelSpec(
            id = voice.id,
            displayName = "Local: ${voice.name}",
            repository = "",
            revision = "",
            description = "Imported Piper voice from a folder on this phone. Not downloadable; re-import to replace it.",
            artifacts = listOf(VoiceModelCatalog.PIPER_ONNX_LOCAL_NAME, VoiceModelCatalog.PIPER_CONFIG_LOCAL_NAME).map { name ->
                val file = File(dir, name)
                VoiceRemoteArtifact(
                    id = "${voice.id}_$name",
                    relativeUrl = "",
                    localFileName = name,
                    expectedSizeBytes = if (file.isFile) file.length() else -1L,
                    expectedSha256 = ""
                )
            }
        )
    }

    /** Persists a freshly imported voice and makes it the selected read-aloud engine. */
    internal fun registerLocal(context: Context, voice: LocalPiperVoice) {
        val p = prefs(context)
        val ids = p.getStringSet(KEY_LOCAL_IDS, emptySet()).orEmpty() + voice.id
        p.edit()
            .putStringSet(KEY_LOCAL_IDS, ids)
            .putString(localNameKey(voice.id), voice.name)
            .putString(KEY_SELECTED_ID, voice.id)
            .apply()
        VoiceModelCatalog.notifyChanged()
    }

    /**
     * Deletes a Piper voice's files. Imported voices are also unregistered. If the deleted voice
     * was selected, read-aloud falls back to TinyVoca.
     */
    fun delete(context: Context, spec: VoiceModelSpec): Boolean {
        if (spec.id == TINYVOCA_ID) return false
        val removed = VoiceModelCatalog.delete(context, spec)
        if (!removed) return false
        val p = prefs(context)
        val editor = p.edit()
        if (localVoices(context).any { it.id == spec.id }) {
            val ids = p.getStringSet(KEY_LOCAL_IDS, emptySet()).orEmpty() - spec.id
            editor.putStringSet(KEY_LOCAL_IDS, ids).remove(localNameKey(spec.id))
        }
        if (MmsTtsVoices.isMms(spec.id) && MmsTtsVoices.catalog.none { it.id == spec.id }) {
            MmsTtsVoices.unregister(context, spec.id)
        }
        if (hubVoices(context).any { it.id == spec.id }) {
            val arr = JSONArray()
            hubVoices(context).filterNot { it.id == spec.id }.forEach { arr.put(HubCompatibleModels.piperToJson(it)) }
            editor.putString(KEY_HUB_VOICES, arr.toString())
        }
        editor.remove(speakerKey(spec.id))
        if (selectedId(context) == spec.id) {
            editor.putString(KEY_SELECTED_ID, TINYVOCA_ID)
        }
        editor.apply()
        VoiceModelCatalog.notifyChanged()
        return true
    }

    /**
     * Pre-flight free-RAM guard run before a Piper session is created, using the same rule as the
     * Whisper guard. Returns the user-facing reason to refuse, or null when loading may proceed.
     */
    fun preflightMemoryError(context: Context, voiceDir: File): String? {
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return null
        val info = ActivityManager.MemoryInfo().also { activityManager.getMemoryInfo(it) }
        val modelBytes = OfflineVoiceEngine.modelBytes(voiceDir)
        val (ok, message) = ModelMemoryAssessment.checkAvailableRam(
            availableBytes = info.availMem,
            lowMemory = info.lowMemory,
            modelBytes = modelBytes
        )
        return if (ok) null else message
    }
}
