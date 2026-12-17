package com.shounak.localmeshai.memory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PersistentMemoryManagerSpanishTest {

    private fun manager() = PersistentMemoryManager(context = null, memoryStore = PersistentMemoryStore(null))

    @Test
    fun greetings_inSpanishAreChitChat() {
        val m = manager()
        assertTrue(m.isGreetingOrChitChat("hola"))
        assertTrue(m.isGreetingOrChitChat("Buenos días"))
        assertTrue(m.isGreetingOrChitChat("¡Hola!"))
        assertTrue(m.isGreetingOrChitChat("buenas tardes"))
        assertFalse(m.isGreetingOrChitChat("¿Dónde vivo?"))
    }

    @Test
    fun recallQueries_inSpanishAreDetected() {
        val m = manager()
        assertTrue(m.isMemoryRecallQuery("¿Qué me gusta comer?"))
        assertTrue(m.isMemoryRecallQuery("¿Dónde vivo?"))
        assertTrue(m.isMemoryRecallQuery("¿Cómo me llamo?"))
        assertFalse(m.isMemoryRecallQuery("¿Cuál es la capital de Francia?"))
    }

    @Test
    fun openEndedRecall_inSpanishIsDetected() {
        val m = manager()
        assertTrue(m.isOpenEndedRecallQuery("¿Qué sabes de mí?"))
        assertTrue(m.isOpenEndedRecallQuery("qué recuerdas de mí"))
        assertTrue(m.isOpenEndedRecallQuery("Qué te dije?"))
        assertFalse(m.isOpenEndedRecallQuery("¿Qué hora es?"))
    }

    @Test
    fun extraction_recognisesSpanishExplicitTriggers() {
        val m = manager()

        val fact = m.extractMemoryCandidate("Recuerda que vivo en Madrid")
        assertEquals("Vivo en Madrid", fact?.first)
        assertEquals(MemoryCategory.FACT, fact?.second)

        val pref = m.extractMemoryCandidate("Recuerda que me gusta el café")
        assertEquals("Me gusta el café", pref?.first)
        assertEquals(MemoryCategory.PREFERENCE, pref?.second)

        val accented = m.extractMemoryCandidate("Acuérdate de que mi perro se llama Cooper")
        assertEquals("Mi perro se llama Cooper", accented?.first)
        assertEquals(MemoryCategory.FACT, accented?.second)
    }

    @Test
    fun extraction_recognisesSpanishStatementsAndRules() {
        val m = manager()

        val name = m.extractMemoryCandidate("Mi nombre es Ana")
        assertEquals("Mi nombre es Ana", name?.first)
        assertEquals(MemoryCategory.FACT, name?.second)

        val call = m.extractMemoryCandidate("Me llamo Ana")
        assertEquals(MemoryCategory.FACT, call?.second)

        val instruction = m.extractMemoryCandidate("Siempre responde en francés")
        assertEquals("Siempre responde en francés", instruction?.first)
        assertEquals(MemoryCategory.INSTRUCTION, instruction?.second)

        val rule = m.extractMemoryCandidate("De ahora en adelante, responde en español")
        assertEquals("Responde en español", rule?.first)
        assertEquals(MemoryCategory.INSTRUCTION, rule?.second)

        val like = m.extractMemoryCandidate("Me gusta el café")
        assertEquals("Me gusta el café", like?.first)
        assertEquals(MemoryCategory.PREFERENCE, like?.second)
    }

    @Test
    fun extraction_ignoresSpanishQuestionsAndGreetings() {
        val m = manager()
        assertNull(m.extractMemoryCandidate("¿Qué sabes de mí?"))
        assertNull(m.extractMemoryCandidate("Hola"))
        assertNull(m.extractMemoryCandidate("Buenos días"))
        assertNull(m.extractMemoryCandidate("Dime una broma"))
    }

    @Test
    fun englishExtractionIsUnchangedByOrAfterSpanishSupport() {
        val m = manager()
        assertEquals("I live in Berlin", m.extractMemoryCandidate("I live in Berlin")?.first)
        assertNull(m.extractMemoryCandidate("What is the capital of France?"))
    }

    @Test
    fun formatContext_greetingInSpanishInjectsOnlyInstructions() {
        val store = PersistentMemoryStore(null)
        val m = PersistentMemoryManager(context = null, memoryStore = store)
        m.addMemory("Vivo en Madrid", MemoryCategory.FACT)
        m.addMemory("Siempre responde en francés", MemoryCategory.INSTRUCTION)

        val context = m.formatMemoryContext("hola")
        assertTrue(context.contains("Siempre responde en francés"))
        assertFalse(context.contains("Madrid"))
    }

    @Test
    fun formatContext_spanishRecallFindsAccentedMemory() {
        val m = manager()
        m.addMemory("Vivo en Madrid", MemoryCategory.FACT)
        m.addMemory("Me gusta el café", MemoryCategory.PREFERENCE)

        val context = m.formatMemoryContext("¿Dónde vivo?")
        assertTrue(context.contains("Vivo en Madrid"))
        assertFalse(context.contains("café"))
    }

    @Test
    fun formatContext_spanishKeywordMatchIgnoresAccents() {
        val m = manager()
        m.addMemory("Trabajo en la empresa Señor Sol", MemoryCategory.FACT)
        // "senor" without the tilde still matches "Señor" because both fold to the same token.
        assertEquals(1, m.findRelevantMemories("senor sol", m.getAllMemories()).size)
    }
}
