package com.shounak.localmeshai.advisor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelStyleTextTest {

    @Test
    fun detectFromTextMatchesTokensCaseInsensitively() {
        val styles = ModelStyle.detectFromText("Org/Qwen2.5-CODER-Abliterated")
        assertTrue(styles.contains(ModelStyle.Abliterated))
        assertTrue(styles.contains(ModelStyle.Coder))
    }

    @Test
    fun detectFromTextReturnsEmptyWhenNothingMatches() {
        assertEquals(emptySet<ModelStyle>(), ModelStyle.detectFromText("plain-model"))
    }
}
