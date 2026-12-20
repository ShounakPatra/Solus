package com.shounak.localmeshai.memory

import com.shounak.localmeshai.rag.embedding.EmbeddingModels
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryRelevanceTest {

    private fun entry(id: String, content: String) = MemoryEntry(id = id, content = content)

    @Test
    fun tokenize_keepsAccentedLettersAndFoldsThemForMatching() {
        assertEquals(listOf("ano", "nino"), MemoryRelevance.tokenize("Año niño"))
        assertEquals(listOf("esta", "senor"), MemoryRelevance.tokenize("¿Cómo está el señor?"))
        assertEquals(listOf("naive", "cafe"), MemoryRelevance.tokenize("naïve café"))
    }

    @Test
    fun tokenize_doesNotSplitOnEnye() {
        assertEquals(listOf("senora"), MemoryRelevance.tokenize("señora"))
    }

    @Test
    fun tokenize_keepsEnglishBehaviourForAsciiText() {
        assertEquals(listOf("dog", "name", "lambda"), MemoryRelevance.tokenize("My dog's name is lambda").filter { it != "is" })
        assertEquals(listOf("like", "delhi"), MemoryRelevance.tokenize("I like to go to delhi").filter { it != "go" })
    }

    @Test
    fun keywordHits_matchesAcrossAccents() {
        val expanded = MemoryRelevance.expand(MemoryRelevance.tokenize("AÑO"))
        assertEquals(1, MemoryRelevance.keywordHits(expanded, MemoryRelevance.tokenize("Estoy en el año 2026")))
    }

    @Test
    fun keywordHits_expandsSpanishSynonyms() {
        // "vivo" (I live) should reach "ciudad"/"live" group members, and "perro" should match "dog".
        val expanded = MemoryRelevance.expand(MemoryRelevance.tokenize("¿Dónde vivo?"))
        assertTrue(MemoryRelevance.keywordHits(expanded, listOf("vivir", "madrid")) > 0)
        val dogs = MemoryRelevance.expand(MemoryRelevance.tokenize("mi perro"))
        assertTrue(MemoryRelevance.keywordHits(dogs, MemoryRelevance.tokenize("Cooper is my dog")) > 0)
    }

    @Test
    fun cosine_handlesIdenticalOrthogonalZeroAndMismatchedVectors() {
        assertEquals(1f, MemoryRelevance.cosine(floatArrayOf(1f, 0f), floatArrayOf(2f, 0f)), 1e-6f)
        assertEquals(0f, MemoryRelevance.cosine(floatArrayOf(1f, 0f), floatArrayOf(0f, 1f)), 1e-6f)
        assertEquals(0f, MemoryRelevance.cosine(floatArrayOf(0f, 0f), floatArrayOf(1f, 0f)), 1e-6f)
        assertEquals(0f, MemoryRelevance.cosine(floatArrayOf(1f, 0f), floatArrayOf(1f, 0f, 0f)), 1e-6f)
        assertEquals(0f, MemoryRelevance.cosine(floatArrayOf(1f), null), 1e-6f)
    }

    @Test
    fun hybridScore_weightsCosineAt70AndOverlapAt30() {
        assertEquals(0.7 * 0.9 + 0.3 * 1.0, MemoryRelevance.hybridScore(0.9f, 1.0), 1e-6)
        assertEquals(0.3, MemoryRelevance.hybridScore(0f, 1.0), 1e-9)
        assertEquals(0.5, MemoryRelevance.normalizedOverlap(1, 2), 1e-9)
        assertEquals(1.0, MemoryRelevance.normalizedOverlap(5, 2), 1e-9)
    }

    @Test
    fun thresholds_areLowerForLexicalEngine() {
        assertEquals(0.2f, MemoryRelevance.thresholdFor(EmbeddingModels.LEXICAL_ID), 1e-6f)
        assertEquals(0.35f, MemoryRelevance.thresholdFor("potion-multilingual-128m"), 1e-6f)
    }

    @Test
    fun rankBySimilarity_ordersByHybridScoreAndKeepsOnlyPassingEntries() {
        // Scores: a = 0.7*0.99 + 0.3 ~ 0.99, d = 0.7*0.1 + 0.3 = 0.37, b = 0.7*0.5 = 0.35, c dropped.
        val a = entry("a", "Cooper is my dog")         // cosine 0.99, keyword overlap via "dog"
        val b = entry("b", "Unrelated semantic note")  // cosine 0.5, no keyword overlap
        val c = entry("c", "Something else entirely")  // cosine 0.1, no overlap -> dropped
        val d = entry("d", "Owns a pet hamster")       // cosine 0.1, keyword overlap -> kept, boosted above b
        val vectors = mapOf(
            "a" to floatArrayOf(0.9f, 0.1f),
            "b" to floatArrayOf(0.5f, 0.866f),
            "c" to floatArrayOf(0.1f, 0.995f),
            "d" to floatArrayOf(0.1f, 0.995f)
        )
        val queryVector = floatArrayOf(1f, 0f)
        val ranked = MemoryRelevance.rankBySimilarity(
            queryTokens = MemoryRelevance.tokenize("my pet"),
            entries = listOf(c, d, b, a),
            vectors = vectors,
            queryVector = queryVector,
            threshold = 0.35f,
            k = 10
        )
        assertEquals(listOf("a", "d", "b"), ranked.map { it.id })
    }

    @Test
    fun rankBySimilarity_respectsK() {
        val entries = (1..5).map { entry("e$it", "fact $it about dogs") }
        val vectors = entries.associate { it.id to floatArrayOf(1f, 0f) }
        val ranked = MemoryRelevance.rankBySimilarity(
            listOf("dogs"), entries, vectors, floatArrayOf(1f, 0f), threshold = 0.35f, k = 2
        )
        assertEquals(2, ranked.size)
    }

    @Test
    fun foldedPrefixLength_matchesAccentInsensitivelyAndReturnsOriginalOffset() {
        assertEquals(13, MemoryRelevance.foldedPrefixLength("Recuerda que vivo", "recuerda que "))
        // "Acuérdate de que " is 17 original characters; the accented é folds to e.
        assertEquals(17, MemoryRelevance.foldedPrefixLength("Acuérdate de que X", "acuerdate de que "))
        assertEquals(-1, MemoryRelevance.foldedPrefixLength("Recuerdo algo", "recuerda que "))
        assertFalse(MemoryRelevance.foldedPrefixLength("ab", "abc") >= 0)
    }
}
