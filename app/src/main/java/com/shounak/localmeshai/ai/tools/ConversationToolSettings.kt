package com.shounak.localmeshai.ai.tools

import com.shounak.localmeshai.utils.AppSettingsData

/** The settings used to construct a conversation, compared only at request boundaries. */
internal data class ConversationToolSettings(
    val enabled: Boolean,
    val documentSearch: Boolean,
    val skills: Set<String>,
    val customSkills: String,
    val mcpEnabled: Boolean = false,
    val mcpEndpointsJson: String = "[]",
    val approvedMcpTools: Set<String> = emptySet()
) {
    fun requiresRefresh(current: ConversationToolSettings): Boolean = this != current

    companion object {
        fun from(settings: AppSettingsData): ConversationToolSettings {
            val mcpApproved = if (settings.mcpEnabled) settings.approvedMcpTools else emptySet()
            val hasMcp = settings.mcpEnabled && mcpApproved.isNotEmpty()
            // Tool calling is the master switch: with it off the model gets no tools, no tool schema and no
            // tool-use prompt, and nothing (web search, MCP, skills) can run.
            if (!settings.enableToolCalling) {
                return ConversationToolSettings(false, false, emptySet(), "[]", false, "[]", emptySet())
            }
            val custom = CustomSkillCodec.decode(settings.customToolSkills).filter { it.id in settings.enabledToolSkills }.sortedBy { it.id }
            val available = SkillCatalog.defaults + SkillCatalog.builtins.map { it.id } + custom.map { it.id } + JavaScriptTool.NAME + ImageGenerationTool.NAME
            val effective = mutableSetOf<String>()
            effective.addAll(settings.enabledToolSkills.intersect(available).let {
                if (settings.enableRag) it else it - "search_documents"
            })
            if (settings.enableWebSearch) {
                effective.add("web_search")
            }
            return ConversationToolSettings(
                enabled = effective.isNotEmpty() || hasMcp,
                documentSearch = "search_documents" in effective,
                skills = effective,
                customSkills = if (custom.isEmpty()) "[]" else CustomSkillCodec.encode(custom),
                mcpEnabled = settings.mcpEnabled,
                mcpEndpointsJson = if (settings.mcpEnabled) settings.mcpEndpointsJson else "[]",
                approvedMcpTools = mcpApproved
            )
        }
    }
}
