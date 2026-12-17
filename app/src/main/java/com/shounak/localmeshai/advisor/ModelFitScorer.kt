package com.shounak.localmeshai.advisor

import com.shounak.localmeshai.models.ModelInfo
import com.shounak.localmeshai.models.ModelTask
import java.util.Locale
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min

/**
 * Pure scoring for the model advisor. No Android types; RAM comes from the injected [estimate]
 * (production: `ModelMemoryAssessment.estimate`), speed from [DeviceProfile] or a measured receipt.
 */
object ModelFitScorer {
    private const val SYSTEM_RESERVE_MIN_GIB = 1.0
    private const val SYSTEM_RESERVE_FRACTION = 0.2
    private const val FALLBACK_CONTEXT = 4096
    private const val MAX_CONTEXT = 1_048_576
    private val CONTEXT_STEPS = listOf(8192, 4096, 2048, 1024)

    /** Runtime and context overhead added on top of weights. Shared with the Hub recommender's estimate. */
    internal const val FIXED_OVERHEAD_GIB = 0.6
    private const val MIN_WEIGHTS_GIB = 0.1
    private const val DEFAULT_BANDWIDTH_GBS = 8.0
    private const val DECODE_BANDWIDTH_FACTOR = 0.45

    private const val IDEAL_RATIO = 0.60
    private const val WORKS_RATIO = 0.85
    private const val IDEAL_MIN_TPS = 8.0
    private const val IDEAL_MIN_CONTEXT = 2048
    private const val TPS_FULL_SCORE = 20.0
    private const val CODE_BONUS = 0.15
    private const val PREFERRED_STYLE_BONUS = 0.15

    private const val NEEDS_REASON = "Needs ~%.1f GB of your %.1f GB model budget"
    private const val CONTEXT_REASON = "Runs with %,d-token context"
    private const val ESTIMATED_SPEED_REASON = "≈ %.0f tok/s estimated"
    private const val MEASURED_SPEED_REASON = "%.1f tok/s measured on this phone"
    private const val TOO_BIG_REASON = "Too big even at 1,024-token context"
    private const val UNKNOWN_REASON = "Size unknown — import or download to check"

    /** Budget = total − max(1 GiB, 20% of total), clamped at 0. Same rule as `ModelMemoryAssessment.check`. */
    fun budgetGiB(totalRamGiB: Double): Double {
        if (!totalRamGiB.isFinite() || totalRamGiB <= 0.0) return 0.0
        return max(0.0, totalRamGiB - max(SYSTEM_RESERVE_MIN_GIB, SYSTEM_RESERVE_FRACTION * totalRamGiB))
    }

    /** Declared context first (4096 when unknown, capped at 1M), then the standard steps not above it, descending. */
    fun contextCandidates(declared: Int?): List<Int> {
        val base = if (declared == null || declared <= 0) FALLBACK_CONTEXT else min(declared, MAX_CONTEXT)
        return (listOf(base) + CONTEXT_STEPS)
            .filter { it <= base }
            .distinct()
            .sortedDescending()
    }

    fun assess(
        model: ModelInfo,
        device: DeviceProfile,
        estimate: (ModelInfo, Int) -> Double?,
        measuredTps: (ModelInfo) -> Double? = { null }
    ): ModelFit {
        val budget = budgetGiB(device.totalRamGiB)
        val styles = ModelStyle.detect(model)
        val candidates = contextCandidates(declaredContext(model))
        val requirements = candidates.associateWith { ctx ->
            estimate(model, ctx)?.takeIf { it.isFinite() && it >= 0.0 }
        }
        val smallestRequired = requirements.values.filterNotNull().minOrNull()
            ?: return unknownFit(model, budget, styles)

        val chosen = if (budget > 0.0) {
            candidates.firstNotNullOfOrNull { ctx ->
                requirements[ctx]?.takeIf { it <= budget }?.let { ctx to it }
            }
        } else {
            null
        }

        if (chosen == null) {
            return ModelFit(
                model = model,
                level = FitLevel.DoesNotFit,
                requiredGiB = smallestRequired,
                budgetGiB = budget,
                contextTokens = null,
                tokensPerSec = null,
                speedMeasured = false,
                score = 0.0,
                reasons = listOf(
                    String.format(Locale.US, NEEDS_REASON, smallestRequired, budget),
                    TOO_BIG_REASON
                ),
                styles = styles
            )
        }

        val (contextTokens, required) = chosen
        // budget > 0 here, because a zero budget never reaches this branch.
        val weightsGiB = max(required - FIXED_OVERHEAD_GIB, MIN_WEIGHTS_GIB)
        val measured = measuredTps(model)?.takeIf { it.isFinite() && it > 0.0 }
        val tps = measured ?: estimatedTokensPerSec(required, device)

        val level = levelFor(required, budget, contextTokens, tps)

        val fitScore = when (level) {
            FitLevel.Ideal -> 1.0
            FitLevel.Works -> 0.75
            FitLevel.Tight -> 0.4
            else -> 0.0
        }
        val speedScore = min(tps / TPS_FULL_SCORE, 1.0)
        val qualityScore = min(log2(1.0 + weightsGiB * 4.0) / 4.0, 1.0)
        val score = fitScore * 0.5 + speedScore * 0.25 + qualityScore * 0.25

        val speedReason = if (measured != null) {
            String.format(Locale.US, MEASURED_SPEED_REASON, tps)
        } else {
            String.format(Locale.US, ESTIMATED_SPEED_REASON, tps)
        }

        return ModelFit(
            model = model,
            level = level,
            requiredGiB = required,
            budgetGiB = budget,
            contextTokens = contextTokens,
            tokensPerSec = tps,
            speedMeasured = measured != null,
            score = score,
            reasons = listOf(
                String.format(Locale.US, NEEDS_REASON, required, budget),
                String.format(Locale.US, CONTEXT_REASON, contextTokens),
                speedReason
            ),
            styles = styles
        )
    }

    /**
     * Fit level for a model that needs [requiredGiB] at [contextTokens] on [device], using the same
     * thresholds as [assess]. [measuredTps] overrides the bandwidth estimate when present.
     * Returns [FitLevel.DoesNotFit] when the requirement exceeds the budget (or the budget is zero).
     */
    internal fun fitLevelFor(
        requiredGiB: Double,
        device: DeviceProfile,
        contextTokens: Int = FALLBACK_CONTEXT,
        measuredTps: Double? = null
    ): FitLevel {
        val budget = budgetGiB(device.totalRamGiB)
        if (budget <= 0.0 || !requiredGiB.isFinite() || requiredGiB < 0.0 || requiredGiB > budget) {
            return FitLevel.DoesNotFit
        }
        val tps = measuredTps?.takeIf { it.isFinite() && it > 0.0 }
            ?: estimatedTokensPerSec(requiredGiB, device)
        return levelFor(requiredGiB, budget, contextTokens, tps)
    }

    /** Ideal / Works / Tight for a runnable model. Callers guarantee `requiredGiB <= budgetGiB` and `budgetGiB > 0`. */
    private fun levelFor(requiredGiB: Double, budgetGiB: Double, contextTokens: Int, tps: Double): FitLevel {
        val ratio = requiredGiB / budgetGiB
        return when {
            ratio <= IDEAL_RATIO && tps >= IDEAL_MIN_TPS && contextTokens >= IDEAL_MIN_CONTEXT -> FitLevel.Ideal
            ratio <= WORKS_RATIO -> FitLevel.Works
            else -> FitLevel.Tight // ratio <= 1.0 by construction
        }
    }

    /** Decode speed estimate from memory bandwidth and the weight share of [requiredGiB]. */
    internal fun estimatedTokensPerSec(requiredGiB: Double, device: DeviceProfile): Double {
        val weightsGiB = max(requiredGiB - FIXED_OVERHEAD_GIB, MIN_WEIGHTS_GIB)
        val bandwidth = device.bandwidthGBs.takeIf { it.isFinite() && it > 0.0 } ?: DEFAULT_BANDWIDTH_GBS
        return bandwidth * DECODE_BANDWIDTH_FACTOR / weightsGiB
    }

    fun matches(model: ModelInfo, useCase: UseCase): Boolean {
        val task = model.bundle?.capabilities?.task ?: model.downloadSpec?.capabilities?.task
        return when (useCase) {
            UseCase.Chat, UseCase.Code -> when (task) {
                // No task metadata: catalog chat models (including multimodal ones such as Gemma 4) still chat.
                null -> true
                ModelTask.Chat -> true
                else -> false
            }
            UseCase.Vision -> task == ModelTask.VisionLanguage || model.supportsVisionInput || model.supportsVision
            UseCase.Multimodal -> model.isMultimodal || (model.supportsVision && model.supportsAudio)
            UseCase.Image -> task == ModelTask.ImageGeneration
            UseCase.Voice -> task == ModelTask.SpeechRecognition || model.supportsAudioInput || model.supportsAudio
        }
    }

    /**
     * Matching models, assessed and ordered by score (highest first). Unknown-size models go last.
     * [preferredStyle] adds a bonus to runnable fits carrying that style; [styleFilter], when non-empty,
     * keeps only models whose detected styles intersect it.
     */
    fun rank(
        models: List<ModelInfo>,
        useCase: UseCase,
        device: DeviceProfile,
        estimate: (ModelInfo, Int) -> Double?,
        measuredTps: (ModelInfo) -> Double? = { null },
        preferredStyle: ModelStyle? = null,
        styleFilter: Set<ModelStyle> = emptySet()
    ): List<ModelFit> =
        models
            .filter { matches(it, useCase) }
            .map { model ->
                val fit = assess(model, device, estimate, measuredTps)
                val runnable = fit.level != FitLevel.DoesNotFit && fit.level != FitLevel.Unknown
                var score = fit.score
                if (useCase == UseCase.Code && runnable && isCoderModel(model)) {
                    score += CODE_BONUS
                }
                if (runnable && preferredStyle != null && preferredStyle in fit.styles) {
                    score += PREFERRED_STYLE_BONUS
                }
                fit.copy(score = score)
            }
            .filter { styleFilter.isEmpty() || it.styles.any { style -> style in styleFilter } }
            .sortedWith(compareBy<ModelFit>({ it.level == FitLevel.Unknown }, { -it.score }))

    private fun declaredContext(model: ModelInfo): Int? =
        model.contextWindowTokens?.takeIf { it > 0 }
            ?: model.bundle?.capabilities?.contextLength?.takeIf { it > 0 }
            ?: model.downloadSpec?.capabilities?.contextLength?.takeIf { it > 0 }

    private fun isCoderModel(model: ModelInfo): Boolean =
        model.name.contains("code", ignoreCase = true) || model.description.contains("code", ignoreCase = true)

    private fun unknownFit(model: ModelInfo, budget: Double, styles: Set<ModelStyle>): ModelFit = ModelFit(
        model = model,
        level = FitLevel.Unknown,
        requiredGiB = null,
        budgetGiB = budget,
        contextTokens = null,
        tokensPerSec = null,
        speedMeasured = false,
        score = 0.0,
        reasons = listOf(UNKNOWN_REASON),
        styles = styles
    )
}
