package com.shounak.localmeshai.ai.tools

import com.shounak.localmeshai.memory.MemoryCategory
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * Lets the model propose something worth keeping after a task: a reusable skill ([SaveSkillTool]) or a fact about
 * the user ([SaveMemoryTool]). Both are "ask" tools, so the permission card shows what would be saved and nothing is
 * stored unless the user taps Allow. Denying leaves no trace.
 */
internal object SelfLearningTools {
    const val SAVE_SKILL = "save_skill"
    const val SAVE_MEMORY = "save_memory"
    val NAMES = setOf(SAVE_SKILL, SAVE_MEMORY)
    const val MAX_MEMORY_CHARS = 300

    /** The SKILL.md text for a proposal; validated by the same parser as any installed package. */
    fun skillMarkdown(name: String, description: String, instructions: String): String =
        "---\nname: $name\ndescription: ${description.replace(Regex("\\s+"), " ").trim()}\nversion: learned\n---\n${instructions.trim()}\n"

    internal fun parse(json: String): JSONObject? = try { JSONObject(json) } catch (_: JSONException) { null }

    /** Short wording for the permission card: what would be saved, without the model's other arguments. */
    fun detail(toolName: String, argumentsJson: String): String {
        val args = parse(argumentsJson)
        return when (toolName) {
            SAVE_SKILL -> {
                val name = args?.optString("name").orEmpty()
                val description = args?.optString("description").orEmpty().take(200)
                "Solus proposes saving a new skill \"$name\": $description It is stored on this device and listed to the model in future chats. You can review or delete it in Manage skills."
            }
            else -> "Solus proposes remembering this about you: \"${args?.optString("content").orEmpty().take(MAX_MEMORY_CHARS)}\". It is stored on this device and you can edit or delete it in Memory."
        }
    }
}

internal class SaveSkillTool(
    private val store: SkillPackageStore,
    /** Turns the new skill on (the settings toggle for that package). */
    private val enable: (String) -> Unit
) : ChatTool {
    override val name = SelfLearningTools.SAVE_SKILL
    override fun getToolDescriptionJsonString(): String = JSONObject().put("name", name)
        .put("description", "Propose saving a reusable skill after you finished a task the user is likely to repeat. " +
            "The user is shown the proposal and must allow it; if denied, do not retry. Never save secrets or personal data. " +
            "Write instructions as steps a future assistant can follow.")
        .put("parameters", JSONObject().put("type", "object").put("properties", JSONObject()
            .put("name", JSONObject().put("type", "string").put("description", "Lowercase letters, digits and dashes, up to 48 characters"))
            .put("description", JSONObject().put("type", "string").put("description", "One or two sentences saying when to use the skill"))
            .put("instructions", JSONObject().put("type", "string").put("description", "Markdown steps to follow when the skill applies")))
            .put("required", JSONArray().put("name").put("description").put("instructions")).put("additionalProperties", false)).toString()

    override fun execute(paramsJsonString: String): String {
        val args = SelfLearningTools.parse(paramsJsonString) ?: return "Error: Invalid JSON arguments"
        val skill = args.opt("name") as? String ?: return "Error: name must be a string"
        val description = args.opt("description") as? String ?: return "Error: description must be a string"
        val instructions = args.opt("instructions") as? String ?: return "Error: instructions must be a string"
        return try {
            if (store.list().any { it.name == skill }) return "Error: A skill named $skill already exists; choose another name"
            val text = SelfLearningTools.skillMarkdown(skill, description, instructions)
            val info = store.install(SkillPackageFormat.fromBytes(text.toByteArray(Charsets.UTF_8)))
            enable(info.name)
            JSONObject().put("status", "saved").put("skill", info.name)
                .put("note", "Saved and enabled. It becomes available from the next chat.").toString()
        } catch (failure: SkillPackageException) {
            "Error: ${failure.message}"
        }
    }
}

internal class SaveMemoryTool(private val remember: (String, MemoryCategory) -> Boolean) : ChatTool {
    override val name = SelfLearningTools.SAVE_MEMORY
    override fun getToolDescriptionJsonString(): String = JSONObject().put("name", name)
        .put("description", "Propose remembering a lasting fact or preference the user revealed, in one short sentence. " +
            "The user must allow it; if denied, do not retry. Never save passwords, keys or sensitive data.")
        .put("parameters", JSONObject().put("type", "object").put("properties", JSONObject()
            .put("content", JSONObject().put("type", "string").put("description", "The fact, at most ${SelfLearningTools.MAX_MEMORY_CHARS} characters"))
            .put("category", JSONObject().put("type", "string").put("enum", JSONArray(listOf("FACT", "PREFERENCE", "INSTRUCTION", "GENERAL")))))
            .put("required", JSONArray().put("content")).put("additionalProperties", false)).toString()

    override fun execute(paramsJsonString: String): String {
        val args = SelfLearningTools.parse(paramsJsonString) ?: return "Error: Invalid JSON arguments"
        val content = (args.opt("content") as? String)?.trim() ?: return "Error: content must be a string"
        if (content.isEmpty()) return "Error: content is empty"
        if (content.length > SelfLearningTools.MAX_MEMORY_CHARS) return "Error: content is longer than ${SelfLearningTools.MAX_MEMORY_CHARS} characters"
        val category = MemoryCategory.fromString(args.optString("category", "GENERAL"))
        return if (remember(content, category)) JSONObject().put("status", "saved").toString() else "Error: Could not save the memory"
    }
}
