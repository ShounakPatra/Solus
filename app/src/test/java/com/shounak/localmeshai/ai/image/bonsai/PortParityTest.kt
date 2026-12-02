package com.shounak.localmeshai.ai.image.bonsai

import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PortParityTest {

    private fun resolveBonsaiFile(name: String): File {
        val candidates = listOf(
            File("src/test/resources/bonsai/$name"),
            File("app/src/test/resources/bonsai/$name"),
            File("src/main/assets/bonsai/$name"),
            File("app/src/main/assets/bonsai/$name")
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("Could not locate bonsai file '$name' from ${File(".").absolutePath}")
    }

    @Test
    fun qwenTokenizerMatchesGoldenCases() {
        val tokenizer = resolveBonsaiFile("vocab.json").inputStream().use { v ->
            resolveBonsaiFile("merges.txt").inputStream().use { m ->
                QwenTokenizer(v, m)
            }
        }
        val goldenText = checkNotNull(javaClass.classLoader?.getResourceAsStream("tok_golden.json")) {
            "tok_golden.json test resource missing"
        }.bufferedReader(Charsets.UTF_8).readText()
        val golden = JSONObject(goldenText)

        assertEquals(golden.getInt("im_start"), QwenTokenizer.IM_START_ID)
        assertEquals(golden.getInt("pad"), QwenTokenizer.PAD_ID)
        val suffixJson = golden.getJSONArray("suffix")
        val expectedSuffix = IntArray(suffixJson.length()) { suffixJson.getInt(it) }
        assertArrayEquals(expectedSuffix, QwenTokenizer.SUFFIX_IDS)

        val cases = golden.getJSONArray("cases")
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            val prompt = c.getString("prompt")
            val bodyJson = c.getJSONArray("body_ids")
            val expectedBody = IntArray(bodyJson.length()) { bodyJson.getInt(it) }
            val actualBody = tokenizer.encode("user\n$prompt")
            assertArrayEquals("Mismatch on prompt #$i: $prompt", expectedBody, actualBody)

            val encoded = tokenizer.encodePrompt(prompt)
            assertEquals(QwenTokenizer.SEQ_LEN, encoded.ids.size)
            assertEquals(QwenTokenizer.SEQ_LEN, encoded.mask.size)
            assertEquals(QwenTokenizer.IM_START_ID, encoded.ids[0])
            val expectedTail = expectedBody.size.coerceAtMost(PromptRules.MAX_BODY_TOKENS)
            val expectedReal = 1 + expectedTail + QwenTokenizer.SUFFIX_IDS.size
            assertEquals(expectedReal, encoded.mask.count { it == 1 })
        }
    }

    @Test
    fun bonsaiMathSigmasNoiseAndUnpatchifyAreDeterministicAndValid() {
        val sigmas256 = BonsaiMath.sigmas(4, tokens = 256)
        assertEquals(5, sigmas256.size)
        assertEquals(1.0f, sigmas256[0], 1e-5f)
        assertEquals(0.0f, sigmas256[4], 1e-6f)
        for (i in 0 until 4) assertTrue(sigmas256[i] > sigmas256[i + 1])

        val noiseA = BonsaiMath.noise(42L, tokens = 256)
        val noiseB = BonsaiMath.noise(42L, tokens = 256)
        assertArrayEquals(noiseA, noiseB, 0f)
        assertEquals(256 * BonsaiMath.PACKED_CHANNELS, noiseA.size)
        assertTrue(noiseA.all { it.isFinite() })

        val imgIds = BonsaiMath.imgIds(16)
        assertEquals(256 * 4, imgIds.size)
        assertEquals(0f, imgIds[0], 0f)
        assertEquals(15f, imgIds[(255 * 4) + 1], 0f)
        assertEquals(15f, imgIds[(255 * 4) + 2], 0f)

        val txtIds = BonsaiMath.txtIds()
        assertEquals(QwenTokenizer.SEQ_LEN * 4, txtIds.size)
        assertEquals(255f, txtIds[(255 * 4) + 3], 0f)

        val grid = BonsaiMath.gridFor(256)
        assertEquals(16, grid)
        val lat = FloatArray(grid * grid * BonsaiMath.PACKED_CHANNELS) { 1.0f }
        val scale = FloatArray(BonsaiMath.PACKED_CHANNELS) { 2.0f }
        val shift = FloatArray(BonsaiMath.PACKED_CHANNELS) { 0.5f }
        val z = BonsaiMath.unpatchify(lat, scale, shift, grid)
        assertEquals(BonsaiMath.LATENT_CHANNELS * (2 * grid) * (2 * grid), z.size)
        assertEquals(2.5f, z[0], 1e-5f)
    }

    @Test
    fun pipelineMetaContains256And512Variants() {
        val meta = JSONObject(resolveBonsaiFile("pipeline_meta.json").readText())
        assertEquals(listOf(256, 512), BonsaiPipeline.sizes(meta))
        val (dit256, vae256) = BonsaiPipeline.graphFiles(meta, 256)
        assertEquals(BonsaiCatalog.FILE_DIT_256, dit256)
        assertEquals(BonsaiCatalog.FILE_VAE_256, vae256)
    }
}
