package com.shounak.localmeshai.rag.workspace

import android.content.Context
import android.content.ContextWrapper
import com.shounak.localmeshai.data.ChatSessionRepository
import com.shounak.localmeshai.data.SessionCodec
import com.shounak.localmeshai.features.FeatureTestPreferences
import com.shounak.localmeshai.features.WorkspaceBackup
import com.shounak.localmeshai.features.WorkspacePreferences
import com.shounak.localmeshai.memory.PersistentMemoryManager
import com.shounak.localmeshai.memory.PersistentMemoryStore
import com.shounak.localmeshai.models.state.WorkspaceIndexStatus
import com.shounak.localmeshai.rag.embedding.SemanticEmbeddingEngine
import com.shounak.localmeshai.rag.embedding.UniversalSemanticEmbeddingEngine
import com.shounak.localmeshai.rag.store.InMemoryRagVectorStore
import com.shounak.localmeshai.ui.viewmodels.ChatMessage
import com.shounak.localmeshai.ui.viewmodels.ChatSession
import com.shounak.localmeshai.utils.AppSettings
import com.shounak.localmeshai.utils.HuggingFaceTokenStore
import com.shounak.localmeshai.utils.TestTokenCipher
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File

class PersistentWorkspaceManagerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class FakePotionEngine : SemanticEmbeddingEngine {
        override val algorithmId: String = "potion-base-2M"
        override val dimension: Int = 64
        private val delegate = UniversalSemanticEmbeddingEngine("potion-base-2M", 64)
        override suspend fun embed(text: String): FloatArray = delegate.embed(text)
        override suspend fun embedBatch(texts: List<String>): List<FloatArray> = delegate.embedBatch(texts)
    }

    @Test
    fun persistenceHybridRetrievalAndCitationsAcrossManagers() = runBlocking {
        val wsDir = tempFolder.newFolder("ws_persist")
        val potionEngine = FakePotionEngine()

        val manager1 = PersistentWorkspaceManager(
            context = null,
            workspacesDir = wsDir,
            engineProvider = { potionEngine }
        )
        val ws = manager1.createWorkspace("Architecture Specs", "Offline notes")
        assertEquals("potion-base-2M", ws.embedderId)
        assertEquals(64, ws.dimension)

        val add1 = manager1.ingestText(
            ws.id,
            "vulkan_guide.md",
            "Vulkan GPU compute pipelines accelerate matrix multiplications on Adreno and Mali mobile chips."
        )
        val add2 = manager1.ingestText(
            ws.id,
            "recipes.txt",
            "Boil water for eight minutes and add sea salt before pasta."
        )
        assertTrue(add1.isSuccess)
        assertTrue(add2.isSuccess)

        // New manager instance simulates cold app restart without re-chunking/re-embedding.
        val manager2 = PersistentWorkspaceManager(
            context = null,
            workspacesDir = wsDir,
            engineProvider = { potionEngine }
        )
        val refreshed = manager2.refreshWorkspaces()
        assertEquals(1, refreshed.size)
        assertEquals(2, refreshed[0].documentCount)
        assertEquals(WorkspaceIndexStatus.READY, refreshed[0].status)

        val response = manager2.queryWorkspaces(
            workspaceIds = listOf(ws.id),
            query = "Vulkan GPU matrix pipeline",
            topK = 2,
            minScore = 0.15f
        )
        assertTrue(response.warnings.isEmpty())
        assertTrue(response.citations.isNotEmpty())
        assertEquals("vulkan_guide.md", response.citations.first().documentName)
        assertTrue(response.passages.first().documentId.startsWith("ws:${ws.id}:"))
        assertTrue(response.contextBlock.contains("[Workspace: \"Architecture Specs\" | Source: \"vulkan_guide.md\""))
    }

    @Test
    fun embedderMismatchFlagsReindexCleanlyAndReindexesWithoutSourceUpload() = runBlocking {
        val wsDir = tempFolder.newFolder("ws_mismatch")
        var activeEngine: SemanticEmbeddingEngine = FakePotionEngine()

        val manager = PersistentWorkspaceManager(
            context = null,
            workspacesDir = wsDir,
            engineProvider = { activeEngine }
        )
        val ws = manager.createWorkspace("Mobile ML")
        val npuDoc = manager.ingestText(
            ws.id,
            "npu.txt",
            "Hexagon NPU and MediaTek APU execute quantized LiteRT models with lower battery draw."
        ).getOrThrow()
        assertTrue(npuDoc > 0)

        // Upgrade/switch active embedder to 384-dim engine.
        activeEngine = UniversalSemanticEmbeddingEngine("universal-fnv1a-384", 384)
        val flaggedList = manager.refreshWorkspaces()
        assertEquals(WorkspaceIndexStatus.NEEDS_REINDEX, flaggedList.single().status)
        assertTrue(flaggedList.single().statusReason.orEmpty().contains("potion-base-2M"))

        // Query skips mismatched workspace safely with a warning rather than crashing.
        val blockedQuery = manager.queryWorkspaces(listOf(ws.id), "Hexagon NPU")
        assertTrue(blockedQuery.citations.isEmpty())
        assertTrue(blockedQuery.warnings.single().contains("needs re-indexing"))

        // Re-index updates existing stored chunks in-place to 384-dim.
        val reindexedCount = manager.reindexWorkspace(ws.id).getOrThrow()
        assertTrue(reindexedCount >= 1)
        val readyList = manager.refreshWorkspaces()
        assertEquals(WorkspaceIndexStatus.READY, readyList.single().status)
        assertEquals("universal-fnv1a-384", readyList.single().embedderId)
        assertEquals(384, readyList.single().dimension)

        val postReindexQuery = manager.queryWorkspaces(listOf(ws.id), "Hexagon NPU", minScore = 0.15f)
        assertTrue(postReindexQuery.warnings.isEmpty())
        assertEquals("npu.txt", postReindexQuery.citations.first().documentName)
    }

    @Test
    fun workspaceBackupAndSessionCodecRoundTripWorkspacesAndAttachments() = runBlocking {
        fun buildEnv(root: File): Triple<Context, WorkspaceBackup, PersistentWorkspaceManager> {
            val files = root.resolve("files").apply { mkdirs() }
            val cache = root.resolve("cache").apply { mkdirs() }
            val prefMap = mutableMapOf<String, FeatureTestPreferences>()
            val ctx = object : ContextWrapper(null) {
                override fun getSharedPreferences(name: String, mode: Int) =
                    prefMap.getOrPut(name) { FeatureTestPreferences() }
                override fun getApplicationContext(): Context = this
                override fun getFilesDir(): File = files
                override fun getCacheDir(): File = cache
            }
            val repo = ChatSessionRepository(files)
            val mem = PersistentMemoryManager(memoryStore = PersistentMemoryStore(storageDir = files))
            val prefs = WorkspacePreferences(FeatureTestPreferences())
            val settingsPrefs = FeatureTestPreferences()
            val settings = AppSettings(settingsPrefs, HuggingFaceTokenStore(settingsPrefs, TestTokenCipher()))
            val wsMgr = PersistentWorkspaceManager(
                context = ctx,
                workspacesDir = files.resolve("workspaces"),
                engineProvider = { FakePotionEngine() }
            )
            val backup = WorkspaceBackup(ctx, repo, mem, prefs, settings) { wsMgr }
            return Triple(ctx, backup, wsMgr)
        }

        val (_, sourceBackup, sourceWsMgr) = buildEnv(tempFolder.newFolder("backup_src"))
        val srcRoot = tempFolder.root.resolve("backup_src/files")
        val sourceRepo = ChatSessionRepository(srcRoot)
        val ws = sourceWsMgr.createWorkspace("Company Handbook")
        val policyDoc = sourceWsMgr.ingestText(ws.id, "policy.txt", "Remote work stipends cover offline hardware kits.").getOrThrow()
        assertTrue(policyDoc > 0)

        val originalSession = ChatSession(
            id = "chat-1",
            title = "Handbook Q&A",
            messages = listOf(ChatMessage(id = "m1", text = "What is the stipend policy?", isUser = true)),
            updatedAt = 999L,
            attachedWorkspaceIds = listOf(ws.id)
        )
        sourceRepo.saveChatSessions(listOf(originalSession))

        // SessionCodec preserves attachedWorkspaceIds.
        val encodedSessions = SessionCodec.encodeChatSessions(listOf(originalSession))
        val decodedSessions = SessionCodec.decodeChatSessions(encodedSessions)
        assertEquals(listOf(ws.id), decodedSessions.single().attachedWorkspaceIds)

        // Backup archive export -> restore into clean target.
        val archiveBytes = ByteArrayOutputStream().also { out ->
            sourceBackup.exportTo(out, includeAttachments = false)
        }.toByteArray()

        val (_, targetBackup, targetWsMgr) = buildEnv(tempFolder.newFolder("backup_dst"))
        val targetRoot = tempFolder.root.resolve("backup_dst/files")
        val targetRepo = ChatSessionRepository(targetRoot)
        val summary = targetBackup.restoreFrom(archiveBytes.inputStream())
        assertTrue(summary.contains("1 workspaces"))

        val restoredWorkspaces = targetWsMgr.refreshWorkspaces()
        assertEquals(1, restoredWorkspaces.size)
        assertEquals("Company Handbook", restoredWorkspaces[0].name)

        val restoredSessions = targetRepo.loadChatSessions()
        assertEquals(1, restoredSessions.size)
        assertEquals(listOf(restoredWorkspaces[0].id), restoredSessions[0].attachedWorkspaceIds)

        val restoredSearch = targetWsMgr.queryWorkspaces(
            restoredSessions[0].attachedWorkspaceIds,
            "stipend policy",
            minScore = 0.1f
        )
        assertEquals("policy.txt", restoredSearch.citations.first().documentName)
    }

    @Test
    fun ragVectorStoreHeaderCompatibilityDetectsMismatches() {
        val sampleJson = """{"version":2,"algorithmId":"potion-base-2M","dimension":64,"distanceMetric":"cosine","records":[]}"""
        assertTrue(InMemoryRagVectorStore.inspectCompatibility(sampleJson, "potion-base-2M", 64).isCompatible)
        val mismatch = InMemoryRagVectorStore.inspectCompatibility(sampleJson, "universal-fnv1a-384", 384)
        assertFalse(mismatch.isCompatible)
        assertEquals("potion-base-2M", mismatch.storedAlgorithmId)
        assertEquals(64, mismatch.storedDimension)
    }
}
