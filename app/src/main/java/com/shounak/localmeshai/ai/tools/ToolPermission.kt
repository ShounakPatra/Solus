package com.shounak.localmeshai.ai.tools

import com.shounak.localmeshai.ai.hardware.HardwareToolNames
import com.shounak.localmeshai.ai.hardware.HardwareToolPolicy
import com.shounak.localmeshai.models.state.McpEndpointConfig
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.net.URI
import java.util.UUID

/** How much trust a tool call needs before it runs. */
enum class ToolRisk { SAFE, ASK }

/** The user's answer to a [ToolPermissionRequest]. */
enum class PermissionDecision { ALLOW_ONCE, ALLOW_ALWAYS_THIS_CHAT, DENY }

data class ToolPermissionRequest(
    val id: String,
    val toolName: String,
    /** Human readable tool name, shown as "Allow <title>?". */
    val title: String,
    /** Arguments as sent by the model, truncated for display. */
    val argumentsPreview: String,
    /** Extra context such as what the tool talks to. */
    val detail: String
)

/** Classification and wording for permission prompts. Extend [riskOf] when new sensitive tools are added. */
object ToolPermissionPolicy {
    const val PREVIEW_LIMIT = 600
    const val DENIED_RESULT =
        """{"status":"denied_by_user","note":"The user declined this action. Do not retry it; continue without it or ask the user."}"""

    private val askToolNames = setOf(JavaScriptTool.NAME, ImageGenerationTool.NAME, "web_search", SkillPackageTools.RUN_SCRIPT) + SelfLearningTools.NAMES

    fun riskOf(toolName: String): ToolRisk = when {
        toolName in askToolNames -> ToolRisk.ASK
        toolName.startsWith("mcp_") -> ToolRisk.ASK
        toolName in HardwareToolNames.ASK -> ToolRisk.ASK
        else -> ToolRisk.SAFE
    }

    fun titleOf(toolName: String): String = when {
        toolName == JavaScriptTool.NAME -> "JavaScript"
        toolName == ImageGenerationTool.NAME -> "image generation"
        toolName == "web_search" -> "web search"
        toolName == SkillPackageTools.RUN_SCRIPT -> "skill script"
        toolName == SelfLearningTools.SAVE_SKILL -> "saving a new skill"
        toolName == SelfLearningTools.SAVE_MEMORY -> "saving a memory"
        toolName in HardwareToolNames.ALL -> HardwareToolPolicy.title(toolName)
        toolName == McpModelTools.LIST_RESOURCES -> "MCP resource list"
        toolName == McpModelTools.READ_RESOURCE -> "MCP resource read"
        toolName == McpModelTools.GET_PROMPT -> "MCP prompt"
        toolName.startsWith("mcp_") -> "MCP tool $toolName"
        else -> toolName
    }

    /** `host` or `host:port` of an MCP endpoint URL, never user info or path. Empty when it cannot be parsed. */
    fun hostOf(url: String): String = runCatching {
        val uri = URI(url.trim())
        val host = uri.host.orEmpty()
        if (host.isEmpty()) "" else if (uri.port != -1) "$host:${uri.port}" else host
    }.getOrDefault("")

    /**
     * Wording for the card body. [endpointLookup] maps (tool name, arguments) to the MCP endpoint involved so the card
     * can name the server; it stays a lambda so this object has no dependency on the registry or Android.
     */
    fun detailOf(
        toolName: String,
        argumentsJson: String,
        endpointLookup: (String, String) -> McpEndpointConfig?
    ): String {
        if (toolName in HardwareToolNames.ALL) return HardwareToolPolicy.detail(toolName, argumentsJson)
        if (toolName in SelfLearningTools.NAMES) return SelfLearningTools.detail(toolName, argumentsJson)
        if (toolName == JavaScriptTool.NAME && argumentsJson.contains("solus.call")) {
            return detailOf(toolName) + " The code asks to use other tools through solus.call; each one needs its own permission."
        }
        if (!toolName.startsWith("mcp_")) return detailOf(toolName)
        val endpoint = endpointLookup(toolName, argumentsJson) ?: return detailOf(toolName)
        val host = hostOf(endpoint.url)
        val where = "MCP server \"${endpoint.name}\"" + if (host.isNotEmpty()) " ($host)" else ""
        return when (toolName) {
            McpModelTools.LIST_RESOURCES -> "Asks $where over the network which resources and prompts it offers."
            McpModelTools.READ_RESOURCE -> "Reads a resource from $where over the network."
            McpModelTools.GET_PROMPT -> "Fetches a prompt from $where over the network."
            else -> "Calls a tool on $where over the network."
        }
    }

    /**
     * Key for "Always in this chat". MCP calls are scoped to the server so allowing `mcp_read_resource` on one
     * server does not allow it on another.
     */
    fun rememberKey(
        toolName: String,
        argumentsJson: String,
        endpointLookup: (String, String) -> McpEndpointConfig?
    ): String {
        if (!toolName.startsWith("mcp_")) return toolName
        val endpoint = endpointLookup(toolName, argumentsJson) ?: return toolName
        return "$toolName@${endpoint.id}"
    }

    fun detailOf(toolName: String): String = when {
        toolName == JavaScriptTool.NAME -> "Runs the code below in Solus's sandbox on this device."
        toolName == ImageGenerationTool.NAME -> "Generates an image on this device; it takes time and battery."
        toolName == "web_search" -> "Sends this query over the internet to your search provider."
        toolName == SkillPackageTools.RUN_SCRIPT -> "Runs a script from an installed skill package in Solus's offline JavaScript sandbox."
        toolName.startsWith("mcp_") -> "Calls an external MCP server over the network."
        else -> "Runs the tool \"$toolName\"."
    }

    fun preview(argumentsJson: String): String =
        if (argumentsJson.length <= PREVIEW_LIMIT) argumentsJson else argumentsJson.take(PREVIEW_LIMIT) + "…"
}

/**
 * App-scoped bridge between the tool loop (which suspends) and the chat UI (which shows the card).
 * One request is pending at a time; further requests queue behind it.
 */
object ToolPermissionBroker {
    private val queue = Mutex()
    private val lock = Any()
    private val _pending = MutableStateFlow<ToolPermissionRequest?>(null)
    val pending: StateFlow<ToolPermissionRequest?> = _pending.asStateFlow()

    private var current: CompletableDeferred<PermissionDecision>? = null
    private var currentId: String? = null
    private var epoch = 0

    private var allowedChatId: String? = null
    private val allowedTools = mutableSetOf<String>()

    /** Suspends until the user answers. Cancelling the generation completes as [PermissionDecision.DENY]. */
    suspend fun request(request: ToolPermissionRequest): PermissionDecision {
        val startEpoch = synchronized(lock) { epoch }
        return queue.withLock {
            val deferred = CompletableDeferred<PermissionDecision>()
            val cancelledWhileQueued = synchronized(lock) {
                if (epoch != startEpoch) true else {
                    current = deferred
                    currentId = request.id
                    false
                }
            }
            if (cancelledWhileQueued) return@withLock PermissionDecision.DENY
            _pending.value = request
            try {
                deferred.await()
            } finally {
                synchronized(lock) {
                    if (current === deferred) { current = null; currentId = null }
                }
                _pending.compareAndSet(request, null)
            }
        }
    }

    /** Called by the UI buttons. Ignored when [id] is not the pending request. */
    fun answer(id: String, decision: PermissionDecision) {
        val deferred = synchronized(lock) { if (currentId == id) current else null }
        deferred?.complete(decision)
    }

    /** Denies the pending request and every queued one. Call when a generation is stopped or closed. */
    fun cancelAll() {
        val deferred = synchronized(lock) { epoch++; current }
        deferred?.complete(PermissionDecision.DENY)
        _pending.value = null
    }

    fun isAlwaysAllowed(chatId: String, toolName: String): Boolean = synchronized(lock) {
        allowedChatId == chatId && toolName in allowedTools
    }

    /** Remembers [toolName] for [chatId] only; switching chats forgets the previous chat's choices. */
    fun rememberAlways(chatId: String, toolName: String) = synchronized(lock) {
        if (allowedChatId != chatId) { allowedChatId = chatId; allowedTools.clear() }
        allowedTools.add(toolName)
        Unit
    }

    fun forgetChat() = synchronized(lock) { allowedChatId = null; allowedTools.clear() }

    /**
     * Decides whether a tool call may run, asking the user when needed.
     * [askEnabled] is the global "Ask before sensitive tools" setting.
     */
    suspend fun authorize(
        chatId: String,
        toolName: String,
        argumentsJson: String,
        askEnabled: Boolean,
        /** Tools the user listed as "always allowed" in settings (MCP approved tools) skip the card. */
        isPreApproved: (String) -> Boolean = { false },
        endpointLookup: (String, String) -> McpEndpointConfig? = { _, _ -> null }
    ): PermissionDecision {
        if (!askEnabled || ToolPermissionPolicy.riskOf(toolName) == ToolRisk.SAFE) return PermissionDecision.ALLOW_ONCE
        if (isPreApproved(toolName)) return PermissionDecision.ALLOW_ONCE
        val rememberKey = ToolPermissionPolicy.rememberKey(toolName, argumentsJson, endpointLookup)
        if (isAlwaysAllowed(chatId, rememberKey)) return PermissionDecision.ALLOW_ONCE
        val decision = request(
            ToolPermissionRequest(
                id = UUID.randomUUID().toString(),
                toolName = toolName,
                title = ToolPermissionPolicy.titleOf(toolName),
                argumentsPreview = ToolPermissionPolicy.preview(argumentsJson),
                detail = ToolPermissionPolicy.detailOf(toolName, argumentsJson, endpointLookup)
            )
        )
        if (decision == PermissionDecision.ALLOW_ALWAYS_THIS_CHAT) {
            rememberAlways(chatId, rememberKey)
            return PermissionDecision.ALLOW_ONCE
        }
        return decision
    }
}

/** Bridges the LiteRT-LM SDK's synchronous tool callback to the suspending [ToolPermissionBroker]. */
object LiteRtToolPermission {
    /**
     * Returns a blocking authorizer for [ToolUseRecorder.recording]. The SDK runs tool callbacks on its own worker
     * thread; blocking it while the card is shown is fine because the card is driven by the broker's StateFlow.
     * If the callback is ever on the main thread it fails closed (DENY) instead of freezing the UI.
     * Stopping a generation calls [ToolPermissionBroker.cancelAll], which completes a waiting request as DENY.
     */
    fun blocking(
        isMainThread: () -> Boolean = { isAndroidMainThread() },
        authorize: suspend (toolName: String, argumentsJson: String) -> PermissionDecision
    ): (String, String) -> PermissionDecision = { toolName, argumentsJson ->
        if (isMainThread()) PermissionDecision.DENY
        else try {
            kotlinx.coroutines.runBlocking { authorize(toolName, argumentsJson) }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            PermissionDecision.DENY
        }
    }

    private fun isAndroidMainThread(): Boolean =
        runCatching { android.os.Looper.getMainLooper().thread === Thread.currentThread() }.getOrDefault(false)
}
