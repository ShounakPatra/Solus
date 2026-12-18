package com.shounak.localmeshai.ai.tts

import android.content.Context
import android.content.SharedPreferences
import com.shounak.localmeshai.ai.hub.HubArtifact
import com.shounak.localmeshai.ai.voice.VoiceModelCatalog
import com.shounak.localmeshai.ai.voice.VoiceModelSpec
import com.shounak.localmeshai.ai.voice.VoiceRemoteArtifact
import java.io.File
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * A Meta MMS-TTS (VITS) voice exported to ONNX, for example `Xenova/mms-tts-spa`. These models read
 * characters directly (`vocab.json`), so they need no phonemizer and work for any language whose
 * tokenizer is not uroman-based.
 */
data class HubMmsVoice(
    val repoId: String,
    /** ISO 639-3 code from the repo name (`spa`, `eng`, …), or empty when it cannot be read. */
    val languageCode: String,
    val model: HubArtifact,
    val vocab: HubArtifact,
    val tokenizerConfig: HubArtifact,
    /** `config.json`, for the sampling rate. Optional: MMS models default to 16 kHz. */
    val config: HubArtifact?
) {
    val id: String get() = MmsTtsVoices.ID_PREFIX + repoId
    val totalBytes: Long get() = model.sizeBytes + vocab.sizeBytes + tokenizerConfig.sizeBytes + (config?.sizeBytes ?: 0L)
}

/** Catalog and saved Hub picks for the MMS-TTS read-aloud engine. */
object MmsTtsVoices {
    const val ID_PREFIX = "mms-tts:"
    const val MODEL_LOCAL_NAME = "mms_model.onnx"
    const val VOCAB_LOCAL_NAME = "mms_vocab.json"
    const val TOKENIZER_CONFIG_LOCAL_NAME = "mms_tokenizer_config.json"
    const val CONFIG_LOCAL_NAME = "mms_config.json"

    private const val PREFS_NAME = "mms_tts_voices"
    private const val KEY_HUB_VOICES = "hub_mms_voices"

    /** Spanish MMS voice offered in the picker without a Hub search (int8 ONNX, about 38 MB). */
    val SPANISH = HubMmsVoice(
        repoId = "Xenova/mms-tts-spa",
        languageCode = "spa",
        model = HubArtifact("onnx/model_quantized.onnx", MODEL_LOCAL_NAME, 38_362_987L),
        vocab = HubArtifact("vocab.json", VOCAB_LOCAL_NAME, 497L),
        tokenizerConfig = HubArtifact("tokenizer_config.json", TOKENIZER_CONFIG_LOCAL_NAME, 650L),
        config = HubArtifact("config.json", CONFIG_LOCAL_NAME, 1_656L)
    )

    private fun xenova(lang: String, model: Long, vocab: Long, tok: Long) = HubMmsVoice(
        repoId = "Xenova/mms-tts-$lang",
        languageCode = lang,
        model = HubArtifact("onnx/model_quantized.onnx", MODEL_LOCAL_NAME, model),
        vocab = HubArtifact("vocab.json", VOCAB_LOCAL_NAME, vocab),
        tokenizerConfig = HubArtifact("tokenizer_config.json", TOKENIZER_CONFIG_LOCAL_NAME, tok),
        config = HubArtifact("config.json", CONFIG_LOCAL_NAME, 1_656L)
    )

    /** MMS voices offered in the picker without a Hub search, one per main language. */
    val catalog: List<HubMmsVoice> = listOf(
        SPANISH,
        xenova("eng", 38_361_643L, 413L, 623L),
        xenova("fra", 38_362_795L, 493L, 652L),
        xenova("por", 38_362_603L, 480L, 652L),
        xenova("deu", 38_362_988L, 496L, 650L)
    )

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun hubVoices(context: Context): List<HubMmsVoice> = try {
        val raw = prefs(context).getString(KEY_HUB_VOICES, null)
        if (raw == null) {
            emptyList()
        } else {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let(::fromJson) }
        }
    } catch (_: JSONException) {
        emptyList()
    } catch (_: Throwable) {
        emptyList()
    }

    /** Catalog voices, then Hub picks that are not already in the catalog. */
    fun specs(context: Context): List<VoiceModelSpec> =
        (catalog + hubVoices(context).filterNot { hub -> catalog.any { it.id == hub.id } }).map(::spec)

    /** Saves a Hub voice and selects it for read-aloud. */
    fun registerHub(context: Context, voice: HubMmsVoice): VoiceModelSpec {
        val kept = hubVoices(context).filterNot { it.id == voice.id } + voice
        val arr = JSONArray()
        kept.forEach { arr.put(toJson(it)) }
        prefs(context).edit().putString(KEY_HUB_VOICES, arr.toString()).apply()
        TtsEngineSettings.select(context, voice.id)
        return spec(voice)
    }

    /** Forgets a Hub voice (its files are deleted by [TtsEngineSettings.delete]). */
    internal fun unregister(context: Context, id: String) {
        val kept = hubVoices(context).filterNot { it.id == id }
        val arr = JSONArray()
        kept.forEach { arr.put(toJson(it)) }
        prefs(context).edit().putString(KEY_HUB_VOICES, arr.toString()).apply()
    }

    fun isMms(id: String): Boolean = id.startsWith(ID_PREFIX)

    /** True when [dir] holds an installed MMS voice (the engine is picked by the files on disk). */
    fun isMmsDirectory(dir: File): Boolean =
        File(dir, MODEL_LOCAL_NAME).isFile && File(dir, VOCAB_LOCAL_NAME).isFile

    fun spec(voice: HubMmsVoice): VoiceModelSpec {
        val files = listOfNotNull(voice.model, voice.vocab, voice.tokenizerConfig, voice.config)
        return VoiceModelSpec(
            id = voice.id,
            displayName = "MMS (Meta) · ${languageName(voice.languageCode)} · ${voice.repoId}",
            repository = voice.repoId,
            revision = "main",
            description = "Meta MMS-TTS voice (VITS, ONNX). Reads characters directly and runs fully offline.",
            artifacts = files.map { file ->
                VoiceRemoteArtifact(
                    id = "${voice.id}_${file.localName}",
                    relativeUrl = file.relativeUrl,
                    localFileName = file.localName,
                    expectedSizeBytes = file.sizeBytes,
                    expectedSha256 = ""
                )
            },
            resolveHashesAtDownload = true
        )
    }

    fun languageName(code: String): String = when (code.lowercase()) {
        "spa" -> "Español"
        "eng" -> "English"
        "por" -> "Português"
        "fra" -> "Français"
        "deu" -> "Deutsch"
        "ita" -> "Italiano"
        "ron" -> "Română"
        "vie" -> "Tiếng Việt"
        "ind" -> "Bahasa Indonesia"
        "tgl" -> "Tagalog"
        "tur" -> "Türkçe"
        "" -> "Unknown language"
        else -> code
    }

    /** Reads the language code from names like `mms-tts-spa`, `mms-tts-ind-ONNX` or `traxlate-mms-tts-tur`. */
    fun languageFromRepo(repoId: String): String {
        val name = repoId.substringAfterLast('/').lowercase()
        val match = Regex("""mms-tts-([a-z]{3})(?:\b|[-_])""").find("$name-")
        return match?.groupValues?.get(1).orEmpty()
    }

    private fun artifactToJson(a: HubArtifact): JSONObject =
        JSONObject().put("url", a.relativeUrl).put("name", a.localName).put("size", a.sizeBytes)

    private fun artifactFromJson(o: JSONObject?): HubArtifact? {
        if (o == null) return null
        val url = o.optString("url")
        val name = o.optString("name")
        val size = o.optLong("size", -1L)
        if (url.isEmpty() || name.isEmpty() || size <= 0L) return null
        return HubArtifact(url, name, size)
    }

    internal fun toJson(v: HubMmsVoice): JSONObject = JSONObject()
        .put("repo", v.repoId)
        .put("lang", v.languageCode)
        .put("model", artifactToJson(v.model))
        .put("vocab", artifactToJson(v.vocab))
        .put("tok", artifactToJson(v.tokenizerConfig))
        .apply { v.config?.let { put("config", artifactToJson(it)) } }

    internal fun fromJson(o: JSONObject): HubMmsVoice? {
        val repo = o.optString("repo")
        if (repo.isEmpty()) return null
        return HubMmsVoice(
            repoId = repo,
            languageCode = o.optString("lang", ""),
            model = artifactFromJson(o.optJSONObject("model")) ?: return null,
            vocab = artifactFromJson(o.optJSONObject("vocab")) ?: return null,
            tokenizerConfig = artifactFromJson(o.optJSONObject("tok")) ?: return null,
            config = artifactFromJson(o.optJSONObject("config"))
        )
    }

    /** ONNX file names tried in this order when a Hub repo is checked: int8 first, full precision last. */
    private val MODEL_CANDIDATES = listOf(
        "onnx/model_quantized.onnx", "onnx/model_int8.onnx", "onnx/model_q8.onnx", "onnx/model_uint8.onnx",
        "model_quantized.onnx", "model_int8.onnx", "onnx/model.onnx", "model.onnx"
    )

    /**
     * Builds a voice from a repo's file list, or null when it lacks a usable ONNX model, `vocab.json`
     * or `tokenizer_config.json`. Whether the tokenizer is usable is checked separately ([tokenizerUsable]).
     */
    fun candidate(repoId: String, files: List<com.shounak.localmeshai.ai.hub.HubFile>): HubMmsVoice? {
        val byPath = files.associateBy { it.path }
        val model = MODEL_CANDIDATES.firstNotNullOfOrNull { byPath[it] } ?: return null
        val vocab = byPath["vocab.json"] ?: return null
        val tok = byPath["tokenizer_config.json"] ?: return null
        if (model.sizeBytes <= 0L || model.sizeBytes > MAX_MODEL_BYTES) return null
        val config = byPath["config.json"]
        return HubMmsVoice(
            repoId = repoId,
            languageCode = languageFromRepo(repoId),
            model = HubArtifact(model.path, MODEL_LOCAL_NAME, model.sizeBytes),
            vocab = HubArtifact(vocab.path, VOCAB_LOCAL_NAME, vocab.sizeBytes),
            tokenizerConfig = HubArtifact(tok.path, TOKENIZER_CONFIG_LOCAL_NAME, tok.sizeBytes),
            config = config?.takeIf { it.sizeBytes > 0L }?.let { HubArtifact(it.path, CONFIG_LOCAL_NAME, it.sizeBytes) }
        )
    }

    /** Uroman or phonemizer tokenizers need preprocessing Solus does not have, so those voices are skipped. */
    fun tokenizerUsable(tokenizerConfigJson: String): Boolean = try {
        val root = JSONObject(tokenizerConfigJson)
        !root.optBoolean("is_uroman", false) && !root.optBoolean("phonemize", false)
    } catch (_: JSONException) {
        false
    }

    private const val MAX_MODEL_BYTES = 200L * 1_000_000L
}
