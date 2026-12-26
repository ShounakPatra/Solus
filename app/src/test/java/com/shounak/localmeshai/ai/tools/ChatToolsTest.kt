package com.shounak.localmeshai.ai.tools

import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject
import java.time.Clock
import java.time.Instant
import java.time.ZoneId

class ChatToolsTest {
    @Test fun toolExecutionReportsProgressAtEntryAndExitIncludingFailure() {
        val recorder = ToolUseRecorder()
        var progress = 0
        recorder.onProgress = { progress++ }
        recorder.recording(CalculatorTool()).execute("""{"expression":"2+2"}""")
        assertEquals(2, progress)
        val failing = object : ChatTool {
            override val name = "failing"
            override fun getToolDescriptionJsonString() = "{}"
            override fun execute(paramsJsonString: String): String = error("failed")
        }
        assertThrows(IllegalStateException::class.java) { recorder.recording(failing).execute("{}") }
        assertEquals(4, progress)
        assertEquals(1, recorder.snapshot().size)
        recorder.onProgress = null
        recorder.recording(CalculatorTool()).execute("""{"expression":"2+2"}""")
        assertEquals(4, progress)
    }
    @Test fun automaticToolChainingIsCappedPerRequestAndResetByClear() {
        var executions = 0
        val counting = object : ChatTool {
            override val name = "counting"
            override fun getToolDescriptionJsonString() = "{}"
            override fun execute(paramsJsonString: String): String { executions++; return "ok" }
        }
        val recorder = ToolUseRecorder(maxCallsPerRequest = 2)
        val tool = recorder.recording(counting)
        assertEquals("ok", tool.execute("{}"))
        assertEquals("ok", tool.execute("{}"))
        assertEquals(ToolUseRecorder.CALL_LIMIT_RESULT, tool.execute("{}"))
        assertEquals(2, executions)
        assertEquals(ToolUseRecorder.CALL_LIMIT_RESULT, recorder.snapshot().last().result)
        recorder.clear()
        assertEquals("ok", tool.execute("{}"))
        assertEquals(3, executions)
    }
    @Test fun precedenceAndAssociativity() {
        mapOf("17.5 × 23" to "402.5", "2+3*4" to "14", "(2+3)*4" to "20",
            "2^3^2" to "512", "-2^2" to "-4", "(-2)^2" to "4", "2^-2" to "0.25",
            "8/4/2" to "1", "9-3-2" to "4", "10%4*3" to "6", "2**3" to "8",
            "−6÷2" to "-3", ".5 + 1." to "1.5", "1e3+2E-2" to "1000.02",
            "--2" to "2", "1+-2" to "-1", " 2 + 3 " to "5")
            .forEach { (expression, result) -> assertEquals(expression, result, CalculatorEvaluator.evaluate(expression)) }
    }
    @Test fun rejectsBadInputAndNonFiniteResults() {
        listOf("", " ", ".", "1e", "1e+", "1..2", "2 3", "(1", "1)", "sin(2)",
            "1/0", "1%0", "1e999", "(-1)^.5", "10^999", "2+", "2//3", "NaN")
            .forEach { assertTrue(it, CalculatorEvaluator.evaluate(it).startsWith("Error: ")) }
    }
    @Test fun limitsBoundAllRecursivePaths() {
        assertEquals("1", CalculatorEvaluator.evaluate("(".repeat(64) + "1" + ")".repeat(64)))
        listOf("(".repeat(65) + "1" + ")".repeat(65), "-".repeat(65) + "1",
            "1^".repeat(65) + "1", "1".repeat(513)).forEach {
            assertTrue(CalculatorEvaluator.evaluate(it).startsWith("Error: "))
        }
        assertEquals("1", CalculatorEvaluator.evaluate(" ".repeat(511) + "1"))
    }
    @Test fun schemasAndCalculatorArguments() {
        listOf(CalculatorTool(), CurrentDateTimeTool()).forEach {
            val description = JSONObject(it.getToolDescriptionJsonString())
            assertEquals(it.name, description.getString("name"))
            assertEquals("object", description.getJSONObject("parameters").getString("type"))
        }
        val tool = CalculatorTool()
        assertEquals("402.5", tool.execute("""{"expression":"17.5*23"}"""))
        listOf("{}", "{", """{"expression":2}""").forEach { assertTrue(tool.execute(it).startsWith("Error: ")) }
    }
    @Test fun datetimeUsesOneDeviceClockSnapshot() {
        val clock = Clock.fixed(Instant.parse("2026-10-22T19:00:00Z"), ZoneId.of("Asia/Kolkata"))
        val result = JSONObject(CurrentDateTimeTool(clock).execute("{}"))
        assertEquals("2026-10-23", result.getString("date"))
        assertEquals("FRIDAY", result.getString("weekday"))
        assertEquals("+05:30", result.getString("utc_offset"))
        assertEquals("Asia/Kolkata", result.getString("timezone"))
        assertEquals("2026-10-23T00:30:00+05:30", result.getString("datetime"))
    }
    @Test fun recorderCopiesAndClears() {
        val recorder = ToolUseRecorder()
        recorder.recording(CalculatorTool()).execute("""{"expression":"2+2"}""")
        val copy = recorder.snapshot()
        recorder.clear()
        assertEquals("4", copy.single().result)
        assertTrue(recorder.snapshot().isEmpty())
    }
    @Test fun searchResultJsonBoundsLongSnippetsAndTotalPayload() {
        val items = (1..10).map { idx ->
            SearchItem(
                title = "Result $idx " + "T".repeat(300),
                snippet = "Snippet $idx " + "S".repeat(600),
                url = "https://example.com/$idx/" + "p".repeat(400)
            )
        }
        val json = SearchResult(
            query = "weather in kolkata",
            provider = "DuckDuckGo",
            items = items,
            note = "N".repeat(400)
        ).toJsonString()
        val parsed = JSONObject(json)
        val results = parsed.getJSONArray("results")
        assertTrue(results.length() >= 1)
        assertTrue(results.length() < items.size)
        val first = results.getJSONObject(0)
        assertTrue(first.getString("title").length <= 160)
        assertTrue(first.getString("snippet").length <= 320)
        assertTrue(first.getString("url").length <= 300)
        assertTrue(parsed.getString("note").length <= 240)
    }
    @Test fun toolSynthesisPromptIncludesRequestAndBoundsResults() {
        val uses = listOf(
            ToolUse("web_search", """{"query":"weather in kolkata"}""", "X".repeat(3_000))
        )
        val prompt = buildToolSynthesisPrompt("search weather in kolkata", uses, maxTotalChars = 500)
        assertTrue(prompt.contains("Do not call any tools."))
        assertTrue(prompt.contains("search weather in kolkata"))
        assertTrue(prompt.contains("[web_search]"))
        assertTrue(prompt.length < 700)
    }
    @Test fun formatToolResultFallbackHandlesWebSearchEmptyAndErrors() {
        val webJson = SearchResult(
            query = "weather in kolkata",
            provider = "DuckDuckGo",
            items = listOf(
                SearchItem(
                    title = "Kolkata Weather Forecast",
                    snippet = "29°C, partly cloudy",
                    url = "https://weather.example/kolkata"
                ),
                SearchItem(
                    title = "No Safe Link",
                    snippet = "Humidity 65%",
                    url = "javascript:alert(1)"
                )
            )
        ).toJsonString()
        val formatted = formatToolResultFallback(
            listOf(ToolUse("web_search", """{"query":"weather in kolkata"}""", webJson))
        )
        assertTrue(formatted.contains("weather in kolkata"))
        assertTrue(formatted.contains("[Kolkata Weather Forecast](https://weather.example/kolkata)"))
        assertTrue(formatted.contains("29°C, partly cloudy"))
        assertTrue(formatted.contains("**No Safe Link**"))
        assertFalse(formatted.contains("javascript:"))

        val emptyJson = SearchResult("obscure query", "DuckDuckGo", emptyList()).toJsonString()
        assertEquals(
            "No web search results found for \"obscure query\".",
            formatToolResultFallback(listOf(ToolUse("web_search", "{}", emptyJson)))
        )

        val errFormatted = formatToolResultFallback(
            listOf(ToolUse("web_search", "{}", "Error: Web search failed: timeout"))
        )
        assertTrue(errFormatted.contains("timeout"))
        assertEquals("", formatToolResultFallback(listOf(ToolUse("web_search", "{}", "Error: cancelled"))))
        assertEquals("", formatToolResultFallback(listOf(ToolUse("web_search", "{}", ToolUseRecorder.CALL_LIMIT_RESULT))))
    }
}
