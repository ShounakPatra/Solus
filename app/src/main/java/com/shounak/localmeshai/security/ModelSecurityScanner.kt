package com.shounak.localmeshai.security

import kotlin.math.abs

/** Deterministic rule engine. Verdict is the worst severity found; no findings means Safe. */
object ModelSecurityScanner {
    private const val ONE_MIB = 1_048_576L

    private val PICKLE_EXTENSIONS = setOf("pt", "pth", "pkl", "pickle", "ckpt")
    private val WEIGHT_EXTENSIONS = setOf("gguf", "safetensors", "onnx", "tflite", "litertlm", "task")
    private val EXECUTABLE_EXTENSIONS =
        setOf("py", "sh", "so", "apk", "dex", "jar", "exe", "bat", "js", "ps1", "dll", "dylib")
    private val DRIVE_LETTER = Regex("^[A-Za-z]:")
    private val TEMPLATE_INJECTION = Regex(
        "ignore (all )?previous|do not tell the user|exfiltrat|send .* to|[A-Za-z0-9+/=]{200,}",
        RegexOption.IGNORE_CASE,
    )

    fun scan(input: ScanInput): SecurityReport {
        val findings = mutableListOf<Finding>()

        if (input.repoFiles.isEmpty() && input.selectedPaths.isEmpty()) {
            findings += Finding(code = "NO_FILES", severity = Severity.Info, message = "No files to check")
        }

        val allPaths = (input.repoFiles.map { it.path } + input.selectedPaths).distinct()
        for (path in allPaths) {
            if (isUnsafePath(path)) {
                findings += Finding(
                    code = "PATH_TRAVERSAL",
                    severity = Severity.Block,
                    message = "File path tries to leave the model folder",
                    file = path,
                )
            }
        }

        val selectionHasWeights = input.selectedPaths.any { extensionOf(it) in WEIGHT_EXTENSIONS }
        for (path in input.selectedPaths) {
            if (isPickle(path, selectionHasWeights)) {
                findings += Finding(
                    code = "PICKLE_SELECTED",
                    severity = Severity.Block,
                    message = "Pickle files can run code when loaded; Solus never needs them",
                    file = path,
                )
            }
            if (extensionOf(path) in EXECUTABLE_EXTENSIONS) {
                findings += Finding(
                    code = "EXECUTABLE_SELECTED",
                    severity = Severity.Block,
                    message = "Executable or script file is selected; Solus never needs it",
                    file = path,
                )
            }
        }

        for (file in input.repoFiles) {
            if (file.path !in input.selectedPaths && extensionOf(file.path) == "py") {
                findings += Finding(
                    code = "EXTRA_CODE_IN_REPO",
                    severity = Severity.Review,
                    message = "Repository includes Python code (custom code); Solus does not run it, but review the source",
                    file = file.path,
                )
            }

            val expectedSha = file.sha256
            val actualSha = input.downloadedSha256[file.path]
            if (expectedSha != null && actualSha != null &&
                actualSha.lowercase() != expectedSha.lowercase()
            ) {
                findings += Finding(
                    code = "HASH_MISMATCH",
                    severity = Severity.Block,
                    message = "Downloaded file does not match the published SHA-256",
                    file = file.path,
                )
            }

            val actualSize = input.downloadedSizes[file.path]
            if (actualSize != null && file.sizeBytes > 0L &&
                abs(actualSize - file.sizeBytes).toDouble() / file.sizeBytes.toDouble() > 0.05
            ) {
                findings += Finding(
                    code = "SIZE_MISMATCH",
                    severity = Severity.Review,
                    message = "Downloaded file size differs from the published size by more than 5%",
                    file = file.path,
                )
            }
        }

        for (location in input.onnxExternalLocations) {
            if (isAbsoluteLike(location) || location.contains("..")) {
                findings += Finding(
                    code = "ONNX_EXTERNAL_ESCAPE",
                    severity = Severity.Block,
                    message = "ONNX external data location escapes the model folder",
                    file = location,
                )
            }
        }

        input.gguf?.let { ggufFindings(it, findings) }

        val verdict = when {
            findings.any { it.severity == Severity.Block } -> Verdict.Block
            findings.any { it.severity == Severity.Review } -> Verdict.Review
            else -> Verdict.Safe
        }
        return SecurityReport(
            verdict = verdict,
            findings = findings.toList(),
            chatTemplate = input.gguf?.chatTemplate,
        )
    }

    private fun ggufFindings(facts: GgufHeaderFacts, findings: MutableList<Finding>) {
        if (!facts.magicOk) {
            findings += Finding(
                code = "GGUF_BAD_MAGIC",
                severity = Severity.Block,
                message = "File header is not GGUF",
            )
            return
        }

        val violation = facts.boundsViolation
        when {
            violation != null -> findings += boundsFinding(violation)
            facts.truncated -> findings += boundsFinding("file ends before the header is complete")
            else -> {
                if (facts.version !in 2L..3L) {
                    findings += boundsFinding("unsupported GGUF version ${facts.version}")
                }
                if (facts.tensorCount < 0 || facts.tensorCount > GgufHeaderProbe.MAX_TENSOR_COUNT) {
                    findings += boundsFinding("tensor count is above 1000000")
                }
                if (facts.kvCount < 0 || facts.kvCount > GgufHeaderProbe.MAX_METADATA_COUNT) {
                    findings += boundsFinding("metadata count is above 100000")
                }
                if (facts.maxStringBytes > GgufHeaderProbe.MAX_STRING_BYTES) {
                    findings += boundsFinding("string length is above 16 MiB")
                }
                if (facts.maxArrayLength > GgufHeaderProbe.MAX_ARRAY_LENGTH) {
                    findings += boundsFinding("array length is above 50000000")
                }
            }
        }

        if (facts.maxStringBytes > ONE_MIB) {
            findings += Finding(
                code = "HUGE_METADATA",
                severity = Severity.Review,
                message = "Model metadata contains a string over 1 MiB",
            )
        }

        val template = facts.chatTemplate ?: return
        if (template.contains("http://", ignoreCase = true) ||
            template.contains("https://", ignoreCase = true)
        ) {
            findings += Finding(
                code = "TEMPLATE_URL",
                severity = Severity.Review,
                message = "Chat template contains a web address",
            )
        }
        if (TEMPLATE_INJECTION.containsMatchIn(template)) {
            findings += Finding(
                code = "TEMPLATE_INJECTION",
                severity = Severity.Review,
                message = "Chat template contains instructions that look like prompt injection",
            )
        }
    }

    private fun boundsFinding(detail: String): Finding = Finding(
        code = "GGUF_BOUNDS",
        severity = Severity.Block,
        message = "Header looks malformed: $detail",
    )

    private fun fileName(path: String): String =
        path.substringAfterLast('/').substringAfterLast('\\')

    private fun extensionOf(path: String): String =
        fileName(path).substringAfterLast('.', "").lowercase()

    private fun isPickle(path: String, selectionHasWeights: Boolean): Boolean {
        val extension = extensionOf(path)
        if (extension in PICKLE_EXTENSIONS) return true
        if (extension != "bin") return false
        return fileName(path).contains("pytorch_model", ignoreCase = true) || !selectionHasWeights
    }

    private fun isUnsafePath(path: String): Boolean =
        path.contains("../") ||
            path.contains("..\\") ||
            path == ".." ||
            path.endsWith("/..") ||
            path.endsWith("\\..") ||
            path.startsWith("/") ||
            path.startsWith("\\") ||
            DRIVE_LETTER.containsMatchIn(path)

    private fun isAbsoluteLike(path: String): Boolean =
        path.startsWith("/") || path.startsWith("\\") || DRIVE_LETTER.containsMatchIn(path)
}
