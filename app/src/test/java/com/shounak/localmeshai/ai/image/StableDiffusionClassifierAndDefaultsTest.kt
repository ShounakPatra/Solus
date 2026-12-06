package com.shounak.localmeshai.ai.image

import com.shounak.localmeshai.ai.LlamaCppEngine
import com.shounak.localmeshai.models.ModelFormat
import com.shounak.localmeshai.models.ModelTask
import com.shounak.localmeshai.utils.GgufArtifactInspection
import com.shounak.localmeshai.utils.GgufBundleInspector
import com.shounak.localmeshai.utils.HuggingFaceModelResolver
import com.shounak.localmeshai.utils.RepoFile
import com.shounak.localmeshai.utils.ResolvedRepoInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets

class StableDiffusionClassifierAndDefaultsTest {

    @Test
    fun `isDiffusionGgufMetadata classifies diffusion tensor checkpoint without tokenizer as diffusion`() {
        val isDiffusion = GgufBundleInspector.isDiffusionGgufMetadata(
            architecture = "",
            tensorNames = listOf(
                "model.diffusion_model.input_blocks.0.0.weight",
                "cond_stage_model.transformer.text_model.embeddings.token_embedding.weight",
                "first_stage_model.decoder.conv_out.weight"
            ),
            kvKeys = listOf("general.quantization_version", "general.file_type")
        )
        assertTrue(isDiffusion)
    }

    @Test
    fun `isDiffusionGgufMetadata classifies standard LLM GGUF with tokenizer as text model`() {
        val isDiffusion = GgufBundleInspector.isDiffusionGgufMetadata(
            architecture = "qwen2",
            tensorNames = listOf("token_embd.weight", "blk.0.attn_q.weight"),
            kvKeys = listOf("general.architecture", "tokenizer.ggml.tokens", "qwen2.context_length")
        )
        assertFalse(isDiffusion)
    }

    @Test
    fun `native inspection JSON with is_diffusion true validates as ImageGeneration stable-diffusion bundle`() {
        val json = """
            {
              "valid": true,
              "version": 3,
              "architecture": "stable-diffusion",
              "name": "dreamshaper-7-lcm",
              "n_tensors": 842,
              "primary_quant": "Q4_0",
              "is_supported": true,
              "is_projector": false,
              "is_diffusion": true,
              "error": ""
            }
        """.trimIndent()
        val parsed = LlamaCppEngine.parseInspectionJson(json)
        assertTrue(parsed.valid)
        assertTrue(parsed.isSupported)
        assertTrue(parsed.isDiffusion)

        val inspection = GgufArtifactInspection(
            location = "/tmp/dreamshaper-7-lcm-q4_0.gguf",
            displayName = "dreamshaper-7-lcm-q4_0.gguf",
            sizeBytes = 1_100_000_000L,
            valid = parsed.valid,
            isSupported = parsed.isSupported,
            architecture = parsed.architecture,
            name = parsed.name,
            isProjector = parsed.isProjector,
            isDiffusion = parsed.isDiffusion
        )
        val validation = GgufBundleInspector.validateBundle(listOf(inspection))
        assertTrue(validation.isValid)
        assertEquals(ModelTask.ImageGeneration, validation.capabilities.task)
        assertFalse(validation.capabilities.supportsText)
        assertEquals(StableDiffusionCatalog.SD_BACKEND_LABEL, validation.backendLabel)
    }

    @Test
    fun `HuggingFace text-to-image repo classifies GGUF files as Image stable-diffusion cpp GGUF`() {
        val repoInfo = ResolvedRepoInfo(
            repoId = "example/dreamshaper-7-lcm-gguf",
            requestedRevision = "main",
            commitSha = "abc123def456",
            files = listOf(RepoFile(path = "dreamshaper-7-lcm-q4_0.gguf", sizeBytes = 1_050_000_000L)),
            pipelineTag = "text-to-image",
            tags = listOf("text-to-image", "diffusers", "gguf")
        )
        val variants = HuggingFaceModelResolver.groupVariants(repoInfo)
        assertEquals(1, variants.size)
        val variant = variants.first()
        assertTrue(variant.isImageDiffusion)
        assertEquals("Image • stable-diffusion.cpp GGUF", variant.backendDisplayLabel)

        val spec = HuggingFaceModelResolver.createDownloadSpec(repoInfo, variant, "custom_sd_1")
        assertEquals(ModelFormat.GGUF, spec.effectiveFormat)
        assertEquals(ModelTask.ImageGeneration, spec.capabilities.task)
        assertFalse(spec.capabilities.supportsText)
    }

    @Test
    fun `HuggingFace text-generation repo classifies GGUF files as Text llama cpp GGUF`() {
        val repoInfo = ResolvedRepoInfo(
            repoId = "Qwen/Qwen2.5-3B-Instruct-GGUF",
            requestedRevision = "main",
            commitSha = "112233445566",
            files = listOf(RepoFile(path = "qwen2.5-3b-instruct-q4_k_m.gguf", sizeBytes = 2_000_000_000L)),
            pipelineTag = "text-generation",
            tags = listOf("text-generation", "gguf")
        )
        val variants = HuggingFaceModelResolver.groupVariants(repoInfo)
        assertEquals(1, variants.size)
        val variant = variants.first()
        assertFalse(variant.isImageDiffusion)
        assertEquals("Text • llama.cpp GGUF", variant.backendDisplayLabel)

        val spec = HuggingFaceModelResolver.createDownloadSpec(repoInfo, variant, "custom_llm_1")
        assertEquals(ModelTask.Chat, spec.capabilities.task)
        assertTrue(spec.capabilities.supportsText)
    }

    @Test
    fun `SdGenerationDefaults selects LCM 4 steps and 1_5 cfg when lcm appears in model name or filename`() {
        val defaults = SdGenerationDefaults.forModel(
            modelName = "DreamShaper 7",
            fileName = "dreamshaper-7-lcm-q4_0.gguf"
        )
        assertTrue(defaults.isLcm)
        assertEquals(512, defaults.width)
        assertEquals(512, defaults.height)
        assertEquals(SdSampleMethod.LCM, defaults.sampler)
        assertEquals(4, defaults.steps)
        assertEquals(1, defaults.minSteps)
        assertEquals(20, defaults.maxSteps)
        assertEquals(1.5f, defaults.cfgScale, 0.001f)
    }

    @Test
    fun `SdGenerationDefaults selects EULER_A 20 steps and 7_0 cfg for standard SD 1_5 models`() {
        val defaults = SdGenerationDefaults.forModel(
            modelName = "Realistic Vision v5.1",
            fileName = "realistic-vision-v51-q4_0.gguf"
        )
        assertFalse(defaults.isLcm)
        assertEquals(512, defaults.width)
        assertEquals(512, defaults.height)
        assertEquals(SdSampleMethod.EULER_A, defaults.sampler)
        assertEquals(20, defaults.steps)
        assertEquals(7.0f, defaults.cfgScale, 0.001f)
    }

    @Test
    fun `tryInspectDiffusionHeader parses GGUF v3 with zero KV pairs and long 76-byte diffusion tensor name`() {
        val tensorName = "cond_stage_model.transformer.text_model.embeddings.position_embedding.weight"
        assertTrue(tensorName.length == 76)

        val out = ByteArrayOutputStream()
        fun writeI32(v: Int) = out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array())
        fun writeI64(v: Long) = out.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(v).array())

        out.write("GGUF".toByteArray(StandardCharsets.US_ASCII))
        writeI32(3) // version 3
        writeI64(1L) // n_tensors
        writeI64(0L) // n_kv = 0 (like TokForge dreamshaper-7-lcm-q4_0.gguf)

        val nameBytes = tensorName.toByteArray(StandardCharsets.UTF_8)
        writeI64(nameBytes.size.toLong())
        out.write(nameBytes)
        writeI32(2) // ndims
        writeI64(64L) // ne[0] (multiple of 32 for Q4_0)
        writeI64(2L) // ne[1]
        writeI32(2) // GGML_TYPE_Q4_0
        writeI64(0L) // offset

        while (out.size() % 32 != 0) out.write(0)
        // 128 elements / 32 * 18 bytes = 72 bytes, padded to 32 -> 96 bytes
        out.write(ByteArray(96))

        val tempFile = File.createTempFile("dreamshaper-test-", ".gguf")
        try {
            tempFile.writeBytes(out.toByteArray())
            val inspection = GgufBundleInspector.inspectArtifact(
                location = tempFile.absolutePath,
                displayName = "dreamshaper-7-lcm-q4_0.gguf",
                sizeBytes = tempFile.length()
            )
            assertTrue(inspection.valid)
            assertTrue(inspection.isSupported)
            assertTrue(inspection.isDiffusion)
            assertEquals("stable-diffusion", inspection.architecture)

            val bundle = GgufBundleInspector.validateBundle(listOf(inspection))
            assertTrue(bundle.isValid)
            assertEquals(ModelTask.ImageGeneration, bundle.capabilities.task)
            assertEquals(StableDiffusionCatalog.SD_BACKEND_LABEL, bundle.backendLabel)
        } finally {
            tempFile.delete()
        }
    }
}
