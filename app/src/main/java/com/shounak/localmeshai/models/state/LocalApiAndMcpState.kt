package com.shounak.localmeshai.models.state

import androidx.compose.runtime.Immutable
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.security.SecureRandom
import java.util.Base64

const val DEFAULT_LOCAL_API_PORT = 11434
const val MIN_LOCAL_API_PORT = 1024
const val MAX_LOCAL_API_PORT = 65535

enum class McpTransport {
    AUTO,
    HTTP_JSON,
    HTTP_SSE
}

@Immutable
data class LocalApiServerState(
    val isRunning: Boolean = false,
    val bindHost: String = "127.0.0.1",
    val lanEnabled: Boolean = false,
    val port: Int = DEFAULT_LOCAL_API_PORT,
    val bearerToken: String = "",
    val activeRequests: Int = 0,
    val totalRequests: Long = 0L,
    val lastLatencyMs: Long = 0L,
    val lastError: String? = null
) {
    val displayHost: String
        get() = if (bindHost == "0.0.0.0") "<device-lan-ip>" else bindHost

    val baseUrl: String
        get() = "http://$displayHost:$port/v1"
}

@Immutable
data class McpEndpointConfig(
    val id: String,
    val name: String,
    val url: String,
    val enabled: Boolean = true,
    val transport: McpTransport = McpTransport.AUTO,
    val bearerToken: String = ""
)

@Immutable
data class McpDiscoveredTool(
    val endpointId: String,
    val endpointName: String,
    val toolName: String,
    val description: String,
    val inputSchemaJson: String = """{"type":"object","properties":{}}"""
) {
    val approvalKey: String
        get() = "$endpointId::$toolName"
}

@Immutable
data class McpResource(
    val endpointId: String,
    val uri: String,
    val name: String,
    val description: String = "",
    val mimeType: String = ""
)

@Immutable
data class McpPromptArgument(
    val name: String,
    val description: String = "",
    val required: Boolean = false
)

@Immutable
data class McpPrompt(
    val endpointId: String,
    val name: String,
    val description: String = "",
    val arguments: List<McpPromptArgument> = emptyList()
)

/** What an endpoint reported during `initialize` (capabilities decide which list calls are made). */
@Immutable
data class McpServerInfo(
    val protocolVersion: String = "",
    val serverName: String = "",
    val serverVersion: String = "",
    val supportsTools: Boolean = true,
    val supportsResources: Boolean = false,
    val supportsPrompts: Boolean = false
)

enum class McpServerStatusKind { NOT_CHECKED, CHECKING, CONNECTED, ERROR }

/** Per-endpoint result of the last "Check" / "Reconnect" in the settings UI. */
@Immutable
data class McpServerStatus(
    val kind: McpServerStatusKind = McpServerStatusKind.NOT_CHECKED,
    val toolCount: Int = 0,
    val resourceCount: Int = 0,
    val promptCount: Int = 0,
    val message: String? = null
)

@Immutable
data class McpClientState(
    val enabled: Boolean = false,
    val endpoints: List<McpEndpointConfig> = emptyList(),
    val discoveredTools: List<McpDiscoveredTool> = emptyList(),
    val approvedToolKeys: Set<String> = emptySet(),
    val isRefreshing: Boolean = false,
    val lastError: String? = null,
    val serverStatus: Map<String, McpServerStatus> = emptyMap()
)

object LocalApiTokenGenerator {
    private val random = SecureRandom()

    fun generateBearerToken(): String {
        val bytes = ByteArray(24)
        random.nextBytes(bytes)
        val encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        return "solus-$encoded"
    }
}

object McpConfigCodec {
    private const val MAX_ENDPOINTS = 16

    fun validateUrl(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        require(trimmed.isNotEmpty()) { "MCP server URL is required" }
        val uri = try {
            URI(trimmed)
        } catch (e: Exception) {
            throw IllegalArgumentException("Invalid MCP URL: ${e.message}", e)
        }
        val scheme = uri.scheme?.lowercase().orEmpty()
        require(scheme == "http" || scheme == "https") {
            "MCP server URL must use http:// or https://"
        }
        require(!uri.host.isNullOrBlank()) { "MCP server URL must include a host" }
        return trimmed
    }

    fun decode(rawJson: String): List<McpEndpointConfig> {
        if (rawJson.isBlank()) return emptyList()
        val array = try {
            JSONArray(rawJson)
        } catch (e: Exception) {
            throw IllegalArgumentException("Invalid MCP endpoint configuration JSON", e)
        }
        require(array.length() <= MAX_ENDPOINTS) { "At most $MAX_ENDPOINTS MCP endpoints are allowed" }
        val result = mutableListOf<McpEndpointConfig>()
        val seenIds = mutableSetOf<String>()
        for (i in 0 until array.length()) {
            val obj = array.getJSONObject(i)
            val id = obj.getString("id").trim()
            require(id.isNotEmpty() && id.matches(Regex("[a-zA-Z0-9_-]{1,64}"))) {
                "Invalid MCP endpoint id"
            }
            require(seenIds.add(id)) { "Duplicate MCP endpoint id: $id" }
            val name = obj.optString("name", id).trim().ifEmpty { id }
            val url = validateUrl(obj.getString("url"))
            val enabled = obj.optBoolean("enabled", true)
            val transport = runCatching {
                McpTransport.valueOf(obj.optString("transport", McpTransport.AUTO.name).uppercase())
            }.getOrDefault(McpTransport.AUTO)
            val bearer = obj.optString("bearerToken", "").trim()
            result.add(
                McpEndpointConfig(
                    id = id,
                    name = name,
                    url = url,
                    enabled = enabled,
                    transport = transport,
                    bearerToken = bearer
                )
            )
        }
        return result
    }

    fun encode(endpoints: List<McpEndpointConfig>): String {
        require(endpoints.size <= MAX_ENDPOINTS) { "At most $MAX_ENDPOINTS MCP endpoints are allowed" }
        val array = JSONArray()
        endpoints.forEach { endpoint ->
            val validatedUrl = validateUrl(endpoint.url)
            array.put(
                JSONObject().apply {
                    put("id", endpoint.id.trim())
                    put("name", endpoint.name.trim().ifEmpty { endpoint.id.trim() })
                    put("url", validatedUrl)
                    put("enabled", endpoint.enabled)
                    put("transport", endpoint.transport.name)
                    if (endpoint.bearerToken.isNotBlank()) {
                        put("bearerToken", endpoint.bearerToken.trim())
                    }
                }
            )
        }
        return array.toString()
    }
}
