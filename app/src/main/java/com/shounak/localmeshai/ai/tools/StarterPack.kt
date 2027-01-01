package com.shounak.localmeshai.ai.tools

import com.shounak.localmeshai.advisor.ModelStyle
import com.shounak.localmeshai.advisor.UseCase
import com.shounak.localmeshai.ai.hardware.HardwareToolNames
import com.shounak.localmeshai.models.state.McpEndpointConfig
import com.shounak.localmeshai.models.state.McpConfigCodec
import com.shounak.localmeshai.utils.AppSettingsData
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.net.URI
import java.security.MessageDigest

/** Raised for a starter pack that cannot be read; the message is shown to the user as is. */
class StarterPackException(message: String) : Exception(message)

/** The advisor's initial selection: a [UseCase] name and an optional [ModelStyle] name (empty means any style). */
data class StarterAdvisor(val useCase: String, val style: String)

/** An MCP server a pack adds. [needsToken] servers are added switched off until the user adds a token. */
data class StarterMcpServer(val name: String, val url: String, val enabled: Boolean, val needsToken: Boolean)

/**
 * A starter profile: tools, skill packages and MCP servers that are switched on together. [tools] holds only ids this
 * build knows; ids it does not know are kept in [unknownTools] so they can be reported and are never applied.
 * [category] is a [StarterCategories] id. [persona] is the id of the chat persona to select when the pack is applied
 * (empty means leave the selection alone). [systemPrompt] is carried for export and import; Solus has no global system
 * prompt setting, so it reaches chats only through the matching persona.
 * [knowledge] lists bundled reference documents (asset paths such as starter-knowledge/work/email-etiquette.md) that
 * are added to the knowledge base when the pack is applied. Only bundled packs may carry them; [ignoredKnowledge]
 * counts the entries dropped from an imported pack.
 */
data class StarterPack(
    val schema: Int,
    val id: String,
    val label: String,
    val description: String,
    val advisor: StarterAdvisor?,
    val tools: List<String>,
    val skillPackages: List<String>,
    val mcpServers: List<StarterMcpServer>,
    val askBeforeSensitiveTools: Boolean,
    val enableHardwareTools: Boolean,
    val systemPrompt: String,
    val unknownTools: List<String> = emptyList(),
    val category: String = StarterCategories.DEFAULT,
    val persona: String = "",
    val knowledge: List<String> = emptyList(),
    val ignoredKnowledge: Int = 0
) {
    /** Tool ids that live in the enabled tool skills setting. */
    val skillToolIds: Set<String> get() = tools.filter { it in StarterPackFormat.skillSettingIds }.toSet()
    val wantsWebSearch: Boolean get() = "web_search" in tools
    val wantsHardware: Boolean get() = enableHardwareTools || tools.any { it in HardwareToolNames.ALL }
    /** One line for a profile card, such as "5 tools · 2 skills · 3 MCP servers". */
    val summary: String get() = buildList {
        add("${tools.size} tools")
        if (skillPackages.isNotEmpty()) add("${skillPackages.size} skills")
        if (mcpServers.isNotEmpty()) add("${mcpServers.size} MCP server" + if (mcpServers.size == 1) "" else "s")
    }.joinToString(" · ")
    /** "Includes 2 reference docs", or an empty string when the pack has none. */
    val knowledgeNote: String get() = when (knowledge.size) {
        0 -> ""
        1 -> "Includes 1 reference doc"
        else -> "Includes ${knowledge.size} reference docs"
    }
    /** A copy without knowledge documents; used for imported packs because documents come only from the app's assets. */
    fun withoutKnowledge(): StarterPack = copy(knowledge = emptyList(), ignoredKnowledge = ignoredKnowledge + knowledge.size)
    /** A copy whose MCP servers are all switched off; used for packs imported from a file. */
    fun withMcpServersDisabled(): StarterPack = copy(mcpServers = mcpServers.map { it.copy(enabled = false) })
}

/**
 * Parsing, validation and export of starter packs. Pure Kotlin with org.json only, so it runs in JVM unit tests.
 * Only https URLs are accepted for MCP servers.
 */
object StarterPackFormat {
    const val SCHEMA = 1
    const val MAX_BYTES = 64 * 1024
    const val MAX_TOOLS = 64
    const val MAX_SKILLS = 16
    const val MAX_MCP_SERVERS = 16
    const val MAX_KNOWLEDGE = 6
    /** Largest knowledge document the applier will read. */
    const val MAX_KNOWLEDGE_BYTES = 24 * 1024
    const val KNOWLEDGE_DIR = "starter-knowledge"
    private const val MAX_LABEL = 40
    private const val MAX_DESCRIPTION = 300
    private const val MAX_PROMPT = 4000
    private const val MAX_NAME = 60
    private const val MAX_URL = 300
    private val ID = Regex("[a-z0-9-]{1,32}")
    private val KNOWLEDGE_PATH = Regex("starter-knowledge/[a-z0-9-]{1,32}/[a-z0-9][a-z0-9-]{0,63}\\.(md|txt)")

    /** True for a bundled knowledge path: fixed folder, one category folder, a simple .md or .txt name, no dots or slashes elsewhere. */
    fun isValidKnowledgePath(path: String): Boolean = KNOWLEDGE_PATH.matches(path)

    private val hardwareIds: Set<String> get() = HardwareToolNames.ALL
    /** Ids stored in the enabled tool skills setting. Web search and hardware tools have their own settings. */
    internal val skillSettingIds: Set<String> by lazy {
        SkillCatalog.defaults + SkillCatalog.builtins.map { it.id } + JavaScriptTool.NAME + ImageGenerationTool.NAME + SkillPackageTools.USE_SKILL
    }
    /** Every tool id a pack may list. */
    val knownToolIds: Set<String> by lazy { skillSettingIds + "web_search" + hardwareIds }

    /** Profile ids stored by the first version of the profile step, mapped to the closest profile that replaced them. */
    private val LEGACY_IDS = mapOf("developer" to "code-auditor", "maker" to "arduino", "study" to "researcher", "creative" to "storyteller")

    /** The current id for a stored profile id; ids that were never renamed come back unchanged. */
    fun resolveLegacyId(id: String): String = LEGACY_IDS[id] ?: id

    /** Returns the URL when it is a plain https URL with a host and no credentials; throws otherwise. */
    fun validateHttpsUrl(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) throw StarterPackException("An MCP server URL is empty")
        if (trimmed.length > MAX_URL) throw StarterPackException("An MCP server URL is too long")
        val uri = try { URI(trimmed) } catch (_: Exception) { throw StarterPackException("Invalid MCP server URL: ${trimmed.take(60)}") }
        if (uri.scheme?.lowercase() != "https") throw StarterPackException("MCP server URLs must use https: ${trimmed.take(60)}")
        if (uri.host.isNullOrBlank()) throw StarterPackException("An MCP server URL needs a host: ${trimmed.take(60)}")
        if (uri.userInfo != null) throw StarterPackException("MCP server URLs cannot contain credentials")
        McpConfigCodec.validateUrl(trimmed)
        return trimmed
    }

    /** A stable endpoint id derived from the URL, so applying a pack twice never adds the same server twice. */
    fun endpointIdFor(url: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(normalizeUrl(url).toByteArray(Charsets.UTF_8))
        return "pack_" + digest.take(6).joinToString("") { "%02x".format(it) }
    }

    /** Lower case and without a trailing slash, for comparing two URLs. */
    fun normalizeUrl(url: String): String = url.trim().lowercase().trimEnd('/')

    fun parse(text: String): StarterPack {
        if (text.length > MAX_BYTES) throw StarterPackException("The profile file is too large")
        val root = try { JSONObject(text.removePrefix("\uFEFF")) } catch (_: JSONException) { throw StarterPackException("This is not a valid profile .json file") }
        val schema = root.optInt("schema", -1)
        if (schema != SCHEMA) throw StarterPackException("Unsupported profile schema: ${root.opt("schema")}")
        val id = string(root, "id").trim()
        if (!ID.matches(id)) throw StarterPackException("The profile id must use only a-z, 0-9 and - (1 to 32 characters)")
        val label = string(root, "label").trim()
        if (label.isEmpty() || label.length > MAX_LABEL) throw StarterPackException("The profile label must have 1 to $MAX_LABEL characters")
        val description = optString(root, "description").trim()
        if (description.length > MAX_DESCRIPTION) throw StarterPackException("The profile description is too long")
        // A missing category is "work" so profiles exported before categories existed still import.
        val category = optString(root, "category").trim().ifEmpty { StarterCategories.DEFAULT }
        if (!StarterCategories.isValid(category)) throw StarterPackException("Unknown profile category: ${category.take(30)}")
        val persona = optString(root, "persona").trim()
        if (persona.isNotEmpty() && !ID.matches(persona)) throw StarterPackException("The persona id must use only a-z, 0-9 and - (1 to 32 characters)")
        val systemPrompt = optString(root, "systemPrompt")
        if (systemPrompt.length > MAX_PROMPT) throw StarterPackException("The system prompt is too long")

        val advisor = root.optJSONObject("advisor")?.let { json ->
            val useCase = optString(json, "useCase").trim()
            val style = optString(json, "style").trim()
            if (UseCase.entries.none { it.name == useCase }) throw StarterPackException("Unknown advisor use case: ${useCase.take(30)}")
            if (style.isNotEmpty() && ModelStyle.entries.none { it.name == style }) throw StarterPackException("Unknown advisor style: ${style.take(30)}")
            StarterAdvisor(useCase, style)
        }

        val toolIds = strings(root, "tools", MAX_TOOLS)
        val tools = toolIds.filter { it in knownToolIds }.distinct()
        val unknown = toolIds.filter { it !in knownToolIds }.distinct()

        val skills = strings(root, "skillPackages", MAX_SKILLS).distinct()
        skills.forEach { if (!SkillPackageFormat.isValidName(it)) throw StarterPackException("Invalid skill package name: ${it.take(60)}") }

        val servers = ArrayList<StarterMcpServer>()
        val array = root.optJSONArray("mcpServers") ?: JSONArray()
        if (array.length() > MAX_MCP_SERVERS) throw StarterPackException("A profile can add at most $MAX_MCP_SERVERS MCP servers")
        for (i in 0 until array.length()) {
            val json = array.optJSONObject(i) ?: throw StarterPackException("mcpServers must be a list of objects")
            val name = string(json, "name").trim()
            if (name.isEmpty() || name.length > MAX_NAME) throw StarterPackException("An MCP server name must have 1 to $MAX_NAME characters")
            val url = validateHttpsUrl(string(json, "url"))
            servers += StarterMcpServer(name, url, json.optBoolean("enabled", false), json.optBoolean("needsToken", false))
        }
        val distinctUrls = servers.map { normalizeUrl(it.url) }.toSet()
        if (distinctUrls.size != servers.size) throw StarterPackException("A profile lists the same MCP server twice")

        val knowledge = strings(root, "knowledge", MAX_KNOWLEDGE).distinct()
        knowledge.forEach {
            if (!isValidKnowledgePath(it)) throw StarterPackException("Invalid knowledge document path: ${it.take(60)}")
        }

        val settings = root.optJSONObject("settings")
        return StarterPack(
            schema = schema, id = id, label = label, description = description, advisor = advisor,
            tools = tools, skillPackages = skills, mcpServers = servers,
            askBeforeSensitiveTools = settings?.optBoolean("askBeforeSensitiveTools", true) ?: true,
            enableHardwareTools = settings?.optBoolean("enableHardwareTools", false) ?: false,
            systemPrompt = systemPrompt, unknownTools = unknown, category = category, persona = persona,
            knowledge = knowledge
        )
    }

    fun toJson(pack: StarterPack): String {
        val root = JSONObject()
            .put("schema", SCHEMA).put("id", pack.id).put("category", pack.category).put("label", pack.label).put("description", pack.description)
        if (pack.persona.isNotEmpty()) root.put("persona", pack.persona)
        pack.advisor?.let { root.put("advisor", JSONObject().put("useCase", it.useCase).put("style", it.style)) }
        root.put("tools", JSONArray(pack.tools))
        root.put("skillPackages", JSONArray(pack.skillPackages))
        if (pack.knowledge.isNotEmpty()) root.put("knowledge", JSONArray(pack.knowledge))
        root.put("mcpServers", JSONArray().also { array ->
            pack.mcpServers.forEach {
                array.put(JSONObject().put("name", it.name).put("url", it.url).put("enabled", it.enabled).put("needsToken", it.needsToken))
            }
        })
        root.put("settings", JSONObject()
            .put("askBeforeSensitiveTools", pack.askBeforeSensitiveTools).put("enableHardwareTools", pack.enableHardwareTools))
        root.put("systemPrompt", pack.systemPrompt)
        return root.toString(2)
    }

    /**
     * Builds a shareable pack from the current settings. Tokens are never exported: a server that has one is exported
     * with needsToken true. Servers that are not https are left out so the file always re-imports.
     */
    fun fromSettings(settings: AppSettingsData, advisor: StarterAdvisor? = null, id: String = "custom", label: String = "My profile"): StarterPack {
        val servers = runCatching { McpConfigCodec.decode(settings.mcpEndpointsJson) }.getOrDefault(emptyList())
            .mapNotNull { endpoint ->
                val url = runCatching { validateHttpsUrl(endpoint.url) }.getOrNull() ?: return@mapNotNull null
                StarterMcpServer(endpoint.name.trim().ifEmpty { "MCP server" }.take(MAX_NAME), url, endpoint.enabled, endpoint.bearerToken.isNotBlank())
            }
            .distinctBy { normalizeUrl(it.url) }.take(MAX_MCP_SERVERS)
        val tools = (settings.enabledToolSkills.filter { it in skillSettingIds } +
            (if (settings.enableWebSearch) listOf("web_search") else emptyList()) +
            (if (settings.enableHardwareTools) hardwareIds.sorted() else emptyList())).distinct().sorted()
        return StarterPack(
            schema = SCHEMA, id = id, label = label, description = "Exported from Solus.", advisor = advisor,
            tools = tools,
            skillPackages = SkillPackageFormat.parseEnabled(settings.enabledSkillPackages).toList().take(MAX_SKILLS),
            mcpServers = servers,
            askBeforeSensitiveTools = settings.askBeforeSensitiveTools,
            enableHardwareTools = settings.enableHardwareTools,
            systemPrompt = ""
        )
    }

    private fun string(json: JSONObject, key: String): String {
        val value = json.opt(key)
        if (value !is String) throw StarterPackException("\"$key\" must be text")
        return value
    }

    private fun optString(json: JSONObject, key: String): String {
        if (!json.has(key) || json.isNull(key)) return ""
        return string(json, key)
    }

    private fun strings(json: JSONObject, key: String, max: Int): List<String> {
        if (!json.has(key) || json.isNull(key)) return emptyList()
        val array = json.optJSONArray(key) ?: throw StarterPackException("\"$key\" must be a list")
        if (array.length() > max) throw StarterPackException("\"$key\" has more than $max entries")
        return List(array.length()) { index ->
            val item = array.opt(index)
            if (item !is String) throw StarterPackException("\"$key\" must contain only text")
            item.trim()
        }
    }
}

/** What applying a pack changed, for the confirmation line shown to the user. */
data class StarterApplyResult(
    val settings: AppSettingsData,
    val addedMcpServers: List<String>,
    val skippedMcpServers: List<String>,
    val enabledSkillPackages: List<String>,
    val missingSkillPackages: List<String>,
    /** The persona id the pack selected, or null when the pack names none or this build does not know it. */
    val selectedPersona: String? = null
)

/**
 * The pure merge behind applying a pack. It only adds: it never removes tools, skills, MCP servers or tokens, and it
 * never turns a safety setting off. Applying the same pack twice gives the same result as applying it once.
 */
object StarterPackMerge {
    /**
     * Adds endpoints for servers that are not there yet. A server counts as present when an endpoint has the same id
     * or the same URL, so a server the user added by hand is left exactly as it is. Stops at the endpoint limit.
     */
    fun mergeEndpoints(existing: List<McpEndpointConfig>, servers: List<StarterMcpServer>, limit: Int = 16): Triple<List<McpEndpointConfig>, List<String>, List<String>> {
        val result = existing.toMutableList()
        val added = ArrayList<String>()
        val skipped = ArrayList<String>()
        for (server in servers) {
            val id = StarterPackFormat.endpointIdFor(server.url)
            val url = StarterPackFormat.normalizeUrl(server.url)
            if (result.any { it.id == id || StarterPackFormat.normalizeUrl(it.url) == url }) continue
            if (result.size >= limit) { skipped += server.name; continue }
            result += McpEndpointConfig(id = id, name = server.name, url = server.url, enabled = server.enabled && !server.needsToken)
            added += server.name
        }
        return Triple(result, added, skipped)
    }

    /**
     * [installedSkills] are the package names that are installed now (bundled ones just installed plus any the user had).
     * Pack skills that are not installed are reported in [StarterApplyResult.missingSkillPackages] and not enabled.
     */
    fun merge(settings: AppSettingsData, pack: StarterPack, installedSkills: Set<String>, knownPersonaIds: Set<String> = emptySet()): StarterApplyResult {
        val persona = pack.persona.takeIf { it.isNotEmpty() && it in knownPersonaIds }
        val enableSkills = pack.skillPackages.filter { it in installedSkills }
        val missing = pack.skillPackages.filter { it !in installedSkills }
        // Reference documents are only useful when the model can search them, so they imply document search.
        val skillIds = pack.skillToolIds +
            (if (enableSkills.isNotEmpty()) setOf(SkillPackageTools.USE_SKILL) else emptySet()) +
            (if (pack.knowledge.isNotEmpty()) setOf("search_documents") else emptySet())
        val existing = runCatching { McpConfigCodec.decode(settings.mcpEndpointsJson) }.getOrDefault(emptyList())
        val (endpoints, added, skipped) = mergeEndpoints(existing, pack.mcpServers)
        val hardware = settings.enableHardwareTools || pack.wantsHardware
        val updated = settings.copy(
            enableToolCalling = settings.enableToolCalling || skillIds.isNotEmpty(),
            enabledToolSkills = settings.enabledToolSkills + skillIds,
            enableWebSearch = settings.enableWebSearch || pack.wantsWebSearch,
            enableRag = settings.enableRag || "search_documents" in skillIds,
            enableHardwareTools = hardware,
            // Hardware and bridged tools only run while permission cards are on, so a pack can raise this but never lower it.
            askBeforeSensitiveTools = settings.askBeforeSensitiveTools || pack.askBeforeSensitiveTools || hardware,
            enabledSkillPackages = SkillPackageFormat.encodeEnabled(SkillPackageFormat.parseEnabled(settings.enabledSkillPackages) + enableSkills),
            mcpEndpointsJson = if (added.isEmpty()) settings.mcpEndpointsJson else McpConfigCodec.encode(endpoints),
            mcpEnabled = settings.mcpEnabled || pack.mcpServers.any { it.name in added && it.enabled && !it.needsToken },
            starterProfileId = pack.id,
            selectedPersonaId = persona ?: settings.selectedPersonaId
        )
        return StarterApplyResult(updated, added, skipped, enableSkills, missing, persona)
    }
}
