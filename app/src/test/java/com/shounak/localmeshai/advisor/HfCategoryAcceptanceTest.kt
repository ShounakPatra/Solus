package com.shounak.localmeshai.advisor

import com.shounak.localmeshai.utils.ModelVariant
import com.shounak.localmeshai.utils.RepoFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Per-category acceptance and variant choice, with fake variant lists (no network, no resolver). */
class HfCategoryAcceptanceTest {

    private val gib = 1024.0 * 1024.0 * 1024.0

    private fun device(totalGiB: Double = 8.0) = DeviceProfile(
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

    private fun textGguf(quant: String, sizeBytes: Long, projector: Boolean = false) = ModelVariant(
        name = "Model-$quant",
        mainFiles = listOf(RepoFile("Model-$quant.gguf", sizeBytes)),
        projectorFile = if (projector) RepoFile("mmproj-Model-f16.gguf", 900_000_000L) else null,
        totalSizeBytes = sizeBytes
    )

    private fun diffusionGguf(sizeBytes: Long) = ModelVariant(
        name = "sd-model-Q4_0",
        mainFiles = listOf(RepoFile("sd-model-Q4_0.gguf", sizeBytes)),
        totalSizeBytes = sizeBytes,
        isImageDiffusion = true
    )

    private val liteRt = ModelVariant(
        name = "gemma-lite",
        mainFiles = listOf(RepoFile("gemma-lite.litertlm", 2_000_000_000L)),
        totalSizeBytes = 2_000_000_000L
    )

    private val onnxPipeline = ModelVariant(
        name = "Complete diffusion pipeline (Onnx)",
        mainFiles = listOf(RepoFile("unet/model.onnx", 1_700_000_000L)),
        companionFiles = emptyList(),
        totalSizeBytes = 2_000_000_000L
    )

    private val safetensorsPipeline = ModelVariant(
        name = "Complete diffusion pipeline (Safetensors)",
        mainFiles = listOf(RepoFile("unet/diffusion_pytorch_model.safetensors", 1_700_000_000L)),
        totalSizeBytes = 2_000_000_000L
    )

    private fun candidate(repo: String = "owner/model", downloads: Long = 10L, parameters: Long? = null) = HfCandidate(
        repoId = repo,
        parameters = parameters,
        downloads = downloads,
        likes = 0L,
        pipelineTag = null,
        styles = emptySet()
    )

    @Test
    fun chatAndCodeAcceptTextGgufLiteRtAndTaskButNotDiffusion() {
        val chat = listOf(textGguf("Q4_K_M", 2_000_000_000L), liteRt, diffusionGguf(1_000_000_000L), onnxPipeline)
        val accepted = HfModelRecommender.acceptedVariants(UseCase.Chat, chat)
        assertEquals(listOf("Model-Q4_K_M", "gemma-lite"), accepted.map { it.name })
        assertEquals(accepted.map { it.name }, HfModelRecommender.acceptedVariants(UseCase.Code, chat).map { it.name })
    }

    @Test
    fun visionAndMultimodalRequireAMatchingProjector() {
        val withoutProjector = textGguf("Q4_K_M", 2_000_000_000L, projector = false)
        val withProjector = textGguf("Q4_K_M", 2_000_000_000L, projector = true)
        assertFalse(HfModelRecommender.acceptsVariant(UseCase.Vision, withoutProjector))
        assertTrue(HfModelRecommender.acceptsVariant(UseCase.Vision, withProjector))
        assertFalse(HfModelRecommender.acceptsVariant(UseCase.Multimodal, liteRt))
        assertTrue(HfModelRecommender.acceptsVariant(UseCase.Multimodal, withProjector))
    }

    @Test
    fun imageAcceptsDiffusionGgufOrOnnxPipelineOnly() {
        assertTrue(HfModelRecommender.acceptsVariant(UseCase.Image, diffusionGguf(1_000_000_000L)))
        assertTrue(HfModelRecommender.acceptsVariant(UseCase.Image, onnxPipeline))
        assertFalse(HfModelRecommender.acceptsVariant(UseCase.Image, safetensorsPipeline))
        assertFalse(HfModelRecommender.acceptsVariant(UseCase.Image, textGguf("Q4_K_M", 2_000_000_000L)))
        assertFalse(HfModelRecommender.acceptsVariant(UseCase.Voice, textGguf("Q4_K_M", 1L)))
    }

    @Test
    fun bestFitPicksTheLargestAcceptedVariantThatFits() {
        // 8 GiB phone: budget = 8 - max(1, 1.6) = 6.4 GiB.
        val small = textGguf("Q4_K_M", 2_000_000_000L)
        val large = textGguf("Q8_0", 5_000_000_000L)
        val tooBig = textGguf("F16", 20_000_000_000L)
        val accepted = HfModelRecommender.acceptedVariants(UseCase.Chat, listOf(small, large, tooBig))
        val pick = HfModelRecommender.bestFit(candidate(), accepted, device(8.0))
        assertEquals("Model-Q8_0", pick?.variantName)
        assertEquals(5_000_000_000L, pick?.variantSizeBytes)
        assertEquals(5_000_000_000L / gib + ModelFitScorer.FIXED_OVERHEAD_GIB, pick!!.requiredGiB, 1e-9)
    }

    @Test
    fun bestFitIsNullWhenNoAcceptedVariantFits() {
        val tooBig = listOf(textGguf("F16", 20_000_000_000L))
        assertNull(HfModelRecommender.bestFit(candidate(), tooBig, device(8.0)))
    }

    @Test
    fun bestFitFallsBackToParameterEstimateWhenSizeIsUnknown() {
        val unsized = ModelVariant(
            name = "Unsized-Q4_K_M",
            mainFiles = listOf(RepoFile("Unsized-Q4_K_M.gguf", 0L)),
            totalSizeBytes = 0L
        )
        val withParams = candidate(parameters = 1_000_000_000L)
        val pick = HfModelRecommender.bestFit(withParams, listOf(unsized), device(8.0))
        assertEquals(HfModelRecommender.estimateQ4RequiredGiB(1_000_000_000L), pick!!.requiredGiB, 1e-9)
        assertNull(pick.variantSizeBytes)
        assertNull(HfModelRecommender.bestFit(candidate(parameters = null), listOf(unsized), device(8.0)))
    }

    @Test
    fun rankResolvedDropsReposWithoutAcceptedVariants() {
        val good = candidate("owner/good-GGUF", downloads = 50L)
        val noProjector = candidate("owner/vision-GGUF", downloads = 80L)
        val variants = mapOf(
            good.repoId to listOf(textGguf("Q4_K_M", 2_000_000_000L)),
            noProjector.repoId to listOf(textGguf("Q4_K_M", 2_000_000_000L, projector = false))
        )
        val ranked = HfModelRecommender.rankResolved(
            listOf(good, noProjector),
            variants,
            UseCase.Vision,
            device(8.0),
            styleFilter = null
        )
        assertTrue(ranked.isEmpty())
        val chat = HfModelRecommender.rankResolved(listOf(good, noProjector), variants, UseCase.Chat, device(8.0), styleFilter = null)
        assertEquals(listOf("owner/vision-GGUF", "owner/good-GGUF"), chat.map { it.candidate.repoId })
        assertEquals("Model-Q4_K_M", chat.first().variantName)
    }

    @Test
    fun rankResolvedOrdersByFitLevelThenDownloads() {
        val a = candidate("owner/a", downloads = 10L)
        val b = candidate("owner/b", downloads = 99L)
        val variants = mapOf(
            a.repoId to listOf(textGguf("Q4_K_M", 1_000_000_000L)),
            b.repoId to listOf(textGguf("Q4_K_M", 1_000_000_000L))
        )
        val ranked = HfModelRecommender.rankResolved(listOf(a, b), variants, UseCase.Chat, device(8.0), styleFilter = null, limit = 1)
        assertEquals(listOf("owner/b"), ranked.map { it.candidate.repoId })
    }

    @Test
    fun rejectsLoraAdaptersAndHelperGgufs() {
        val lora = ModelVariant(
            name = "Qwen4-35B-A3B-Uncensored-LoRA",
            mainFiles = listOf(RepoFile("Qwen4-35B-A3B-Uncensored-LoRA.gguf", 120_000_000L)),
            totalSizeBytes = 120_000_000L
        )
        val hereticLora = ModelVariant(
            name = "Qwen4-35B-A3B-Uncensored-Heretic-v2-LoRA",
            mainFiles = listOf(RepoFile("Qwen4-35B-A3B-Uncensored-Heretic-v2-LoRA.gguf", 200_000_000L)),
            totalSizeBytes = 200_000_000L
        )
        val imatrix = ModelVariant(
            name = "model-imatrix",
            mainFiles = listOf(RepoFile("model-imatrix.gguf", 80_000_000L)),
            totalSizeBytes = 80_000_000L
        )
        assertFalse(HfModelRecommender.acceptsVariant(UseCase.Chat, lora))
        assertFalse(HfModelRecommender.acceptsVariant(UseCase.Chat, hereticLora))
        assertFalse(HfModelRecommender.acceptsVariant(UseCase.Chat, imatrix))
    }

    @Test
    fun moeTotalParametersIgnoreActiveSuffixAndRejectHugeModelsOnPhone() {
        assertEquals(
            35_000_000_000L,
            HfModelRecommender.declaredTotalParametersFromName("org/Qwen4-35B-A3B-Uncensored-GGUF")
        )
        val mixtral = HfModelRecommender.declaredTotalParametersFromName("org/Mixtral-8x7B-Instruct-GGUF")!!
        assertTrue("Expected Mixtral-8x7B >= 40B total params, got $mixtral", mixtral >= 40_000_000_000L)

        // Even a non-LoRA tiny file inside a 35B MoE repo must NEVER be recommended as 0.1 GB Ideal!
        val fakeTinyVariant = textGguf("Q4_K_M", 120_000_000L)
        val qwen35b = candidate("org/Qwen4-35B-A3B-Uncensored-GGUF", parameters = null)
        assertNull(HfModelRecommender.requiredGiBFor(fakeTinyVariant, qwen35b))
        assertNull(HfModelRecommender.bestFit(qwen35b, listOf(fakeTinyVariant), device(8.0)))

        // And even a heavily quantized 35B (~8 GiB) exceeds a 7.3 GB phone's ~5.84 GB budget.
        val qwenSmall = textGguf("IQ2_XXS", 8_000_000_000L)
        assertNull(HfModelRecommender.bestFit(qwen35b, listOf(qwenSmall), device(7.3)))

        // Real small model still fits normally.
        val small2b = candidate("org/TinyChat-2B-Instruct-GGUF", parameters = 2_000_000_000L)
        val small2bFile = textGguf("Q4_K_M", 1_400_000_000L)
        assertEquals("Model-Q4_K_M", HfModelRecommender.bestFit(small2b, listOf(small2bFile), device(7.3))?.variantName)
    }
}
