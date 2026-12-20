package com.shounak.localmeshai.advisor

import com.shounak.localmeshai.models.ModelInfo
import com.shounak.localmeshai.models.ModelStatus
import com.shounak.localmeshai.models.ModelType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

class ModelFitScorerTest {

    private fun model(
        id: String = "m",
        name: String = "Model",
        contextWindow: Int? = 4096,
        description: String = ""
    ) = ModelInfo(
        id = id,
        name = name,
        size = "1 GB",
        status = ModelStatus.Available,
        type = ModelType.Text,
        fileName = "model.gguf",
        description = description,
        backend = "llama.cpp GGUF",
        deviceTarget = "arm64-v8a",
        contextWindowTokens = contextWindow
    )

    private fun device(totalGiB: Double, bandwidth: Double = 8.0) = DeviceProfile(
        totalRamGiB = totalGiB,
        availableRamGiB = totalGiB / 2.0,
        cpuCores = 8,
        bigCores = 2,
        socName = "Test SoC",
        hasVulkan = false,
        freeStorageGiB = 20.0,
        batteryTempC = null,
        bandwidthGBs = bandwidth,
        bandwidthMeasured = true
    )

    @Test
    fun budgetUsesSystemReserve() {
        // Floating-point tie at 8.0 (8 - 1.6); tolerance avoids a spurious failure on the last bit.
        assertEquals(6.4, ModelFitScorer.budgetGiB(8.0), 1e-9)
        assertEquals(3.0, ModelFitScorer.budgetGiB(4.0), 1e-9)
        assertEquals(0.0, ModelFitScorer.budgetGiB(1.0), 1e-9)
    }

    @Test
    fun contextCandidatesStepDown() {
        assertEquals(listOf(32768, 8192, 4096, 2048, 1024), ModelFitScorer.contextCandidates(32768))
        assertEquals(listOf(2048, 1024), ModelFitScorer.contextCandidates(2048))
        assertEquals(listOf(4096, 2048, 1024), ModelFitScorer.contextCandidates(0))
        assertEquals(listOf(4096, 2048, 1024), ModelFitScorer.contextCandidates(null))
    }

    @Test
    fun smallModelOnBigPhoneIsIdeal() {
        val fit = ModelFitScorer.assess(
            model = model(contextWindow = 4096),
            device = device(8.0, bandwidth = 30.0),
            estimate = { _, ctx -> 1.0 + ctx / 8192.0 }
        )
        assertEquals(FitLevel.Ideal, fit.level)
        assertEquals(4096, fit.contextTokens)
    }

    @Test
    fun fallsBackToSmallerContextWhenFullDoesNotFit() {
        val fit = ModelFitScorer.assess(
            model = model(contextWindow = 4096),
            device = device(6.0),
            estimate = { _, ctx -> if (ctx > 2048) 9.0 else 2.0 }
        )
        assertEquals(2048, fit.contextTokens)
        assertFalse(fit.level == FitLevel.DoesNotFit)
        assertTrue(fit.reasons.any { it.contains("2,048") })
    }

    @Test
    fun tooBigModelDoesNotFit() {
        val fit = ModelFitScorer.assess(
            model = model(),
            device = device(6.0),
            estimate = { _, _ -> 20.0 }
        )
        assertEquals(FitLevel.DoesNotFit, fit.level)
        assertEquals(0.0, fit.score, 0.0)
    }

    @Test
    fun unknownEstimateIsUnknownAndSortedLast() {
        val unknown = model(id = "unknown", name = "Mystery")
        val known = model(id = "known", name = "Known")
        val estimate: (ModelInfo, Int) -> Double? = { m, _ -> if (m.id == "unknown") null else 1.0 }

        assertEquals(FitLevel.Unknown, ModelFitScorer.assess(unknown, device(8.0), estimate).level)

        val ranked = ModelFitScorer.rank(listOf(unknown, known), UseCase.Chat, device(8.0), estimate)
        assertEquals(2, ranked.size)
        assertEquals("known", ranked.first().model.id)
        assertEquals(FitLevel.Unknown, ranked.last().level)
    }

    @Test
    fun tinyPhoneNeverProducesNaN() {
        val tiny = device(1.0)
        val fit = ModelFitScorer.assess(model(), tiny, estimate = { _, ctx -> 0.5 + ctx / 8192.0 })
        assertEquals(FitLevel.DoesNotFit, fit.level)
        assertTrue(fit.score.isFinite())
        assertTrue(fit.budgetGiB == 0.0)

        val ranked = ModelFitScorer.rank(listOf(model(), model(id = "b")), UseCase.Chat, tiny, { _, _ -> 0.1 })
        assertTrue(ranked.all { it.level == FitLevel.DoesNotFit && it.score.isFinite() })
    }

    @Test
    fun measuredSpeedWins() {
        val fit = ModelFitScorer.assess(
            model = model(),
            device = device(8.0, bandwidth = 8.0),
            estimate = { _, _ -> 1.0 },
            measuredTps = { 12.5 }
        )
        assertEquals(12.5, fit.tokensPerSec ?: -1.0, 1e-9)
        assertTrue(fit.speedMeasured)
        assertTrue(fit.reasons.any { it.contains("measured") })
    }

    @Test
    fun codeBonusRanksCoderFirst() {
        val chat = model(id = "chat", name = "Qwen Chat")
        val coder = model(id = "coder", name = "Qwen Coder")
        val ranked = ModelFitScorer.rank(
            models = listOf(chat, coder),
            useCase = UseCase.Code,
            device = device(8.0),
            estimate = { _, _ -> 1.0 }
        )
        assertEquals("coder", ranked.first().model.id)
    }

    @Test
    fun preferredStyleRanksFirst() {
        val plain = model(id = "plain", name = "Llama Chat")
        val abliterated = model(id = "ab", name = "Llama-3.2-3B-abliterated")
        val ranked = ModelFitScorer.rank(
            models = listOf(plain, abliterated),
            useCase = UseCase.Chat,
            device = device(8.0),
            estimate = { _, _ -> 1.0 },
            preferredStyle = ModelStyle.Abliterated
        )
        assertEquals("ab", ranked.first().model.id)
        assertTrue(ranked.first().styles.contains(ModelStyle.Abliterated))
    }

    @Test
    fun styleFilterKeepsOnlyMatching() {
        val chat = model(id = "chat", name = "Qwen Chat")
        val coder = model(id = "coder", name = "Qwen2.5-Coder-1.5B")
        val ranked = ModelFitScorer.rank(
            models = listOf(chat, coder),
            useCase = UseCase.Chat,
            device = device(8.0),
            estimate = { _, _ -> 1.0 },
            styleFilter = setOf(ModelStyle.Coder)
        )
        assertEquals(listOf("coder"), ranked.map { it.model.id })
    }
}
