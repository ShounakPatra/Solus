package com.shounak.localmeshai.memory

import android.content.Context
import com.shounak.localmeshai.rag.embedding.EmbeddingModels
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * Coordinator for managing persistent memories, preferences, and custom instructions.
 * Strictly decoupled from LLM engines. Semantic retrieval uses the document-search embedder via [vectorIndex],
 * and falls back to keyword matching whenever no embedder is available or embedding fails.
 */
class PersistentMemoryManager(
    val context: Context? = null,
    val memoryStore: MemoryStore = PersistentMemoryStore(context),
    private val vectorIndex: MemoryVectorIndex = MemoryVectorIndex.forContext(context)
) {

    val loadState: kotlinx.coroutines.flow.StateFlow<com.shounak.localmeshai.data.StoreLoadState>
        get() = memoryStore.loadState

    suspend fun loadAsync(): com.shounak.localmeshai.data.StoreLoadState {
        val state = memoryStore.loadAsync()
        context?.let { ctx ->
            com.shounak.localmeshai.data.StartupCoordinator.getInstance(ctx).updateMemoryStoreState(state)
        }
        return state
    }

    val memories: kotlinx.coroutines.flow.StateFlow<List<MemoryEntry>> get() = memoryStore.memories

    val totalMemoryCount: Int
        get() = memoryStore.count()

    val activeMemoryCount: Int
        get() = memoryStore.getActive().size

    val lastError: String?
        get() = (memoryStore as? PersistentMemoryStore)?.lastError

    fun getAllMemories(): List<MemoryEntry> {
        return memoryStore.getAll()
    }

    fun getActiveMemories(): List<MemoryEntry> {
        return memoryStore.getActive()
    }

    fun addMemory(
        content: String,
        category: MemoryCategory = MemoryCategory.GENERAL
    ): MemoryEntry? {
        val trimmed = content.trim()
        if (trimmed.isBlank()) return null

        val superseded = findSupersededMemory(trimmed)
        if (superseded != null) {
            val updated = superseded.copy(
                content = trimmed,
                category = category,
                isEnabled = true,
                updatedAt = System.currentTimeMillis()
            )
            val success = memoryStore.update(updated)
            return if (success) updated else null
        }

        val entry = MemoryEntry(
            content = trimmed,
            category = category,
            isEnabled = true
        )
        val added = memoryStore.add(entry)
        return if (added) entry else null
    }

    /**
     * Same-entity supersede by a canonical prefix ("my name is ..."), then by vector similarity.
     * Use [addMemorySemantic] to get the vector check; this sync variant applies the keyword rule only.
     */
    private fun findSupersededMemory(newContent: String): MemoryEntry? {
        val foldedNew = MemoryRelevance.fold(newContent)
        val all = memoryStore.getAll()

        val prefix = when {
            foldedNew.startsWith("my dog's name is ") -> "my dog's name is "
            foldedNew.startsWith("my cat's name is ") -> "my cat's name is "
            foldedNew.startsWith("my name is ") -> "my name is "
            foldedNew.startsWith("my full name is ") -> "my full name is "
            foldedNew.startsWith("call me ") -> "call me "
            foldedNew.startsWith("i live in ") -> "i live in "
            foldedNew.startsWith("i reside in ") -> "i reside in "
            foldedNew.startsWith("my birthday is ") -> "my birthday is "
            foldedNew.startsWith("my car is ") -> "my car is "
            foldedNew.startsWith("my job is ") -> "my job is "
            foldedNew.startsWith("my phone is ") -> "my phone is "
            foldedNew.startsWith("my email is ") -> "my email is "
            foldedNew.startsWith("my age is ") -> "my age is "
            foldedNew.startsWith("i am ") && foldedNew.contains(" years old") -> "i am "
            foldedNew.startsWith("mi nombre es ") -> "mi nombre es "
            foldedNew.startsWith("me llamo ") -> "me llamo "
            foldedNew.startsWith("vivo en ") -> "vivo en "
            foldedNew.startsWith("mi perro se llama ") -> "mi perro se llama "
            foldedNew.startsWith("mi gato se llama ") -> "mi gato se llama "
            else -> null
        }

        if (prefix != null) {
            return all.firstOrNull {
                MemoryRelevance.fold(it.content).startsWith(prefix)
            }
        }
        return null
    }

    /**
     * Like [addMemory], but also treats the new memory as superseding an existing memory in the same
     * category when their embedding cosine is at least [MemoryRelevance.SUPERSEDE_THRESHOLD].
     * Falls back to the keyword rule alone when no embedder is available.
     */
    suspend fun addMemorySemantic(
        content: String,
        category: MemoryCategory = MemoryCategory.GENERAL
    ): MemoryEntry? {
        val trimmed = content.trim()
        if (trimmed.isBlank()) return null

        val candidate = MemoryEntry(content = trimmed, category = category, isEnabled = true)
        val superseded = findSupersededMemory(trimmed) ?: findSemanticSupersededMemory(candidate)
        if (superseded != null) {
            val updated = superseded.copy(
                content = trimmed,
                category = category,
                isEnabled = true,
                updatedAt = System.currentTimeMillis()
            )
            return if (memoryStore.update(updated)) updated else null
        }
        return if (memoryStore.add(candidate)) candidate else null
    }

    private suspend fun findSemanticSupersededMemory(candidate: MemoryEntry): MemoryEntry? {
        val all = memoryStore.getAll()
        val sameCategory = all.filter { it.category == candidate.category }
        if (sameCategory.isEmpty()) return null

        // The candidate's vector is cached under its own id; it is stored with that same id if it is added.
        val set: MemoryVectorIndex.VectorSet? = try {
            vectorIndex.vectorsFor(sameCategory + candidate, all.map { it.id }.toSet() + candidate.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        if (set == null) return null

        val newVector = set.vectors[candidate.id] ?: return null
        return sameCategory
            .map { it to MemoryRelevance.cosine(newVector, set.vectors[it.id]) }
            .filter { it.second >= MemoryRelevance.SUPERSEDE_THRESHOLD }
            .maxByOrNull { it.second }
            ?.first
    }

    fun updateMemory(entry: MemoryEntry): Boolean {
        return memoryStore.update(entry)
    }

    fun deleteMemory(id: String): Boolean {
        return memoryStore.delete(id)
    }

    fun toggleMemory(id: String, enabled: Boolean): Boolean {
        return memoryStore.setEnabled(id, enabled)
    }

    fun clearAllMemories() {
        memoryStore.clearAll()
    }

    /**
     * Formats all active memories into a structured context block for injection into chat prompts.
     * When [query] is provided:
     * - If [query] is a greeting or casual opening, factual memories are NEVER injected to prevent
     *   models from blurting out stored facts unprompted during greetings.
     * - If [query] asks about stored memories, matching memories (or all if open-ended) are included.
     * - For general queries, behavioral instructions are preserved, but facts/preferences are only
     *   injected if they are relevant to the query topic.
     * Returns an empty string if there are no matching or active memories.
     */
    fun formatMemoryContext(query: String = ""): String {
        val active = memoryStore.getActive()
        if (active.isEmpty()) return ""
        val trimmedQuery = query.trim()
        return buildMemoryBlock(
            selectForQuery(trimmedQuery, active) { q, entries -> findRelevantMemories(q, entries) }
        )
    }

    /**
     * Same rules as [formatMemoryContext], but facts are chosen by [relevantMemories] (semantic when an
     * embedder is available, keyword otherwise). Call from a background dispatcher.
     */
    suspend fun formatMemoryContextSemantic(query: String = ""): String {
        val active = memoryStore.getActive()
        if (active.isEmpty()) return ""
        val trimmedQuery = query.trim()
        return buildMemoryBlock(
            selectForQuery(trimmedQuery, active) { q, entries -> relevantMemories(q, entries) }
        )
    }

    /** Chooses which active memories a query should inject. [relevant] picks topic-matching entries. */
    private inline fun selectForQuery(
        trimmedQuery: String,
        active: List<MemoryEntry>,
        relevant: (String, List<MemoryEntry>) -> List<MemoryEntry>
    ): List<MemoryEntry> {
        return if (trimmedQuery.isBlank()) {
            active
        } else if (isGreetingOrChitChat(trimmedQuery)) {
            // For greetings, NEVER inject user facts, preferences, or notes!
            // Only behavioral instructions (e.g. "always reply in Spanish") may apply.
            active.filter { it.category == MemoryCategory.INSTRUCTION }
        } else if (isOpenEndedRecallQuery(trimmedQuery)) {
            active
        } else if (isMemoryRecallQuery(trimmedQuery)) {
            val matched = relevant(trimmedQuery, active)
            if (matched.isNotEmpty()) matched else active
        } else {
            // For general queries, keep instructions and only include facts relevant to the query topic
            val instructions = active.filter { it.category == MemoryCategory.INSTRUCTION }
            val relevantFacts = relevant(
                trimmedQuery,
                active.filter { it.category != MemoryCategory.INSTRUCTION }
            )
            instructions + relevantFacts
        }
    }

    private fun buildMemoryBlock(relevantEntries: List<MemoryEntry>): String {
        if (relevantEntries.isEmpty()) return ""

        val sb = StringBuilder()
        sb.append("[User Memory & Preferences]\n")
        sb.append("The following are persistent memories, facts, and instructions describing the USER chatting with you:\n")
        for (entry in relevantEntries) {
            val label = when (entry.category) {
                MemoryCategory.FACT -> "Fact"
                MemoryCategory.PREFERENCE -> "Preference"
                MemoryCategory.INSTRUCTION -> "Instruction"
                MemoryCategory.GENERAL -> "Note"
            }
            sb.append("- [$label] ${entry.content}\n")
        }
        sb.append("IMPORTANT INSTRUCTIONS FOR ASSISTANT:\n")
        sb.append("1. Identity: You are Solus, a helpful and friendly on-device AI assistant. Never refer to yourself as 'Your' or take 'Your' as your name.\n")
        sb.append("2. Perspective: The facts and preferences above describe the USER, not you. Never claim the user's preferences, memories, or identity as your own.\n")
        sb.append("3. Greetings: When the user simply greets you (e.g. 'hi', 'hello', 'hey'), respond naturally with a brief, friendly greeting. Do NOT list, recite, or blurt out the user's stored memories unprompted during greetings.\n")
        sb.append("4. Relevant Use: Only refer to these stored memories when directly relevant to what the user asks or requests.\n")
        sb.append("5. Remembering Information: When the user asks or tells you to remember, save, or note down any fact, preference, or instruction, acknowledge it warmly and confirm that you have remembered it. Do NOT respond with a generic greeting.\n")
        sb.append("[End of User Memory]")
        return sb.toString()
    }

    /**
     * Automatically extracts potential memory content and category from conversational user messages.
     * Recognizes explicit triggers ("remember that..."), first-person facts ("my dog's name is Cooper", "I live in Berlin"),
     * behavioral instructions ("always reply in German", "from now on, speak in French"), preferences, and topic declarations.
     * Rejects questions and transient chat/greetings.
     */
    fun extractMemoryCandidate(userText: String): Pair<String, MemoryCategory>? {
        val trimmed = userText.trim()
        if (trimmed.length < 4) return null

        val lower = trimmed.lowercase(Locale.ROOT)

        // 1. Explicit triggers (highest priority)
        val explicitTriggers = listOf(
            "can you please remember that ",
            "can you remember that ",
            "can you please remember to ",
            "can you remember to ",
            "can you please remember: ",
            "can you remember: ",
            "can you please remember ",
            "can you remember ",
            "could you please remember that ",
            "could you remember that ",
            "could you please remember: ",
            "could you remember: ",
            "please remember that ",
            "please remember to ",
            "please remember: ",
            "please remember ",
            "always remember that ",
            "always remember to ",
            "always remember: ",
            "always remember ",
            "make sure to remember that ",
            "make sure to remember to ",
            "make sure to remember: ",
            "make sure to remember ",
            "make sure you remember that ",
            "make sure you remember to ",
            "make sure you remember ",
            "don't forget that ",
            "dont forget that ",
            "don't forget to ",
            "dont forget to ",
            "don't forget: ",
            "dont forget: ",
            "don't forget ",
            "dont forget ",
            "keep in mind that ",
            "keep in mind: ",
            "keep in mind ",
            "bear in mind that ",
            "bear in mind: ",
            "bear in mind ",
            "take note that ",
            "take note of ",
            "take note: ",
            "take note ",
            "save this fact: ",
            "save this memory: ",
            "save this: ",
            "save this that ",
            "save this ",
            "save that ",
            "store this fact: ",
            "store this memory: ",
            "store this: ",
            "store this ",
            "store that ",
            "memorize that ",
            "memorize: ",
            "memorize ",
            "record that ",
            "record: ",
            "record ",
            "fyi: ",
            "fyi ",
            "for your information: ",
            "for your information, ",
            "for your information ",
            "just so you know, ",
            "just so you know: ",
            "just so you know ",
            "note that ",
            "note: ",
            "note ",
            "remember that ",
            "remember to ",
            "remember: ",
            "remember "
        )

        for (trigger in explicitTriggers) {
            if (lower.startsWith(trigger)) {
                val extractedRaw = trimmed.substring(trigger.length).trim()
                val cleaned = cleanMemoryContent(extractedRaw) ?: return null
                val category = determineCategory(cleaned)
                return Pair(cleaned, category)
            }
        }

        // 1b. Spanish explicit triggers (accent-insensitive; offsets come from the original text)
        for (trigger in SPANISH_EXPLICIT_TRIGGERS) {
            val consumed = MemoryRelevance.foldedPrefixLength(trimmed, trigger)
            if (consumed > 0) {
                val cleaned = cleanMemoryContent(trimmed.substring(consumed).trim()) ?: return null
                return Pair(cleaned, determineCategory(cleaned))
            }
        }

        // 2. Reject questions and common conversational commands
        if (trimmed.endsWith("?")) return null
        val foldedStart = MemoryRelevance.fold(trimmed).trimStart('¿', '¡', ' ')
        if (SPANISH_NON_MEMORY_STARTERS.any { foldedStart.startsWith(it) }) return null

        val nonMemoryStarters = listOf(
            "what ", "what's ", "whats ", "who ", "who's ", "whos ", "where ", "where's ", "wheres ",
            "when ", "when's ", "whens ", "why ", "why's ", "how ", "how's ", "which ", "whose ", "whom ",
            "is ", "are ", "am i ", "was ", "were ", "do ", "does ", "did ",
            "can you ", "could you ", "would you ", "should you ", "will you ", "shall ",
            "tell me ", "explain ", "describe ", "summarize ", "write ", "generate ",
            "create ", "find ", "search ", "show me ", "give me ", "help me ", "list ",
            "hello", "hi ", "hey", "good morning", "good evening", "good afternoon",
            "thank", "thanks", "ok ", "okay", "bye", "goodbye"
        )
        if (nonMemoryStarters.any { lower.startsWith(it) }) return null

        // 3. Behavioral instructions & rules
        if (lower.startsWith("from now on, ") || lower.startsWith("from now on ")) {
            val prefixLen = if (lower.startsWith("from now on, ")) 13 else 12
            val rule = trimmed.substring(prefixLen).trim().trimStart(',', ':', ' ').trim()
            val cleaned = cleanMemoryContent(rule) ?: return null
            return Pair(cleaned, MemoryCategory.INSTRUCTION)
        }

        if (lower.startsWith("always ") || lower.startsWith("never ") ||
            lower.startsWith("do not ") || lower.startsWith("don't ") || lower.startsWith("dont ")
        ) {
            val cleaned = cleanMemoryContent(trimmed) ?: return null
            return Pair(cleaned, MemoryCategory.INSTRUCTION)
        }

        if (lower.startsWith("reply in ") || lower.startsWith("respond in ") ||
            lower.startsWith("speak in ") || lower.startsWith("answer in ") || lower.startsWith("write in ")
        ) {
            val cleaned = cleanMemoryContent(trimmed) ?: return null
            return Pair(cleaned, MemoryCategory.INSTRUCTION)
        }

        // 3b. Spanish rules, facts and preferences (matched accent-insensitively; content kept as written)
        val foldedTrimmed = MemoryRelevance.fold(trimmed)
        if (foldedTrimmed.startsWith("de ahora en adelante")) {
            val consumed = MemoryRelevance.foldedPrefixLength(trimmed, "de ahora en adelante")
            if (consumed > 0) {
                val rule = trimmed.substring(consumed).trim().trimStart(',', ':', ' ').trim()
                val cleaned = cleanMemoryContent(rule) ?: return null
                return Pair(cleaned, MemoryCategory.INSTRUCTION)
            }
        }
        if (SPANISH_INSTRUCTION_STARTERS.any { foldedTrimmed.startsWith(it) }) {
            val cleaned = cleanMemoryContent(trimmed) ?: return null
            return Pair(cleaned, MemoryCategory.INSTRUCTION)
        }
        if (SPANISH_FACT_STARTERS.any { foldedTrimmed.startsWith(it) }) {
            val cleaned = cleanMemoryContent(trimmed) ?: return null
            return Pair(cleaned, MemoryCategory.FACT)
        }
        if (SPANISH_PREFERENCE_STARTERS.any { foldedTrimmed.startsWith(it) }) {
            val cleaned = cleanMemoryContent(trimmed) ?: return null
            return Pair(cleaned, MemoryCategory.PREFERENCE)
        }

        // 4. First-person facts & attributes
        // "My [noun...] is/are/was [value...]"
        val myPattern = Regex("""^my\s+([a-zA-Z0-9'’\s]{2,30}?)\s+(?:is|are|was)\s+(.+)$""", RegexOption.IGNORE_CASE)
        val myMatch = myPattern.matchEntire(trimmed)
        if (myMatch != null) {
            val noun = myMatch.groupValues[1].lowercase(Locale.ROOT).trim()
            val value = myMatch.groupValues[2].trim()
            val ignoredNouns = setOf("question", "doubt", "problem", "issue", "concern", "thought", "point")
            if (noun !in ignoredNouns && value.isNotBlank()) {
                val cleaned = cleanMemoryContent(trimmed) ?: return null
                val category = if (noun.contains("favorite") || noun.contains("favourite") || noun.contains("preferred")) {
                    MemoryCategory.PREFERENCE
                } else {
                    MemoryCategory.FACT
                }
                return Pair(cleaned, category)
            }
        }

        // "I am / I'm [state/profession/age...]"
        val iAmPattern = Regex("""^(?:i\s+am|i'm|im)\s+(.+)$""", RegexOption.IGNORE_CASE)
        val iAmMatch = iAmPattern.matchEntire(trimmed)
        if (iAmMatch != null) {
            val predicate = iAmMatch.groupValues[1].trim()
            val lowerPred = predicate.lowercase(Locale.ROOT)
            val transientStates = setOf(
                "happy", "sad", "tired", "ready", "fine", "ok", "okay", "here", "back", "bored",
                "done", "sorry", "listening", "confused", "good", "bad", "hungry", "sleepy", "busy",
                "testing", "just testing", "looking", "trying", "wondering", "asking", "thinking", "curious"
            )
            val firstWord = lowerPred.substringBefore(" ")
            if (lowerPred !in transientStates && firstWord !in transientStates) {
                val cleaned = cleanMemoryContent(trimmed) ?: return null
                return Pair(cleaned, MemoryCategory.FACT)
            }
        }

        // "I live in / reside in / come from / am from"
        val locationPattern = Regex("""^(?:i\s+(?:live|reside|come)\s+from|i\s+(?:live|reside)\s+in|i\s+am\s+from|i'm\s+from)\s+(.+)$""", RegexOption.IGNORE_CASE)
        if (locationPattern.matches(trimmed)) {
            val cleaned = cleanMemoryContent(trimmed) ?: return null
            return Pair(cleaned, MemoryCategory.FACT)
        }

        // "I work at / work as / work in / study at"
        val workStudyPattern = Regex("""^i\s+(?:work|study)\s+(?:at|as|in|for)\s+(.+)$""", RegexOption.IGNORE_CASE)
        if (workStudyPattern.matches(trimmed)) {
            val cleaned = cleanMemoryContent(trimmed) ?: return null
            return Pair(cleaned, MemoryCategory.FACT)
        }

        // "I have a/an [pet/item] named/called [name]" or "I have [noun]"
        val iHavePattern = Regex("""^i\s+have\s+(?:a |an )?(.+)$""", RegexOption.IGNORE_CASE)
        val iHaveMatch = iHavePattern.matchEntire(trimmed)
        if (iHaveMatch != null) {
            val rest = iHaveMatch.groupValues[1].trim().lowercase(Locale.ROOT)
            val ignoredHave = listOf("question", "problem", "doubt", "idea", "hunch", "to go", "no idea")
            if (ignoredHave.none { rest.startsWith(it) }) {
                val cleaned = cleanMemoryContent(trimmed) ?: return null
                return Pair(cleaned, MemoryCategory.FACT)
            }
        }

        // "Call me [name]" / "You can call me [name]" / "Please call me [name]"
        val callMePattern = Regex("""^(?:you\s+can\s+call\s+me|please\s+call\s+me|call\s+me|refer\s+to\s+me\s+as)\s+(.+)$""", RegexOption.IGNORE_CASE)
        val callMeMatch = callMePattern.matchEntire(trimmed)
        if (callMeMatch != null) {
            val name = callMeMatch.groupValues[1].trim()
            val cleanedName = cleanMemoryContent(name) ?: return null
            return Pair("Call me $cleanedName", MemoryCategory.FACT)
        }

        // Entity relationship assertions: "[Name] is my [relation/pet/possession]"
        val entityRelPattern = Regex("""^([a-zA-Z0-9_\s]{2,25}?)\s+is\s+my\s+([a-zA-Z0-9_\s]+)$""", RegexOption.IGNORE_CASE)
        val entityMatch = entityRelPattern.matchEntire(trimmed)
        if (entityMatch != null) {
            val subject = entityMatch.groupValues[1].trim()
            val lowerSubj = subject.lowercase(Locale.ROOT)
            val pronouns = setOf("this", "that", "it", "here", "there", "what", "which", "he", "she", "they", "we", "who")
            if (lowerSubj !in pronouns) {
                val cleaned = cleanMemoryContent(trimmed) ?: return null
                return Pair(cleaned, MemoryCategory.FACT)
            }
        }

        // 5. First-person preferences
        val prefPattern = Regex("""^i\s+(?:prefer|like|love|dislike|hate|don't like|dont like)\s+(.+)$""", RegexOption.IGNORE_CASE)
        val prefMatch = prefPattern.matchEntire(trimmed)
        if (prefMatch != null) {
            val target = prefMatch.groupValues[1].trim().lowercase(Locale.ROOT)
            val trivial = setOf("it", "this", "that", "them", "you", "to ask")
            if (target !in trivial) {
                val cleaned = cleanMemoryContent(trimmed) ?: return null
                return Pair(cleaned, MemoryCategory.PREFERENCE)
            }
        }

        // 6. Topic declarations: "The topic is [X]" or "The project is [X]"
        val topicPattern = Regex("""^the\s+(?:topic|subject|project|app)\s+is\s+(.+)$""", RegexOption.IGNORE_CASE)
        if (topicPattern.matches(trimmed)) {
            val cleaned = cleanMemoryContent(trimmed) ?: return null
            return Pair(cleaned, MemoryCategory.GENERAL)
        }

        return null
    }

    private fun cleanMemoryContent(raw: String): String? {
        var text = raw.trim()
            .trimStart(':', '-', ' ', '\t', '"', '\'', '“', '”')
            .trimEnd('.', '!', '?', ';', ',', '"', '\'', '“', '”')
            .trim()

        if (text.lowercase(Locale.ROOT).startsWith("that ")) {
            text = text.substring(5).trim()
        }

        if (text.length < 3) return null

        return text.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString() }
    }

    private fun determineCategory(content: String): MemoryCategory {
        val lower = content.lowercase(Locale.ROOT)
        val folded = MemoryRelevance.fold(content)
        return when {
            lower.contains("prefer") ||
            lower.contains("favorite") ||
            lower.contains("favourite") ||
            lower.startsWith("i like ") ||
            lower.startsWith("i love ") ||
            lower.startsWith("i dislike ") ||
            lower.startsWith("i hate ") ||
            lower.startsWith("i don't like ") ||
            lower.startsWith("i dont like ") ||
            SPANISH_PREFERENCE_STARTERS.any { folded.startsWith(it) } ||
            folded.contains("favorit") -> MemoryCategory.PREFERENCE

            lower.startsWith("always ") ||
            lower.startsWith("never ") ||
            lower.startsWith("do not ") ||
            lower.startsWith("don't ") ||
            lower.startsWith("dont ") ||
            lower.startsWith("speak in ") ||
            lower.startsWith("reply in ") ||
            lower.startsWith("respond in ") ||
            lower.startsWith("answer in ") ||
            lower.startsWith("write in ") ||
            lower.startsWith("format ") ||
            lower.contains("bullet point") ||
            lower.contains("concise") ||
            SPANISH_INSTRUCTION_STARTERS.any { folded.startsWith(it) } -> MemoryCategory.INSTRUCTION

            lower.startsWith("my ") ||
            lower.startsWith("i am ") ||
            lower.startsWith("i'm ") ||
            lower.startsWith("im ") ||
            lower.startsWith("i live ") ||
            lower.startsWith("i work ") ||
            lower.startsWith("i study ") ||
            lower.startsWith("i have ") ||
            lower.startsWith("call me ") ||
            lower.contains(" is my ") ||
            lower.contains(" are my ") ||
            lower.contains(" is named ") ||
            lower.contains("'s name is ") ||
            SPANISH_FACT_STARTERS.any { folded.startsWith(it) } -> MemoryCategory.FACT

            else -> MemoryCategory.GENERAL
        }
    }

    /**
     * Converts a first-person user statement into a natural second-person phrasing.
     * E.g. "My dog name is lambda" -> "your dog name is lambda"
     *      "I love to eat ice-cream" -> "you love to eat ice-cream"
     */
    fun toSecondPerson(text: String): String {
        var result = text.trim()
        if (result.isBlank()) return ""

        result = result.replace(Regex("""\b(?:i\s+am|i'm|im)\b""", RegexOption.IGNORE_CASE), "you are")
        result = result.replace(Regex("""\bmy\b""", RegexOption.IGNORE_CASE), "your")
        result = result.replace(Regex("""\bmine\b""", RegexOption.IGNORE_CASE), "yours")
        result = result.replace(Regex("""\bmyself\b""", RegexOption.IGNORE_CASE), "yourself")
        result = result.replace(Regex("""\bme\b""", RegexOption.IGNORE_CASE), "you")
        result = result.replace(Regex("""\bi\b""", RegexOption.IGNORE_CASE), "you")

        return result.replaceFirstChar { it.lowercase(Locale.ROOT) }
    }

    /**
     * Formats a friendly confirmation message acknowledging that a memory or instruction has been recorded.
     */
    fun formatConfirmationMessage(rawContent: String, category: MemoryCategory): String {
        val trimmed = rawContent.trim()
        val secondPerson = toSecondPerson(trimmed)
        return when {
            category == MemoryCategory.INSTRUCTION -> {
                val cleanedInstruction = trimmed.trimStart().replaceFirstChar { it.lowercase(Locale.ROOT) }
                if (cleanedInstruction.startsWith("to ")) {
                    "Got it! I will remember $cleanedInstruction."
                } else {
                    "Got it! I will remember to $cleanedInstruction."
                }
            }
            secondPerson.startsWith("call you", ignoreCase = true) -> {
                "Got it! I will remember to $secondPerson."
            }
            else -> {
                "Got it! I will remember that $secondPerson."
            }
        }
    }

    fun isGreetingOrChitChat(text: String): Boolean {
        if (text.isBlank()) return false
        val lower = MemoryRelevance.fold(text).trim().trimStart('¿', '¡', ' ')
            .removeSuffix("!").removeSuffix(".").removeSuffix("?").trim()
        val exactGreetings = setOf(
            "hi", "hello", "hey", "hii", "heyy", "hiii", "yo", "sup",
            "what's up", "whats up", "what's new", "whats new",
            "howdy", "how are you", "how are you doing", "how r u",
            "good morning", "good evening", "good afternoon", "good day",
            "greetings", "hey there", "hello there", "hi there",
            "ok", "okay", "cool", "thanks", "thank you",
            // Spanish (accent-folded)
            "hola", "buenos dias", "buenas", "buenas tardes", "buenas noches", "buen dia",
            "que tal", "hola que tal", "como estas", "saludos", "gracias", "muchas gracias", "vale"
        )
        if (lower in exactGreetings) return true
        val starters = listOf(
            "hi ", "hello ", "hey ", "howdy ", "good morning ", "good afternoon ", "good evening ", "greetings ",
            "hola ", "buenos dias ", "buenas tardes ", "buenas noches ", "saludos "
        )
        return starters.any { lower.startsWith(it) } && lower.length < 30
    }

    fun isOpenEndedRecallQuery(query: String): Boolean {
        if (query.isBlank()) return false
        val lower = MemoryRelevance.fold(query).trim()
        val openRecallTriggers = listOf(
            "what do you know about me",
            "what do you remember about me",
            "what do you remember",
            "what did i tell you to remember",
            "what are my memories",
            "what memories do you have",
            "tell me what you know about me",
            "tell me about myself",
            "what have you stored about me",
            "show my memories",
            "list my memories",
            // Spanish (accent-folded)
            "que sabes de mi",
            "que recuerdas de mi",
            "que sabes sobre mi",
            "que recuerdas sobre mi",
            "hablame de mi",
            "que memorias tienes",
            "muestra mis memorias",
            "lista mis memorias",
            "que te dije"
        )
        return openRecallTriggers.any { lower.contains(it) }
    }

    fun isMemoryRecallQuery(query: String): Boolean {
        if (query.isBlank()) return false
        val lower = MemoryRelevance.fold(query).trim()
        val queryStarters = listOf(
            "what things i like", "what things do i like", "what food i like", "what foods i like",
            "what do i like", "what i like", "what do i love", "what i love",
            "what do i prefer", "what i prefer", "what is my preference", "what are my preferences",
            "what do i eat", "what i eat", "what do i drink", "what i drink",
            "what is my name", "what's my name", "whats my name", "who am i",
            "where do i live", "where do i reside", "where do i work",
            "where do i like to go", "where i like to go", "where do i like", "where i like",
            "where do i go", "where do i travel",
            "what is my dog", "what's my dog", "what is my cat", "what's my cat",
            "what do you know about me", "what do you remember about me",
            "what did i tell you to remember", "what did i tell you", "what did i say earlier",
            "do you remember what i", "do you know what i", "tell me what i like", "tell me about myself",
            // Spanish (accent-folded)
            "que me gusta", "que cosas me gustan", "que comida me gusta", "que comidas me gustan",
            "que bebidas me gustan", "que prefiero", "cuales son mis preferencias",
            "cual es mi nombre", "como me llamo", "donde vivo", "donde trabajo", "quien soy",
            "que sabes de mi", "que recuerdas de mi"
        )
        return queryStarters.any { lower.startsWith(it) || lower.contains(it) }
    }

    /** Keyword-only matching (Unicode-aware, accent-folded, synonym-expanded). Entries with overlap > 0, best first. */
    fun findRelevantMemories(query: String, entries: List<MemoryEntry>): List<MemoryEntry> {
        if (query.trim().length < 3 || entries.isEmpty()) return emptyList()

        val queryKeywords = MemoryRelevance.tokenize(query, MemoryRelevance.QUERY_STOP_WORDS)
        if (queryKeywords.isEmpty()) return emptyList()

        val expandedQuery = MemoryRelevance.expand(queryKeywords)

        return entries.mapNotNull { entry ->
            val overlap = MemoryRelevance.keywordHits(
                expandedQuery,
                MemoryRelevance.tokenize(entry.content, MemoryRelevance.QUERY_STOP_WORDS)
            )
            if (overlap > 0) entry to overlap else null
        }.sortedByDescending { it.second }.map { it.first }
    }

    /**
     * Hybrid memory retrieval: 0.7 * cosine + 0.3 * keyword overlap with the active document-search embedder.
     * Keeps entries with cosine >= 0.35 (0.2 for the lexical engine) or any keyword overlap, returns the top [k].
     * Falls back to [findRelevantMemories] (top [k]) when no embedder is available or embedding fails.
     * Blank queries return an empty list. Call from a background dispatcher.
     */
    suspend fun relevantMemories(query: String, entries: List<MemoryEntry>, k: Int = 6): List<MemoryEntry> {
        val trimmed = query.trim()
        if (trimmed.length < 3 || entries.isEmpty() || k <= 0) return emptyList()

        val semantic: List<MemoryEntry>? = try {
            val universeIds = memoryStore.getAll().map { it.id }.toSet() + entries.map { it.id }
            val set = vectorIndex.vectorsFor(entries, universeIds)
            if (set == null) {
                null
            } else {
                val queryVector = withContext(Dispatchers.Default) { set.engine.embedQuery(trimmed) }
                MemoryRelevance.rankBySimilarity(
                    queryTokens = MemoryRelevance.tokenize(trimmed, MemoryRelevance.QUERY_STOP_WORDS),
                    entries = entries,
                    vectors = set.vectors,
                    queryVector = queryVector,
                    threshold = MemoryRelevance.thresholdFor(set.engine.algorithmId),
                    k = k
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }

        return semantic ?: findRelevantMemories(trimmed, entries).take(k)
    }

    /** Label for the embedder behind [relevantMemories], e.g. "Semantic search: potion-multilingual-128M" or "Keyword search". */
    suspend fun searchEngineLabel(): String {
        val engine = vectorIndex.activeEngine() ?: return "Keyword search"
        if (engine.algorithmId == EmbeddingModels.LEXICAL_ID) return "Keyword search"
        val name = EmbeddingModels.find(engine.algorithmId)?.displayName ?: engine.algorithmId
        return "Semantic search: $name"
    }

    /**
     * Answers questions about the user's stored memories, facts, and preferences (e.g. "what I like to eat",
     * "what is my dog's name", "where do I live", "what is my favorite food").
     * Returns a clear, natural second-person answer if a matching memory is found.
     */
    fun findAnswerForUserQuery(query: String): String? {
        if (query.trim().length < 3) return null
        val active = memoryStore.getActive()
        if (active.isEmpty()) return null

        val answerStopWords = MemoryRelevance.QUERY_STOP_WORDS - setOf("in", "on", "at", "for", "and", "or")
        val queryKeywords = MemoryRelevance.tokenize(query, answerStopWords)

        if (queryKeywords.isEmpty()) return null

        val expandedQuery = MemoryRelevance.expand(queryKeywords)

        val matches = active.mapNotNull { entry ->
            val overlap = MemoryRelevance.keywordHits(
                expandedQuery,
                MemoryRelevance.tokenize(entry.content, answerStopWords)
            )
            if (overlap > 0) entry to overlap else null
        }.sortedByDescending { it.second }

        if (matches.isEmpty()) return null

        val topScore = matches.first().second
        val topMatches = matches.filter { it.second == topScore }.take(3)
        val descriptions = if (topMatches.size == 1) {
            toSecondPerson(topMatches.first().first.content)
        } else {
            topMatches.joinToString(" and ") { toSecondPerson(it.first.content) }
        }

        return "Based on what you told me, $descriptions."
    }

    companion object {
        /** Spanish explicit "remember this" triggers, accent-folded. Longer phrases first. */
        private val SPANISH_EXPLICIT_TRIGGERS = listOf(
            "recuerda que ", "recuerda: ", "recuerda ",
            "acuérdate de que ", "acuerdate de que ", "acuérdate de ", "acuerdate de ",
            "no olvides que ", "no olvides ",
            "guarda esto: ", "guarda que ", "anota que ", "apunta que ",
            "ten en cuenta que "
        ).map { MemoryRelevance.fold(it) }

        /** Spanish messages that are questions, greetings or commands, never memories (accent-folded). */
        private val SPANISH_NON_MEMORY_STARTERS = listOf(
            "que ", "quien", "cual", "cuales", "donde", "cuando", "como ", "por que", "puedes ", "podrias ",
            "hola", "buenos dias", "buenas", "gracias", "adios", "dime ", "explicame ", "escribe ", "crea ",
            "busca ", "muestrame ", "dame ", "ayudame ", "cuentame "
        )

        /** Spanish rules and standing instructions (accent-folded). */
        private val SPANISH_INSTRUCTION_STARTERS = listOf(
            "siempre ", "nunca ", "no hagas ", "responde en ", "responde siempre ", "contesta en ", "habla en "
        )

        /** Spanish first-person facts (accent-folded). */
        private val SPANISH_FACT_STARTERS = listOf(
            "mi nombre es ", "me llamo ", "vivo en ", "trabajo en ", "trabajo como ", "estudio en ",
            "tengo un ", "tengo una ", "mi perro se llama ", "mi gato se llama "
        )

        /** Spanish first-person preferences (accent-folded). */
        private val SPANISH_PREFERENCE_STARTERS = listOf(
            "me gusta ", "me gustan ", "me encanta ", "me encantan ", "no me gusta ", "prefiero "
        )

        @Volatile
        private var INSTANCE: PersistentMemoryManager? = null

        fun getInstance(context: Context): PersistentMemoryManager {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: PersistentMemoryManager(
                    context = context.applicationContext,
                    memoryStore = PersistentMemoryStore(context.applicationContext)
                ).also { INSTANCE = it }
            }
        }
    }
}
