package com.shounak.localmeshai.ai.tools

import android.content.Context
import com.shounak.localmeshai.models.state.McpClientState
import com.shounak.localmeshai.models.state.McpConfigCodec
import com.shounak.localmeshai.models.state.McpDiscoveredTool
import com.shounak.localmeshai.models.state.McpEndpointConfig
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
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Lightweight JSON-RPC 2.0 Model Context Protocol (MCP) client supporting HTTP and SSE responses
 * with strict timeout and payload-size guardrails.
 */
class McpJsonRpcClient(
    private val httpClient: OkHttpClient = defaultHttpClient(),
    private val maxResponseBytes: Int = DEFAULT_MAX_RESPONSE_BYTES,
    private val maxOutputChars: Int = DEFAULT_MAX_OUTPUT_CHARS
) {
    private val nextRequestId = AtomicInteger(1)
    private val sessionIds = ConcurrentHashMap<String, String>()

    suspend fun listTools(endpoint: McpEndpointConfig): List<McpDiscoveredTool> =
        withContext(Dispatchers.IO) {
            McpConfigCodec.validateUrl(endpoint.url)
            val result = executeRpc(
                endpoint = endpoint,
                method = "tools/list",
                params = JSONObject()
            )
            parseToolsList(endpoint, result)
        }

    suspend fun callTool(
        endpoint: McpEndpointConfig,
        toolName: String,
        argumentsJson: String
    ): String = withContext(Dispatchers.IO) {
        McpConfigCodec.validateUrl(endpoint.url)
        val argsObj = parseArgumentsObject(argumentsJson)
        val params = JSONObject()
            .put("name", toolName)
            .put("arguments", argsObj)
        val result = executeRpc(
            endpoint = endpoint,
            method = "tools/call",
            params = params
        )
        formatToolResult(result, maxOutputChars)
    }

    private suspend fun executeRpc(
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
        endpoint.bearerToken.trim().takeIf { it.isNotEmpty() }?.let { token ->
            reqBuilder.header("Authorization", "Bearer $token")
        }

        val call = httpClient.newCall(reqBuilder.build())
        val cancelHandle = coroutineContext[Job]?.abortTransportOnCancellation { call.cancel() }
        try {
            call.execute().use { response ->
                response.header("Mcp-Session-Id")?.takeIf { it.isNotBlank() }?.let { sid ->
                    sessionIds[endpoint.id] = sid
                }
                val body = response.body
                val rawBody = readBoundedUtf8(body, maxResponseBytes)
                if (!response.isSuccessful) {
                    val snippet = rawBody.take(240).replace('\n', ' ')
                    throw IOException("MCP HTTP ${response.code}: $snippet")
                }
                val contentType = response.header("Content-Type").orEmpty()
                return parseJsonRpcEnvelope(
                    contentType = contentType,
                    rawBody = rawBody,
                    expectedId = rpcId
                )
            }
        } finally {
            cancelHandle?.dispose()
        }
    }

    companion object {
        const val DEFAULT_MAX_RESPONSE_BYTES = 512 * 1024
        const val DEFAULT_MAX_OUTPUT_CHARS = 12_000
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
                throw IOException("MCP JSON-RPC error $code: $msg")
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
            try {
                collected.addAll(client.listTools(endpoint))
            } catch (cancelled: CancellationException) {
                _state.update { it.copy(isRefreshing = false) }
                throw cancelled
            } catch (failure: Exception) {
                // Keep previously cached tools for this endpoint on transient failure.
                collected.addAll(previousToolsByEndpoint[endpoint.id].orEmpty())
                errors.add("${endpoint.name}: ${failure.message ?: "discovery failed"}")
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

    fun approvedToolsForConversation(
        context: Context,
        approvedKeysOverride: Set<String>? = null
    ): List<ChatTool> {
        val appContext = context.applicationContext
        syncFromSettings(appContext)
        val settings = AppSettings.getInstance(appContext).settings.value
        if (!settings.mcpEnabled) return emptyList()
        val endpointsById = _state.value.endpoints.filter { it.enabled }.associateBy { it.id }
        val approvedKeys = approvedKeysOverride ?: settings.approvedMcpTools
        return _state.value.discoveredTools.mapNotNull { tool ->
            val endpoint = endpointsById[tool.endpointId] ?: return@mapNotNull null
            if (tool.approvalKey !in approvedKeys) return@mapNotNull null
            McpToolAdapter(
                context = appContext,
                endpoint = endpoint,
                descriptor = tool,
                rpcClient = client
            )
        }
    }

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
 * Exposes a single user-approved MCP tool via Solus's [ChatTool] contract.
 */
class McpToolAdapter(
    private val context: Context?,
    private val endpoint: McpEndpointConfig,
    private val descriptor: McpDiscoveredTool,
    private val rpcClient: McpJsonRpcClient = McpJsonRpcClient(),
    private val approvalChecker: ((String) -> Boolean)? = null
) : ChatTool {

    override val name: String = sanitizeToolName("mcp_${descriptor.endpointId}_${descriptor.toolName}")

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
            settings != null &&
                settings.mcpEnabled &&
                endpoint.enabled &&
                descriptor.approvalKey in settings.approvedMcpTools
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
        internal fun sanitizeToolName(raw: String): String {
            val cleaned = raw.replace(Regex("[^a-zA-Z0-9_-]"), "_")
                .replace(Regex("_+"), "_")
                .trim('_')
                .ifEmpty { "mcp_tool" }
            return cleaned.take(64)
        }
    }
}
