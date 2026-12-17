package com.shounak.localmeshai.advisor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HfModelRecommenderTest {

    private val sampleJson = """
        [
          {
            "id": "huihui-ai/Qwen2.5-Coder-7B-Instruct-abliterated-GGUF",
            "downloads": 12345,
            "likes": 67,
            "pipeline_tag": "text-generation",
            "tags": ["gguf", "text-generation"],
            "gguf": {"total": 7615616512, "architecture": "qwen2", "context_length": 32768}
          },
          {
            "id": "bartowski/Llama-3.2-1B-Instruct-GGUF",
            "downloads": 999,
            "likes": 3,
            "pipeline_tag": null,
            "tags": [],
            "gguf": {"total": 1235814400}
          },
          {
            "id": "someone/no-gguf-metadata",
            "downloads": 5,
            "likes": 0,
            "pipeline_tag": "image-text-to-text"
          },
          {
            "downloads": 1,
            "likes": 1,
            "gguf": {"total": 1000}
          },
          {
            "id": "owner/zero-params",
            "downloads": 2,
            "gguf": {"total": 0}
          }
        ]
    """.trimIndent()

    private fun device(totalGiB: Double = 16.0) = DeviceProfile(
        totalRamGiB = totalGiB,
        availableRamGiB = totalGiB / 2.0,
        cpuCores = 8,
        bigCores = 2,
        socName = "Test SoC",
        hasVulkan = false,
        freeStorageGiB = 20.0,
        batteryTempC = null,
        bandwidthGBs = 8.0,
        bandwidthMeasured = false
    )

    private fun candidate(
        repoId: String,
        parameters: Long?,
        downloads: Long = 1L,
        styles: Set<ModelStyle> = emptySet()
    ) = HfCandidate(
        repoId = repoId,
        parameters = parameters,
        downloads = downloads,
        likes = 0L,
        pipelineTag = null,
        styles = styles
    )

    @Test
    fun parsesSampleArrayAndSkipsItemsWithoutId() {
        val parsed = HfModelRecommender.parseCandidates(sampleJson)

        assertEquals(4, parsed.size)
        val coder = parsed[0]
        assertEquals("huihui-ai/Qwen2.5-Coder-7B-Instruct-abliterated-GGUF", coder.repoId)
        assertEquals(7_615_616_512L, coder.parameters)
        assertEquals(12_345L, coder.downloads)
        assertEquals(67L, coder.likes)
        assertEquals("text-generation", coder.pipelineTag)
        assertTrue(coder.styles.containsAll(setOf(ModelStyle.Abliterated, ModelStyle.Coder, ModelStyle.Instruct)))
    }

    @Test
    fun nullPipelineTagAndMissingGgufBecomeNullOrUnknown() {
        val parsed = HfModelRecommender.parseCandidates(sampleJson)

        val llama = parsed[1]
        assertNull(llama.pipelineTag)
        assertEquals(1_235_814_400L, llama.parameters)

        val noMetadata = parsed[2]
        assertNull(noMetadata.parameters)
        assertEquals(0L, noMetadata.likes)
        assertEquals("image-text-to-text", noMetadata.pipelineTag)

        assertNull(parsed[3].parameters)
    }

    @Test
    fun q4EstimateMatchesBitsPerWeightPlusOverhead() {
        // 7e9 params * 4.85 bits / 8 bits-per-byte = 4.24375e9 bytes = 3.9524 GiB, plus 0.6 GiB overhead.
        val estimate = HfModelRecommender.estimateQ4RequiredGiB(7_000_000_000L)
        assertEquals(4.5524, estimate, 0.005)
    }

    @Test
    fun q4EstimateGrowsWithParameters() {
        val small = HfModelRecommender.estimateQ4RequiredGiB(1_000_000_000L)
        val large = HfModelRecommender.estimateQ4RequiredGiB(3_000_000_000L)
        assertTrue(large > small)
        assertEquals(ModelFitScorer.FIXED_OVERHEAD_GIB, HfModelRecommender.estimateQ4RequiredGiB(0L), 1e-9)
    }

    @Test
    fun styleSearchTermIsLowercaseStyleName() {
        assertEquals("abliterated", HfModelRecommender.styleSearchTerm(ModelStyle.Abliterated))
        assertEquals("reasoning", HfModelRecommender.styleSearchTerm(ModelStyle.Reasoning))
        assertNull(HfModelRecommender.styleSearchTerm(null))
    }

    @Test
    fun chatSearchesInstructWhenNoStyle() {
        assertEquals("instruct", HfModelRecommender.buildQuery(UseCase.Chat, null)?.search)
        assertEquals("heretic", HfModelRecommender.buildQuery(UseCase.Chat, ModelStyle.Heretic)?.search)
    }

    @Test
    fun codeSearchesCoderPlusStyleTerm() {
        assertEquals("coder", HfModelRecommender.buildQuery(UseCase.Code, null)?.search)
        assertEquals("coder abliterated", HfModelRecommender.buildQuery(UseCase.Code, ModelStyle.Abliterated)?.search)
        assertEquals("coder", HfModelRecommender.buildQuery(UseCase.Code, ModelStyle.Coder)?.search)
    }

    @Test
    fun visionAddsImageTextPipelineFilter() {
        val query = HfModelRecommender.buildQuery(UseCase.Vision, null)
        assertEquals("image-text-to-text", query?.pipelineTag)
        assertEquals("", query?.search)
    }

    @Test
    fun multimodalSearchesOmni() {
        assertEquals("omni", HfModelRecommender.buildQuery(UseCase.Multimodal, null)?.search)
    }

    @Test
    fun voiceHasNoHubQuery() {
        assertNull(HfModelRecommender.buildQuery(UseCase.Voice, null))
        assertNull(HfModelRecommender.buildQuery(UseCase.Voice, ModelStyle.Instruct))
    }

    @Test
    fun requestUrlCarriesFiltersAndRepeatedExpandParams() {
        val url = HfModelRecommender.buildRequestUrl(HfQuery(search = "coder", pipelineTag = "image-text-to-text"))

        assertEquals("huggingface.co", url.host)
        assertEquals("/api/models", url.encodedPath)
        assertEquals("gguf", url.queryParameter("filter"))
        assertEquals("downloads", url.queryParameter("sort"))
        assertEquals("-1", url.queryParameter("direction"))
        assertEquals("40", url.queryParameter("limit"))
        assertEquals("coder", url.queryParameter("search"))
        assertEquals("image-text-to-text", url.queryParameter("pipeline_tag"))
        assertEquals(
            listOf("gguf", "downloads", "likes", "pipeline_tag", "tags"),
            url.queryParameterValues("expand[]")
        )
    }

    @Test
    fun requestUrlOmitsBlankSearch() {
        val url = HfModelRecommender.buildRequestUrl(HfQuery(search = ""))
        assertNull(url.queryParameter("search"))
        assertNull(url.queryParameter("pipeline_tag"))
    }

    @Test
    fun rankKeepsFittingCandidatesAndDropsUnknownAndTooBig() {
        val candidates = listOf(
            candidate("org/huge-70B-GGUF", parameters = 70_000_000_000L, downloads = 900L),
            candidate("org/unknown-size", parameters = null, downloads = 800L),
            candidate("org/small-1B-GGUF", parameters = 1_000_000_000L, downloads = 100L),
            candidate("org/mid-7B-GGUF", parameters = 7_000_000_000L, downloads = 500L)
        )

        val ranked = HfModelRecommender.rank(candidates, device(16.0), styleFilter = null)

        assertFalse(ranked.any { it.candidate.repoId == "org/huge-70B-GGUF" })
        assertFalse(ranked.any { it.candidate.repoId == "org/unknown-size" })
        assertEquals(2, ranked.size)
        assertTrue(ranked.all { it.level != FitLevel.DoesNotFit && it.level != FitLevel.Unknown })
    }

    @Test
    fun rankOrdersByLevelThenDownloads() {
        val candidates = listOf(
            candidate("org/a-7B", parameters = 7_000_000_000L, downloads = 10L),
            candidate("org/b-1B", parameters = 1_000_000_000L, downloads = 5L),
            candidate("org/c-7B", parameters = 7_000_000_000L, downloads = 50L)
        )

        val ranked = HfModelRecommender.rank(candidates, device(16.0), styleFilter = null)

        val levelOrder = ranked.map { it.level.ordinal }
        assertEquals(levelOrder.sorted(), levelOrder)
        val sameLevel = ranked.filter { it.level == ranked.first().level }.map { it.candidate.repoId }
        assertEquals(sameLevel.sortedBy { id -> -candidates.first { it.repoId == id }.downloads }, sameLevel)
    }

    @Test
    fun rankAppliesStyleFilterOnRepoId() {
        val candidates = listOf(
            candidate("org/plain-1B", parameters = 1_000_000_000L, styles = setOf(ModelStyle.Instruct)),
            candidate("org/heretic-1B", parameters = 1_000_000_000L, styles = setOf(ModelStyle.Heretic))
        )

        val ranked = HfModelRecommender.rank(candidates, device(16.0), styleFilter = ModelStyle.Heretic)

        assertEquals(listOf("org/heretic-1B"), ranked.map { it.candidate.repoId })
    }

    @Test
    fun rankRespectsLimit() {
        val candidates = (1..8).map { candidate("org/m$it", parameters = 1_000_000_000L, downloads = it.toLong()) }
        assertEquals(5, HfModelRecommender.rank(candidates, device(16.0), styleFilter = null).size)
    }

    @Test
    fun zeroBudgetDeviceRecommendsNothing() {
        val candidates = listOf(candidate("org/tiny", parameters = 1_000_000_000L))
        assertTrue(HfModelRecommender.rank(candidates, device(0.0), styleFilter = null).isEmpty())
    }
}
