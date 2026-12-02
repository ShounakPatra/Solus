package com.shounak.localmeshai.ai.tools

import com.shounak.localmeshai.models.state.McpConfigCodec
import com.shounak.localmeshai.models.state.McpDiscoveredTool
import com.shounak.localmeshai.models.state.McpEndpointConfig
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.util.concurrent.TimeUnit

class McpClientTest {

    private lateinit var mockServer: MockWebServer

    @Before
    fun setUp() {
        mockServer = MockWebServer()
        mockServer.start()
    }

    @After
    fun tearDown() {
        mockServer.shutdown()
    }

    @Test
    fun listToolsAndCallToolOverJsonAndSessionHeader() = runBlocking {
        mockServer.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "application/json")
                .addHeader("Mcp-Session-Id", "sess-42")
                .setBody(
                    """
                    {
                      "jsonrpc": "2.0",
                      "id": 1,
                      "result": {
                        "tools": [
                          {
                            "name": "lookup_note",
                            "description": "Search user notes by title",
                            "inputSchema": {
                              "type": "object",
                              "properties": { "title": { "type": "string" } },
                              "required": ["title"]
                            }
                          }
                        ]
                      }
                    }
                    """.trimIndent()
                )
        )
        mockServer.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "application/json")
                .setBody(
                    """
                    {
                      "jsonrpc": "2.0",
                      "id": 2,
                      "result": {
                        "content": [
                          { "type": "text", "text": "Matched note body" }
                        ]
                      }
                    }
                    """.trimIndent()
                )
        )

        val endpoint = McpEndpointConfig(
            id = "local_notes",
            name = "Local Notes",
            url = mockServer.url("/mcp").toString(),
            bearerToken = "mcp-tok"
        )
        val client = McpJsonRpcClient()
        val tools = client.listTools(endpoint)
        assertEquals(1, tools.size)
        assertEquals("lookup_note", tools[0].toolName)
        assertEquals("local_notes::lookup_note", tools[0].approvalKey)

        val firstReq = mockServer.takeRequest()
        assertEquals("Bearer mcp-tok", firstReq.getHeader("Authorization"))
        assertEquals("tools/list", JSONObject(firstReq.body.readUtf8()).getString("method"))

        val output = client.callTool(endpoint, "lookup_note", """{"title":"roadmap"}""")
        assertEquals("Matched note body", output)

        val secondReq = mockServer.takeRequest()
        assertEquals("sess-42", secondReq.getHeader("Mcp-Session-Id"))
        assertEquals("tools/call", JSONObject(secondReq.body.readUtf8()).getString("method"))
    }

    @Test
    fun sseResponseParsingAndTruncationGuardrail() = runBlocking {
        val longText = "x".repeat(500)
        mockServer.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "text/event-stream")
                .setBody(
                    "event: message\n" +
                        """data: {"jsonrpc":"2.0","id":99,"result":{"content":[{"type":"text","text":"ignored"}]}}""" + "\n\n" +
                        "event: message\n" +
                        """data: {"jsonrpc":"2.0","id":1,"result":{"content":[{"type":"text","text":"$longText"}]}}""" + "\n\n"
                )
        )

        val endpoint = McpEndpointConfig(
            id = "sse_srv",
            name = "SSE Server",
            url = mockServer.url("/mcp").toString()
        )
        val client = McpJsonRpcClient(
            httpClient = OkHttpClient.Builder().readTimeout(5, TimeUnit.SECONDS).build(),
            maxResponseBytes = 64 * 1024,
            maxOutputChars = 120
        )
        val result = client.callTool(endpoint, "echo", "{}")
        assertTrue(result.length < 180)
        assertTrue(result.endsWith("[Truncated after 120 chars]"))
    }

    @Test
    fun responseSizeCapRejectsOversizedPayload() = runBlocking {
        mockServer.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "application/json")
                .setBody("""{"jsonrpc":"2.0","id":1,"result":{"content":[{"type":"text","text":"${"a".repeat(2048)}"}]}}""")
        )
        val endpoint = McpEndpointConfig(
            id = "heavy_srv",
            name = "Heavy",
            url = mockServer.url("/mcp").toString()
        )
        val client = McpJsonRpcClient(maxResponseBytes = 256)
        var failed = false
        try {
            client.callTool(endpoint, "big", "{}")
        } catch (e: IOException) {
            failed = e.message?.contains("safety limit") == true
        }
        assertTrue(failed)
    }

    @Test
    fun adapterBlocksUnapprovedToolsBeforeNetworkCall() {
        val endpoint = McpEndpointConfig(
            id = "notes",
            name = "Notes",
            url = mockServer.url("/mcp").toString()
        )
        val descriptor = McpDiscoveredTool(
            endpointId = "notes",
            endpointName = "Notes",
            toolName = "delete_all",
            description = "Deletes notes"
        )
        val deniedAdapter = McpToolAdapter(
            context = null,
            endpoint = endpoint,
            descriptor = descriptor,
            approvalChecker = { false }
        )
        val out = deniedAdapter.execute("{}")
        assertTrue(out.startsWith("Error: MCP tool 'delete_all' is not permitted"))
        assertEquals(0, mockServer.requestCount)
    }

    @Test
    fun configCodecValidatesSchemesAndRoundTrips() {
        val cfg = McpEndpointConfig(id = "srv1", name = "Dev MCP", url = "http://127.0.0.1:8080/mcp")
        val encoded = McpConfigCodec.encode(listOf(cfg))
        val decoded = McpConfigCodec.decode(encoded)
        assertEquals(1, decoded.size)
        assertEquals("http://127.0.0.1:8080/mcp", decoded[0].url)

        val rejectedFile = runCatching { McpConfigCodec.validateUrl("file:///etc/passwd") }
        assertFalse(rejectedFile.isSuccess)
    }
}
