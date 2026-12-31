package com.shounak.localmeshai.ai.tools

import com.google.ai.edge.litertlm.OpenApiTool
import org.json.JSONObject
import java.time.Clock
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/** Backend-independent schema and execution contract; no annotation/reflection discovery. */
interface ChatTool : OpenApiTool {
    val name: String
}

data class ToolUse(val name: String, val arguments: String, val result: String)

class CalculatorTool : ChatTool {
    override val name: String = "calculator"
    override fun getToolDescriptionJsonString(): String = """{"name":"calculator","description":"Evaluate arithmetic.","parameters":{"type":"object","properties":{"expression":{"type":"string","description":"Math expression"}},"required":["expression"],"additionalProperties":false}}"""
    override fun execute(paramsJsonString: String): String = try {
        val params = JSONObject(paramsJsonString)
        val expression = params.opt("expression")
        if (expression !is String) "Error: expression must be a string"
        else CalculatorEvaluator.evaluate(expression)
    } catch (_: org.json.JSONException) { "Error: Invalid JSON arguments" }
}

class CurrentDateTimeTool(private val clock: Clock? = null) : ChatTool {
    override val name: String = "get_current_datetime"
    override fun getToolDescriptionJsonString(): String = """{"name":"get_current_datetime","description":"Get local date/time.","parameters":{"type":"object","properties":{},"additionalProperties":false}}"""
    override fun execute(paramsJsonString: String): String {
        try { JSONObject(paramsJsonString) } catch (_: org.json.JSONException) { return "Error: Invalid JSON arguments" }
        val now = ZonedDateTime.now(clock ?: Clock.systemDefaultZone())
        return JSONObject().put("datetime", now.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME))
            .put("date", now.toLocalDate().toString()).put("time", now.toLocalTime().toString())
            .put("weekday", now.dayOfWeek.toString()).put("timezone", now.zone.id)
            .put("utc_offset", now.offset.id).toString()
    }
}

class WebSearchTool(
    private val context: android.content.Context? = null,
    private val isCancelled: () -> Boolean = { false }
) : ChatTool {
    override val name: String = "web_search"
    override fun getToolDescriptionJsonString(): String = """{"name":"web_search","description":"Search the web for live info/facts.","parameters":{"type":"object","properties":{"query":{"type":"string","description":"Search query"}},"required":["query"],"additionalProperties":false}}"""
    override fun execute(paramsJsonString: String): String = try {
        if (isCancelled()) "Error: cancelled"
        else {
            val params = JSONObject(paramsJsonString)
            val query = params.optString("query").trim()
            if (query.isBlank()) "Error: query cannot be blank"
            else kotlinx.coroutines.runBlocking(kotlinx.coroutines.Dispatchers.IO) {
                val settings = context?.let { com.shounak.localmeshai.utils.AppSettings.getInstance(it).settings.value }
                val provider = settings?.webSearchProvider ?: "Auto"
                val braveKey = settings?.braveApiKey ?: ""
                val tavilyKey = settings?.tavilyApiKey ?: ""
                DuckDuckGoSearchEngine.searchWithProvider(
                    query = query,
                    provider = provider,
                    braveApiKey = braveKey,
                    tavilyApiKey = tavilyKey
                ).toJsonString()
            }
        }
    } catch (_: org.json.JSONException) { "Error: Invalid JSON arguments" }
    catch (e: Exception) { "Error: Web search failed: ${e.message?.take(180) ?: "Unknown error"}" }
}

/**
 * SDK callbacks can execute on worker threads. Snapshot copies never expose mutable state.
 *
 * With automatic tool calling the SDK chains calls on its own, so tool output could keep driving
 * further calls. [clear] starts a request; after [maxCallsPerRequest] executions in it every
 * further call is refused without running, and the model is told to answer instead.
 */
class ToolUseRecorder(private val maxCallsPerRequest: Int = MAX_CALLS_PER_REQUEST) {
    @Volatile var onProgress: (() -> Unit)? = null
    private val uses = mutableListOf<ToolUse>()
    private var attempts = 0
    @Synchronized fun add(use: ToolUse) { if (uses.size < 128) uses.add(use.copy(arguments = use.arguments.take(32768), result = use.result.take(32768))) }
    @Synchronized fun clear() { uses.clear(); attempts = 0 }
    @Synchronized fun snapshot(): List<ToolUse> = uses.toList()
    @Synchronized private fun admit(): Boolean = ++attempts <= maxCallsPerRequest
    /**
     * [authorize] gates ASK tools on the SDK's automatic tool calling, which would otherwise run them without a card.
     * It is called on the SDK's worker thread before [ChatTool.execute]; anything but ALLOW_ONCE returns
     * [ToolPermissionPolicy.DENIED_RESULT] without executing. See [LiteRtToolPermission.blocking].
     */
    fun recording(delegate: ChatTool, authorize: ((toolName: String, argumentsJson: String) -> PermissionDecision)? = null): OpenApiTool = object : OpenApiTool {
        override fun getToolDescriptionJsonString(): String = delegate.getToolDescriptionJsonString()
        override fun execute(paramsJsonString: String): String {
            if (!admit()) {
                add(ToolUse(delegate.name, paramsJsonString, CALL_LIMIT_RESULT))
                return CALL_LIMIT_RESULT
            }
            if (authorize != null && authorize(delegate.name, paramsJsonString) != PermissionDecision.ALLOW_ONCE) {
                add(ToolUse(delegate.name, paramsJsonString, ToolPermissionPolicy.DENIED_RESULT))
                return ToolPermissionPolicy.DENIED_RESULT
            }
            onProgress?.invoke()
            try {
                val result = delegate.execute(paramsJsonString)
                add(ToolUse(delegate.name, paramsJsonString, result))
                return result
            } finally { onProgress?.invoke() }
        }
    }

    companion object {
        /** Matches [ToolCallingLoop]'s bound in spirit: a few rounds, never an unbounded chain. */
        const val MAX_CALLS_PER_REQUEST = 12
        const val CALL_LIMIT_RESULT = "Error: Tool call limit reached for this answer. Do not call more tools; answer with the results you already have."
    }
}

/**
 * Builds a compact, tool-free follow-up prompt so small quantized models that stop early
 * after a tool call can synthesize a direct final answer without re-running tools.
 */
fun buildToolSynthesisPrompt(
    userPrompt: String,
    uses: List<ToolUse>,
    maxTotalChars: Int = 2_600
): String {
    val cleanUserPrompt = userPrompt.trim().take(600)
    val resultsBlock = buildString {
        var remaining = maxTotalChars.coerceAtLeast(200)
        for (use in uses) {
            if (remaining <= 0) break
            val header = "[${use.name}]\n"
            val perResultLimit = (remaining - header.length).coerceAtMost(1_400)
            if (perResultLimit <= 20) break
            val compactResult = use.result.trim().let { raw ->
                if (raw.length <= perResultLimit) raw
                else raw.take(perResultLimit - 1).trimEnd() + "…"
            }
            if (compactResult.isBlank()) continue
            append(header)
            append(compactResult)
            append("\n\n")
            remaining -= header.length + compactResult.length + 2
        }
    }.trim()
    return buildString {
        append("Using the tool results below, provide a concise, direct final answer to the user's request. Do not call any tools.")
        if (cleanUserPrompt.isNotBlank()) {
            append("\n\nUser request: ")
            append(cleanUserPrompt)
        }
        if (resultsBlock.isNotBlank()) {
            append("\n\nTool results:\n")
            append(resultsBlock)
        }
    }
}

/**
 * Formats already-executed tool outputs as readable Markdown so the user never hits
 * a dead-end "finished without an answer" error when a model fails to synthesize prose.
 */
fun formatToolResultFallback(uses: List<ToolUse>): String {
    if (uses.isEmpty()) return ""
    val sections = mutableListOf<String>()
    for (use in uses) {
        val raw = use.result.trim()
        if (raw.isBlank() || raw == "Error: cancelled" || raw == ToolUseRecorder.CALL_LIMIT_RESULT) continue
        if (use.name == "web_search" && raw.startsWith("{")) {
            val formatted = runCatching { formatWebSearchFallback(raw) }.getOrNull()
            if (!formatted.isNullOrBlank()) {
                sections.add(formatted)
                continue
            }
        }
        if (raw.startsWith("Error:")) {
            sections.add("I ran **${use.name}**, but it returned an error: ${raw.removePrefix("Error:").trim()}")
        } else {
            val preview = if (raw.length <= 1_800) raw else raw.take(1_799).trimEnd() + "…"
            sections.add("**${use.name}:**\n$preview")
        }
    }
    return sections.joinToString("\n\n")
}

private fun formatWebSearchFallback(json: String): String {
    val root = JSONObject(json)
    val query = root.optString("query").trim()
    val note = root.optString("note").trim()
    val results = root.optJSONArray("results")
    if (results == null || results.length() == 0) {
        val base = if (query.isNotBlank()) {
            "No web search results found for \"$query\"."
        } else {
            "No web search results found."
        }
        return if (note.isNotBlank()) "$base\n\n$note" else base
    }
    return buildString {
        if (query.isNotBlank()) {
            append("Here are the web search results for \"$query\":\n\n")
        } else {
            append("Here are the web search results:\n\n")
        }
        val count = results.length().coerceAtMost(6)
        for (i in 0 until count) {
            val item = results.optJSONObject(i) ?: continue
            val title = item.optString("title").trim().ifBlank { "Result ${i + 1}" }
            val snippet = item.optString("snippet").trim()
            val url = item.optString("url").trim()
            val isSafeUrl = url.startsWith("https://", ignoreCase = true) || url.startsWith("http://", ignoreCase = true)
            if (isSafeUrl) {
                append("${i + 1}. **[$title]($url)**\n")
            } else {
                append("${i + 1}. **$title**\n")
            }
            if (snippet.isNotBlank()) {
                append("   $snippet\n")
            }
            if (i < count - 1) append("\n")
        }
        if (note.isNotBlank()) {
            append("\nNote: $note")
        }
    }.trimEnd()
}
