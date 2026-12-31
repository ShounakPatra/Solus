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
 * Each evaluation gets a fresh isolate that is closed afterwards. Wrapped in [BoundedSkillTool], which owns the
 * outer deadline and cancellation; cancellation reaches the isolate through [SkillCancellation].
 *
 * Two optional extras, both off unless [LocalTools] provides them: [libraries] (the `imports` argument) and [bridge]
 * (`solus.call`, see [JavaScriptReplay]). With a bridge the program is evaluated again after every bridged call, so
 * the 5 second budget counts JavaScript time only; waiting for a permission card or a tool is bounded by the wrapper.
 */
class JavaScriptTool internal constructor(
    context: Context,
    private val libraries: JavaScriptLibraries? = null,
    private val bridge: ToolBridge? = null
) : ChatTool {
    private val appContext = context.applicationContext
    override val name: String = NAME
    override fun getToolDescriptionJsonString(): String = schemaJson(libraries?.importable().orEmpty(), bridge != null)

    override fun execute(paramsJsonString: String): String {
        val arguments = try { JSONObject(paramsJsonString) } catch (_: JSONException) { return "Error: Invalid JSON arguments" }
        val code = arguments.opt("code") as? String ?: return "Error: code must be a string"
        validateCode(code)?.let { return "Error: $it" }
        val request = JavaScriptImports.parseRequested(arguments.opt("imports"))
        request.error?.let { return "Error: $it" }
        val sources = if (request.refs.isEmpty()) emptyList() else {
            val available = libraries ?: return "Error: No skill libraries are available to import"
            val resolved = JavaScriptImports.resolve(request.refs, available)
            resolved.error?.let { return "Error: $it" }
            resolved.sources
        }
        if (!JavaScriptSandbox.isSupported()) return "Error: JavaScript sandbox not available on this device"
        val run = IsolateRun()
        SkillCancellation.register { run.close() }
        return runBlocking {
            try {
                drive(code, sources, run)
            } catch (failure: Exception) {
                "Error: JavaScript failed: ${failure.message?.take(200) ?: "unknown error"}"
            } finally {
                run.close()
            }
        }
    }

    /** Evaluates, and with a bridge replays, until the program finishes, fails or runs out of JavaScript time. */
    private suspend fun drive(code: String, sources: List<ImportedSource>, run: IsolateRun): String {
        val done = ArrayList<BridgeStep>()
        val steps = ArrayList<String>()
        var usedNanos = 0L
        while (true) {
            val remaining = TIMEOUT_MILLIS - usedNanos / 1_000_000L
            if (remaining <= 0) return JavaScriptRunReport.render(steps, null, JavaScriptRunReport.TIMEOUT_MESSAGE, usedNanos / 1_000_000L)
            val program = JavaScriptProgram.build(code, sources, done.map { it.result }, bridge != null)
            val begun = System.nanoTime()
            val output = withTimeoutOrNull(remaining) { evaluate(program, run) }
            usedNanos += System.nanoTime() - begun
            val elapsedMs = usedNanos / 1_000_000L
            if (output == null) return JavaScriptRunReport.render(steps, null, JavaScriptRunReport.TIMEOUT_MESSAGE, elapsedMs)
            when (val outcome = JavaScriptReplay.interpret(output, done)) {
                is ReplayOutcome.Finished -> return JavaScriptRunReport.fromSandboxJson(outcome.json, elapsedMs, steps)
                is ReplayOutcome.Failed -> return JavaScriptRunReport.render(steps, null, outcome.message, elapsedMs)
                is ReplayOutcome.Pending -> {
                    val active = bridge ?: return JavaScriptRunReport.render(steps, null, "solus.call is not available in this run", elapsedMs)
                    val result = active.call(outcome.tool, outcome.argsJson)
                    done += BridgeStep(outcome.tool, outcome.argsJson, result)
                    steps += JavaScriptReplay.stepLine(done.size, outcome.tool, outcome.argsJson, result)
                }
            }
        }
    }

    private suspend fun evaluate(program: String, run: IsolateRun): String {
        val future = SandboxHolder.get(appContext)
        val sandbox = try { future.awaitValue() } catch (failure: Exception) { SandboxHolder.reset(future); throw failure }
        val parameters = IsolateStartupParameters()
        if (sandbox.isFeatureSupported(JavaScriptSandbox.JS_FEATURE_ISOLATE_MAX_HEAP_SIZE)) {
            parameters.setMaxHeapSizeBytes(MAX_HEAP_BYTES)
        }
        val isolate = sandbox.createIsolate(parameters)
        run.attach(isolate)
        try {
            return isolate.evaluateJavaScriptAsync(program).awaitValue()
        } finally {
            run.release()
        }
    }

    /** Owns the isolate of one run. [release] closes the current isolate; [close] also refuses later ones (cancellation). */
    private class IsolateRun {
        private var isolate: JavaScriptIsolate? = null
        private var closed = false
        @Synchronized fun attach(value: JavaScriptIsolate) { if (closed) closeQuietly(value) else isolate = value }
        @Synchronized fun release() {
            isolate?.let { closeQuietly(it) }
            isolate = null
        }
        @Synchronized fun close() {
            closed = true
            release()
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
        /** Wall-clock bound for a run that bridges tool calls: permission cards, USB or network steps and replays. */
        const val BRIDGE_TIMEOUT_MILLIS = 180_000L
        const val MAX_HEAP_BYTES = 32L * 1024 * 1024
        const val DESCRIPTION = "Run isolated JS (no net/DOM, 5s limit) for math, data, or algorithms. Use console.log for logs and return for the result."

        private const val LIBRARIES_NOTE = " Libraries from enabled skills can be listed in imports and loaded with " +
            "const lib = solus.require(\"skill-name/lib/file.js\"); each library assigns its API to module.exports."

        private const val BRIDGE_NOTE = " Inside the code, await solus.call(\"tool_name\", {arg: value}) runs another enabled tool " +
            "(not run_javascript) and returns its result as an object, or as text when it is not JSON. The user is asked " +
            "before sensitive tools run, a denied call returns {status: \"denied_by_user\"}, and at most 8 calls are allowed per run. " +
            "After each call the code is run again from the start with the earlier results, so keep it deterministic " +
            "(no Math.random or Date.now to decide what to call) and put side effects only in solus.call. " +
            "Example: const r = await solus.call(\"web_search\", {query: \"solus\"}); return r;"

        fun description(libraries: List<String> = emptyList(), bridge: Boolean = false): String = buildString {
            append(DESCRIPTION)
            if (libraries.isNotEmpty()) {
                append(LIBRARIES_NOTE)
                append(" Importable now: ").append(libraries.joinToString(", ")).append('.')
            }
            if (bridge) append(BRIDGE_NOTE)
        }

        /** Returns an error message for unusable code, or null when the code may run. */
        fun validateCode(code: String): String? = when {
            code.isBlank() -> "code cannot be blank"
            code.length > MAX_CODE_CHARS -> "code exceeds $MAX_CODE_CHARS characters"
            else -> null
        }

        fun schemaJson(libraries: List<String> = emptyList(), bridge: Boolean = false): String {
            val properties = JSONObject().put("code", JSONObject()
                .put("type", "string")
                .put("description", "JS source (≤$MAX_CODE_CHARS chars); return final value"))
            if (libraries.isNotEmpty()) {
                properties.put("imports", JSONObject()
                    .put("type", "array")
                    .put("items", JSONObject().put("type", "string").put("enum", JSONArray(libraries)))
                    .put("description", "Skill libraries to load before the code, such as ${libraries.first()}. " +
                        "At most ${JavaScriptImports.MAX_IMPORTS}."))
            }
            return JSONObject()
                .put("name", NAME)
                .put("description", description(libraries, bridge))
                .put("parameters", JSONObject()
                    .put("type", "object")
                    .put("properties", properties)
                    .put("required", JSONArray().put("code"))
                    .put("additionalProperties", false))
                .toString()
        }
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
    private const val BRIDGE_TOKEN = "__SOLUS_BRIDGE__"
    private const val RESULTS_TOKEN = "__SOLUS_RESULTS__"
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
const __solusCalls = [];
const __solusBridge = __SOLUS_BRIDGE__;
const __solusTable = __SOLUS_RESULTS__;
const __solusLimit = 8;
let __solusPending = null;
let __solusSuspend = () => {};
const __solusSuspended = new Promise((resolve) => { __solusSuspend = resolve; });
const __solusNever = () => new Promise(() => {});
const __solusModules = Object.create(null);
const __solusDecode = (text) => {
  const head = String(text).trimStart().charAt(0);
  if (head === "{" || head === "[") {
    try { return JSON.parse(text); } catch (e) { }
  }
  return text;
};
const solus = Object.freeze({
  call: async (tool, args) => {
    if (typeof tool !== "string" || tool.length === 0) throw new TypeError("solus.call: the tool name must be a non-empty string");
    const given = args === undefined || args === null ? {} : args;
    if (typeof given !== "object" || Array.isArray(given)) throw new TypeError("solus.call: the arguments must be an object");
    let text;
    try { text = JSON.stringify(given); } catch (e) { throw new TypeError("solus.call: the arguments must be JSON serializable"); }
    if (typeof text !== "string") text = "{}";
    if (!__solusBridge) throw new Error("solus.call is not available in this run");
    if (__solusPending !== null) return __solusNever();
    const index = __solusCalls.length;
    if (index >= __solusLimit) throw new Error("solus.call limit reached: at most " + __solusLimit + " tool calls per run");
    __solusCalls.push({ tool: tool, args: text });
    if (index < __solusTable.length) return __solusDecode(__solusTable[index]);
    __solusPending = { index: index, tool: tool, args: text };
    __solusSuspend();
    return __solusNever();
  },
  require: (path) => {
    if (!(path in __solusModules)) throw new Error("solus.require: " + String(path) + " was not listed in imports");
    return __solusModules[path];
  }
});
let __solusValue;
let __solusError = null;
try {
__solusValue = await Promise.race([(async () => {
"""
    private val tail = """
})(), __solusSuspended]);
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
  error: __solusError,
  calls: __solusCalls,
  pending: __solusPending
});
})()
"""

    /**
     * The number of lines before the user's first line is reported by the prelude so error lines map back to the user
     * code. [imports] are evaluated first, each in its own function with `module` and `exports`; [results] are the
     * already resolved `solus.call` results in call order; [bridge] says whether `solus.call` may suspend the program.
     */
    fun build(code: String, imports: List<ImportedSource> = emptyList(), results: List<String> = emptyList(), bridge: Boolean = false): String {
        val resultsJson = JSONArray(results).toString()
        // Replace the last token in the text first: substituted text lands after the tokens still to be replaced.
        val filled = head.replaceFirst(RESULTS_TOKEN, resultsJson)
            .replaceFirst(BRIDGE_TOKEN, bridge.toString())
        val modules = imports.joinToString("") { lib ->
            "__solusModules[${JSONObject.quote(lib.path)}] = (() => {\nconst module = { exports: {} };\nconst exports = module.exports;\n" +
                lib.source + "\n;return module.exports;\n})();\n"
        }
        val base = filled.count { it == '\n' } + modules.count { it == '\n' }
        val prefix = filled.replaceFirst(BASE_TOKEN, base.toString()) + modules
        return prefix + code + "\n" + tail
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

    /** [steps] are the bridged `solus.call` lines; they are shown first, as log lines, so the run card lists them. */
    fun fromSandboxJson(json: String, durationMs: Long, steps: List<String> = emptyList()): String {
        val root = try { JSONObject(json) } catch (_: JSONException) {
            return render(steps, null, "Could not read JavaScript output", durationMs)
        }
        val logs = steps + root.optJSONArray("logs")?.let { array -> List(array.length()) { array.optString(it) } }.orEmpty()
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
