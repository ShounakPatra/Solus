package com.shounak.localmeshai.ai.tools

/** Only skip schemas when the entire latest user message is a greeting. */
internal object ToolTurnPolicy {
    private val greetings = setOf(
        "hi", "hi there", "hello", "hello there", "hey", "hey there",
        "yo", "sup", "howdy", "greetings",
        "good morning", "good afternoon", "good evening"
    )

    fun needsTools(messages: List<Pair<String, String>>): Boolean {
        val latest = messages.lastOrNull { it.first == "user" }?.second ?: return true
        val normalized = latest
            .trim()
            .trimEnd('!', '.', '?', ',', ' ')
            .replace(Regex("""\s+"""), " ")
            .lowercase(java.util.Locale.ROOT)
        return normalized !in greetings
    }
}
