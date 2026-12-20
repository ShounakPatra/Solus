package com.shounak.localmeshai.ai.tools

import android.content.Context
import androidx.javascriptengine.IsolateStartupParameters
import androidx.javascriptengine.JavaScriptIsolate
import androidx.javascriptengine.JavaScriptSandbox
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executor
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Runs model-written JavaScript in Jetpack JavaScriptEngine: an isolated process with no DOM and no network.
 * Each call gets a fresh isolate that is closed afterwards. Wrapped in [BoundedSkillTool], which owns the
 * outer deadline and cancellation; cancellation reaches the isolate through [SkillCancellation].
 */
class JavaScriptTool(context: Context) : ChatTool {
    private val appContext = context.applicationContext
    override val name: String = NAME
    override fun getToolDescriptionJsonString(): String = schemaJson()

    override fun execute(paramsJsonString: String): String {
        val arguments = try { JSONObject(paramsJsonString) } catch (_: JSONException) { return "Error: Invalid JSON arguments" }
        val code = arguments.opt("code") as? String ?: return "Error: code must be a string"
        validateCode(code)?.let { return "Error: $it" }
        if (!JavaScriptSandbox.isSupported()) return "Error: JavaScript sandbox not available on this device"
        val run = IsolateRun()
        SkillCancellation.register { run.close() }
        val started = System.nanoTime()
        return runBlocking {
            try {
                val output = withTimeoutOrNull(TIMEOUT_MILLIS) { evaluate(code, run) }
                val elapsedMs = (System.nanoTime() - started) / 1_000_000L
                if (output == null) JavaScriptRunReport.render(emptyList(), null, JavaScriptRunReport.TIMEOUT_MESSAGE, elapsedMs)
                else JavaScriptRunReport.fromSandboxJson(output, elapsedMs)
            } catch (failure: Exception) {
                "Error: JavaScript failed: ${failure.message?.take(200) ?: "unknown error"}"
            } finally {
                run.close()
            }
        }
    }

    private suspend fun evaluate(code: String, run: IsolateRun): String {
        val future = SandboxHolder.get(appContext)
        val sandbox = try { future.awaitValue() } catch (failure: Exception) { SandboxHolder.reset(future); throw failure }
        val parameters = IsolateStartupParameters()
        if (sandbox.isFeatureSupported(JavaScriptSandbox.JS_FEATURE_ISOLATE_MAX_HEAP_SIZE)) {
            parameters.setMaxHeapSizeBytes(MAX_HEAP_BYTES)
        }
        val isolate = sandbox.createIsolate(parameters)
        run.attach(isolate)
        try {
            return isolate.evaluateJavaScriptAsync(JavaScriptProgram.build(code)).awaitValue()
        } finally {
            run.close()
        }
    }

    /** Owns one isolate for one run. Closing is idempotent and also happens when a cancellation arrives first. */
    private class IsolateRun {
        private var isolate: JavaScriptIsolate? = null
        private var closed = false
        @Synchronized fun attach(value: JavaScriptIsolate) { if (closed) closeQuietly(value) else isolate = value }
        @Synchronized fun close() {
            closed = true
            isolate?.let { closeQuietly(it) }
            isolate = null
        }
        private fun closeQuietly(value: JavaScriptIsolate) { runCatching { value.close() } }
    }

    /** One connected sandbox per app process, created on first use. */
    private object SandboxHolder {
        private var sandbox: ListenableFuture<JavaScriptSandbox>? = null
        @Synchronized fun get(context: Context): ListenableFuture<JavaScriptSandbox> =
            sandbox ?: JavaScriptSandbox.createConnectedInstanceAsync(context).also { sandbox = it }
        @Synchronized fun reset(failed: ListenableFuture<JavaScriptSandbox>) { if (sandbox === failed) sandbox = null }
    }

    companion object {
        const val NAME = "run_javascript"
        const val MAX_CODE_CHARS = 20_000
        const val TIMEOUT_MILLIS = 5_000L
        const val MAX_HEAP_BYTES = 32L * 1024 * 1024
        const val DESCRIPTION = "Run JavaScript in an isolated sandbox with no network and no DOM, with a 5 second limit. " +
            "Use it for calculations, data transformation, string processing and quick algorithm checks. " +
            "Use console.log for intermediate steps and return for the final value. Each call starts a fresh environment."

        /** Returns an error message for unusable code, or null when the code may run. */
        fun validateCode(code: String): String? = when {
            code.isBlank() -> "code cannot be blank"
            code.length > MAX_CODE_CHARS -> "code exceeds $MAX_CODE_CHARS characters"
            else -> null
        }

        fun schemaJson(): String = JSONObject()
            .put("name", NAME)
            .put("description", DESCRIPTION)
            .put("parameters", JSONObject()
                .put("type", "object")
                .put("properties", JSONObject().put("code", JSONObject()
                    .put("type", "string")
                    .put("description", "JavaScript source, up to $MAX_CODE_CHARS characters. Use return for the final value.")))
                .put("required", JSONArray().put("code"))
                .put("additionalProperties", false))
            .toString()
    }
}

/** Bridges a Guava future without the guava coroutine adapter; completion runs on the future's thread. */
private suspend fun <T> ListenableFuture<T>.awaitValue(): T = suspendCancellableCoroutine { continuation ->
    addListener({
        val outcome = runCatching { get() }
        outcome.onSuccess { continuation.resume(it) }
        outcome.onFailure { continuation.resumeWithException((it as? ExecutionException)?.cause ?: it) }
    }, Executor { command -> command.run() })
    continuation.invokeOnCancellation { cancel(true) }
}

/**
 * Builds the script evaluated in the sandbox. The prelude defines console capture, the user code runs in its own
 * async function so `return` and top-level `await` work, and the script resolves to a JSON string.
 */
internal object JavaScriptProgram {
    private const val BASE_TOKEN = "__SOLUS_BASE__"
    private val head = """(async () => {
const __solusBase = __SOLUS_BASE__;
const __solusLogs = [];
let __solusChars = 0;
const __solusFmt = (value) => {
  if (value === undefined) return "undefined";
  if (typeof value === "string") return value;
  if (typeof value === "function") return "[function]";
  try {
    const text = JSON.stringify(value);
    return text === undefined ? String(value) : text;
  } catch (e) {
    return String(value);
  }
};
const __solusPush = (args) => {
  if (__solusLogs.length >= 500 || __solusChars > 65536) return;
  let text = args.map(__solusFmt).join(" ");
  if (text.length > 2000) text = text.slice(0, 2000) + "...";
  __solusChars += text.length;
  __solusLogs.push(text);
};
const console = {
  log: (...args) => __solusPush(args),
  info: (...args) => __solusPush(args),
  warn: (...args) => __solusPush(args),
  error: (...args) => __solusPush(args),
  debug: (...args) => __solusPush(args)
};
let __solusValue;
let __solusError = null;
try {
__solusValue = await (async () => {
"""
    private val tail = """
})();
} catch (__solusCaught) {
  const stack = __solusCaught && typeof __solusCaught.stack === "string" ? __solusCaught.stack : "";
  const found = /<anonymous>:(\d+):\d+/.exec(stack);
  const line = found ? Number(found[1]) - __solusBase : 0;
  __solusError = {
    name: __solusCaught && __solusCaught.name ? String(__solusCaught.name) : "Error",
    message: __solusCaught && __solusCaught.message !== undefined ? String(__solusCaught.message) : String(__solusCaught),
    line: line > 0 ? line : null
  };
}
return JSON.stringify({
  logs: __solusLogs,
  result: __solusError === null ? __solusFmt(__solusValue).slice(0, 8000) : null,
  error: __solusError
});
})()
"""

    /** The number of lines before the user's first line; the prelude reports it so error lines map back to the user code. */
    fun build(code: String): String {
        val base = head.count { it == '\n' }
        return head.replace(BASE_TOKEN, base.toString()) + code + "\n" + tail
    }
}

/** Turns sandbox output into the compact text the model reads, and parses that same text for the visible card. */
internal object JavaScriptRunReport {
    const val MAX_OUTPUT_CHARS = 8_000
    const val TIMEOUT_MESSAGE = "Timed out after 5 s"
    private const val MAX_LOG_CHARS = 1_000
    private const val MAX_RESULT_CHARS = 2_000
    private const val MAX_ERROR_CHARS = 1_000

    data class Parsed(val durationMs: Long?, val logs: List<String>, val result: String?, val error: String?)

    fun fromSandboxJson(json: String, durationMs: Long): String {
        val root = try { JSONObject(json) } catch (_: JSONException) {
            return render(emptyList(), null, "Could not read JavaScript output", durationMs)
        }
        val logs = root.optJSONArray("logs")?.let { array -> List(array.length()) { array.optString(it) } }.orEmpty()
        val error = root.optJSONObject("error")?.let { formatError(it) }
        val result = if (error == null) root.optString("result", "undefined") else null
        return render(logs, result, error, durationMs)
    }

    private fun formatError(error: JSONObject): String {
        val line = error.optInt("line", 0)
        return "${error.optString("name", "Error")}: ${error.optString("message")}" + if (line > 0) " (line $line)" else ""
    }

    /**
     * Layout: a count header, exactly that many one-line log entries, then result or error, then time.
     * Entries are one line each, so the count is what keeps log text from being read as a result line.
     */
    fun render(logs: List<String>, result: String?, error: String?, durationMs: Long): String {
        val resultLine = if (error != null) "error: " + oneLine(error).take(MAX_ERROR_CHARS)
        else "result: " + oneLine(result.orEmpty()).take(MAX_RESULT_CHARS)
        val timeLine = "time: $durationMs ms"
        val budget = MAX_OUTPUT_CHARS - resultLine.length - timeLine.length - 64
        val shown = ArrayList<String>()
        var used = 0
        for (log in logs) {
            val line = oneLine(log).take(MAX_LOG_CHARS)
            if (used + line.length + 1 > budget) break
            shown += line
            used += line.length + 1
        }
        val omitted = logs.size - shown.size
        val lines = buildList {
            add("logs (${shown.size}):")
            addAll(shown)
            if (omitted > 0) add("... $omitted more log lines omitted")
            add(resultLine)
            add(timeLine)
        }
        return lines.joinToString("\n").take(MAX_OUTPUT_CHARS)
    }

    fun parse(text: String): Parsed? {
        val lines = text.split('\n')
        val header = lines.firstOrNull() ?: return null
        if (!header.startsWith("logs (") || !header.endsWith("):")) return null
        val count = header.removePrefix("logs (").removeSuffix("):").toIntOrNull() ?: return null
        val logs = lines.drop(1).take(count)
        val rest = lines.drop(1 + count)
        return Parsed(
            durationMs = rest.firstOrNull { it.startsWith("time: ") }?.removePrefix("time: ")?.removeSuffix(" ms")?.toLongOrNull(),
            logs = logs,
            result = rest.firstOrNull { it.startsWith("result: ") }?.removePrefix("result: "),
            error = rest.firstOrNull { it.startsWith("error: ") }?.removePrefix("error: ")
        )
    }

    private fun oneLine(text: String) = text.replace("\r", "\\r").replace("\n", "\\n")
}
