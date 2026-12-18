package com.shounak.localmeshai.ai.hub

import com.shounak.localmeshai.advisor.HfModelRecommender
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.util.concurrent.ConcurrentHashMap

/** Voice picks for the Model Advisor: compatible Whisper ONNX repos and Spanish Piper voices. */
data class HubVoiceRecommendations(
    val speech: List<HubSttCandidate>,
    val piper: List<HubPiperVoice>
)

/**
 * Thin network layer over the Hub for the voice, read-aloud and document-search pickers. Every call is
 * made only on an explicit user action, with the saved token as a bearer header. Compatibility rules live in
 * [HubCompatibleModels]; this object only fetches JSON and caches it for the session.
 */
object HubModelClient {
    private const val SEARCH_LIMIT = 40
    /** Repos checked per browse. Each check is one request (plus one for embedders' config.json). */
    private const val CHECK_LIMIT = 30
    private const val CHECK_CONCURRENCY = 4
    private const val LIST_LIMIT = 30
    private const val HUB = "https://huggingface.co"

    private val filesCache = ConcurrentHashMap<String, List<HubFile>>()
    private val configCache = ConcurrentHashMap<String, HubEmbedderConfig>()

    @Volatile
    private var voicesCache: List<HubPiperVoice>? = null

    private fun searchUrl(search: String?, filter: String?, pipelineTag: String?): HttpUrl {
        val builder = "$HUB/api/models".toHttpUrl().newBuilder()
        if (!search.isNullOrBlank()) builder.addQueryParameter("search", search)
        if (!filter.isNullOrBlank()) builder.addQueryParameter("filter", filter)
        if (!pipelineTag.isNullOrBlank()) builder.addQueryParameter("pipeline_tag", pipelineTag)
        return builder
            .addQueryParameter("sort", "downloads")
            .addQueryParameter("direction", "-1")
            .addQueryParameter("limit", SEARCH_LIMIT.toString())
            .build()
    }

    /** Model search, most downloaded first. */
    suspend fun search(token: String?, search: String?, filter: String?, pipelineTag: String?): List<HubSearchHit> {
        val body = HfModelRecommender.fetchBody(searchUrl(search, filter, pipelineTag), token)
        return withContext(Dispatchers.Default) { HubCompatibleModels.searchHits(body) }
    }

    /** File list (with sizes) of one repo at its default branch. Cached for the session. */
    suspend fun repoFiles(token: String?, repoId: String): List<HubFile> {
        filesCache[repoId]?.let { return it }
        val url = "$HUB/api/models/$repoId?blobs=true".toHttpUrl()
        val files = withContext(Dispatchers.Default) {
            HubCompatibleModels.siblings(HfModelRecommender.fetchBody(url, token))
        }
        filesCache[repoId] = files
        return files
    }

    /** `config.json` of an embedder repo, read from the default branch. Cached for the session. */
    suspend fun embedderConfig(token: String?, repoId: String): HubEmbedderConfig {
        configCache[repoId]?.let { return it }
        val url = "$HUB/$repoId/resolve/main/config.json".toHttpUrl()
        val config = withContext(Dispatchers.Default) {
            HubCompatibleModels.embedderConfig(HfModelRecommender.fetchBody(url, token))
        }
        configCache[repoId] = config
        return config
    }

    /** Every Piper voice in rhasspy/piper-voices (`voices.json`). Cached for the session. */
    suspend fun piperVoices(token: String?): List<HubPiperVoice> {
        voicesCache?.let { return it }
        val url = "$HUB/${HubCompatibleModels.PIPER_REPO}/resolve/main/voices.json".toHttpUrl()
        val voices = withContext(Dispatchers.Default) {
            HubCompatibleModels.piperVoices(HfModelRecommender.fetchBody(url, token))
        }
        voicesCache = voices
        return voices
    }

    /** Piper voices of one language family, best quality first. */
    suspend fun piperVoicesFor(token: String?, family: String): List<HubPiperVoice> =
        HubCompatibleModels.piperVoicesForFamily(piperVoices(token), family)

    /** Spanish Piper voices, best quality first. */
    suspend fun spanishPiperVoices(token: String?): List<HubPiperVoice> =
        HubCompatibleModels.spanishPiperVoices(piperVoices(token))

    /**
     * Compatible Whisper ONNX repos, most downloaded first. [spanishOnly] hides English-only (`.en`) repos,
     * matching the Español speech setting.
     */
    suspend fun speechModels(token: String?, spanishOnly: Boolean): List<HubSttCandidate> = coroutineScope {
        val hits = search(token, search = "whisper", filter = "onnx", pipelineTag = "automatic-speech-recognition")
        val gate = Semaphore(CHECK_CONCURRENCY)
        hits.take(CHECK_LIMIT).map { hit ->
            async {
                gate.withPermit {
                    tryOrNull {
                        HubCompatibleModels.sttCandidate(
                            repoId = hit.repoId,
                            downloads = hit.downloads,
                            files = repoFiles(token, hit.repoId),
                            allowEnglishOnly = !spanishOnly
                        )
                    }
                }
            }
        }.awaitAll()
            .filterNotNull()
            .sortedByDescending { it.downloads }
            .take(LIST_LIMIT)
    }

    /**
     * Compatible document-search embedders from the sentence-similarity and model2vec searches, most
     * downloaded first.
     */
    suspend fun embedders(token: String?): List<HubEmbedderCandidate> = coroutineScope {
        val hits = (
            search(token, search = null, filter = "onnx", pipelineTag = "sentence-similarity") +
                search(token, search = null, filter = "model2vec", pipelineTag = null)
            )
            .distinctBy { it.repoId }
            .sortedByDescending { it.downloads }
            .take(CHECK_LIMIT)
        val gate = Semaphore(CHECK_CONCURRENCY)
        hits.map { hit ->
            async {
                gate.withPermit {
                    tryOrNull {
                        val files = repoFiles(token, hit.repoId)
                        val hasModel = files.any { it.path == "onnx/model.onnx" || it.path == "model.onnx" }
                        val config = if (hasModel) embedderConfig(token, hit.repoId) else null
                        HubCompatibleModels.embedderCandidate(hit.repoId, hit.downloads, hit.tags, files, config)
                    }
                }
            }
        }.awaitAll()
            .filterNotNull()
            .sortedByDescending { it.downloads }
            .take(LIST_LIMIT)
    }

    /**
     * Meta MMS-TTS ONNX voices (any language) whose tokenizer reads plain characters, most downloaded
     * first. Each candidate costs a file listing plus one `tokenizer_config.json` read.
     */
    suspend fun mmsVoices(token: String?): List<com.shounak.localmeshai.ai.tts.HubMmsVoice> = coroutineScope {
        val hits = search(token, search = "mms-tts", filter = "onnx", pipelineTag = null)
        val gate = Semaphore(CHECK_CONCURRENCY)
        hits.take(CHECK_LIMIT).map { hit ->
            async {
                gate.withPermit {
                    tryOrNull {
                        val voice = com.shounak.localmeshai.ai.tts.MmsTtsVoices.candidate(hit.repoId, repoFiles(token, hit.repoId))
                            ?: return@tryOrNull null
                        val tokUrl = "$HUB/${hit.repoId}/resolve/main/${voice.tokenizerConfig.relativeUrl}".toHttpUrl()
                        val usable = com.shounak.localmeshai.ai.tts.MmsTtsVoices.tokenizerUsable(
                            HfModelRecommender.fetchBody(tokUrl, token)
                        )
                        if (usable) hit.downloads to voice else null
                    }
                }
            }
        }.awaitAll()
            .filterNotNull()
            .sortedByDescending { it.first }
            .map { it.second }
            .take(LIST_LIMIT)
    }

    /** Advisor picks for the Voice category: top speech models (language-filtered) and top two Spanish voices. */
    suspend fun recommendVoices(token: String, spanishOnly: Boolean): HubVoiceRecommendations = coroutineScope {
        val speech = async { speechModels(token, spanishOnly).take(3) }
        val piper = async { spanishPiperVoices(token).take(2) }
        HubVoiceRecommendations(speech = speech.await(), piper = piper.await())
    }

    /** Runs [block]; a failing repo is skipped (null). Cancellation is rethrown. */
    private suspend fun <T> tryOrNull(block: suspend () -> T?): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }
}
