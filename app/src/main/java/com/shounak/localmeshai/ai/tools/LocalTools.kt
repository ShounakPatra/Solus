package com.shounak.localmeshai.ai.tools

import android.content.Context
import com.shounak.localmeshai.rag.RagManager
import com.shounak.localmeshai.utils.AppSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject

/** Snapshot tool availability at conversation creation, shared by text and vision. */
internal object LocalTools {
    /** The first MCP call of a session also performs the initialize handshake. */
    private const val MCP_TIMEOUT_MILLIS = 25_000L

    fun conversationConfig(base: com.google.ai.edge.litertlm.ConversationConfig?,
        tools: List<com.google.ai.edge.litertlm.ToolProvider>) = (base ?: com.google.ai.edge.litertlm.ConversationConfig()).copy(
        tools = tools, automaticToolCalling = true
    )

    fun forConversation(context: Context, settings: ConversationToolSettings = ConversationToolSettings.from(AppSettings.getInstance(context).settings.value),
        documentIds: () -> Set<String> = { emptySet() },
        /** True only on paths where [ToolCallingLoop] shows permission cards; unapproved MCP tools and MCP resources are exposed only there. */
        permissionGated: Boolean = false,
        /** Permission path for tools that run_javascript calls through solus.call; the bridge stays off without it. */
        bridgeAuthorizer: (suspend (toolName: String, argumentsJson: String) -> PermissionDecision)? = null,
        isCancelled: () -> Boolean): List<ChatTool> {
        // The bridge looks tools up when code runs, after this list is complete.
        var exposed: Map<String, ChatTool> = emptyMap()
        val packageStore = if (settings.skillPackages.isNotEmpty()) SkillPackageStore.get(context) else null
        val enabledPackages = SkillPackageFormat.parseEnabled(settings.skillPackages)
        val installedPackages = packageStore?.list().orEmpty().filter { it.name in enabledPackages }
        val tools = buildList<ChatTool> {
        if ("calculator" in settings.skills) add(CalculatorTool())
        if ("get_current_datetime" in settings.skills) add(CurrentDateTimeTool())
        if (JavaScriptTool.NAME in settings.skills) {
            val libraries = libraryCatalog(packageStore, installedPackages)
            val bridge = if (permissionGated && settings.toolBridge && bridgeAuthorizer != null) {
                ToolBridge({ name -> exposed[name] }, bridgeAuthorizer)
            } else null
            val tool = JavaScriptTool(context, libraries, bridge)
            add(if (bridge != null) BoundedSkillTool(tool, isCancelled, JavaScriptTool.BRIDGE_TIMEOUT_MILLIS)
                else BoundedSkillTool(tool, isCancelled))
        }
        if (ImageGenerationTool.NAME in settings.skills) add(BoundedSkillTool(ImageGenerationTool(context), isCancelled))
        if ("web_search" in settings.skills) add(WebSearchTool(context, isCancelled))
        if (settings.documentSearch && "search_documents" in settings.skills) {
            add(DocumentSearchTool(isCancelled = isCancelled) search@ { query ->
                val scope = documentIds().toSet()
                if (scope.isEmpty()) return@search JSONObject().put("status", "no_context_for_question")
                    .put("note", "No document was matched to this question, so nothing was searched. This does not establish whether this chat or the document library contains documents; do not claim that none exist. If the user means a document, ask which one, by name or by referring to it (for example \"in the contract\"), or to attach it if it is not in this chat.")
                    .put("matches", JSONArray()).toString()
                runBlocking(Dispatchers.IO) {
                    val settings = AppSettings.getInstance(context).settings.value
                    val retrieval = RagManager.getInstance(context).retrieveForChat(query,
                        topK = settings.ragTopK.coerceIn(1, 5), minScore = settings.ragMinSimilarity, timeoutMillis = 4_000L,
                        allowedDocumentIds = scope, allowGlobalSearch = false)
                    JSONObject().put("status", if (retrieval.unavailableReason == null) "ready" else "temporarily_unavailable")
                        .put("note", retrieval.unavailableReason ?: if (scope.isEmpty()) "No document search context is available for this question in the current chat. Do not use documents from other chats." else "Search completed within this chat's uploads")
                        .put("matches", JSONArray().apply {
                        retrieval.matches.forEach { match -> put(JSONObject()
                            .put("document", match.chunk.documentName).put("chunk", match.chunk.chunkIndex)
                            .put("text", match.chunk.text.take(2000))) }
                    }).toString()
                }
            })
        }
        val services = AndroidSkillServices(context, isCancelled)
        SkillCatalog.builtins.filter { it.id in settings.skills }.forEach {
            add(BoundedSkillTool(it.tool(services), isCancelled))
        }
        CustomSkillCodec.decode(settings.customSkills).filter { it.id in settings.skills }.forEach {
            add(BoundedSkillTool(it.definition().tool(services), isCancelled))
        }
        if (SkillPackageTools.USE_SKILL in settings.skills && packageStore != null) {
            val javascript = if (JavaScriptTool.NAME in settings.skills) {
                SkillPackageTools.JavaScriptSupport(bridge = permissionGated && settings.toolBridge && bridgeAuthorizer != null)
            } else null
            SkillPackageTools.tools(installedPackages, packageStore, javascript) { code ->
                JavaScriptTool(context).execute(JSONObject().put("code", code).toString())
            }.forEach { add(BoundedSkillTool(it, isCancelled)) }
        }
        if (permissionGated && settings.selfLearning) {
            val skillStore = packageStore ?: SkillPackageStore.get(context)
            add(BoundedSkillTool(SaveSkillTool(skillStore) { skillName ->
                AppSettings.getInstance(context).updateSettings {
                    it.copy(
                        enabledSkillPackages = SkillPackageFormat.encodeEnabled(SkillPackageFormat.parseEnabled(it.enabledSkillPackages) + skillName),
                        enabledToolSkills = it.enabledToolSkills + SkillPackageTools.USE_SKILL
                    )
                }
            }, isCancelled))
            add(BoundedSkillTool(SaveMemoryTool { content, category ->
                runBlocking(Dispatchers.IO) {
                    com.shounak.localmeshai.memory.PersistentMemoryManager.getInstance(context).addMemorySemantic(content, category) != null
                }
            }, isCancelled))
        }
        if (permissionGated && settings.hardwareTools) {
            HardwareTools.create(context).forEach { add(BoundedSkillTool(it, isCancelled, HardwareTools.TIMEOUT_MILLIS)) }
        }
        if (settings.mcpEnabled) {
            val perCall = permissionGated && settings.mcpPerCall
            if (perCall || settings.approvedMcpTools.isNotEmpty()) {
                McpToolRegistry.approvedToolsForConversation(context, settings.approvedMcpTools, exposeAll = perCall).forEach { tool ->
                    add(BoundedSkillTool(tool, isCancelled, MCP_TIMEOUT_MILLIS))
                }
            }
            if (perCall) {
                McpToolRegistry.resourceTools(context).forEach { tool ->
                    add(BoundedSkillTool(tool, isCancelled, MCP_TIMEOUT_MILLIS))
                }
            }
        }
    }
        exposed = tools.associateBy { it.name }
        return tools
    }

    /** Enabled skills that ship `lib/` files, or null when run_javascript has nothing to import. */
    private fun libraryCatalog(store: SkillPackageStore?, installed: List<SkillPackageInfo>): JavaScriptLibraries? {
        if (store == null) return null
        val catalog = installed.mapNotNull { info ->
            store.load(info.name)?.libraries?.takeIf { it.isNotEmpty() }?.let { info.name to it }
        }.toMap()
        return if (catalog.isEmpty()) null else JavaScriptLibraries(catalog) { skill, path -> store.readFile(skill, path) }
    }
}
