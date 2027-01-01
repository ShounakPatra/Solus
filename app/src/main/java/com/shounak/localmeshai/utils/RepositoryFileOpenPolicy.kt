package com.shounak.localmeshai.utils

import java.util.Locale

/**
 * Decides, in one place, which downloaded repository files get an "Open" action.
 *
 * Model weights and projector files are multi-hundred-MB binaries that no viewer can show, so
 * opening them is useless and can freeze the app. Readable files (README.md, .txt, .json, configs)
 * keep the action. To support a new model format, add its extension to [MODEL_BINARY_EXTENSIONS].
 */
object RepositoryFileOpenPolicy {
    val MODEL_BINARY_EXTENSIONS: Set<String> = setOf(
        "gguf", "ggml", "safetensors", "onnx", "onnx_data", "ort", "tflite", "litertlm", "task",
        "bin", "pt", "pth", "ckpt", "pb", "mlmodel", "mnn", "ncnn", "param", "npz", "npy",
        "msgpack", "h5", "gz", "zst", "solusmodel", "zip"
    )

    fun isModelBinary(fileName: String): Boolean {
        val lower = fileName.substringAfterLast('/').lowercase(Locale.ROOT)
        val ext = lower.substringAfterLast('.', missingDelimiterValue = "")
        if (ext in MODEL_BINARY_EXTENSIONS) return true
        // Sharded or projector weights, e.g. "model.gguf.part1" or "mmproj-F16" without a known suffix.
        if (".gguf" in lower || ".safetensors" in lower || ".onnx" in lower) return true
        if (lower.contains("mmproj") && ext !in TEXT_LIKE_EXTENSIONS) return true
        return false
    }

    fun canOpen(fileName: String): Boolean = !isModelBinary(fileName)

    private val TEXT_LIKE_EXTENSIONS = setOf("md", "txt", "json", "yaml", "yml", "jinja", "xml", "csv")
}
