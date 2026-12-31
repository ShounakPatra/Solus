package com.shounak.localmeshai.ai

import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.ThinkingConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiteRtConversationSafelyTest {

    @Test
    fun `keeps extraContext before stripping it so Jinja templates requiring enable_thinking succeed`() {
        val initial = ConversationConfig(
            maxOutputToken = 512,
            thinkingConfig = ThinkingConfig(enableThinking = true),
            extraContext = mapOf("enable_thinking" to true),
            prefillPrefaceOnInit = true
        )

        val seen = mutableListOf<ConversationConfig>()
        val result = createLiteRtConversationWithRetries(
            config = initial,
            tag = "LiteRtConversationSafelyTest",
            onFallbackAttempt = { _, _ -> }
        ) { cfg ->
            seen += cfg
            if (cfg.thinkingConfig != null) {
                throw IllegalStateException("ThinkingConfig unsupported on backend")
            }
            if (!cfg.extraContext.containsKey("enable_thinking")) {
                throw IllegalStateException("INTERNAL: Failed to apply template: undefined value (in template:165)")
            }
            "ok-conversation"
        }

        assertEquals("ok-conversation", result)
        assertEquals(2, seen.size)
        assertTrue(seen[1].extraContext.containsKey("enable_thinking"))
    }

    @Test
    fun `falls back cleanly when empty extraContext fails template evaluation`() {
        val initial = ConversationConfig(maxOutputToken = 256)
        val candidates = buildLiteRtConversationCandidates(initial)
        assertFalse(candidates.first().extraContext.containsKey("enable_thinking"))
        assertTrue(candidates.any { it.extraContext["enable_thinking"] == false })
    }

    @Test
    fun `tracks whether winning candidate actually kept prefillPrefaceOnInit`() {
        val initial = ConversationConfig(maxOutputToken = 512, prefillPrefaceOnInit = true)
        val prefilledResult = createLiteRtConversationWithRetries(
            config = initial,
            tag = "LiteRtConversationSafelyTest",
            onFallbackAttempt = { _, _ -> }
        ) { cfg -> cfg.prefillPrefaceOnInit }
        assertTrue(prefilledResult)

        val fallbackResult = createLiteRtConversationWithRetries(
            config = initial,
            tag = "LiteRtConversationSafelyTest",
            onFallbackAttempt = { _, _ -> }
        ) { cfg ->
            if (cfg.prefillPrefaceOnInit) throw IllegalStateException("prefill unsupported")
            cfg.prefillPrefaceOnInit
        }
        assertFalse(fallbackResult)
    }
}
