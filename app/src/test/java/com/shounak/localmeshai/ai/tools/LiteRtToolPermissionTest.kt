package com.shounak.localmeshai.ai.tools

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class LiteRtToolPermissionTest {
    private class FakeTool(override val name: String) : ChatTool {
        var executions = 0
        override fun getToolDescriptionJsonString(): String =
            """{"name":"$name","description":"fake","parameters":{"type":"object","properties":{}}}"""
        override fun execute(paramsJsonString: String): String { executions++; return "ran" }
    }

    private fun gate(decision: PermissionDecision, seen: MutableList<String> = mutableListOf()) =
        LiteRtToolPermission.blocking(isMainThread = { false }) { name, _ -> seen.add(name); decision }

    @Test fun allowExecutesTool() {
        val tool = FakeTool("web_search")
        val recorder = ToolUseRecorder()
        assertEquals("ran", recorder.recording(tool, gate(PermissionDecision.ALLOW_ONCE)).execute("{}"))
        assertEquals(1, tool.executions)
    }

    @Test fun denyReturnsDeniedResultWithoutExecuting() {
        val tool = FakeTool("web_search")
        val recorder = ToolUseRecorder()
        val result = recorder.recording(tool, gate(PermissionDecision.DENY)).execute("{}")
        assertEquals(ToolPermissionPolicy.DENIED_RESULT, result)
        assertEquals(0, tool.executions)
        assertEquals(ToolPermissionPolicy.DENIED_RESULT, recorder.snapshot().single().result)
    }

    @Test fun noAuthorizerKeepsOldBehaviour() {
        val tool = FakeTool("calculator")
        assertEquals("ran", ToolUseRecorder().recording(tool).execute("{}"))
        assertEquals(1, tool.executions)
    }

    @Test fun mainThreadFailsClosed() {
        val tool = FakeTool("web_search")
        val deny = LiteRtToolPermission.blocking(isMainThread = { true }) { _, _ -> PermissionDecision.ALLOW_ONCE }
        assertEquals(ToolPermissionPolicy.DENIED_RESULT, ToolUseRecorder().recording(tool, deny).execute("{}"))
        assertEquals(0, tool.executions)
    }

    @Test fun cancelAllDeniesBlockedWorkerThroughBroker() {
        ToolPermissionBroker.cancelAll(); ToolPermissionBroker.forgetChat()
        val tool = FakeTool("web_search")
        val auth = LiteRtToolPermission.blocking(isMainThread = { false }) { name, args ->
            ToolPermissionBroker.authorize("chat", name, args, askEnabled = true)
        }
        var result: String? = null
        val done = CountDownLatch(1)
        val worker = Thread { result = ToolUseRecorder().recording(tool, auth).execute("{}"); done.countDown() }
        worker.start()
        runBlocking {
            val deadline = System.currentTimeMillis() + 5000
            while (ToolPermissionBroker.pending.value == null && System.currentTimeMillis() < deadline) kotlinx.coroutines.delay(10)
        }
        assertTrue(ToolPermissionBroker.pending.value != null)
        ToolPermissionBroker.cancelAll()
        assertTrue(done.await(5, TimeUnit.SECONDS))
        assertEquals(ToolPermissionPolicy.DENIED_RESULT, result)
        assertEquals(0, tool.executions)
    }

    @Test fun userAllowAnswersBlockedWorker() {
        ToolPermissionBroker.cancelAll(); ToolPermissionBroker.forgetChat()
        val tool = FakeTool("web_search")
        val auth = LiteRtToolPermission.blocking(isMainThread = { false }) { name, args ->
            ToolPermissionBroker.authorize("chat", name, args, askEnabled = true)
        }
        var result: String? = null
        val done = CountDownLatch(1)
        Thread { result = ToolUseRecorder().recording(tool, auth).execute("{}"); done.countDown() }.start()
        runBlocking {
            val deadline = System.currentTimeMillis() + 5000
            while (ToolPermissionBroker.pending.value == null && System.currentTimeMillis() < deadline) kotlinx.coroutines.delay(10)
            ToolPermissionBroker.answer(checkNotNull(ToolPermissionBroker.pending.value).id, PermissionDecision.ALLOW_ONCE)
        }
        assertTrue(done.await(5, TimeUnit.SECONDS))
        assertEquals("ran", result)
    }
}
