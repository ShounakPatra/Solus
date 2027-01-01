package com.shounak.localmeshai.ai.tools

import android.content.Context
import com.shounak.localmeshai.advisor.AdvisorInitialSelection
import com.shounak.localmeshai.utils.AppSettings
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.security.MessageDigest

/**
 * Reads the starter packs bundled in assets and applies one onto the app. Call everything here off the main thread:
 * it reads assets and installs skill packages. Applying only merges (see [StarterPackMerge]) and is safe to repeat.
 * Skill packages are installed only from the bundled assets, never from a pack file, so a shared profile cannot
 * bring code with it. A skill the user already has installed is left untouched.
 */
class StarterPackApplier(
    private val context: Context,
    private val settings: AppSettings = AppSettings.getInstance(context),
    private val store: SkillPackageStore = SkillPackageStore.get(context)
) {
    /**
     * The bundled packs, category by category in [StarterCategories.ALL] order and in [ORDER] inside a category. Packs
     * live in assets/starter-packs/CATEGORY/ID.json; a file that fails validation, or sits in a folder other than its
     * own category, is skipped.
     */
    fun bundledPacks(): List<StarterPack> {
        val packs = ArrayList<StarterPack>()
        for (category in StarterCategories.ALL) {
            val dir = "$PACKS_DIR/${category.id}"
            val names = context.assets.list(dir)?.filter { it.endsWith(".json") }.orEmpty()
            for (name in names) {
                val pack = runCatching {
                    val text = context.assets.open("$dir/$name").use {
                        String(SkillPackageFormat.readLimited(it, StarterPackFormat.MAX_BYTES, name), Charsets.UTF_8)
                    }
                    StarterPackFormat.parse(text)
                }.getOrNull() ?: continue
                if (pack.category == category.id) packs += pack
            }
        }
        return packs.sortedWith(compareBy<StarterPack>(
            { StarterCategories.indexOf(it.category) },
            { ORDER.indexOf(it.id).let { index -> if (index < 0) ORDER.size else index } },
            { it.label }
        ))
    }

    /** Parses a user supplied profile file. MCP servers from a file always start switched off. */
    fun parseImported(input: java.io.InputStream): StarterPack {
        val bytes = SkillPackageFormat.readLimited(input, StarterPackFormat.MAX_BYTES, "The profile file")
        val text = try {
            Charsets.UTF_8.newDecoder().onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT).decode(java.nio.ByteBuffer.wrap(bytes)).toString()
        } catch (_: java.nio.charset.CharacterCodingException) { throw StarterPackException("The profile file is not valid UTF-8 text") }
        // Knowledge documents come only from the app's own assets, so an imported file cannot name any.
        return StarterPackFormat.parse(text).withMcpServersDisabled().withoutKnowledge()
    }

    /** Installs the bundled skills the pack lists, then merges the pack into the settings and records the profile id. */
    @Synchronized fun apply(pack: StarterPack): StarterApplyResult {
        val installed = runCatching { store.list().map { it.name }.toMutableSet() }.getOrDefault(mutableSetOf())
        for (name in pack.skillPackages) {
            if (name in installed) continue
            val parsed = runCatching { readBundledSkill(name) }.getOrNull() ?: continue
            if (runCatching { store.install(parsed) }.isSuccess) installed += name
        }
        val personaIds = com.shounak.localmeshai.ui.components.defaultPersonas.map { it.id }.toSet()
        var result: StarterApplyResult? = null
        settings.updateSettings { current -> StarterPackMerge.merge(current, pack, installed, personaIds).also { result = it }.settings }
        pack.advisor?.let { AdvisorInitialSelection.write(context, it.useCase, it.style) }
        return result ?: error("Profile was not applied")
    }

    /**
     * Adds the pack's bundled reference documents to the knowledge base as "Starter · TITLE". Each document has a stable
     * id derived from its asset path, so applying a profile again reuses the existing index instead of adding a copy,
     * and a document the user removed stays removed. User documents are never touched. Suspends while indexing, so call
     * it from a coroutine; a document that cannot be read or indexed is skipped and only counted in the result.
     */
    suspend fun ingestKnowledge(pack: StarterPack): KnowledgeResult {
        if (pack.knowledge.isEmpty()) return KnowledgeResult(0, 0)
        val rag = com.shounak.localmeshai.rag.RagManager.getInstance(context)
        val ready = runCatching { rag.loadAsync() }.getOrNull() is com.shounak.localmeshai.data.StoreLoadState.Ready
        if (!ready) return KnowledgeResult(0, pack.knowledge.size)
        var indexed = 0
        for (path in pack.knowledge) {
            currentCoroutineContext().ensureActive()
            val text = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { readKnowledge(path) }.getOrNull() } ?: continue
            val result = runCatching {
                rag.ingestText(
                    documentName = "$KNOWLEDGE_NAME_PREFIX${knowledgeTitle(path, text)}",
                    content = text,
                    targetDocumentId = knowledgeDocumentId(path),
                    // The id is ours alone, so a newer bundled version may replace an older one.
                    replacesSameUpload = true
                )
            }.getOrNull()
            if (result?.success == true) indexed++
        }
        return KnowledgeResult(indexed, pack.knowledge.size)
    }

    /** The document text, or null when the path is not a valid bundled knowledge path or the file is too large. */
    private fun readKnowledge(path: String): String? {
        if (!StarterPackFormat.isValidKnowledgePath(path)) return null
        val bytes = context.assets.open(path).use { SkillPackageFormat.readLimited(it, StarterPackFormat.MAX_KNOWLEDGE_BYTES, path) }
        return String(bytes, Charsets.UTF_8).takeIf { it.isNotBlank() }
    }

    /** Records that the user skipped the profile step, unless a profile was already chosen. */
    fun skip() {
        settings.updateSettings { if (it.starterProfileId.isEmpty()) it.copy(starterProfileId = SKIPPED) else it }
    }

    /** The current setup as a shareable profile file. It never contains tokens or API keys. */
    fun exportCurrent(): String {
        val advisor = AdvisorInitialSelection.readUseCase(context)?.let {
            StarterAdvisor(it, AdvisorInitialSelection.readStyle(context).orEmpty())
        }
        return StarterPackFormat.toJson(StarterPackFormat.fromSettings(settings.settings.value, advisor))
    }

    private fun readBundledSkill(name: String): ParsedSkillPackage? {
        if (!SkillPackageFormat.isValidName(name)) return null
        val files = LinkedHashMap<String, ByteArray>()
        fun walk(dir: String, relative: String) {
            for (child in context.assets.list(dir).orEmpty()) {
                val path = "$dir/$child"
                val rel = if (relative.isEmpty()) child else "$relative/$child"
                if (context.assets.list(path).orEmpty().isNotEmpty()) walk(path, rel)
                else files[rel] = context.assets.open(path).use { SkillPackageFormat.readLimited(it, SkillPackageFormat.MAX_FILE_BYTES, rel) }
            }
        }
        walk("$SKILLS_DIR/$name", "")
        if (SkillPackageFormat.SKILL_FILE !in files) return null
        return SkillPackageFormat.build(files)
    }

    companion object {
        const val PACKS_DIR = "starter-packs"
        const val SKILLS_DIR = "starter-skills"
        /** Stored in settings when the user skips the profile step. */
        const val SKIPPED = "none"
        /** Prefix of every knowledge document this class adds, so users can tell them apart in the knowledge base. */
        const val KNOWLEDGE_NAME_PREFIX = "Starter · "

        /** Stable document id for a bundled path: the same path always maps to the same document. */
        fun knowledgeDocumentId(path: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(path.toByteArray(Charsets.UTF_8))
            return "starter-" + digest.take(8).joinToString("") { "%02x".format(it) }
        }

        /** The first Markdown heading of [text], or a title made from the file name. */
        fun knowledgeTitle(path: String, text: String): String {
            val heading = text.lineSequence().firstOrNull { it.startsWith("# ") }?.removePrefix("# ")?.trim().orEmpty()
            if (heading.isNotEmpty()) return heading.take(80)
            return path.substringAfterLast('/').substringBeforeLast('.').replace('-', ' ').replaceFirstChar { it.uppercase() }
        }
        private val ORDER = listOf(
            "general", "proofreader", "translator", "summarizer", "email-writer",
            "code-auditor", "android-kotlin", "web-js", "python-data", "shell-devops",
            "eli5", "study-tutor", "researcher", "language-coach",
            "arduino", "ble-sensors", "electronics-helper",
            "storyteller", "script-writer", "image-prompts", "songwriter",
            "cooking", "fitness-planner", "travel-planner"
        )
        /** True when the first-launch profile step should be offered. */
        fun shouldOffer(settings: com.shounak.localmeshai.utils.AppSettingsData): Boolean = settings.starterProfileId.isEmpty()
    }
}

/** How many of a pack's knowledge documents are in the knowledge base after applying it. */
data class KnowledgeResult(val indexed: Int, val total: Int)
