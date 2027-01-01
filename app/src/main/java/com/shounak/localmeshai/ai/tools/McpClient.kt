package com.shounak.localmeshai.ai.tools

import android.content.Context
import com.shounak.localmeshai.models.state.McpClientState
import com.shounak.localmeshai.models.state.McpConfigCodec
import com.shounak.localmeshai.models.state.McpDiscoveredTool
import com.shounak.localmeshai.models.state.McpEndpointConfig
import com.shounak.localmeshai.models.state.McpPrompt
import com.shounak.localmeshai.models.state.McpPromptArgument
import com.shounak.localmeshai.models.state.McpResource
import com.shounak.localmeshai.models.state.McpServerInfo
import com.shounak.localmeshai.models.state.McpServerStatus
import com.shounak.localmeshai.models.state.McpServerStatusKind
import com.shounak.localmeshai.models.state.McpTransport
import com.shounak.localmeshai.utils.AppSettings
import com.shounak.localmeshai.utils.abortTransportOnCancellation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Non-2xx HTTP answer from an MCP endpoint. A 404 on a session-bound request means the session expired. */
class McpHttpException(val code: Int, message: String) : IOException(message)

/** JSON-RPC `error` object returned by an MCP server (for example -32601 "Method not found"). */
class McpRpcException(val code: Int, message: String) : IOException(message)

/** One endpoint's handshake result plus everything the settings screen shows for it. */
data class McpCheckResult(
    val info: McpServerInfo,
    val tools: List<McpDiscoveredTool>,
    val resources: List<McpResource>,
    val prompts: List<McpPrompt>
) {
    fun toStatus(): McpServerStatus = McpServerStatus(
        kind = McpServerStatusKind.CONNECTED,
        toolCount = tools.size,
        resourceCount = resources.size,
        promptCount = prompts.size,
        message = listOf(info.serverName, info.serverVersion).filter { it.isNotBlank() }
            .joinToString(" ").takeIf { it.isNotBlank() }
    )
}

internal data class McpPage<T>(val items: List<T>, val nextCursor: String?)

/**
 * Lightweight JSON-RPC 2.0 Model Context Protocol (MCP) client supporting HTTP and SSE responses
 * with strict timeout and payload-size guardrails. Each endpoint is initialized once per session
 * (`initialize` + `notifications/initialized`) and re-initialized once if the server drops the session.
 */
class McpJsonRpcClient(
    private val httpClient: OkHttpClient = defaultHttpClient(),
    private val maxResponseBytes: Int = DEFAULT_MAX_RESPONSE_BYTES,
    private val maxOutputChars: Int = DEFAULT_MAX_OUTPUT_CHARS
) {
    private val nextRequestId = AtomicInteger(1)
    private val sessionIds = ConcurrentHashMap<String, String>()
    private val serverInfos = ConcurrentHashMap<String, McpServerInfo>()
    private val initLocks = ConcurrentHashMap<String, Any>()

    /** Forgets the cached session and handshake so the next call (or [check]) reconnects from scratch. */
    fun resetSession(endpointId: String) {
        sessionIds.remove(endpointId)
        serverInfos.remove(endpointId)
    }

    suspend fun serverInfo(endpoint: McpEndpointConfig): McpServerInfo =
        mcpIo {
            McpConfigCodec.validateUrl(endpoint.url)
            ensureInitialized(endpoint)
        }

    suspend fun listTools(endpoint: McpEndpointConfig): List<McpDiscoveredTool> =
        mcpIo {
            McpConfigCodec.validateUrl(endpoint.url)
            listToolsBlocking(endpoint)
        }

    suspend fun callTool(
        endpoint: McpEndpointConfig,
        toolName: String,
        argumentsJson: String
    ): String = mcpIo {
        McpConfigCodec.validateUrl(endpoint.url)
        val argsObj = parseArgumentsObject(argumentsJson)
        val params = JSONObject()
            .put("name", toolName)
            .put("arguments", argsObj)
        val result = rpc(endpoint, "tools/call", params)
        formatToolResult(result, maxOutputChars)
    }

    suspend fun listResources(endpoint: McpEndpointConfig): List<McpResource> =
        mcpIo {
            McpConfigCodec.validateUrl(endpoint.url)
            listResourcesBlocking(endpoint)
        }

    /** Text contents only; binary (`blob`) contents are replaced by a short note. */
    suspend fun readResource(endpoint: McpEndpointConfig, uri: String): String =
        mcpIo {
            McpConfigCodec.validateUrl(endpoint.url)
            require(uri.isNotBlank() && uri.length <= MAX_URI_CHARS) { "Invalid resource URI" }
            val result = rpc(endpoint, "resources/read", JSONObject().put("uri", uri))
            formatResourceContents(result, maxOutputChars)
        }

    suspend fun listPrompts(endpoint: McpEndpointConfig): List<McpPrompt> =
        mcpIo {
            McpConfigCodec.validateUrl(endpoint.url)
            listPromptsBlocking(endpoint)
        }

    suspend fun getPrompt(
        endpoint: McpEndpointConfig,
        name: String,
        arguments: Map<String, String> = emptyMap()
    ): String = mcpIo {
        McpConfigCodec.validateUrl(endpoint.url)
        require(name.isNotBlank()) { "Prompt name is required" }
        val params = JSONObject().put("name", name)
        if (arguments.isNotEmpty()) {
            params.put("arguments", JSONObject().also { obj -> arguments.forEach { (k, v) -> obj.put(k, v) } })
        }
        formatPromptResult(rpc(endpoint, "prompts/get", params), maxOutputChars)
    }

    /**
     * Runs initialize (dropping any cached session first when [reconnect]) and then lists tools, and, when the
     * server advertises them, resources and prompts.
     */
    suspend fun check(endpoint: McpEndpointConfig, reconnect: Boolean = false): McpCheckResult =
        mcpIo {
            McpConfigCodec.validateUrl(endpoint.url)
            if (reconnect) resetSession(endpoint.id)
            val info = ensureInitialized(endpoint)
            val tools = listToolsBlocking(endpoint)
            val resources = if (info.supportsResources) {
                try { listResourcesBlocking(endpoint) } catch (_: McpRpcException) { emptyList<McpResource>() }
            } else emptyList<McpResource>()
            val prompts = if (info.supportsPrompts) {
                try { listPromptsBlocking(endpoint) } catch (_: McpRpcException) { emptyList<McpPrompt>() }
            } else emptyList<McpPrompt>()
            McpCheckResult(info, tools, resources, prompts)
        }

    private fun listToolsBlocking(endpoint: McpEndpointConfig): List<McpDiscoveredTool> =
        parseToolsList(endpoint, rpc(endpoint, "tools/list", JSONObject()))

    private fun listResourcesBlocking(endpoint: McpEndpointConfig): List<McpResource> =
        listPaged(endpoint, "resources/list") { parseResourcesList(endpoint, it) }

    private fun listPromptsBlocking(endpoint: McpEndpointConfig): List<McpPrompt> =
        listPaged(endpoint, "prompts/list") { parsePromptsList(endpoint, it) }

    private fun <T> listPaged(
        endpoint: McpEndpointConfig,
        method: String,
        parse: (JSONObject) -> McpPage<T>
    ): List<T> {
        val collected = mutableListOf<T>()
        var cursor: String? = null
        var pages = 0
        do {
            val params = JSONObject()
            cursor?.let { params.put("cursor", it) }
            val page = parse(rpc(endpoint, method, params))
            collected.addAll(page.items)
            cursor = page.nextCursor
            pages++
        } while (cursor != null && pages < MAX_LIST_PAGES && collected.size < MAX_LIST_ITEMS)
        return collected.take(MAX_LIST_ITEMS)
    }

    private fun ensureInitialized(endpoint: McpEndpointConfig): McpServerInfo {
        serverInfos[endpoint.id]?.let { return it }
        val lock = initLocks.getOrPut(endpoint.id) { Any() }
        return synchronized(lock) {
            val existing = serverInfos[endpoint.id]
            if (existing != null) {
                existing
            } else {
                sessionIds.remove(endpoint.id)
                val params = JSONObject()
                    .put("protocolVersion", PROTOCOL_VERSION)
                    .put("capabilities", JSONObject())
                    .put("clientInfo", JSONObject().put("name", CLIENT_NAME).put("version", CLIENT_VERSION))
                val info = parseInitializeResult(postRpc(endpoint, "initialize", params))
                // Servers that do not track notifications may answer oddly; the handshake itself already succeeded.
                try { postNotification(endpoint, "notifications/initialized") } catch (_: IOException) { }
                serverInfos[endpoint.id] = info
                info
            }
        }
    }

    /** One request with the handshake done first; a 404 on an existing session re-initializes and retries once. */
    private fun rpc(endpoint: McpEndpointConfig, method: String, params: JSONObject): JSONObject {
        ensureInitialized(endpoint)
        val hadSession = sessionIds.containsKey(endpoint.id)
        try {
            return postRpc(endpoint, method, params)
        } catch (e: McpHttpException) {
            if (e.code != 404 || !hadSession) throw e
            resetSession(endpoint.id)
            ensureInitialized(endpoint)
            return postRpc(endpoint, method, params)
        }
    }

    private fun newRequest(endpoint: McpEndpointConfig, payload: String): Request {
        val acceptHeader = when (endpoint.transport) {
            McpTransport.HTTP_JSON -> "application/json"
            McpTransport.HTTP_SSE -> "text/event-stream, application/json"
            McpTransport.AUTO -> "application/json, text/event-stream"
        }
        val reqBuilder = Request.Builder()
            .url(endpoint.url)
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            .header("Content-Type", "application/json")
            .header("Accept", acceptHeader)

        sessionIds[endpoint.id]?.takeIf { it.isNotBlank() }?.let { sessionId ->
            reqBuilder.header("Mcp-Session-Id", sessionId)
        }
        serverInfos[endpoint.id]?.protocolVersion?.takeIf { it.isNotBlank() }?.let { version ->
            reqBuilder.header("MCP-Protocol-Version", version)
        }
        endpoint.bearerToken.trim().takeIf { it.isNotEmpty() }?.let { token ->
            reqBuilder.header("Authorization", "Bearer $token")
        }
        return reqBuilder.build()
    }

    private fun postNotification(endpoint: McpEndpointConfig, method: String) {
        val payload = JSONObject().put("jsonrpc", "2.0").put("method", method).toString()
        executeCancellable(newRequest(endpoint, payload)) { response ->
            response.header("Mcp-Session-Id")?.takeIf { it.isNotBlank() }?.let { sid ->
                sessionIds[endpoint.id] = sid
            }
            if (!response.isSuccessful) {
                throw McpHttpException(response.code, "MCP HTTP ${response.code} for $method")
            }
        }
    }

    private fun postRpc(
        endpoint: McpEndpointConfig,
        method: String,
        params: JSONObject
    ): JSONObject {
        val rpcId = nextRequestId.getAndIncrement()
        val payload = JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", rpcId)
            .put("method", method)
            .put("params", params)
            .toString()

        return executeCancellable(newRequest(endpoint, payload)) { response ->
            response.header("Mcp-Session-Id")?.takeIf { it.isNotBlank() }?.let { sid ->
                sessionIds[endpoint.id] = sid
            }
            val body = response.body
            val rawBody = readBoundedUtf8(body, maxResponseBytes)
            if (!response.isSuccessful) {
                val snippet = rawBody.take(240).replace('\n', ' ')
                throw McpHttpException(response.code, "MCP HTTP ${response.code}: $snippet")
            }
            parseJsonRpcEnvelope(
                contentType = response.header("Content-Type").orEmpty(),
                rawBody = rawBody,
                expectedId = rpcId
            )
        }
    }

    /** Job of the operation running on this IO thread; the blocks below never suspend, so the thread is stable. */
    private val activeJob = ThreadLocal<Job?>()

    private suspend fun <T> mcpIo(block: () -> T): T = withContext(Dispatchers.IO) {
        activeJob.set(coroutineContext[Job])
        try { block() } finally { activeJob.remove() }
    }

    /** Aborts the HTTP call as soon as the calling coroutine is cancelled (Stop button, closed chat). */
    private fun <T> executeCancellable(request: Request, block: (Response) -> T): T {
        val call = httpClient.newCall(request)
        val cancelHandle = activeJob.get()?.abortTransportOnCancellation { call.cancel() }
        return try {
            call.execute().use(block)
        } finally {
            cancelHandle?.dispose()
        }
    }

    companion object {
        const val DEFAULT_MAX_RESPONSE_BYTES = 512 * 1024
        const val DEFAULT_MAX_OUTPUT_CHARS = 12_000
        const val PROTOCOL_VERSION = "2025-06-18"
        const val CLIENT_NAME = "Solus"
        private const val CLIENT_VERSION = "1.0"
        private const val MAX_URI_CHARS = 2048
        private const val MAX_LIST_PAGES = 3
        private const val MAX_LIST_ITEMS = 100
        private const val MAX_SCHEMA_CHARS = 16_000
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .callTimeout(30, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()

        internal fun readBoundedUtf8(body: okhttp3.ResponseBody, maxBytes: Int): String {
            val contentLength = body.contentLength()
            if (contentLength > maxBytes) {
                throw IOException("MCP response ($contentLength bytes) exceeds $maxBytes-byte safety limit")
            }
            val source = body.byteStream()
            val buffer = ByteArray(8192)
            val collected = java.io.ByteArrayOutputStream()
            var total = 0
            while (true) {
                val read = source.read(buffer)
                if (read < 0) break
                total += read
                if (total > maxBytes) {
                    throw IOException("MCP response exceeds $maxBytes-byte safety limit")
                }
                collected.write(buffer, 0, read)
            }
            return String(collected.toByteArray(), StandardCharsets.UTF_8)
        }

        internal fun parseArgumentsObject(argumentsJson: String): JSONObject {
            val trimmed = argumentsJson.trim()
            if (trimmed.isEmpty()) return JSONObject()
            return JSONObject(trimmed)
        }

        internal fun parseJsonRpcEnvelope(
            contentType: String,
            rawBody: String,
            expectedId: Int
        ): JSONObject {
            val trimmed = rawBody.trim()
            if (trimmed.isEmpty()) throw IOException("Empty JSON-RPC response from MCP server")
            val isSse = contentType.contains("text/event-stream", ignoreCase = true) ||
                trimmed.startsWith("event:") ||
                trimmed.startsWith("data:")

            val envelope = if (isSse) {
                extractJsonRpcFromSse(trimmed, expectedId)
            } else {
                JSONObject(trimmed)
            }

            envelope.optJSONObject("error")?.let { err ->
                val code = err.optInt("code", -1)
                val msg = err.optString("message", "Unknown MCP JSON-RPC error")
                throw McpRpcException(code, "MCP JSON-RPC error $code: $msg")
            }
            return envelope.optJSONObject("result")
                ?: throw IOException("MCP response missing result object")
        }

        private fun extractJsonRpcFromSse(rawSse: String, expectedId: Int): JSONObject {
            val messages = mutableListOf<JSONObject>()
            val eventData = StringBuilder()

            fun flushEvent() {
                val data = eventData.toString().trim()
                eventData.setLength(0)
                if (data.isNotEmpty() && data != "[DONE]" && data.startsWith("{")) {
                    runCatching { JSONObject(data) }.getOrNull()?.let { messages.add(it) }
                }
            }

            rawSse.lineSequence().forEach { line ->
                when {
                    line.isEmpty() -> flushEvent()
                    line.startsWith("data:") -> {
                        if (eventData.isNotEmpty()) eventData.append('\n')
                        eventData.append(line.removePrefix("data:").trimStart())
                    }
                    else -> Unit
                }
            }
            flushEvent()

            if (messages.isEmpty()) {
                throw IOException("No JSON-RPC payload received in MCP SSE stream")
            }
            return messages.lastOrNull { obj ->
                obj.has("id") && obj.optInt("id", -1) == expectedId
            } ?: messages.lastOrNull { obj ->
                obj.has("result") || obj.has("error")
            } ?: throw IOException("MCP SSE stream contained no JSON-RPC result")
        }

        internal fun parseToolsList(endpoint: McpEndpointConfig, result: JSONObject): List<McpDiscoveredTool> {
            val arr = result.optJSONArray("tools") ?: return emptyList()
            return buildList {
                for (i in 0 until arr.length()) {
                    val toolObj = arr.optJSONObject(i) ?: continue
                    val toolName = toolObj.optString("name", "").trim()
                    if (toolName.isEmpty()) continue
                    val description = toolObj.optString("description", "").trim()
                        .ifEmpty { "MCP tool '$toolName' from ${endpoint.name}" }
                    val rawSchema = toolObj.optJSONObject("inputSchema")
                        ?: JSONObject().put("type", "object").put("properties", JSONObject())
                    val schemaString = rawSchema.toString()
                    if (schemaString.length > MAX_SCHEMA_CHARS) continue
                    add(
                        McpDiscoveredTool(
                            endpointId = endpoint.id,
                            endpointName = endpoint.name,
                            toolName = toolName,
                            description = description.take(500),
                            inputSchemaJson = schemaString
                        )
                    )
                }
            }
        }

        internal fun parseInitializeResult(result: JSONObject): McpServerInfo {
            val caps = result.optJSONObject("capabilities")
            val serverInfo = result.optJSONObject("serverInfo")
            return McpServerInfo(
                protocolVersion = result.optString("protocolVersion", "").trim(),
                serverName = serverInfo?.optString("name", "")?.trim().orEmpty(),
                serverVersion = serverInfo?.optString("version", "")?.trim().orEmpty(),
                supportsTools = caps == null || caps.has("tools"),
                supportsResources = caps?.has("resources") == true,
                supportsPrompts = caps?.has("prompts") == true
            )
        }

        internal fun parseResourcesList(endpoint: McpEndpointConfig, result: JSONObject): McpPage<McpResource> {
            val arr = result.optJSONArray("resources")
            val items = buildList {
                if (arr != null) for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val uri = obj.optString("uri", "").trim()
                    if (uri.isEmpty()) continue
                    add(
                        McpResource(
                            endpointId = endpoint.id,
                            uri = uri.take(2048),
                            name = obj.optString("name", "").trim().ifEmpty { uri }.take(200),
                            description = obj.optString("description", "").trim().take(300),
                            mimeType = obj.optString("mimeType", "").trim().take(100)
                        )
                    )
                }
            }
            return McpPage(items, nextCursorOf(result))
        }

        internal fun parsePromptsList(endpoint: McpEndpointConfig, result: JSONObject): McpPage<McpPrompt> {
            val arr = result.optJSONArray("prompts")
            val items = buildList {
                if (arr != null) for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val name = obj.optString("name", "").trim()
                    if (name.isEmpty()) continue
                    val argArr = obj.optJSONArray("arguments")
                    val args = buildList {
                        if (argArr != null) for (j in 0 until argArr.length()) {
                            val a = argArr.optJSONObject(j) ?: continue
                            val argName = a.optString("name", "").trim()
                            if (argName.isEmpty()) continue
                            add(
                                McpPromptArgument(
                                    name = argName,
                                    description = a.optString("description", "").trim().take(200),
                                    required = a.optBoolean("required", false)
                                )
                            )
                        }
                    }
                    add(
                        McpPrompt(
                            endpointId = endpoint.id,
                            name = name.take(200),
                            description = obj.optString("description", "").trim().take(300),
                            arguments = args
                        )
                    )
                }
            }
            return McpPage(items, nextCursorOf(result))
        }

        private fun nextCursorOf(result: JSONObject): String? =
            result.optString("nextCursor", "").trim().takeIf { it.isNotEmpty() }

        /** Text contents joined; binary contents are skipped with a note so the model knows something was left out. */
        internal fun formatResourceContents(result: JSONObject, maxOutputChars: Int): String {
            val contents = result.optJSONArray("contents")
            if (contents == null || contents.length() == 0) return "(The resource is empty.)"
            val text = buildString {
                for (i in 0 until contents.length()) {
                    val item = contents.optJSONObject(i) ?: continue
                    val uri = item.optString("uri", "")
                    val mime = item.optString("mimeType", "")
                    val part = when {
                        item.has("text") -> item.optString("text", "")
                        item.has("blob") -> "[Binary content omitted: ${mime.ifBlank { "unknown type" }}, " +
                            "${item.optString("blob", "").length} base64 chars]"
                        else -> "[Unsupported content omitted]"
                    }
                    if (isNotEmpty()) append("\n\n")
                    if (contents.length() > 1 && uri.isNotBlank()) append("[").append(uri).append("]\n")
                    append(part)
                }
            }
            return truncateOutput(text.ifBlank { "(The resource is empty.)" }, maxOutputChars)
        }

        internal fun formatPromptResult(result: JSONObject, maxOutputChars: Int): String {
            val messages = result.optJSONArray("messages")
            val text = buildString {
                result.optString("description", "").trim().takeIf { it.isNotEmpty() }?.let {
                    append("Description: ").append(it)
                }
                if (messages != null) for (i in 0 until messages.length()) {
                    val msg = messages.optJSONObject(i) ?: continue
                    val role = msg.optString("role", "user")
                    val body = when (val content = msg.opt("content")) {
                        is JSONObject -> promptContentText(content)
                        is JSONArray -> (0 until content.length()).mapNotNull { content.optJSONObject(it) }
                            .joinToString("\n") { promptContentText(it) }
                        null -> ""
                        else -> content.toString()
                    }
                    if (isNotEmpty()) append("\n\n")
                    append("[").append(role).append("]\n").append(body)
                }
            }
            return truncateOutput(text.ifBlank { "(The prompt returned no messages.)" }, maxOutputChars)
        }

        private fun promptContentText(content: JSONObject): String = when (content.optString("type")) {
            "text" -> content.optString("text", "")
            "resource" -> {
                val resource = content.optJSONObject("resource")
                when {
                    resource != null && resource.has("text") -> resource.optString("text", "")
                    else -> "[Binary resource omitted]"
                }
            }
            "image", "audio" -> "[${content.optString("type")} content omitted]"
            else -> content.toString()
        }

        private fun truncateOutput(text: String, maxOutputChars: Int): String =
            if (text.length > maxOutputChars) text.take(maxOutputChars) + "\n[Truncated after $maxOutputChars chars]" else text

        internal fun formatToolResult(result: JSONObject, maxOutputChars: Int): String {
            val isError = result.optBoolean("isError", false)
            val contentArray = result.optJSONArray("content")
            val text = if (contentArray != null && contentArray.length() > 0) {
                buildString {
                    for (i in 0 until contentArray.length()) {
                        val item = contentArray.optJSONObject(i) ?: continue
                        val part = when (item.optString("type")) {
                            "text" -> item.optString("text", "")
                            else -> item.toString()
                        }
                        if (part.isNotBlank()) {
                            if (isNotEmpty()) append('\n')
                            append(part)
                        }
                    }
                }.ifBlank { result.toString() }
            } else {
                result.toString()
            }
            val prefixed = if (isError && !text.startsWith("Error", ignoreCase = true)) {
                "Error: $text"
            } else text
            return if (prefixed.length > maxOutputChars) {
                prefixed.take(maxOutputChars) + "\n[Truncated after $maxOutputChars chars]"
            } else prefixed
        }
    }
}

/**
 * Coordinates MCP endpoint configuration, tool discovery cache, and explicit user per-tool approval.
 */
object McpToolRegistry {
    private const val PREFS_NAME = "solus_mcp_cache"
    private const val KEY_DISCOVERED_TOOLS = "discovered_tools_json"

    private val client = McpJsonRpcClient()
    private val _state = MutableStateFlow(McpClientState())
    val state: StateFlow<McpClientState> = _state.asStateFlow()

    private val refreshMutex = Mutex()
    private val cacheLock = Any()
    @Volatile
    private var cacheLoaded = false

    fun syncFromSettings(context: Context) {
        val appContext = context.applicationContext
        val settings = AppSettings.getInstance(appContext).settings.value
        val endpoints = runCatching { McpConfigCodec.decode(settings.mcpEndpointsJson) }.getOrDefault(emptyList())
        val validEndpointIds = endpoints.mapTo(mutableSetOf()) { it.id }
        val loadedTools = synchronized(cacheLock) {
            if (!cacheLoaded) {
                cacheLoaded = true
                readCachedTools(appContext)
            } else {
                _state.value.discoveredTools
            }
        }
        val filteredTools = loadedTools.filter { it.endpointId in validEndpointIds }
        if (filteredTools.size != loadedTools.size) {
            writeCachedTools(appContext, filteredTools)
        }
        _state.update { current ->
            current.copy(
                enabled = settings.mcpEnabled,
                endpoints = endpoints,
                discoveredTools = filteredTools,
                approvedToolKeys = settings.approvedMcpTools
            )
        }
    }

    suspend fun refreshTools(context: Context): Result<List<McpDiscoveredTool>> = refreshMutex.withLock {
        val appContext = context.applicationContext
        syncFromSettings(appContext)
        val endpoints = _state.value.endpoints.filter { it.enabled }
        val previousToolsByEndpoint = _state.value.discoveredTools.groupBy { it.endpointId }
        _state.update { it.copy(isRefreshing = true, lastError = null) }
        val collected = mutableListOf<McpDiscoveredTool>()
        val errors = mutableListOf<String>()

        for (endpoint in endpoints) {
            setStatus(endpoint.id, McpServerStatus(McpServerStatusKind.CHECKING))
            try {
                val result = client.check(endpoint)
                collected.addAll(result.tools)
                setStatus(endpoint.id, result.toStatus())
            } catch (cancelled: CancellationException) {
                setStatus(endpoint.id, McpServerStatus())
                _state.update { it.copy(isRefreshing = false) }
                throw cancelled
            } catch (failure: Exception) {
                // Keep previously cached tools for this endpoint on transient failure.
                collected.addAll(previousToolsByEndpoint[endpoint.id].orEmpty())
                val message = failure.message ?: "discovery failed"
                errors.add("${endpoint.name}: $message")
                setStatus(endpoint.id, McpServerStatus(McpServerStatusKind.ERROR, message = message.take(200)))
            }
        }

        val errorSummary = errors.takeIf { it.isNotEmpty() }?.joinToString("; ")
        writeCachedTools(appContext, collected)
        _state.update {
            it.copy(
                discoveredTools = collected,
                isRefreshing = false,
                lastError = errorSummary
            )
        }
        if (errors.isEmpty()) Result.success(collected)
        else Result.failure(IOException(errorSummary ?: "MCP discovery failed"))
    }

    /** Settings "Check" / "Reconnect": initialize + lists for one endpoint, optionally from a fresh session. */
    suspend fun checkEndpoint(
        context: Context,
        endpointId: String,
        reconnect: Boolean = false
    ): Result<McpCheckResult> {
        val appContext = context.applicationContext
        syncFromSettings(appContext)
        val endpoint = _state.value.endpoints.firstOrNull { it.id == endpointId }
            ?: return Result.failure(IllegalArgumentException("Unknown MCP server"))
        setStatus(endpointId, McpServerStatus(McpServerStatusKind.CHECKING))
        return try {
            val result = client.check(endpoint, reconnect)
            _state.update { current ->
                current.copy(discoveredTools = current.discoveredTools.filterNot { it.endpointId == endpointId } + result.tools)
            }
            writeCachedTools(appContext, _state.value.discoveredTools)
            setStatus(endpointId, result.toStatus())
            Result.success(result)
        } catch (cancelled: CancellationException) {
            setStatus(endpointId, McpServerStatus())
            throw cancelled
        } catch (failure: Exception) {
            val message = failure.message ?: "check failed"
            setStatus(endpointId, McpServerStatus(McpServerStatusKind.ERROR, message = message.take(200)))
            Result.failure(failure)
        }
    }

    private fun setStatus(endpointId: String, status: McpServerStatus) {
        _state.update { it.copy(serverStatus = it.serverStatus + (endpointId to status)) }
    }

    /**
     * Adapters for every discovered tool of an enabled endpoint when [exposeAll] (each call then goes through the
     * permission card, except keys in [approvedKeys]); otherwise only the approved ones.
     */
    fun approvedToolsForConversation(
        context: Context,
        approvedKeysOverride: Set<String>? = null,
        exposeAll: Boolean = false
    ): List<ChatTool> {
        val appContext = context.applicationContext
        syncFromSettings(appContext)
        val settings = AppSettings.getInstance(appContext).settings.value
        if (!settings.mcpEnabled) return emptyList()
        val endpointsById = _state.value.endpoints.filter { it.enabled }.associateBy { it.id }
        val approvedKeys = approvedKeysOverride ?: settings.approvedMcpTools
        return _state.value.discoveredTools.mapNotNull { tool ->
            val endpoint = endpointsById[tool.endpointId] ?: return@mapNotNull null
            if (!exposeAll && tool.approvalKey !in approvedKeys) return@mapNotNull null
            McpToolAdapter(
                context = appContext,
                endpoint = endpoint,
                descriptor = tool,
                rpcClient = client
            )
        }
    }

    /** `mcp_list_resources`, `mcp_read_resource` and `mcp_get_prompt`; empty unless an endpoint is enabled. */
    fun resourceTools(context: Context): List<ChatTool> {
        val appContext = context.applicationContext
        syncFromSettings(appContext)
        if (!_state.value.enabled || _state.value.endpoints.none { it.enabled }) return emptyList()
        return McpModelTools.create(client) { enabledEndpoints() }
    }

    fun enabledEndpoints(): List<McpEndpointConfig> =
        _state.value.takeIf { it.enabled }?.endpoints?.filter { it.enabled }.orEmpty()

    /** True when [toolName] is a discovered tool whose approval key is in the "always allowed" list. */
    fun isPreApproved(toolName: String): Boolean =
        McpPermissions.isPreApproved(toolName, _state.value.discoveredTools, _state.value.approvedToolKeys)

    /** The endpoint a permission card should name for [toolName] / [argumentsJson], if it can be determined. */
    fun endpointForTool(toolName: String, argumentsJson: String): McpEndpointConfig? =
        McpPermissions.endpointFor(toolName, argumentsJson, _state.value.discoveredTools, _state.value.endpoints)

    private fun readCachedTools(context: Context): List<McpDiscoveredTool> {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_DISCOVERED_TOOLS, "[]") ?: "[]"
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val endpointId = obj.optString("endpointId", "")
                    val toolName = obj.optString("toolName", "")
                    if (endpointId.isBlank() || toolName.isBlank()) continue
                    add(
                        McpDiscoveredTool(
                            endpointId = endpointId,
                            endpointName = obj.optString("endpointName", endpointId),
                            toolName = toolName,
                            description = obj.optString("description", ""),
                            inputSchemaJson = obj.optString(
                                "inputSchemaJson",
                                """{"type":"object","properties":{}}"""
                            )
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun writeCachedTools(context: Context, tools: List<McpDiscoveredTool>) {
        val arr = JSONArray()
        tools.forEach { tool ->
            arr.put(
                JSONObject()
                    .put("endpointId", tool.endpointId)
                    .put("endpointName", tool.endpointName)
                    .put("toolName", tool.toolName)
                    .put("description", tool.description)
                    .put("inputSchemaJson", tool.inputSchemaJson)
            )
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_DISCOVERED_TOOLS, arr.toString())
            .apply()
    }
}

/**
 * Exposes a single discovered MCP tool via Solus's [ChatTool] contract. Tools outside the approved list are
 * only registered on paths that show a permission card first.
 */
class McpToolAdapter(
    private val context: Context?,
    private val endpoint: McpEndpointConfig,
    private val descriptor: McpDiscoveredTool,
    private val rpcClient: McpJsonRpcClient = McpJsonRpcClient(),
    private val approvalChecker: ((String) -> Boolean)? = null
) : ChatTool {

    override val name: String = toolNameFor(descriptor)

    override fun getToolDescriptionJsonString(): String {
        val schema = runCatching { JSONObject(descriptor.inputSchemaJson) }
            .getOrElse { JSONObject().put("type", "object").put("properties", JSONObject()) }
        return JSONObject()
            .put("name", name)
            .put("description", descriptor.description)
            .put("parameters", schema)
            .toString()
    }

    override fun execute(paramsJsonString: String): String {
        val isApproved = if (approvalChecker != null) {
            approvalChecker.invoke(descriptor.approvalKey)
        } else {
            val settings = context?.let { AppSettings.getInstance(it).settings.value }
            // Not-yet-approved tools may run only because the chat shows a permission card first.
            settings != null &&
                settings.mcpEnabled &&
                endpoint.enabled &&
                (descriptor.approvalKey in settings.approvedMcpTools || settings.askBeforeSensitiveTools)
        }
        if (!isApproved) {
            return "Error: MCP tool '${descriptor.toolName}' is not permitted by user settings."
        }
        return try {
            kotlinx.coroutines.runBlocking(Dispatchers.IO) {
                rpcClient.callTool(endpoint, descriptor.toolName, paramsJsonString)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            "Error: MCP tool call failed: ${failure.message ?: "unknown error"}"
        }
    }

    companion object {
        /** The model-facing name of [tool], also what the permission policy sees. */
        internal fun toolNameFor(tool: McpDiscoveredTool): String =
            sanitizeToolName("mcp_${tool.endpointId}_${tool.toolName}")

        internal fun sanitizeToolName(raw: String): String {
            val cleaned = raw.replace(Regex("[^a-zA-Z0-9_-]"), "_")
                .replace(Regex("_+"), "_")
                .trim('_')
                .ifEmpty { "mcp_tool" }
            return cleaned.take(64)
        }
    }
}
