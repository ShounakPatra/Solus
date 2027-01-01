package com.shounak.localmeshai.ai.tools

import com.shounak.localmeshai.models.state.McpConfigCodec
import com.shounak.localmeshai.models.state.McpEndpointConfig
import com.shounak.localmeshai.ui.components.defaultPersonas
import com.shounak.localmeshai.utils.AppSettingsData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

class StarterPackTest {
    private fun assetsDir(name: String): File {
        val candidates = listOf(File("src/main/assets/$name"), File("app/src/main/assets/$name"))
        return candidates.firstOrNull { it.isDirectory } ?: error("assets/$name not found from ${File(".").absolutePath}")
    }

    /** Every bundled pack file, found in assets/starter-packs/CATEGORY/ID.json. */
    private fun bundledFiles(): List<File> = assetsDir("starter-packs").listFiles { f -> f.isDirectory }!!
        .flatMap { dir -> dir.listFiles { f -> f.name.endsWith(".json") }!!.toList() }.sortedBy { it.name }

    private fun bundledFile(id: String): File = bundledFiles().first { it.nameWithoutExtension == id }

    private fun bundledPack(id: String) = StarterPackFormat.parse(bundledFile(id).readText())

    private fun pack(extra: String = "", servers: String = "[]", tools: String = "[\"calculator\"]", skills: String = "[]", settings: String = "{}") =
        """{"schema":1,"id":"test","label":"Test","description":"d","tools":$tools,"skillPackages":$skills,"mcpServers":$servers,"settings":$settings$extra}"""

    private fun failure(block: () -> Unit): String = try { block(); fail("expected StarterPackException"); "" }
        catch (e: StarterPackException) { e.message.orEmpty() }

    private val expectedProfiles = mapOf(
        "work" to setOf("general", "proofreader", "translator", "summarizer", "email-writer"),
        "code" to setOf("code-auditor", "android-kotlin", "web-js", "python-data", "shell-devops"),
        "learn" to setOf("eli5", "study-tutor", "researcher", "language-coach"),
        "maker" to setOf("arduino", "ble-sensors", "electronics-helper"),
        "creative" to setOf("storyteller", "script-writer", "image-prompts", "songwriter"),
        "daily" to setOf("cooking", "fitness-planner", "travel-planner")
    )

    @Test fun everyBundledPackParsesWithOnlyKnownToolsAndHttpsServers() {
        val files = bundledFiles()
        assertEquals(expectedProfiles.values.flatten().toSet(), files.map { it.nameWithoutExtension }.toSet())
        for (file in files) {
            val pack = StarterPackFormat.parse(file.readText())
            assertEquals(file.nameWithoutExtension, pack.id)
            assertTrue("${pack.id} has unknown tools ${pack.unknownTools}", pack.unknownTools.isEmpty())
            assertNotNull("${pack.id} needs an advisor", pack.advisor)
            assertTrue(pack.tools.isNotEmpty())
            assertTrue("${pack.id} lists more than 2 skills", pack.skillPackages.size <= 2)
            assertTrue("${pack.id} needs use_skill for its skills", pack.skillPackages.isEmpty() || "use_skill" in pack.tools)
            assertTrue("${pack.id} needs a system prompt", pack.systemPrompt.isNotBlank())
            pack.mcpServers.forEach { assertTrue(it.url.startsWith("https://")) }
            pack.mcpServers.filter { it.needsToken }.forEach { assertFalse("${it.name} needs a token so it must start off", it.enabled) }
            // The export format round-trips.
            assertEquals(pack, StarterPackFormat.parse(StarterPackFormat.toJson(pack)))
        }
    }

    @Test fun everyPackHasAValidCategoryMatchingItsFolderAndNoIdIsDuplicated() {
        val files = bundledFiles()
        val ids = files.map { it.nameWithoutExtension }
        assertEquals("duplicate profile ids across categories", ids.size, ids.toSet().size)
        for (file in files) {
            val raw = org.json.JSONObject(file.readText())
            assertTrue("${file.name} must name its category", raw.has("category"))
            val pack = StarterPackFormat.parse(file.readText())
            assertTrue("${pack.id}: unknown category ${pack.category}", StarterCategories.isValid(pack.category))
            assertEquals("${pack.id} is in the wrong folder", file.parentFile!!.name, pack.category)
        }
        assertEquals(expectedProfiles.keys, StarterCategories.ALL.map { it.id }.toSet())
        for ((category, profiles) in expectedProfiles) {
            assertEquals(category, profiles, files.filter { it.parentFile!!.name == category }.map { it.nameWithoutExtension }.toSet())
        }
    }

    @Test fun everyPackPersonaExistsInTheCategoryAndMatchesItsPrompt() {
        val personas = defaultPersonas.associateBy { it.id }
        assertEquals("duplicate persona ids", defaultPersonas.size, personas.size)
        // These five ids were stored by earlier versions, so their prompts stay as they were.
        val original = setOf("default", "coder", "eli5", "proofreader", "translator")
        assertTrue(personas.keys.containsAll(original))
        defaultPersonas.forEach { assertTrue("${it.id}: bad category", StarterCategories.isValid(it.category)) }
        val usedPersonas = HashSet<String>()
        for (file in bundledFiles()) {
            val pack = StarterPackFormat.parse(file.readText())
            val persona = personas[pack.persona]
            assertNotNull("${pack.id} names a persona that does not exist: ${pack.persona}", persona)
            assertEquals("${pack.id} persona is in another category", pack.category, persona!!.category)
            assertEquals("${pack.id} persona title", pack.label, persona.title)
            if (persona.id !in original) assertEquals("${pack.id} persona prompt", pack.systemPrompt, persona.systemPrompt)
            assertTrue("persona ${persona.id} is used by two packs", usedPersonas.add(persona.id))
        }
        assertEquals("every persona belongs to a profile", personas.keys, usedPersonas)
    }

    @Test fun packsWithoutACategoryImportAsWorkAndBadCategoriesAreRejected() {
        assertEquals("work", StarterPackFormat.parse(pack()).category)
        assertEquals("", StarterPackFormat.parse(pack()).persona)
        assertEquals("code", StarterPackFormat.parse(pack(extra = ""","category":"code","persona":"coder"""")).category)
        failure { StarterPackFormat.parse(pack(extra = ""","category":"nope"""")) }
        failure { StarterPackFormat.parse(pack(extra = ""","persona":"Bad Persona"""")) }
        val back = StarterPackFormat.parse(StarterPackFormat.toJson(StarterPackFormat.parse(pack(extra = ""","category":"daily","persona":"cooking""""))))
        assertEquals("daily", back.category)
        assertEquals("cooking", back.persona)
    }

    @Test fun applyingAPackSelectsItsPersonaOnlyWhenKnown() {
        val known = defaultPersonas.map { it.id }.toSet()
        val arduino = bundledPack("arduino")
        val result = StarterPackMerge.merge(AppSettingsData(), arduino, emptySet(), known)
        assertEquals("arduino", result.settings.selectedPersonaId)
        assertEquals("arduino", result.selectedPersona)
        val unknown = StarterPackMerge.merge(AppSettingsData(selectedPersonaId = "coder"), arduino, emptySet(), emptySet())
        assertEquals("coder", unknown.settings.selectedPersonaId)
        assertEquals(null, unknown.selectedPersona)
        val noPersona = StarterPackMerge.merge(AppSettingsData(selectedPersonaId = "eli5"), StarterPackFormat.parse(pack()), emptySet(), known)
        assertEquals("eli5", noPersona.settings.selectedPersonaId)
    }

    @Test fun bundledMcpServersMatchTheDesign() {
        val servers = bundledFiles().flatMap { StarterPackFormat.parse(it.readText()).mcpServers }.associateBy { it.name }
        assertEquals("https://mcp.context7.com/mcp", servers.getValue("Context7").url)
        assertEquals("https://mcp.deepwiki.com/mcp", servers.getValue("DeepWiki").url)
        assertEquals("https://api.githubcopilot.com/mcp/", servers.getValue("GitHub").url)
        assertEquals("https://huggingface.co/mcp", servers.getValue("Hugging Face").url)
        assertTrue(servers.getValue("Context7").enabled && !servers.getValue("Context7").needsToken)
        assertTrue(!servers.getValue("GitHub").enabled && servers.getValue("GitHub").needsToken)
    }

    @Test fun everyBundledSkillIsReferencedAndBuildsAsAValidPackage() {
        val skillsDir = assetsDir("starter-skills")
        val referenced = bundledFiles().flatMap { StarterPackFormat.parse(it.readText()).skillPackages }.toSet()
        val dirs = skillsDir.listFiles { f -> f.isDirectory }!!.map { it.name }.toSet()
        assertEquals(referenced, dirs)
        for (name in dirs) {
            val dir = File(skillsDir, name)
            val raw = dir.walkTopDown().filter { it.isFile }.associate { it.relativeTo(dir).invariantSeparatorsPath to it.readBytes() }
            val parsed = SkillPackageFormat.build(raw)
            assertEquals(name, parsed.info.name)
            assertTrue(parsed.files.size == raw.size)
        }
    }

    @Test fun legacyProfileIdsMapToTheirReplacements() {
        assertEquals("code-auditor", StarterPackFormat.resolveLegacyId("developer"))
        assertEquals("general", StarterPackFormat.resolveLegacyId("general"))
        assertEquals("none", StarterPackFormat.resolveLegacyId("none"))
        for (id in listOf("developer", "maker", "study", "creative")) {
            assertNotNull(bundledFiles().firstOrNull { it.nameWithoutExtension == StarterPackFormat.resolveLegacyId(id) })
        }
    }

    @Test fun rejectsNonHttpsAndUnsafeUrls() {
        listOf("http://example.com/mcp", "ftp://example.com", "javascript:alert(1)", "file:///etc/passwd", "https:///nohost",
            "https://user:pw@example.com/mcp", "example.com/mcp", "").forEach { url ->
            failure { StarterPackFormat.parse(pack(servers = """[{"name":"X","url":"$url","enabled":true}]""")) }
        }
        val ok = StarterPackFormat.parse(pack(servers = """[{"name":"X","url":"https://example.com/mcp","enabled":true}]"""))
        assertEquals("https://example.com/mcp", ok.mcpServers.single().url)
    }

    @Test fun rejectsUnknownSchemaBadIdAndBadAdvisor() {
        failure { StarterPackFormat.parse(pack().replace("\"schema\":1", "\"schema\":2")) }
        failure { StarterPackFormat.parse("""{"id":"a","label":"A"}""") }
        failure { StarterPackFormat.parse(pack().replace("\"id\":\"test\"", "\"id\":\"Bad Id\"")) }
        failure { StarterPackFormat.parse("not json") }
        failure { StarterPackFormat.parse(pack(extra = ""","advisor":{"useCase":"Nope","style":""}""")) }
        failure { StarterPackFormat.parse(pack(skills = """["../evil"]""")) }
        failure { StarterPackFormat.parse(pack(servers = """[{"name":"A","url":"https://a.com/x"},{"name":"B","url":"https://A.com/x/"}]""")) }
        StarterPackFormat.parse(pack(extra = ""","advisor":{"useCase":"Code","style":"Coder"}"""))
    }

    @Test fun unknownToolsAreReportedAndNeverApplied() {
        val parsed = StarterPackFormat.parse(pack(tools = """["calculator","rm_rf","web_search"]"""))
        assertEquals(listOf("calculator", "web_search"), parsed.tools)
        assertEquals(listOf("rm_rf"), parsed.unknownTools)
        val merged = StarterPackMerge.merge(AppSettingsData(), parsed, emptySet()).settings
        assertFalse("rm_rf" in merged.enabledToolSkills)
        assertFalse("web_search" in merged.enabledToolSkills)
        assertTrue(merged.enableWebSearch)
    }

    private val developer get() = bundledPack("code-auditor")

    @Test fun applyingTwiceDoesNotDuplicateEndpointsOrSkills() {
        val installed = setOf("code-review", "explain-error")
        val first = StarterPackMerge.merge(AppSettingsData(), developer, installed)
        val second = StarterPackMerge.merge(first.settings, developer, installed)
        assertEquals(first.settings, second.settings)
        assertEquals(3, first.addedMcpServers.size)
        assertTrue(second.addedMcpServers.isEmpty())
        val endpoints = McpConfigCodec.decode(second.settings.mcpEndpointsJson)
        assertEquals(3, endpoints.size)
        assertEquals(3, endpoints.map { it.id }.toSet().size)
        assertEquals("code-review,explain-error", second.settings.enabledSkillPackages)
        assertEquals("code-auditor", second.settings.starterProfileId)
    }

    @Test fun mergeOnlyAddsAndKeepsUserData() {
        val mine = McpEndpointConfig("mine", "Mine", "https://my.example.com/mcp", true, bearerToken = "secret")
        val base = AppSettingsData(
            enabledToolSkills = setOf("calculator", "text_statistics"), enabledSkillPackages = "my-skill",
            mcpEndpointsJson = McpConfigCodec.encode(listOf(mine)), mcpEnabled = false, huggingFaceToken = "hf_x"
        )
        val result = StarterPackMerge.merge(base, developer, setOf("code-review")).settings
        assertTrue(result.enabledToolSkills.containsAll(setOf("calculator", "text_statistics", "run_javascript", "use_skill")))
        assertEquals("code-review,my-skill", result.enabledSkillPackages)
        assertEquals("hf_x", result.huggingFaceToken)
        val endpoints = McpConfigCodec.decode(result.mcpEndpointsJson)
        assertEquals(mine, endpoints.first())
        assertEquals(4, endpoints.size)
        assertTrue(result.mcpEnabled)
        assertTrue(result.enableToolCalling)
    }

    @Test fun serverTheUserAddedByHandIsNotAddedAgain() {
        val manual = McpEndpointConfig("mcp_1234", "Docs", "https://mcp.context7.com/mcp/", false)
        val base = AppSettingsData(mcpEndpointsJson = McpConfigCodec.encode(listOf(manual)))
        val result = StarterPackMerge.merge(base, developer, emptySet())
        assertFalse("Context7" in result.addedMcpServers)
        val endpoints = McpConfigCodec.decode(result.settings.mcpEndpointsJson)
        assertEquals(manual, endpoints.first { it.id == "mcp_1234" })
        assertEquals(1, endpoints.count { it.url.lowercase().trimEnd('/') == "https://mcp.context7.com/mcp" })
    }

    @Test fun tokenServersStartOffAndIdsAreDerivedFromTheUrl() {
        val endpoints = McpConfigCodec.decode(StarterPackMerge.merge(AppSettingsData(), developer, emptySet()).settings.mcpEndpointsJson)
        val github = endpoints.first { it.name == "GitHub" }
        assertFalse(github.enabled)
        assertTrue(github.bearerToken.isEmpty())
        assertEquals(StarterPackFormat.endpointIdFor("https://api.githubcopilot.com/mcp/"), github.id)
        assertEquals(StarterPackFormat.endpointIdFor("HTTPS://api.githubcopilot.com/mcp"), github.id)
        assertTrue(github.id.matches(Regex("[a-zA-Z0-9_-]{1,64}")))
    }

    @Test fun onlyDisabledServersDoNotSwitchMcpOn() {
        val study = bundledPack("researcher")
        val result = StarterPackMerge.merge(AppSettingsData(), study, emptySet())
        assertFalse(result.settings.mcpEnabled)
        assertEquals(1, McpConfigCodec.decode(result.settings.mcpEndpointsJson).size)
    }

    @Test fun missingSkillsAreReportedNotEnabled() {
        val result = StarterPackMerge.merge(AppSettingsData(), developer, setOf("code-review"))
        assertEquals(listOf("explain-error"), result.missingSkillPackages)
        assertEquals("code-review", result.settings.enabledSkillPackages)
    }

    @Test fun packNeverLowersSafetySettingsAndHardwareRequiresPermissionCards() {
        val unsafePack = StarterPackFormat.parse(pack(settings = """{"askBeforeSensitiveTools":false,"enableHardwareTools":false}"""))
        val kept = StarterPackMerge.merge(AppSettingsData(askBeforeSensitiveTools = true), unsafePack, emptySet()).settings
        assertTrue(kept.askBeforeSensitiveTools)
        val maker = bundledPack("arduino")
        val hardware = StarterPackMerge.merge(AppSettingsData(askBeforeSensitiveTools = false), maker, emptySet()).settings
        assertTrue(hardware.enableHardwareTools && hardware.askBeforeSensitiveTools)
        assertFalse(hardware.enabledToolSkills.any { it.startsWith("usb_") || it.startsWith("ble_") })
        val general = bundledPack("general")
        assertFalse(StarterPackMerge.merge(AppSettingsData(), general, emptySet()).settings.enableHardwareTools)
    }

    @Test fun mergeRespectsTheEndpointLimit() {
        val full = (1..16).map { McpEndpointConfig("e$it", "E$it", "https://e$it.example.com/mcp") }
        val result = StarterPackMerge.merge(AppSettingsData(mcpEndpointsJson = McpConfigCodec.encode(full)), developer, emptySet())
        assertTrue(result.addedMcpServers.isEmpty())
        assertEquals(3, result.skippedMcpServers.size)
        assertEquals(16, McpConfigCodec.decode(result.settings.mcpEndpointsJson).size)
    }

    @Test fun importedPacksStartWithEveryServerOff() {
        val imported = StarterPackFormat.parse(pack(servers = """[{"name":"X","url":"https://example.com/mcp","enabled":true,"needsToken":false}]""")).withMcpServersDisabled()
        val result = StarterPackMerge.merge(AppSettingsData(), imported, emptySet())
        assertFalse(result.settings.mcpEnabled)
        assertFalse(McpConfigCodec.decode(result.settings.mcpEndpointsJson).single().enabled)
    }

    @Test fun exportNeverContainsTokensAndRoundTrips() {
        val endpoints = listOf(
            McpEndpointConfig("a", "Has token", "https://a.example.com/mcp", true, bearerToken = "TOPSECRET"),
            McpEndpointConfig("b", "Plain http", "http://192.168.1.5/mcp", true)
        )
        val settings = AppSettingsData(
            enabledToolSkills = setOf("calculator", "bogus_id"), enableWebSearch = true, enabledSkillPackages = "summarize",
            mcpEndpointsJson = McpConfigCodec.encode(endpoints), huggingFaceToken = "hf_secret", braveApiKey = "brave_secret"
        )
        val json = StarterPackFormat.toJson(StarterPackFormat.fromSettings(settings))
        assertFalse(json.contains("TOPSECRET") || json.contains("hf_secret") || json.contains("brave_secret"))
        val back = StarterPackFormat.parse(json)
        assertEquals(listOf("calculator", "web_search"), back.tools)
        assertEquals(listOf("summarize"), back.skillPackages)
        val server = back.mcpServers.single()
        assertEquals("https://a.example.com/mcp", server.url)
        assertTrue(server.needsToken)
    }
    private fun knowledgeFile(path: String): File {
        val candidates = listOf(File("src/main/assets/$path"), File("app/src/main/assets/$path"))
        return candidates.firstOrNull { it.isFile } ?: error("$path not found from ${File(".").absolutePath}")
    }

    @Test fun everyBundledKnowledgePathExistsAndIsWithinTheLimits() {
        var total = 0
        for (file in bundledFiles()) {
            val pack = StarterPackFormat.parse(file.readText())
            assertTrue("${pack.id} lists more than ${StarterPackFormat.MAX_KNOWLEDGE} documents", pack.knowledge.size <= StarterPackFormat.MAX_KNOWLEDGE)
            assertTrue("${pack.id} should seed at least one document", pack.knowledge.isNotEmpty())
            assertEquals("${pack.id} lists a document twice", pack.knowledge.size, pack.knowledge.toSet().size)
            for (path in pack.knowledge) {
                assertTrue("$path is not a valid knowledge path", StarterPackFormat.isValidKnowledgePath(path))
                val doc = knowledgeFile(path)
                assertTrue("$path is larger than ${StarterPackFormat.MAX_KNOWLEDGE_BYTES} bytes", doc.length() <= StarterPackFormat.MAX_KNOWLEDGE_BYTES)
                val text = doc.readText()
                assertTrue("$path needs a first-level heading for its title", text.lineSequence().any { it.startsWith("# ") })
                assertTrue("$path is too short to be useful", text.length >= 1000)
                total++
            }
        }
        assertTrue(total >= 24)
    }

    @Test fun everyKnowledgeFileIsUsedByAPack() {
        val used = bundledFiles().flatMap { StarterPackFormat.parse(it.readText()).knowledge }.toSet()
        val root = assetsDir("starter-knowledge")
        val onDisk = root.walkTopDown().filter { it.isFile }.map { "starter-knowledge/" + it.relativeTo(root).path.replace(File.separatorChar, '/') }.toSet()
        assertEquals(onDisk, used)
    }

    @Test fun knowledgePathsAreValidatedAndRoundTrip() {
        val ok = StarterPackFormat.parse(pack(extra = ""","knowledge":["starter-knowledge/work/a-b.md","starter-knowledge/code/c1.txt"]"""))
        assertEquals(listOf("starter-knowledge/work/a-b.md", "starter-knowledge/code/c1.txt"), ok.knowledge)
        assertEquals(ok, StarterPackFormat.parse(StarterPackFormat.toJson(ok)))
        assertEquals("Includes 2 reference docs", ok.knowledgeNote)
        assertEquals("", StarterPackFormat.parse(pack()).knowledgeNote)
        val bad = listOf(
            "../starter-knowledge/work/a.md", "starter-knowledge/../a.md", "starter-knowledge/work/a.json", "starter-knowledge/work/a.md.exe",
            "/starter-knowledge/work/a.md", "starter-knowledge/work/sub/a.md", "starter-packs/work/a.md", "starter-knowledge/WORK/a.md",
            "starter-knowledge/work/.md", "starter-knowledge/work/A.md", "https://example.com/a.md"
        )
        for (path in bad) {
            val message = failure { StarterPackFormat.parse(pack(extra = ""","knowledge":["$path"]""")) }
            assertTrue("$path: $message", message.contains("knowledge"))
        }
        val tooMany = (1..7).joinToString(",") { "\"starter-knowledge/work/d$it.md\"" }
        assertTrue(failure { StarterPackFormat.parse(pack(extra = ""","knowledge":[$tooMany]""")) }.contains("more than"))
        assertTrue(failure { StarterPackFormat.parse(pack(extra = ""","knowledge":"starter-knowledge/work/a.md"""")) }.contains("list"))
    }

    @Test fun importedPacksDropKnowledgeAndSayHowManyWereIgnored() {
        val imported = StarterPackFormat.parse(pack(extra = ""","knowledge":["starter-knowledge/work/a.md","starter-knowledge/work/b.md"]""")).withoutKnowledge()
        assertTrue(imported.knowledge.isEmpty())
        assertEquals(2, imported.ignoredKnowledge)
        assertEquals("", imported.knowledgeNote)
        assertFalse(StarterPackFormat.toJson(imported).contains("knowledge"))
    }

    @Test fun knowledgeImpliesDocumentSearchAndRag() {
        val withDocs = StarterPackFormat.parse(pack(extra = ""","knowledge":["starter-knowledge/work/a.md"]"""))
        // search_documents is on by default, so start from settings without it.
        val base = AppSettingsData().let { it.copy(enabledToolSkills = it.enabledToolSkills - "search_documents") }
        val merged = StarterPackMerge.merge(base, withDocs, emptySet())
        assertTrue(merged.settings.enableRag)
        assertTrue("search_documents" in merged.settings.enabledToolSkills)
        assertTrue(merged.settings.enableToolCalling)
        val without = StarterPackMerge.merge(base, StarterPackFormat.parse(pack()), emptySet())
        assertFalse(without.settings.enableRag)
        assertFalse("search_documents" in without.settings.enabledToolSkills)
        // Applying twice changes nothing more.
        assertEquals(merged.settings, StarterPackMerge.merge(merged.settings, withDocs, emptySet()).settings)
    }
}
