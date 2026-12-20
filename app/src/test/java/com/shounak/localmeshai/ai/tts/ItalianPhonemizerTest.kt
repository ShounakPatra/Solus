package com.shounak.localmeshai.ai.tts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ItalianPhonemizerTest {

    @Test
    fun `soft c and g, gli and gn`() {
        assertTrue(ItalianPhonemizer.wordToIpa("ciao").startsWith("tʃ"))
        assertTrue(ItalianPhonemizer.wordToIpa("figlio").contains("ʎ"))
        assertTrue(ItalianPhonemizer.wordToIpa("gnocchi").startsWith("ɲ"))
        assertTrue(ItalianPhonemizer.wordToIpa("scena").startsWith("ʃ"))
        assertTrue(ItalianPhonemizer.wordToIpa("chiesa").startsWith("k"))
    }

    @Test
    fun `stress falls on the penultimate vowel or the written accent`() {
        assertEquals("kˈasa".replace("ˈ", "").length, ItalianPhonemizer.wordToIpa("casa").replace("ˈ", "").length)
        assertTrue(ItalianPhonemizer.wordToIpa("casa").contains("ˈ"))
        val citta = ItalianPhonemizer.wordToIpa("città")
        assertTrue(citta.endsWith("ˈa"))
    }

    @Test
    fun `sentence output is not empty`() {
        assertTrue(ItalianPhonemizer.phonemize("Ciao! Sono Solus, il tuo assistente.").isNotBlank())
    }

    @Test
    fun `language menu order`() {
        assertEquals(
            listOf("English", "Español", "Português", "Français", "Deutsch", "Italiano", "Other languages"),
            ReadAloudLanguage.menu.map { it.label }
        )
        assertEquals(ReadAloudLanguage.SPANISH, ReadAloudLanguage.fromMmsCode("spa"))
        assertEquals(ReadAloudLanguage.ITALIAN, ReadAloudLanguage.fromFamily("it"))
    }
}
