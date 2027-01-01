package com.shounak.localmeshai.utils

import org.junit.Assert.assertEquals
import org.junit.Test

class ModelOutputSanitizerControlTokensTest {
    @Test
    fun controlTokensAreHidden() {
        assertEquals("Hi there", ModelOutputSanitizer.clean("Hi there<|eot_id|>"))
        assertEquals("Hi there", ModelOutputSanitizer.clean("Hi there<|eom_id|>"))
        assertEquals("Hi", ModelOutputSanitizer.clean("<|reserved_special_token_7|>Hi"))
    }

    @Test
    fun toolCallAfterPythonTagIsDroppedWithItsPayload() {
        val raw = """<|python_tag|>{"name": "web_search", "parameters": {"query": "whats up"}}"""
        assertEquals("", ModelOutputSanitizer.clean(raw))
        assertEquals("Let me check.", ModelOutputSanitizer.clean("Let me check.<|python_tag|>web_search.call(query=\"x\")"))
    }

    @Test
    fun partialControlTokenIsHeldBackWhileStreaming() {
        assertEquals("Hello", ModelOutputSanitizer.holdIncompleteSpecialToken("Hello<|pyth"))
        assertEquals("Hello<", ModelOutputSanitizer.holdIncompleteSpecialToken("Hello<"))
        assertEquals("a <b", ModelOutputSanitizer.holdIncompleteSpecialToken("a <b"))
        assertEquals("1 < 2 done", ModelOutputSanitizer.holdIncompleteSpecialToken("1 < 2 done"))
    }
}
