package com.shounak.localmeshai.ai.tts

import com.shounak.localmeshai.ai.hub.HubFile
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MmsTtsVoicesTest {

    private val vocab = """{" ": 27, "7": 0, "a": 1, "h": 19, "l": 35, "o": 41, "ñ": 42}"""
    private val tokConfig = """{"add_blank": true, "normalize": true, "pad_token": "7", "is_uroman": false, "phonemize": false}"""

    @Test
    fun `encode lowercases, drops unknown characters and interleaves blanks`() {
        val tok = MmsTokenizer.parse(vocab, tokConfig)
        // "Hola!" -> h o l a ("!" is not in the vocabulary), blanks (pad 0) around every id.
        assertArrayEquals(longArrayOf(0, 19, 0, 41, 0, 35, 0, 1, 0), tok.encode("Hola!"))
    }

    @Test
    fun `encode keeps non-ascii vocabulary characters`() {
        val tok = MmsTokenizer.parse(vocab, """{"add_blank": false, "normalize": true, "pad_token": "7"}""")
        assertArrayEquals(longArrayOf(42, 1), tok.encode("Ña"))
    }

    @Test
    fun `language code is read from the repo name`() {
        assertEquals("spa", MmsTtsVoices.languageFromRepo("Xenova/mms-tts-spa"))
        assertEquals("ind", MmsTtsVoices.languageFromRepo("souba67/mms-tts-ind-ONNX"))
        assertEquals("tur", MmsTtsVoices.languageFromRepo("payam1394/traxlate-mms-tts-tur"))
        assertEquals("", MmsTtsVoices.languageFromRepo("someone/other-voice"))
    }

    @Test
    fun `candidate prefers the int8 model and needs vocab and tokenizer config`() {
        val files = listOf(
            HubFile("onnx/model.onnx", 114_000_000L),
            HubFile("onnx/model_quantized.onnx", 38_000_000L),
            HubFile("vocab.json", 497L),
            HubFile("tokenizer_config.json", 650L),
            HubFile("config.json", 1_656L)
        )
        val voice = MmsTtsVoices.candidate("Xenova/mms-tts-spa", files)
        assertNotNull(voice)
        assertEquals("onnx/model_quantized.onnx", voice!!.model.relativeUrl)
        assertEquals(MmsTtsVoices.MODEL_LOCAL_NAME, voice.model.localName)
        assertEquals("spa", voice.languageCode)

        assertNull(MmsTtsVoices.candidate("x/mms-tts-spa", files.filterNot { it.path == "vocab.json" }))
    }

    @Test
    fun `uroman and phonemizer tokenizers are rejected`() {
        assertTrue(MmsTtsVoices.tokenizerUsable(tokConfig))
        assertFalse(MmsTtsVoices.tokenizerUsable("""{"is_uroman": true}"""))
        assertFalse(MmsTtsVoices.tokenizerUsable("""{"phonemize": true}"""))
        assertFalse(MmsTtsVoices.tokenizerUsable("not json"))
    }

    @Test
    fun `saved hub voice round-trips through json`() {
        val voice = MmsTtsVoices.SPANISH
        assertEquals(voice, MmsTtsVoices.fromJson(MmsTtsVoices.toJson(voice)))
    }
}
