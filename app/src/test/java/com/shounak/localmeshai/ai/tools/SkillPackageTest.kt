package com.shounak.localmeshai.ai.tools

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class SkillPackageTest {
    private fun md(name: String = "pdf-notes", description: String = "Summarise PDF notes", body: String = "Do the thing.") =
        "---\nname: $name\ndescription: $description\nversion: 1.2\n---\n$body\n"

    private fun zip(vararg entries: Pair<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip -> entries.forEach { (path, text) ->
            zip.putNextEntry(ZipEntry(path)); zip.write(text.toByteArray()); zip.closeEntry() } }
        return out.toByteArray()
    }

    private fun failure(block: () -> Unit): String = try { block(); fail("expected SkillPackageException"); "" }
        catch (e: SkillPackageException) { e.message.orEmpty() }

    @Test fun parsesValidFrontMatter() {
        val (info, body) = SkillPackageFormat.parseSkillMd(md())
        assertEquals("pdf-notes", info.name)
        assertEquals("Summarise PDF notes", info.description)
        assertEquals("1.2", info.version)
        assertEquals("Do the thing.", body)
    }

    @Test fun foldedDescriptionContinuesOnIndentedLines() {
        val (info, _) = SkillPackageFormat.parseSkillMd("---\nname: a\ndescription: >\n  first part\n  second part\n---\nBody")
        assertEquals("first part second part", info.description)
    }

    @Test fun rejectsMissingFrontMatterNameAndBadNames() {
        failure { SkillPackageFormat.parseSkillMd("# Just markdown") }
        failure { SkillPackageFormat.parseSkillMd("---\ndescription: x\n---\nbody") }
        failure { SkillPackageFormat.parseSkillMd("---\nname: x\ndescription: y\nbody") }
        listOf("Upper", "has space", "under_score", "../x", "a".repeat(49)).forEach {
            failure { SkillPackageFormat.parseSkillMd(md(name = it)) }
        }
    }

    @Test fun rejectsTooLongDescriptionAndInstructions() {
        failure { SkillPackageFormat.parseSkillMd(md(description = "d".repeat(1025))) }
        SkillPackageFormat.parseSkillMd(md(description = "d".repeat(1024)))
        failure { SkillPackageFormat.parseSkillMd(md(body = "b".repeat(32 * 1024 + 1))) }
    }

    @Test fun zipPathTraversalIsRejected() {
        failure { SkillPackageFormat.readZip(zip("../evil.md" to "x", "SKILL.md" to md()).inputStream()) }
        failure { SkillPackageFormat.readZip(zip("a/../../evil.md" to "x").inputStream()) }
        failure { SkillPackageFormat.readZip(zip("/abs.md" to "x").inputStream()) }
        failure { SkillPackageFormat.readZip(zip("C:/win.md" to "x").inputStream()) }
        assertFalse(SkillPackageFormat.isSafePath("a\\b.md"))
    }

    @Test fun zipWithTopLevelFolderAndResourcesBuilds() {
        val parsed = SkillPackageFormat.fromBytes(zip(
            "my-skill/SKILL.md" to md(name = "my-skill"), "my-skill/notes.md" to "n", "my-skill/data/a.csv" to "1,2",
            "my-skill/scripts/run.js" to "return input;", "my-skill/image.png" to "binary", "my-skill/scripts/skip.py" to "x"))
        assertEquals("my-skill", parsed.info.name)
        assertEquals(setOf("SKILL.md", "notes.md", "data/a.csv", "scripts/run.js"), parsed.files.keys)
    }

    @Test fun packageWithoutSkillMdIsRejected() {
        failure { SkillPackageFormat.fromBytes(zip("readme.md" to "x")) }
    }

    @Test fun storeInstallsListsLoadsAndDeletes() {
        val root = Files.createTempDirectory("skills").toFile()
        try {
            val store = SkillPackageStore(root)
            val info = store.install(zip("SKILL.md" to md(), "ref/guide.md" to "guide text", "scripts/count.js" to "return input.length;").inputStream())
            assertEquals("pdf-notes", info.name)
            assertEquals(listOf("pdf-notes"), store.list().map { it.name })
            val pkg = store.load("pdf-notes")!!
            assertEquals(listOf("ref/guide.md"), pkg.resources)
            assertEquals(listOf("count.js"), pkg.scripts)
            assertEquals("guide text", store.readFile("pdf-notes", "ref/guide.md"))
            assertNull(store.readFile("pdf-notes", "../../etc/passwd"))
            assertNull(store.readFile("pdf-notes", "SKILL.md"))
            store.install(md(description = "Replaced").toByteArray().inputStream())
            assertEquals("Replaced", store.list().single().description)
            assertTrue(store.delete("pdf-notes"))
            assertTrue(store.list().isEmpty())
            assertTrue(root.listFiles().orEmpty().none { it.name.startsWith(".") })
        } finally { root.deleteRecursively() }
    }

    @Test fun libFilesAreKeptListedAsLibrariesAndReadable() {
        val parsed = SkillPackageFormat.fromBytes(zip("SKILL.md" to md(), "lib/serial.js" to "module.exports = {};",
            "lib/deep/x.js" to "x", "lib/notes.txt" to "n"))
        assertEquals(setOf("SKILL.md", "lib/serial.js"), parsed.files.keys)
        failure { SkillPackageFormat.fromBytes(zip("SKILL.md" to md(), "lib/big.js" to "a".repeat(SkillPackageFormat.MAX_SCRIPT_CHARS + 1))) }
        val root = Files.createTempDirectory("skills").toFile()
        try {
            val store = SkillPackageStore(root)
            store.install(zip("SKILL.md" to md(), "ref/guide.md" to "g", "lib/serial.js" to "module.exports = {};").inputStream())
            val pkg = store.load("pdf-notes")!!
            assertEquals(listOf("lib/serial.js"), pkg.libraries)
            assertEquals(listOf("ref/guide.md"), pkg.resources)
            assertEquals("module.exports = {};", store.readFile("pdf-notes", "lib/serial.js"))
            assertNull(store.readFile("pdf-notes", "lib/missing.js"))
        } finally { root.deleteRecursively() }
    }

    @Test fun useSkillNamesImportableLibrariesOnlyWhenJavaScriptIsEnabled() {
        val info = SkillPackageInfo("usb-tools", "USB helpers", "1")
        val pkg = SkillPackage(info, "Follow me", emptyList(), emptyList(), listOf("lib/serial.js"))
        val plain = JSONObject(UseSkillTool(listOf(info)) { pkg }.execute("""{"name":"usb-tools"}"""))
        assertFalse(plain.has("libraries"))
        val withJs = JSONObject(UseSkillTool(listOf(info), SkillPackageTools.JavaScriptSupport(bridge = true)) { pkg }.execute("""{"name":"usb-tools"}"""))
        assertEquals("usb-tools/lib/serial.js", withJs.getJSONArray("libraries").getString(0))
        assertTrue(withJs.getString("library_note").contains("solus.call"))
        val noBridge = JSONObject(UseSkillTool(listOf(info), SkillPackageTools.JavaScriptSupport(bridge = false)) { pkg }.execute("""{"name":"usb-tools"}"""))
        assertFalse(noBridge.getString("library_note").contains("solus.call"))
    }

    @Test fun storeEnforcesPackageLimit() {
        val root = Files.createTempDirectory("skills").toFile()
        try {
            val store = SkillPackageStore(root)
            repeat(SkillPackageFormat.MAX_PACKAGES) { store.install(md(name = "s$it").toByteArray().inputStream()) }
            failure { store.install(md(name = "one-too-many").toByteArray().inputStream()) }
            store.install(md(name = "s0", description = "again").toByteArray().inputStream())
        } finally { root.deleteRecursively() }
    }

    @Test fun enabledNamesRoundTripAndDropInvalidEntries() {
        assertEquals(setOf("a", "b-1"), SkillPackageFormat.parseEnabled("b-1, a,,Bad Name"))
        assertEquals("a,b-1", SkillPackageFormat.encodeEnabled(setOf("b-1", "a", "X")))
    }

    private val catalog = listOf(SkillPackageInfo("zeta", "Last skill", ""), SkillPackageInfo("alpha", "Does alpha things", "1"))

    @Test fun useSkillDescriptionListsSortedCatalogAndEnum() {
        val tool = UseSkillTool(catalog.sortedBy { it.name }) { null }
        val json = JSONObject(tool.getToolDescriptionJsonString())
        val description = json.getString("description")
        assertTrue(description.contains("- alpha: Does alpha things"))
        assertTrue(description.contains("- zeta: Last skill"))
        assertTrue(description.indexOf("alpha") < description.indexOf("zeta"))
        assertTrue(description.contains("Call this FIRST"))
        val enum = json.getJSONObject("parameters").getJSONObject("properties").getJSONObject("name").getJSONArray("enum")
        assertEquals("alpha", enum.getString(0)); assertEquals("zeta", enum.getString(1))
    }

    @Test fun useSkillReturnsInstructionsAndRejectsUnknownNames() {
        val pkg = SkillPackage(catalog[1], "Follow me", listOf("ref/a.md"), listOf("run.js"))
        val tool = UseSkillTool(catalog) { if (it == "alpha") pkg else null }
        val result = JSONObject(tool.execute("""{"name":"alpha"}"""))
        assertEquals("Follow me", result.getString("instructions"))
        assertEquals("run.js", result.getJSONArray("scripts").getString(0))
        assertTrue(tool.execute("""{"name":"nope"}""").startsWith("Error"))
        assertTrue(tool.execute("not json").startsWith("Error"))
    }

    @Test fun runScriptPassesInputAndRequiresAListedScript() {
        var ran = ""
        val pkg = SkillPackage(catalog[1], "x", emptyList(), listOf("run.js"))
        val tool = RunSkillScriptTool(catalog, { pkg }, { _, path -> if (path == "scripts/run.js") "return input.length;" else null }) { ran = it; "ok" }
        assertEquals("ok", tool.execute("""{"name":"alpha","script":"run.js","input":"hi \"there\""}"""))
        assertTrue(ran.startsWith("const input = \"hi \\\"there\\\"\";\n"))
        assertTrue(ran.endsWith("return input.length;"))
        assertTrue(tool.execute("""{"name":"alpha","script":"other.js"}""").startsWith("Error"))
    }

    @Test fun readResourceTruncatesAndRunScriptNeedsPermission() {
        val tool = ReadSkillResourceTool(catalog) { _, _ -> "x".repeat(20_000) }
        val result = JSONObject(tool.execute("""{"name":"alpha","file":"a.md"}"""))
        assertEquals(SkillPackageTools.MAX_RESOURCE_CHARS, result.getString("text").length)
        assertTrue(result.getBoolean("truncated"))
        assertEquals(ToolRisk.ASK, ToolPermissionPolicy.riskOf(SkillPackageTools.RUN_SCRIPT))
        assertEquals(ToolRisk.SAFE, ToolPermissionPolicy.riskOf(SkillPackageTools.USE_SKILL))
        assertEquals(ToolRisk.SAFE, ToolPermissionPolicy.riskOf(SkillPackageTools.READ_RESOURCE))
    }
}
