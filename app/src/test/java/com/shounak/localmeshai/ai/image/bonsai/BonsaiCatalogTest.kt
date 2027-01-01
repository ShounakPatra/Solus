package com.shounak.localmeshai.ai.image.bonsai

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class BonsaiCatalogTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun graphFolder(): File {
        val dir = tempFolder.newFolder("models")
        listOf(BonsaiCatalog.FILE_TEXTENC, BonsaiCatalog.FILE_DIT_256, BonsaiCatalog.FILE_VAE_256)
            .forEach { File(dir, it).writeText("x") }
        return dir
    }

    @Test
    fun matchesByModelId() {
        assertTrue(BonsaiCatalog.isBonsaiSelection("/nowhere/model.bin", modelId = BonsaiCatalog.BONSAI_MODEL_ID))
    }

    @Test
    fun matchesTextEncoderPathWithoutBundle() {
        assertTrue(BonsaiCatalog.isBonsaiSelection("/nowhere/${BonsaiCatalog.FILE_TEXTENC}"))
        assertTrue(BonsaiCatalog.isBonsaiSelection("/nowhere/textenc_int4_fixed.tflite"))
    }

    @Test
    fun matchesDirectoryWithGraphs() {
        assertTrue(BonsaiCatalog.isBonsaiSelection(graphFolder().absolutePath))
    }

    @Test
    fun rejectsOtherModelSharingTheGraphFolder() {
        val other = File(graphFolder(), "llama.gguf").apply { writeText("x") }
        assertFalse(BonsaiCatalog.isBonsaiSelection(other.absolutePath))
    }

    @Test
    fun rejectsMiniT2i() {
        val file = tempFolder.newFile("minit2i.onnx")
        assertFalse(BonsaiCatalog.isBonsaiSelection(file.absolutePath))
    }
}
