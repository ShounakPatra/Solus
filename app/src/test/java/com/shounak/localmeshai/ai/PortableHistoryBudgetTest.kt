package com.shounak.localmeshai.ai

import com.shounak.localmeshai.utils.ErrorClassifier
import kotlinx.coroutines.CancellationException
import org.junit.Assert.*
import org.junit.Test
import java.io.FileNotFoundException

class PortableHistoryBudgetTest {
    @Test fun dropsCompleteExchangeAndPreservesInstructionsAndLatestUser() {
        val turns = listOf("system" to "rules", "user" to "old", "assistant" to "answer", "user" to "new")
        val trimmed = PortableHistoryBudget.dropOldestTurn(turns)!!
        assertEquals(listOf(turns[0], turns[3]), trimmed)
        assertNull(PortableHistoryBudget.dropOldestTurn(trimmed))
    }

    @Test fun issue44DropsOldTurnsAndTrimsRagChunksBeforeShrinkingReserve() {
        val ragChunk1 = "--- Document: \"guide.pdf\" (Section #1, Match heuristic: 92%) ---\nTop relevant section."
        val ragChunk2 = "--- Document: \"guide.pdf\" (Section #2, Match heuristic: 54%) ---\nLower ranked filler section."
        val currentUserWithRag = """
            [Relevant Document Context]
            $ragChunk1

            $ragChunk2

            [End of Document Context]

            Instruction: Use the document context above to answer the user's question accurately.

            Summarize section 1.
        """.trimIndent()

        val turns = listOf(
            "system" to "You are Solus.",
            "user" to "old question",
            "assistant" to "old answer",
            "user" to currentUserWithRag
        )

        // Simulate deterministic token counts:
        // full turns = 2585 tokens; after dropping old turn = 1700; after dropping lowest RAG chunk = 1500
        val result = PortableHistoryBudget.enforce(
            contextWindow = 2048,
            requestedOutputTokens = 512,
            messages = turns,
            prompt = "",
            tokenCounter = { msgs, _ ->
                val list = msgs.orEmpty()
                when {
                    list.size > 2 -> 2585
                    list.last().second.contains("Lower ranked filler section") -> 1700
                    else -> 1500
                }
            }
        )

        assertTrue(result is PortableHistoryBudget.BudgetResult.Fit)
        val fit = result as PortableHistoryBudget.BudgetResult.Fit
        assertEquals(1, fit.droppedTurns)
        assertEquals(1, fit.trimmedRagChunks)
        assertEquals(512, fit.outputReserve)
        assertFalse(fit.shrunkReserve)
        assertTrue(fit.promptTokens + fit.outputReserve <= 2048)
        val fitMessages = requireNotNull(fit.messages)
        assertTrue(fitMessages.last().second.contains("Top relevant section"))
        assertFalse(fitMessages.last().second.contains("Lower ranked filler section"))
    }

    @Test fun issue44ShrinksOutputReserveDownTo128BeforeFailing() {
        val turns = listOf(
            "system" to "You are Solus.",
            "user" to "Single long prompt"
        )
        // 1900 prompt tokens + 512 reserve = 2412 > 2048, but 1900 + 128 = 2028 <= 2048
        val result = PortableHistoryBudget.enforce(
            contextWindow = 2048,
            requestedOutputTokens = 512,
            messages = turns,
            prompt = "",
            tokenCounter = { _, _ -> 1900 }
        )

        assertTrue(result is PortableHistoryBudget.BudgetResult.Fit)
        val fit = result as PortableHistoryBudget.BudgetResult.Fit
        assertTrue(fit.shrunkReserve)
        assertEquals(148, fit.outputReserve)
        assertTrue(fit.promptTokens + fit.outputReserve <= 2048)
    }

    @Test fun issue44SingleTurnExceedingContextMinus128ReturnsCleanInlineWarning() {
        val turns = listOf(
            "system" to "You are Solus.",
            "user" to "Single massive user prompt"
        )
        // Exact Issue #44 numbers: promptTokens = 2585, outputReserve = 512, contextWindow = 2048
        val result = PortableHistoryBudget.enforce(
            contextWindow = 2048,
            requestedOutputTokens = 512,
            messages = turns,
            prompt = "",
            tokenCounter = { _, _ -> 2585 }
        )

        assertTrue(result is PortableHistoryBudget.BudgetResult.ExceedsContextLimit)
        val limit = result as PortableHistoryBudget.BudgetResult.ExceedsContextLimit
        assertEquals(2048, limit.contextWindow)
        assertEquals(2585, limit.promptTokens)
        assertEquals(128, limit.minOutputReserve)
        assertEquals(
            "This message is too long for the model's 2,048-token context window. Shorten it or switch to a larger-context model.",
            limit.warningMessage
        )
        assertTrue(ErrorClassifier.isRecoverableInlineError(message = limit.warningMessage))
    }

    @Test fun recoverableInlineErrorsAreExcludedFromCrashReporting() {
        assertTrue(ErrorClassifier.isRecoverableInlineError(ContextCapacityException(2048, 2585)))
        assertTrue(
            ErrorClassifier.isRecoverableInlineError(
                LlamaExecutionException("Context capacity exceeded", LlamaFailureCategory.ContextCapacityExceeded, -7)
            )
        )
        assertTrue(ErrorClassifier.isRecoverableInlineError(CancellationException("Stopped by user")))
        assertTrue(
            ErrorClassifier.isRecoverableInlineError(
                LlamaExecutionException("Stopped", LlamaFailureCategory.UserStopped, 1)
            )
        )
        assertTrue(ErrorClassifier.isRecoverableInlineError(FileNotFoundException("Model file not found")))
        assertTrue(ErrorClassifier.isRecoverableInlineError(message = "No model selected"))

        assertFalse(ErrorClassifier.isRecoverableInlineError(IllegalStateException("Vulkan device lost during decode")))
        assertFalse(ErrorClassifier.isRecoverableInlineError(message = "SIGSEGV in libsolus_llama.so"))
    }
}
