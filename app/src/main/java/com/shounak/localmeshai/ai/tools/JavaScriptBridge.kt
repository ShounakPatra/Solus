package com.shounak.localmeshai.ai.tools

import android.content.Context
import com.shounak.localmeshai.utils.AppSettings
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** A library source ready to be evaluated before the user code. [path] is `skill-name/lib/file.js`. */
internal data class ImportedSource(val path: String, val source: String)

/**
 * The libraries run_javascript may import: [catalog] maps each ENABLED installed skill to its package-relative
 * `lib/<file>.js` paths and [read] returns a library's text. Built by [LocalTools]; nothing else is importable.
 */
internal class JavaScriptLibraries(val catalog: Map<String, List<String>>, val read: (skill: String, path: String) -> String?) {
    /** Import specifiers such as `usb-tools/lib/serial.js`, sorted, for the tool description. */
    fun importable(): List<String> = catalog.toSortedMap().flatMap { (skill, files) -> files.sorted().map { "$skill/$it" } }
}

/** Validation of the optional `imports` argument of run_javascript. Pure Kotlin so it is unit tested on the JVM. */
internal object JavaScriptImports {
    const val MAX_IMPORTS = 8
    const val MAX_TOTAL_CHARS = 48_000
    private val FILE = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,63}\\.js")

    data class Ref(val skill: String, val file: String) {
        val path: String get() = "$skill/${SkillPackageFormat.LIB_DIR}$file"
        val packagePath: String get() = SkillPackageFormat.LIB_DIR + file
    }

    data class Request(val refs: List<Ref>, val error: String? = null)
    data class Resolved(val sources: List<ImportedSource>, val error: String? = null)

    /** Accepts exactly `skill-name/lib/file.js`: three segments, a valid skill name, a plain `.js` file name. */
    fun parsePath(path: String): Ref? {
        if (!SkillPackageFormat.isSafePath(path)) return null
        val parts = path.split('/')
        if (parts.size != 3 || parts[1] != SkillPackageFormat.LIB_DIR.trimEnd('/')) return null
        if (!SkillPackageFormat.isValidName(parts[0]) || !FILE.matches(parts[2])) return null
        return Ref(parts[0], parts[2])
    }

    /** [value] is the raw `imports` argument: absent or null means none, otherwise a list of strings. */
    fun parseRequested(value: Any?): Request {
        if (value == null || value == JSONObject.NULL) return Request(emptyList())
        val items: List<Any?> = when (value) {
            is JSONArray -> List(value.length()) { value.opt(it) }
            is List<*> -> value
            else -> return Request(emptyList(), "imports must be an array of strings")
        }
        if (items.size > MAX_IMPORTS) return Request(emptyList(), "imports can list at most $MAX_IMPORTS libraries")
        val refs = LinkedHashMap<String, Ref>()
        for (item in items) {
            val text = item as? String ?: return Request(emptyList(), "imports must be an array of strings")
            val ref = parsePath(text) ?: return Request(emptyList(), "Invalid import \"${text.take(80)}\"; use skill-name/lib/file.js")
            refs[ref.path] = ref
        }
        return Request(refs.values.toList())
    }

    /** Loads the requested libraries; only skills present in [libraries] (enabled and installed) can be imported. */
    fun resolve(refs: List<Ref>, libraries: JavaScriptLibraries): Resolved {
        val sources = ArrayList<ImportedSource>()
        var total = 0
        for (ref in refs) {
            val files = libraries.catalog[ref.skill]
                ?: return Resolved(emptyList(), "Skill \"${ref.skill}\" is not enabled or has no libraries")
            if (ref.packagePath !in files) return Resolved(emptyList(), "Library ${ref.path} does not exist")
            val text = libraries.read(ref.skill, ref.packagePath) ?: return Resolved(emptyList(), "Library ${ref.path} could not be read")
            if (text.length > SkillPackageFormat.MAX_SCRIPT_CHARS) return Resolved(emptyList(), "Library ${ref.path} is too long")
            total += text.length
            if (total > MAX_TOTAL_CHARS) return Resolved(emptyList(), "The imported libraries exceed $MAX_TOTAL_CHARS characters together")
            sources += ImportedSource(ref.path, text)
        }
        return Resolved(sources)
    }
}

/** One bridged call that has already run: its arguments as the program serialised them, and the result text. */
internal data class BridgeStep(val tool: String, val argsJson: String, val result: String)

internal sealed interface ReplayOutcome {
    /** The program ran to its end; [json] is the sandbox output for [JavaScriptRunReport]. */
    data class Finished(val json: String) : ReplayOutcome
    /** The program stopped at a `solus.call` that has no result yet. */
    data class Pending(val index: Int, val tool: String, val argsJson: String) : ReplayOutcome
    data class Failed(val message: String) : ReplayOutcome
}

/**
 * Deterministic replay for `solus.call`. The sandbox has no synchronous host callbacks, so the program is evaluated
 * with the results collected so far; at the first call without a result it stops and reports `pending`. Kotlin runs
 * that tool, appends the result and evaluates the program again from the start. Every run reports the calls it made,
 * which [interpret] compares with the ones already executed to detect code that does not replay identically.
 */
internal object JavaScriptReplay {
    const val MAX_CALLS = 8
    const val MAX_RESULT_CHARS = 16_000
    private const val STEP_ARGS_CHARS = 80
    private const val STEP_STATUS_CHARS = 100

    fun interpret(json: String, done: List<BridgeStep>): ReplayOutcome {
        val root = try { JSONObject(json) } catch (_: JSONException) { return ReplayOutcome.Finished(json) }
        val calls = root.optJSONArray("calls") ?: JSONArray()
        for (index in done.indices) {
            val expected = done[index]
            val call = calls.optJSONObject(index)
                ?: return ReplayOutcome.Failed(diverged(index, "${expected.tool}(${expected.argsJson.take(STEP_ARGS_CHARS)})", "no call"))
            val tool = call.optString("tool")
            val args = call.optString("args")
            if (tool != expected.tool || args != expected.argsJson) {
                return ReplayOutcome.Failed(diverged(index, "${expected.tool}(${expected.argsJson.take(STEP_ARGS_CHARS)})",
                    "$tool(${args.take(STEP_ARGS_CHARS)})"))
            }
        }
        val pending = root.optJSONObject("pending") ?: return ReplayOutcome.Finished(json)
        val index = pending.optInt("index", -1)
        if (index != done.size) {
            return ReplayOutcome.Failed("Replay diverged: expected call ${done.size + 1} but the code stopped at call ${index + 1}. " + DETERMINISM_HINT)
        }
        if (index >= MAX_CALLS) return ReplayOutcome.Failed("solus.call limit reached: at most $MAX_CALLS tool calls per run")
        val tool = pending.optString("tool")
        if (tool.isEmpty()) return ReplayOutcome.Failed("solus.call needs a tool name")
        return ReplayOutcome.Pending(index, tool, pending.optString("args", "{}"))
    }

    private const val DETERMINISM_HINT = "The code runs again from the start after every solus.call, so it must make the same calls " +
        "in the same order; avoid Math.random and Date.now when choosing what to call."

    private fun diverged(index: Int, expected: String, actual: String) =
        "Replay diverged at solus.call ${index + 1}: expected $expected but the code made $actual. $DETERMINISM_HINT"

    /** The visible line for one finished step, such as `step 1: usb_serial_write({"data":"hi"}) → ok`. */
    fun stepLine(number: Int, tool: String, argsJson: String, result: String): String {
        val args = argsJson.replace("\r", " ").replace("\n", " ")
        val shown = if (args.length > STEP_ARGS_CHARS) args.take(STEP_ARGS_CHARS) + "…" else args
        return "step $number: $tool($shown) → ${status(result)}"
    }

    internal fun status(result: String): String {
        val text = result.trim()
        if (text.contains("\"denied_by_user\"")) return "denied by user"
        if (text.startsWith("Error")) return "error: " + text.removePrefix("Error:").trim().replace('\n', ' ').take(STEP_STATUS_CHARS)
        if (text.startsWith("{")) {
            val parsed = try { JSONObject(text) } catch (_: JSONException) { null }
            if (parsed != null && parsed.optString("status") == "error") {
                return "error: " + parsed.optString("message").replace('\n', ' ').take(STEP_STATUS_CHARS)
            }
        }
        return "ok"
    }

    fun clip(result: String): String =
        if (result.length <= MAX_RESULT_CHARS) result else result.take(MAX_RESULT_CHARS) + "…[truncated]"
}

/**
 * Lets sandboxed code use other tools. [lookup] returns only tools that are currently enabled and exposed to this
 * chat; [authorize] is the same permission path [ToolCallingLoop] uses, so ASK tools show their card. run_javascript
 * itself is never reachable, which rules out recursion.
 */
internal class ToolBridge(
    private val lookup: (String) -> ChatTool?,
    private val authorize: suspend (toolName: String, argumentsJson: String) -> PermissionDecision
) {
    suspend fun call(tool: String, argsJson: String): String {
        if (tool == JavaScriptTool.NAME) return "Error: run_javascript cannot be called from solus.call"
        val target = lookup(tool) ?: return "Error: Tool \"${tool.take(60)}\" is not enabled in this chat"
        if (authorize(tool, argsJson) != PermissionDecision.ALLOW_ONCE) return ToolPermissionPolicy.DENIED_RESULT
        return try {
            JavaScriptReplay.clip(target.execute(argsJson))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            "Error: ${tool.take(60)} failed: ${failure.message?.take(160) ?: "unknown error"}"
        }
    }
}

/** Builds the suspending authorizer [ToolBridge] needs from the app settings and the permission broker. */
internal object ToolBridgeAuthorizer {
    /** Refuses every call (DENY) while "Ask before sensitive tools" is off, so the bridge never bypasses cards. */
    fun create(context: Context, chatId: () -> String): suspend (String, String) -> PermissionDecision = { toolName, argumentsJson ->
        if (!AppSettings.getInstance(context).settings.value.askBeforeSensitiveTools) PermissionDecision.DENY
        else ToolPermissionBroker.authorize(
            chatId = chatId(),
            toolName = toolName,
            argumentsJson = argumentsJson,
            askEnabled = true,
            isPreApproved = { McpToolRegistry.isPreApproved(it) },
            endpointLookup = { tool, args -> McpToolRegistry.endpointForTool(tool, args) }
        )
    }
}
