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

data class CrashExplanation(
    val headline: String,
    val summary: String,
    val recommendation: String,
    val isMostReportedIssue: Boolean = false,
    val categoryBadge: String? = null,
    val isReportableBug: Boolean = true
)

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
        var cursor: Throwable? = throwable
        var depth = 0
        while (cursor != null && depth < 6) {
            if (cursor is kotlinx.coroutines.CancellationException ||
                cursor is java.util.concurrent.CancellationException ||
                cursor is InterruptedException ||
                cursor is java.io.FileNotFoundException ||
                cursor is com.shounak.localmeshai.ai.ContextCapacityException
            ) {
                return true
            }
            if (cursor is com.shounak.localmeshai.ai.LlamaExecutionException &&
                (cursor.category == com.shounak.localmeshai.ai.LlamaFailureCategory.ContextCapacityExceeded ||
                    cursor.category == com.shounak.localmeshai.ai.LlamaFailureCategory.UserStopped)
            ) {
                return true
            }
            cursor = cursor.cause
            depth++
        }
        val text = (message ?: throwable?.message ?: "").lowercase(Locale.US)
        if (text.isBlank()) return false

        val isContextLimit = text.contains("context capacity") ||
            text.contains("context window") ||
            text.contains("too long for the model") ||
            text.contains("exceeds context") ||
            text.contains("exceed the model context") ||
            text.contains("prompt is too long") ||
            text.contains("input token ids are too long") ||
            text.contains("token ids are too long") ||
            text.contains("exceeding the maximum number of tokens") ||
            text.contains("maximum number of tokens allowed") ||
            (text.contains("status code: 3") && text.contains("token")) ||
            text.contains("kv cache")

        val isCancellation = text.contains("cancelled") ||
            text.contains("canceled") ||
            text.contains("stopped by user") ||
            text.contains("generation was interrupted") ||
            text.contains("interrupted; retry available") ||
            text == com.shounak.localmeshai.data.SessionCodec.INTERRUPTED_ERROR_MESSAGE.lowercase(Locale.US)

        val isMemoryPreflightBlock = text.contains("not enough free ram to load bonsai")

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

        return isContextLimit || isCancellation || isMemoryPreflightBlock || isMissingModel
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
            lower.contains("unknown model architecture") ||
                lower.contains("unsupported gguf architecture") ||
                lower.contains("unsupported gguf version") ||
                lower.contains("incompatible gguf tensor shape") ||
                lower.contains("missing required gguf tensor") ||
                lower.contains("missing required gguf metadata") ||
                lower.contains("newer or incompatible gguf layout") ||
                lower.contains("unsupported gguf quantization") ||
                lower.contains("unknown vision projector type") ||
                lower.contains("mismatch between text model") ||
                lower.contains("mismatch between vision and audio mmproj") -> ClassifiedError(
                category = ErrorCategory.RuntimeUnsupported,
                headline = "Unsupported GGUF format",
                message = rawError,
                suggestion = "This GGUF or projector requires a newer Solus / llama.cpp build, a matching mmproj file, or a standard quant (e.g. Q4_K_M / Q8_0)."
            )
            lower.contains("incomplete multi-part gguf") ||
                lower.contains("corrupt or invalid gguf") -> ClassifiedError(
                category = ErrorCategory.InvalidFormat,
                headline = "Invalid or incomplete GGUF",
                message = rawError,
                suggestion = "Verify all shard files are downloaded completely, then re-download or check the file's SHA-256."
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
            // 0b. Runtime transition / model switch conflict (check before generic network timeout)
            lower.contains("failed to transition runtime") ||
                lower.contains("releasing previous owner failed") ||
                lower.contains("could not switch from") ||
                lower.contains("timed out unloading the previous") ||
                lower.contains("mediapipe vision native runtime cannot be safely closed") -> {
                ClassifiedError(
                    category = ErrorCategory.RuntimeUnsupported,
                    headline = "Model Switch Conflict",
                    message = rawError,
                    suggestion = "Wait a few seconds for the previous model to finish unloading cleanly, or restart Solus if a MediaPipe model remains active."
                )
            }

            // 0c. Context window limit (including LiteRT-LM Status Code 3)
            lower.contains("input token ids are too long") ||
                lower.contains("token ids are too long") ||
                lower.contains("exceeding the maximum number of tokens") ||
                lower.contains("maximum number of tokens allowed") ||
                lower.contains("too long for the model") ||
                lower.contains("context capacity exceeded") ||
                (lower.contains("status code: 3") && lower.contains("token")) -> {
                ClassifiedError(
                    category = ErrorCategory.InvalidFormat,
                    headline = "Context Limit Reached",
                    message = "This conversation or attachment is too long for the model's current context window.",
                    suggestion = "Start a new chat, shorten your message, or increase Context Length in model settings."
                )
            }

            // 1. Offline / No internet connection
            lower.contains("no internet connection") ||
                lower.contains("unable to resolve host") ||
                lower.contains("no address associated with hostname") ||
                lower.contains("network is unreachable") ||
                lower.contains("unknownhostexception") ||
                lower.contains("noroutetohostexception") ||
                lower.contains("connectexception") ||
                lower.contains("failed to connect") ||
                lower.contains("connection refused") ||
                lower.contains("eai_nodata") ||
                lower.contains("eai_again") -> {
                ClassifiedError(
                    category = ErrorCategory.NoInternet,
                    headline = "No Internet Connection",
                    message = "Couldn't reach the server. Check your Wi-Fi or mobile data connection.",
                    suggestion = "Verify your internet connection and try again.",
                    isRetryAction = true
                )
            }

            // 2. Timeout / TLS / interrupted network
            lower.contains("sslexception") ||
                lower.contains("sslhandshake") ||
                lower.contains("certpathvalidatorexception") ||
                lower.contains("trust anchor") -> {
                ClassifiedError(
                    category = ErrorCategory.ConnectionTimeout,
                    headline = "Secure Connection Failed",
                    message = "Could not establish a secure HTTPS connection to the server.",
                    suggestion = "Check your device date/time or network proxy and try again.",
                    isRetryAction = true
                )
            }

            lower.contains("timed out") ||
                lower.contains("timeout") ||
                lower.contains("connection reset") ||
                lower.contains("software caused connection abort") ||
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

            // 10. Low Memory Kill / Critically low RAM
            lower.contains("low memory process kill") ||
                lower.contains("reason_low_memory") ||
                lower.contains("critically low") ||
                lower.contains("not enough free ram") ||
                lower.contains("not enough memory") ||
                lower.contains("out of memory") ||
                Regex("\\boom\\b").containsMatchIn(lower) ||
                lower.contains("lmk") -> {
                ClassifiedError(
                    category = ErrorCategory.HardwareIncompatible,
                    headline = "Not Enough Free RAM (Low Memory)",
                    message = rawError,
                    suggestion = "Close background apps, lower Context Length (2048 or 4096), or use a smaller CPU/GGUF (Q4_K_M) model."
                )
            }

            // 11. Native engine crash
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

            // 12. Hardware incompatible / Device safety block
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

            // 13. Fallback general error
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

    /**
     * Returns true when an inline error message in Chat / Image Gen represents a potential
     * Solus defect that warrants offering the "Report Crash to Repo" button. Expected LMK/OOM kills,
     * cancellations, storage limits, network/auth issues, and device compatibility guards return false.
     */
    fun shouldAllowRepoReportForInlineError(rawError: String?): Boolean {
        if (rawError.isNullOrBlank()) return false
        if (isRecoverableInlineError(message = rawError)) return false
        val lower = rawError.lowercase(Locale.US)
        if (lower.contains("low memory") ||
            lower.contains("not enough memory") ||
            lower.contains("out of memory") ||
            lower.contains("outofmemory") ||
            Regex("\\boom\\b").containsMatchIn(lower) ||
            lower.contains("std::bad_alloc") ||
            lower.contains("enospc") ||
            lower.contains("sigkill") ||
            lower.contains("sigterm") ||
            lower.contains("stopped making progress") ||
            lower.contains("timed out") ||
            lower.contains("finished without an answer") ||
            rawError.trim() == com.shounak.localmeshai.ai.ResponseFinalizer.FAILED_NO_ANSWER_MESSAGE
        ) {
            return false
        }
        val classified = classify(rawError) ?: return true
        return classified.category == ErrorCategory.NativeCrash ||
            classified.category == ErrorCategory.General
    }

    /**
     * Converts raw crash/LMK titles and stack/tombstone details into a user-friendly
     * explanation and actionable recovery steps while keeping raw crash logs intact.
     */
    fun explainCrashReport(title: String, details: String): CrashExplanation {
        val combined = "$title\n$details"
        val lower = combined.lowercase(Locale.US)

        val modelName = Regex("""(?im)^Model:\s*([^|\r\n]+)""")
            .find(details)?.groupValues?.getOrNull(1)?.trim()
            ?.takeUnless { it.isBlank() || it.equals("none", ignoreCase = true) }
        val backendName = Regex("""(?im)Backend:\s*([^|\r\n]+)""")
            .find(details)?.groupValues?.getOrNull(1)?.trim()
            ?.takeUnless { it.isBlank() }
        val ctxWindow = Regex("""(?im)Ctx:\s*(\d+)""")
            .find(details)?.groupValues?.getOrNull(1)?.trim()
        val freeRam = Regex("""(?im)^(?:- \*\*Free RAM:\*\*|Free RAM:)\s*([^\r\n]+)""")
            .find(details)?.groupValues?.getOrNull(1)?.trim()
            ?.takeUnless { it.isBlank() }
        val importance = Regex("""importance=(\d+)""")
            .find(details)?.groupValues?.getOrNull(1)?.toIntOrNull()

        val modelClause = buildString {
            if (!modelName.isNullOrBlank()) append(" \"$modelName\"")
            if (!backendName.isNullOrBlank()) append(" on $backendName")
            if (!ctxWindow.isNullOrBlank()) append(" (Ctx $ctxWindow)")
        }

        val isLmk = lower.contains("low memory process kill") ||
            lower.contains("reason_low_memory") ||
            lower.contains("exit reason: low memory") ||
            lower.contains("abort message: low memory") ||
            lower.contains("outofmemoryerror") ||
            lower.contains("out of memory") ||
            lower.contains("std::bad_alloc") ||
            lower.contains("not enough free ram") ||
            Regex("""\(code=3,\s*status=""").containsMatchIn(lower)

        if (isLmk) {
            val isBackgroundKill = importance != null && importance >= 300
            val isNpu = lower.contains("npu") || lower.contains("hexagon") || lower.contains("neuropilot")
            val isTflite = lower.contains(".tflite") || lower.contains("tflitexnnpackdelegate")
            return if (isBackgroundKill) {
                CrashExplanation(
                    headline = "Closed by Android in Background (Low Memory)",
                    summary = "Android's Low Memory Killer closed Solus while it was in the background (importance=$importance) to reclaim RAM for other apps. This is usually OS memory management rather than a code crash.",
                    recommendation = "Lower the Auto-Unload timer in Settings so idle models free RAM sooner, or keep Solus in the foreground while loading or generating.",
                    isMostReportedIssue = true,
                    categoryBadge = "LOW MEMORY",
                    isReportableBug = false
                )
            } else {
                val ramNote = freeRam?.let { " (free RAM reported: $it)" }.orEmpty()
                val rec = when {
                    isTflite ->
                        "Raw .tflite models unpack graph weights into RAM at startup. Import or download the GGUF (Q4_K_M) or .litertlm version instead, or close background apps first."
                    isNpu ->
                        "NPU initialization and large context buffers require extra free RAM. Close background apps, lower Context Length (e.g., 2048 or 4096), or switch the top accelerator pill to CPU or GGUF."
                    else ->
                        "Close other running apps before loading, lower Context Length in model settings, or choose a smaller 1B–2B / Q4_K_M model."
                }
                CrashExplanation(
                    headline = "Out of RAM (Android Low Memory Kill)",
                    summary = "Android terminated Solus because loading or running${modelClause.ifBlank { " the active model" }} exceeded available memory$ramNote.",
                    recommendation = rec,
                    isMostReportedIssue = true,
                    categoryBadge = "LOW MEMORY",
                    isReportableBug = false
                )
            }
        }

        val isBackgroundAnr = lower.contains("bg anr:") || lower.contains("] bg anr")
        val isExpectedOsOrUserStop = lower.contains("reason_user_requested") ||
            lower.contains("reason_user_stopped") ||
            lower.contains("reason_excessive_resource_usage") ||
            lower.contains("excessive resource usage") ||
            Regex("""reason_signaled.*status=(?:9|15)\b""").containsMatchIn(lower) ||
            Regex("""termSignal\s*=\s*(?:9|15)\b|\bSIGKILL\b|\bSIGTERM\b""").containsMatchIn(lower) ||
            lower.contains("cancellationexception") ||
            lower.contains("stopped by user") ||
            lower.contains("generation was interrupted") ||
            isBackgroundAnr ||
            (importance != null && importance >= CrashReportManager.BACKGROUND_IMPORTANCE_THRESHOLD)
        if (isExpectedOsOrUserStop) {
            return CrashExplanation(
                headline = if (isBackgroundAnr || (importance != null && importance >= CrashReportManager.BACKGROUND_IMPORTANCE_THRESHOLD)) {
                    "Closed by Android in Background"
                } else {
                    "Session Stopped by System or User"
                },
                summary = "Solus was stopped by Android process management or an active cancellation rather than an unexpected code defect.",
                recommendation = "Reopen the session or retry if needed. Background stops are normal Android resource management.",
                categoryBadge = "SYSTEM EXIT",
                isReportableBug = false
            )
        }

        val isContextLimit = lower.contains("contextcapacityexception") ||
            lower.contains("exceeds context") ||
            lower.contains("input token ids are too long") ||
            lower.contains("token ids are too long") ||
            lower.contains("exceeding the maximum number of tokens") ||
            lower.contains("maximum number of tokens allowed") ||
            lower.contains("too long for the model") ||
            (lower.contains("status code: 3") && lower.contains("token"))
        if (isContextLimit) {
            return CrashExplanation(
                headline = "Context Limit Reached",
                summary = "The conversation and attached images/audio exceeded the model's active context window${modelClause}.",
                recommendation = "Start a new chat, shorten your message, send fewer attachments at once, or raise Context Length in model settings.",
                categoryBadge = "CONTEXT LIMIT",
                isReportableBug = false
            )
        }

        val isStorageOrMissingModel = lower.contains("enospc") ||
            lower.contains("no space left on device") ||
            lower.contains("insufficient storage") ||
            lower.contains("disk full") ||
            lower.contains("filenotfoundexception") ||
            lower.contains("model file not found") ||
            lower.contains("no accessible file found")
        if (isStorageOrMissingModel) {
            return CrashExplanation(
                headline = "Device Storage or Model File Limit",
                summary = "The operation stopped due to limited device storage or a missing model file${modelClause}.",
                recommendation = "Free internal storage or verify the model files are downloaded intact before retrying.",
                categoryBadge = "ENVIRONMENT",
                isReportableBug = false
            )
        }

        val isUnsupportedOrInvalidGguf = lower.contains("unknown model architecture") ||
            lower.contains("unsupported gguf architecture") ||
            lower.contains("unsupported gguf version") ||
            lower.contains("incompatible gguf tensor shape") ||
            lower.contains("missing required gguf tensor") ||
            lower.contains("missing required gguf metadata") ||
            lower.contains("newer or incompatible gguf layout") ||
            lower.contains("unsupported gguf quantization") ||
            lower.contains("unknown vision projector type") ||
            lower.contains("mismatch between text model") ||
            lower.contains("mismatch between vision and audio mmproj") ||
            lower.contains("incomplete multi-part gguf") ||
            lower.contains("corrupt or invalid gguf")
        if (isUnsupportedOrInvalidGguf) {
            val isCorruptOrIncomplete = lower.contains("incomplete multi-part gguf") ||
                lower.contains("corrupt or invalid gguf")
            return CrashExplanation(
                headline = if (isCorruptOrIncomplete) "Invalid or Incomplete GGUF" else "Unsupported GGUF Format",
                summary = if (isCorruptOrIncomplete) {
                    "The model file${modelClause} is truncated, corrupted, or missing one or more shard files."
                } else {
                    "This GGUF model${modelClause} uses an architecture, tensor layout, or quantization not supported by this Solus build."
                },
                recommendation = if (isCorruptOrIncomplete) {
                    "Verify all shard files are downloaded completely, then re-download or check the file's SHA-256."
                } else {
                    "Try a standard Q4_K_M / Q8_0 GGUF export or update Solus to a newer llama.cpp runtime."
                },
                categoryBadge = if (isCorruptOrIncomplete) "INVALID FORMAT" else "UNSUPPORTED FORMAT",
                isReportableBug = false
            )
        }

        val isRuntimeSwitch = lower.contains("failed to transition runtime") ||
            lower.contains("releasing previous owner failed") ||
            lower.contains("could not switch from") ||
            lower.contains("timed out unloading the previous") ||
            lower.contains("mediapipe vision native runtime cannot be safely closed")
        if (isRuntimeSwitch) {
            return CrashExplanation(
                headline = "Model Switch Conflict",
                summary = "Solus tried to activate a new model before the previous engine finished unloading cleanly${modelClause}.",
                recommendation = "Wait a few seconds when switching between Chat, Vision, and Benchmark, or close and reopen Solus if a previous MediaPipe session stays active.",
                categoryBadge = "RUNTIME SWITCH",
                isReportableBug = false
            )
        }

        val isAnr = lower.contains("app not responding") ||
            lower.contains("reason_anr") ||
            lower.contains("input dispatching timed") ||
            Regex("""\(code=6,\s*status=""").containsMatchIn(lower)
        if (isAnr) {
            val isGpuWarmupAnr = lower.contains("litert_gpu_init") ||
                lower.contains("liblitertclglaccelerator") ||
                lower.contains("litert-lm gpu")
            return if (isGpuWarmupAnr) {
                CrashExplanation(
                    headline = "GPU Shader Warm-Up Timeout (ANR)",
                    summary = "First-time LiteRT-LM OpenCL/GPU shader compilation${modelClause} briefly stalled Android UI input.",
                    recommendation = "Keep Solus in the foreground for a few seconds during first-time GPU warm-up, or switch the compute backend pill to CPU or NPU.",
                    isMostReportedIssue = true,
                    categoryBadge = "ANR",
                    isReportableBug = false
                )
            } else {
                CrashExplanation(
                    headline = "App Unresponsive (ANR)",
                    summary = "Solus became busy on the main thread longer than Android allows and was stopped by the system.",
                    recommendation = "Avoid starting multiple heavy model operations at once and send this report if it happens repeatedly.",
                    categoryBadge = "ANR",
                    isReportableBug = true
                )
            }
        }

        val isNativeCrash = lower.contains("sigsegv") ||
            lower.contains("sigabrt") ||
            lower.contains("native crash") ||
            lower.contains("crashed during native initialization") ||
            lower.contains("reason_crash_native") ||
            lower.contains("tflitexnnpackdelegate")
        if (isNativeCrash) {
            val lib = Regex("""(?im)^Crashing Library:\s*([^\r\n]+)""")
                .find(details)?.groupValues?.getOrNull(1)?.trim()
                ?.takeUnless { it.isBlank() }
            val libClause = lib?.let { " inside $it" }.orEmpty()
            return CrashExplanation(
                headline = "Native AI Engine Stopped",
                summary = "The native inference library crashed$libClause while running${modelClause.ifBlank { " the model" }}.",
                recommendation = "Try switching the compute backend (CPU / Vulkan GPU) from the top accelerator selector, lower Context Length, or use a GGUF (Q4_K_M) build. Please send this log so we can guard this device/model pair.",
                categoryBadge = "NATIVE ENGINE",
                isReportableBug = true
            )
        }

        val exceptionLine = details.lineSequence()
            .firstOrNull { line ->
                val t = line.trim()
                t.contains("Exception:") || t.contains("Error:")
            }?.trim()?.take(180)
        return CrashExplanation(
            headline = "Unexpected App Error",
            summary = exceptionLine ?: title.ifBlank { "An unexpected runtime error stopped Solus." },
            recommendation = "Use 'Send to Repo' or 'Save / Share Full Crash Log (.txt)' below to report this bug with full diagnostics.",
            categoryBadge = "APP ERROR",
            isReportableBug = true
        )
    }
}
