package com.shounak.localmeshai.ai.tools

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class JavaScriptToolTest {
    @Test fun programKeepsUserCodeVerbatimAndReportsItsLineBase() {
        val code = "const total = 2 + 2;\nconsole.log('total', total);\nreturn total;"
        val script = JavaScriptProgram.build(code)
        assertTrue(script.contains(code))
        assertTrue(script.substringBefore(code).endsWith("\n"))
        val base = Regex("const __solusBase = (\\d+);").find(script)!!.groupValues[1].toInt()
        assertEquals(script.substringBefore(code).count { it == '\n' }, base)
        assertFalse(script.contains("__SOLUS_BASE__"))
    }

    @Test fun programCapturesConsoleAndAwaitsUserCodeInsideAnAsyncFunction() {
        val script = JavaScriptProgram.build("return 1;")
        listOf("console = {", "log:", "info:", "warn:", "error:", "JSON.stringify", "await Promise.race([(async () => {", "__solusCaught")
            .forEach { assertTrue(it, script.contains(it)) }
        assertTrue(script.trimStart().startsWith("(async () => {"))
        assertTrue(script.trimEnd().endsWith("})()"))
    }

    @Test fun codeLengthGuardRejectsBlankAndOversizedCode() {
        assertNotNull(JavaScriptTool.validateCode(""))
        assertNotNull(JavaScriptTool.validateCode("   \n"))
        assertNull(JavaScriptTool.validateCode("a".repeat(JavaScriptTool.MAX_CODE_CHARS)))
        assertNotNull(JavaScriptTool.validateCode("a".repeat(JavaScriptTool.MAX_CODE_CHARS + 1)))
    }

    @Test fun schemaIsAValidToolDefinitionRequiringCode() {
        val json = JSONObject(JavaScriptTool.schemaJson())
        assertEquals("run_javascript", json.getString("name"))
        assertEquals(JavaScriptTool.NAME, json.getString("name"))
        val description = json.getString("description")
        assertTrue(description.contains("console.log"))
        assertTrue(description.contains("return"))
        val parameters = json.getJSONObject("parameters")
        assertEquals("object", parameters.getString("type"))
        assertEquals(listOf("code"), (0 until parameters.getJSONArray("required").length()).map { parameters.getJSONArray("required").getString(it) })
        assertEquals("string", parameters.getJSONObject("properties").getJSONObject("code").getString("type"))
        assertFalse(parameters.getBoolean("additionalProperties"))
    }

    @Test fun sandboxSuccessRendersLogsResultAndTiming() {
        val text = JavaScriptRunReport.fromSandboxJson("""{"logs":["step one","step two"],"result":"42","error":null}""", 17)
        val parsed = JavaScriptRunReport.parse(text)!!
        assertEquals(listOf("step one", "step two"), parsed.logs)
        assertEquals("42", parsed.result)
        assertNull(parsed.error)
        assertEquals(17L, parsed.durationMs)
        assertTrue(text.endsWith("time: 17 ms"))
    }

    @Test fun sandboxErrorKeepsNameMessageAndLine() {
        val json = """{"logs":["before"],"result":null,"error":{"name":"TypeError","message":"nope","line":3}}"""
        val parsed = JavaScriptRunReport.parse(JavaScriptRunReport.fromSandboxJson(json, 4))!!
        assertEquals(listOf("before"), parsed.logs)
        assertNull(parsed.result)
        assertEquals("TypeError: nope (line 3)", parsed.error)
    }

    @Test fun errorWithoutLineOmitsLineSuffix() {
        val json = """{"logs":[],"result":null,"error":{"name":"RangeError","message":"bad","line":null}}"""
        assertEquals("RangeError: bad", JavaScriptRunReport.parse(JavaScriptRunReport.fromSandboxJson(json, 1))!!.error)
    }

    @Test fun logLinesWithNewlinesOrResultPrefixesStayDistinctFromTheResult() {
        val text = JavaScriptRunReport.render(listOf("line1\nline2", "result: 99"), "1", null, 2)
        val parsed = JavaScriptRunReport.parse(text)!!
        assertEquals(listOf("line1\\nline2", "result: 99"), parsed.logs)
        assertEquals("1", parsed.result)
    }

    @Test fun outputIsCappedAndReportsOmittedLogs() {
        val logs = List(200) { "x".repeat(900) }
        val text = JavaScriptRunReport.render(logs, "r".repeat(5_000), null, 5)
        assertTrue(text.length <= JavaScriptRunReport.MAX_OUTPUT_CHARS)
        val parsed = JavaScriptRunReport.parse(text)!!
        assertTrue(parsed.logs.size in 1 until 200)
        assertTrue(text.contains("more log lines omitted"))
        assertEquals(2_000, parsed.result!!.length)
        assertEquals(5L, parsed.durationMs)
    }

    @Test fun timeoutIsReportedAsAnErrorWithItsDuration() {
        val parsed = JavaScriptRunReport.parse(JavaScriptRunReport.render(emptyList(), null, JavaScriptRunReport.TIMEOUT_MESSAGE, 5_003))!!
        assertEquals("Timed out after 5 s", parsed.error)
        assertEquals(5_003L, parsed.durationMs)
    }

    @Test fun unreadableSandboxOutputBecomesAnError() {
        val parsed = JavaScriptRunReport.parse(JavaScriptRunReport.fromSandboxJson("not json", 2))!!
        assertEquals("Could not read JavaScript output", parsed.error)
    }

    @Test fun plainToolErrorsAreNotParsedAsRuns() {
        assertNull(JavaScriptRunReport.parse("Error: JavaScript sandbox not available on this device"))
    }
}
