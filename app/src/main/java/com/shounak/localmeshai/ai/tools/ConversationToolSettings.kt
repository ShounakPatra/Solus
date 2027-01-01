package com.shounak.localmeshai.ai.tools

import com.shounak.localmeshai.models.state.McpConfigCodec
import com.shounak.localmeshai.utils.AppSettingsData

/** The settings used to construct a conversation, compared only at request boundaries. */
internal data class ConversationToolSettings(
    val enabled: Boolean,
    val documentSearch: Boolean,
    val skills: Set<String>,
    val customSkills: String,
    val mcpEnabled: Boolean = false,
    val mcpEndpointsJson: String = "[]",
    val approvedMcpTools: Set<String> = emptySet(),
    /** Comma separated enabled SKILL.md package names; only non-empty while the use_skill toggle is on. */
    val skillPackages: String = "",
    /** MCP tools beyond the approved list are offered, each call guarded by a permission card. */
    val mcpPerCall: Boolean = false,
    /** USB/Bluetooth/storage tools are offered; only when permission cards are on, since every call needs one. */
    val hardwareTools: Boolean = false,
    /** run_javascript may call other tools through solus.call; needs permission cards, like [hardwareTools]. */
    val toolBridge: Boolean = false,
    /** save_skill and save_memory are offered; every call shows a permission card, so it needs cards on. */
    val selfLearning: Boolean = false
) {
    fun requiresRefresh(current: ConversationToolSettings): Boolean = this != current

    companion object {
        fun from(settings: AppSettingsData): ConversationToolSettings {
            val mcpApproved = if (settings.mcpEnabled) settings.approvedMcpTools else emptySet()
            val mcpPerCall = settings.mcpEnabled && settings.askBeforeSensitiveTools &&
                runCatching { McpConfigCodec.decode(settings.mcpEndpointsJson).any { it.enabled } }.getOrDefault(false)
            val hasMcp = settings.mcpEnabled && (mcpApproved.isNotEmpty() || mcpPerCall)
            val hardware = settings.enableHardwareTools && settings.askBeforeSensitiveTools
            // Tool calling is the master switch: with it off the model gets no tools, no tool schema and no
            // tool-use prompt, and nothing (web search, MCP, hardware, skills) can run.
            if (!settings.enableToolCalling) {
                return ConversationToolSettings(false, false, emptySet(), "[]", false, "[]", emptySet())
            }
            val custom = CustomSkillCodec.decode(settings.customToolSkills).filter { it.id in settings.enabledToolSkills }.sortedBy { it.id }
            val available = SkillCatalog.defaults + SkillCatalog.builtins.map { it.id } + custom.map { it.id } + JavaScriptTool.NAME + ImageGenerationTool.NAME + SkillPackageTools.USE_SKILL
            val effective = mutableSetOf<String>()
            effective.addAll(settings.enabledToolSkills.intersect(available).let {
                if (settings.enableRag) it else it - "search_documents"
            })
            if (settings.enableWebSearch) {
                effective.add("web_search")
            }
            return ConversationToolSettings(
                enabled = effective.isNotEmpty() || hasMcp || hardware,
                documentSearch = "search_documents" in effective,
                skills = effective,
                customSkills = if (custom.isEmpty()) "[]" else CustomSkillCodec.encode(custom),
                mcpEnabled = settings.mcpEnabled,
                mcpEndpointsJson = if (settings.mcpEnabled) settings.mcpEndpointsJson else "[]",
                approvedMcpTools = mcpApproved,
                skillPackages = if (SkillPackageTools.USE_SKILL in effective) {
                    SkillPackageFormat.encodeEnabled(SkillPackageFormat.parseEnabled(settings.enabledSkillPackages))
                } else "",
                mcpPerCall = mcpPerCall,
                hardwareTools = hardware,
                toolBridge = settings.askBeforeSensitiveTools && JavaScriptTool.NAME in effective,
                selfLearning = settings.askBeforeSensitiveTools && settings.enableSelfLearning && settings.enableToolCalling
            )
        }
    }
}
