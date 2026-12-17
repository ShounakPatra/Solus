package com.shounak.localmeshai.security

enum class Severity { Info, Review, Block }

enum class Verdict { Safe, Review, Block }

data class Finding(
    val code: String,
    val severity: Severity,
    val message: String,
    val file: String? = null,
)

data class SecurityReport(
    val verdict: Verdict,
    val findings: List<Finding>,
    val chatTemplate: String? = null,
)

data class GgufHeaderFacts(
    val magicOk: Boolean,
    val version: Long,
    val tensorCount: Long,
    val kvCount: Long,
    val maxStringBytes: Long,
    val maxArrayLength: Long,
    val truncated: Boolean,
    val boundsViolation: String?,
    val chatTemplate: String?,
)

data class ScanFile(
    val path: String,
    val sizeBytes: Long = 0L,
    val sha256: String? = null,
)

data class ScanInput(
    val repoFiles: List<ScanFile>,
    val selectedPaths: Set<String>,
    val gguf: GgufHeaderFacts? = null,
    val onnxExternalLocations: List<String> = emptyList(),
    val downloadedSha256: Map<String, String> = emptyMap(),
    val downloadedSizes: Map<String, Long> = emptyMap(),
)
