package com.shounak.localmeshai.ai

import com.shounak.localmeshai.features.ContextBudgets
import java.text.NumberFormat
import java.util.Locale

internal class ContextCapacityException(
    val contextWindow: Int,
    val promptTokens: Int,
    message: String = PortableHistoryBudget.formatContextLimitWarning(contextWindow)
) : IllegalArgumentException(message)

/**
 * Enforces hard pre-inference context window budgets across all backends (GGUF, LiteRT-LM,
 * ONNX, Candle, MediaPipe) so `promptTokens + outputReserve <= contextWindow`.
 */
internal object PortableHistoryBudget {
    const val MIN_OUTPUT_RESERVE = 128

    sealed interface BudgetResult {
        data class Fit(
            val messages: List<Pair<String, String>>?,
            val prompt: String,
            val outputReserve: Int,
            val promptTokens: Int,
            val droppedTurns: Int,
            val trimmedRagChunks: Int,
            val shrunkReserve: Boolean
        ) : BudgetResult

        data class ExceedsContextLimit(
            val contextWindow: Int,
            val promptTokens: Int,
            val minOutputReserve: Int,
            val warningMessage: String
        ) : BudgetResult
    }

    fun outputTokenReserve(contextWindow: Int, requestedOutputTokens: Int): Int {
        val safeCtx = contextWindow.coerceAtLeast(MIN_OUTPUT_RESERVE + 1)
        val requested = if (requestedOutputTokens > 0) requestedOutputTokens else 1024
        return minOf(requested, maxOf(MIN_OUTPUT_RESERVE, safeCtx / 4))
    }

    fun formatContextLimitWarning(contextWindow: Int): String {
        val formatted = NumberFormat.getIntegerInstance(Locale.US).format(contextWindow.coerceAtLeast(1))
        return "This message is too long for the model's $formatted-token context window. Shorten it or switch to a larger-context model."
    }

    /** Remove complete old exchanges; preserve system instructions and the current user turn. */
    fun dropOldestTurn(turns: List<Pair<String, String>>): List<Pair<String, String>>? {
        val users = turns.indices.filter { turns[it].first == "user" }
        if (users.size < 2) return null
        return turns.filterIndexed { index, turn -> turn.first == "system" || index !in users[0] until users[1] }
    }

    /** Drops the oldest "User: ... / Assistant: ..." turn from a flat plain-text prompt, preserving any system/memory prefix. */
    fun dropOldestPlainTurn(prompt: String): String? {
        val firstUser = Regex("(?m)^User:\\s").find(prompt) ?: return null
        val secondUser = Regex("(?m)^User:\\s").find(prompt, firstUser.range.last + 1) ?: return null
        val prefix = prompt.substring(0, firstUser.range.first)
        val remainder = prompt.substring(secondUser.range.first)
        return prefix + remainder
    }

    /** Drops the lowest-ranked (last) RAG chunk from `[Relevant Document Context]...[End of Document Context]`. */
    fun trimLowestRankedRagChunk(text: String): String? {
        val header = "[Relevant Document Context]"
        val footer = "[End of Document Context]"
        val ctxStart = text.indexOf(header)
        if (ctxStart < 0) return null
        val ctxEnd = text.indexOf(footer, ctxStart)
        if (ctxEnd < 0) return null

        val chunkMarker = "--- Document:"
        val firstChunk = text.indexOf(chunkMarker, ctxStart)
        if (firstChunk < 0 || firstChunk >= ctxEnd) return null
        val lastChunk = text.lastIndexOf(chunkMarker, ctxEnd)
        if (lastChunk < firstChunk) return null

        if (lastChunk > firstChunk) {
            var eraseFrom = lastChunk
            while (eraseFrom > firstChunk && (text[eraseFrom - 1] == '\n' || text[eraseFrom - 1] == '\r')) {
                eraseFrom--
            }
            val before = text.substring(0, eraseFrom)
            val after = text.substring(ctxEnd)
            return if (before.endsWith('\n')) before + after else "$before\n$after"
        }

        // Only one chunk remains: drop the RAG wrapper and instruction block cleanly, preserving user query.
        var blockEnd = ctxEnd + footer.length
        val instrIdx = text.indexOf("Instruction: Use the document context above", blockEnd)
        if (instrIdx >= 0) {
            val afterInstr = text.indexOf("\n\n", instrIdx)
            if (afterInstr >= 0) {
                blockEnd = afterInstr + 2
            }
        } else {
            while (blockEnd < text.length && (text[blockEnd] == '\n' || text[blockEnd] == '\r')) {
                blockEnd++
            }
        }
        return text.removeRange(ctxStart, blockEnd)
    }

    /** Shrinks an inline `--- ATTACHED DOCUMENT: ... ---` excerpt down to [maxBodyChars]. */
    fun trimAttachedDocument(text: String, maxBodyChars: Int): String? {
        val headerIdx = text.indexOf("--- ATTACHED DOCUMENT:")
        if (headerIdx < 0) return null
        val lineEnd = text.indexOf('\n', headerIdx)
        if (lineEnd < 0) return null
        val bodyStart = lineEnd + 1
        val endMarker = "\n--- END ATTACHED DOCUMENT ---"
        val bodyEnd = text.indexOf(endMarker, bodyStart)
        if (bodyEnd < 0 || bodyEnd - bodyStart <= maxBodyChars) return null
        val safeCut = (bodyStart + maxBodyChars.coerceAtLeast(0)).coerceAtMost(bodyEnd)
        val replacement = if (maxBodyChars <= 0) {
            "\n[Document excerpt omitted due to context capacity]"
        } else {
            "\n[Document excerpt limited by context capacity]"
        }
        return text.substring(0, safeCut) + replacement + text.substring(bodyEnd)
    }

    fun defaultTokenEstimate(messages: List<Pair<String, String>>?, prompt: String): Int {
        if (!messages.isNullOrEmpty()) {
            // Account for chat template framing overhead (~8 tokens per turn).
            return messages.sumOf { (role, content) ->
                ContextBudgets.estimate(role) + ContextBudgets.estimate(content) + 8
            } + 8
        }
        return if (prompt.isBlank()) 0 else ContextBudgets.estimate(prompt) + 8
    }

    fun enforce(
        contextWindow: Int,
        requestedOutputTokens: Int,
        messages: List<Pair<String, String>>?,
        prompt: String,
        priorSessionTokens: Int = 0,
        minOutputReserve: Int = MIN_OUTPUT_RESERVE,
        tokenCounter: (List<Pair<String, String>>?, String) -> Int = ::defaultTokenEstimate
    ): BudgetResult {
        val effectiveContext = contextWindow.coerceAtLeast(minOutputReserve + 1)
        val effectiveMinReserve = minOutputReserve.coerceIn(1, effectiveContext - 1)
        var reserve = outputTokenReserve(effectiveContext, requestedOutputTokens).coerceAtLeast(effectiveMinReserve)
        var currentMessages = messages
        var currentPrompt = prompt
        var droppedTurns = 0
        var trimmedRagChunks = 0

        fun countTokens(): Int = priorSessionTokens.coerceAtLeast(0) + tokenCounter(currentMessages, currentPrompt)

        var promptTokens = countTokens()

        // Step 1: Drop the oldest conversation turns first.
        while (promptTokens + reserve > effectiveContext) {
            if (currentMessages != null) {
                val trimmed = dropOldestTurn(currentMessages) ?: break
                currentMessages = trimmed
                droppedTurns++
                promptTokens = countTokens()
            } else {
                val trimmed = dropOldestPlainTurn(currentPrompt) ?: break
                currentPrompt = trimmed
                droppedTurns++
                promptTokens = countTokens()
            }
        }

        // Step 2: Trim lower-ranked RAG chunks (and attached document excerpts if still over budget).
        fun applyToLatestUserContent(transform: (String) -> String?): Boolean {
            if (currentMessages != null) {
                val msgs = currentMessages!!.toMutableList()
                val targetIdx = msgs.indexOfLast { it.first == "user" }.takeIf { it >= 0 }
                    ?: msgs.lastIndex.takeIf { it >= 0 }
                    ?: return false
                val updated = transform(msgs[targetIdx].second) ?: return false
                msgs[targetIdx] = msgs[targetIdx].first to updated
                currentMessages = msgs
                return true
            }
            val updated = transform(currentPrompt) ?: return false
            currentPrompt = updated
            return true
        }

        while (promptTokens + reserve > effectiveContext) {
            if (!applyToLatestUserContent(::trimLowestRankedRagChunk)) break
            trimmedRagChunks++
            promptTokens = countTokens()
        }

        if (promptTokens + reserve > effectiveContext) {
            var docCap = (currentMessages?.lastOrNull { it.first == "user" }?.second ?: currentPrompt).length / 2
            while (promptTokens + reserve > effectiveContext) {
                if (!applyToLatestUserContent { trimAttachedDocument(it, docCap) }) break
                trimmedRagChunks++
                promptTokens = countTokens()
                if (docCap == 0) break
                docCap = if (docCap > 256) docCap / 2 else 0
            }
        }

        // Step 3: Shrink output reserve down to the safe floor (128 tokens) if needed.
        var shrunkReserve = false
        if (promptTokens + reserve > effectiveContext && reserve > effectiveMinReserve) {
            if (promptTokens + effectiveMinReserve <= effectiveContext) {
                reserve = (effectiveContext - promptTokens).coerceIn(effectiveMinReserve, reserve)
                shrunkReserve = true
            } else {
                reserve = effectiveMinReserve
                shrunkReserve = true
            }
        }

        // Step 4: If single current turn + system prompt still exceeds contextWindow - 128, return clean inline limit result.
        if (promptTokens + effectiveMinReserve > effectiveContext) {
            return BudgetResult.ExceedsContextLimit(
                contextWindow = effectiveContext,
                promptTokens = promptTokens,
                minOutputReserve = effectiveMinReserve,
                warningMessage = formatContextLimitWarning(effectiveContext)
            )
        }

        return BudgetResult.Fit(
            messages = currentMessages,
            prompt = currentPrompt,
            outputReserve = reserve,
            promptTokens = promptTokens,
            droppedTurns = droppedTurns,
            trimmedRagChunks = trimmedRagChunks,
            shrunkReserve = shrunkReserve
        )
    }
}
