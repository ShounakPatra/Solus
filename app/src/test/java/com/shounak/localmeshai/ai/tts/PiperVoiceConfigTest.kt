package com.shounak.localmeshai.ai.tts

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class PiperVoiceConfigTest {

    private val sampleJson = """
        {
          "audio": {"sample_rate": 22050},
          "espeak": {"voice": "es-419"},
          "inference": {"noise_scale": 0.667, "length_scale": 1, "noise_w": 0.8},
          "phoneme_type": "espeak",
          "phoneme_id_map": {
            "_": [0],
            "^": [1],
            "${'$'}": [2],
            " ": [3],
            "a": [14],
            "b": [15, 16],
            "ɡ": [66]
          },
          "num_speakers": 1
        }
    """.trimIndent()

    @Test
    fun `parses audio rate, espeak voice, inference scales and the id map`() {
        val config = PiperVoiceConfig.parse(sampleJson)

        assertEquals(22050, config.sampleRate)
        assertEquals("es-419", config.espeakVoice)
        assertEquals("espeak", config.phonemeType)
        assertEquals(0.667f, config.noiseScale, 1e-6f)
        assertEquals(1f, config.lengthScale, 1e-6f)
        assertEquals(0.8f, config.noiseW, 1e-6f)
        assertEquals(1, config.numSpeakers)
        assertArrayEquals(longArrayOf(14L), config.phonemeIdMap.getValue("a"))
        assertArrayEquals(longArrayOf(15L, 16L), config.phonemeIdMap.getValue("b"))
        assertArrayEquals(longArrayOf(66L), config.phonemeIdMap.getValue("ɡ"))
    }

    @Test
    fun `rejects config without audio section or id map`() {
        try {
            PiperVoiceConfig.parse("""{"espeak": {"voice": "es-419"}, "phoneme_id_map": {"a": [1]}}""")
            fail("expected missing audio section to be rejected")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message.orEmpty().contains("audio"))
        }
        try {
            PiperVoiceConfig.parse("""{"audio": {"sample_rate": 22050}}""")
            fail("expected missing phoneme_id_map to be rejected")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message.orEmpty().contains("phoneme_id_map"))
        }
    }

    @Test
    fun `rejects text that is not JSON`() {
        try {
            PiperVoiceConfig.parse("not json at all")
            fail("expected invalid JSON to be rejected")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message.orEmpty().contains("JSON"))
        }
    }

    private val idMap: Map<String, LongArray> = mapOf(
        "_" to longArrayOf(0L),
        "^" to longArrayOf(1L),
        "$" to longArrayOf(2L),
        "a" to longArrayOf(14L),
        "b" to longArrayOf(15L, 16L)
    )

    @Test
    fun `encodes BOS, then phoneme and pad pairs, then EOS`() {
        val ids = PiperPhonemeEncoder.encode("ab", idMap)

        assertArrayEquals(longArrayOf(1L, 14L, 0L, 15L, 16L, 0L, 2L), ids)
    }

    @Test
    fun `skips characters that are not in the id map together with their pad`() {
        val ids = PiperPhonemeEncoder.encode("a?b!", idMap)

        assertArrayEquals(longArrayOf(1L, 14L, 0L, 15L, 16L, 0L, 2L), ids)
    }

    @Test
    fun `empty phoneme string encodes to BOS and EOS only`() {
        assertArrayEquals(longArrayOf(1L, 2L), PiperPhonemeEncoder.encode("", idMap))
    }

    @Test
    fun `encodes a symbol outside the BMP as one code point`() {
        val map = idMap + mapOf("\uD835\uDC00" to longArrayOf(99L))

        val ids = PiperPhonemeEncoder.encode("\uD835\uDC00", map)

        assertArrayEquals(longArrayOf(1L, 99L, 0L, 2L), ids)
    }

    @Test
    fun `missing BOS or EOS entries are simply omitted`() {
        val map = idMap - setOf("^", "$")

        assertArrayEquals(longArrayOf(14L, 0L), PiperPhonemeEncoder.encode("a", map))
    }

    @Test
    fun `sentence splitting keeps punctuation and drops blanks`() {
        val parts = PiperTtsEngine.splitSentences("Hola, mundo.  ¿Cómo estás?   ")

        assertEquals(listOf("Hola, mundo.", "¿Cómo estás?"), parts)
        assertNull(PiperTtsEngine.splitSentences("   ").firstOrNull())
    }

    @Test
    fun `joinWithPauses inserts a short gap between clips only`() {
        val joined = PiperTtsEngine.joinWithPauses(
            listOf(floatArrayOf(0.5f), floatArrayOf(-0.5f)),
            sampleRate = 600
        )

        // sampleRate / 6 = 100 zero samples between the two clips
        assertEquals(102, joined.size)
        assertEquals(0.5f, joined[0], 0f)
        assertEquals(0f, joined[1], 0f)
        assertEquals(-0.5f, joined[101], 0f)
    }
}
