package com.shounak.localmeshai.ai.tts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PiperLocalImportTest {

    private val spanishConfig = """
        {
          "audio": {"sample_rate": 22050},
          "espeak": {"voice": "es-419"},
          "phoneme_type": "espeak",
          "phoneme_id_map": {"_": [0], "^": [1], "$": [2], "a": [14]}
        }
    """.trimIndent()

    @Test
    fun `a folder with one model and its matching config is valid`() {
        val result = PiperLocalImport.validateFolder(
            listOf("es_MX-claude-high.onnx", "es_MX-claude-high.onnx.json", "MODEL_CARD.md")
        )

        val valid = result as PiperLocalImport.Validation.Valid
        assertEquals("es_MX-claude-high.onnx", valid.selection.onnxSource)
        assertEquals("es_MX-claude-high.onnx.json", valid.selection.configSource)
    }

    @Test
    fun `name matching is case-insensitive`() {
        val result = PiperLocalImport.validateFolder(listOf("Voice.ONNX", "voice.onnx.JSON"))

        assertTrue(result is PiperLocalImport.Validation.Valid)
    }

    @Test
    fun `a folder with no model is rejected`() {
        val result = PiperLocalImport.validateFolder(listOf("readme.txt", "voice.onnx.json"))

        val invalid = result as PiperLocalImport.Validation.Invalid
        assertTrue(invalid.message.contains("No .onnx model"))
    }

    @Test
    fun `a folder with two models is rejected`() {
        val result = PiperLocalImport.validateFolder(
            listOf("a.onnx", "a.onnx.json", "b.onnx", "b.onnx.json")
        )

        val invalid = result as PiperLocalImport.Validation.Invalid
        assertTrue(invalid.message.contains("exactly one"))
    }

    @Test
    fun `a model without its config is rejected`() {
        val result = PiperLocalImport.validateFolder(listOf("voice.onnx"))

        val invalid = result as PiperLocalImport.Validation.Invalid
        assertEquals(
            "Missing voice.onnx.json next to voice.onnx. Piper voices need both files.",
            invalid.message
        )
    }

    @Test
    fun `a config with a different name is not accepted as the pair`() {
        val result = PiperLocalImport.validateFolder(listOf("voice.onnx", "other.onnx.json"))

        assertTrue(result is PiperLocalImport.Validation.Invalid)
    }

    @Test
    fun `a Spanish espeak config is accepted`() {
        assertNull(PiperLocalImport.configRejection(spanishConfig))
    }

    @Test
    fun `an English config is rejected with the Spanish-only message`() {
        val english = spanishConfig.replace("es-419", "en-us")

        assertEquals(PiperLocalImport.LANGUAGE_REJECTION, PiperLocalImport.configRejection(english))
        assertEquals("Only Spanish Piper voices are supported for now", PiperLocalImport.LANGUAGE_REJECTION)
    }

    @Test
    fun `a config without espeak voice is rejected`() {
        val noVoice = spanishConfig.replace("\"espeak\": {\"voice\": \"es-419\"},", "")

        assertEquals(PiperLocalImport.LANGUAGE_REJECTION, PiperLocalImport.configRejection(noVoice))
    }

    @Test
    fun `a non-espeak phoneme config is rejected`() {
        val textPhonemes = spanishConfig.replace("\"phoneme_type\": \"espeak\"", "\"phoneme_type\": \"text\"")

        assertEquals(
            "Only Piper voices with espeak phonemes are supported.",
            PiperLocalImport.configRejection(textPhonemes)
        )
    }

    @Test
    fun `broken JSON gives a readable rejection`() {
        val message = PiperLocalImport.configRejection("{ not json")

        assertTrue(message.orEmpty().contains("JSON"))
    }
}
