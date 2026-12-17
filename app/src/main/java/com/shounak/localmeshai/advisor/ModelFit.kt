package com.shounak.localmeshai.advisor

import com.shounak.localmeshai.models.ModelInfo

/** Snapshot of the phone used by [ModelFitScorer]. Pure data, no Android types. */
data class DeviceProfile(
    val totalRamGiB: Double,
    val availableRamGiB: Double,
    val cpuCores: Int,
    val bigCores: Int,
    val socName: String,
    val hasVulkan: Boolean,
    val freeStorageGiB: Double,
    val batteryTempC: Float?,
    val bandwidthGBs: Double,
    val bandwidthMeasured: Boolean
)

enum class FitLevel(val label: String) {
    Ideal("✓ Ideal"),
    Works("Works"),
    Tight("⚠ Tight"),
    DoesNotFit("✕ Too big"),
    Unknown("? Unknown")
}

enum class UseCase(val label: String) {
    Chat("Chat"),
    Code("Code"),
    Vision("Vision"),
    Multimodal("Multimodal"),
    Image("Image"),
    Voice("Voice")
}

/**
 * Result of assessing one model on one device.
 * [requiredGiB] is null only when the estimator could not size the model.
 * [contextTokens] and [tokensPerSec] are null when nothing fits.
 */
data class ModelFit(
    val model: ModelInfo,
    val level: FitLevel,
    val requiredGiB: Double?,
    val budgetGiB: Double,
    val contextTokens: Int?,
    val tokensPerSec: Double?,
    val speedMeasured: Boolean,
    val score: Double,
    val reasons: List<String>,
    val styles: Set<ModelStyle> = emptySet()
)
