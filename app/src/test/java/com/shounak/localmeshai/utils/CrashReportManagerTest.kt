package com.shounak.localmeshai.utils

import com.shounak.localmeshai.BuildConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.net.URLDecoder
import java.net.URLEncoder

class CrashReportManagerTest {

    @Test
    fun crashReportDataClassFormatsCorrectly() {
        val now = 1727170000000L
        val report = CrashReport(
            timestamp = now,
            title = "NullPointerException: Attempt to invoke virtual method",
            details = "### Solus Crash Report\n- **Device:** Google Pixel 8\n```\njava.lang.NullPointerException\n```",
            isNativeCrash = false
        )

        assertEquals("NullPointerException: Attempt to invoke virtual method", report.title)
        assertFalse(report.isNativeCrash)
        assertNotNull(report.formattedDate)
        assertTrue(report.formattedDate.isNotBlank())
    }

    @Test
    fun nativeCrashReportFlagWorks() {
        val report = CrashReport(
            timestamp = System.currentTimeMillis(),
            title = "Native Engine Crash: qwen25",
            details = "Native initialization crash detected by InitCrashGuard.",
            isNativeCrash = true
        )

        assertTrue(report.isNativeCrash)
    }

    @Test
    fun gitHubIssuesUrlTargetOwner() {
        assertEquals("ShounakPatra", CrashReportManager.GITHUB_REPO_OWNER)
        assertEquals("Solus", CrashReportManager.GITHUB_REPO_NAME)
        assertEquals(
            "https://github.com/ShounakPatra/Solus/issues/new",
            CrashReportManager.GITHUB_ISSUES_URL
        )
    }

    @Test
    fun logSanitizationRedactsTokensPathsAndIpsWhileKeepingSoBasename() {
        val rawLog = "Loaded model with token: hf_1234567890abcdefghijklmnopqrstuvwxyz and api_key=AIzaSyA1234567890abcdefghijklmnopqrstuv " +
            "Authorization: Bearer secret_bearer_token_1234567890 from /storage/emulated/0/Download/private_doc.pdf " +
            "via 192.168.1.42 in /data/app/~~xyz==/com.shounak.localmeshai-abc==/lib/arm64/libsolus_llama.so"
        val sanitized = CrashReportManager.sanitizeLog(rawLog)

        assertFalse(sanitized.contains("hf_1234567890abcdefghijklmnopqrstuvwxyz"))
        assertTrue(sanitized.contains("hf_***REDACTED***"))

        assertFalse(sanitized.contains("AIzaSyA1234567890abcdefghijklmnopqrstuv"))
        assertTrue(sanitized.contains("AIza***REDACTED***"))

        assertFalse(sanitized.contains("secret_bearer_token_1234567890"))
        assertTrue(sanitized.contains("Bearer ***REDACTED***"))

        assertFalse(sanitized.contains("/storage/emulated/0/Download/private_doc.pdf"))
        assertTrue(sanitized.contains("[REDACTED_PATH]"))

        assertFalse(sanitized.contains("192.168.1.42"))
        assertTrue(sanitized.contains("***.***.***.***"))

        assertFalse(sanitized.contains("/data/app/"))
        assertTrue(sanitized.contains("libsolus_llama.so"))
    }

    @Test
    fun nativeTombstoneParserExtractsSignalAbortLibAndSanitizedTopFrames() {
        val sampleTombstone = """
            *** *** *** *** *** *** *** *** *** *** *** *** *** *** *** ***
            Build fingerprint: 'google/shiba/shiba:15/AP3A/12345:user/release-keys'
            ABI: 'arm64'
            pid: 18422, tid: 18490, name: DefaultDispatch  >>> com.shounak.localmeshai <<<
            signal 11 (SIGSEGV), code 1 (SEGV_MAPERR), fault addr 0x0000000000000018
            Abort message: 'vkQueueSubmit failed for /storage/emulated/0/Documents/secret_notes.pdf on 10.0.0.5'
            backtrace:
                  #00 pc 00000000000841a0  /apex/com.android.runtime/lib64/bionic/libc.so (abort+164) (BuildId: 1234)
                  #01 pc 0000000000219bc4  /data/app/~~abc==/com.shounak.localmeshai-xyz==/lib/arm64/libsolus_llama.so (ggml_vk_graph_compute+412) (BuildId: deadbeef)
                  #02 pc 0000000000218110  /data/app/~~abc==/com.shounak.localmeshai-xyz==/lib/arm64/libsolus_llama.so (llama_decode_internal+108)
                  #03 pc 0000000000104a08  /data/app/~~abc==/com.shounak.localmeshai-xyz==/lib/arm64/libsolus_llama.so (Java_com_shounak_localmeshai_ai_LlamaCppEngine_nativeGenerateMultimodalStream+840)
                  #04 pc 0000000000004110  /data/app/~~abc==/com.shounak.localmeshai-xyz==/oat/arm64/base.odex (offset 0x1000)
                  #05 pc 0000000000004220  /data/app/~~abc==/com.shounak.localmeshai-xyz==/lib/arm64/libsolus_llama.so (frame5+12)
                  #06 pc 0000000000004330  /data/app/~~abc==/com.shounak.localmeshai-xyz==/lib/arm64/libsolus_llama.so (frame6+16)
                  #07 pc 0000000000004440  /data/app/~~abc==/com.shounak.localmeshai-xyz==/lib/arm64/libsolus_llama.so (frame7+20)
                  #08 pc 0000000000004550  /data/app/~~abc==/com.shounak.localmeshai-xyz==/lib/arm64/libsolus_llama.so (frame8+24)
                  #09 pc 0000000000004660  /data/app/~~abc==/com.shounak.localmeshai-xyz==/lib/arm64/libsolus_llama.so (frame9+28)
                  #10 pc 0000000000004770  /data/app/~~abc==/com.shounak.localmeshai-xyz==/lib/arm64/libsolus_llama.so (frame10+32)
                  #11 pc 0000000000004880  /data/app/~~abc==/com.shounak.localmeshai-xyz==/lib/arm64/libsolus_llama.so (frame11+36)
                  #12 pc 0000000000004990  /data/app/~~abc==/com.shounak.localmeshai-xyz==/lib/arm64/libsolus_llama.so (frame12+40)
        """.trimIndent()

        val summary = NativeTombstoneParser.parseText(sampleTombstone)
        assertEquals("SIGSEGV (SEGV_MAPERR)", summary.signal)
        assertEquals("libsolus_llama.so", summary.crashingLibrary)
        assertTrue(summary.abortMessage.contains("vkQueueSubmit failed"))
        assertFalse(summary.abortMessage.contains("/storage/emulated/0"))
        assertFalse(summary.abortMessage.contains("10.0.0.5"))
        assertEquals(12, summary.frames.size)
        assertTrue(summary.frames[1].contains("libsolus_llama.so"))
        assertFalse(summary.frames.any { it.contains("/data/app/") || it.contains("/apex/") })

        // Verify 64 KB bounded stream reading
        val oversized = (sampleTombstone + "\n" + "x".repeat(90_000)).toByteArray(Charsets.UTF_8)
        val bounded = NativeTombstoneParser.readBoundedBytes(ByteArrayInputStream(oversized))
        assertEquals(NativeTombstoneParser.MAX_TRACE_BYTES, bounded.size)
    }

    @Test
    fun gitHubIssueBuilderEnforcesUrlBudgetAndPreservesAllEssentialDiagnosticsWith50KbTrace() {
        val hugeFrames = (0 until 700).map { idx ->
            "at com.shounak.localmeshai.ai.NativeEngine.step$idx(NativeEngine.kt:${100 + idx}) // " + "A".repeat(60)
        }
        assertTrue(hugeFrames.joinToString("\n").length > 50_000)

        val payload = CompactCrashPayload(
            appInfo = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}), NATIVE_BUILD_ID=${BuildConfig.NATIVE_BUILD_ID}",
            deviceInfo = "Google Pixel 8 | Android 15 (API 35) | SoC: Google Tensor G3 | RAM: 5.2 / 7.5 GiB",
            contextInfo = "Action: gguf_vulkan_prefill | Model: Qwen2.5-3B-Instruct (GGUF) | Backend: Vulkan GPU | Ctx: 2048",
            crashCause = "SIGSEGV (SEGV_MAPERR) in `libsolus_llama.so` — Abort message: vkQueueSubmit failed",
            stackFrames = hugeFrames
        )

        val compactBody = CompactCrashIssueBuilder.buildCompactBody(payload)
        val encodedBody = URLEncoder.encode(compactBody, "UTF-8")
        val issueUrl = CompactCrashIssueBuilder.buildIssueUrl(
            repoOwner = CrashReportManager.GITHUB_REPO_OWNER,
            repoName = CrashReportManager.GITHUB_REPO_NAME,
            title = "Unexpected App Crash: SIGSEGV in libsolus_llama.so",
            compactBody = compactBody
        )

        assertTrue("Raw body (${compactBody.length}) must be <= 1400", compactBody.length <= CompactCrashIssueBuilder.MAX_RAW_BODY_CHARS)
        assertTrue("Encoded body (${encodedBody.length}) must be <= 2400", encodedBody.length <= CompactCrashIssueBuilder.MAX_ENCODED_BODY_CHARS)

        val decodedBody = URLDecoder.decode(issueUrl.substringAfter("body="), "UTF-8")
        assertTrue(decodedBody.contains(BuildConfig.VERSION_NAME))
        assertTrue(decodedBody.contains(BuildConfig.NATIVE_BUILD_ID))
        assertTrue(decodedBody.contains("Google Pixel 8"))
        assertTrue(decodedBody.contains("Google Tensor G3"))
        assertTrue(decodedBody.contains("Qwen2.5-3B-Instruct (GGUF)"))
        assertTrue(decodedBody.contains("Vulkan GPU"))
        assertTrue(decodedBody.contains("gguf_vulkan_prefill"))
        assertTrue(decodedBody.contains("SIGSEGV (SEGV_MAPERR)"))
        assertTrue(decodedBody.contains("libsolus_llama.so"))
        assertTrue(decodedBody.contains("### Top Stack Frames"))
        assertTrue(decodedBody.contains("NativeEngine.step0"))
        println("SAMPLE_DECODED_GITHUB_BODY_START\n$decodedBody\nSAMPLE_DECODED_GITHUB_BODY_END")
    }

    @Test
    fun crashDialogSuppressionCoversForegroundVisibleServiceAndCachedImportanceLevels() {
        val lmk = android.app.ApplicationExitInfo.REASON_LOW_MEMORY
        val nativeCrash = android.app.ApplicationExitInfo.REASON_CRASH_NATIVE

        // Foreground (100) and visible (200) must still surface the crash dialog
        assertFalse(CrashReportManager.shouldSuppressCrashPromptForExit(lmk, 100))
        assertFalse(CrashReportManager.shouldSuppressCrashPromptForExit(lmk, 200))
        assertFalse(CrashReportManager.shouldSuppressCrashPromptForExit(nativeCrash, 100))
        assertFalse(CrashReportManager.shouldSuppressCrashPromptForExit(nativeCrash, 200))

        // Service (300) and cached (400, e.g. Issue #85) must suppress the crash dialog
        assertTrue(CrashReportManager.shouldSuppressCrashPromptForExit(lmk, 300))
        assertTrue(CrashReportManager.shouldSuppressCrashPromptForExit(lmk, 400))
        assertTrue(CrashReportManager.shouldSuppressCrashPromptForExit(nativeCrash, 300))
        assertTrue(CrashReportManager.shouldSuppressCrashPromptForExit(nativeCrash, 400))

        // Report details check cleans up any legacy saved background kill prompt
        assertFalse(CrashReportManager.isBackgroundExitReport("Process: com.shounak.localmeshai (importance=100)"))
        assertFalse(CrashReportManager.isBackgroundExitReport("Process: com.shounak.localmeshai (importance=200)"))
        assertTrue(CrashReportManager.isBackgroundExitReport("Process: com.shounak.localmeshai (importance=300)"))
        assertTrue(CrashReportManager.isBackgroundExitReport("Process: com.shounak.localmeshai (importance=400)"))

        // Background ANR (Issue #92) is suppressed by importance or explicit bg anr description
        val anr = android.app.ApplicationExitInfo.REASON_ANR
        assertFalse(CrashReportManager.shouldSuppressCrashPromptForExit(anr, 100, "Input dispatching timed out"))
        assertTrue(CrashReportManager.shouldSuppressCrashPromptForExit(anr, 400, "bg anr: Input dispatching timed out"))
        assertTrue(CrashReportManager.shouldSuppressCrashPromptForExit(anr, 100, "[INPUT DISPATCHING TIMEOUT ANR] bg anr: timed out"))
        assertTrue(CrashReportManager.isBackgroundExitReport("Description: [INPUT DISPATCHING TIMEOUT ANR] bg anr: Input dispatching timed out"))
    }
}
