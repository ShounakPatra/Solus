package com.shounak.localmeshai.ai.tools

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ToolPermissionTest {
    private class FakeTool(override val name: String) : ChatTool {
        var executions = 0
        override fun getToolDescriptionJsonString(): String =
            """{"name":"$name","description":"fake","parameters":{"type":"object","properties":{}}}"""
        override fun execute(paramsJsonString: String): String { executions++; return "ran" }
    }

    private fun toolCall(name: String) = JSONObject(
        """{"role":"assistant","content":"","tool_calls":[{"id":"call_1","type":"function","function":{"name":"$name","arguments":"{}"}}]}"""
    )

    @Before fun reset() { ToolPermissionBroker.cancelAll(); ToolPermissionBroker.forgetChat() }

    @Test fun classifiesRisk() {
        assertEquals(ToolRisk.ASK, ToolPermissionPolicy.riskOf(JavaScriptTool.NAME))
        assertEquals(ToolRisk.ASK, ToolPermissionPolicy.riskOf(ImageGenerationTool.NAME))
        assertEquals(ToolRisk.ASK, ToolPermissionPolicy.riskOf("web_search"))
        assertEquals(ToolRisk.ASK, ToolPermissionPolicy.riskOf("mcp_server_do_thing"))
        assertEquals(ToolRisk.SAFE, ToolPermissionPolicy.riskOf("calculator"))
        assertEquals(ToolRisk.SAFE, ToolPermissionPolicy.riskOf("get_current_datetime"))
        assertEquals(ToolRisk.SAFE, ToolPermissionPolicy.riskOf("convert_units"))
        assertEquals(ToolRisk.SAFE, ToolPermissionPolicy.riskOf("text_statistics"))
        assertEquals(ToolRisk.SAFE, ToolPermissionPolicy.riskOf("search_documents"))
    }

    @Test fun previewIsTruncated() {
        val long = "x".repeat(2000)
        assertEquals(ToolPermissionPolicy.PREVIEW_LIMIT + 1, ToolPermissionPolicy.preview(long).length)
        assertEquals("{}", ToolPermissionPolicy.preview("{}"))
    }

    @Test fun safeToolExecutesWithoutAsking() = runBlocking<Unit> {
        val tool = FakeTool("calculator")
        var rounds = 0
        // A prompt would suspend forever here, so the timeout proves SAFE tools are never asked.
        withTimeout(2_000) {
            ToolCallingLoop.run(JSONArray(), listOf(tool), {}, {}, authorize = { name, args ->
                ToolPermissionBroker.authorize("chat", name, args, askEnabled = true)
            }) {
                if (rounds++ == 0) toolCall("calculator") else JSONObject().put("content", "done")
            }
        }
        assertEquals(1, tool.executions)
        assertNull(ToolPermissionBroker.pending.value)
    }

    @Test fun denyPreventsExecutionAndFeedsDeniedJson() = runBlocking<Unit> {
        val tool = FakeTool("web_search")
        var rounds = 0
        var fed: String? = null
        ToolCallingLoop.run(JSONArray(), listOf(tool), {}, {}, authorize = { _, _ -> PermissionDecision.DENY }) { request ->
            if (rounds++ == 0) toolCall("web_search") else {
                fed = JSONObject(request).getJSONArray("messages").getJSONObject(1).getString("content")
                JSONObject().put("content", "done")
            }
        }
        assertEquals(0, tool.executions)
        assertEquals("denied_by_user", JSONObject(fed!!).getString("status"))
    }

    @Test fun allowOnceExecutes() = runBlocking<Unit> {
        val tool = FakeTool("web_search")
        var rounds = 0
        val uses = mutableListOf<ToolUse>()
        ToolCallingLoop.run(JSONArray(), listOf(tool), uses::add, {}, authorize = { _, _ -> PermissionDecision.ALLOW_ONCE }) {
            if (rounds++ == 0) toolCall("web_search") else JSONObject().put("content", "done")
        }
        assertEquals(1, tool.executions)
        assertEquals("ran", uses.single().result)
    }

    @Test fun brokerWaitsForAnswerAndRemembersAlwaysPerChat() = runBlocking<Unit> {
        val first = async(Dispatchers.Default) { ToolPermissionBroker.authorize("chatA", "web_search", "{\"query\":\"x\"}", true) }
        val pending = withTimeout(2_000) { waitForPending() }
        assertEquals("web_search", pending.toolName)
        ToolPermissionBroker.answer(pending.id, PermissionDecision.ALLOW_ALWAYS_THIS_CHAT)
        assertEquals(PermissionDecision.ALLOW_ONCE, first.await())
        assertNull(ToolPermissionBroker.pending.value)
        // Same chat: no prompt. Other chat: forgotten.
        assertEquals(PermissionDecision.ALLOW_ONCE, ToolPermissionBroker.authorize("chatA", "web_search", "{}", true))
        assertTrue(ToolPermissionBroker.isAlwaysAllowed("chatA", "web_search"))
        assertFalse(ToolPermissionBroker.isAlwaysAllowed("chatB", "web_search"))
    }

    @Test fun settingOffAllowsEverythingWithoutPrompt() = runBlocking<Unit> {
        assertEquals(PermissionDecision.ALLOW_ONCE,
            ToolPermissionBroker.authorize("chat", JavaScriptTool.NAME, "{}", askEnabled = false))
        assertNull(ToolPermissionBroker.pending.value)
    }

    @Test fun cancelAllDeniesPendingAndClearsCard() = runBlocking<Unit> {
        val waiting = async(Dispatchers.Default) { ToolPermissionBroker.authorize("chat", "web_search", "{}", true) }
        withTimeout(2_000) { waitForPending() }
        ToolPermissionBroker.cancelAll()
        assertEquals(PermissionDecision.DENY, waiting.await())
        assertNull(ToolPermissionBroker.pending.value)
    }

    private suspend fun waitForPending(): ToolPermissionRequest {
        while (true) {
            ToolPermissionBroker.pending.value?.let { return it }
            kotlinx.coroutines.delay(5)
        }
    }
}
