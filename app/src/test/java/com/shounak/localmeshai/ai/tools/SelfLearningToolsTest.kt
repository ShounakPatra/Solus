package com.shounak.localmeshai.ai.tools

import com.shounak.localmeshai.memory.MemoryCategory
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class SelfLearningToolsTest {
    private fun store() = SkillPackageStore(Files.createTempDirectory("skills").toFile())
    private fun args(name: String = "weekly-report", description: String = "Build the weekly report", instructions: String = "1. Collect.\n2. Summarise.") =
        JSONObject().put("name", name).put("description", description).put("instructions", instructions).toString()

    @Test fun bothToolsAskBeforeRunning() {
        assertEquals(ToolRisk.ASK, ToolPermissionPolicy.riskOf(SelfLearningTools.SAVE_SKILL))
        assertEquals(ToolRisk.ASK, ToolPermissionPolicy.riskOf(SelfLearningTools.SAVE_MEMORY))
    }

    @Test fun saveSkillInstallsAndEnables() {
        val store = store()
        val enabled = mutableListOf<String>()
        val result = JSONObject(SaveSkillTool(store) { enabled += it }.execute(args()))
        assertEquals("saved", result.getString("status"))
        assertEquals(listOf("weekly-report"), enabled)
        val loaded = store.load("weekly-report")!!
        assertEquals("Build the weekly report", loaded.info.description)
        assertTrue(loaded.instructions.contains("Summarise"))
    }

    @Test fun saveSkillRefusesToOverwrite() {
        val store = store()
        val tool = SaveSkillTool(store) {}
        tool.execute(args())
        assertTrue(tool.execute(args(instructions = "other")).startsWith("Error: A skill named weekly-report already exists"))
        assertTrue(store.load("weekly-report")!!.instructions.contains("Collect"))
    }

    @Test fun saveSkillRejectsInvalidInput() {
        val tool = SaveSkillTool(store()) { fail("must not enable") }
        assertTrue(tool.execute(args(name = "Bad Name")).startsWith("Error:"))
        assertTrue(tool.execute(args(instructions = " ")).startsWith("Error:"))
        assertTrue(tool.execute("nope").startsWith("Error:"))
    }

    @Test fun saveMemoryChecksLengthAndCategory() {
        var saved: Pair<String, MemoryCategory>? = null
        val tool = SaveMemoryTool { content, category -> saved = content to category; true }
        assertEquals("saved", JSONObject(tool.execute("""{"content":"Prefers short answers","category":"preference"}""")).getString("status"))
        assertEquals("Prefers short answers" to MemoryCategory.PREFERENCE, saved)
        assertTrue(tool.execute(JSONObject().put("content", "x".repeat(301)).toString()).startsWith("Error:"))
        assertTrue(tool.execute("""{"content":"  "}""").startsWith("Error:"))
    }

    @Test fun cardDetailNamesWhatWouldBeSaved() {
        val detail = ToolPermissionPolicy.detailOf(SelfLearningTools.SAVE_SKILL, args()) { _, _ -> null }
        assertTrue(detail.contains("weekly-report"))
        assertTrue(detail.contains("Build the weekly report"))
    }
}
