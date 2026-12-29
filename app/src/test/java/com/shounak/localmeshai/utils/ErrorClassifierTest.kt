package com.shounak.localmeshai.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ErrorClassifierTest {

    @Test
    fun nullOrBlankReturnsNull() {
        assertNull(ErrorClassifier.classify(null))
        assertNull(ErrorClassifier.classify(""))
        assertNull(ErrorClassifier.classify("   "))
    }

    @Test
    fun classifiesOfflineErrors() {
        val result = ErrorClassifier.classify("No internet connection. Please connect to Wi-Fi or mobile data.")
        assertNotNull(result)
        assertEquals(ErrorCategory.NoInternet, result?.category)
        assertTrue(result?.isRetryAction == true)

        val dnsResult = ErrorClassifier.classify("java.net.UnknownHostException: Unable to resolve host \"huggingface.co\"")
        assertNotNull(dnsResult)
        assertEquals(ErrorCategory.NoInternet, dnsResult?.category)
    }

    @Test
    fun classifiesTimeoutErrors() {
        val result = ErrorClassifier.classify("Connection timed out while downloading. Tap Resume to continue.")
        assertNotNull(result)
        assertEquals(ErrorCategory.ConnectionTimeout, result?.category)
        assertTrue(result?.isRetryAction == true)
    }

    @Test
    fun classifiesAuthAndTokenErrors() {
        val result = ErrorClassifier.classify("Hugging Face denied access. Open Settings (⚙️) → Hugging Face Access Token to enter your read token.")
        assertNotNull(result)
        assertEquals(ErrorCategory.AuthRequired, result?.category)
        assertTrue(result?.isOpenSettingsAction == true)

        val forbiddenResult = ErrorClassifier.classify("Server denied the model download (HTTP 403).")
        assertNotNull(forbiddenResult)
        assertEquals(ErrorCategory.AuthRequired, forbiddenResult?.category)
    }

    @Test
    fun classifiesNotFoundErrors() {
        val result = ErrorClassifier.classify("Model file was not found at the configured URL (HTTP 404).")
        assertNotNull(result)
        assertEquals(ErrorCategory.NotFound, result?.category)
    }

    @Test
    fun classifiesRateLimitErrors() {
        val result = ErrorClassifier.classify("Download rate limit exceeded (HTTP 429). Please wait before trying again.")
        assertNotNull(result)
        assertEquals(ErrorCategory.RateLimited, result?.category)
    }

    @Test
    fun classifiesServerErrors() {
        val result = ErrorClassifier.classify("Remote model host server error (HTTP 503). Please try again later.")
        assertNotNull(result)
        assertEquals(ErrorCategory.ServerError, result?.category)
    }

    @Test
    fun classifiesLowStorageErrors() {
        val result = ErrorClassifier.classify("ZIP archive uncompressed size exceeds maximum safety limit (16 GB).")
        assertNotNull(result)
        assertEquals(ErrorCategory.StorageFull, result?.category)

        val diskResult = ErrorClassifier.classify("write failed: ENOSPC (No space left on device)")
        assertNotNull(diskResult)
        assertEquals(ErrorCategory.StorageFull, diskResult?.category)
    }

    @Test
    fun classifiesChecksumFailure() {
        val result = ErrorClassifier.classify("SHA-256 checksum verification failed. Expected: abc, Actual: xyz")
        assertNotNull(result)
        assertEquals(ErrorCategory.ChecksumCorrupted, result?.category)
        assertTrue(result?.isRetryAction == true)
    }

    @Test
    fun classifiesInvalidFormatErrors() {
        val result = ErrorClassifier.classify("Model host returned a web page instead of a model file.")
        assertNotNull(result)
        assertEquals(ErrorCategory.InvalidFormat, result?.category)
    }

    @Test
    fun classifiesNativeCrashErrors() {
        val result = ErrorClassifier.classify("The model \"qwen25\" crashed during native initialization. It has been blocked on Snapdragon 8 Gen 3.")
        assertNotNull(result)
        assertEquals(ErrorCategory.NativeCrash, result?.category)
        assertTrue(result?.isSendCrashReportAction == true)
    }

    @Test
    fun classifiesHardwareIncompatibleErrors() {
        val result = ErrorClassifier.classify("Blocked on MediaTek Dimensity 9300. Use a MediaPipe model instead.")
        assertNotNull(result)
        assertEquals(ErrorCategory.HardwareIncompatible, result?.category)
    }

    @Test
    fun classifiesGeneralFallbackErrors() {
        val result = ErrorClassifier.classify("Unexpected random error occurred in worker")
        assertNotNull(result)
        assertEquals(ErrorCategory.General, result?.category)
    }

    @Test
    fun classifiesRuntimeSwitchConflictBeforeTimeout() {
        val result = ErrorClassifier.classify("Timed out unloading the previous Vision model before switching to Chat.")
        assertNotNull(result)
        assertEquals(ErrorCategory.RuntimeUnsupported, result?.category)
        assertEquals("Model Switch Conflict", result?.headline)
    }

    @Test
    fun explainsForegroundAndBackgroundLmkCleanly() {
        val fg = ErrorClassifier.explainCrashReport(
            title = "Unexpected App Crash: Low Memory Process Kill (LMK)",
            details = """
                Exit Reason: Low Memory Process Kill (LMK) (code=3, status=0)
                Process: com.shounak.localmeshai (importance=100)
                Model: Qwen 2.5 Coder 3B (LiteRT) | Backend: Hexagon NPU | Ctx: 4096
                - **Free RAM:** 2.8 GB free of 11.1 GB total
            """.trimIndent()
        )
        assertTrue(fg.isMostReportedIssue)
        assertFalse(fg.isReportableBug)
        assertEquals("Out of RAM (Android Low Memory Kill)", fg.headline)
        assertTrue(fg.recommendation.contains("Context Length", ignoreCase = true))

        val bg = ErrorClassifier.explainCrashReport(
            title = "Unexpected App Crash: Low Memory Process Kill (LMK)",
            details = """
                Exit Reason: Low Memory Process Kill (LMK) (code=3, status=0)
                Process: com.shounak.localmeshai (importance=400)
            """.trimIndent()
        )
        assertTrue(bg.isMostReportedIssue)
        assertFalse(bg.isReportableBug)
        assertEquals("Closed by Android in Background (Low Memory)", bg.headline)
        assertTrue(bg.recommendation.contains("Auto-Unload", ignoreCase = true))
    }

    @Test
    fun disablesRepoReportForNormalCrashesAndAllowsGenuineBugs() {
        val oom = ErrorClassifier.explainCrashReport(
            title = "OutOfMemoryError: Failed to allocate a 268435468 byte allocation",
            details = "java.lang.OutOfMemoryError: pthread_create (1040KB stack) failed"
        )
        assertFalse(oom.isReportableBug)

        val userStop = ErrorClassifier.explainCrashReport(
            title = "Unexpected Exit",
            details = "Exit Reason: REASON_EXCESSIVE_RESOURCE_USAGE (code=9, status=0)"
        )
        assertFalse(userStop.isReportableBug)

        val storageFull = ErrorClassifier.explainCrashReport(
            title = "Model Runtime Crash",
            details = "ErrnoException: write failed: ENOSPC (No space left on device)"
        )
        assertFalse(storageFull.isReportableBug)

        val switchConflict = ErrorClassifier.explainCrashReport(
            title = "Runtime Error",
            details = "MediaPipe Vision native runtime cannot be safely closed while active"
        )
        assertFalse(switchConflict.isReportableBug)

        val nativeSegv = ErrorClassifier.explainCrashReport(
            title = "Unexpected App Crash: SIGSEGV in libllama.so",
            details = """
                Exit Reason: Native Crash (SIGSEGV/SIGABRT) (code=5, status=11)
                Crashing Library: libllama.so
                Signal: SIGSEGV
                Process: com.shounak.localmeshai (importance=100)
            """.trimIndent()
        )
        assertTrue(nativeSegv.isReportableBug)

        val jvmNpe = ErrorClassifier.explainCrashReport(
            title = "NullPointerException: Attempt to invoke virtual method",
            details = "java.lang.NullPointerException at com.shounak.localmeshai.ui.MainViewModel"
        )
        assertTrue(jvmNpe.isReportableBug)

        assertFalse(ErrorClassifier.shouldAllowRepoReportForInlineError("Out of memory allocating tensor"))
        assertFalse(ErrorClassifier.shouldAllowRepoReportForInlineError("Low Memory Process Kill (LMK)"))
        assertFalse(ErrorClassifier.shouldAllowRepoReportForInlineError("ENOSPC: No space left on device"))
        assertFalse(ErrorClassifier.shouldAllowRepoReportForInlineError("Generation was interrupted; retry available."))
        assertFalse(ErrorClassifier.shouldAllowRepoReportForInlineError(com.shounak.localmeshai.ai.ResponseFinalizer.FAILED_NO_ANSWER_MESSAGE))
        assertFalse(ErrorClassifier.shouldAllowRepoReportForInlineError(com.shounak.localmeshai.ai.PromptTimeoutException().message))
        assertTrue(ErrorClassifier.shouldAllowRepoReportForInlineError("OrtException: Invalid graph node shape mismatch"))
    }

    @Test
    fun anrDuringLiteRtGpuWarmupIsNotMisclassifiedAsNativeCrash() {
        val bgAnr = ErrorClassifier.explainCrashReport(
            title = "App Not Responding (ANR) during litert_gpu_init",
            details = """
                Exit Reason: App Not Responding (ANR) (code=6, status=0)
                Description: [INPUT DISPATCHING TIMEOUT ANR] bg anr: Input dispatching timed out
                Process: com.shounak.localmeshai (importance=400)
            """.trimIndent()
        )
        assertFalse(bgAnr.isReportableBug)
        assertEquals("SYSTEM EXIT", bgAnr.categoryBadge)

        val fgGpuAnr = ErrorClassifier.explainCrashReport(
            title = "App Not Responding (ANR) during litert_gpu_init",
            details = """
                Exit Reason: App Not Responding (ANR) (code=6, status=0)
                Action: litert_gpu_init
                Model: Gemma 4 E4B IT (LiteRT) | Backend: LiteRT-LM GPU | Ctx: 4096
                Process: com.shounak.localmeshai (importance=100)
            """.trimIndent()
        )
        assertEquals("ANR", fgGpuAnr.categoryBadge)
        assertFalse(fgGpuAnr.isReportableBug)
        assertTrue(fgGpuAnr.headline.contains("GPU", ignoreCase = true))
        assertTrue(fgGpuAnr.recommendation.contains("CPU", ignoreCase = true))
    }

    @Test
    fun classifiesLiteRtTokenOverflowAsRecoverableContextLimit() {
        val raw = "Status Code: 3. Message: Input token ids are too long. Exceeding the maximum number of tokens allowed: 4874 >= 4096"
        assertTrue(ErrorClassifier.isRecoverableInlineError(null, raw))
        val explanation = ErrorClassifier.explainCrashReport(
            title = "Vision Model Inference Error",
            details = "Model: Gemma 4 E2B IT (LiteRT) | Backend: LiteRT-LM CPU | Ctx: 4096\n$raw"
        )
        assertEquals("CONTEXT LIMIT", explanation.categoryBadge)
        assertFalse(explanation.isReportableBug)
    }

    @Test
    fun classifiesGgufFormatAndCorruptionErrors() {
        val arch = ErrorClassifier.classify("GGUF initialization failed [UnsupportedTemplate:-3]: unknown model architecture: 'lfm3' — this model requires a newer Solus / llama.cpp build.")
        assertEquals(ErrorCategory.RuntimeUnsupported, arch!!.category)

        val missing = ErrorClassifier.classify("GGUF initialization failed [UnsupportedTemplate:-3]: Missing required GGUF tensor (error loading model tensors: tensor 'blk.0.ssm_beta.weight' not found) — this model uses a newer or incompatible GGUF layout.")
        assertEquals(ErrorCategory.RuntimeUnsupported, missing!!.category)

        val split = ErrorClassifier.classify("Incomplete multi-part GGUF: shard 2/2 missing (model-00002-of-00002.gguf).")
        assertEquals(ErrorCategory.InvalidFormat, split!!.category)

        val corrupt = ErrorClassifier.classify("Corrupt or invalid GGUF file: 'bad.gguf' does not start with a valid GGUF header.")
        assertEquals(ErrorCategory.InvalidFormat, corrupt!!.category)

        val archExplain = ErrorClassifier.explainCrashReport(
            "Model Load Error",
            "GGUF initialization failed [UnsupportedTemplate:-3]: unknown model architecture: 'lfm3' — this model requires a newer Solus / llama.cpp build."
        )
        assertEquals("UNSUPPORTED FORMAT", archExplain.categoryBadge)
        assertFalse(archExplain.isReportableBug)

        val corruptExplain = ErrorClassifier.explainCrashReport(
            "Model Load Error",
            "Incomplete multi-part GGUF: shard 2/2 missing (model-00002-of-00002.gguf)."
        )
        assertEquals("INVALID FORMAT", corruptExplain.categoryBadge)
        assertFalse(corruptExplain.isReportableBug)
    }
}
