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

    private fun enqueueJson(body: String, session: String? = null) {
        val response = MockResponse()
            .setResponseCode(200)
            .addHeader("Content-Type", "application/json")
            .setBody(body)
        session?.let { response.addHeader("Mcp-Session-Id", it) }
        mockServer.enqueue(response)
    }

    /** `initialize` answer plus the empty 202 that `notifications/initialized` receives. */
    private fun enqueueHandshake(
        session: String? = null,
        capabilities: String = """{"tools":{},"resources":{},"prompts":{}}"""
    ) {
        enqueueJson(
            """{"jsonrpc":"2.0","id":1,"result":{"protocolVersion":"2025-06-18","capabilities":$capabilities,"serverInfo":{"name":"Fake","version":"9.1"}}}""",
            session
        )
        mockServer.enqueue(MockResponse().setResponseCode(202))
    }

    private fun endpoint(id: String = "srv") =
        McpEndpointConfig(id = id, name = "Server $id", url = mockServer.url("/mcp").toString())

    @Test
    fun listToolsAndCallToolOverJsonAndSessionHeader() = runBlocking {
        enqueueHandshake(session = "sess-42")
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
                      "id": 3,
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

        val initReq = mockServer.takeRequest()
        assertEquals("Bearer mcp-tok", initReq.getHeader("Authorization"))
        assertEquals("initialize", JSONObject(initReq.body.readUtf8()).getString("method"))
        assertEquals("notifications/initialized", JSONObject(mockServer.takeRequest().body.readUtf8()).getString("method"))
        val firstReq = mockServer.takeRequest()
        assertEquals("tools/list", JSONObject(firstReq.body.readUtf8()).getString("method"))
        assertEquals("sess-42", firstReq.getHeader("Mcp-Session-Id"))
        assertEquals("2025-06-18", firstReq.getHeader("MCP-Protocol-Version"))

        val output = client.callTool(endpoint, "lookup_note", """{"title":"roadmap"}""")
        assertEquals("Matched note body", output)

        val secondReq = mockServer.takeRequest()
        assertEquals("sess-42", secondReq.getHeader("Mcp-Session-Id"))
        assertEquals("tools/call", JSONObject(secondReq.body.readUtf8()).getString("method"))
    }

    @Test
    fun sseResponseParsingAndTruncationGuardrail() = runBlocking {
        val longText = "x".repeat(500)
        enqueueHandshake()
        mockServer.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "text/event-stream")
                .setBody(
                    "event: message\n" +
                        """data: {"jsonrpc":"2.0","id":99,"result":{"content":[{"type":"text","text":"ignored"}]}}""" + "\n\n" +
                        "event: message\n" +
                        """data: {"jsonrpc":"2.0","id":2,"result":{"content":[{"type":"text","text":"$longText"}]}}""" + "\n\n"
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
        enqueueHandshake()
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
    fun handshakeRunsOncePerEndpointAndSendsClientInfo() = runBlocking {
        enqueueHandshake()
        enqueueJson("""{"jsonrpc":"2.0","id":2,"result":{"tools":[]}}""")
        enqueueJson("""{"jsonrpc":"2.0","id":3,"result":{"tools":[]}}""")
        val client = McpJsonRpcClient()
        client.listTools(endpoint())
        client.listTools(endpoint())
        assertEquals(4, mockServer.requestCount)
        val init = JSONObject(mockServer.takeRequest().body.readUtf8())
        assertEquals("initialize", init.getString("method"))
        val params = init.getJSONObject("params")
        assertEquals("2025-06-18", params.getString("protocolVersion"))
        assertEquals("Solus", params.getJSONObject("clientInfo").getString("name"))
        assertEquals(0, params.getJSONObject("capabilities").length())
        val note = JSONObject(mockServer.takeRequest().body.readUtf8())
        assertEquals("notifications/initialized", note.getString("method"))
        assertFalse(note.has("id"))
    }

    @Test
    fun reinitializesAndRetriesOnceWhenSessionExpires() = runBlocking {
        enqueueHandshake(session = "old")
        mockServer.enqueue(MockResponse().setResponseCode(404).setBody("session not found"))
        enqueueHandshake(session = "new")
        enqueueJson("""{"jsonrpc":"2.0","id":4,"result":{"tools":[{"name":"t","description":"d"}]}}""")
        val tools = McpJsonRpcClient().listTools(endpoint())
        assertEquals(listOf("t"), tools.map { it.toolName })
        assertEquals(6, mockServer.requestCount)
        repeat(3) { mockServer.takeRequest() }
        assertEquals("initialize", JSONObject(mockServer.takeRequest().body.readUtf8()).getString("method"))
        mockServer.takeRequest()
        assertEquals("new", mockServer.takeRequest().getHeader("Mcp-Session-Id"))
    }

    @Test
    fun notFoundWithoutSessionIsNotRetried() = runBlocking {
        enqueueHandshake()
        mockServer.enqueue(MockResponse().setResponseCode(404).setBody("nope"))
        val failure = runCatching { McpJsonRpcClient().listTools(endpoint()) }.exceptionOrNull()
        assertTrue(failure is McpHttpException && failure.code == 404)
        assertEquals(3, mockServer.requestCount)
    }

    @Test
    fun resourcesAndPromptsRoundTrip() = runBlocking {
        enqueueHandshake()
        enqueueJson("""{"jsonrpc":"2.0","id":2,"result":{"resources":[{"uri":"file:///a.txt","name":"a","mimeType":"text/plain"}],"nextCursor":"c2"}}""")
        enqueueJson("""{"jsonrpc":"2.0","id":3,"result":{"resources":[{"uri":"file:///b.txt"}]}}""")
        enqueueJson("""{"jsonrpc":"2.0","id":4,"result":{"contents":[{"uri":"file:///a.txt","mimeType":"text/plain","text":"hello"}]}}""")
        enqueueJson("""{"jsonrpc":"2.0","id":5,"result":{"prompts":[{"name":"greet","arguments":[{"name":"who","required":true}]}]}}""")
        enqueueJson("""{"jsonrpc":"2.0","id":6,"result":{"messages":[{"role":"user","content":{"type":"text","text":"Hi Ada"}}]}}""")
        val client = McpJsonRpcClient()
        val ep = endpoint()
        val resources = client.listResources(ep)
        assertEquals(listOf("file:///a.txt", "file:///b.txt"), resources.map { it.uri })
        assertEquals("hello", client.readResource(ep, "file:///a.txt"))
        val prompts = client.listPrompts(ep)
        assertTrue(prompts.single().arguments.single().required)
        assertEquals("[user]\nHi Ada", client.getPrompt(ep, "greet", mapOf("who" to "Ada")))
        repeat(2) { mockServer.takeRequest() }
        assertEquals("resources/list", JSONObject(mockServer.takeRequest().body.readUtf8()).getString("method"))
        val second = JSONObject(mockServer.takeRequest().body.readUtf8())
        assertEquals("c2", second.getJSONObject("params").getString("cursor"))
        mockServer.takeRequest()
        mockServer.takeRequest()
        val get = JSONObject(mockServer.takeRequest().body.readUtf8())
        assertEquals("prompts/get", get.getString("method"))
        assertEquals("Ada", get.getJSONObject("params").getJSONObject("arguments").getString("who"))
    }

    @Test
    fun checkSkipsCapabilitiesTheServerDoesNotAdvertise() = runBlocking {
        enqueueHandshake(capabilities = """{"tools":{}}""")
        enqueueJson("""{"jsonrpc":"2.0","id":2,"result":{"tools":[{"name":"t"}]}}""")
        val result = McpJsonRpcClient().check(endpoint())
        assertEquals(1, result.tools.size)
        assertTrue(result.resources.isEmpty() && result.prompts.isEmpty())
        assertEquals(3, mockServer.requestCount)
        assertEquals(1, result.toStatus().toolCount)
    }

    @Test
    fun reconnectDropsCachedSession() = runBlocking {
        // Tools only, so check() does not also list resources and prompts.
        enqueueHandshake(session = "a", capabilities = """{"tools":{}}""")
        enqueueJson("""{"jsonrpc":"2.0","id":2,"result":{"tools":[]}}""")
        enqueueHandshake(session = "b", capabilities = """{"tools":{}}""")
        enqueueJson("""{"jsonrpc":"2.0","id":4,"result":{"tools":[]}}""")
        val client = McpJsonRpcClient()
        client.check(endpoint())
        client.check(endpoint(), reconnect = true)
        assertEquals(6, mockServer.requestCount)
        repeat(3) { mockServer.takeRequest() }
        // The re-initialize request must not carry the old session.
        assertEquals(null, mockServer.takeRequest().getHeader("Mcp-Session-Id"))
    }

    @Test
    fun modelToolsReadResourceAndRejectUnknownServer() {
        enqueueHandshake()
        enqueueJson("""{"jsonrpc":"2.0","id":2,"result":{"contents":[{"uri":"u://x","text":"body"}]}}""")
        val ep = endpoint("notes")
        val tools = McpModelTools.create(McpJsonRpcClient()) { listOf(ep) }.associateBy { it.name }
        assertEquals(setOf("mcp_list_resources", "mcp_read_resource", "mcp_get_prompt"), tools.keys)
        assertEquals("body", tools.getValue("mcp_read_resource").execute("""{"server":"notes","uri":"u://x"}"""))
        val unknown = tools.getValue("mcp_read_resource").execute("""{"server":"other","uri":"u://x"}""")
        assertTrue(unknown.startsWith("Error: unknown MCP server 'other'"))
        assertEquals(3, mockServer.requestCount)
    }

    @Test
    fun parsersHandleInitializeResourcesPromptsAndBlobs() {
        val ep = endpoint()
        val info = McpJsonRpcClient.parseInitializeResult(
            JSONObject("""{"protocolVersion":"2025-06-18","capabilities":{"resources":{}},"serverInfo":{"name":"S","version":"1"}}""")
        )
        assertEquals("2025-06-18", info.protocolVersion)
        assertEquals("S", info.serverName)
        assertTrue(info.supportsResources)
        assertFalse(info.supportsPrompts)

        val page = McpJsonRpcClient.parseResourcesList(
            ep, JSONObject("""{"resources":[{"uri":"a://1","name":"One"},{"name":"no uri"}],"nextCursor":"n"}""")
        )
        assertEquals(1, page.items.size)
        assertEquals("n", page.nextCursor)

        val text = McpJsonRpcClient.formatResourceContents(
            JSONObject("""{"contents":[{"uri":"a://1","text":"t"},{"uri":"a://2","mimeType":"image/png","blob":"AAAA"}]}"""), 1000
        )
        assertTrue(text.contains("[a://1]\nt"))
        assertTrue(text.contains("[Binary content omitted: image/png, 4 base64 chars]"))

        val prompt = McpJsonRpcClient.formatPromptResult(
            JSONObject("""{"description":"Greets","messages":[{"role":"assistant","content":{"type":"image","data":"x"}},{"role":"user","content":{"type":"text","text":"yo"}}]}"""), 1000
        )
        assertTrue(prompt.startsWith("Description: Greets"))
        assertTrue(prompt.contains("[assistant]\n[image content omitted]"))
        assertTrue(prompt.endsWith("[user]\nyo"))
    }

    @Test
    fun perCallPermissionInterplayWithApprovedList() {
        val ep = endpoint("notes")
        val tool = McpDiscoveredTool("notes", "Notes", "delete_all", "d")
        val name = McpToolAdapter.toolNameFor(tool)
        assertEquals(ToolRisk.ASK, ToolPermissionPolicy.riskOf(name))
        assertFalse(McpPermissions.isPreApproved(name, listOf(tool), emptySet()))
        assertTrue(McpPermissions.isPreApproved(name, listOf(tool), setOf(tool.approvalKey)))
        // Approving one tool never pre-approves a different one, nor the resource tools.
        assertFalse(McpPermissions.isPreApproved("mcp_read_resource", listOf(tool), setOf(tool.approvalKey)))
        assertEquals(ep, McpPermissions.endpointFor(name, "{}", listOf(tool), listOf(ep)))
        assertEquals(ep, McpPermissions.endpointFor("mcp_read_resource", """{"server":"Server notes"}""", listOf(tool), listOf(ep)))
        assertEquals(null, McpPermissions.endpointFor("mcp_read_resource", """{"server":"x"}""", listOf(tool), listOf(ep, ep.copy(id = "b"))))

        val detail = ToolPermissionPolicy.detailOf("mcp_read_resource", """{"server":"notes"}""") { t, a ->
            McpPermissions.endpointFor(t, a, listOf(tool), listOf(ep.copy(url = "https://user:pw@mcp.example.com:8443/path")))
        }
        assertTrue(detail.contains("Server notes"))
        assertTrue(detail.contains("mcp.example.com:8443"))
        assertFalse(detail.contains("pw"))
        assertEquals("Calls an external MCP server over the network.", ToolPermissionPolicy.detailOf("mcp_x"))
    }

    @Test
    fun brokerSkipsCardForPreApprovedAndKeepsAskingOtherwise() = runBlocking {
        ToolPermissionBroker.cancelAll()
        ToolPermissionBroker.forgetChat()
        val allowed = ToolPermissionBroker.authorize("chat", "mcp_notes_ok", "{}", askEnabled = true, isPreApproved = { it == "mcp_notes_ok" })
        assertEquals(PermissionDecision.ALLOW_ONCE, allowed)
        assertEquals(null, ToolPermissionBroker.pending.value)
        // Not pre-approved + asking disabled still runs without a card (existing behaviour).
        assertEquals(
            PermissionDecision.ALLOW_ONCE,
            ToolPermissionBroker.authorize("chat", "mcp_notes_bad", "{}", askEnabled = false)
        )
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
