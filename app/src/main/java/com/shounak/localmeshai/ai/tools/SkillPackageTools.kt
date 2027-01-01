package com.shounak.localmeshai.ai.tools

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * Progressive disclosure for installed SKILL.md packages. The catalog (name + short description) lives in the
 * description of [UseSkillTool], so the model always sees it; full instructions load only when it asks.
 */
internal object SkillPackageTools {
    const val USE_SKILL = "use_skill"
    const val READ_RESOURCE = "read_skill_resource"
    const val RUN_SCRIPT = "run_skill_script"
    const val MAX_RESOURCE_CHARS = 16 * 1024
    private const val CATALOG_DESCRIPTION_CHARS = 200

    fun catalog(infos: List<SkillPackageInfo>): String = infos.sortedBy { it.name }.joinToString("\n") {
        "- ${it.name}: ${it.description.replace(Regex("\\s+"), " ").take(CATALOG_DESCRIPTION_CHARS)}"
    }

    /** What run_javascript offers next to the skills: its libraries are importable, and [bridge] adds solus.call. */
    data class JavaScriptSupport(val bridge: Boolean)

    fun tools(infos: List<SkillPackageInfo>, store: SkillPackageStore, javascript: JavaScriptSupport? = null,
        runScript: (String) -> String): List<ChatTool> {
        val sorted = infos.sortedBy { it.name }
        if (sorted.isEmpty()) return emptyList()
        return listOf(UseSkillTool(sorted, javascript, store::load), ReadSkillResourceTool(sorted, store::readFile),
            RunSkillScriptTool(sorted, store::load, store::readFile, runScript))
    }

    internal fun nameProperty(infos: List<SkillPackageInfo>, description: String) = JSONObject().put("type", "string")
        .put("description", description).put("enum", JSONArray(infos.map { it.name }))

    internal fun parseArguments(json: String): JSONObject? = try { JSONObject(json) } catch (_: JSONException) { null }
}

internal class UseSkillTool(
    private val infos: List<SkillPackageInfo>,
    private val javascript: SkillPackageTools.JavaScriptSupport? = null,
    private val load: (String) -> SkillPackage?
) : ChatTool {
    override val name = SkillPackageTools.USE_SKILL
    override fun getToolDescriptionJsonString(): String = JSONObject().put("name", name)
        .put("description", "Installed skills the user has enabled:\n${SkillPackageTools.catalog(infos)}\n" +
            "Call this FIRST whenever the user's request matches one of these skills; it returns the full instructions to follow.")
        .put("parameters", JSONObject().put("type", "object")
            .put("properties", JSONObject().put("name", SkillPackageTools.nameProperty(infos, "The skill to load")))
            .put("required", JSONArray().put("name")).put("additionalProperties", false)).toString()

    override fun execute(paramsJsonString: String): String {
        val args = SkillPackageTools.parseArguments(paramsJsonString) ?: return "Error: Invalid JSON arguments"
        val skill = args.opt("name") as? String ?: return "Error: name must be a string"
        if (infos.none { it.name == skill }) return "Error: Unknown skill"
        val pkg = load(skill) ?: return "Error: Skill is not installed"
        val result = JSONObject().put("skill", pkg.info.name).put("version", pkg.info.version)
            .put("instructions", pkg.instructions)
            .put("resources", JSONArray(pkg.resources)).put("scripts", JSONArray(pkg.scripts))
            .put("note", "Follow these instructions. Use read_skill_resource for listed resources and run_skill_script for listed scripts.")
        if (javascript != null && pkg.libraries.isNotEmpty()) {
            val imports = pkg.libraries.map { "${pkg.info.name}/$it" }
            result.put("libraries", JSONArray(imports))
            result.put("library_note", libraryNote(imports, javascript.bridge))
        }
        return result.toString()
    }

    private fun libraryNote(imports: List<String>, bridge: Boolean): String {
        val first = imports.first()
        val note = StringBuilder("To write code with these libraries, call run_javascript with imports listing them and load each one " +
            "with solus.require. Read a library with read_skill_resource (file lib/name.js) to learn its functions. Example: " +
            "run_javascript {\"imports\":[\"$first\"],\"code\":\"const lib = solus.require('$first'); return lib;\"}.")
        if (bridge) {
            note.append(" Code can also run other enabled tools with await solus.call('tool_name', {args}); the user is asked first for " +
                "sensitive tools and at most ${JavaScriptReplay.MAX_CALLS} calls are allowed per run.")
        }
        return note.toString()
    }
}

internal class ReadSkillResourceTool(private val infos: List<SkillPackageInfo>, private val read: (String, String) -> String?) : ChatTool {
    override val name = SkillPackageTools.READ_RESOURCE
    override fun getToolDescriptionJsonString(): String = JSONObject().put("name", name)
        .put("description", "Read a text resource file listed by use_skill (truncated to 16 KB).")
        .put("parameters", JSONObject().put("type", "object").put("properties", JSONObject()
            .put("name", SkillPackageTools.nameProperty(infos, "The skill that owns the file"))
            .put("file", JSONObject().put("type", "string").put("description", "A path from the skill's resources list")))
            .put("required", JSONArray().put("name").put("file")).put("additionalProperties", false)).toString()

    override fun execute(paramsJsonString: String): String {
        val args = SkillPackageTools.parseArguments(paramsJsonString) ?: return "Error: Invalid JSON arguments"
        val skill = args.opt("name") as? String ?: return "Error: name must be a string"
        val file = args.opt("file") as? String ?: return "Error: file must be a string"
        if (infos.none { it.name == skill }) return "Error: Unknown skill"
        val text = read(skill, file) ?: return "Error: No such resource in this skill"
        return JSONObject().put("skill", skill).put("file", file)
            .put("truncated", text.length > SkillPackageTools.MAX_RESOURCE_CHARS)
            .put("text", text.take(SkillPackageTools.MAX_RESOURCE_CHARS)).toString()
    }
}

/** Runs a package script in the existing JavaScript sandbox; [runCode] receives the final source and returns the tool result. */
internal class RunSkillScriptTool(
    private val infos: List<SkillPackageInfo>,
    private val load: (String) -> SkillPackage?,
    private val read: (String, String) -> String?,
    private val runCode: (String) -> String
) : ChatTool {
    override val name = SkillPackageTools.RUN_SCRIPT
    override fun getToolDescriptionJsonString(): String = JSONObject().put("name", name)
        .put("description", "Run a JavaScript script from an installed skill in the offline sandbox (no network, 5 second limit). " +
            "The script sees the text you pass as the variable `input`; use return for the result.")
        .put("parameters", JSONObject().put("type", "object").put("properties", JSONObject()
            .put("name", SkillPackageTools.nameProperty(infos, "The skill that owns the script"))
            .put("script", JSONObject().put("type", "string").put("description", "A script name from the skill's scripts list, such as convert.js"))
            .put("input", JSONObject().put("type", "string").put("description", "Optional text passed to the script as `input`, up to ${SkillPackageFormat.MAX_INPUT_CHARS} characters")))
            .put("required", JSONArray().put("name").put("script")).put("additionalProperties", false)).toString()

    override fun execute(paramsJsonString: String): String {
        val args = SkillPackageTools.parseArguments(paramsJsonString) ?: return "Error: Invalid JSON arguments"
        val skill = args.opt("name") as? String ?: return "Error: name must be a string"
        val script = args.opt("script") as? String ?: return "Error: script must be a string"
        val rawInput = if (args.has("input") && !args.isNull("input")) args.opt("input") else ""
        val input = rawInput as? String ?: return "Error: input must be a string"
        if (infos.none { it.name == skill }) return "Error: Unknown skill"
        if (input.length > SkillPackageFormat.MAX_INPUT_CHARS) return "Error: input exceeds ${SkillPackageFormat.MAX_INPUT_CHARS} characters"
        val pkg = load(skill) ?: return "Error: Skill is not installed"
        if (script !in pkg.scripts) return "Error: No such script in this skill"
        val source = read(skill, "scripts/$script") ?: return "Error: Script could not be read"
        return runCode("const input = ${JSONObject.quote(input)};\n$source")
    }
}
