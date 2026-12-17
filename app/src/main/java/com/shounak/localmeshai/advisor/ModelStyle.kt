package com.shounak.localmeshai.advisor

import com.shounak.localmeshai.models.ModelInfo
import com.shounak.localmeshai.models.ModelTask

/**
 * Style tags detected from a model's display name and file name. Pure Kotlin, no Android types.
 * Declaration order is the priority order used by [detect].
 */
enum class ModelStyle(val label: String, private val tokens: List<String>) {
    Abliterated("Abliterated", listOf("abliterat")),
    Heretic("Heretic", listOf("heretic")),
    Uncensored("Uncensored", listOf("uncensored", "unfiltered", "nsfw")),
    Reasoning("Reasoning", listOf("reason", "thinking", "-r1", "_r1", " r1")),
    Coder("Coder", listOf("coder", "code")),
    Distill("Distill", listOf("distill")),
    Base("Base", listOf("-base", "_base", " base", "-pt", "_pt")),
    Instruct("Instruct", listOf("instruct", "-it", "_it", " it", "chat", "-sft"));

    companion object {
        /**
         * Styles whose tokens appear in [text] (case-insensitive substring match). Empty when none match.
         * No task fallback here; [detect] adds that for models.
         */
        fun detectFromText(text: String): Set<ModelStyle> {
            val haystack = text.lowercase()
            return ModelStyle.entries
                .filter { style -> style.tokens.any { haystack.contains(it) } }
                .toSet()
        }

        /**
         * Substring match on lowercase `name + " " + fileName`. Description is deliberately ignored.
         * When nothing matches, chat or unknown-task models count as [Instruct]; other tasks get none.
         */
        fun detect(model: ModelInfo): Set<ModelStyle> {
            val matched = detectFromText(model.name + " " + model.fileName)
            if (matched.isNotEmpty()) return matched

            val task = model.bundle?.capabilities?.task ?: model.downloadSpec?.capabilities?.task
            return if (task == null || task == ModelTask.Chat) setOf(Instruct) else emptySet()
        }
    }
}
