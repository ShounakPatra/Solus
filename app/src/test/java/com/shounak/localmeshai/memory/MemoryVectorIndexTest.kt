package com.shounak.localmeshai.memory

import com.shounak.localmeshai.rag.embedding.EmbeddingModels
import com.shounak.localmeshai.rag.embedding.SemanticEmbeddingEngine
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Deterministic embedder: "animal" is near "dog", "berlin" is its own direction. */
private fun fakeVector(text: String): FloatArray {
    val t = text.lowercase()
    return when {
        "animal" in t -> floatArrayOf(0.9f, 0.1f, 0f)
        "dog" in t -> floatArrayOf(1f, 0f, 0f)
        "berlin" in t -> floatArrayOf(0f, 1f, 0f)
        else -> floatArrayOf(0f, 0f, 1f)
    }
}

private class FakeEngine(
    override val algorithmId: String,
    var failing: Boolean = false
) : SemanticEmbeddingEngine {
    override val dimension: Int = 3
    var batchCalls = 0
    val embedded = mutableListOf<String>()

    override suspend fun embed(text: String): FloatArray {
        if (failing) throw IllegalStateException("engine unavailable")
        return fakeVector(text)
    }

    override suspend fun embedBatch(texts: List<String>): List<FloatArray> {
        if (failing) throw IllegalStateException("engine unavailable")
        batchCalls++
        embedded += texts
        return texts.map { fakeVector(it) }
    }
}

class MemoryVectorIndexTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val dog = MemoryEntry(id = "dog", content = "Cooper is my dog", category = MemoryCategory.FACT, updatedAt = 1L)
    private val berlin = MemoryEntry(id = "berlin", content = "I live in Berlin", category = MemoryCategory.FACT, updatedAt = 1L)

    private fun managerWith(engine: () -> SemanticEmbeddingEngine?, dir: File): PersistentMemoryManager =
        PersistentMemoryManager(
            context = null,
            memoryStore = PersistentMemoryStore(null),
            vectorIndex = MemoryVectorIndex(cacheDir = dir, engineProvider = engine)
        )

    @Test
    fun relevantMemories_findsSemanticMatchWithoutSharedKeywords() {
        val engine = FakeEngine("fake-semantic")
        val manager = managerWith({ engine }, File(tmp.root, "vectors"))
        manager.addMemory("Cooper is my dog", MemoryCategory.FACT)
        manager.addMemory("I live in Berlin", MemoryCategory.FACT)

        val hits = runBlocking { manager.relevantMemories("tell me about my animal", manager.getAllMemories()) }

        assertEquals(listOf("Cooper is my dog"), hits.map { it.content })
    }

    @Test
    fun vectors_areCachedInMemoryAndReloadedFromDisk() {
        val dir = File(tmp.root, "vectors")
        val engine = FakeEngine("fake-semantic")
        val first = MemoryVectorIndex(dir) { engine }

        runBlocking { first.vectorsFor(listOf(dog, berlin)) }
        assertEquals(1, engine.batchCalls)
        runBlocking { first.vectorsFor(listOf(dog, berlin)) }
        assertEquals("second call must hit the in-memory cache", 1, engine.batchCalls)

        assertTrue(File(dir, MemoryVectorIndex.fileNameFor("fake-semantic")).exists())

        // A fresh index (simulating an app restart) must load the cache file instead of re-embedding.
        val restarted = MemoryVectorIndex(dir) { engine }
        val reloaded = runBlocking { restarted.vectorsFor(listOf(dog, berlin)) }
        assertEquals("restart must not re-embed", 1, engine.batchCalls)
        assertArrayEquals(fakeVector(dog.content), reloaded!!.vectors.getValue("dog"), 1e-6f)
    }

    @Test
    fun vectors_reembedOnlyChangedMemories() {
        val engine = FakeEngine("fake-semantic")
        val index = MemoryVectorIndex(File(tmp.root, "vectors")) { engine }
        runBlocking { index.vectorsFor(listOf(dog, berlin)) }

        val edited = berlin.copy(content = "I live in Munich", updatedAt = 2L)
        runBlocking { index.vectorsFor(listOf(dog, edited)) }

        assertEquals(2, engine.batchCalls)
        assertEquals(listOf("I live in Munich"), engine.embedded.takeLast(1))
    }

    @Test
    fun cache_isDroppedWhenAlgorithmIdChanges() {
        val dir = File(tmp.root, "vectors")
        var current: SemanticEmbeddingEngine? = FakeEngine("alg-a")
        val index = MemoryVectorIndex(dir) { current }

        runBlocking { index.vectorsFor(listOf(dog, berlin)) }
        assertTrue(File(dir, MemoryVectorIndex.fileNameFor("alg-a")).exists())

        val engineB = FakeEngine("alg-b")
        current = engineB
        runBlocking { index.vectorsFor(listOf(dog, berlin)) }

        assertEquals("new algorithm must embed everything again", 1, engineB.batchCalls)
        assertEquals(2, engineB.embedded.size)
        assertFalse("old algorithm cache must be deleted", File(dir, MemoryVectorIndex.fileNameFor("alg-a")).exists())
        assertTrue(File(dir, MemoryVectorIndex.fileNameFor("alg-b")).exists())
    }

    @Test
    fun relevantMemories_fallsBackToKeywordsWhenEngineThrows() {
        val engine = FakeEngine("fake-semantic", failing = true)
        val manager = managerWith({ engine }, File(tmp.root, "vectors"))
        manager.addMemory("I like to go to delhi", MemoryCategory.FACT)

        val hits = runBlocking { manager.relevantMemories("where do I like to go", manager.getAllMemories()) }
        assertEquals(listOf("I like to go to delhi"), hits.map { it.content })

        val context = runBlocking { manager.formatMemoryContextSemantic("where do I like to go") }
        assertTrue(context.contains("delhi"))
    }

    @Test
    fun relevantMemories_fallsBackToKeywordsWhenNoEngine() {
        val manager = managerWith({ null }, File(tmp.root, "vectors"))
        manager.addMemory("My dog name is lambda", MemoryCategory.FACT)
        manager.addMemory("I like to go to delhi", MemoryCategory.FACT)

        val hits = runBlocking { manager.relevantMemories("what is my dog name", manager.getAllMemories()) }
        assertEquals(listOf("My dog name is lambda"), hits.map { it.content })
        assertEquals("Keyword search", runBlocking { manager.searchEngineLabel() })
    }

    @Test
    fun searchEngineLabel_namesSemanticEmbedderOnly() {
        val semantic = managerWith({ FakeEngine("fake-semantic") }, File(tmp.root, "a"))
        assertEquals("Semantic search: fake-semantic", runBlocking { semantic.searchEngineLabel() })

        val lexical = managerWith({ FakeEngine(EmbeddingModels.LEXICAL_ID) }, File(tmp.root, "b"))
        assertEquals("Keyword search", runBlocking { lexical.searchEngineLabel() })
    }

    @Test
    fun addMemorySemantic_supersedesSameCategoryMemoryWithHighCosine() {
        val manager = managerWith({ FakeEngine("fake-semantic") }, File(tmp.root, "vectors"))

        runBlocking {
            manager.addMemorySemantic("Max is my dog", MemoryCategory.FACT)
            val updated = manager.addMemorySemantic("Cooper is my dog", MemoryCategory.FACT)
            assertEquals("Cooper is my dog", updated?.content)
        }
        assertEquals(1, manager.totalMemoryCount)
        assertEquals("Cooper is my dog", manager.getAllMemories().single().content)
    }

    @Test
    fun addMemorySemantic_doesNotSupersedeAcrossCategories() {
        val manager = managerWith({ FakeEngine("fake-semantic") }, File(tmp.root, "vectors"))

        runBlocking {
            manager.addMemorySemantic("Max is my dog", MemoryCategory.FACT)
            manager.addMemorySemantic("Cooper is my dog", MemoryCategory.PREFERENCE)
        }
        assertEquals(2, manager.totalMemoryCount)
    }

    @Test
    fun addMemorySemantic_storesNormallyWhenEngineFails() {
        val engine = FakeEngine("fake-semantic", failing = true)
        val manager = managerWith({ engine }, File(tmp.root, "vectors"))

        val added = runBlocking { manager.addMemorySemantic("Max is my dog", MemoryCategory.FACT) }
        assertNotNull(added)
        val second = runBlocking { manager.addMemorySemantic("Cooper is my dog", MemoryCategory.FACT) }
        assertNotNull(second)
        assertEquals(2, manager.totalMemoryCount)
    }
}
