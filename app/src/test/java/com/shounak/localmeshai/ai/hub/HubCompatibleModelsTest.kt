package com.shounak.localmeshai.ai.hub

import com.shounak.localmeshai.ai.voice.VoiceModelCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HubCompatibleModelsTest {

    private fun file(path: String, size: Long = 1_000L) = HubFile(path, size)

    /** Files of onnx-community/whisper-base (quantized family plus fp32). */
    private val whisperBaseLayout = listOf(
        file("onnx/encoder_model.onnx", 90_000_000L),
        file("onnx/encoder_model_quantized.onnx", 23_201_314L),
        file("onnx/decoder_model_merged.onnx", 150_000_000L),
        file("onnx/decoder_model_merged_quantized.onnx", 53_693_315L),
        file("tokenizer.json", 2_480_466L),
        file("config.json", 2_243L),
        file("generation_config.json", 3_832L),
        file("README.md", 500L)
    )

    @Test
    fun acceptsWhisperBaseLayoutAndPrefersQuantizedFamily() {
        val candidate = HubCompatibleModels.sttCandidate("onnx-community/whisper-base", 10L, whisperBaseLayout, allowEnglishOnly = true)
        assertNotNull(candidate)
        candidate!!
        assertFalse(candidate.englishOnly)
        val byLocal = candidate.artifacts.associateBy { it.localName }
        assertEquals("onnx/encoder_model_quantized.onnx", byLocal.getValue(VoiceModelCatalog.WHISPER_ENCODER_LOCAL_NAME).relativeUrl)
        assertEquals("onnx/decoder_model_merged_quantized.onnx", byLocal.getValue(VoiceModelCatalog.WHISPER_DECODER_LOCAL_NAME).relativeUrl)
        assertEquals(23_201_314L + 53_693_315L + 2_480_466L + 2_243L + 3_832L, candidate.totalBytes)
        assertTrue(byLocal.containsKey("generation_config.json"))
    }

    @Test
    fun q4FamilyWinsOverQuantizedWhenBothExist() {
        val files = whisperBaseLayout +
            file("onnx/encoder_model_q4.onnx", 15_000_000L) +
            file("onnx/decoder_model_merged_q4.onnx", 40_000_000L)
        val candidate = HubCompatibleModels.sttCandidate("someone/whisper-q4", 1L, files, allowEnglishOnly = true)
        assertEquals("onnx/encoder_model_q4.onnx", candidate!!.artifacts.first().relativeUrl)
    }

    @Test
    fun rejectsSafetensorsOnlyRepo() {
        val files = listOf(
            file("model.safetensors", 150_000_000L),
            file("tokenizer.json"),
            file("config.json")
        )
        assertNull(HubCompatibleModels.sttCandidate("someone/whisper-safetensors", 1L, files, allowEnglishOnly = true))
    }

    @Test
    fun rejectsEncoderWithExternalWeightFile() {
        val files = listOf(
            file("onnx/encoder_model_quantized.onnx", 23_000_000L),
            file("onnx/encoder_model_quantized.onnx_data", 200_000_000L),
            file("onnx/decoder_model_merged_quantized.onnx", 53_000_000L),
            file("tokenizer.json"),
            file("config.json")
        )
        assertNull(HubCompatibleModels.sttCandidate("someone/whisper-external", 1L, files, allowEnglishOnly = true))
    }

    @Test
    fun rejectsRepoWithoutMergedDecoderOrRootTokenizer() {
        val noMerged = listOf(
            file("onnx/encoder_model_quantized.onnx"),
            file("onnx/decoder_model_quantized.onnx"),
            file("tokenizer.json"),
            file("config.json")
        )
        assertNull(HubCompatibleModels.sttCandidate("someone/whisper-nomerged", 1L, noMerged, allowEnglishOnly = true))
        val noTokenizer = whisperBaseLayout.filterNot { it.path == "tokenizer.json" }
        assertNull(HubCompatibleModels.sttCandidate("someone/whisper-notok", 1L, noTokenizer, allowEnglishOnly = true))
    }

    @Test
    fun englishOnlyRepoIsHiddenForSpanishAndKeptOtherwise() {
        val tinyEn = listOf(
            file("onnx/encoder_model_quantized.onnx"),
            file("onnx/decoder_model_merged_quantized.onnx"),
            file("tokenizer.json"),
            file("config.json")
        )
        assertNull(HubCompatibleModels.sttCandidate("Xenova/whisper-tiny.en", 1L, tinyEn, allowEnglishOnly = false))
        val kept = HubCompatibleModels.sttCandidate("Xenova/whisper-tiny.en", 1L, tinyEn, allowEnglishOnly = true)
        assertTrue(kept!!.englishOnly)
    }

    @Test
    fun parsesSiblingsPreferringLfsSize() {
        val json = """
            {"id":"onnx-community/whisper-base","siblings":[
              {"rfilename":"config.json","size":2243},
              {"rfilename":"onnx/encoder_model_quantized.onnx","size":999,"lfs":{"size":23201314}}
            ]}
        """.trimIndent()
        val files = HubCompatibleModels.siblings(json)
        assertEquals(listOf(HubFile("config.json", 2243L), HubFile("onnx/encoder_model_quantized.onnx", 23201314L)), files)
    }

    @Test
    fun parsesSearchHitsAndSkipsItemsWithoutId() {
        val json = """
            [
              {"id":"onnx-community/whisper-small","downloads":500,"tags":["onnx","multilingual"],"pipeline_tag":"automatic-speech-recognition"},
              {"downloads":1},
              {"id":"x/y","downloads":2,"pipeline_tag":null}
            ]
        """.trimIndent()
        val hits = HubCompatibleModels.searchHits(json)
        assertEquals(2, hits.size)
        assertEquals("onnx-community/whisper-small", hits[0].repoId)
        assertEquals(500L, hits[0].downloads)
        assertEquals(listOf("onnx", "multilingual"), hits[0].tags)
        assertNull(hits[1].pipelineTag)
    }

    private val voicesJson = """
        {
          "es_MX-claude-high": {
            "key": "es_MX-claude-high", "name": "claude", "quality": "high", "num_speakers": 1,
            "language": {"code": "es_MX", "family": "es"},
            "files": {
              "es/es_MX/claude/high/es_MX-claude-high.onnx": {"size_bytes": 63122309, "md5_digest": "a"},
              "es/es_MX/claude/high/es_MX-claude-high.onnx.json": {"size_bytes": 4963, "md5_digest": "b"}
            }
          },
          "es_ES-sharvard-medium": {
            "key": "es_ES-sharvard-medium", "name": "sharvard", "quality": "medium",
            "language": {"code": "es_ES", "family": "es"},
            "files": {
              "es/es_ES/sharvard/medium/es_ES-sharvard-medium.onnx": {"size_bytes": 63000000},
              "es/es_ES/sharvard/medium/es_ES-sharvard-medium.onnx.json": {"size_bytes": 5000}
            }
          },
          "en_US-lessac-high": {
            "key": "en_US-lessac-high", "name": "lessac", "quality": "high",
            "language": {"code": "en_US", "family": "en"},
            "files": {
              "en/en_US/lessac/high/en_US-lessac-high.onnx": {"size_bytes": 60000000},
              "en/en_US/lessac/high/en_US-lessac-high.onnx.json": {"size_bytes": 5000}
            }
          },
          "es_AR-broken-low": {
            "key": "es_AR-broken-low", "name": "broken", "quality": "low",
            "language": {"code": "es_AR", "family": "es"},
            "files": {"es/es_AR/broken/low/es_AR-broken-low.onnx": {"size_bytes": 20000000}}
          }
        }
    """.trimIndent()

    @Test
    fun piperVoicesParseAndSpanishFilterKeepsOnlyEsFamilyWithConfig() {
        val all = HubCompatibleModels.piperVoices(voicesJson)
        // The es_AR entry has no .onnx.json next to it, so it is dropped before the language filter.
        assertEquals(listOf("es_MX-claude-high", "es_ES-sharvard-medium", "en_US-lessac-high").sorted(), all.map { it.key }.sorted())
        val spanish = HubCompatibleModels.spanishPiperVoices(all)
        assertEquals(listOf("es_MX-claude-high", "es_ES-sharvard-medium"), spanish.map { it.key })
        val claude = spanish.first()
        assertEquals("es/es_MX/claude/high/es_MX-claude-high.onnx", claude.onnx.relativeUrl)
        assertEquals(VoiceModelCatalog.PIPER_ONNX_LOCAL_NAME, claude.onnx.localName)
        assertEquals(63_122_309L, claude.onnx.sizeBytes)
        assertEquals("es/es_MX/claude/high/es_MX-claude-high.onnx.json", claude.config.relativeUrl)
        assertEquals(VoiceModelCatalog.PIPER_CONFIG_LOCAL_NAME, claude.config.localName)
    }

    @Test
    fun embedderModel2VecWithTokenizerJsonIsCompatible() {
        val files = listOf(
            file("onnx/model.onnx", 512_365_657L),
            file("tokenizer.json", 18_616_131L),
            file("config.json", 300L)
        )
        val config = HubCompatibleModels.embedderConfig("""{"hidden_dim": 256, "model_type": "model2vec"}""")
        val candidate = HubCompatibleModels.embedderCandidate(
            "minishlab/potion-multilingual-128M", 9L, listOf("model2vec"), files, config
        )
        assertNotNull(candidate)
        assertEquals(256, candidate!!.dimension)
        assertTrue(candidate.multilingual)
        assertEquals("onnx/model.onnx", candidate.model.relativeUrl)
        assertEquals("model.onnx", candidate.model.localName)
        assertEquals("tokenizer.json", candidate.vocab.localName)
    }

    @Test
    fun embedderBertWithVocabTxtNeedsWordPieceModelType() {
        val files = listOf(
            file("onnx/model.onnx", 90_000_000L),
            file("vocab.txt", 230_000L),
            file("config.json", 500L)
        )
        val bert = HubCompatibleModels.embedderConfig("""{"model_type": "bert", "hidden_size": 384}""")
        val candidate = HubCompatibleModels.embedderCandidate("someone/minilm-onnx", 3L, emptyList(), files, bert)
        assertEquals(384, candidate!!.dimension)
        assertEquals("vocab.txt", candidate.vocab.localName)
        assertFalse(candidate.multilingual)
    }

    @Test
    fun embedderRejectsSentencePieceVocabWithoutTokenizerJson() {
        val files = listOf(
            file("onnx/model.onnx", 90_000_000L),
            file("vocab.txt", 230_000L),
            file("config.json", 500L)
        )
        val t5 = HubCompatibleModels.embedderConfig("""{"model_type": "t5", "hidden_size": 768}""")
        assertNull(HubCompatibleModels.embedderCandidate("someone/t5-onnx", 1L, emptyList(), files, t5))
        val unknown = HubCompatibleModels.embedderConfig("""{"hidden_size": 768}""")
        assertNull(HubCompatibleModels.embedderCandidate("someone/unknown-onnx", 1L, emptyList(), files, unknown))
    }

    @Test
    fun embedderRejectsExternalDataOversizeAndMissingDimension() {
        val config = HubCompatibleModels.embedderConfig("""{"hidden_dim": 256}""")
        val external = listOf(
            file("model.onnx", 90_000_000L),
            file("model.onnx_data", 300_000_000L),
            file("tokenizer.json", 1_000L)
        )
        assertNull(HubCompatibleModels.embedderCandidate("a/external", 1L, emptyList(), external, config))
        val huge = listOf(file("model.onnx", 800_000_000L), file("tokenizer.json", 1_000L))
        assertNull(HubCompatibleModels.embedderCandidate("a/huge", 1L, emptyList(), huge, config))
        val noDim = HubCompatibleModels.embedderConfig("""{"model_type": "model2vec"}""")
        assertNull(HubCompatibleModels.embedderCandidate("a/nodim", 1L, emptyList(), listOf(file("model.onnx"), file("tokenizer.json")), noDim))
    }

    @Test
    fun ramHintFlagsDownloadsAboveQuarterOfRam() {
        val heavy = HubCompatibleModels.ramHint(3_000_000_000L, totalRamGb = 8.0)
        assertEquals(RamVerdict.Heavy, heavy.verdict)
        assertTrue(heavy.text.contains("may be slow/heavy"))
        val fits = HubCompatibleModels.ramHint(500_000_000L, totalRamGb = 8.0)
        assertEquals(RamVerdict.Fits, fits.verdict)
    }

    @Test
    fun quantTagReadsCommonGgufNames() {
        assertEquals("Q4_K_M", HubCompatibleModels.quantTag("Llama-3.2-3B-Instruct-Q4_K_M"))
        assertEquals("IQ3_XS", HubCompatibleModels.quantTag("model-IQ3_XS"))
        assertNull(HubCompatibleModels.quantTag("plain-name"))
    }

    @Test
    fun sttEntryRoundTripsThroughJson() {
        val candidate = HubCompatibleModels.sttCandidate("onnx-community/whisper-base", 7L, whisperBaseLayout, allowEnglishOnly = true)!!
        val back = HubCompatibleModels.sttFromJson(HubCompatibleModels.sttToJson(candidate))
        assertEquals(candidate, back)
    }
}
