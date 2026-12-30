package com.shounak.localmeshai.utils

import com.shounak.localmeshai.models.ArtifactRole
import com.shounak.localmeshai.models.DownloadArtifactSpec
import com.shounak.localmeshai.models.ModelCapabilities
import com.shounak.localmeshai.models.ModelDownloadSpec
import com.shounak.localmeshai.models.ModelFormat
import com.shounak.localmeshai.models.ModelPackage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

data class RepoFile(
    val path: String,
    val sizeBytes: Long = 0L,
    val sha256: String? = null
) {
    val fileName: String
        get() = path.substringAfterLast('/')

    val directory: String
        get() = path.substringBeforeLast('/', "")

    val isGguf: Boolean
        get() = fileName.endsWith(".gguf", ignoreCase = true)

    val isLiteRt: Boolean
        get() = fileName.endsWith(".litertlm", ignoreCase = true)

    val isTask: Boolean
        get() = fileName.endsWith(".task", ignoreCase = true)

    val format: ModelFormat? get() = ModelFormat.fromFileName(fileName)

    val isProjector: Boolean
        get() {
            if (!isGguf) return false
            val lower = fileName.lowercase(Locale.ROOT)
            return lower.contains("mmproj") || lower.contains("projector")
        }

    /** True for non-standalone adapter/helper GGUFs (LoRA, QLoRA, DoRA, imatrix, ControlNet, etc.). */
    val isAdapterOrHelper: Boolean
        get() {
            if (!isGguf) return false
            val lowerName = fileName.lowercase(Locale.ROOT)
            val lowerPath = path.lowercase(Locale.ROOT)
            return ADAPTER_HELPER_REGEX.containsMatchIn(lowerName) ||
                ADAPTER_PATH_REGEX.containsMatchIn(lowerPath)
        }
}

private val ADAPTER_HELPER_REGEX =
    Regex("""(?:^|[\-_\.\s])(?:lora|qlora|dora|loha|lokr|adapter|imatrix|controlnet|draft)(?:$|[\-_\.\s])""")
private val ADAPTER_PATH_REGEX =
    Regex("""/(?:lora|loras|adapter|adapters|controlnet|imatrix)/""")

enum class HfInputKind {
    REPOSITORY,
    FOLDER,
    FILE
}

data class ParsedHfInput(
    val repoId: String,
    val requestedRevision: String? = null,
    val path: String? = null,
    val kind: HfInputKind = HfInputKind.REPOSITORY
)

enum class HfSearchSort(val label: String, val apiValue: String?) {
    Relevance("Relevance", null),
    Downloads("Downloads", "downloads"),
    Likes("Likes", "likes"),
    Recent("Recent", "lastModified")
}

data class HfSearchResult(
    val repoId: String,
    val author: String,
    val modelName: String,
    val pipelineTag: String? = null,
    val tags: List<String> = emptyList(),
    val downloads: Long = 0L,
    val likes: Long = 0L,
    val lastModified: String? = null,
    val isVision: Boolean = false,
    val isAudio: Boolean = false,
    val isSpeech: Boolean = false,
    val isTextToSpeech: Boolean = false,
    val isTextToImage: Boolean = false
) {
    val isMultimodal: Boolean get() = !isTextToImage && !isSpeech && isVision && isAudio
}

data class ModelVariant(
    val name: String,
    val mainFiles: List<RepoFile>,
    val availableProjectors: List<RepoFile> = emptyList(),
    val projectorFile: RepoFile? = null,
    val isSplit: Boolean = false,
    val totalSizeBytes: Long = 0L,
    val companionFiles: List<RepoFile> = emptyList(),
    val isImageDiffusion: Boolean = false,
    val supportsVisionByRepo: Boolean = false,
    val supportsAudioByRepo: Boolean = false,
    val isSpeechModel: Boolean = false,
    val isTextToSpeechModel: Boolean = false
) {
    val downloadFiles: List<RepoFile> get() = (mainFiles + companionFiles).distinctBy { it.path }
    val format: ModelFormat get() = mainFiles.firstOrNull()?.format ?: ModelFormat.GGUF
    val hasVisionCapability: Boolean
        get() = !isImageDiffusion && !isSpeechModel && (projectorFile != null || availableProjectors.isNotEmpty() || supportsVisionByRepo)
    val hasAudioCapability: Boolean
        get() = !isImageDiffusion && (supportsAudioByRepo || isSpeechModel)
    val hasMultimodalCapability: Boolean
        get() = !isImageDiffusion && !isSpeechModel && hasVisionCapability && hasAudioCapability
    val backendDisplayLabel: String get() = when {
        isImageDiffusion && format == ModelFormat.GGUF -> "Image • stable-diffusion.cpp GGUF"
        isTextToSpeechModel -> "Speech (TTS) • ${format.name}"
        isSpeechModel -> "Speech (STT) • ${format.name}"
        format == ModelFormat.GGUF -> "Text • llama.cpp GGUF"
        else -> format.backendLabel
    }
}

data class ResolvedRepoInfo(
    val repoId: String,
    val requestedRevision: String,
    val commitSha: String,
    val files: List<RepoFile>,
    val selectedFile: String? = null,
    val pipelineTag: String? = null,
    val tags: List<String> = emptyList(),
    val downloads: Long = 0L,
    val likes: Long = 0L,
    val lastModified: String? = null
) {
    val author: String get() = repoId.substringBefore('/', "")
    val modelName: String get() = repoId.substringAfter('/', repoId)
    val isTextToImage: Boolean
        get() = pipelineTag.equals("text-to-image", ignoreCase = true) ||
            tags.any { it.equals("text-to-image", ignoreCase = true) }
    val isTextToSpeech: Boolean
        get() = !isTextToImage && HuggingFaceModelResolver.detectIsTextToSpeech(
            pipelineTag = pipelineTag,
            tags = tags,
            repoId = repoId
        )
    val isSpeechRecognition: Boolean
        get() = !isTextToImage && HuggingFaceModelResolver.detectIsSpeechRecognition(
            pipelineTag = pipelineTag,
            tags = tags,
            repoId = repoId
        )
    val isSpeech: Boolean
        get() = !isTextToImage && (isSpeechRecognition || isTextToSpeech)
    val isVision: Boolean
        get() = !isTextToImage && !isSpeech && HuggingFaceModelResolver.detectIsVision(
            pipelineTag = pipelineTag,
            tags = tags,
            repoId = repoId,
            files = files
        )
    val isAudio: Boolean
        get() = !isTextToImage && HuggingFaceModelResolver.detectIsAudio(
            pipelineTag = pipelineTag,
            tags = tags,
            repoId = repoId,
            files = files
        )
    val isMultimodal: Boolean
        get() = !isTextToImage && !isSpeech && isVision && isAudio
}

data class ResolvedVariantsSelection(
    val variants: List<ModelVariant>,
    val preselectedVariant: ModelVariant?
)

object HuggingFaceModelResolver {
    private const val HF_HOST = "huggingface.co"

    private val VISION_PIPELINE_TAGS = setOf(
        "image-text-to-text",
        "image-to-text",
        "visual-question-answering",
        "any-to-any",
        "multimodal"
    )
    private val VISION_KEYWORDS = listOf(
        "vision", "vlm", "multimodal", "image-text-to-text", "image-to-text",
        "gemma-4", "gemma4", "gemma-3n", "gemma3n",
        "qwen2-vl", "qwen2_vl", "qwen2.5-vl", "qwen2_5_vl", "qwen3-vl", "qwen3_vl",
        "qwen2.5-omni", "qwen2_5_omni", "qwen3-omni", "qwen3_omni",
        "qwen3.5", "qwen3_5", "llava", "internvl", "smolvlm", "pixtral",
        "paligemma", "minicpm-v", "minicpm-o", "moondream", "idefics", "molmo",
        "florence", "phi-3-vision", "phi-4-multimodal", "phi4-multimodal",
        "llama-3.2-11b-vision", "llama-3.2-90b-vision", "aya-vision",
        "mistral-small-3.1", "glm-4v", "cogvlm", "deepseek-vl", "kimi-vl",
        "ovis", "janus", "muse-glimmer", "nemochonk"
    )
    private val SPEECH_STT_PIPELINE_TAGS = setOf(
        "automatic-speech-recognition",
        "speech-recognition",
        "voice-activity-detection"
    )
    private val SPEECH_STT_KEYWORDS = listOf(
        "automatic-speech-recognition", "speech-recognition", "speech-to-text",
        "whisper", "faster-whisper", "distil-whisper", "moonshine", "parakeet",
        "sensevoice", "wav2vec", "hubert", "canary", "seamless-m4t", "vosk",
        "silero-vad", "whisper-tiny", "whisper-base", "whisper-small", "whisper-medium", "whisper-large"
    )
    private val SPEECH_TTS_PIPELINE_TAGS = setOf(
        "text-to-speech",
        "text-to-audio"
    )
    private val SPEECH_TTS_KEYWORDS = listOf(
        "text-to-speech", "text-to-audio", "voice-cloning",
        "tinyvoca", "kokoro", "piper", "xtts", "chatterbox", "orpheus",
        "sesame-csm", "csm-1b", "cosyvoice", "f5-tts", "fish-speech",
        "parler-tts", "melotts", "supertonic", "kitten-tts", "kittentts",
        "spark-tts", "zonos", "outetts", "vibevoice"
    )
    private val SPEECH_TOKEN_REGEX = Regex("""(^|[^a-z0-9])(tts|stt|asr)([^a-z0-9]|$)""")
    private val AUDIO_PIPELINE_TAGS = setOf(
        "audio-text-to-text",
        "any-to-any",
        "automatic-speech-recognition",
        "audio-to-audio",
        "audio-classification",
        "text-to-speech",
        "text-to-audio"
    )
    private val AUDIO_KEYWORDS = listOf(
        "audio-text-to-text", "any-to-any", "automatic-speech-recognition",
        "text-to-speech", "text-to-audio",
        "gemma-4", "gemma4", "gemma-3n", "gemma3n",
        "qwen2.5-omni", "qwen2_5_omni", "qwen3-omni", "qwen3_omni",
        "qwen2-audio", "qwen2_audio", "phi-4-multimodal", "phi4-multimodal",
        "minicpm-o", "ultravox", "voxtral", "speech-to-text", "whisper", "omni"
    )
    private val AUDIO_FILE_KEYWORDS = listOf(
        "audio_encoder", "audio-encoder", "audio_tower", "audio-tower", "conformer"
    )

    fun detectIsTextToSpeech(
        pipelineTag: String? = null,
        tags: List<String> = emptyList(),
        repoId: String = ""
    ): Boolean {
        if (pipelineTag.equals("text-to-image", ignoreCase = true) ||
            tags.any { it.equals("text-to-image", ignoreCase = true) }
        ) return false
        val normPipeline = pipelineTag?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (normPipeline in SPEECH_TTS_PIPELINE_TAGS) return true
        if (tags.any { it.trim().lowercase(Locale.ROOT) in SPEECH_TTS_PIPELINE_TAGS }) return true
        val lowerRepo = repoId.lowercase(Locale.ROOT)
        if (SPEECH_TTS_KEYWORDS.any { kw ->
                tags.any { it.lowercase(Locale.ROOT).contains(kw) } || lowerRepo.contains(kw)
            }
        ) return true
        if (SPEECH_TOKEN_REGEX.containsMatchIn(lowerRepo) &&
            (lowerRepo.contains("tts") || tags.any { it.equals("tts", ignoreCase = true) })
        ) return true
        if (tags.any { it.equals("tts", ignoreCase = true) }) return true
        return false
    }

    fun detectIsSpeechRecognition(
        pipelineTag: String? = null,
        tags: List<String> = emptyList(),
        repoId: String = ""
    ): Boolean {
        if (pipelineTag.equals("text-to-image", ignoreCase = true) ||
            tags.any { it.equals("text-to-image", ignoreCase = true) }
        ) return false
        val normPipeline = pipelineTag?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (normPipeline in SPEECH_STT_PIPELINE_TAGS) return true
        if (tags.any { it.trim().lowercase(Locale.ROOT) in SPEECH_STT_PIPELINE_TAGS }) return true
        val lowerRepo = repoId.lowercase(Locale.ROOT)
        if (SPEECH_STT_KEYWORDS.any { kw ->
                tags.any { it.lowercase(Locale.ROOT).contains(kw) } || lowerRepo.contains(kw)
            }
        ) return true
        if (tags.any { it.equals("asr", ignoreCase = true) || it.equals("stt", ignoreCase = true) }) return true
        if (SPEECH_TOKEN_REGEX.findAll(lowerRepo).any { it.groupValues[2] in setOf("asr", "stt") }) return true
        return false
    }

    fun detectIsSpeech(
        pipelineTag: String? = null,
        tags: List<String> = emptyList(),
        repoId: String = ""
    ): Boolean = detectIsSpeechRecognition(pipelineTag, tags, repoId) ||
        detectIsTextToSpeech(pipelineTag, tags, repoId)

    fun detectIsVision(
        pipelineTag: String? = null,
        tags: List<String> = emptyList(),
        repoId: String = "",
        files: List<RepoFile> = emptyList()
    ): Boolean {
        if (pipelineTag.equals("text-to-image", ignoreCase = true) ||
            tags.any { it.equals("text-to-image", ignoreCase = true) }
        ) return false
        if (files.any { it.isProjector }) return true
        val normPipeline = pipelineTag?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (normPipeline in VISION_PIPELINE_TAGS) return true
        if (tags.any { it.trim().lowercase(Locale.ROOT) in VISION_PIPELINE_TAGS }) return true
        val lowerRepo = repoId.lowercase(Locale.ROOT)
        if (VISION_KEYWORDS.any { kw ->
                tags.any { it.lowercase(Locale.ROOT).contains(kw) } || lowerRepo.contains(kw)
            }
        ) return true
        return false
    }

    fun detectIsAudio(
        pipelineTag: String? = null,
        tags: List<String> = emptyList(),
        repoId: String = "",
        files: List<RepoFile> = emptyList()
    ): Boolean {
        if (pipelineTag.equals("text-to-image", ignoreCase = true) ||
            tags.any { it.equals("text-to-image", ignoreCase = true) }
        ) return false
        if (detectIsSpeech(pipelineTag, tags, repoId)) return true
        val normPipeline = pipelineTag?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (normPipeline in AUDIO_PIPELINE_TAGS) return true
        if (tags.any { it.trim().lowercase(Locale.ROOT) in AUDIO_PIPELINE_TAGS }) return true
        val lowerRepo = repoId.lowercase(Locale.ROOT)
        if (AUDIO_KEYWORDS.any { kw ->
                tags.any { it.lowercase(Locale.ROOT).contains(kw) } || lowerRepo.contains(kw)
            }
        ) return true
        if (files.any { file ->
                val lowerName = file.fileName.lowercase(Locale.ROOT)
                AUDIO_FILE_KEYWORDS.any { lowerName.contains(it) }
            }
        ) return true
        return false
    }

    fun formatCompactCount(value: Long): String {
        val abs = value.coerceAtLeast(0L)
        return when {
            abs >= 1_000_000L -> String.format(Locale.US, "%.2fm", abs / 1_000_000.0).replace(".00m", "m")
            abs >= 1_000L -> String.format(Locale.US, "%.2fk", abs / 1_000.0).replace(".00k", "k")
            else -> abs.toString()
        }
    }

    fun formatRelativeAge(isoTimestamp: String?): String? {
        if (isoTimestamp.isNullOrBlank()) return null
        val epochMs = runCatching { java.time.Instant.parse(isoTimestamp).toEpochMilli() }.getOrNull() ?: return null
        val diffSec = ((System.currentTimeMillis() - epochMs) / 1000L).coerceAtLeast(0L)
        return when {
            diffSec < 60L -> "just now"
            diffSec < 3600L -> "${diffSec / 60L} min ago"
            diffSec < 86_400L -> {
                val h = diffSec / 3600L
                if (h == 1L) "1 hour ago" else "$h hours ago"
            }
            diffSec < 604_800L -> {
                val d = diffSec / 86_400L
                if (d == 1L) "1 day ago" else "$d days ago"
            }
            diffSec < 2_592_000L -> {
                val w = diffSec / 604_800L
                if (w == 1L) "1 week ago" else "$w weeks ago"
            }
            diffSec < 31_536_000L -> {
                val m = diffSec / 2_592_000L
                if (m == 1L) "1 month ago" else "$m months ago"
            }
            else -> {
                val y = diffSec / 31_536_000L
                if (y == 1L) "1 year ago" else "$y years ago"
            }
        }
    }

    /**
     * Searches public Hugging Face model repositories by name/keyword (and optional author/sort),
     * automatically tagging each result as vision or text based on pipeline tag, tags, and name.
     */
    suspend fun searchRepositories(
        query: String,
        author: String? = null,
        sort: HfSearchSort = HfSearchSort.Relevance,
        limit: Int = 25,
        token: String? = null
    ): Result<List<HfSearchResult>> = withContext(Dispatchers.IO) {
        val cleanQuery = query.trim()
        val cleanAuthor = author?.trim()?.takeIf { it.isNotBlank() }
        if (cleanQuery.isBlank() && cleanAuthor == null) {
            return@withContext Result.success(emptyList())
        }
        val client = ModelDownloadUrlPolicy.configureClient(baseHttpClient.newBuilder()) { token }.build()
        val urlBuilder = HttpUrl.Builder()
            .scheme("https")
            .host(HF_HOST)
            .addPathSegment("api")
            .addPathSegment("models")
            .addQueryParameter("limit", limit.coerceIn(1, 50).toString())
            .addQueryParameter("full", "true")
        if (cleanQuery.isNotBlank()) urlBuilder.addQueryParameter("search", cleanQuery)
        if (cleanAuthor != null) urlBuilder.addQueryParameter("author", cleanAuthor)
        sort.apiValue?.let { apiSort ->
            urlBuilder.addQueryParameter("sort", apiSort)
            urlBuilder.addQueryParameter("direction", "-1")
        }
        val request = Request.Builder()
            .url(urlBuilder.build())
            .header("Accept", "application/json")
            .header("User-Agent", "Solus/1.0 Android")
            .build()
        val response = try {
            client.newCall(request).execute()
        } catch (e: IOException) {
            return@withContext Result.failure(
                IOException(NetworkUtils.friendlyErrorMessage(e, target = "Hugging Face"), e)
            )
        }
        val code = response.code
        val body = response.body.string()
        response.close()
        if (code !in 200..299) {
            return@withContext Result.failure(
                IOException("Hugging Face search returned HTTP $code: ${body.take(180)}")
            )
        }
        val parsed = try {
            val arr = JSONArray(body)
            val list = mutableListOf<HfSearchResult>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val repoId = obj.optString("id", obj.optString("modelId", "")).trim()
                if (repoId.isBlank() || !repoId.contains('/')) continue
                val pipelineTag = obj.optString("pipeline_tag", "").trim().ifBlank { null }
                val tags = mutableListOf<String>()
                val tagsArr = obj.optJSONArray("tags")
                if (tagsArr != null) {
                    for (t in 0 until tagsArr.length()) {
                        val v = tagsArr.optString(t, "").trim()
                        if (v.isNotBlank()) tags.add(v)
                    }
                }
                val isTextToImage = pipelineTag.equals("text-to-image", ignoreCase = true) ||
                    tags.any { it.equals("text-to-image", ignoreCase = true) }
                val isTextToSpeech = !isTextToImage && detectIsTextToSpeech(
                    pipelineTag = pipelineTag,
                    tags = tags,
                    repoId = repoId
                )
                val isSpeech = !isTextToImage && (isTextToSpeech || detectIsSpeechRecognition(
                    pipelineTag = pipelineTag,
                    tags = tags,
                    repoId = repoId
                ))
                val isVision = !isTextToImage && !isSpeech && detectIsVision(
                    pipelineTag = pipelineTag,
                    tags = tags,
                    repoId = repoId
                )
                val isAudio = !isTextToImage && (isSpeech || detectIsAudio(
                    pipelineTag = pipelineTag,
                    tags = tags,
                    repoId = repoId
                ))
                list.add(
                    HfSearchResult(
                        repoId = repoId,
                        author = repoId.substringBefore('/'),
                        modelName = repoId.substringAfter('/'),
                        pipelineTag = pipelineTag,
                        tags = tags,
                        downloads = obj.optLong("downloads", 0L),
                        likes = obj.optLong("likes", 0L),
                        lastModified = obj.optString("lastModified", "").trim().ifBlank { null },
                        isVision = isVision,
                        isAudio = isAudio,
                        isSpeech = isSpeech,
                        isTextToSpeech = isTextToSpeech,
                        isTextToImage = isTextToImage
                    )
                )
            }
            list
        } catch (e: Exception) {
            return@withContext Result.failure(IOException("Failed to parse Hugging Face search results: ${e.message}", e))
        }
        Result.success(parsed)
    }

    private val baseHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    private val SHARD_PATTERN = Regex("""^(.*?)[-_.](\d+)[-_.]of[-_.](\d+)\.gguf$""", RegexOption.IGNORE_CASE)
    private val NEXT_LINK_REGEX = Regex("""<([^>]+)>;\s*rel="next"""", RegexOption.IGNORE_CASE)

    /**
     * Parses structured Hugging Face input with full support for:
     * - Direct repository IDs: "owner/repo"
     * - Web homepages: "https://huggingface.co/owner/repo"
     * - Tree URLs: "https://huggingface.co/owner/repo/tree/branch/subpath"
     * - Blob / Resolve URLs: "https://huggingface.co/owner/repo/blob/revision/path/model.gguf"
     * - File shorthand: "owner/repo/path/model.gguf"
     */
    fun parseInput(input: String): ParsedHfInput {
        val clean = input.trim()
        if (clean.isBlank()) return ParsedHfInput(repoId = "")

        val urlInput = if (clean.startsWith("$HF_HOST/", ignoreCase = true)) "https://$clean" else clean
        val url = urlInput.toHttpUrlOrNull()
        if (url != null && url.host.equals(HF_HOST, ignoreCase = true)) {
            val segments = url.pathSegments.filter { it.isNotBlank() }
            if (segments.size < 2) return ParsedHfInput(repoId = "")

            val owner = segments[0]
            val repo = segments[1]
            val repoId = "$owner/$repo"

            if (segments.size == 2) {
                return ParsedHfInput(repoId = repoId, kind = HfInputKind.REPOSITORY)
            }

            val marker = segments[2].lowercase(Locale.ROOT)
            if (marker == "tree" || marker == "blob" || marker == "resolve") {
                val revision = if (segments.size >= 4) segments[3] else null
                val remainingPath = if (segments.size >= 5) {
                    segments.drop(4).joinToString("/")
                } else null

                val kind = when {
                    marker == "blob" || marker == "resolve" -> HfInputKind.FILE
                    !remainingPath.isNullOrBlank() -> HfInputKind.FOLDER
                    else -> HfInputKind.REPOSITORY
                }
                return ParsedHfInput(
                    repoId = repoId,
                    requestedRevision = revision,
                    path = remainingPath,
                    kind = kind
                )
            }

            // URL with path directly after repo
            val path = segments.drop(2).joinToString("/")
            val isFile = ModelFormat.fromFileName(path) != null || PortableCompanionFiles.unsupported(path) != null
            return ParsedHfInput(
                repoId = repoId,
                requestedRevision = null,
                path = path,
                kind = if (isFile) HfInputKind.FILE else HfInputKind.FOLDER
            )
        }

        // Shorthand handling: e.g. "owner/repo" or "owner/repo/file.gguf"
        val stripped = clean.removePrefix("https://").removePrefix("http://").removePrefix("$HF_HOST/")
        val segments = stripped.split('/').filter { it.isNotBlank() }
        if (segments.size < 2) {
            return ParsedHfInput(repoId = clean)
        }

        val repoId = "${segments[0]}/${segments[1]}"
        if (segments.size == 2) {
            return ParsedHfInput(repoId = repoId, kind = HfInputKind.REPOSITORY)
        }

        val path = segments.drop(2).joinToString("/")
        val isFile = ModelFormat.fromFileName(path) != null || PortableCompanionFiles.unsupported(path) != null
        return ParsedHfInput(
            repoId = repoId,
            requestedRevision = null,
            path = path,
            kind = if (isFile) HfInputKind.FILE else HfInputKind.FOLDER
        )
    }

    /**
     * Backward-compatible parse helper.
     */
    fun parseRepoAndPath(input: String): Pair<String, String?> {
        val parsed = parseInput(input)
        return Pair(parsed.repoId, parsed.path)
    }

    /**
     * Queries the Hugging Face API to resolve the repository's immutable commit SHA
     * and recursive file tree with pagination.
     */
    suspend fun resolveRepository(
        input: String,
        token: String? = null,
        revision: String? = null
    ): Result<ResolvedRepoInfo> = withContext(Dispatchers.IO) {
        val parsed = parseInput(input)
        val repoId = parsed.repoId
        if (repoId.isBlank() || !repoId.contains('/')) {
            return@withContext Result.failure(IllegalArgumentException("Invalid Hugging Face repository identifier: '$input'"))
        }

        val effectiveRevision = revision?.ifBlank { null } ?: parsed.requestedRevision ?: "main"
        val client = ModelDownloadUrlPolicy.configureClient(baseHttpClient.newBuilder()) { token }.build()

        // 1. Resolve commit SHA via /api/models/{repoId}/revision/{encodedRevision}
        val modelApiUrl = HttpUrl.Builder()
            .scheme("https")
            .host(HF_HOST)
            .addPathSegment("api")
            .addPathSegment("models")
            .apply {
                repoId.split('/').filter { it.isNotBlank() }.forEach { addPathSegment(it) }
            }
            .addPathSegment("revision")
            .addPathSegment(effectiveRevision)
            .build()
        val modelRequest = Request.Builder()
            .url(modelApiUrl)
            .header("Accept", "application/json")
            .header("User-Agent", "Solus/1.0 Android")
            .build()

        val modelResponse = try {
            client.newCall(modelRequest).execute()
        } catch (e: IOException) {
            return@withContext Result.failure(
                IOException(NetworkUtils.friendlyErrorMessage(e, target = "Hugging Face"), e)
            )
        }

        val modelCode = modelResponse.code
        val modelBody = modelResponse.body.string()
        modelResponse.close()

        if (modelCode == 401 || modelCode == 403) {
            return@withContext Result.failure(
                IOException(
                    "Hugging Face repository '$repoId' requires authentication or access permission (HTTP $modelCode). " +
                        "Please configure your Hugging Face token in Settings (⚙️)."
                )
            )
        }
        if (modelCode == 404) {
            return@withContext Result.failure(
                IOException(
                    "Hugging Face repository '$repoId' (revision '$effectiveRevision') was not found or is inaccessible (HTTP 404). " +
                        "If this is a private or gated repository, please configure your Hugging Face token in Settings (⚙️)."
                )
            )
        }
        if (modelCode !in 200..299) {
            return@withContext Result.failure(
                IOException("Hugging Face API returned error HTTP $modelCode: ${modelBody.take(200)}")
            )
        }

        val json = try {
            JSONObject(modelBody)
        } catch (e: Exception) {
            return@withContext Result.failure(IOException("Failed to parse repository metadata from Hugging Face: ${e.message}", e))
        }

        val commitSha = json.optString("sha", "").trim()
        if (commitSha.isBlank()) {
            return@withContext Result.failure(
                IOException("Failed to resolve immutable commit SHA for revision '$effectiveRevision' in repository '$repoId'.")
            )
        }
        val pipelineTag = json.optString("pipeline_tag", "").trim().ifBlank { null }
        val repoTags = buildList {
            val tagsArr = json.optJSONArray("tags")
            if (tagsArr != null) {
                for (i in 0 until tagsArr.length()) {
                    val tag = tagsArr.optString(i, "").trim()
                    if (tag.isNotBlank()) add(tag)
                }
            }
        }

        // 2. Fetch recursive file tree with pagination
        val allFiles = mutableListOf<RepoFile>()
        val initialTreeUrl = HttpUrl.Builder()
            .scheme("https")
            .host(HF_HOST)
            .addPathSegment("api")
            .addPathSegment("models")
            .apply {
                repoId.split('/').filter { it.isNotBlank() }.forEach { addPathSegment(it) }
            }
            .addPathSegment("tree")
            .addPathSegment(commitSha)
            .addQueryParameter("recursive", "true")
            .build()
            .toString()
        var nextUrl: String? = initialTreeUrl
        var treeSucceeded = false

        while (!nextUrl.isNullOrBlank()) {
            coroutineContext.ensureActive()
            val treeReq = Request.Builder()
                .url(nextUrl)
                .header("Accept", "application/json")
                .header("User-Agent", "Solus/1.0 Android")
                .build()

            val treeResp = try {
                client.newCall(treeReq).execute()
            } catch (e: IOException) {
                return@withContext Result.failure(
                    IOException(NetworkUtils.friendlyErrorMessage(e, target = "Hugging Face"), e)
                )
            }

            if (!treeResp.isSuccessful) {
                val errCode = treeResp.code
                val errBody = treeResp.body.string().take(200)
                treeResp.close()
                return@withContext Result.failure(
                    IOException("Hugging Face tree API returned error HTTP $errCode: $errBody")
                )
            }

            treeSucceeded = true
            val treeBody = treeResp.body.string()
            val linkHeader = treeResp.header("Link")
            treeResp.close()

            try {
                val array = JSONArray(treeBody)
                for (i in 0 until array.length()) {
                    val item = array.getJSONObject(i)
                    val type = item.optString("type", "file")
                    if (type != "directory") {
                        val path = item.optString("path", "")
                        val size = item.optLong("size", 0L)
                        val lfsObj = item.optJSONObject("lfs")
                        val lfsOid = lfsObj?.optString("oid")?.ifBlank { null }
                        val lfsSha = lfsObj?.optString("sha256")?.ifBlank { null }
                        val candidate = (lfsOid ?: lfsSha)?.trim()?.lowercase(Locale.ROOT)
                        val sha256 = if (candidate != null && candidate.length == 64 && candidate.all { c -> c in "0123456789abcdef" }) candidate else null
                        if (path.isNotBlank()) {
                            allFiles.add(RepoFile(path = path, sizeBytes = size, sha256 = sha256))
                        }
                    }
                }
            } catch (e: Exception) {
                return@withContext Result.failure(IOException("Failed to parse file tree from Hugging Face: ${e.message}", e))
            }

            nextUrl = if (!linkHeader.isNullOrBlank()) {
                NEXT_LINK_REGEX.find(linkHeader)?.groupValues?.get(1)
            } else null
        }

        // Fallback to siblings from model API response if tree endpoint was unavailable
        if (!treeSucceeded || allFiles.isEmpty()) {
            val siblings = json.optJSONArray("siblings")
            if (siblings != null) {
                for (i in 0 until siblings.length()) {
                    val sib = siblings.getJSONObject(i)
                    val rfilename = sib.optString("rfilename", "")
                    if (rfilename.isNotBlank()) {
                        allFiles.add(RepoFile(path = rfilename))
                    }
                }
            }
        }

        val downloads = json.optLong("downloads", 0L)
        val likes = json.optLong("likes", 0L)
        val lastModified = json.optString("lastModified", "").trim().ifBlank { null }

        Result.success(
            ResolvedRepoInfo(
                repoId = repoId,
                requestedRevision = effectiveRevision,
                commitSha = commitSha,
                files = allFiles,
                selectedFile = parsed.path,
                pipelineTag = pipelineTag,
                tags = repoTags,
                downloads = downloads,
                likes = likes,
                lastModified = lastModified
            )
        )
    }

    /**
     * Groups files from a repository into downloadable model variants (single GGUF models or split shard sets),
     * enforcing directory isolation and complete 1..N shard index sequences.
     */
    fun groupVariants(repoInfo: ResolvedRepoInfo): List<ModelVariant> {
        val ggufFiles = repoInfo.files.filter { it.isGguf }
        val projectors = ggufFiles.filter { it.isProjector }
        val nonProjectors = ggufFiles.filter { !it.isProjector && !it.isAdapterOrHelper }

        val variants = mutableListOf<ModelVariant>()

        // Group split shards by repository directory, base name, and declared total
        val shardGroups = mutableMapOf<String, MutableList<Pair<Int, RepoFile>>>()
        val shardDeclaredTotals = mutableMapOf<String, Int>()
        val shardBaseNames = mutableMapOf<String, String>()
        val singleFiles = mutableListOf<RepoFile>()

        for (file in nonProjectors) {
            val match = SHARD_PATTERN.find(file.fileName)
            if (match != null) {
                val base = match.groupValues[1]
                val idx = match.groupValues[2].toIntOrNull() ?: 1
                val total = match.groupValues[3].toIntOrNull() ?: 1
                val dir = file.directory
                val groupKey = if (dir.isNotBlank()) "$dir/$base-$total" else "$base-$total"

                shardGroups.computeIfAbsent(groupKey) { mutableListOf() }.add(Pair(idx, file))
                shardDeclaredTotals[groupKey] = total
                shardBaseNames[groupKey] = base
            } else {
                singleFiles.add(file)
            }
        }

        // Validate and build split variants: require complete 1..N indices
        for ((groupKey, parts) in shardGroups) {
            val declaredTotal = shardDeclaredTotals[groupKey] ?: parts.size
            val presentIndices = parts.map { it.first }.toSet()
            val expectedIndices = (1..declaredTotal).toSet()

            // Only group if complete and unique indices 1..N are satisfied
            if (presentIndices == expectedIndices && parts.size == declaredTotal) {
                val sorted = parts.sortedBy { it.first }.map { it.second }
                val baseName = shardBaseNames[groupKey] ?: groupKey.substringBeforeLast('-')
                val matchingProj = findMatchingProjector(baseName, projectors)
                variants.add(
                    ModelVariant(
                        name = baseName,
                        mainFiles = sorted,
                        availableProjectors = projectors,
                        projectorFile = matchingProj,
                        isSplit = true,
                        totalSizeBytes = sorted.sumOf { it.sizeBytes } + (matchingProj?.sizeBytes ?: 0L),
                        supportsVisionByRepo = repoInfo.isVision,
                        supportsAudioByRepo = repoInfo.isAudio,
                        isSpeechModel = repoInfo.isSpeech,
                        isTextToSpeechModel = repoInfo.isTextToSpeech
                    )
                )
            }
        }

        // Build single file variants
        val isDiffusionRepo = repoInfo.isTextToImage
        for (file in singleFiles) {
            val name = file.fileName.substringBeforeLast('.')
            val isDiffusionVariant = !file.isProjector && isDiffusionRepo
            val matchingProj = if (isDiffusionVariant) null else findMatchingProjector(name, projectors)
            variants.add(
                ModelVariant(
                    name = name,
                    mainFiles = listOf(file),
                    availableProjectors = if (isDiffusionVariant) emptyList() else projectors,
                    projectorFile = matchingProj,
                    isSplit = false,
                    totalSizeBytes = file.sizeBytes + (matchingProj?.sizeBytes ?: 0L),
                    isImageDiffusion = isDiffusionVariant,
                    supportsVisionByRepo = !isDiffusionVariant && repoInfo.isVision,
                    supportsAudioByRepo = !isDiffusionVariant && repoInfo.isAudio,
                    isSpeechModel = !isDiffusionVariant && repoInfo.isSpeech,
                    isTextToSpeechModel = !isDiffusionVariant && repoInfo.isTextToSpeech
                )
            )
        }

        // Build single file variants for non-GGUF supported formats (.task and .litertlm)
        val nonGgufSupportedFiles = repoInfo.files.filter { it.isLiteRt || it.isTask }
        for (file in nonGgufSupportedFiles) {
            val name = file.fileName.substringBeforeLast('.')
            variants.add(
                ModelVariant(
                    name = name,
                    mainFiles = listOf(file),
                    availableProjectors = emptyList(),
                    projectorFile = null,
                    isSplit = false,
                    totalSizeBytes = file.sizeBytes,
                    supportsVisionByRepo = repoInfo.isVision,
                    supportsAudioByRepo = repoInfo.isAudio,
                    isSpeechModel = repoInfo.isSpeech,
                    isTextToSpeechModel = repoInfo.isTextToSpeech
                )
            )
        }

        variants.addAll(
            portableVariants(
                files = repoInfo.files,
                isVisionRepo = repoInfo.isVision,
                isAudioRepo = repoInfo.isAudio,
                isSpeechRepo = repoInfo.isSpeech,
                isTextToSpeechRepo = repoInfo.isTextToSpeech,
                isImageDiffusionRepo = repoInfo.isTextToImage
            )
        )
        return variants
    }

    private fun portableVariants(
        files: List<RepoFile>,
        isVisionRepo: Boolean = false,
        isAudioRepo: Boolean = false,
        isSpeechRepo: Boolean = false,
        isTextToSpeechRepo: Boolean = false,
        isImageDiffusionRepo: Boolean = false
    ): List<ModelVariant> {
        val pipelineVariants = files.filter { it.fileName == "model_index.json" }.flatMap { index ->
            val prefix = index.directory.takeIf { it.isNotBlank() }?.plus("/").orEmpty()
            fun relative(file: RepoFile) = file.path.removePrefix(prefix)
            val components = files.filter { it.path.startsWith(prefix) && relative(it).substringBefore('/') in setOf("text_encoder", "unet", "vae", "vae_decoder", "tokenizer", "scheduler") &&
                (it.format?.isPortable == true || it.fileName.endsWith(".json") || it.fileName in setOf("merges.txt", "vocab.json") || it.fileName.endsWith(".onnx_data") || it.fileName.endsWith(".data")) }
            listOf(ModelFormat.Safetensors, ModelFormat.Onnx).mapNotNull { format ->
                val weightNames = if (format == ModelFormat.Safetensors) setOf("text_encoder/model.safetensors", "unet/diffusion_pytorch_model.safetensors", "vae/diffusion_pytorch_model.safetensors")
                    else setOf("text_encoder/model.onnx", "unet/model.onnx", "vae_decoder/model.onnx")
                val mainName = weightNames.first { it.startsWith("unet/") }
                val main = components.firstOrNull { relative(it) == mainName } ?: return@mapNotNull null
                // Choose one precision per component. External ONNX data is discovered from these graphs.
                val selected = components.filter { relative(it) in weightNames || it.fileName.endsWith(".json") || it.fileName == "merges.txt" }
                ModelVariant("Complete diffusion pipeline (${format.name})", listOf(main),
                    companionFiles = (listOf(index) + selected.filter { it != main }),
                    totalSizeBytes = (selected + index).sumOf { it.sizeBytes },
                    isImageDiffusion = true)
            }
        }
        val portable = files.filter { it.format?.isPortable == true }
        val shardPattern = Regex("""^(.*?)-(\d+)-of-(\d+)\.safetensors$""", RegexOption.IGNORE_CASE)
        val groups = portable.groupBy { file ->
            val match = shardPattern.matchEntire(file.fileName)
            if (match != null) "${file.directory}/${match.groupValues[1]}#${match.groupValues[3]}" else file.path
        }
        return pipelineVariants + groups.values.mapNotNull { unsorted ->
            val main = unsorted.sortedBy { it.path }
            val first = main.first()
            val shard = shardPattern.matchEntire(first.fileName)
            if (shard != null) {
                val total = shard.groupValues[3].toIntOrNull() ?: return@mapNotNull null
                val indices = main.mapNotNull { shardPattern.matchEntire(it.fileName)?.groupValues?.get(2)?.toIntOrNull() }
                if (total !in 1..10000 || indices.toSet() != (1..total).toSet() || indices.size != total) return@mapNotNull null
            }
            val ancestors = generateSequence(first.directory) { current -> if (current.isBlank()) null else current.substringBeforeLast('/', "") }.toList()
            val companionNames = listOf("config.json", "tokenizer.json", "tokenizer_config.json", "generation_config.json", "special_tokens_map.json", "preprocessor_config.json", "processor_config.json", "vocab.json", "merges.txt")
            val companions = companionNames.mapNotNull { name ->
                ancestors.firstNotNullOfOrNull { dir -> files.firstOrNull { it.directory == dir && it.fileName == name } }
            }.toMutableList()
            if (first.format == ModelFormat.Safetensors) {
                val base = shard?.groupValues?.get(1) ?: first.fileName.removeSuffix(".safetensors")
                files.firstOrNull { it.directory == first.directory && it.fileName == "$base.safetensors.index.json" }?.let(companions::add)
            }
            if (first.format == ModelFormat.Onnx && first.fileName in setOf("decoder_model.onnx", "encoder_model.onnx")) {
                val paired = if (first.fileName == "decoder_model.onnx") "encoder_model.onnx" else "decoder_model.onnx"
                files.firstOrNull { it.directory == first.directory && it.fileName == paired }?.let(companions::add)
            }
            if (first.format == ModelFormat.Onnx) {
                // Include conventional external data for these graphs only. Other locations are
                // read from each ONNX graph by the downloader, not guessed from unrelated variants.
                val graphNames = (main + companions.filter { it.format == ModelFormat.Onnx }).map { it.fileName }
                val dataNames = graphNames.flatMap { graph -> listOf("${graph}_data", "$graph.data",
                    "${graph.removeSuffix(".onnx")}.data", "${graph.removeSuffix(".onnx")}.onnx_data") }.toSet()
                companions.addAll(files.filter { it.directory == first.directory && it.fileName in dataNames })
            }
            ModelVariant(
                name = first.fileName.substringBeforeLast('.') + " (${first.format!!.name})",
                mainFiles = main,
                companionFiles = companions.distinctBy { it.path },
                totalSizeBytes = (main + companions).distinctBy { it.path }.sumOf { it.sizeBytes },
                isImageDiffusion = isImageDiffusionRepo,
                supportsVisionByRepo = !isImageDiffusionRepo && isVisionRepo,
                supportsAudioByRepo = !isImageDiffusionRepo && isAudioRepo,
                isSpeechModel = !isImageDiffusionRepo && isSpeechRepo,
                isTextToSpeechModel = !isImageDiffusionRepo && isTextToSpeechRepo
            )
        }
    }

    /**
     * Filters and preselects variants according to the parsed Hugging Face input.
     *
     * Rules:
     * - Match decoded repository-relative paths exactly and case-sensitively.
     * - No double URL-decoding (parsed.path is already decoded).
     * - Bounded folder matching by directory path and '/'.
     * - For a shard link, select the complete variant containing that exact shard.
     * - For repository and folder links, require explicit variant selection (preselected = null).
     */
    fun selectVariants(
        parsed: ParsedHfInput,
        allVariants: List<ModelVariant>
    ): ResolvedVariantsSelection {
        if (parsed.kind == HfInputKind.FILE) {
            PortableCompanionFiles.unsupported(parsed.path.orEmpty())?.let { throw IllegalArgumentException(it) }
        }
        if (allVariants.isEmpty()) {
            throw NoSuchElementException("Supported model files weren't found in repository ${parsed.repoId}. Look for a .safetensors version of this model with config.json and tokenizer files, or supported GGUF, LiteRT-LM, MediaPipe task, ONNX or TFLite files.")
        }

        return when (parsed.kind) {
            HfInputKind.FOLDER -> {
                val folderPrefix = parsed.path?.trim('/')
                val filtered = if (!folderPrefix.isNullOrBlank()) {
                    allVariants.filter { v ->
                        v.mainFiles.any { file ->
                            file.directory == folderPrefix || file.directory.startsWith("$folderPrefix/")
                        }
                    }
                } else {
                    allVariants
                }

                if (filtered.isEmpty()) {
                    throw NoSuchElementException("No supported model files found in folder '${parsed.path}' in repository ${parsed.repoId}.")
                }

                ResolvedVariantsSelection(variants = filtered, preselectedVariant = null)
            }

            HfInputKind.FILE -> {
                val reqFile = parsed.path?.trim('/')
                if (reqFile.isNullOrBlank()) {
                    ResolvedVariantsSelection(variants = allVariants, preselectedVariant = null)
                } else {
                    val matched = allVariants.firstOrNull { v ->
                        v.mainFiles.any { it.path == reqFile }
                    } ?: throw NoSuchElementException("Requested file '$reqFile' was not found or has an incomplete model shard set in ${parsed.repoId}.")

                    ResolvedVariantsSelection(variants = allVariants, preselectedVariant = matched)
                }
            }

            HfInputKind.REPOSITORY -> {
                ResolvedVariantsSelection(variants = allVariants, preselectedVariant = null)
            }
        }
    }

    /**
     * Finds a companion projector ONLY when a clear repository-declared naming match exists.
     * No fallback to a random projector.
     */
    private fun findMatchingProjector(modelName: String, projectors: List<RepoFile>): RepoFile? {
        if (projectors.isEmpty()) return null
        val lowerModel = modelName.lowercase(Locale.ROOT)

        // Exact match with mmproj or projector naming pattern
        val exact = projectors.firstOrNull { proj ->
            val lowerProj = proj.fileName.lowercase(Locale.ROOT)
            val projWithoutExt = lowerProj.substringBeforeLast('.')
            projWithoutExt.equals("mmproj-$lowerModel", ignoreCase = true) ||
                projWithoutExt.equals("$lowerModel-mmproj", ignoreCase = true) ||
                (lowerModel.contains("vision") && projWithoutExt.contains("vision") && projWithoutExt.contains(lowerModel.take(6)))
        }
        if (exact != null) return exact

        // Match generic repo-wide projectors (e.g. unsloth's mmproj-F16.gguf / mmproj-Q8_0.gguf / mmproj-BF16.gguf)
        val genericPattern = Regex("""^mmproj(?:[-_]model)?[-_](q8_0|f16|bf16|f32)$""", RegexOption.IGNORE_CASE)
        val generic = projectors.filter { proj ->
            genericPattern.matches(proj.fileName.substringBeforeLast('.'))
        }
        if (generic.isNotEmpty()) {
            fun priority(file: RepoFile): Int {
                val base = file.fileName.substringBeforeLast('.').lowercase(Locale.ROOT)
                return when {
                    base.endsWith("q8_0") -> 0
                    base.endsWith("f16") -> 1
                    base.endsWith("bf16") -> 2
                    else -> 3
                }
            }
            return generic.minByOrNull(::priority)
        }

        // Single projector matching a shared base prefix (e.g. gemma-4-E2B-it-IQ4_NL vs mmproj-gemma-4-E2B-it-F16)
        val modelStem = lowerModel.substringBeforeLast('-').substringBeforeLast('_')
        if (modelStem.length >= 6) {
            val stemMatches = projectors.filter { proj ->
                proj.fileName.lowercase(Locale.ROOT).contains(modelStem)
            }
            if (stemMatches.isNotEmpty()) {
                return stemMatches.minByOrNull { proj ->
                    val base = proj.fileName.substringBeforeLast('.').lowercase(Locale.ROOT)
                    when {
                        base.endsWith("q8_0") -> 0
                        base.endsWith("f16") -> 1
                        base.endsWith("bf16") -> 2
                        else -> 3
                    }
                }
            }
        }
        return null
    }

    /**
     * Constructs a validated [ModelDownloadSpec] for downloading a complete multi-artifact bundle
     * with immutable commit SHA resolution.
     */
    fun createDownloadSpec(
        repoInfo: ResolvedRepoInfo,
        variant: ModelVariant,
        modelId: String,
        selectedProjector: RepoFile? = null
    ): ModelDownloadSpec {
        val artifactSpecs = mutableListOf<DownloadArtifactSpec>()
        val commitSha = repoInfo.commitSha.ifBlank { "main" }
        val effectiveProjector = selectedProjector

        val pipelineRoot = variant.companionFiles.firstOrNull { it.fileName == "model_index.json" }?.directory
        (variant.mainFiles + variant.companionFiles).distinctBy { it.path }.forEachIndexed { idx, file ->
            val downloadUrl = HttpUrl.Builder()
                .scheme("https")
                .host(HF_HOST)
                .apply {
                    repoInfo.repoId.split('/').filter { it.isNotBlank() }.forEach { addPathSegment(it) }
                }
                .addPathSegment("resolve")
                .addPathSegment(commitSha)
                .apply {
                    file.path.split('/').filter { it.isNotBlank() }.forEach { addPathSegment(it) }
                }
                .addQueryParameter("download", "true")
                .build()
                .toString()
            artifactSpecs.add(
                DownloadArtifactSpec(
                    downloadUrl = downloadUrl,
                    fileName = if (pipelineRoot != null) file.path.removePrefix(if (pipelineRoot.isBlank()) "" else "$pipelineRoot/") else file.fileName,
                    role = if (variant.isSplit) ArtifactRole.Shard else ArtifactRole.Main,
                    shardIndex = if (variant.isSplit) idx else -1,
                    totalShards = if (variant.isSplit) variant.mainFiles.size else -1,
                    expectedSizeBytes = file.sizeBytes,
                    expectedSha256 = file.sha256
                )
            )
        }

        if (effectiveProjector != null) {
            val downloadUrl = HttpUrl.Builder()
                .scheme("https")
                .host(HF_HOST)
                .apply {
                    repoInfo.repoId.split('/').filter { it.isNotBlank() }.forEach { addPathSegment(it) }
                }
                .addPathSegment("resolve")
                .addPathSegment(commitSha)
                .apply {
                    effectiveProjector.path.split('/').filter { it.isNotBlank() }.forEach { addPathSegment(it) }
                }
                .addQueryParameter("download", "true")
                .build()
                .toString()
            artifactSpecs.add(
                DownloadArtifactSpec(
                    downloadUrl = downloadUrl,
                    fileName = effectiveProjector.fileName,
                    role = ArtifactRole.Projector,
                    expectedSizeBytes = effectiveProjector.sizeBytes,
                    expectedSha256 = effectiveProjector.sha256
                )
            )
        }

        val isLiteRt = variant.mainFiles.firstOrNull()?.isLiteRt == true
        val isTask = variant.mainFiles.firstOrNull()?.isTask == true
        val isMultimodal = !variant.isImageDiffusion && !variant.isSpeechModel && (
            effectiveProjector != null ||
                (variant.format != ModelFormat.GGUF && repoInfo.isVision)
            )
        val isAudio = !variant.isImageDiffusion && (
            variant.isSpeechModel ||
                (variant.format == ModelFormat.GGUF && effectiveProjector != null && repoInfo.isAudio) ||
                (variant.format != ModelFormat.GGUF && repoInfo.isAudio)
            )
        val capabilities = when {
            variant.isImageDiffusion && variant.format == ModelFormat.GGUF -> ModelCapabilities(
                supportsText = false,
                supportsVision = false,
                supportsAudio = false,
                contextLength = 77,
                task = com.shounak.localmeshai.models.ModelTask.ImageGeneration
            )
            variant.isSpeechModel && !variant.isTextToSpeechModel -> ModelCapabilities(
                supportsText = false,
                supportsVision = false,
                supportsAudio = true,
                task = com.shounak.localmeshai.models.ModelTask.SpeechRecognition
            )
            variant.isTextToSpeechModel -> ModelCapabilities(
                supportsText = true,
                supportsVision = false,
                supportsAudio = true,
                task = com.shounak.localmeshai.models.ModelTask.Unknown
            )
            else -> ModelCapabilities(
                supportsText = true,
                supportsVision = isMultimodal,
                supportsAudio = isAudio
            )
        }

        val format = when {
            isTask -> ModelFormat.MediaPipeTask
            isLiteRt -> ModelFormat.LiteRtLm
            else -> variant.format
        }

        return ModelDownloadSpec(
            modelId = modelId,
            repository = repoInfo.repoId,
            revision = commitSha,
            artifacts = artifactSpecs,
            packageType = ModelPackage.SingleFile,
            capabilities = capabilities,
            format = format
        )
    }

    /** Portable direct URLs keep their original filenames and fetch their sibling metadata. */
    fun createDirectPortableSpec(url: String, modelId: String, sha256: String? = null): ModelDownloadSpec {
        val parsed = requireNotNull(url.toHttpUrlOrNull()) { "Invalid model URL" }
        val name = parsed.pathSegments.last()
        val format = requireNotNull(ModelFormat.fromFileName(name))
        require(format.isPortable)
        val shard = Regex("""^(.*?)-(\d+)-of-(\d+)\.safetensors$""").matchEntire(name)
        val names = if (shard == null) mutableListOf(name) else {
            val count = shard.groupValues[3].toInt()
            require(count in 1..10000) { "Invalid shard count" }
            val width = shard.groupValues[2].length
            (1..count).map { "${shard.groupValues[1]}-${it.toString().padStart(width, '0')}-of-${shard.groupValues[3]}.safetensors" }.toMutableList()
        }
        names.addAll(listOf("config.json", "tokenizer.json"))
        if (shard != null) names.add("${shard.groupValues[1]}.safetensors.index.json")
        val artifacts = names.map { fileName ->
            DownloadArtifactSpec(parsed.newBuilder().setPathSegment(parsed.pathSegments.lastIndex, fileName).build().toString(), fileName,
                expectedSha256 = sha256?.takeIf { fileName == name }, optional = fileName in PortableCompanionFiles.names)
        }
        return ModelDownloadSpec(modelId, artifacts = artifacts, format = format)
    }
}
