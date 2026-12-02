package com.shounak.localmeshai.ai.image.bonsai

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PromptRulesTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun loadTokenizer(): QwenTokenizer {
        val tokDir = listOf(
            File("src/test/resources/bonsai"),
            File("app/src/test/resources/bonsai"),
            File("src/main/assets/bonsai"),
            File("app/src/main/assets/bonsai")
        ).first { File(it, "vocab.json").isFile }
        return File(tokDir, "vocab.json").inputStream().use { v ->
            File(tokDir, "merges.txt").inputStream().use { m ->
                QwenTokenizer(v, m)
            }
        }
    }

    @Test
    fun blankAndOverLimitPromptsAreRefusedWithClearMessages() {
        val tokenizer = loadTokenizer()
        assertEquals(PromptRules.EMPTY_TEXT, PromptRules.refusal("   ", tokenizer))

        val ok = PromptRules.count("a tranquil bonsai tree on moss", tokenizer)
        assertTrue(ok.fits)
        assertTrue(ok.max in 240..246)
        assertNull(PromptRules.refusal("a tranquil bonsai tree on moss", tokenizer))

        val longPrompt = List(260) { "bonsai" }.joinToString(" ")
        val longCount = PromptRules.count(longPrompt, tokenizer)
        assertFalse(longCount.fits)
        val refusal = PromptRules.refusal(longPrompt, tokenizer)
        assertNotNull(refusal)
        assertTrue(refusal!!.contains("too long"))
    }

    @Test
    fun missingFilesDetectionReportsPerResolutionGraphs() {
        val assetDir = listOf(
            File("src/main/assets/bonsai"),
            File("app/src/main/assets/bonsai")
        ).first { it.isDirectory }
        val meta = JSONObject(File(assetDir, "pipeline_meta.json").readText())
        val dir = tempFolder.newFolder("bonsai_models")

        File(dir, BonsaiCatalog.FILE_TEXTENC).writeBytes(byteArrayOf(1))
        File(dir, BonsaiCatalog.FILE_DIT_256).writeBytes(byteArrayOf(1))
        File(dir, BonsaiCatalog.FILE_VAE_256).writeBytes(byteArrayOf(1))

        assertTrue(BonsaiPipeline.missingFilesForSize(dir, meta, 256).isEmpty())
        assertEquals(
            listOf(BonsaiCatalog.FILE_DIT_512, BonsaiCatalog.FILE_VAE_512),
            BonsaiPipeline.missingFilesForSize(dir, meta, 512)
        )
        assertEquals(listOf(256), BonsaiPipeline.readySizes(dir, meta))
        assertTrue(BonsaiCatalog.hasBonsaiGraphs(dir))
    }
}
