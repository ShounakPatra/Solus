package com.shounak.localmeshai.ai.voice

import com.shounak.localmeshai.utils.RepoFile
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class VoiceSttModelsTest {

    private val tiny = VoiceModelCatalog.WHISPER_TINY_EN
    private val base = VoiceModelCatalog.WHISPER_BASE
    private val small = VoiceModelCatalog.WHISPER_SMALL
    private val turbo = VoiceModelCatalog.WHISPER_LARGE_V3_TURBO
    private val commit = "0123456789abcdef0123456789abcdef01234567"

    // -- Built-in catalog and selection ------------------------------------------------------

    @Test
    fun `built-in list starts with Tiny EN and has unique ids in picker order`() {
        val ids = VoiceSttModels.builtIn.map { it.id }
        assertEquals(
            listOf(
                VoiceModelCatalog.WHISPER_TINY_EN_ID,
                VoiceModelCatalog.WHISPER_BASE_ID,
                VoiceModelCatalog.WHISPER_SMALL_ID,
                VoiceModelCatalog.WHISPER_LARGE_V3_TURBO_ID
            ),
            ids
        )
        assertEquals(ids.size, ids.toSet().size)
    }

    @Test
    fun `spec lookup by id returns the matching built-in model`() {
        VoiceSttModels.builtIn.forEach { spec ->
            assertSame(spec, VoiceSttModels.resolveSelection(spec.id, VoiceSttModels.builtIn))
        }
    }

    @Test
    fun `selection defaults to Tiny EN when nothing is saved or the saved model is gone`() {
        assertEquals(VoiceModelCatalog.WHISPER_TINY_EN_ID, VoiceSttModels.TINY_EN_ID)
        assertEquals(tiny.id, VoiceSttModels.resolveSelection(null, VoiceSttModels.builtIn).id)
        assertEquals(tiny.id, VoiceSttModels.resolveSelection("local-deleted", VoiceSttModels.builtIn).id)
        assertEquals(base.id, VoiceSttModels.resolveSelection(base.id, VoiceSttModels.builtIn).id)
    }

    @Test
    fun `only Tiny EN is English-only and keeps the pinned, hash-checked path`() {
        assertFalse(VoiceSttModels.isMultilingual(tiny))
        listOf(base, small, turbo).forEach { assertTrue(VoiceSttModels.isMultilingual(it)) }

        assertFalse(tiny.resolveHashesAtDownload)
        assertTrue(tiny.artifacts.all { it.expectedSha256.length == 64 && it.relativeUrl.isNotEmpty() })
        assertEquals("main", tiny.revision)
    }

    @Test
    fun `multilingual Hub models resolve hashes at download and check size always`() {
        listOf(base, small, turbo).forEach { spec ->
            assertTrue(spec.isRemote)
            assertTrue(spec.resolveHashesAtDownload)
            assertTrue(spec.artifacts.all { it.expectedSha256.isEmpty() && it.expectedSizeBytes > 0L })
        }
    }

    @Test
    fun `Hub artifacts are saved under the local names the recognizer loads`() {
        val turboEncoder = turbo.artifacts.single { it.localFileName == VoiceModelCatalog.WHISPER_ENCODER_LOCAL_NAME }
        val turboDecoder = turbo.artifacts.single { it.localFileName == VoiceModelCatalog.WHISPER_DECODER_LOCAL_NAME }
        assertEquals("onnx/encoder_model_q4.onnx", turboEncoder.relativeUrl)
        assertEquals("onnx/decoder_model_merged_q4.onnx", turboDecoder.relativeUrl)
        assertEquals(424_942_775L, turboEncoder.expectedSizeBytes)
        assertEquals(334_147_222L, turboDecoder.expectedSizeBytes)

        val baseEncoder = base.artifacts.single { it.localFileName == VoiceModelCatalog.WHISPER_ENCODER_LOCAL_NAME }
        assertEquals("onnx/encoder_model_quantized.onnx", baseEncoder.relativeUrl)
        assertEquals(setOf("tokenizer.json", "config.json", "generation_config.json"),
            base.artifacts.map { it.localFileName }.toSet() - setOf(VoiceModelCatalog.WHISPER_ENCODER_LOCAL_NAME, VoiceModelCatalog.WHISPER_DECODER_LOCAL_NAME))
    }

    // -- Hub pinning ------------------------------------------------------------------------

    @Test
    fun `pinning copies the Hub sha256 and points downloads at the resolved commit`() {
        val lfsSha = "ab".repeat(32)
        val files = base.artifacts.map { artifact ->
            RepoFile(
                path = artifact.relativeUrl,
                sizeBytes = artifact.expectedSizeBytes,
                sha256 = if (artifact.relativeUrl.endsWith(".onnx")) lfsSha else null
            )
        }

        val pinned = VoiceModelCatalog.pinArtifactsToCommit(base, commit, files)

        assertEquals(commit, pinned.revision)
        val encoder = pinned.artifacts.single { it.localFileName == VoiceModelCatalog.WHISPER_ENCODER_LOCAL_NAME }
        assertEquals(lfsSha, encoder.expectedSha256)
        assertEquals(
            listOf("https://huggingface.co/onnx-community/whisper-base/resolve/$commit/onnx/encoder_model_quantized.onnx?download=true"),
            pinned.artifactUrls(encoder)
        )
        val tokenizer = pinned.artifacts.single { it.localFileName == "tokenizer.json" }
        assertEquals("", tokenizer.expectedSha256)
        assertEquals(base.totalSizeBytes, pinned.totalSizeBytes)
    }

    @Test
    fun `pinning fails when the Hub size differs from the expected size`() {
        val files = turbo.artifacts.map { RepoFile(it.relativeUrl, it.expectedSizeBytes) }
            .toMutableList()
        val encoderIndex = files.indexOfFirst { it.path == "onnx/encoder_model_q4.onnx" }
        files[encoderIndex] = files[encoderIndex].copy(sizeBytes = 1L)

        expectIOException {
            VoiceModelCatalog.pinArtifactsToCommit(turbo, commit, files)
        }
    }

    @Test
    fun `pinning fails when a required file is missing from the repository`() {
        val files = small.artifacts.drop(1).map { RepoFile(it.relativeUrl, it.expectedSizeBytes) }

        expectIOException {
            VoiceModelCatalog.pinArtifactsToCommit(small, commit, files)
        }
    }

    // -- Local folder validation -----------------------------------------------------------

    @Test
    fun `folder with a merged decoder and encoder validates and maps to local names`() {
        val result = VoiceSttLocalImport.validate(
            listOf("encoder_model_q4.onnx", "decoder_model_merged_q4.onnx", "tokenizer.json", "config.json")
        )

        val valid = result as VoiceSttLocalImport.Validation.Valid
        assertEquals(
            listOf(
                "encoder_model_q4.onnx" to VoiceModelCatalog.WHISPER_ENCODER_LOCAL_NAME,
                "decoder_model_merged_q4.onnx" to VoiceModelCatalog.WHISPER_DECODER_LOCAL_NAME,
                "tokenizer.json" to "tokenizer.json",
                "config.json" to "config.json"
            ),
            valid.selection.copyPlan()
        )
    }

    @Test
    fun `quantized encoder is preferred when several encoders are present`() {
        val result = VoiceSttLocalImport.validate(
            listOf(
                "encoder_model.onnx",
                "encoder_model_quantized.onnx",
                "decoder_model_merged.onnx",
                "tokenizer.json",
                "config.json"
            )
        ) as VoiceSttLocalImport.Validation.Valid

        assertEquals("encoder_model_quantized.onnx", result.selection.encoderSource)
        assertEquals("decoder_model_merged.onnx", result.selection.decoderSource)
    }

    @Test
    fun `validation ignores letter case and keeps the optional generation config`() {
        val result = VoiceSttLocalImport.validate(
            listOf("ENCODER_model.ONNX", "Decoder_Model_Merged.onnx", "Tokenizer.JSON", "CONFIG.json", "Generation_Config.json")
        ) as VoiceSttLocalImport.Validation.Valid

        assertEquals("Tokenizer.JSON", result.selection.tokenizerSource)
        assertEquals("CONFIG.json", result.selection.configSource)
        assertEquals("Generation_Config.json", result.selection.generationConfigSource)
        assertEquals(5, result.selection.copyPlan().size)
    }

    @Test
    fun `folder without a merged decoder reports each missing file`() {
        val result = VoiceSttLocalImport.validate(
            listOf("encoder_model.onnx", "decoder_model.onnx", "tokenizer.json")
        )

        val invalid = result as VoiceSttLocalImport.Validation.Invalid
        assertEquals(2, invalid.missing.size)
        assertTrue(invalid.missing.any { it.contains("merged decoder") })
        assertTrue(invalid.missing.contains("config.json"))
        assertNotNull(invalid.message)
        assertTrue(invalid.message.contains("config.json"))
    }

    @Test
    fun `empty folder lists all four required roles as missing`() {
        val invalid = VoiceSttLocalImport.validate(emptyList()) as VoiceSttLocalImport.Validation.Invalid
        assertEquals(4, invalid.missing.size)
    }

    @Test
    fun `required file names are the ones the recognizer and catalog use`() {
        assertEquals(
            listOf(
                VoiceModelCatalog.WHISPER_ENCODER_LOCAL_NAME,
                VoiceModelCatalog.WHISPER_DECODER_LOCAL_NAME,
                "tokenizer.json",
                "config.json"
            ),
            VoiceSttLocalImport.REQUIRED_FILES
        )
    }

    private inline fun expectIOException(block: () -> Unit) {
        try {
            block()
            fail("Expected IOException")
        } catch (expected: IOException) {
            // expected
        }
    }
}
