package com.shounak.localmeshai.ai.tools

import com.shounak.localmeshai.models.state.ToolTurnState
import org.json.JSONArray
import org.json.JSONObject

/** Three execution rounds, followed by one final answer with tool choice disabled. */
object ToolCallingLoop {
    internal const val MAX_ROUNDS = 3
    internal const val MAX_TOOL_RESULT_CHARS = 6_000
    internal const val MAX_ROUND_TOOL_CHARS = 16_000
    private const val TRUNCATION_SUFFIX = "\n…[truncated]"

    suspend fun run(
        messages: JSONArray,
        tools: List<ChatTool>,
        record: (ToolUse) -> Unit,
        checkActive: () -> Unit,
        onToolStart: () -> Unit = {},
        onStateChange: (ToolTurnState) -> Unit = {},
        authorize: suspend (toolName: String, argumentsJson: String) -> PermissionDecision =
            { _, _ -> PermissionDecision.ALLOW_ONCE },
        generate: suspend (request: String) -> JSONObject
    ): JSONObject {
        val descriptions = JSONArray().apply {
            tools.forEach { put(JSONObject().put("type", "function")
                .put("function", JSONObject(it.getToolDescriptionJsonString()))) }
        }
        val registry = tools.associateBy { it.name }
        val executedTools = mutableListOf<ToolUse>()
        try {
            for (round in 0..MAX_ROUNDS) {
                checkActive()
                onStateChange(ToolTurnState.GeneratingThought(round = round, maxRounds = MAX_ROUNDS))
                val response = generate(JSONObject().put("messages", messages).put("tools", descriptions)
                    .put("allow_calls", round < MAX_ROUNDS).toString())
                checkActive()
                val calls = response.optJSONArray("tool_calls") ?: JSONArray()
                if (calls.length() == 0) {
                    onStateChange(ToolTurnState.FinalAnswerReady(allToolsUsed = executedTools.toList()))
                    return response
                }
                if (round >= MAX_ROUNDS) {
                    // Small local models occasionally emit a trailing tool call after allow_calls=false.
                    // Surface whatever text was generated instead of throwing away the turn.
                    for (index in 0 until minOf(calls.length(), 8)) {
                        val call = calls.optJSONObject(index) ?: continue
                        val function = call.optJSONObject("function") ?: continue
                        val name = function.optString("name", "").ifBlank { "unknown" }
                        val arguments = function.opt("arguments")?.let { if (it is String) it else it.toString() }.orEmpty()
                        val ignored = ToolUse(name, arguments, "Ignored: tool-call round limit reached")
                        record(ignored)
                        executedTools.add(ignored)
                    }
                    response.remove("tool_calls")
                    onStateChange(ToolTurnState.FinalAnswerReady(allToolsUsed = executedTools.toList()))
                    return response
                }
                check(calls.length() <= 8) { "Too many tool calls in one round" }
                messages.put(response.put("role", "assistant"))
                val callNames = (0 until calls.length()).mapNotNull { calls.optJSONObject(it)?.optJSONObject("function")?.optString("name") }
                var roundCharsRemaining = MAX_ROUND_TOOL_CHARS
                for (index in 0 until calls.length()) {
                    checkActive()
                    val call = calls.getJSONObject(index)
                    val function = call.getJSONObject("function")
                    val name = function.getString("name")
                    val arguments = function.get("arguments").let { if (it is String) it else it.toString() }
                    val tool = registry[name]
                    val decision = if (tool == null) PermissionDecision.ALLOW_ONCE else {
                        if (ToolPermissionPolicy.riskOf(name) == ToolRisk.ASK) {
                            onStateChange(ToolTurnState.AwaitingPermission(round = round, toolName = name))
                        }
                        authorize(name, arguments).also { checkActive() }
                    }
                    onToolStart()
                    onStateChange(ToolTurnState.ExecutingTools(round = round, toolNames = callNames, currentTool = name))
                    val rawResult = when {
                        decision == PermissionDecision.DENY -> ToolPermissionPolicy.DENIED_RESULT
                        tool == null -> "Error: Unknown tool $name"
                        else -> tool.execute(arguments)
                    }
                    val allowed = minOf(MAX_TOOL_RESULT_CHARS, roundCharsRemaining.coerceAtLeast(0))
                    val result = when {
                        rawResult.length <= allowed -> rawResult
                        allowed <= TRUNCATION_SUFFIX.length -> TRUNCATION_SUFFIX.take(allowed)
                        else -> boundedSkillText(rawResult, allowed - TRUNCATION_SUFFIX.length) + TRUNCATION_SUFFIX
                    }
                    roundCharsRemaining = (roundCharsRemaining - result.length).coerceAtLeast(0)
                    val toolUse = ToolUse(name, arguments, result)
                    record(toolUse)
                    executedTools.add(toolUse)
                    messages.put(JSONObject().put("role", "tool").put("name", name)
                        .put("tool_call_id", call.optString("id", "")).put("content", result))
                }
                onStateChange(ToolTurnState.InjectingResults(round = round, executedTools = executedTools.toList()))
            }
            error("Tool loop did not finish")
        } catch (t: Throwable) {
            onStateChange(ToolTurnState.Aborted(reason = t.message ?: "Cancelled", toolsExecutedBeforeAbort = executedTools.toList()))
            throw t
        }
    }
}
