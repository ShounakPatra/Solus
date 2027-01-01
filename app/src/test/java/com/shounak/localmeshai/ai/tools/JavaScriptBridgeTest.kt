package com.shounak.localmeshai.ai.tools

import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class JavaScriptBridgeTest {
    private fun output(calls: List<Pair<String, String>>, pending: Triple<Int, String, String>? = null, error: String? = null): String {
        val root = JSONObject().put("logs", JSONArray()).put("result", "ok")
            .put("error", error?.let { JSONObject().put("name", "Error").put("message", it) } ?: JSONObject.NULL)
            .put("calls", JSONArray(calls.map { JSONObject().put("tool", it.first).put("args", it.second) }))
        if (pending != null) root.put("pending", JSONObject().put("index", pending.first).put("tool", pending.second).put("args", pending.third))
        else root.put("pending", JSONObject.NULL)
        return root.toString()
    }

    private fun step(tool: String, args: String = "{}", result: String = "{}") = BridgeStep(tool, args, result)

    // --- replay marker parsing ---

    @Test fun pendingMarkerIsParsedWithIndexToolAndArguments() {
        val json = output(listOf("usb_serial_open" to """{"device":"2341:0043"}"""), Triple(0, "usb_serial_open", """{"device":"2341:0043"}"""))
        val outcome = JavaScriptReplay.interpret(json, emptyList())
        assertEquals(ReplayOutcome.Pending(0, "usb_serial_open", """{"device":"2341:0043"}"""), outcome)
    }

    @Test fun pendingMarkerAfterEarlierResultsMustBeTheNextIndex() {
        val done = listOf(step("a", "{}"), step("b", """{"x":1}"""))
        val json = output(listOf("a" to "{}", "b" to """{"x":1}""", "c" to "{}"), Triple(2, "c", "{}"))
        assertEquals(ReplayOutcome.Pending(2, "c", "{}"), JavaScriptReplay.interpret(json, done))
    }

    @Test fun outputWithoutPendingFinishesAndKeepsTheSandboxJson() {
        val json = output(listOf("a" to "{}"))
        val outcome = JavaScriptReplay.interpret(json, listOf(step("a")))
        assertEquals(ReplayOutcome.Finished(json), outcome)
    }

    @Test fun unreadableOutputIsPassedThroughForTheReportToHandle() {
        assertEquals(ReplayOutcome.Finished("not json"), JavaScriptReplay.interpret("not json", emptyList()))
    }

    // --- divergence ---

    @Test fun differentToolAtAKnownIndexFailsWithAClearMessage() {
        val json = output(listOf("b" to "{}"), Triple(1, "c", "{}"))
        val outcome = JavaScriptReplay.interpret(json, listOf(step("a")))
        val message = (outcome as ReplayOutcome.Failed).message
        assertTrue(message, message.contains("diverged") && message.contains("solus.call 1") && message.contains("a(") && message.contains("b("))
    }

    @Test fun differentArgumentsAtAKnownIndexFail() {
        val json = output(listOf("a" to """{"n":2}"""), Triple(1, "b", "{}"))
        assertTrue(JavaScriptReplay.interpret(json, listOf(step("a", """{"n":1}"""))) is ReplayOutcome.Failed)
    }

    @Test fun makingFewerCallsThanBeforeIsDivergence() {
        val outcome = JavaScriptReplay.interpret(output(emptyList()), listOf(step("a")))
        assertTrue(outcome is ReplayOutcome.Failed)
    }

    @Test fun pendingAtTheWrongIndexIsDivergence() {
        val json = output(listOf("a" to "{}"), Triple(0, "a", "{}"))
        assertTrue(JavaScriptReplay.interpret(json, listOf(step("a"))) is ReplayOutcome.Failed)
    }

    // --- call cap ---

    @Test fun callCapIsEightAndTheNinthCallFails() {
        assertEquals(8, JavaScriptReplay.MAX_CALLS)
        val done = List(8) { step("t", """{"i":$it}""") }
        val calls = done.map { it.tool to it.argsJson } + ("t" to """{"i":8}""")
        val outcome = JavaScriptReplay.interpret(output(calls, Triple(8, "t", """{"i":8}""")), done)
        assertTrue((outcome as ReplayOutcome.Failed).message.contains("limit"))
    }

    @Test fun theEighthCallStillRuns() {
        val done = List(7) { step("t", """{"i":$it}""") }
        val calls = done.map { it.tool to it.argsJson } + ("t" to """{"i":7}""")
        assertTrue(JavaScriptReplay.interpret(output(calls, Triple(7, "t", """{"i":7}""")), done) is ReplayOutcome.Pending)
    }

    @Test fun programCarriesTheSameLimitAsKotlin() {
        val script = JavaScriptProgram.build("return 1;", bridge = true)
        assertTrue(script.contains("const __solusLimit = ${JavaScriptReplay.MAX_CALLS};"))
    }

    // --- program text ---

    @Test fun programEmbedsResolvedResultsAndTheBridgeFlag() {
        val script = JavaScriptProgram.build("return 1;", results = listOf("""{"a":"__SOLUS_BASE__"}""", "plain\nline"), bridge = true)
        assertTrue(script.contains("const __solusBridge = true;"))
        assertTrue(script.contains("const __solusTable = ["))
        assertFalse(script.contains("plain\nline"))
        val base = Regex("const __solusBase = (\\d+);").find(script)!!.groupValues[1].toInt()
        assertEquals(script.substringBefore("return 1;").count { it == '\n' }, base)
        assertTrue(JavaScriptProgram.build("return 1;").contains("const __solusBridge = false;"))
    }

    @Test fun importedLibrariesRunBeforeTheUserCodeAndCountTowardTheLineBase() {
        val lib = ImportedSource("usb-tools/lib/serial.js", "module.exports = { ping: () => 'pong' };")
        val script = JavaScriptProgram.build("return solus.require('usb-tools/lib/serial.js').ping();", listOf(lib))
        assertTrue(script.indexOf(lib.source) < script.indexOf("return solus.require"))
        assertTrue(script.contains("__solusModules[\"usb-tools\\/lib\\/serial.js\"]") || script.contains("__solusModules[\"usb-tools/lib/serial.js\"]"))
        val base = Regex("const __solusBase = (\\d+);").find(script)!!.groupValues[1].toInt()
        assertEquals(script.substringBefore("return solus.require").count { it == '\n' }, base)
    }

    // --- visible steps ---

    @Test fun stepLinesShowToolArgumentsAndOutcome() {
        assertEquals("""step 1: usb_serial_write({"data":"hi"}) → ok""", JavaScriptReplay.stepLine(1, "usb_serial_write", """{"data":"hi"}""", """{"status":"ok"}"""))
        assertTrue(JavaScriptReplay.stepLine(2, "x", "{}", ToolPermissionPolicy.DENIED_RESULT).endsWith("→ denied by user"))
        assertTrue(JavaScriptReplay.stepLine(3, "x", "{}", "Error: boom").endsWith("→ error: boom"))
        assertTrue(JavaScriptReplay.stepLine(4, "x", "{}", """{"status":"error","message":"no device"}""").endsWith("→ error: no device"))
        assertTrue(JavaScriptReplay.stepLine(5, "x", "a".repeat(300), "ok").length < 200)
    }

    @Test fun stepsAppearAsLogLinesInTheRunReport() {
        val text = JavaScriptRunReport.fromSandboxJson("""{"logs":["after"],"result":"1","error":null}""", 3, listOf("step 1: t({}) → ok"))
        val parsed = JavaScriptRunReport.parse(text)!!
        assertEquals(listOf("step 1: t({}) → ok", "after"), parsed.logs)
        assertEquals("1", parsed.result)
    }

    // --- bridge dispatch ---

    private class FakeTool(override val name: String, val reply: String = "{\"status\":\"ok\"}") : ChatTool {
        var calls = 0
        override fun getToolDescriptionJsonString() = "{}"
        override fun execute(paramsJsonString: String): String { calls++; return reply }
    }

    @Test fun bridgeRefusesRunJavascriptAndUnknownTools() = runBlocking {
        val js = FakeTool(JavaScriptTool.NAME)
        val bridge = ToolBridge({ if (it == JavaScriptTool.NAME) js else null }) { _, _ -> PermissionDecision.ALLOW_ONCE }
        assertTrue(bridge.call(JavaScriptTool.NAME, "{}").startsWith("Error:"))
        assertEquals(0, js.calls)
        assertTrue(bridge.call("missing", "{}").contains("not enabled"))
    }

    @Test fun denialReturnsTheStandardDeniedResultWithoutRunningTheTool() = runBlocking {
        val tool = FakeTool("usb_serial_write")
        val bridge = ToolBridge({ tool }) { _, _ -> PermissionDecision.DENY }
        assertEquals(ToolPermissionPolicy.DENIED_RESULT, bridge.call("usb_serial_write", "{}"))
        assertEquals(0, tool.calls)
    }

    @Test fun allowedCallsAreAuthorizedWithToolAndArgumentsThenRun() = runBlocking {
        val tool = FakeTool("web_search", "found")
        val seen = ArrayList<Pair<String, String>>()
        val bridge = ToolBridge({ tool }) { name, args -> seen += name to args; PermissionDecision.ALLOW_ONCE }
        assertEquals("found", bridge.call("web_search", """{"query":"q"}"""))
        assertEquals(listOf("web_search" to """{"query":"q"}"""), seen)
        assertEquals(1, tool.calls)
    }

    @Test fun oversizedResultsAreClipped() = runBlocking {
        val tool = FakeTool("t", "x".repeat(JavaScriptReplay.MAX_RESULT_CHARS + 50))
        val result = ToolBridge({ tool }) { _, _ -> PermissionDecision.ALLOW_ONCE }.call("t", "{}")
        assertTrue(result.length < JavaScriptReplay.MAX_RESULT_CHARS + 50)
        assertTrue(result.endsWith("[truncated]"))
    }

    // --- import path validation ---

    @Test fun acceptsOnlySkillLibPaths() {
        assertEquals(JavaScriptImports.Ref("usb-tools", "serial.js"), JavaScriptImports.parsePath("usb-tools/lib/serial.js"))
        listOf("usb-tools/scripts/serial.js", "usb-tools/lib/sub/serial.js", "usb-tools/serial.js", "lib/serial.js",
            "../lib/serial.js", "usb-tools/lib/../serial.js", "usb-tools/lib/serial.txt", "usb-tools/lib/.js", "/usb-tools/lib/a.js",
            "usb-tools\\lib\\a.js", "Usb_Tools/lib/a.js", "usb-tools/lib/a.js/", "usb-tools/lib/", "", "usb-tools//lib/a.js", "c:/lib/a.js")
            .forEach { assertNull(it, JavaScriptImports.parsePath(it)) }
    }

    @Test fun requestParsingChecksTypeCountAndDeduplicates() {
        assertTrue(JavaScriptImports.parseRequested(null).refs.isEmpty())
        assertTrue(JavaScriptImports.parseRequested(JSONObject.NULL).error == null)
        assertNotNull(JavaScriptImports.parseRequested("usb-tools/lib/a.js").error)
        assertNotNull(JavaScriptImports.parseRequested(JSONArray().put(5)).error)
        assertNotNull(JavaScriptImports.parseRequested(JSONArray().put("nope")).error)
        assertNotNull(JavaScriptImports.parseRequested(JSONArray(List(9) { "a/lib/f$it.js" })).error)
        val twice = JavaScriptImports.parseRequested(JSONArray().put("a/lib/x.js").put("a/lib/x.js"))
        assertEquals(1, twice.refs.size)
    }

    private fun libraries(files: Map<String, String>) = JavaScriptLibraries(
        files.keys.groupBy({ it.substringBefore('/') }, { it.substringAfter('/') })) { skill, path -> files["$skill/$path"] }

    @Test fun onlyEnabledInstalledLibrariesResolve() {
        val libs = libraries(mapOf("usb-tools/lib/serial.js" to "module.exports = 1;"))
        val ok = JavaScriptImports.resolve(listOf(JavaScriptImports.Ref("usb-tools", "serial.js")), libs)
        assertNull(ok.error)
        assertEquals(listOf(ImportedSource("usb-tools/lib/serial.js", "module.exports = 1;")), ok.sources)
        assertNotNull(JavaScriptImports.resolve(listOf(JavaScriptImports.Ref("other", "serial.js")), libs).error)
        assertNotNull(JavaScriptImports.resolve(listOf(JavaScriptImports.Ref("usb-tools", "missing.js")), libs).error)
        assertEquals(listOf("usb-tools/lib/serial.js"), libs.importable())
    }

    @Test fun librarySizeLimitsApplyPerFileAndInTotal() {
        val big = "a".repeat(SkillPackageFormat.MAX_SCRIPT_CHARS + 1)
        val perFile = libraries(mapOf("s/lib/big.js" to big))
        assertNotNull(JavaScriptImports.resolve(listOf(JavaScriptImports.Ref("s", "big.js")), perFile).error)
        val chunk = "a".repeat(SkillPackageFormat.MAX_SCRIPT_CHARS)
        val files = (1..4).associate { "s/lib/f$it.js" to chunk }
        val total = libraries(files)
        val refs = (1..4).map { JavaScriptImports.Ref("s", "f$it.js") }
        assertTrue(JavaScriptImports.MAX_TOTAL_CHARS < 4 * chunk.length)
        assertNotNull(JavaScriptImports.resolve(refs, total).error)
        assertNull(JavaScriptImports.resolve(refs.take(3), total).error)
    }

    @Test fun schemaListsImportsAndBridgeOnlyWhenOffered() {
        val plain = JSONObject(JavaScriptTool.schemaJson())
        assertFalse(plain.getJSONObject("parameters").getJSONObject("properties").has("imports"))
        assertFalse(plain.getString("description").contains("solus.call"))
        val full = JSONObject(JavaScriptTool.schemaJson(listOf("usb-tools/lib/serial.js"), bridge = true))
        val properties = full.getJSONObject("parameters").getJSONObject("properties")
        assertEquals("array", properties.getJSONObject("imports").getString("type"))
        assertTrue(full.getString("description").contains("usb-tools/lib/serial.js"))
        assertTrue(full.getString("description").contains("solus.call"))
        assertEquals("code", full.getJSONObject("parameters").getJSONArray("required").getString(0))
    }
}
