package com.shounak.localmeshai.utils

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.util.Log
import android.widget.Toast
import androidx.core.content.FileProvider
import com.shounak.localmeshai.BuildConfig
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.io.PrintWriter
import java.io.StringWriter
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class CrashReport(
    val timestamp: Long,
    val title: String,
    val details: String,
    val isNativeCrash: Boolean = false,
    val filePath: String = ""
) {
    val formattedDate: String
        get() = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(timestamp))
}

object CrashReportManager {
    private const val TAG = "CrashReportManager"
    const val GITHUB_REPO_OWNER = "ShounakPatra"
    const val GITHUB_REPO_NAME = "Solus"
    const val GITHUB_ISSUES_URL = "https://github.com/$GITHUB_REPO_OWNER/$GITHUB_REPO_NAME/issues/new"
    private const val MAX_SAVED_REPORTS = 15

    private var defaultHandler: Thread.UncaughtExceptionHandler? = null
    private var isInstalled = false

    fun install(context: Context) {
        if (isInstalled) return
        val appContext = context.applicationContext
        defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                recordJvmCrash(appContext, thread, throwable)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to record uncaught exception", e)
            } finally {
                defaultHandler?.uncaughtException(thread, throwable)
            }
        }
        isInstalled = true
    }

    /**
     * Captures system & app logcat lines around the crash while redacting any sensitive tokens.
     */
    fun captureCrashDebugLogs(maxLines: Int = 350, waitTimeoutMs: Long = 2_000L): String {
        return try {
            val pid = android.os.Process.myPid()
            val process = Runtime.getRuntime().exec(
                arrayOf("logcat", "-d", "-v", "time", "-t", maxLines.toString())
            )
            val lines = mutableListOf<String>()
            try {
                val readerThread = Thread({
                    try {
                        BufferedReader(InputStreamReader(process.inputStream)).useLines { seq ->
                            seq.take(maxLines).forEach { line ->
                                synchronized(lines) { lines.add(line) }
                            }
                        }
                    } catch (_: Throwable) {}
                }, "solus-logcat-reader").apply { isDaemon = true; start() }
                val finished = process.waitFor(waitTimeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS)
                if (!finished) {
                    process.destroyForcibly()
                }
                try { readerThread.join(250L) } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                }
            } finally {
                try { process.errorStream.close() } catch (_: Throwable) {}
                try { process.outputStream.close() } catch (_: Throwable) {}
                try { process.inputStream.close() } catch (_: Throwable) {}
                try { process.destroy() } catch (_: Throwable) {}
            }

            if (lines.isEmpty()) {
                return "No system logcat entries captured for process $pid."
            }

            val rawLog = lines.joinToString("\n")
            sanitizeLog(rawLog)
        } catch (e: Exception) {
            "Unable to capture logcat debug log: ${e.message}"
        }
    }

    /**
     * Sanitizes sensitive tokens, API keys, personal paths, and IP addresses before saving or sharing.
     */
    fun sanitizeLog(raw: String): String {
        return CrashLogSanitizer.sanitize(raw)
    }

    /**
     * Builds the complete crash debug report with device specifications, stack traces, and system logcat.
     */
    fun buildCompleteCrashReportString(
        context: Context,
        title: String,
        stackTrace: String,
        modelInfo: String? = null,
        extraContext: String? = null,
        isNative: Boolean = false,
        includeLogcat: Boolean = true,
        breadcrumb: NativeBreadcrumb? = null
    ): String {
        val dateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss z", Locale.US).format(Date())
        val deviceSpecs = CrashLogSanitizer.sanitize(DeviceUtils.formatFullDeviceDiagnostics(context))
        val debugLog = if (includeLogcat) captureCrashDebugLogs(350) else "Logcat capture bypassed."
        val safeTitle = CrashLogSanitizer.sanitize(title)
        val safeStack = CrashLogSanitizer.sanitize(stackTrace)
        val safeModel = modelInfo?.let { CrashLogSanitizer.sanitize(it) }
        val safeExtra = extraContext?.let { CrashLogSanitizer.sanitize(it) }

        return buildString {
            appendLine("### Solus Crash Debug Report")
            appendLine("- **Report Date/Time:** $dateFormat")
            appendLine("- **Crash Classification:** ${if (isNative) "Native Runtime / Engine Failure" else "JVM / App Runtime Exception"}")
            if (!safeExtra.isNullOrBlank()) {
                appendLine("- **Execution Context:** $safeExtra")
            }
            if (!safeModel.isNullOrBlank()) {
                appendLine("- **Active Model Diagnostics:** $safeModel")
            }
            if (breadcrumb != null) {
                appendLine("- **Pre-Native Breadcrumb:** ${breadcrumb.formatSummary()}")
            }
            appendLine()
            appendLine("#### 📱 Complete Device Specifications & Hardware Info")
            appendLine(deviceSpecs.trim())
            appendLine()
            appendLine("#### 💥 Error Summary & Stack Trace")
            appendLine("```")
            appendLine(safeTitle)
            if (safeStack.isNotBlank() && safeStack != safeTitle) {
                appendLine()
                appendLine(safeStack.trim())
            }
            appendLine("```")
            appendLine()
            appendLine("#### 📜 Full Crash Debug Log (System & Runtime Logcat)")
            appendLine("```")
            appendLine(debugLog.trim())
            appendLine("```")
        }
    }

    /** Legacy helper maintained for backward compatibility. */
    fun buildReportString(
        context: Context,
        title: String,
        stackTrace: String,
        extraContext: String
    ): String {
        return buildCompleteCrashReportString(
            context = context,
            title = title,
            stackTrace = stackTrace,
            extraContext = extraContext,
            isNative = false,
            includeLogcat = true
        )
    }

    @Synchronized
    fun recordNativeCrash(context: Context, modelId: String, details: String) {
        val breadcrumb = NativeBreadcrumbStore.read(context)
            ?.takeIf { it.lastAction != NativeBreadcrumbStore.ACTION_IDLE }
        val exitCapture = consumeLatestUnhandledExit(context)
        val combinedDetails = buildString {
            appendLine(CrashLogSanitizer.sanitize(details))
            if (exitCapture != null) {
                appendLine()
                append(exitCapture.formattedDetails)
            }
        }.trim()
        val effectiveModelInfo = buildString {
            append("Model: ${CrashLogSanitizer.sanitizeModelName(modelId)}")
            if (breadcrumb != null) {
                if (breadcrumb.modelFormat.isNotBlank()) append(" (${breadcrumb.modelFormat})")
                if (breadcrumb.activeBackend.isNotBlank()) append(" | Backend: ${breadcrumb.activeBackend}")
                if (breadcrumb.contextWindow > 0) append(" | Ctx: ${breadcrumb.contextWindow}")
            }
        }
        val title = if (exitCapture != null && exitCapture.tombstone.crashingLibrary.isNotBlank()) {
            "Native Crash (${exitCapture.tombstone.signal.ifBlank { "SIGABRT/SIGSEGV" }}) in ${exitCapture.tombstone.crashingLibrary}: ${CrashLogSanitizer.sanitizeModelName(modelId)}"
        } else {
            "Native Engine Crash: ${CrashLogSanitizer.sanitizeModelName(modelId)}"
        }
        val suppressPrompt = exitCapture != null &&
            shouldSuppressCrashPromptForExit(exitCapture.exitReason, exitCapture.importance)
        val report = buildCompleteCrashReportString(
            context = context,
            title = title,
            stackTrace = combinedDetails,
            modelInfo = effectiveModelInfo,
            extraContext = "Native initialization crash detected by InitCrashGuard.",
            isNative = true,
            includeLogcat = true,
            breadcrumb = breadcrumb
        )
        NativeBreadcrumbStore.markIdle(context)
        if (suppressPrompt) {
            Log.i(TAG, "Suppressing crash dialog for background native exit (reason=${exitCapture.exitReason}, importance=${exitCapture.importance})")
        }
        saveReport(context, report, isNative = true, promptUser = !suppressPrompt)
    }

    private fun recordJvmCrash(context: Context, thread: Thread, throwable: Throwable) {
        val sw = StringWriter()
        throwable.printStackTrace(PrintWriter(sw))
        val stackTrace = sw.toString()
        val title = "${throwable.javaClass.simpleName}: ${throwable.message ?: "Uncaught Exception"}"
        val breadcrumb = NativeBreadcrumbStore.read(context)
            ?.takeIf { it.lastAction != NativeBreadcrumbStore.ACTION_IDLE }
        @Suppress("DEPRECATION")
        val threadId = thread.id
        // Persist crash marker synchronously BEFORE slow logcat capture so rapid process teardown never loses it.
        val report = buildCompleteCrashReportString(
            context = context,
            title = title,
            stackTrace = stackTrace,
            extraContext = "Crashed Thread: ${thread.name} (id: $threadId)",
            isNative = false,
            includeLogcat = false,
            breadcrumb = breadcrumb
        )
        val savedFile = saveReport(context, report, isNative = false)
        if (savedFile != null) {
            try {
                val enriched = buildCompleteCrashReportString(
                    context = context,
                    title = title,
                    stackTrace = stackTrace,
                    extraContext = "Crashed Thread: ${thread.name} (id: $threadId)",
                    isNative = false,
                    includeLogcat = true,
                    breadcrumb = breadcrumb
                )
                savedFile.writeText(enriched)
            } catch (_: Throwable) {
            }
        }
    }

    /**
     * Records a model runtime crash or inference failure with complete device specs and logcat.
     */
    fun recordModelCrash(
        context: Context,
        modelId: String,
        modelName: String,
        errorMessage: String,
        throwable: Throwable? = null,
        runtimeInfo: String? = null,
        promptUser: Boolean = true
    ): CrashReport {
        val stackTrace = if (throwable != null) {
            val sw = StringWriter()
            throwable.printStackTrace(PrintWriter(sw))
            sw.toString()
        } else {
            errorMessage
        }
        val breadcrumb = NativeBreadcrumbStore.read(context)
            ?.takeIf { it.lastAction != NativeBreadcrumbStore.ACTION_IDLE }
        val title = "Model Runtime Crash: ${CrashLogSanitizer.sanitizeModelName(modelName)} (${CrashLogSanitizer.sanitizeModelName(modelId)})"
        val reportText = buildCompleteCrashReportString(
            context = context,
            title = title,
            stackTrace = stackTrace,
            modelInfo = "Model: ${CrashLogSanitizer.sanitizeModelName(modelName)} | ID: ${CrashLogSanitizer.sanitizeModelName(modelId)}${if (!runtimeInfo.isNullOrBlank()) " | $runtimeInfo" else ""}",
            extraContext = "Model execution / inference error",
            isNative = true,
            includeLogcat = true,
            breadcrumb = breadcrumb
        )
        saveReport(context, reportText, isNative = true, promptUser = promptUser)
        return CrashReport(
            timestamp = System.currentTimeMillis(),
            title = title,
            details = reportText,
            isNativeCrash = true
        )
    }

    private const val PREFS_NAME = "solus_crash_reports"
    private const val KEY_HAS_UNPROMPTED_CRASH = "has_unprompted_crash"
    private const val KEY_PENDING_CRASH_FILE = "pending_crash_file"
    private const val KEY_LAST_SAVED_REPORT_TS = "last_saved_report_ts"
    private const val KEY_LAST_CHECKED_EXIT_TS = "last_checked_exit_ts"

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun getReportsDir(context: Context): File {
        return File(context.filesDir, "crash_reports").apply { mkdirs() }
    }

    internal const val BACKGROUND_IMPORTANCE_THRESHOLD = 300
    private val IMPORTANCE_REGEX = Regex("""\bimportance=(\d+)\b""")

    /**
     * Suppresses the user-facing "Unexpected App Crash" dialog when Android terminates a
     * backgrounded process (`importance >= 300`, i.e., `IMPORTANCE_SERVICE`, `IMPORTANCE_CACHED`,
     * etc.), such as OEM Low Memory Killer (LMK) reclaims. Foreground (`100`) and visible (`200`)
     * crashes continue to surface the prompt.
     */
    internal fun shouldSuppressCrashPromptForExit(
        reason: Int,
        importance: Int,
        description: String? = null
    ): Boolean {
        if (reason == ApplicationExitInfo.REASON_ANR &&
            description?.contains("bg anr", ignoreCase = true) == true
        ) {
            return true
        }
        if (importance < BACKGROUND_IMPORTANCE_THRESHOLD) return false
        return reason == ApplicationExitInfo.REASON_LOW_MEMORY ||
            reason == ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE ||
            reason == ApplicationExitInfo.REASON_SIGNALED ||
            reason == ApplicationExitInfo.REASON_CRASH_NATIVE ||
            reason == ApplicationExitInfo.REASON_CRASH ||
            reason == ApplicationExitInfo.REASON_ANR
    }

    internal fun isBackgroundExitReport(reportDetails: String): Boolean {
        if (reportDetails.contains("bg anr:", ignoreCase = true) ||
            reportDetails.contains("] bg anr", ignoreCase = true)
        ) {
            return true
        }
        val importance = IMPORTANCE_REGEX.find(reportDetails)
            ?.groupValues?.getOrNull(1)?.toIntOrNull() ?: return false
        return importance >= BACKGROUND_IMPORTANCE_THRESHOLD
    }

    private fun saveReport(
        context: Context,
        content: String,
        isNative: Boolean,
        timestampMs: Long = System.currentTimeMillis(),
        promptUser: Boolean = true
    ): File? {
        return try {
            val dir = getReportsDir(context)
            val prefix = if (isNative) "native_crash_" else "jvm_crash_"
            val file = File(dir, "$prefix$timestampMs.txt")
            file.writeText(content)

            if (promptUser) {
                // Flag for user prompt on next app launch
                prefs(context).edit()
                    .putBoolean(KEY_HAS_UNPROMPTED_CRASH, true)
                    .putString(KEY_PENDING_CRASH_FILE, file.absolutePath)
                    .putLong(KEY_LAST_SAVED_REPORT_TS, timestampMs)
                    .commit()
            } else {
                prefs(context).edit()
                    .putLong(KEY_LAST_SAVED_REPORT_TS, timestampMs)
                    .commit()
            }

            val files = dir.listFiles()?.filter { it.isFile && it.name.endsWith(".txt") }
                ?.sortedByDescending { it.lastModified() }
                .orEmpty()
            if (files.size > MAX_SAVED_REPORTS) {
                files.drop(MAX_SAVED_REPORTS).forEach { it.delete() }
            }
            file
        } catch (e: Exception) {
            Log.e(TAG, "Failed to save crash report to disk", e)
            null
        }
    }

    internal enum class ProcessExitKind {
        CONFIRMED_CRASH_OR_OOM,
        NON_CRASH_USER_OR_SYSTEM_EXIT,
        UNAVAILABLE
    }

    internal fun isFatalCrashExitReason(reason: Int, status: Int = 0): Boolean {
        return when (reason) {
            ApplicationExitInfo.REASON_CRASH_NATIVE,
            ApplicationExitInfo.REASON_CRASH,
            ApplicationExitInfo.REASON_LOW_MEMORY,
            ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE,
            ApplicationExitInfo.REASON_ANR -> true
            ApplicationExitInfo.REASON_SIGNALED -> {
                val termSignal = status and 0x7F
                // SIGKILL (9) and SIGTERM (15) indicate task swipe-away / stop rather than a crash.
                termSignal != 9 && termSignal != 15
            }
            else -> false
        }
    }

    /**
     * Classifies the most recent process termination from [ActivityManager.getHistoricalProcessExitReasons]
     * so closing/swiping away the app mid-initialization (`REASON_USER_REQUESTED`, `REASON_OTHER`,
     * `REASON_USER_STOPPED`, etc.) is not misreported as a native initialization crash.
     */
    internal fun classifyLatestProcessExit(context: Context): ProcessExitKind {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return ProcessExitKind.UNAVAILABLE
        return runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                ?: return ProcessExitKind.UNAVAILABLE
            val latest = am.getHistoricalProcessExitReasons(context.packageName, 0, 1).firstOrNull()
                ?: return ProcessExitKind.UNAVAILABLE
            if (isFatalCrashExitReason(latest.reason, latest.status)) {
                ProcessExitKind.CONFIRMED_CRASH_OR_OOM
            } else {
                ProcessExitKind.NON_CRASH_USER_OR_SYSTEM_EXIT
            }
        }.getOrDefault(ProcessExitKind.UNAVAILABLE)
    }

    private data class ExitTombstoneCapture(
        val exitReason: Int,
        val reasonLabel: String,
        val isNative: Boolean,
        val pid: Int,
        val importance: Int,
        val timestamp: Long,
        val description: String,
        val tombstone: NativeTombstoneSummary,
        val formattedDetails: String
    )

    @Synchronized
    private fun consumeLatestUnhandledExit(context: Context): ExitTombstoneCapture? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return null
            val exits = am.getHistoricalProcessExitReasons(context.packageName, 0, 5)
            if (exits.isEmpty()) return null
            val sp = prefs(context)
            val lastCheckedExitTs = sp.getLong(KEY_LAST_CHECKED_EXIT_TS, 0L)
            val newestOverallTs = exits.maxOf { it.timestamp }

            val candidate = exits.firstOrNull { info ->
                info.timestamp > lastCheckedExitTs && (
                    info.reason == ApplicationExitInfo.REASON_CRASH_NATIVE ||
                        info.reason == ApplicationExitInfo.REASON_LOW_MEMORY ||
                        info.reason == ApplicationExitInfo.REASON_CRASH ||
                        info.reason == ApplicationExitInfo.REASON_ANR
                    )
            }

            if (newestOverallTs > lastCheckedExitTs) {
                sp.edit().putLong(KEY_LAST_CHECKED_EXIT_TS, newestOverallTs).commit()
            }
            if (candidate == null) return null

            val isNative = candidate.reason == ApplicationExitInfo.REASON_CRASH_NATIVE ||
                candidate.reason == ApplicationExitInfo.REASON_LOW_MEMORY
            val reasonLabel = when (candidate.reason) {
                ApplicationExitInfo.REASON_CRASH_NATIVE -> "Native Crash (SIGSEGV/SIGABRT)"
                ApplicationExitInfo.REASON_LOW_MEMORY -> "Low Memory Process Kill (LMK)"
                ApplicationExitInfo.REASON_CRASH -> "Uncaught Process Crash"
                ApplicationExitInfo.REASON_ANR -> "App Not Responding (ANR)"
                else -> "Unexpected Exit (${candidate.reason})"
            }
            val tombstone = runCatching {
                if (candidate.reason == ApplicationExitInfo.REASON_ANR) {
                    AnrTraceParser.parseStream(
                        stream = candidate.traceInputStream,
                        exitDescription = candidate.description
                    )
                } else {
                    NativeTombstoneParser.parseStream(
                        stream = candidate.traceInputStream,
                        exitStatus = candidate.status,
                        exitDescription = candidate.description
                    )
                }
            }.getOrElse {
                NativeTombstoneSummary(
                    signal = reasonLabel,
                    abortMessage = if (candidate.reason == ApplicationExitInfo.REASON_ANR) {
                        ""
                    } else {
                        CrashLogSanitizer.sanitize(candidate.description.orEmpty())
                    }
                )
            }
            val formatted = buildString {
                appendLine("Exit Reason: $reasonLabel (code=${candidate.reason}, status=${candidate.status})")
                if (tombstone.signal.isNotBlank()) {
                    appendLine("Signal: ${tombstone.signal}")
                }
                if (tombstone.crashingLibrary.isNotBlank()) {
                    appendLine("Crashing Library: ${tombstone.crashingLibrary}")
                }
                if (tombstone.abortMessage.isNotBlank()) {
                    appendLine("Abort message: ${tombstone.abortMessage}")
                } else if (!candidate.description.isNullOrBlank()) {
                    appendLine("Description: ${CrashLogSanitizer.sanitize(candidate.description.orEmpty())}")
                }
                appendLine("Process: ${candidate.processName} (importance=${candidate.importance})")
                if (tombstone.frames.isNotEmpty()) {
                    appendLine()
                    appendLine("backtrace:")
                    tombstone.frames.forEach { appendLine("    $it") }
                }
            }
            ExitTombstoneCapture(
                exitReason = candidate.reason,
                reasonLabel = reasonLabel,
                isNative = isNative,
                pid = candidate.pid,
                importance = candidate.importance,
                timestamp = candidate.timestamp,
                description = candidate.description.orEmpty(),
                tombstone = tombstone,
                formattedDetails = formatted.trim()
            )
        }.onFailure {
            Log.w(TAG, "Could not inspect historical process exit reasons: ${it.message}")
        }.getOrNull()
    }

    /**
     * Checks Android 11+ [android.app.ActivityManager.getHistoricalProcessExitReasons] so native
     * C++/Rust/ONNX crashes (SIGSEGV/SIGABRT) and LMK kills that bypass Thread.UncaughtExceptionHandler
     * are parsed (first 64 KB of tombstone) and combined with the pre-native breadcrumb.
     */
    @Synchronized
    fun checkAndRecordHistoricalProcessExit(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        val capture = consumeLatestUnhandledExit(context) ?: return
        val sp = prefs(context)
        val lastSavedTs = sp.getLong(KEY_LAST_SAVED_REPORT_TS, 0L)
        val alreadyCovered = kotlin.math.abs(capture.timestamp - lastSavedTs) <= 15_000L
        if (!alreadyCovered && !hasPendingCrashPrompt(context)) {
            val breadcrumb = NativeBreadcrumbStore.read(context)
                ?.takeIf { it.lastAction != NativeBreadcrumbStore.ACTION_IDLE }
            val title = if (capture.exitReason == ApplicationExitInfo.REASON_ANR) {
                val actionSuffix = breadcrumb?.lastAction
                    ?.takeIf { it.isNotBlank() && it != NativeBreadcrumbStore.ACTION_IDLE }
                    ?.let { " during $it" }
                    .orEmpty()
                "${AnrTraceParser.ANR_SIGNAL_LABEL}$actionSuffix"
            } else {
                buildString {
                    append("Unexpected App Crash: ")
                    if (capture.tombstone.signal.isNotBlank() && capture.tombstone.signal != "Native Crash") {
                        append(capture.tombstone.signal)
                        if (capture.tombstone.crashingLibrary.isNotBlank()) {
                            append(" in ").append(capture.tombstone.crashingLibrary)
                        }
                    } else {
                        append(capture.reasonLabel)
                    }
                }
            }
            val modelInfo = breadcrumb?.let { b ->
                buildString {
                    if (b.activeModelName.isNotBlank()) {
                        append("Model: ${b.activeModelName}")
                        if (b.modelFormat.isNotBlank()) append(" (${b.modelFormat})")
                    }
                    if (b.activeBackend.isNotBlank()) {
                        if (isNotEmpty()) append(" | ")
                        append("Backend: ${b.activeBackend}")
                    }
                    if (b.contextWindow > 0) {
                        if (isNotEmpty()) append(" | ")
                        append("Ctx: ${b.contextWindow}")
                    }
                }.takeIf { it.isNotBlank() }
            }
            val report = buildCompleteCrashReportString(
                context = context,
                title = title,
                stackTrace = capture.formattedDetails,
                modelInfo = modelInfo,
                extraContext = "Recovered on reopen from Android ApplicationExitInfo (pid=${capture.pid})",
                isNative = capture.isNative,
                includeLogcat = true,
                breadcrumb = breadcrumb
            )
            NativeBreadcrumbStore.markIdle(context)
            val suppressPrompt = shouldSuppressCrashPromptForExit(
                reason = capture.exitReason,
                importance = capture.importance,
                description = capture.description
            )
            if (suppressPrompt) {
                Log.i(
                    TAG,
                    "Suppressing crash dialog for background process reclaim (reason=${capture.exitReason}, importance=${capture.importance})"
                )
            }
            saveReport(
                context = context,
                content = report,
                isNative = capture.isNative,
                timestampMs = capture.timestamp,
                promptUser = !suppressPrompt
            )
        } else {
            NativeBreadcrumbStore.markIdle(context)
        }
    }

    fun hasPendingCrashPrompt(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_HAS_UNPROMPTED_CRASH, false)
    }

    fun getPendingCrashReportForPrompt(context: Context): CrashReport? {
        checkAndRecordHistoricalProcessExit(context)
        if (!hasPendingCrashPrompt(context)) return null
        val filePath = prefs(context).getString(KEY_PENDING_CRASH_FILE, null)
        if (filePath != null) {
            val file = File(filePath)
            if (file.exists() && file.isFile) {
                val report = parseReportFile(file)
                if (report != null) {
                    val isSyntheticInitOnly = report.details.contains("Native initialization crash detected by InitCrashGuard.") &&
                        !report.details.contains("Exit Reason:")
                    if (isSyntheticInitOnly || isBackgroundExitReport(report.details)) {
                        clearPendingCrashPrompt(context)
                        if (isSyntheticInitOnly) {
                            try {
                                file.delete()
                            } catch (_: Throwable) {
                            }
                        }
                        return null
                    }
                    return report
                }
            }
        }
        return getAllReports(context).firstOrNull { !isBackgroundExitReport(it.details) }
    }

    fun clearPendingCrashPrompt(context: Context) {
        prefs(context).edit()
            .remove(KEY_HAS_UNPROMPTED_CRASH)
            .remove(KEY_PENDING_CRASH_FILE)
            .commit()
    }

    private fun parseReportFile(file: File): CrashReport? {
        return runCatching {
            val text = file.readText()
            val lines = text.lines()
            val errorSummaryIdx = lines.indexOfFirst { it.startsWith("#### 💥 Error Summary") || it.startsWith("### Error Summary") }
            val titleLine = if (errorSummaryIdx >= 0 && errorSummaryIdx + 2 < lines.size) {
                lines[errorSummaryIdx + 2].trim().ifBlank { file.name }
            } else {
                file.name
            }
            CrashReport(
                timestamp = file.lastModified(),
                title = titleLine,
                details = text,
                isNativeCrash = file.name.startsWith("native_crash_"),
                filePath = file.absolutePath
            )
        }.getOrNull()
    }

    fun getAllReports(context: Context): List<CrashReport> {
        return try {
            val dir = getReportsDir(context)
            dir.listFiles()
                ?.filter { it.isFile && it.name.endsWith(".txt") }
                ?.sortedByDescending { it.lastModified() }
                ?.mapNotNull { parseReportFile(it) }
                .orEmpty()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to load crash reports", e)
            emptyList()
        }
    }

    fun deleteReport(context: Context, report: CrashReport): Boolean {
        return try {
            val dir = getReportsDir(context)
            val target = report.filePath
                .takeIf { it.isNotBlank() }
                ?.let { File(it) }
                ?.takeIf { it.exists() && it.parentFile?.canonicalFile == dir.canonicalFile }
                ?: dir.listFiles()?.firstOrNull {
                    it.isFile && it.name.endsWith(".txt") && it.lastModified() == report.timestamp
                } ?: return false
            val deleted = target.delete()
            val pendingPath = prefs(context).getString(KEY_PENDING_CRASH_FILE, null)
            if (deleted && pendingPath != null && pendingPath == target.absolutePath) {
                clearPendingCrashPrompt(context)
            }
            deleted
        } catch (e: Exception) {
            Log.e(TAG, "Failed to delete crash report", e)
            false
        }
    }

    fun clearAllReports(context: Context) {
        try {
            val dir = getReportsDir(context)
            dir.listFiles()?.forEach { it.delete() }
            clearPendingCrashPrompt(context)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to clear crash reports", e)
        }
    }

    /**
     * Builds the self-contained GitHub issue URL whose `?body=` parameter contains all populated
     * crash diagnostics (App, Device, Model/Backend Context, Crash Cause, and Top Stack Frames)
     * strictly within `<= 1,400` raw characters and `<= 2,400` URL-encoded characters.
     */
    fun buildGitHubIssueUrl(
        context: Context,
        reportText: String,
        titleHint: String? = null
    ): String {
        val issueTitle = CrashLogSanitizer.sanitize(titleHint ?: "[Crash Report] Solus Issue").take(90)
        val payload = CompactCrashIssueBuilder.fromReportText(context, reportText, issueTitle)
        val compactBody = CompactCrashIssueBuilder.buildCompactBody(payload)
        return CompactCrashIssueBuilder.buildIssueUrl(
            repoOwner = GITHUB_REPO_OWNER,
            repoName = GITHUB_REPO_NAME,
            title = issueTitle,
            compactBody = compactBody
        )
    }

    /**
     * Reports the crash to the GitHub repository:
     * 1. Copies the complete sanitized verbose crash debug log to the Android clipboard as an optional supplement.
     * 2. Opens the repository's new issue page with a self-contained, URL-safe diagnostics summary inside `?body=`.
     */
    fun sendToGitHub(context: Context, reportText: String, titleHint: String? = null) {
        val sanitizedFull = CrashLogSanitizer.sanitize(reportText)
        // 1. Copy the full verbose crash log to clipboard as an optional supplement
        try {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            val clip = ClipData.newPlainText("Solus Crash Debug Report", sanitizedFull)
            clipboard?.setPrimaryClip(clip)
            Toast.makeText(context, "Diagnostics pre-filled for GitHub (full log copied to clipboard).", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Log.w(TAG, "Could not copy crash report to clipboard", e)
        }

        // 2. Open GitHub issue with self-contained populated diagnostics inside ?body=
        try {
            val issueUrl = buildGitHubIssueUrl(context, sanitizedFull, titleHint)
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(issueUrl)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to open GitHub issues page", e)
            Toast.makeText(context, "Unable to open browser. The complete crash report was copied to your clipboard.", Toast.LENGTH_LONG).show()
        }
    }

    fun openNewIssue(context: Context, title: String = "[Issue / Crash Report]", body: String = "") {
        val fullBody = if (body.isNotBlank()) {
            CrashLogSanitizer.sanitize(body)
        } else {
            val deviceSpecs = CrashLogSanitizer.sanitize(DeviceUtils.formatFullDeviceDiagnostics(context))
            "#### 💥 Error Summary\n```\n${CrashLogSanitizer.sanitize(title)}\n```\n\n#### 📱 Complete Device Specifications & Hardware Info\n$deviceSpecs"
        }
        sendToGitHub(context, fullBody, title)
    }

    /**
     * Exports a sanitized `.txt` crash report file under `filesDir/crash_reports/` and returns its
     * [FileProvider] content URI so users can save or attach it on GitHub.
     */
    fun exportCrashReportTxtUri(context: Context, report: CrashReport): Uri? {
        return runCatching {
            val dir = getReportsDir(context)
            val existing = report.filePath
                .takeIf { it.isNotBlank() }
                ?.let { File(it) }
                ?.takeIf { it.exists() && it.isFile && it.parentFile?.canonicalFile == dir.canonicalFile }
            val targetFile = existing ?: File(dir, "solus_crash_${report.timestamp}.txt").apply {
                writeText(CrashLogSanitizer.sanitize(report.details))
            }
            FileProvider.getUriForFile(context, "${com.shounak.localmeshai.BuildConfig.APPLICATION_ID}.fileprovider", targetFile)
        }.onFailure {
            Log.w(TAG, "Failed to export crash report .txt via FileProvider: ${it.message}")
        }.getOrNull()
    }

    /**
     * Saves/shares the complete sanitized crash debug log as a `.txt` attachment via Android's
     * FileProvider share sheet (falling back to plain text if FileProvider is unavailable).
     */
    fun shareCrashReport(context: Context, report: CrashReport) {
        try {
            val sanitizedDetails = CrashLogSanitizer.sanitize(report.details)
            val uri = exportCrashReportTxtUri(context, report)
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, CrashLogSanitizer.sanitize(report.title).take(120))
                if (uri != null) {
                    putExtra(Intent.EXTRA_STREAM, uri)
                    clipData = ClipData.newRawUri("Solus Crash Log (.txt)", uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                } else {
                    putExtra(Intent.EXTRA_TEXT, sanitizedDetails)
                }
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val chooser = Intent.createChooser(sendIntent, "Save / Share Full Crash Log (.txt)").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (uri != null) addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(chooser)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to share crash report", e)
        }
    }
}
