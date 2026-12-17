package com.shounak.localmeshai.memory

import com.shounak.localmeshai.rag.embedding.EmbeddingModels
import java.text.Normalizer
import java.util.Locale
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Android-free scoring helpers for persistent memory retrieval.
 *
 * - Tokens are Unicode letter/digit runs, lowercased with [Locale.ROOT] and accent-folded
 *   (NFD, combining marks removed), so "año" matches "ano" and "ñ" is not split apart.
 * - Hybrid score = 0.7 * cosine + 0.3 * normalized keyword overlap.
 */
internal object MemoryRelevance {

    const val SEMANTIC_THRESHOLD = 0.35f
    const val LEXICAL_THRESHOLD = 0.2f
    const val SUPERSEDE_THRESHOLD = 0.88f
    const val SEMANTIC_WEIGHT = 0.7
    const val KEYWORD_WEIGHT = 0.3

    private val COMBINING_MARKS = Regex("\\p{Mn}+")
    private val TOKEN_SPLIT = Regex("[^\\p{L}\\p{N}]+")

    private val ANSWER_STOP_WORDS: Set<String> = setOf(
        "what", "is", "my", "i", "do", "to", "the", "a", "an", "can", "you",
        "tell", "me", "how", "who", "where", "when", "why", "are", "about",
        "remember", "know", "recall", "say", "said",
        // Spanish function words (accent-folded)
        "que", "donde", "cual", "cuales", "como", "quien", "cuando", "sobre", "los", "las",
        "del", "por", "con", "una", "para", "sabes", "recuerdas", "dije", "tienes"
    )

    /** Stop words for query and memory keyword matching. */
    val QUERY_STOP_WORDS: Set<String> = ANSWER_STOP_WORDS + setOf("in", "on", "at", "for", "and", "or")

    private val SYNONYM_GROUPS: List<Set<String>> = listOf(
        setOf("eat", "food", "foods", "eating", "dish", "dishes", "meal", "meals", "snack", "snacks",
            "comer", "comida", "comidas", "plato", "platos", "cena", "almuerzo", "desayuno"),
        setOf("drink", "drinks", "drinking", "beverage", "beverages", "beber", "bebida", "bebidas"),
        setOf("like", "likes", "love", "loves", "prefer", "prefers", "preference", "preferences", "favorite", "favourite",
            "gusta", "gustan", "gusto", "encanta", "encantan", "prefiero", "preferido", "favorito", "favorita", "preferencias"),
        setOf("live", "lives", "living", "reside", "resides", "stay", "stays", "city", "country", "home", "town",
            "vivo", "vives", "vive", "vivir", "ciudad", "pais", "casa"),
        setOf("name", "names", "called", "call", "nombre", "llamo", "llama"),
        setOf("dog", "dogs", "puppy", "puppies", "cat", "cats", "kitten", "kittens", "pet", "pets",
            "perro", "perros", "gato", "gatos", "mascota", "mascotas"),
        setOf("work", "job", "profession", "career", "company", "occupation",
            "trabajo", "trabajar", "empleo", "profesion", "empresa"),
        setOf("go", "going", "visit", "visiting", "travel", "traveling", "trip", "destination", "place", "places", "tour", "touring",
            "viajar", "viaje", "lugar", "lugares", "visitar")
    )

    /** Lowercases with [Locale.ROOT] and strips accents: "Año" -> "ano", "Niño" -> "nino". */
    fun fold(text: String): String =
        Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD).replace(COMBINING_MARKS, "")

    /** Unicode-aware, accent-folded keyword tokens longer than two characters, minus [stop]. */
    fun tokenize(text: String, stop: Set<String> = QUERY_STOP_WORDS): List<String> =
        fold(text).split(TOKEN_SPLIT).filter { it.length > 2 && it !in stop }

    fun expand(words: Collection<String>): Set<String> {
        val expanded = words.toMutableSet()
        for (word in words) {
            for (group in SYNONYM_GROUPS) {
                if (word in group) expanded.addAll(group)
            }
        }
        return expanded
    }

    /** Number of expanded query terms that also occur in the expanded content terms. */
    fun keywordHits(expandedQuery: Set<String>, contentTokens: Collection<String>): Int {
        val expandedContent = expand(contentTokens)
        return expandedQuery.count { it in expandedContent }
    }

    /** Hits divided by the number of distinct query keywords, capped at 1. */
    fun normalizedOverlap(hits: Int, distinctQueryKeywords: Int): Double {
        if (distinctQueryKeywords <= 0 || hits <= 0) return 0.0
        return min(1.0, hits.toDouble() / distinctQueryKeywords)
    }

    fun cosine(a: FloatArray?, b: FloatArray?): Float {
        if (a == null || b == null || a.isEmpty() || a.size != b.size) return 0f
        var dot = 0.0
        var normA = 0.0
        var normB = 0.0
        for (i in a.indices) {
            val x = a[i].toDouble()
            val y = b[i].toDouble()
            dot += x * y
            normA += x * x
            normB += y * y
        }
        val denom = sqrt(normA) * sqrt(normB)
        if (denom <= 1e-12) return 0f
        return (dot / denom).toFloat().coerceIn(-1f, 1f)
    }

    fun hybridScore(cosine: Float, overlap: Double): Double =
        SEMANTIC_WEIGHT * cosine + KEYWORD_WEIGHT * overlap

    /** Minimum raw cosine for the active embedder. The lexical hashing engine scores lower by design. */
    fun thresholdFor(algorithmId: String): Float =
        if (algorithmId == EmbeddingModels.LEXICAL_ID) LEXICAL_THRESHOLD else SEMANTIC_THRESHOLD

    /** Scores entries against the query and keeps the top [k] that pass cosine threshold or keyword overlap. */
    fun rankBySimilarity(
        queryTokens: List<String>,
        entries: List<MemoryEntry>,
        vectors: Map<String, FloatArray>,
        queryVector: FloatArray,
        threshold: Float,
        k: Int
    ): List<MemoryEntry> {
        if (k <= 0 || queryTokens.isEmpty() && queryVector.isEmpty()) return emptyList()
        val distinctKeywords = queryTokens.distinct().size
        val expandedQuery = expand(queryTokens)
        return entries.mapNotNull { entry ->
            val cos = cosine(queryVector, vectors[entry.id])
            val hits = keywordHits(expandedQuery, tokenize(entry.content))
            if (cos >= threshold || hits > 0) {
                Triple(entry, cos, hybridScore(cos, normalizedOverlap(hits, distinctKeywords)))
            } else {
                null
            }
        }
            .sortedWith(compareByDescending<Triple<MemoryEntry, Float, Double>> { it.third }.thenByDescending { it.second })
            .take(k)
            .map { it.first }
    }

    /**
     * Returns how many characters of [original] spell [foldedPrefix] once case and accents are ignored,
     * or -1 when it does not start with that prefix. Lets callers slice the original text safely.
     */
    fun foldedPrefixLength(original: String, foldedPrefix: String): Int {
        var prefixIndex = 0
        var originalIndex = 0
        while (prefixIndex < foldedPrefix.length) {
            if (originalIndex >= original.length) return -1
            val folded = fold(original[originalIndex].toString())
            originalIndex++
            for (ch in folded) {
                if (prefixIndex >= foldedPrefix.length || foldedPrefix[prefixIndex] != ch) return -1
                prefixIndex++
            }
        }
        return originalIndex
    }
}
