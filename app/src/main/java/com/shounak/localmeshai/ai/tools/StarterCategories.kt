package com.shounak.localmeshai.ai.tools

/** A group of starter profiles. [label] starts with an emoji and is shown as is in the UI. */
data class StarterCategory(val id: String, val label: String, val description: String)

/** The fixed list of starter profile categories, in display order. Pure Kotlin so JVM tests can use it. */
object StarterCategories {
    /** Category of a profile file that does not name one, for example an older exported profile. */
    const val DEFAULT = "work"

    val ALL: List<StarterCategory> = listOf(
        StarterCategory("work", "💼 Work & Writing", "Writing, proofreading, translating, summaries and email."),
        StarterCategory("code", "💻 Programming", "Code review and help for Android, web, Python and the shell."),
        StarterCategory("learn", "🎓 Learning", "Explanations, study help, research and language practice."),
        StarterCategory("maker", "🔧 Maker & Hardware", "Arduino, Bluetooth LE sensors and electronics math."),
        StarterCategory("creative", "🎨 Creative", "Stories, scripts, image prompts and song lyrics."),
        StarterCategory("daily", "🏠 Everyday", "Cooking, fitness and trip planning.")
    )

    fun find(id: String): StarterCategory? = ALL.firstOrNull { it.id == id }

    fun isValid(id: String): Boolean = find(id) != null

    /** Position in [ALL]; unknown ids sort last. */
    fun indexOf(id: String): Int = ALL.indexOfFirst { it.id == id }.let { if (it < 0) ALL.size else it }
}
