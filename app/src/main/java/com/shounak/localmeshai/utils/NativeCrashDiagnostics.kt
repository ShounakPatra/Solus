package com.shounak.localmeshai.utils

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import com.shounak.localmeshai.BuildConfig
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.URLEncoder
import java.util.Locale

internal object CrashLogSanitizer {
    private val HF_TOKEN_REGEX = Regex("""hf_[A-Za-z0-9_]{20,}""")
    private val SOLUS_TOKEN_REGEX = Regex("""\bsolus-[A-Za-z0-9_\-]{16,}""")
    private val TAVILY_KEY_REGEX = Regex("""\btvly-[A-Za-z0-9_\-]{16,}""")
    private val BRAVE_KEY_REGEX = Regex("""\bBSA[A-Za-z0-9_\-]{16,}""")
    private val SK_KEY_REGEX = Regex("""\bsk-[A-Za-z0-9_\-]{16,}""")
    private val GOOGLE_KEY_REGEX = Regex("""AIza[0-9A-Za-z\-_]{35}""")
    private val BEARER_REGEX = Regex("""(?i)bearer\s+[A-Za-z0-9_\-.]{16,}""")
    private val IPV4_REGEX = Regex("""\b(?:(?:25[0-5]|2[0-4]\d|[01]?\d\d?)\.){3}(?:25[0-5]|2[0-4]\d|[01]?\d\d?)\b""")
    private val SO_PATH_REGEX = Regex("""/(?:data|apex|vendor|system|odm|product)/[^\s"',)\]]+/([A-Za-z0-9_.\-]+\.so)\b""")
    private val EXTERNAL_PATH_REGEX = Regex("""/(?:storage/emulated/\d+|sdcard|mnt/user/\d+)/[^\s"',)\]]+""")
    private val APP_PRIVATE_PATH_REGEX = Regex("""/(?:data/user/\d+|data/data|data/local/tmp)/[^\s"',)\]]+""")
    private val URI_REGEX = Regex("""(?i)\b(?:content|file)://[^\s"',)\]]+""")
    private val HOME_PATH_REGEX = Regex("""(?:/Users/|/home/|[A-Za-z]:\\Users\\)[^\s"',)\]]+""")

    fun sanitize(raw: String): String {
        if (raw.isEmpty()) return raw
        return raw
            .replace(HF_TOKEN_REGEX, "hf_***REDACTED***")
            .replace(SOLUS_TOKEN_REGEX, "solus-***REDACTED***")
            .replace(TAVILY_KEY_REGEX, "tvly-***REDACTED***")
            .replace(BRAVE_KEY_REGEX, "BSA***REDACTED***")
            .replace(SK_KEY_REGEX, "sk-***REDACTED***")
            .replace(GOOGLE_KEY_REGEX, "AIza***REDACTED***")
            .replace(BEARER_REGEX, "Bearer ***REDACTED***")
            // Preserve .so library basenames before general path stripping
            .replace(SO_PATH_REGEX) { match -> match.groupValues[1] }
            .replace(EXTERNAL_PATH_REGEX, "[REDACTED_PATH]")
            .replace(APP_PRIVATE_PATH_REGEX, "[REDACTED_APP_PATH]")
            .replace(URI_REGEX, "[REDACTED_URI]")
            .replace(HOME_PATH_REGEX, "[REDACTED_HOME_PATH]")
            .replace(IPV4_REGEX, "***.***.***.***")
    }

    private val MODEL_FILE_PATH_EXT_REGEX = Regex("""(?i)\.(?:gguf|onnx|tflite|task|litertlm|safetensors|bin|zip)$""")

    private fun looksLikeFilePathOrUri(value: String): Boolean {
        if (value.startsWith("/") || value.startsWith("\\")) return true
        if (value.startsWith("file://", ignoreCase = true) || value.startsWith("content://", ignoreCase = true)) return true
        if (value.length >= 3 && value[1] == ':' && (value[2] == '\\' || value[2] == '/')) return true
        if (value.contains('\\')) return true
        if (!value.contains('/')) return false
        return MODEL_FILE_PATH_EXT_REGEX.containsMatchIn(value) ||
            value.contains("/storage/", ignoreCase = true) ||
            value.contains("/data/", ignoreCase = true) ||
            value.contains("/sdcard", ignoreCase = true) ||
            value.contains("/mnt/", ignoreCase = true)
    }

    fun sanitizeModelName(rawName: String?): String {
        if (rawName.isNullOrBlank()) return "Unknown"
        val trimmed = rawName.trim()
        val base = if (looksLikeFilePathOrUri(trimmed)) {
            trimmed.substringAfterLast('/')
                .substringAfterLast('\\')
                .trim()
        } else {
            trimmed
        }
        return sanitize(base).ifBlank { "Unknown" }.take(64)
    }
}

data class NativeBreadcrumb(
    val lastAction: String,
    val activeModelName: String,
    val modelFormat: String,
    val activeBackend: String,
    val contextWindow: Int,
    val freeRamMb: Long,
    val timestampMs: Long
) {
    fun formatSummary(): String = buildString {
        append("Action: $lastAction")
        if (activeModelName.isNotBlank() && activeModelName != "Unknown") {
            append(" | Model: $activeModelName")
            if (modelFormat.isNotBlank() && modelFormat != "Unknown") {
                append(" ($modelFormat)")
            }
        } else if (modelFormat.isNotBlank() && modelFormat != "Unknown") {
            append(" | Format: $modelFormat")
        }
        if (activeBackend.isNotBlank()) append(" | Backend: $activeBackend")
        if (contextWindow > 0) append(" | Ctx: $contextWindow")
        if (freeRamMb > 0) append(" | FreeRAM: ${freeRamMb}MiB")
    }
}

object NativeBreadcrumbStore {
    private const val PREFS_NAME = "solus_native_breadcrumb"
    private const val KEY_LAST_ACTION = "last_action"
    private const val KEY_MODEL_NAME = "active_model_name"
    private const val KEY_MODEL_FORMAT = "model_format"
    private const val KEY_ACTIVE_BACKEND = "active_backend"
    private const val KEY_CONTEXT_WINDOW = "context_window"
    private const val KEY_FREE_RAM_MB = "free_ram_mb"
    private const val KEY_TIMESTAMP_MS = "timestamp_ms"

    const val ACTION_IDLE = "idle"

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @Synchronized
    fun record(
        context: Context?,
        lastAction: String,
        activeModelName: String = "",
        modelFormat: String = "",
        activeBackend: String = "",
        contextWindow: Int = 0,
        freeRamMb: Long? = null
    ) {
        if (context == null) return
        try {
            val resolvedFreeRam = freeRamMb ?: queryFreeRamMb(context)
            val safeModel = if (activeModelName.isBlank()) {
                prefs(context).getString(KEY_MODEL_NAME, "").orEmpty()
            } else {
                CrashLogSanitizer.sanitizeModelName(activeModelName)
            }
            val safeFormat = modelFormat.ifBlank { prefs(context).getString(KEY_MODEL_FORMAT, "").orEmpty() }
            val safeBackend = activeBackend.ifBlank { prefs(context).getString(KEY_ACTIVE_BACKEND, "").orEmpty() }
            val safeCtx = if (contextWindow > 0) contextWindow else prefs(context).getInt(KEY_CONTEXT_WINDOW, 0)

            prefs(context).edit()
                .putString(KEY_LAST_ACTION, lastAction.take(48))
                .putString(KEY_MODEL_NAME, safeModel)
                .putString(KEY_MODEL_FORMAT, safeFormat.take(24))
                .putString(KEY_ACTIVE_BACKEND, safeBackend.take(48))
                .putInt(KEY_CONTEXT_WINDOW, safeCtx)
                .putLong(KEY_FREE_RAM_MB, resolvedFreeRam)
                .putLong(KEY_TIMESTAMP_MS, System.currentTimeMillis())
                .commit()
        } catch (_: Throwable) {
        }
    }

    @Synchronized
    fun markIdle(context: Context?) {
        if (context == null) return
        try {
            prefs(context).edit()
                .putString(KEY_LAST_ACTION, ACTION_IDLE)
                .putLong(KEY_TIMESTAMP_MS, System.currentTimeMillis())
                .commit()
        } catch (_: Throwable) {
        }
    }

    @Synchronized
    fun read(context: Context?): NativeBreadcrumb? {
        if (context == null) return null
        return runCatching {
            val sp = prefs(context)
            val action = sp.getString(KEY_LAST_ACTION, null) ?: return null
            NativeBreadcrumb(
                lastAction = action,
                activeModelName = sp.getString(KEY_MODEL_NAME, "").orEmpty(),
                modelFormat = sp.getString(KEY_MODEL_FORMAT, "").orEmpty(),
                activeBackend = sp.getString(KEY_ACTIVE_BACKEND, "").orEmpty(),
                contextWindow = sp.getInt(KEY_CONTEXT_WINDOW, 0),
                freeRamMb = sp.getLong(KEY_FREE_RAM_MB, 0L),
                timestampMs = sp.getLong(KEY_TIMESTAMP_MS, 0L)
            )
        }.getOrNull()
    }

    inline fun <T> withBreadcrumb(
        context: Context?,
        lastAction: String,
        activeModelName: String = "",
        modelFormat: String = "",
        activeBackend: String = "",
        contextWindow: Int = 0,
        block: () -> T
    ): T {
        record(
            context = context,
            lastAction = lastAction,
            activeModelName = activeModelName,
            modelFormat = modelFormat,
            activeBackend = activeBackend,
            contextWindow = contextWindow
        )
        return try {
            block()
        } finally {
            markIdle(context)
        }
    }

    private fun queryFreeRamMb(context: Context): Long {
        return runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return 0L
            val info = ActivityManager.MemoryInfo()
            am.getMemoryInfo(info)
            info.availMem / (1024L * 1024L)
        }.getOrDefault(0L)
    }
}

data class NativeTombstoneSummary(
    val signal: String = "",
    val abortMessage: String = "",
    val crashingLibrary: String = "",
    val frames: List<String> = emptyList(),
    val summaryCause: String = ""
)

object NativeTombstoneParser {
    const val MAX_TRACE_BYTES = 64 * 1024
    private const val MAX_FRAMES = 12

    private val SIGNAL_LINE_REGEX = Regex(
        """(?i)(?:fatal\s+)?signal\s+\d+\s*\(([^)]+)\)(?:\s*,\s*code\s*-?\d+\s*\(([^)]+)\))?"""
    )
    private val ABORT_MSG_REGEX = Regex("""(?m)^\s*Abort message:\s*(?:'([^\r\n]+)'|([^\r\n]+?))\s*$""")
    private val CAUSE_MSG_REGEX = Regex("""(?m)^\s*Cause:\s*([^\r\n]+)""")
    private val SELINUX_CONTEXT_REGEX = Regex("""^u:(?:r|object_r):[A-Za-z0-9_.,:-]+$""")
    private val BACKTRACE_FRAME_REGEX = Regex(
        """(?m)^\s*#(\d{1,3})\s+pc\s+([0-9a-fA-F]+)\s+(\S+)(.*)$"""
    )
    private val SO_TOKEN_REGEX = Regex("""([A-Za-z0-9_.\-]+\.so)\b""")

    private val PREFERRED_LIBS = listOf(
        "libsolus_llama.so",
        "libsolus_candle.so",
        "librag_rs.so",
        "libonnxruntime.so",
        "liblitert",
        "libggml",
        "libQnn",
        "libneuron",
        "libmediapipe",
        "libtensorflowlite"
    )

    private val GENERIC_SYSTEM_LIBS = setOf(
        "libc.so", "libdl.so", "libm.so", "libart.so", "libunwindstack.so", "libc++_shared.so", "liblog.so"
    )

    internal fun isSeLinuxContext(value: String?): Boolean {
        val trimmed = value?.trim()?.trim('\'') ?: return false
        return trimmed.isNotEmpty() && SELINUX_CONTEXT_REGEX.matches(trimmed)
    }

    fun readBoundedBytes(stream: InputStream?, maxBytes: Int = MAX_TRACE_BYTES): ByteArray {
        if (stream == null || maxBytes <= 0) return ByteArray(0)
        val buffer = ByteArray(4096)
        val out = ByteArrayOutputStream(minOf(maxBytes, 16_384))
        var remaining = maxBytes
        while (remaining > 0) {
            val read = stream.read(buffer, 0, minOf(buffer.size, remaining))
            if (read <= 0) break
            out.write(buffer, 0, read)
            remaining -= read
        }
        return out.toByteArray()
    }

    fun parseStream(
        stream: InputStream?,
        exitStatus: Int = 0,
        exitDescription: String? = null
    ): NativeTombstoneSummary {
        val bytes = runCatching { stream?.use { readBoundedBytes(it) } }.getOrNull() ?: ByteArray(0)
        return parseBytes(bytes, exitStatus, exitDescription)
    }

    fun parseBytes(
        bytes: ByteArray,
        exitStatus: Int = 0,
        exitDescription: String? = null
    ): NativeTombstoneSummary {
        if (bytes.isEmpty()) {
            return buildFallbackSummary(exitStatus, exitDescription)
        }
        return if (looksLikeText(bytes)) {
            parseText(bytes.toString(Charsets.UTF_8), exitStatus, exitDescription)
        } else {
            val proto = parseProto(bytes, exitStatus, exitDescription)
            if (proto.signal.isNotBlank() || proto.frames.isNotEmpty() || proto.abortMessage.isNotBlank()) {
                proto
            } else {
                parseText(extractPrintableAscii(bytes), exitStatus, exitDescription)
            }
        }
    }

    fun parseText(
        text: String,
        exitStatus: Int = 0,
        exitDescription: String? = null
    ): NativeTombstoneSummary {
        val isAnrText = AnrTraceParser.isAnrReportText(text, exitDescription)
        val signalMatch = if (isAnrText) null else SIGNAL_LINE_REGEX.find(text)
        val signal = when {
            isAnrText -> AnrTraceParser.ANR_SIGNAL_LABEL
            signalMatch != null -> {
                val sigName = signalMatch.groupValues[1].trim()
                val codeName = signalMatch.groupValues[2].trim()
                if (codeName.isNotBlank()) "$sigName ($codeName)" else sigName
            }
            else -> signalFromStatusOrDescription(exitStatus, exitDescription, text)
        }
        if (isAnrText) {
            return AnrTraceParser.parseText(text, exitDescription)
        }

        val rawAbort = ABORT_MSG_REGEX.findAll(text)
            .mapNotNull { match ->
                (match.groupValues[1].ifBlank { match.groupValues[2] }).trim().takeIf {
                    it.isNotBlank() && !isSeLinuxContext(it)
                }
            }
            .firstOrNull()
            ?: CAUSE_MSG_REGEX.findAll(text)
                .mapNotNull { match ->
                    match.groupValues[1].trim().takeIf {
                        it.isNotBlank() && !isSeLinuxContext(it)
                    }
                }
                .firstOrNull()
            ?: ""
        val abortMessage = CrashLogSanitizer.sanitize(rawAbort).take(240)

        val frames = mutableListOf<String>()
        val libs = mutableListOf<String>()
        for (match in BACKTRACE_FRAME_REGEX.findAll(text)) {
            if (frames.size >= MAX_FRAMES) break
            val idx = match.groupValues[1].padStart(2, '0')
            val pc = match.groupValues[2].take(16)
            val rawBin = match.groupValues[3].trim()
            val binName = rawBin.substringAfterLast('/').substringAfterLast('\\')
            val safeBin = CrashLogSanitizer.sanitize(binName)
            if (safeBin.endsWith(".so")) {
                libs.add(safeBin)
            }
            val tail = sanitizeFrameTail(match.groupValues[4])
            val line = if (tail.isNotBlank()) "#$idx pc $pc $safeBin $tail" else "#$idx pc $pc $safeBin"
            frames.add(line.take(140))
        }

        val crashingLibrary = selectCrashingLibrary(libs, text)
        val summaryCause = formatCrashCause(signal, abortMessage, crashingLibrary)
        return NativeTombstoneSummary(
            signal = signal,
            abortMessage = abortMessage,
            crashingLibrary = crashingLibrary,
            frames = frames,
            summaryCause = summaryCause
        )
    }

    private fun sanitizeFrameTail(rawTail: String): String {
        val trimmed = rawTail.trim()
        if (trimmed.isBlank()) return ""
        val sanitized = CrashLogSanitizer.sanitize(trimmed)
            .replace(Regex("""\s*\(BuildId:[^)]*\)"""), "")
            .trim()
        return sanitized.take(80)
    }

    private fun selectCrashingLibrary(frameLibs: List<String>, fullText: String): String {
        for (lib in frameLibs) {
            if (PREFERRED_LIBS.any { prefix -> lib.startsWith(prefix, ignoreCase = true) }) {
                return lib
            }
        }
        val firstNonSystem = frameLibs.firstOrNull { it !in GENERIC_SYSTEM_LIBS }
        if (firstNonSystem != null) return firstNonSystem
        if (frameLibs.isNotEmpty()) return frameLibs.first()

        val textLibs = SO_TOKEN_REGEX.findAll(fullText).map { it.groupValues[1] }.toList()
        for (lib in textLibs) {
            if (PREFERRED_LIBS.any { prefix -> lib.startsWith(prefix, ignoreCase = true) }) {
                return lib
            }
        }
        return textLibs.firstOrNull { it !in GENERIC_SYSTEM_LIBS } ?: textLibs.firstOrNull().orEmpty()
    }

    private fun signalFromStatusOrDescription(
        exitStatus: Int,
        exitDescription: String?,
        text: String
    ): String {
        val desc = exitDescription.orEmpty()
        val combined = "$desc\n$text"
        Regex("""\b(SIGSEGV|SIGABRT|SIGBUS|SIGILL|SIGFPE|SIGKILL|SIGTRAP|SIGSYS)\b""").find(combined)?.let {
            return it.groupValues[1]
        }
        // Standard POSIX signal status (either raw signal number or waitpid WTERMSIG)
        val sig = when {
            exitStatus in 1..31 -> exitStatus
            (exitStatus and 0x7F) in 1..31 -> exitStatus and 0x7F
            else -> 0
        }
        return when (sig) {
            4 -> "SIGILL"
            6 -> "SIGABRT"
            7 -> "SIGBUS"
            8 -> "SIGFPE"
            9 -> "SIGKILL"
            11 -> "SIGSEGV"
            else -> if (desc.isNotBlank()) CrashLogSanitizer.sanitize(desc).take(64) else "Native Crash"
        }
    }

    private fun formatCrashCause(signal: String, abortMessage: String, crashingLibrary: String): String = buildString {
        append(signal.ifBlank { "Native Crash" })
        if (crashingLibrary.isNotBlank()) {
            append(" in `").append(crashingLibrary).append("`")
        }
        if (abortMessage.isNotBlank()) {
            append(" — Abort message: ").append(abortMessage)
        }
    }

    private fun buildFallbackSummary(exitStatus: Int, exitDescription: String?): NativeTombstoneSummary {
        val signal = signalFromStatusOrDescription(exitStatus, exitDescription, "")
        val desc = CrashLogSanitizer.sanitize(exitDescription.orEmpty())
            .takeIf { !isSeLinuxContext(it) }
            .orEmpty()
            .take(200)
        return NativeTombstoneSummary(
            signal = signal,
            abortMessage = desc,
            crashingLibrary = "",
            frames = emptyList(),
            summaryCause = formatCrashCause(signal, desc, "")
        )
    }

    private fun looksLikeText(bytes: ByteArray): Boolean {
        val sampleLen = minOf(bytes.size, 512)
        if (sampleLen == 0) return true
        var printable = 0
        var hasNewline = false
        for (i in 0 until sampleLen) {
            val b = bytes[i].toInt() and 0xFF
            if (b < 0x20 && b != '\n'.code && b != '\r'.code && b != '\t'.code) {
                return false
            }
            if (b == '\n'.code) hasNewline = true
            if (b in 0x20..0x7E || b == '\n'.code || b == '\r'.code || b == '\t'.code) {
                printable++
            }
        }
        return (hasNewline || sampleLen < 24) && printable >= sampleLen * 0.90
    }

    private fun extractPrintableAscii(bytes: ByteArray): String {
        val sb = StringBuilder(minOf(bytes.size, 8192))
        var run = 0
        for (b in bytes) {
            val c = b.toInt() and 0xFF
            if (c in 0x20..0x7E) {
                sb.append(c.toChar())
                run++
            } else if (run >= 4) {
                sb.append('\n')
                run = 0
            } else {
                if (run > 0) sb.setLength(sb.length - run)
                run = 0
            }
        }
        return sb.toString()
    }

    /**
     * Minimal zero-dependency wire-format parser for Android's `Tombstone` protobuf
     * returned by `ApplicationExitInfo.traceInputStream` on Android 12+.
     */
    private fun parseProto(
        bytes: ByteArray,
        exitStatus: Int,
        exitDescription: String?
    ): NativeTombstoneSummary {
        var signalName = ""
        var codeName = ""
        var abortMessage = ""
        var crashTid = -1L
        val threadBacktraces = linkedMapOf<Long, List<String>>()

        fun readVarint(buf: ByteArray, pos: IntArray): Long? {
            var result = 0L
            var shift = 0
            while (pos[0] < buf.size && shift < 64) {
                val b = buf[pos[0]++].toInt() and 0xFF
                result = result or ((b and 0x7F).toLong() shl shift)
                if ((b and 0x80) == 0) return result
                shift += 7
            }
            return null
        }

        fun skipField(buf: ByteArray, pos: IntArray, wireType: Int): Boolean {
            when (wireType) {
                0 -> return readVarint(buf, pos) != null
                1 -> { pos[0] += 8; return pos[0] <= buf.size }
                2 -> {
                    val len = readVarint(buf, pos)?.toInt() ?: return false
                    if (len < 0 || pos[0] + len > buf.size) return false
                    pos[0] += len
                    return true
                }
                5 -> { pos[0] += 4; return pos[0] <= buf.size }
                else -> return false
            }
        }

        fun parseBacktraceFrame(buf: ByteArray, start: Int, end: Int, index: Int): String? {
            val pos = intArrayOf(start)
            var fileName = ""
            var funcName = ""
            var funcOffset = 0L
            var relPc = 0L
            var absPc = 0L
            while (pos[0] < end) {
                val tag = readVarint(buf, pos) ?: break
                val field = (tag ushr 3).toInt()
                val wt = (tag and 0x07).toInt()
                if (wt == 2) {
                    val len = readVarint(buf, pos)?.toInt() ?: break
                    if (len < 0 || pos[0] + len > end) break
                    val str = buf.copyOfRange(pos[0], pos[0] + len).toString(Charsets.UTF_8)
                    pos[0] += len
                    when (field) {
                        4 -> funcName = str
                        6 -> fileName = str
                    }
                } else if (wt == 0) {
                    val v = readVarint(buf, pos) ?: break
                    when (field) {
                        1 -> relPc = v
                        2 -> absPc = v
                        5 -> funcOffset = v
                    }
                } else if (!skipField(buf, pos, wt)) {
                    break
                }
            }
            val effectivePc = if (relPc != 0L) relPc else absPc
            val baseLib = CrashLogSanitizer.sanitize(fileName.substringAfterLast('/').substringAfterLast('\\'))
            if (baseLib.isBlank() && funcName.isBlank()) return null
            val idx = index.toString().padStart(2, '0')
            val pcStr = effectivePc.toString(16).padStart(16, '0')
            val sym = if (funcName.isNotBlank()) {
                val safeFunc = CrashLogSanitizer.sanitize(funcName).take(60)
                if (funcOffset > 0) " ($safeFunc+0x${funcOffset.toString(16)})" else " ($safeFunc)"
            } else ""
            return "#$idx pc $pcStr ${baseLib.ifBlank { "unknown" }}$sym".take(140)
        }

        fun parseThread(buf: ByteArray, start: Int, end: Int): List<String> {
            val pos = intArrayOf(start)
            val frames = mutableListOf<String>()
            while (pos[0] < end && frames.size < MAX_FRAMES) {
                val tag = readVarint(buf, pos) ?: break
                val field = (tag ushr 3).toInt()
                val wt = (tag and 0x07).toInt()
                if (field == 4 && wt == 2) {
                    val len = readVarint(buf, pos)?.toInt() ?: break
                    if (len < 0 || pos[0] + len > end) break
                    parseBacktraceFrame(buf, pos[0], pos[0] + len, frames.size)?.let(frames::add)
                    pos[0] += len
                } else if (!skipField(buf, pos, wt)) {
                    break
                }
            }
            return frames
        }

        val pos = intArrayOf(0)
        while (pos[0] < bytes.size) {
            val tag = readVarint(bytes, pos) ?: break
            val field = (tag ushr 3).toInt()
            val wt = (tag and 0x07).toInt()
            when {
                // Tombstone.tid = 6 (field 5 is pid)
                field == 6 && wt == 0 -> {
                    crashTid = readVarint(bytes, pos) ?: -1L
                }
                // Tombstone.selinux_label = 8 (never treat as abort message)
                field == 8 && wt == 2 -> {
                    if (!skipField(bytes, pos, wt)) break
                }
                // Tombstone.signal_info = 10
                field == 10 && wt == 2 -> {
                    val len = readVarint(bytes, pos)?.toInt() ?: break
                    if (len < 0 || pos[0] + len > bytes.size) break
                    val end = pos[0] + len
                    val sp = intArrayOf(pos[0])
                    while (sp[0] < end) {
                        val stag = readVarint(bytes, sp) ?: break
                        val sf = (stag ushr 3).toInt()
                        val swt = (stag and 0x07).toInt()
                        if (swt == 2) {
                            val slen = readVarint(bytes, sp)?.toInt() ?: break
                            if (slen < 0 || sp[0] + slen > end) break
                            val str = bytes.copyOfRange(sp[0], sp[0] + slen).toString(Charsets.UTF_8)
                            sp[0] += slen
                            if (sf == 2) signalName = str
                            else if (sf == 4) codeName = str
                        } else if (!skipField(bytes, sp, swt)) break
                    }
                    pos[0] = end
                }
                // Tombstone.abort_message = 14
                field == 14 && wt == 2 -> {
                    val len = readVarint(bytes, pos)?.toInt() ?: break
                    if (len < 0 || pos[0] + len > bytes.size) break
                    val candidate = CrashLogSanitizer.sanitize(
                        bytes.copyOfRange(pos[0], pos[0] + len).toString(Charsets.UTF_8)
                    ).take(240)
                    if (!isSeLinuxContext(candidate)) {
                        abortMessage = candidate
                    }
                    pos[0] += len
                }
                // Tombstone.causes = 15 (Cause.human_readable = 1)
                field == 15 && wt == 2 && abortMessage.isBlank() -> {
                    val len = readVarint(bytes, pos)?.toInt() ?: break
                    if (len < 0 || pos[0] + len > bytes.size) break
                    val end = pos[0] + len
                    val cp = intArrayOf(pos[0])
                    while (cp[0] < end) {
                        val ctag = readVarint(bytes, cp) ?: break
                        val cf = (ctag ushr 3).toInt()
                        val cwt = (ctag and 0x07).toInt()
                        if (cf == 1 && cwt == 2) {
                            val clen = readVarint(bytes, cp)?.toInt() ?: break
                            if (clen < 0 || cp[0] + clen > end) break
                            val candidate = CrashLogSanitizer.sanitize(
                                bytes.copyOfRange(cp[0], cp[0] + clen).toString(Charsets.UTF_8)
                            ).take(240)
                            if (!isSeLinuxContext(candidate)) {
                                abortMessage = candidate
                            }
                            cp[0] += clen
                        } else if (!skipField(bytes, cp, cwt)) break
                    }
                    pos[0] = end
                }
                // Tombstone.threads = 16 (map<uint32, Thread>: key=1, value=2)
                field == 16 && wt == 2 -> {
                    val len = readVarint(bytes, pos)?.toInt() ?: break
                    if (len < 0 || pos[0] + len > bytes.size) break
                    val end = pos[0] + len
                    val mp = intArrayOf(pos[0])
                    var tid = -1L
                    var frames: List<String> = emptyList()
                    while (mp[0] < end) {
                        val mtag = readVarint(bytes, mp) ?: break
                        val mf = (mtag ushr 3).toInt()
                        val mwt = (mtag and 0x07).toInt()
                        if (mf == 1 && mwt == 0) {
                            tid = readVarint(bytes, mp) ?: -1L
                        } else if (mf == 2 && mwt == 2) {
                            val tlen = readVarint(bytes, mp)?.toInt() ?: break
                            if (tlen < 0 || mp[0] + tlen > end) break
                            if (tid == crashTid || threadBacktraces.isEmpty()) {
                                frames = parseThread(bytes, mp[0], mp[0] + tlen)
                            }
                            mp[0] += tlen
                        } else if (!skipField(bytes, mp, mwt)) break
                    }
                    if (frames.isNotEmpty()) {
                        threadBacktraces[tid] = frames
                    }
                    pos[0] = end
                }
                else -> if (!skipField(bytes, pos, wt)) break
            }
        }

        val resolvedSignal = when {
            signalName.isNotBlank() && codeName.isNotBlank() -> "$signalName ($codeName)"
            signalName.isNotBlank() -> signalName
            else -> signalFromStatusOrDescription(exitStatus, exitDescription, "")
        }
        val selectedFrames = threadBacktraces[crashTid]
            ?: threadBacktraces.values.firstOrNull()
            ?: emptyList()
        val libs = selectedFrames.mapNotNull { SO_TOKEN_REGEX.find(it)?.groupValues?.getOrNull(1) }
        val crashingLib = selectCrashingLibrary(libs, selectedFrames.joinToString("\n"))
        return NativeTombstoneSummary(
            signal = resolvedSignal,
            abortMessage = abortMessage,
            crashingLibrary = crashingLib,
            frames = selectedFrames,
            summaryCause = formatCrashCause(resolvedSignal, abortMessage, crashingLib)
        )
    }
}

/**
 * Extracts main-thread diagnostics from Android ANR traces (`ApplicationExitInfo.REASON_ANR`)
 * without misclassifying an ANR timeout as a native signal crash or blaming arbitrary `.so` libraries
 * from unrelated background threads.
 */
object AnrTraceParser {
    const val ANR_SIGNAL_LABEL = "App Not Responding (ANR)"
    private const val MAX_MAIN_LINES = 12
    private val MAIN_THREAD_HEADER_REGEX = Regex("""^\s*"main"\s+.*""")
    private val OTHER_THREAD_HEADER_REGEX = Regex("""^\s*"[^"]+"\s+(?:daemon\s+)?prio=\d+.*""")
    private val ANR_FRAME_LINE_REGEX = Regex(
        """^\s*(?:\|\s*(?:state|held mutexes|sysTid)=.*|at\s+\S+.*|native:\s+#\d+.*|-\s+(?:waiting|locked|blocked)\b.*)"""
    )

    fun isAnrReportText(reportText: String, exitDescription: String? = null): Boolean {
        val combined = if (exitDescription.isNullOrBlank()) reportText else "$exitDescription\n$reportText"
        val lower = combined.lowercase(Locale.US)
        return lower.contains("exit reason: app not responding (anr)") ||
            lower.contains("reason_anr") ||
            lower.contains("input dispatching timed") ||
            lower.contains("(code=6, status=")
    }

    fun parseStream(
        stream: InputStream?,
        exitDescription: String? = null
    ): NativeTombstoneSummary {
        if (stream == null) return parseText("", exitDescription)
        val bytes = NativeTombstoneParser.readBoundedBytes(stream)
        val text = if (bytes.isEmpty()) "" else bytes.toString(Charsets.UTF_8)
        return parseText(text, exitDescription)
    }

    fun parseText(
        text: String,
        exitDescription: String? = null
    ): NativeTombstoneSummary {
        val safeDesc = CrashLogSanitizer.sanitize(exitDescription.orEmpty())
            .takeIf { it.isNotBlank() && !NativeTombstoneParser.isSeLinuxContext(it) }
            .orEmpty()
            .take(180)
        val frames = extractMainThreadFrames(text)
        val cause = if (safeDesc.isNotBlank()) "$ANR_SIGNAL_LABEL — $safeDesc" else ANR_SIGNAL_LABEL
        return NativeTombstoneSummary(
            signal = ANR_SIGNAL_LABEL,
            abortMessage = "",
            crashingLibrary = "",
            frames = frames,
            summaryCause = cause
        )
    }

    fun extractMainThreadFrames(text: String, maxLines: Int = MAX_MAIN_LINES): List<String> {
        if (text.isBlank()) return emptyList()
        val lines = text.lines()
        val collected = mutableListOf<String>()
        var inMainThread = false
        for (rawLine in lines) {
            val trimmed = rawLine.trim()
            if (!inMainThread) {
                if (MAIN_THREAD_HEADER_REGEX.matches(rawLine)) {
                    inMainThread = true
                    collected.add(CrashLogSanitizer.sanitize(trimmed).take(140))
                }
                continue
            }
            if (trimmed.isEmpty() || OTHER_THREAD_HEADER_REGEX.matches(rawLine)) {
                break
            }
            if (ANR_FRAME_LINE_REGEX.matches(rawLine)) {
                collected.add(CrashLogSanitizer.sanitize(trimmed).take(140))
                if (collected.size >= maxLines) break
            }
        }
        return collected
    }
}

data class CompactCrashPayload(
    val appInfo: String,
    val deviceInfo: String,
    val contextInfo: String,
    val crashCause: String,
    val stackFrames: List<String>
)

object CompactCrashIssueBuilder {
    const val MAX_RAW_BODY_CHARS = 1_400
    const val MAX_ENCODED_BODY_CHARS = 2_400

    fun buildCompactBody(payload: CompactCrashPayload): String {
        val safeApp = CrashLogSanitizer.sanitize(payload.appInfo).ifBlank { "Unknown" }
        val safeDevice = CrashLogSanitizer.sanitize(payload.deviceInfo).ifBlank { "Android Device" }
        val safeContext = CrashLogSanitizer.sanitize(payload.contextInfo).ifBlank { "Action: unknown" }
        val baseCause = CrashLogSanitizer.sanitize(payload.crashCause).ifBlank { "Unexpected failure" }

        fun render(causeText: String, frames: List<String>): String = buildString {
            appendLine("### Crash Diagnostics")
            appendLine("- **App:** $safeApp")
            appendLine("- **Device:** $safeDevice")
            appendLine("- **Context:** $safeContext")
            appendLine("- **Crash Cause:** $causeText")
            if (frames.isNotEmpty()) {
                appendLine()
                appendLine("### Top Stack Frames")
                appendLine("```")
                frames.forEach { appendLine(it) }
                append("```")
            }
        }

        fun fits(body: String): Boolean {
            if (body.length > MAX_RAW_BODY_CHARS) return false
            val encoded = URLEncoder.encode(body, "UTF-8")
            return encoded.length <= MAX_ENCODED_BODY_CHARS
        }

        val sanitizedFrames = payload.stackFrames
            .take(12)
            .map { CrashLogSanitizer.sanitize(it).trim().take(130) }
            .filter { it.isNotBlank() }

        // First try shrinking stack frames from the tail only — never touching App/Device/Context/Cause.
        for (count in sanitizedFrames.size downTo 0) {
            val candidate = render(baseCause, sanitizedFrames.take(count))
            if (fits(candidate)) return candidate
        }

        // If 0 frames still exceeds because a single frame was skipped or crashCause was massive,
        // try keeping 1 truncated frame if possible, otherwise cap only the tail of crashCause.
        var cappedCause = baseCause.take(280)
        while (cappedCause.length > 40) {
            val candidate = render(cappedCause, emptyList())
            if (fits(candidate)) return candidate
            cappedCause = cappedCause.dropLast(24).trimEnd() + "..."
        }
        return render(cappedCause.take(40), emptyList()).take(MAX_RAW_BODY_CHARS)
    }

    fun buildIssueUrl(
        repoOwner: String,
        repoName: String,
        title: String,
        compactBody: String
    ): String {
        val safeTitle = CrashLogSanitizer.sanitize(title).trim().ifBlank { "[Crash Report] Solus Issue" }.take(90)
        val encodedTitle = URLEncoder.encode(safeTitle, "UTF-8")
        val encodedBody = URLEncoder.encode(compactBody, "UTF-8")
        return "https://github.com/$repoOwner/$repoName/issues/new?title=$encodedTitle&body=$encodedBody"
    }

    /**
     * Builds a [CompactCrashPayload] from an arbitrary saved full report text plus live device/breadcrumb fallback.
     * Ensures no section is ever blank even for legacy or ad-hoc report strings.
     */
    fun fromReportText(
        context: Context,
        reportText: String,
        titleHint: String? = null
    ): CompactCrashPayload {
        val appInfo = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}), NATIVE_BUILD_ID=${BuildConfig.NATIVE_BUILD_ID}"

        val socInfo = runCatching { DeviceUtils.getDeviceSoCInfo(context) }.getOrNull()
        val socMan = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { Build.SOC_MANUFACTURER }.getOrNull()?.takeIf { it.isNotBlank() && !it.equals("unknown", ignoreCase = true) }
        } else null
        val socMod = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { Build.SOC_MODEL }.getOrNull()?.takeIf { it.isNotBlank() && !it.equals("unknown", ignoreCase = true) }
        } else null
        val socLabel = listOfNotNull(socMan, socMod).joinToString(" ").ifBlank {
            socInfo?.title?.takeIf { it.isNotBlank() } ?: "Unknown SoC"
        }
        val ram = runCatching { DeviceUtils.getRamMemoryInfo(context) }.getOrNull()
        val ramText = if (ram != null) {
            String.format(Locale.US, "%.1f / %.1f GiB free/total", ram.availableGb, ram.totalGb)
        } else "Unknown RAM"
        val deviceManufacturer = runCatching { Build.MANUFACTURER }.getOrNull().orEmpty()
        val deviceModel = runCatching { Build.MODEL }.getOrNull().orEmpty()
        val androidVer = runCatching { Build.VERSION.RELEASE }.getOrNull().orEmpty()
        val deviceInfo = "$deviceManufacturer $deviceModel | Android $androidVer (API ${Build.VERSION.SDK_INT}) | SoC: $socLabel | RAM: $ramText".trim()

        val lines = reportText.lines()
        val modelLine = lines.firstOrNull { it.contains("**Active Model Diagnostics:**") }
            ?.substringAfter("**Active Model Diagnostics:**")?.trim()
            ?: lines.firstOrNull { it.trimStart().startsWith("Model:") || it.contains("**Model:**") }
                ?.replace("**", "")?.substringAfter("Model:")?.trim()?.let { "Model: $it" }
        val breadcrumbLine = lines.firstOrNull { it.contains("**Pre-Native Breadcrumb:**") }
            ?.substringAfter("**Pre-Native Breadcrumb:**")?.trim()
        val liveBreadcrumb = NativeBreadcrumbStore.read(context)?.formatSummary()
        val contextInfo = mergeContextSegments(
            breadcrumbLine?.takeIf { it.isNotBlank() } ?: liveBreadcrumb?.takeIf { it.isNotBlank() },
            modelLine?.takeIf { it.isNotBlank() }
        )

        val extractedCause = extractCrashCause(reportText, titleHint)
        val frames = extractTopFrames(reportText)

        return CompactCrashPayload(
            appInfo = appInfo,
            deviceInfo = deviceInfo,
            contextInfo = contextInfo,
            crashCause = extractedCause,
            stackFrames = frames
        )
    }

    internal fun mergeContextSegments(vararg sources: String?): String {
        val merged = linkedMapOf<String, String>()
        sources.forEach { raw ->
            if (raw.isNullOrBlank()) return@forEach
            raw.split("|").forEach { segment ->
                val trimmed = segment.trim()
                if (trimmed.isBlank()) return@forEach
                val key = trimmed.substringBefore(':', missingDelimiterValue = "")
                    .trim()
                    .lowercase(Locale.US)
                    .takeIf { it.isNotEmpty() }
                    ?: trimmed.lowercase(Locale.US)
                if (!merged.containsKey(key)) {
                    merged[key] = trimmed
                }
            }
        }
        return merged.values.joinToString(" | ").ifBlank { "Runtime: idle" }
    }

    private fun extractCrashCause(reportText: String, titleHint: String?): String {
        val lines = reportText.lines()
        if (AnrTraceParser.isAnrReportText(reportText)) {
            val desc = lines.firstOrNull { it.trimStart().startsWith("Description:") }
                ?.substringAfter("Description:")?.trim()
                ?.takeIf { it.isNotBlank() }
                ?: lines.firstOrNull { it.contains("INPUT DISPATCHING TIMEOUT ANR", ignoreCase = true) }
                    ?.substringAfter("Signal:", missingDelimiterValue = "")
                    ?.trim()
                    ?.takeIf { it.isNotBlank() }
            return if (!desc.isNullOrBlank()) {
                "${AnrTraceParser.ANR_SIGNAL_LABEL} — ${CrashLogSanitizer.sanitize(desc).take(180)}"
            } else {
                AnrTraceParser.ANR_SIGNAL_LABEL
            }
        }
        val parsedTombstone = NativeTombstoneParser.parseText(reportText)
        if (parsedTombstone.frames.isNotEmpty() || parsedTombstone.abortMessage.isNotBlank() ||
            (parsedTombstone.signal.isNotBlank() && parsedTombstone.signal != "Native Crash")
        ) {
            return parsedTombstone.summaryCause
        }
        val summaryIdx = lines.indexOfFirst { it.startsWith("#### 💥 Error Summary") || it.startsWith("### Error Summary") }
        if (summaryIdx >= 0) {
            val block = lines.drop(summaryIdx + 1)
                .dropWhile { it.isBlank() || it.startsWith("```") }
                .takeWhile { !it.startsWith("```") }
                .map { it.trim() }
                .filter { it.isNotBlank() }
            val firstMeaningful = block.firstOrNull { !it.startsWith("Exit Reason:") } ?: block.firstOrNull()
            if (!firstMeaningful.isNullOrBlank()) {
                return firstMeaningful.take(260)
            }
        }
        return titleHint?.takeIf { it.isNotBlank() } ?: "Unexpected App Error"
    }

    internal fun extractTopFrames(reportText: String, maxFrames: Int = 12): List<String> {
        if (AnrTraceParser.isAnrReportText(reportText)) {
            val anrMainFrames = AnrTraceParser.extractMainThreadFrames(reportText, maxLines = maxFrames)
            if (anrMainFrames.isNotEmpty()) return anrMainFrames
            val lines = reportText.lines()
            val summaryIdx = lines.indexOfFirst { it.startsWith("#### 💥 Error Summary") || it.startsWith("### Error Summary") }
            if (summaryIdx >= 0) {
                return lines.drop(summaryIdx + 1)
                    .dropWhile { it.isBlank() || it.startsWith("```") }
                    .takeWhile { !it.startsWith("```") }
                    .map { it.trim() }
                    .filter { it.isNotBlank() }
                    .take(maxFrames)
            }
            return emptyList()
        }
        val parsed = NativeTombstoneParser.parseText(reportText)
        if (parsed.frames.isNotEmpty()) {
            return parsed.frames.take(maxFrames)
        }
        val lines = reportText.lines()
        val jvmFrames = lines.mapNotNull { line ->
            val trimmed = line.trim()
            when {
                trimmed.startsWith("at ") -> trimmed
                trimmed.startsWith("Caused by:") -> trimmed
                trimmed.matches(Regex("""^[a-zA-Z0-9_.$]+(?:Exception|Error|Throwable)(?::.*)?$""")) -> trimmed
                else -> null
            }
        }.take(maxFrames)
        if (jvmFrames.isNotEmpty()) return jvmFrames

        // Fallback: lines inside Error Summary fenced block
        val summaryIdx = lines.indexOfFirst { it.startsWith("#### 💥 Error Summary") || it.startsWith("### Error Summary") }
        if (summaryIdx >= 0) {
            return lines.drop(summaryIdx + 1)
                .dropWhile { it.isBlank() || it.startsWith("```") }
                .takeWhile { !it.startsWith("```") }
                .map { it.trim() }
                .filter { it.isNotBlank() }
                .take(maxFrames)
        }
        return emptyList()
    }
}
