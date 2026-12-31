package com.shounak.localmeshai.ai.tools

import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ToolCallingLoopTest {
    @Test fun toolProgressOnlyStartsWhenAnActualCallIsExecuted() = runBlocking<Unit> {
        var starts = 0
        ToolCallingLoop.run(JSONArray(), emptyList(), {}, {}, onToolStart = { starts++ }) {
            JSONObject().put("content", "Hello")
        }
        assertEquals(0, starts)
        var rounds = 0
        ToolCallingLoop.run(JSONArray(), listOf(CalculatorTool()), {}, {}, onToolStart = { starts++ }) {
            if (rounds++ == 0) call() else JSONObject().put("content", "done")
        }
        assertEquals(1, starts)
    }

    private fun call(name: String = "calculator") = JSONObject("""{"role":"assistant","content":"","tool_calls":[{"id":"call_1","type":"function","function":{"name":"$name","arguments":"{\"expression\":\"17.5*23\"}"}}]}""")

    @Test fun executesAndFeedsResultBeforeFinalAnswer() = runBlocking<Unit> {
        val uses = mutableListOf<ToolUse>()
        var generations = 0
        val answer = ToolCallingLoop.run(JSONArray(), listOf(CalculatorTool()), uses::add, {}) { request ->
            val json = JSONObject(request)
            if (generations++ == 0) call() else {
                val messages = json.getJSONArray("messages")
                assertEquals("assistant", messages.getJSONObject(0).getString("role"))
                assertEquals("call_1", messages.getJSONObject(1).getString("tool_call_id"))
                assertEquals("402.5", messages.getJSONObject(1).getString("content"))
                JSONObject().put("content", "402.5")
            }
        }
        assertEquals("402.5", answer.getString("content"))
        assertEquals(1, uses.size)
    }
    @Test fun capsExecutionAndDisablesCallsOnLastGeneration() = runBlocking<Unit> {
        var executions = 0
        var generations = 0
        ToolCallingLoop.run(JSONArray(), listOf(CalculatorTool()), { executions++ }, {}) { request ->
            generations++
            if (JSONObject(request).getBoolean("allow_calls")) call() else JSONObject().put("content", "done")
        }
        assertEquals(3, executions)
        assertEquals(4, generations)
    }
    @Test fun unknownToolIsReturnedAsError() = runBlocking<Unit> {
        var rounds = 0
        ToolCallingLoop.run(JSONArray(), emptyList(), {}, {}) { request ->
            if (rounds++ == 0) call("unknown") else {
                assertTrue(JSONObject(request).getJSONArray("messages").getJSONObject(1)
                    .getString("content").startsWith("Error: Unknown tool"))
                JSONObject().put("content", "done")
            }
        }
    }
    @Test fun cancelledRequestDoesNotExecuteTools() = runBlocking<Unit> {
        var checks = 0
        var executions = 0
        try {
            ToolCallingLoop.run(JSONArray(), listOf(CalculatorTool()), { executions++ }, {
                if (++checks == 2) throw kotlinx.coroutines.CancellationException("cancelled")
            }) { call() }
            fail("Cancellation must propagate")
        } catch (_: kotlinx.coroutines.CancellationException) { }
        assertEquals(0, executions)
    }

    @Test fun terminalRoundTrailingToolCallDegradesGracefullyWithoutThrowing() = runBlocking<Unit> {
        val uses = mutableListOf<ToolUse>()
        var generations = 0
        val answer = ToolCallingLoop.run(JSONArray(), listOf(CalculatorTool()), uses::add, {}) { request ->
            generations++
            if (JSONObject(request).getBoolean("allow_calls")) {
                call()
            } else {
                // Noncompliant small local model emits tool_calls even with allow_calls=false
                JSONObject("""{"role":"assistant","content":"Final text kept","tool_calls":[{"id":"call_extra","type":"function","function":{"name":"calculator","arguments":"{\"expression\":\"2+2\"}"}}]}""")
            }
        }
        assertEquals(4, generations)
        assertEquals("Final text kept", answer.getString("content"))
        assertFalse(answer.has("tool_calls"))
        assertEquals(4, uses.size)
        assertEquals("Ignored: tool-call round limit reached", uses.last().result)
    }

    @Test fun toolResultsAreTruncatedPerResultAndPerRound() = runBlocking<Unit> {
        val hugePayload = "A".repeat(10_000)
        val bigTool = object : ChatTool {
            override val name = "big_search"
            override fun getToolDescriptionJsonString() = """{"name":"big_search","description":"returns big text","parameters":{"type":"object","properties":{}}}"""
            override fun execute(paramsJsonString: String) = hugePayload
        }
        val uses = mutableListOf<ToolUse>()
        var rounds = 0
        var injectedMessages = JSONArray()
        ToolCallingLoop.run(JSONArray(), listOf(bigTool), uses::add, {}) { request ->
            if (rounds++ == 0) {
                val calls = JSONArray()
                repeat(4) { i ->
                    calls.put(JSONObject().put("id", "c$i").put("type", "function")
                        .put("function", JSONObject().put("name", "big_search").put("arguments", "{}")))
                }
                JSONObject().put("role", "assistant").put("content", "").put("tool_calls", calls)
            } else {
                injectedMessages = JSONObject(request).getJSONArray("messages")
                JSONObject().put("content", "done")
            }
        }
        val toolContents = (0 until injectedMessages.length())
            .map { injectedMessages.getJSONObject(it) }
            .filter { it.optString("role") == "tool" }
            .map { it.getString("content") }
        assertEquals(4, toolContents.size)
        assertTrue(toolContents.all { it.length <= ToolCallingLoop.MAX_TOOL_RESULT_CHARS })
        assertTrue(toolContents.sumOf { it.length } <= ToolCallingLoop.MAX_ROUND_TOOL_CHARS)
        assertTrue(toolContents.first().endsWith("[truncated]"))
    }
}
