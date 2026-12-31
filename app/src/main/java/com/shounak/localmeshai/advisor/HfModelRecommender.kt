package com.shounak.localmeshai.advisor

import com.shounak.localmeshai.models.ModelFormat
import com.shounak.localmeshai.utils.HuggingFaceModelResolver
import com.shounak.localmeshai.utils.ModelVariant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONException
import java.io.IOException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException

/** One repo from the Hub search, reduced to what the advisor needs. */
data class HfCandidate(
    val repoId: String,
    /** Total parameter count from the Hub's `gguf.total`; null when the Hub did not report it. */
    val parameters: Long?,
    val downloads: Long,
    val likes: Long,
    val pipelineTag: String?,
    /** Styles detected from the repo id only (see [ModelStyle.detectFromText]). */
    val styles: Set<ModelStyle>
)

/**
 * A candidate that Solus can load for the selected category, with the variant that was checked.
 * [requiredGiB] comes from the variant's real file size when the Hub reports it, otherwise from the
 * parameter estimate. [variantName] is the file or pipeline name, e.g. "Model-Q4_K_M".
 */
data class HfRecommendation(
    val candidate: HfCandidate,
    val level: FitLevel,
    val requiredGiB: Double,
    val variantName: String? = null,
    val variantSizeBytes: Long? = null
)

/** Search string and optional pipeline filter for one category / style choice. */
internal data class HfQuery(val search: String, val pipelineTag: String? = null)

/**
 * Hugging Face Hub recommendations for the model advisor. Network calls happen only when [recommend]
 * is invoked (the card does so only when a token is saved). Each top search hit is resolved with
 * [HuggingFaceModelResolver] so that only repos with a variant Solus can load for the category are shown.
 * The token is sent as a bearer header and is never logged or included in error messages.
 */
object HfModelRecommender {
    private const val API_URL = "https://huggingface.co/api/models"
    private const val IMAGE_TEXT_PIPELINE = "image-text-to-text"
    private const val TEXT_TO_IMAGE_PIPELINE = "text-to-image"
    private const val RESULT_LIMIT = 40
    private const val DISPLAY_LIMIT = 5
    /** Top search hits (by downloads) whose files are resolved per request. */
    internal const val RESOLVE_LIMIT = 12
    internal const val RESOLVE_CONCURRENCY = 3
    private const val BYTES_PER_GIB = 1024.0 * 1024.0 * 1024.0
    private const val PORTABLE_PIPELINE_PREFIX = "Complete diffusion pipeline"

    /** Q4_K_M averages about 4.85 bits per weight. */
    internal const val Q4_BITS_PER_PARAM = 4.85
    /** Even extreme IQ1/IQ2 quants require ~1.8 bits/param; smaller files are adapters/shards, not full models. */
    internal const val MIN_WEIGHT_BITS_FLOOR = 1.8

    private val ADAPTER_OR_HELPER_REGEX =
        Regex("""(?:^|[\-_\.\s/])(?:lora|loras|qlora|dora|loha|lokr|adapter|adapters|imatrix|controlnet)(?:$|[\-_\.\s/])""", RegexOption.IGNORE_CASE)
    private val MOE_EXPERTS_PARAMS_REGEX =
        Regex("""(?<![A-Za-z0-9])(\d{1,3})\s*[xX]\s*(\d+(?:\.\d+)?)\s*[bB](?![A-Za-z0-9])""")
    // Matches total B counts like "35B", "7.5B", "0.5B", ignoring active-parameter suffixes like "A3B".
    private val TOTAL_B_PARAMS_REGEX =
        Regex("""(?<![A-Za-z0-9])(\d+(?:\.\d+)?)\s*[bB](?![A-Za-z0-9])""")
    private val TOTAL_M_PARAMS_REGEX =
        Regex("""(?<![A-Za-z0-9])(\d+(?:\.\d+)?)\s*[mM](?![A-Za-z0-9])""")

    internal fun looksLikeAdapterOrHelper(text: String): Boolean =
        ADAPTER_OR_HELPER_REGEX.containsMatchIn(text)

    /**
     * Best-effort total parameter count parsed from a repo ID or filename.
     * Handles MoE notations like `Qwen4-35B-A3B` (→ 35B, ignoring `A3B`) and `Mixtral-8x7B` (→ ~44.8B).
     */
    internal fun declaredTotalParametersFromName(text: String): Long? {
        val moeMatch = MOE_EXPERTS_PARAMS_REGEX.findAll(text).maxOfOrNull { match ->
            val experts = match.groupValues[1].toDoubleOrNull() ?: return@maxOfOrNull 0.0
            val perExpertB = match.groupValues[2].toDoubleOrNull() ?: return@maxOfOrNull 0.0
            if (experts >= 2.0 && perExpertB >= 0.5) experts * perExpertB * 0.8 else 0.0
        }
        val bMatch = TOTAL_B_PARAMS_REGEX.findAll(text).mapNotNull { match ->
            match.groupValues[1].toDoubleOrNull()?.takeIf { it in 0.1..2000.0 }
        }.maxOrNull()
        val bestB = listOfNotNull(moeMatch?.takeIf { it > 0.0 }, bMatch).maxOrNull()
        if (bestB != null) return (bestB * 1_000_000_000.0).toLong()

        val mMatch = TOTAL_M_PARAMS_REGEX.findAll(text).mapNotNull { match ->
            match.groupValues[1].toDoubleOrNull()?.takeIf { it in 50.0..999.0 }
        }.maxOrNull()
        return mMatch?.let { (it * 1_000_000.0).toLong() }
    }

    private fun minimumFloorGiB(parameters: Long): Double =
        (parameters.toDouble() * MIN_WEIGHT_BITS_FLOOR / 8.0) / BYTES_PER_GIB + ModelFitScorer.FIXED_OVERHEAD_GIB

    private fun resolvedTotalParameters(candidate: HfCandidate, variantName: String? = null): Long? =
        listOfNotNull(
            candidate.parameters?.takeIf { it > 0L },
            declaredTotalParametersFromName(candidate.repoId),
            variantName?.let { declaredTotalParametersFromName(it) }
        ).maxOrNull()

    private val EXPAND_FIELDS = listOf("gguf", "downloads", "likes", "pipeline_tag", "tags")
    private val TEXT_FORMATS = setOf(ModelFormat.GGUF, ModelFormat.LiteRtLm, ModelFormat.MediaPipeTask)

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    /** Resolved variants per repo, kept for the session so each repo is resolved once. */
    private val resolvedCache = ConcurrentHashMap<String, List<ModelVariant>>()

    /** Lowercase style token used as a search term, e.g. "abliterated", "reasoning". */
    internal fun styleSearchTerm(style: ModelStyle?): String? = style?.name?.lowercase(Locale.ROOT)

    /**
     * Search plan for a category. Null for [UseCase.Voice], which has no Hub query here.
     * Chat falls back to "instruct"; Code starts from "coder"; Multimodal searches "omni"; Image searches
     * text-to-image repos.
     */
    internal fun buildQuery(useCase: UseCase, style: ModelStyle?): HfQuery? {
        val term = styleSearchTerm(style)
        return when (useCase) {
            UseCase.Voice -> null
            UseCase.Chat -> HfQuery(search = term ?: "instruct")
            UseCase.Code -> HfQuery(
                search = listOfNotNull("coder", term.takeIf { style != ModelStyle.Coder }).joinToString(" ")
            )
            UseCase.Vision -> HfQuery(search = term.orEmpty(), pipelineTag = IMAGE_TEXT_PIPELINE)
            UseCase.Multimodal -> HfQuery(search = listOfNotNull("omni", term).joinToString(" "))
            UseCase.Image -> HfQuery(search = term.orEmpty(), pipelineTag = TEXT_TO_IMAGE_PIPELINE)
        }
    }

    /** Library filters searched for a category. Image also looks for ONNX pipelines. */
    internal fun searchFilters(useCase: UseCase): List<String> =
        if (useCase == UseCase.Image) listOf("gguf", "onnx") else listOf("gguf")

    /** `GET /api/models` URL with the bracket params repeated through the URL builder. */
    internal fun buildRequestUrl(query: HfQuery, limit: Int = RESULT_LIMIT, filter: String = "gguf"): HttpUrl {
        val builder = API_URL.toHttpUrl().newBuilder()
            .addQueryParameter("filter", filter)
            .addQueryParameter("sort", "downloads")
            .addQueryParameter("direction", "-1")
            .addQueryParameter("limit", limit.toString())
        if (query.search.isNotBlank()) builder.addQueryParameter("search", query.search)
        query.pipelineTag?.let { builder.addQueryParameter("pipeline_tag", it) }
        EXPAND_FIELDS.forEach { builder.addQueryParameter("expand[]", it) }
        return builder.build()
    }

    /** Parses the Hub's JSON array. Items without an id are skipped; missing numbers default to 0. */
    internal fun parseCandidates(json: String): List<HfCandidate> {
        val array = JSONArray(json)
        val out = ArrayList<HfCandidate>(array.length())
        for (index in 0 until array.length()) {
            val item = array.optJSONObject(index) ?: continue
            val repoId = item.optString("id").trim()
            if (repoId.isEmpty()) continue
            val parameters = item.optJSONObject("gguf")
                ?.takeIf { !it.isNull("total") }
                ?.optLong("total", 0L)
                ?.takeIf { it > 0L }
            val pipelineTag = if (item.isNull("pipeline_tag")) {
                null
            } else {
                item.optString("pipeline_tag").trim().ifEmpty { null }
            }
            out += HfCandidate(
                repoId = repoId,
                parameters = parameters,
                downloads = item.optLong("downloads", 0L),
                likes = item.optLong("likes", 0L),
                pipelineTag = pipelineTag,
                styles = ModelStyle.detectFromText(repoId.replace('/', ' '))
            )
        }
        return out
    }

    /** Q4_K_M weights (parameters × 4.85 bits / 8 bytes) plus the shared runtime overhead, in GiB. */
    internal fun estimateQ4RequiredGiB(parameters: Long): Double {
        val weightBytes = parameters.toDouble() * Q4_BITS_PER_PARAM / 8.0
        return weightBytes / BYTES_PER_GIB + ModelFitScorer.FIXED_OVERHEAD_GIB
    }

    /**
     * Whether Solus can load [variant] for [useCase]:
     * - Rejects LoRA/adapter/helper files across all categories.
     * - Chat / Code: a text GGUF, LiteRT-LM or MediaPipe task (not a diffusion GGUF).
     * - Vision / Multimodal: a text GGUF with a matching multimodal projector.
     * - Image: a stable-diffusion.cpp GGUF from a text-to-image repo, or a complete ONNX diffusion pipeline.
     */
    internal fun acceptsVariant(useCase: UseCase, variant: ModelVariant): Boolean {
        if (looksLikeAdapterOrHelper(variant.name) ||
            variant.mainFiles.any { it.isAdapterOrHelper || looksLikeAdapterOrHelper(it.path) }
        ) {
            return false
        }
        return when (useCase) {
            UseCase.Chat, UseCase.Code -> !variant.isImageDiffusion && variant.format in TEXT_FORMATS
            UseCase.Vision, UseCase.Multimodal ->
                !variant.isImageDiffusion && variant.format == ModelFormat.GGUF && variant.projectorFile != null
            UseCase.Image -> (variant.isImageDiffusion && variant.format == ModelFormat.GGUF) ||
                (variant.format == ModelFormat.Onnx && variant.name.startsWith(PORTABLE_PIPELINE_PREFIX))
            UseCase.Voice -> false
        }
    }

    internal fun acceptedVariants(useCase: UseCase, variants: List<ModelVariant>): List<ModelVariant> =
        variants.filter { acceptsVariant(useCase, it) }

    /**
     * Required memory of [variant]: its real file size when plausible for the model's declared parameter count,
     * else the parameter estimate. Returns null for adapters/helpers or suspiciously tiny files inside large repos
     * (for example a 0.1 GB LoRA or partial file inside a 35B MoE repository).
     */
    internal fun requiredGiBFor(variant: ModelVariant, candidate: HfCandidate): Double? {
        if (looksLikeAdapterOrHelper(variant.name) || looksLikeAdapterOrHelper(candidate.repoId)) {
            return null
        }
        val declaredParams = resolvedTotalParameters(candidate, variant.name)
        if (variant.totalSizeBytes > 0L) {
            if (declaredParams != null && declaredParams >= 500_000_000L) {
                val minPlausibleBytes = declaredParams.toDouble() * MIN_WEIGHT_BITS_FLOOR / 8.0
                if (variant.totalSizeBytes < minPlausibleBytes) {
                    return null
                }
            }
            return variant.totalSizeBytes / BYTES_PER_GIB + ModelFitScorer.FIXED_OVERHEAD_GIB
        }
        return declaredParams?.let { estimateQ4RequiredGiB(it) }
    }

    /**
     * The largest accepted variant that fits [device] (the best quality the phone can run), or null when
     * none fits, no size is known, or the model's total parameter count (including MoE total weights) exceeds RAM.
     */
    internal fun bestFit(
        candidate: HfCandidate,
        acceptedVariants: List<ModelVariant>,
        device: DeviceProfile
    ): HfRecommendation? {
        if (looksLikeAdapterOrHelper(candidate.repoId)) return null
        val budget = ModelFitScorer.budgetGiB(device.totalRamGiB)
        if (budget <= 0.0) return null
        val candidateParams = resolvedTotalParameters(candidate)
        if (candidateParams != null && minimumFloorGiB(candidateParams) > budget) {
            return null
        }
        return acceptedVariants.mapNotNull { variant ->
            val required = requiredGiBFor(variant, candidate) ?: return@mapNotNull null
            val level = ModelFitScorer.fitLevelFor(required, device)
            if (level == FitLevel.DoesNotFit || level == FitLevel.Unknown) {
                null
            } else {
                HfRecommendation(
                    candidate = candidate,
                    level = level,
                    requiredGiB = required,
                    variantName = variant.name,
                    variantSizeBytes = variant.totalSizeBytes.takeIf { it > 0L }
                )
            }
        }.maxByOrNull { it.requiredGiB }
    }

    /**
     * Ranks resolved candidates for [useCase]: only repos with an accepted variant that fits [device],
     * best fit level first, then most downloads. [styleFilter], when set, must be detected on the repo id.
     */
    internal fun rankResolved(
        candidates: List<HfCandidate>,
        variantsByRepo: Map<String, List<ModelVariant>>,
        useCase: UseCase,
        device: DeviceProfile,
        styleFilter: ModelStyle?,
        limit: Int = DISPLAY_LIMIT
    ): List<HfRecommendation> =
        candidates.asSequence()
            .filter { !looksLikeAdapterOrHelper(it.repoId) }
            .filter { styleFilter == null || styleFilter in it.styles }
            .mapNotNull { candidate ->
                bestFit(candidate, acceptedVariants(useCase, variantsByRepo[candidate.repoId].orEmpty()), device)
            }
            .sortedWith(compareBy<HfRecommendation>({ it.level.ordinal }, { -it.candidate.downloads }))
            .take(limit)
            .toList()

    /**
     * Candidates that fit [device] (Ideal, Works or Tight) from the parameter estimate only, best fit level
     * first, then most downloads. Kept for callers without resolved files.
     */
    internal fun rank(
        candidates: List<HfCandidate>,
        device: DeviceProfile,
        styleFilter: ModelStyle?,
        limit: Int = DISPLAY_LIMIT
    ): List<HfRecommendation> =
        candidates.asSequence()
            .filter { !looksLikeAdapterOrHelper(it.repoId) }
            .filter { styleFilter == null || styleFilter in it.styles }
            .mapNotNull { candidate ->
                val parameters = resolvedTotalParameters(candidate) ?: return@mapNotNull null
                val required = estimateQ4RequiredGiB(parameters)
                val level = ModelFitScorer.fitLevelFor(required, device)
                if (level == FitLevel.DoesNotFit || level == FitLevel.Unknown) {
                    null
                } else {
                    HfRecommendation(candidate, level, required)
                }
            }
            .sortedWith(compareBy<HfRecommendation>({ it.level.ordinal }, { -it.candidate.downloads }))
            .take(limit)
            .toList()

    /**
     * Searches the Hub for [useCase] and [style], resolves the top [RESOLVE_LIMIT] hits to their files, and
     * returns the ones Solus can load and fit. Voice returns nothing here (see HubModelClient.recommendVoices).
     * Failures come back as [Result.failure] with a short reason; cancellation is rethrown.
     */
    suspend fun recommend(
        token: String,
        useCase: UseCase,
        style: ModelStyle?,
        device: DeviceProfile
    ): Result<List<HfRecommendation>> {
        val query = buildQuery(useCase, style) ?: return Result.success(emptyList())
        return try {
            val candidates = withContext(Dispatchers.Default) {
                searchFilters(useCase)
                    .flatMap { filter -> parseCandidates(fetchBody(buildRequestUrl(query, filter = filter), token)) }
                    .groupBy { it.repoId }
                    .map { (_, sameRepo) -> sameRepo.maxBy { it.downloads } }
                    .sortedByDescending { it.downloads }
            }
            val top = candidates.take(RESOLVE_LIMIT)
            val resolved = resolveVariants(top.map { it.repoId }, token)
            val failures = resolved.values.mapNotNull { it.exceptionOrNull() }
            if (resolved.isNotEmpty() && failures.size == resolved.size) throw failures.first()
            val variantsByRepo = resolved.mapNotNull { (repo, result) -> result.getOrNull()?.let { repo to it } }.toMap()
            val picks = withContext(Dispatchers.Default) {
                rankResolved(top, variantsByRepo, useCase, device, style)
            }
            Result.success(picks)
        } catch (e: CancellationException) {
            throw e
        } catch (e: JSONException) {
            Result.failure(IOException("unexpected response from the Hub", e))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /** Resolves repos with at most [RESOLVE_CONCURRENCY] requests in flight. Cancelling the caller cancels them. */
    private suspend fun resolveVariants(repoIds: List<String>, token: String): Map<String, Result<List<ModelVariant>>> =
        coroutineScope {
            val gate = Semaphore(RESOLVE_CONCURRENCY)
            repoIds.map { repo ->
                async { repo to gate.withPermit { resolveOne(repo, token) } }
            }.awaitAll().toMap()
        }

    /** Variants of one repo, from the session cache when already resolved. */
    internal suspend fun resolveOne(repoId: String, token: String): Result<List<ModelVariant>> {
        resolvedCache[repoId]?.let { return Result.success(it) }
        val variants = HuggingFaceModelResolver.resolveRepository(repoId, token)
            .map { HuggingFaceModelResolver.groupVariants(it) }
        variants.onSuccess { resolvedCache[repoId] = it }
        return variants
    }

    /**
     * Cancellable GET. Cancelling the coroutine cancels the OkHttp call. The bearer header is sent only
     * when a token is given (public Hub endpoints answer without one).
     */
    internal suspend fun fetchBody(url: HttpUrl, token: String?): String =
        suspendCancellableCoroutine { continuation ->
            val request = Request.Builder()
                .url(url)
                .header("Accept", "application/json")
                .get()
            if (!token.isNullOrBlank()) request.header("Authorization", "Bearer $token")
            val httpCall = httpClient.newCall(request.build())
            continuation.invokeOnCancellation { httpCall.cancel() }
            httpCall.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) {
                        val friendly = com.shounak.localmeshai.utils.NetworkUtils.friendlyErrorMessage(
                            e,
                            target = "Hugging Face",
                            fallback = "Couldn't reach Hugging Face. Please try again."
                        )
                        continuation.resumeWithException(IOException(friendly, e))
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    val outcome = runCatching {
                        response.use { r ->
                            if (!r.isSuccessful) throw IOException(httpErrorReason(r.code))
                            r.body.string()
                        }
                    }
                    if (continuation.isActive) continuation.resumeWith(outcome)
                }
            })
        }

    private fun httpErrorReason(code: Int): String = when (code) {
        401, 403 -> "HTTP $code (token rejected or no access)"
        429 -> "HTTP 429 (rate limited, try again later)"
        else -> "HTTP $code"
    }
}
