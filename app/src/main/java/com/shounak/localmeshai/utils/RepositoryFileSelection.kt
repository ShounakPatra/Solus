package com.shounak.localmeshai.utils

/** A file selection never removes the dependencies of a selected runnable export. */
internal data class RepositorySelectionPlan(
    val models: List<Pair<ModelVariant, RepoFile?>>,
    val extraFiles: List<RepoFile>,
    val automaticPaths: Set<String>,
    val downloadFiles: List<RepoFile>,
    val unsupportedFiles: List<Pair<RepoFile, String>> = emptyList()
)

internal object RepositoryFileSelection {
    private val UNSUPPORTED_SCRIPT_OR_BINARY_EXTENSIONS = setOf(
        "py", "pyc", "pyo", "sh", "bash", "bat", "cmd", "ps1",
        "exe", "dll", "so", "dylib", "apk", "dex", "jar", "js"
    )
    private val UNSUPPORTED_MODEL_EXTENSIONS = setOf(
        "weights", "bin", "pt", "pth", "ckpt", "pkl", "pickle",
        "h5", "hdf5", "pb", "mar", "joblib", "msgpack", "ot",
        "flax", "mlmodel", "coreml", "trt", "engine", "plan",
        "safetensors"
    )

    /**
     * Returns a user-facing reason when [path] is an unsupported model weight or script format
     * that must not be downloaded into Repository Files. Returns null for supported documents,
     * metadata, or runnable assets already claimed by a model variant bundle.
     */
    fun classifyUnsupportedDownloadFile(path: String): String? {
        val name = path.substringAfterLast('/').substringAfterLast('\\')
        val lower = name.lowercase(java.util.Locale.ROOT)
        val ext = lower.substringAfterLast('.', "")
        return when {
            ext == "weights" -> "Unsupported .weights file (Darknet/raw weights cannot run in Solus)."
            ext == "bin" -> "Unsupported .bin weights file. Download a .gguf, .litertlm, or .task model instead."
            ext == "safetensors" -> "Standalone .safetensors weights are not supported here. Use a .gguf model or a complete supported pipeline."
            ext in UNSUPPORTED_SCRIPT_OR_BINARY_EXTENSIONS -> "Unsupported script/executable file (.$ext) — Solus never runs scripts or external binaries."
            ext in UNSUPPORTED_MODEL_EXTENSIONS -> "Unsupported .$ext model format. Solus runs .gguf, .litertlm, .task, .tflite, and supported .onnx bundles."
            lower.endsWith(".pth.tar") -> "Unsupported PyTorch archive (.pth.tar)."
            else -> null
        }
    }

    fun visibleFiles(repo: ResolvedRepoInfo, input: ParsedHfInput): List<RepoFile> {
        val folder = input.path.orEmpty().trim('/')
        return repo.files.distinctBy { it.path }.filter {
            input.kind != HfInputKind.FOLDER || folder.isBlank() || it.path.startsWith("$folder/")
        }.sortedBy { it.path }
    }

    fun plan(repo: ResolvedRepoInfo, variants: List<ModelVariant>, selected: Set<String>): RepositorySelectionPlan {
        val paths = repo.files.map { it.path }.toSet()
        require(selected.all { it in paths }) { "Selected file is no longer in this repository revision" }
        val models = mutableListOf<Pair<ModelVariant, RepoFile?>>()
        val included = linkedMapOf<String, RepoFile>()
        // Prefer complete pipelines over their individual component exports.
        val candidates = variants.sortedByDescending { v -> v.companionFiles.any { it.fileName == "model_index.json" } }
        for (variant in candidates) {
            val pipeline = variant.companionFiles.any { it.fileName == "model_index.json" }
            val chosen = if (pipeline) variant.downloadFiles.any { it.format?.isPortable == true && it.path in selected }
                else variant.mainFiles.any { it.path in selected }
            if (!chosen || variant.mainFiles.all { it.path in included }) continue
            val explicitProjectors = variant.availableProjectors.filter { it.path in selected }
            val projector = explicitProjectors.firstOrNull { it == variant.projectorFile }
                ?: explicitProjectors.singleOrNull() ?: variant.projectorFile
            models += variant to projector
            (variant.downloadFiles + listOfNotNull(projector)).forEach { included[it.path] = it }
        }
        val rawExtras = repo.files.filter { it.path in selected && it.path !in included }.distinctBy { it.path }
        val supportedExtras = mutableListOf<RepoFile>()
        val unsupported = mutableListOf<Pair<RepoFile, String>>()
        for (file in rawExtras) {
            val reason = classifyUnsupportedDownloadFile(file.path)
            if (reason != null) {
                unsupported += file to reason
            } else {
                supportedExtras += file
                included[file.path] = file
            }
        }
        return RepositorySelectionPlan(
            models = models,
            extraFiles = supportedExtras,
            automaticPaths = included.keys - selected,
            downloadFiles = included.values.toList(),
            unsupportedFiles = unsupported
        )
    }
}
