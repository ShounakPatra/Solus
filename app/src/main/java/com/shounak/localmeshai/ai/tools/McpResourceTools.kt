package com.shounak.localmeshai.ai.tools

import com.shounak.localmeshai.models.state.McpDiscoveredTool
import com.shounak.localmeshai.models.state.McpEndpointConfig
import com.shounak.localmeshai.models.state.McpPrompt
import com.shounak.localmeshai.models.state.McpResource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject

/**
 * Pure helpers that map a tool call back to an MCP endpoint, so the permission policy can name the server
 * and so "always allowed" tools skip the card. Kept free of Android types for JVM tests.
 */
internal object McpPermissions {
    /** True when [toolName] is exactly one discovered tool whose approval key is in [approvedKeys]. */
    fun isPreApproved(toolName: String, discovered: List<McpDiscoveredTool>, approvedKeys: Set<String>): Boolean {
        val matches = discovered.filter { McpToolAdapter.toolNameFor(it) == toolName }
        return matches.size == 1 && matches[0].approvalKey in approvedKeys
    }

    fun endpointFor(
        toolName: String,
        argumentsJson: String,
        discovered: List<McpDiscoveredTool>,
        endpoints: List<McpEndpointConfig>
    ): McpEndpointConfig? {
        if (toolName in McpModelTools.NAMES) {
            val server = runCatching { JSONObject(argumentsJson).optString("server", "") }.getOrDefault("")
            return McpModelTools.resolveServer(endpoints, server)
        }
        val tool = discovered.filter { McpToolAdapter.toolNameFor(it) == toolName }.singleOrNull() ?: return null
        return endpoints.firstOrNull { it.id == tool.endpointId }
    }
}

/** `mcp_list_resources`, `mcp_read_resource` and `mcp_get_prompt`: model-facing access to resources and prompts. */
internal object McpModelTools {
    const val LIST_RESOURCES = "mcp_list_resources"
    const val READ_RESOURCE = "mcp_read_resource"
    const val GET_PROMPT = "mcp_get_prompt"
    val NAMES = setOf(LIST_RESOURCES, READ_RESOURCE, GET_PROMPT)

    private const val MAX_OUTPUT_CHARS = 12_000

    /** Matches an enabled endpoint by id or (case-insensitive) name; blank [server] works only with one endpoint. */
    fun resolveServer(endpoints: List<McpEndpointConfig>, server: String?): McpEndpointConfig? {
        val enabled = endpoints.filter { it.enabled }
        val wanted = server?.trim().orEmpty()
        if (wanted.isEmpty()) return enabled.singleOrNull()
        return enabled.firstOrNull { it.id == wanted }
            ?: enabled.firstOrNull { it.name.equals(wanted, ignoreCase = true) }
    }

    fun serverHint(endpoints: List<McpEndpointConfig>): String {
        val enabled = endpoints.filter { it.enabled }
        return if (enabled.isEmpty()) "No MCP server is enabled."
        else "Available servers: " + enabled.joinToString("; ") { "\"${it.name}\" (id ${it.id})" }
    }

    fun create(client: McpJsonRpcClient, endpoints: () -> List<McpEndpointConfig>): List<ChatTool> = listOf(
        ListResourcesTool(client, endpoints),
        ReadResourceTool(client, endpoints),
        GetPromptTool(client, endpoints)
    )

    internal fun formatListing(
        endpoint: McpEndpointConfig,
        resources: List<McpResource>,
        prompts: List<McpPrompt>,
        resourcesSupported: Boolean,
        promptsSupported: Boolean
    ): String = buildString {
        append("Server \"").append(endpoint.name).append("\" (id ").append(endpoint.id).append("):\n")
        append("Resources:")
        if (!resourcesSupported) append(" not supported by this server\n")
        else if (resources.isEmpty()) append(" none\n")
        else {
            append('\n')
            resources.forEach { r ->
                append("- ").append(r.uri)
                if (r.name != r.uri) append(" — ").append(r.name)
                if (r.mimeType.isNotBlank()) append(" [").append(r.mimeType).append(']')
                if (r.description.isNotBlank()) append(": ").append(r.description)
                append('\n')
            }
        }
        append("Prompts:")
        if (!promptsSupported) append(" not supported by this server\n")
        else if (prompts.isEmpty()) append(" none\n")
        else {
            append('\n')
            prompts.forEach { p ->
                append("- ").append(p.name)
                if (p.arguments.isNotEmpty()) {
                    append(" (arguments: ")
                    append(p.arguments.joinToString(", ") { if (it.required) "${it.name}*" else it.name })
                    append(')')
                }
                if (p.description.isNotBlank()) append(": ").append(p.description)
                append('\n')
            }
        }
    }

    private abstract class Base(
        protected val client: McpJsonRpcClient,
        protected val endpoints: () -> List<McpEndpointConfig>
    ) : ChatTool {
        protected fun parse(params: String): JSONObject? =
            runCatching { if (params.isBlank()) JSONObject() else JSONObject(params) }.getOrNull()

        protected fun serverProperty(): JSONObject = JSONObject()
            .put("type", "string")
            .put("description", "MCP server id or name. " + serverHint(endpoints()))

        protected fun description(properties: JSONObject, required: List<String>, text: String): String =
            JSONObject()
                .put("name", name)
                .put("description", text)
                .put(
                    "parameters",
                    JSONObject().put("type", "object").put("properties", properties)
                        .put("required", JSONArray(required))
                )
                .toString()

        protected fun truncate(text: String): String =
            if (text.length > MAX_OUTPUT_CHARS) text.take(MAX_OUTPUT_CHARS) + "\n[Truncated after $MAX_OUTPUT_CHARS chars]" else text

        protected fun unknownServer(server: String): String =
            "Error: ${if (server.isBlank()) "specify which MCP server" else "unknown MCP server '$server'"}. ${serverHint(endpoints())}"

        protected fun guarded(block: suspend () -> String): String = try {
            runBlocking(Dispatchers.IO) { block() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            "Error: MCP request failed: ${failure.message ?: "unknown error"}"
        }
    }

    private class ListResourcesTool(client: McpJsonRpcClient, endpoints: () -> List<McpEndpointConfig>) :
        Base(client, endpoints) {
        override val name = LIST_RESOURCES

        override fun getToolDescriptionJsonString(): String = description(
            JSONObject().put("server", serverProperty()),
            emptyList(),
            "List the resources and prompts offered by connected MCP servers. Omit server to list every enabled server."
        )

        override fun execute(paramsJsonString: String): String {
            val args = parse(paramsJsonString) ?: return "Error: arguments must be a JSON object"
            val server = args.optString("server", "").trim()
            val targets = if (server.isEmpty()) endpoints().filter { it.enabled }
            else listOfNotNull(resolveServer(endpoints(), server))
            if (targets.isEmpty()) return unknownServer(server)
            return guarded {
                val text = buildString {
                    targets.forEach { endpoint ->
                        if (isNotEmpty()) append('\n')
                        try {
                            val info = client.serverInfo(endpoint)
                            val resources = if (info.supportsResources) client.listResources(endpoint) else emptyList<McpResource>()
                            val prompts = if (info.supportsPrompts) client.listPrompts(endpoint) else emptyList<McpPrompt>()
                            append(formatListing(endpoint, resources, prompts, info.supportsResources, info.supportsPrompts))
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: Exception) {
                            append("Server \"").append(endpoint.name).append("\": Error: ")
                                .append(failure.message ?: "request failed").append('\n')
                        }
                    }
                }
                truncate(text.trimEnd())
            }
        }
    }

    private class ReadResourceTool(client: McpJsonRpcClient, endpoints: () -> List<McpEndpointConfig>) :
        Base(client, endpoints) {
        override val name = READ_RESOURCE

        override fun getToolDescriptionJsonString(): String = description(
            JSONObject()
                .put("server", serverProperty())
                .put("uri", JSONObject().put("type", "string").put("description", "Resource URI from mcp_list_resources")),
            listOf("server", "uri"),
            "Read the text of one resource from an MCP server. Binary resources are not returned."
        )

        override fun execute(paramsJsonString: String): String {
            val args = parse(paramsJsonString) ?: return "Error: arguments must be a JSON object"
            val server = args.optString("server", "").trim()
            val uri = args.optString("uri", "").trim()
            if (uri.isEmpty()) return "Error: uri is required"
            val endpoint = resolveServer(endpoints(), server) ?: return unknownServer(server)
            return guarded { client.readResource(endpoint, uri) }
        }
    }

    private class GetPromptTool(client: McpJsonRpcClient, endpoints: () -> List<McpEndpointConfig>) :
        Base(client, endpoints) {
        override val name = GET_PROMPT

        override fun getToolDescriptionJsonString(): String = description(
            JSONObject()
                .put("server", serverProperty())
                .put("name", JSONObject().put("type", "string").put("description", "Prompt name from mcp_list_resources"))
                .put(
                    "arguments",
                    JSONObject().put("type", "object").put("description", "Prompt arguments as string values")
                        .put("additionalProperties", JSONObject().put("type", "string"))
                ),
            listOf("server", "name"),
            "Fetch a prompt template from an MCP server, filled with the given arguments."
        )

        override fun execute(paramsJsonString: String): String {
            val args = parse(paramsJsonString) ?: return "Error: arguments must be a JSON object"
            val server = args.optString("server", "").trim()
            val promptName = args.optString("name", "").trim()
            if (promptName.isEmpty()) return "Error: name is required"
            val endpoint = resolveServer(endpoints(), server) ?: return unknownServer(server)
            val argObject = when (val raw = args.opt("arguments")) {
                is JSONObject -> raw
                is String -> runCatching { JSONObject(raw) }.getOrNull()
                else -> null
            }
            val promptArgs = LinkedHashMap<String, String>()
            if (argObject != null) {
                argObject.keys().forEach { key -> promptArgs[key] = argObject.optString(key, "") }
            }
            return guarded { client.getPrompt(endpoint, promptName, promptArgs) }
        }
    }
}
