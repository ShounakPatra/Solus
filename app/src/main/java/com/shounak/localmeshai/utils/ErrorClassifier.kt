package com.shounak.localmeshai.utils

import com.shounak.localmeshai.ui.components.AppIcons

import androidx.compose.ui.graphics.vector.ImageVector
import com.shounak.localmeshai.models.LoadRestrictionCategory
import java.util.Locale

enum class ErrorCategory(
    val categoryName: String,
    val icon: ImageVector
) {
    NoInternet("Offline", AppIcons.WifiOff),
    ConnectionTimeout("Connection Interrupted", AppIcons.Timer),
    AuthRequired("Access Token Needed", AppIcons.Lock),
    NotFound("Not Found (404)", AppIcons.SearchOff),
    RateLimited("Rate Limited (429)", AppIcons.HourglassTop),
    ServerError("Server Error (5xx)", AppIcons.CloudOff),
    StorageFull("Low Storage", AppIcons.Storage),
    ChecksumCorrupted("Integrity Failed", AppIcons.Warning),
    InvalidFormat("Invalid Format", AppIcons.BrokenImage),
    HardwareIncompatible("Device warning", AppIcons.Memory),
    MemoryEstimate("Memory estimate", AppIcons.Memory),
    RuntimeUnsupported("Unsupported runtime", AppIcons.BrokenImage),
    NativeCrash("Native Engine Crash", AppIcons.Bug),
    General("Error", AppIcons.ErrorOutline)
}

data class ClassifiedError(
    val category: ErrorCategory,
    val headline: String,
    val message: String,
    val suggestion: String,
    val isOpenSettingsAction: Boolean = false,
    val isSendCrashReportAction: Boolean = false,
    val isRetryAction: Boolean = false
)

object ErrorClassifier {

    /**
     * Returns true when [throwable] or [message] represents an expected user cancellation,
     * context-window limit, or missing-model condition that should be shown inline in chat
     * without triggering the crash-reporting flow or GitHub bug dialog.
     */
    fun isRecoverableInlineError(throwable: Throwable? = null, message: String? = null): Boolean {
        if (throwable is kotlinx.coroutines.CancellationException ||
            throwable is java.util.concurrent.CancellationException ||
            throwable is InterruptedException ||
            throwable is java.io.FileNotFoundException ||
            throwable is com.shounak.localmeshai.ai.ContextCapacityException
        ) {
            return true
        }
        if (throwable is com.shounak.localmeshai.ai.LlamaExecutionException &&
            (throwable.category == com.shounak.localmeshai.ai.LlamaFailureCategory.ContextCapacityExceeded ||
                throwable.category == com.shounak.localmeshai.ai.LlamaFailureCategory.UserStopped)
        ) {
            return true
        }
        val text = (message ?: throwable?.message ?: "").lowercase(Locale.US)
        if (text.isBlank()) return false

        val isContextLimit = text.contains("context capacity") ||
            text.contains("context window") ||
            text.contains("too long for the model") ||
            text.contains("exceeds context") ||
            text.contains("exceed the model context") ||
            text.contains("prompt is too long") ||
            text.contains("kv cache")

        val isCancellation = text.contains("cancelled") ||
            text.contains("canceled") ||
            text.contains("stopped by user")

        val isMissingModel = text.contains("model file not found") ||
            text.contains("no accessible file found") ||
            text.contains("does not exist") ||
            text.contains("no model selected") ||
            text.contains("model is missing") ||
            text.contains("missing files") ||
            text.contains("choose and initialise a multimodal model first") ||
            text.contains("inference not initialized") ||
            text.contains("not downloaded") ||
            text.contains("pending deletion or has been removed")

        return isContextLimit || isCancellation || isMissingModel
    }

    fun classify(rawError: String?, restriction: LoadRestrictionCategory? = null): ClassifiedError? {
        if (rawError.isNullOrBlank()) return null
        val lower = rawError.lowercase(Locale.US)

        return when {
            restriction == LoadRestrictionCategory.RuntimeIncompatibility -> ClassifiedError(
                category = ErrorCategory.RuntimeUnsupported,
                headline = "Runtime compatibility issue",
                message = rawError,
                suggestion = "This model needs a supported architecture or export. A memory override cannot add runtime support."
            )
            lower.startsWith("memory estimate:") -> ClassifiedError(
                category = ErrorCategory.MemoryEstimate,
                headline = "Memory estimate warning",
                message = rawError,
                suggestion = "This is a resource estimate. Try Anyway can attempt loading; a successful load does not guarantee that every context length will fit."
            )
            PortableCompanionFiles.isMissing(rawError) -> ClassifiedError(
                category = ErrorCategory.InvalidFormat,
                headline = "Missing files",
                message = rawError,
                suggestion = "The weights are kept. Fetch the configuration and tokenizer files, or import the complete model bundle. Some models use a separate tokenizer repository requiring access permission.",
                isRetryAction = true
            )
            // 1. Offline / No internet connection
            lower.contains("no internet connection") ||
                lower.contains("unable to resolve host") ||
                lower.contains("no address associated with hostname") ||
                lower.contains("network is unreachable") ||
                lower.contains("unknownhostexception") ||
                lower.contains("connectexception") -> {
                ClassifiedError(
                    category = ErrorCategory.NoInternet,
                    headline = "No Internet Connection",
                    message = "Your device is not connected to the internet. Downloads require an active network.",
                    suggestion = "Check your Wi-Fi or mobile data connection and try again.",
                    isRetryAction = true
                )
            }

            // 2. Timeout / interrupted network
            lower.contains("timed out") ||
                lower.contains("timeout") ||
                lower.contains("connection reset") ||
                lower.contains("broken pipe") ||
                lower.contains("unexpected end of stream") ||
                lower.contains("download interrupted") -> {
                ClassifiedError(
                    category = ErrorCategory.ConnectionTimeout,
                    headline = "Download Interrupted",
                    message = "The network connection dropped or timed out before completion.",
                    suggestion = "Tap Resume to continue downloading the model.",
                    isRetryAction = true
                )
            }

            // 3. Auth / Token needed (401 / 403 / Hugging Face token)
            lower.contains("hugging face") && (lower.contains("token") || lower.contains("denied access")) ||
                lower.contains("read token") ||
                lower.contains("http 401") ||
                lower.contains("http 403") ||
                lower.contains("token needed") -> {
                ClassifiedError(
                    category = ErrorCategory.AuthRequired,
                    headline = "Hugging Face Access Token Required",
                    message = rawError,
                    suggestion = "Enter your Hugging Face read access token in Settings (⚙️).",
                    isOpenSettingsAction = true
                )
            }

            // 4. Not Found (404)
            lower.contains("http 404") || lower.contains("not found at the configured url") -> {
                ClassifiedError(
                    category = ErrorCategory.NotFound,
                    headline = "Model File Not Found (404)",
                    message = rawError,
                    suggestion = "The remote repository file may have moved or been renamed."
                )
            }

            // 5. Rate limit (429)
            lower.contains("http 429") || lower.contains("rate limit") || lower.contains("too many requests") -> {
                ClassifiedError(
                    category = ErrorCategory.RateLimited,
                    headline = "Download Rate Limit Exceeded (429)",
                    message = "The model hosting server has temporarily restricted download requests.",
                    suggestion = "Please wait a few minutes before retrying."
                )
            }

            // 6. Server Error (5xx)
            lower.contains("http 500") || lower.contains("http 502") || lower.contains("http 503") || lower.contains("http 504") -> {
                ClassifiedError(
                    category = ErrorCategory.ServerError,
                    headline = "Remote Server Error (HTTP 5xx)",
                    message = rawError,
                    suggestion = "The model hosting service is temporarily unavailable. Please try again later."
                )
            }

            // 7. Low Storage / Space
            lower.contains("enospc") || lower.contains("no space left") || lower.contains("insufficient storage") || lower.contains("maximum safety limit (16 gb)") -> {
                ClassifiedError(
                    category = ErrorCategory.StorageFull,
                    headline = "Insufficient Storage Space",
                    message = rawError,
                    suggestion = "Free up internal storage space on your device and retry."
                )
            }

            // 8. Checksum verification failure / corruption
            lower.contains("sha-256") || lower.contains("checksum verification failed") -> {
                ClassifiedError(
                    category = ErrorCategory.ChecksumCorrupted,
                    headline = "File Integrity Check Failed",
                    message = rawError,
                    suggestion = "The file payload did not match the expected SHA-256 hash. Tap Retry to download a fresh copy.",
                    isRetryAction = true
                )
            }

            // 9. Format invalid / web page returned
            lower.contains("web page instead of a model") ||
                lower.contains("not look like a mediapipe") ||
                lower.contains("too small to be a valid model") ||
                lower.contains("traversal detected") -> {
                ClassifiedError(
                    category = ErrorCategory.InvalidFormat,
                    headline = "Invalid Model File Format",
                    message = rawError,
                    suggestion = "Verify that the model URL points directly to an Android-ready binary file."
                )
            }

            // 10. Native engine crash
            lower.contains("crashed during native initialization") ||
                lower.contains("blocked after it crashed") ||
                lower.contains("native crash") -> {
                ClassifiedError(
                    category = ErrorCategory.NativeCrash,
                    headline = "Native Initialization Crash",
                    message = rawError,
                    suggestion = "The model crashed during native GPU/CPU runtime init. You can report this issue on GitHub.",
                    isSendCrashReportAction = true
                )
            }

            // 11. Hardware incompatible / Device safety block
            lower.contains("blocked on") ||
                lower.contains("device safety profile") ||
                lower.contains("requires at least") ||
                lower.contains("ram") && lower.contains("gb") -> {
                ClassifiedError(
                    category = ErrorCategory.HardwareIncompatible,
                    headline = "Device resource warning",
                    message = rawError,
                    suggestion = "Your device hardware or RAM may not safely support this model size."
                )
            }

            // 12. Fallback general error
            else -> {
                ClassifiedError(
                    category = ErrorCategory.General,
                    headline = "Model Error",
                    message = rawError,
                    suggestion = "An error occurred while managing this model."
                )
            }
        }
    }
}
