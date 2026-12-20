package com.shounak.localmeshai.ai.hub

import com.shounak.localmeshai.ai.voice.VoiceModelCatalog
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

/** One file of a Hub repository, as listed by `GET /api/models/{repo}?blobs=true` (siblings). */
data class HubFile(val path: String, val sizeBytes: Long)

/** A file to download from a repo ([relativeUrl]) and the name the app stores it under ([localName]). */
data class HubArtifact(val relativeUrl: String, val localName: String, val sizeBytes: Long)

/** One row of a Hub model search. */
data class HubSearchHit(
    val repoId: String,
    val downloads: Long,
    val tags: List<String>,
    val pipelineTag: String?
)

/** A Whisper ONNX repo the app can load. [artifacts] already use the recognizer's local names. */
data class HubSttCandidate(
    val repoId: String,
    val downloads: Long,
    val englishOnly: Boolean,
    val artifacts: List<HubArtifact>
) {
    val id: String get() = HubCompatibleModels.STT_ID_PREFIX + repoId
    val totalBytes: Long get() = artifacts.sumOf { it.sizeBytes }
}

/** A Piper voice from rhasspy/piper-voices (`voices.json`). */
data class HubPiperVoice(
    val key: String,
    val displayName: String,
    val languageFamily: String,
    val languageCode: String,
    val quality: String,
    val onnx: HubArtifact,
    val config: HubArtifact
) {
    val id: String get() = HubCompatibleModels.PIPER_ID_PREFIX + key
    val totalBytes: Long get() = onnx.sizeBytes + config.sizeBytes
}

/** A static (model2vec) or BERT-style ONNX embedder the RAG engine can load. */
data class HubEmbedderCandidate(
    val repoId: String,
    val downloads: Long,
    val dimension: Int,
    val multilingual: Boolean,
    val model: HubArtifact,
    val vocab: HubArtifact
) {
    val id: String get() = HubCompatibleModels.EMBED_ID_PREFIX + repoId
    val totalBytes: Long get() = model.sizeBytes + vocab.sizeBytes
}

/** The fields of an embedder's `config.json` that decide compatibility. */
data class HubEmbedderConfig(val modelType: String?, val dimension: Int?)

enum class RamVerdict { Fits, Heavy }

data class RamHint(val verdict: RamVerdict, val text: String)

/**
 * Pure rules for which Hugging Face Hub repositories Solus can load for speech-to-text (Whisper ONNX),
 * read-aloud (Piper, Spanish only) and document search (embedders). No network and no Android types:
 * the client in [HubModelClient] fetches the JSON, these functions decide.
 */
object HubCompatibleModels {
    const val STT_ID_PREFIX = "hub:"
    const val PIPER_ID_PREFIX = "hub-piper:"
    const val EMBED_ID_PREFIX = "hub-embed:"
    const val PIPER_REPO = "rhasspy/piper-voices"
    const val SPANISH_FAMILY = "es"

    /** Embedders above this size are not offered (phone RAM and download budget). */
    const val EMBEDDER_MAX_BYTES = 700L * 1_000_000L

    /** A download bigger than this share of total RAM is flagged as heavy. */
    const val HEAVY_RAM_FRACTION = 0.25

    /** Whisper ONNX quantization families, best first. Encoder and decoder always share one family. */
    private val WHISPER_SUFFIXES = listOf("_q4", "_quantized", "_int8", "")
    private val WORDPIECE_MODEL_TYPES = setOf("bert", "distilbert")
    private val PIPER_QUALITY_ORDER = listOf("high", "medium", "low", "x_low")
    private val QUANT_REGEX = Regex("""(?i)(IQ\d_[A-Z0-9_]+|Q\d_[A-Z0-9_]+|BF16|F16|F32)""")

    /** Parses a Hub model search response (a JSON array). Items without an id are skipped. */
    fun searchHits(json: String): List<HubSearchHit> {
        val array = JSONArray(json)
        return (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            val repoId = item.optString("id").trim()
            if (repoId.isEmpty()) return@mapNotNull null
            val tags = item.optJSONArray("tags")?.let { arr ->
                (0 until arr.length()).map { arr.optString(it) }
            }.orEmpty()
            HubSearchHit(
                repoId = repoId,
                downloads = item.optLong("downloads", 0L),
                tags = tags,
                pipelineTag = item.optString("pipeline_tag").trim().ifEmpty { null }
            )
        }
    }

    /** Parses `siblings` from `GET /api/models/{repo}?blobs=true`. Size comes from LFS when present. */
    fun siblings(json: String): List<HubFile> {
        val array = JSONObject(json).optJSONArray("siblings") ?: return emptyList()
        return (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            val path = item.optString("rfilename")
            if (path.isEmpty()) return@mapNotNull null
            val lfsSize = item.optJSONObject("lfs")?.optLong("size", 0L) ?: 0L
            val size = if (lfsSize > 0L) lfsSize else item.optLong("size", 0L)
            HubFile(path = path, sizeBytes = size)
        }
    }

    /** True when a file sits next to [path] with a longer name, e.g. `encoder.onnx_data`: external weights. */
    internal fun hasExternalWeights(files: List<HubFile>, path: String): Boolean =
        files.any { it.path != path && it.path.startsWith(path) }

    /**
     * Whisper ONNX check for one repo. Needs `onnx/encoder_model{s}.onnx`, `onnx/decoder_model_merged{s}.onnx`,
     * root `tokenizer.json` and `config.json` for one family `s` (q4, quantized, int8, or none), without
     * external weight files. The first family in that order wins. `.en` repos are English only and are
     * rejected unless [allowEnglishOnly].
     */
    fun sttCandidate(
        repoId: String,
        downloads: Long,
        files: List<HubFile>,
        allowEnglishOnly: Boolean
    ): HubSttCandidate? {
        val englishOnly = repoId.endsWith(".en", ignoreCase = true)
        if (englishOnly && !allowEnglishOnly) return null
        val byPath = files.associateBy { it.path }
        val tokenizer = byPath["tokenizer.json"]?.takeIf { it.sizeBytes > 0L } ?: return null
        val config = byPath["config.json"]?.takeIf { it.sizeBytes > 0L } ?: return null
        val generation = byPath["generation_config.json"]?.takeIf { it.sizeBytes > 0L }
        for (suffix in WHISPER_SUFFIXES) {
            val encoderPath = "onnx/encoder_model$suffix.onnx"
            val decoderPath = "onnx/decoder_model_merged$suffix.onnx"
            val encoder = byPath[encoderPath]?.takeIf { it.sizeBytes > 0L } ?: continue
            val decoder = byPath[decoderPath]?.takeIf { it.sizeBytes > 0L } ?: continue
            if (hasExternalWeights(files, encoderPath) || hasExternalWeights(files, decoderPath)) continue
            val artifacts = buildList {
                add(HubArtifact(encoderPath, VoiceModelCatalog.WHISPER_ENCODER_LOCAL_NAME, encoder.sizeBytes))
                add(HubArtifact(decoderPath, VoiceModelCatalog.WHISPER_DECODER_LOCAL_NAME, decoder.sizeBytes))
                add(HubArtifact("tokenizer.json", "tokenizer.json", tokenizer.sizeBytes))
                add(HubArtifact("config.json", "config.json", config.sizeBytes))
                generation?.let { add(HubArtifact("generation_config.json", "generation_config.json", it.sizeBytes)) }
            }
            return HubSttCandidate(repoId, downloads, englishOnly, artifacts)
        }
        return null
    }

    /** Spanish-family voices from `voices.json`, best quality first, then by name. */
    fun piperVoices(json: String): List<HubPiperVoice> {
        val root = JSONObject(json)
        return root.keys().asSequence().mapNotNull { key ->
            val entry = root.optJSONObject(key) ?: return@mapNotNull null
            val files = entry.optJSONObject("files") ?: return@mapNotNull null
            val onnxPath = files.keys().asSequence().firstOrNull { it.endsWith(".onnx") } ?: return@mapNotNull null
            val configPath = "$onnxPath.json"
            if (!files.has(configPath)) return@mapNotNull null
            val onnxSize = files.optJSONObject(onnxPath)?.optLong("size_bytes", 0L) ?: 0L
            val configSize = files.optJSONObject(configPath)?.optLong("size_bytes", 0L) ?: 0L
            if (onnxSize <= 0L || configSize <= 0L) return@mapNotNull null
            val language = entry.optJSONObject("language")
            HubPiperVoice(
                key = key,
                displayName = entry.optString("name", key).ifBlank { key },
                languageFamily = language?.optString("family", "").orEmpty(),
                languageCode = language?.optString("code", "").orEmpty(),
                quality = entry.optString("quality", "").orEmpty(),
                onnx = HubArtifact(onnxPath, VoiceModelCatalog.PIPER_ONNX_LOCAL_NAME, onnxSize),
                config = HubArtifact(configPath, VoiceModelCatalog.PIPER_CONFIG_LOCAL_NAME, configSize)
            )
        }.toList()
    }

    /** Voices the app can phonemize: only the Spanish family (SpanishPhonemizer), best quality first. */
    fun spanishPiperVoices(voices: List<HubPiperVoice>): List<HubPiperVoice> = piperVoicesForFamily(voices, SPANISH_FAMILY)

    /** Voices of one language family (Solus phonemizes "es" and "it"), best quality first. */
    fun piperVoicesForFamily(voices: List<HubPiperVoice>, family: String): List<HubPiperVoice> =
        voices
            .filter { it.languageFamily.equals(family, ignoreCase = true) }
            .sortedWith(compareBy<HubPiperVoice>({ qualityRank(it.quality) }, { it.displayName }))

    private fun qualityRank(quality: String): Int =
        PIPER_QUALITY_ORDER.indexOf(quality.lowercase(Locale.ROOT)).let { if (it < 0) PIPER_QUALITY_ORDER.size else it }

    /** Reads the fields an embedder needs from its `config.json`: hidden_dim, hidden_size or dimension. */
    fun embedderConfig(json: String): HubEmbedderConfig {
        val root = JSONObject(json)
        val dimension = listOf("hidden_dim", "hidden_size", "dimension")
            .firstNotNullOfOrNull { key -> root.optInt(key, -1).takeIf { it > 0 } }
        return HubEmbedderConfig(
            modelType = root.optString("model_type").trim().ifEmpty { null },
            dimension = dimension
        )
    }

    /**
     * Embedder check for one repo. Needs `onnx/model.onnx` or root `model.onnx` (no external weights, at most
     * [EMBEDDER_MAX_BYTES]), a root `tokenizer.json`, or a root `vocab.txt` only when the config says BERT or
     * DistilBERT WordPiece, and a known dimension in `config.json`.
     */
    fun embedderCandidate(
        repoId: String,
        downloads: Long,
        tags: List<String>,
        files: List<HubFile>,
        config: HubEmbedderConfig?
    ): HubEmbedderCandidate? {
        config ?: return null
        val dimension = config.dimension ?: return null
        val byPath = files.associateBy { it.path }
        val model = listOf("onnx/model.onnx", "model.onnx")
            .firstNotNullOfOrNull { path -> byPath[path]?.takeIf { it.sizeBytes > 0L } }
            ?: return null
        if (model.sizeBytes > EMBEDDER_MAX_BYTES) return null
        if (hasExternalWeights(files, model.path)) return null
        val tokenizer = byPath["tokenizer.json"]?.takeIf { it.sizeBytes > 0L }
        val vocab: HubFile = tokenizer ?: run {
            val modelType = config.modelType?.lowercase(Locale.ROOT).orEmpty()
            val wordPiece = byPath["vocab.txt"]?.takeIf { it.sizeBytes > 0L }
            if (wordPiece == null || modelType !in WORDPIECE_MODEL_TYPES) return null
            wordPiece
        }
        val multilingual = tags.any { it.equals("multilingual", ignoreCase = true) } ||
            repoId.contains("multilingual", ignoreCase = true)
        return HubEmbedderCandidate(
            repoId = repoId,
            downloads = downloads,
            dimension = dimension,
            multilingual = multilingual,
            model = HubArtifact(model.path, "model.onnx", model.sizeBytes),
            vocab = HubArtifact(vocab.path, vocab.path.substringAfterLast('/'), vocab.sizeBytes)
        )
    }

    /** Download size against total RAM: heavy when it is above [HEAVY_RAM_FRACTION] of the phone's RAM. */
    fun ramHint(sizeBytes: Long, totalRamGb: Double): RamHint {
        val totalBytes = totalRamGb * 1_000_000_000.0
        val mb = sizeBytes / 1_000_000.0
        if (!totalBytes.isFinite() || totalBytes <= 0.0) {
            return RamHint(RamVerdict.Fits, String.format(Locale.US, "%.0f MB", mb))
        }
        return if (sizeBytes > HEAVY_RAM_FRACTION * totalBytes) {
            RamHint(
                RamVerdict.Heavy,
                String.format(Locale.US, "⚠ may be slow/heavy · %.0f MB of %.1f GB RAM", mb, totalRamGb)
            )
        } else {
            RamHint(RamVerdict.Fits, String.format(Locale.US, "Fits · %.0f MB of %.1f GB RAM", mb, totalRamGb))
        }
    }

    /** Quantization tag from a GGUF variant name, e.g. "Q4_K_M" from "Llama-3.2-3B-Instruct-Q4_K_M". */
    fun quantTag(variantName: String): String? =
        QUANT_REGEX.find(variantName)?.value?.uppercase(Locale.ROOT)

    // ---- Persistence (JSON in SharedPreferences; the registries own the storage) ----

    private fun artifactToJson(a: HubArtifact): JSONObject =
        JSONObject().put("rel", a.relativeUrl).put("local", a.localName).put("size", a.sizeBytes)

    private fun artifactFromJson(o: JSONObject?): HubArtifact? {
        o ?: return null
        val rel = o.optString("rel")
        val local = o.optString("local")
        val size = o.optLong("size", -1L)
        return if (rel.isEmpty() || local.isEmpty() || size <= 0L) null else HubArtifact(rel, local, size)
    }

    fun sttToJson(c: HubSttCandidate): JSONObject = JSONObject()
        .put("repo", c.repoId)
        .put("downloads", c.downloads)
        .put("english", c.englishOnly)
        .put("artifacts", JSONArray().also { arr -> c.artifacts.forEach { arr.put(artifactToJson(it)) } })

    fun sttFromJson(o: JSONObject): HubSttCandidate? {
        val repo = o.optString("repo")
        val arr = o.optJSONArray("artifacts") ?: return null
        val artifacts = (0 until arr.length()).mapNotNull { artifactFromJson(arr.optJSONObject(it)) }
        if (repo.isEmpty() || artifacts.isEmpty()) return null
        return HubSttCandidate(repo, o.optLong("downloads", 0L), o.optBoolean("english", false), artifacts)
    }

    fun piperToJson(v: HubPiperVoice): JSONObject = JSONObject()
        .put("key", v.key)
        .put("name", v.displayName)
        .put("family", v.languageFamily)
        .put("code", v.languageCode)
        .put("quality", v.quality)
        .put("onnx", artifactToJson(v.onnx))
        .put("config", artifactToJson(v.config))

    fun piperFromJson(o: JSONObject): HubPiperVoice? {
        val onnx = artifactFromJson(o.optJSONObject("onnx")) ?: return null
        val config = artifactFromJson(o.optJSONObject("config")) ?: return null
        val key = o.optString("key")
        if (key.isEmpty()) return null
        return HubPiperVoice(
            key = key,
            displayName = o.optString("name", key),
            languageFamily = o.optString("family", ""),
            languageCode = o.optString("code", ""),
            quality = o.optString("quality", ""),
            onnx = onnx,
            config = config
        )
    }

    fun embedderToJson(c: HubEmbedderCandidate): JSONObject = JSONObject()
        .put("repo", c.repoId)
        .put("downloads", c.downloads)
        .put("dimension", c.dimension)
        .put("multilingual", c.multilingual)
        .put("model", artifactToJson(c.model))
        .put("vocab", artifactToJson(c.vocab))

    fun embedderFromJson(o: JSONObject): HubEmbedderCandidate? {
        val repo = o.optString("repo")
        val model = artifactFromJson(o.optJSONObject("model")) ?: return null
        val vocab = artifactFromJson(o.optJSONObject("vocab")) ?: return null
        val dimension = o.optInt("dimension", 0)
        if (repo.isEmpty() || dimension <= 0) return null
        return HubEmbedderCandidate(repo, o.optLong("downloads", 0L), dimension, o.optBoolean("multilingual", false), model, vocab)
    }
}
