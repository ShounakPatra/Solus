package com.shounak.localmeshai.rag

import com.shounak.localmeshai.rag.embedding.EmbeddingModels
import com.shounak.localmeshai.rag.embedding.ModelPin
import com.shounak.localmeshai.rag.embedding.TokenizerFormat
import com.shounak.localmeshai.rag.embedding.toPin
import com.shounak.localmeshai.rag.embedding.withPins
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

class EmbeddingCatalogTest {

    @Test fun potionBase2MSpecIsUnchanged() {
        val spec = EmbeddingModels.POTION_BASE_2M
        assertEquals("potion-base-2M", spec.id)
        assertEquals("minishlab/potion-base-2M", spec.repository)
        assertEquals("389b9f64be5aa4ae7a6bc6fe95ef20ce485ae5da", spec.revision)
        assertEquals(64, spec.dimension)
        assertEquals("", spec.queryPrefix)
        assertEquals(0.15f, spec.calibrationFloor, 0f)
        assertEquals(0.50f, spec.calibrationSpan, 0f)
        assertEquals("onnx/model.onnx", spec.model.remotePath)
        assertEquals("model.onnx", spec.model.localName)
        assertEquals(7_563_349L, spec.model.sizeBytes)
        assertEquals("92d4a7576de7d39055924b4d9d3979c8c3b2de272010f76f99e2ac14c7b2e5a8", spec.model.sha256)
        assertEquals("vocab.txt", spec.vocab.remotePath)
        assertEquals("vocab.txt", spec.vocab.localName)
        assertEquals(219_690L, spec.vocab.sizeBytes)
        assertEquals("1394523a67ddd404a825428018c0582a6998bcfa044ecbcbf1f4d71adb94c61c", spec.vocab.sha256)
        assertNull(spec.mirrorBaseUrl)
        assertEquals(7_783_039L, spec.downloadBytes)
        assertEquals(TokenizerFormat.WORDPIECE_VOCAB, spec.tokenizerFormat)
        assertTrue(spec.isRemote)
        assertFalse(spec.needsHashes)
    }

    @Test fun multilingualSpecUsesTokenizerJsonAndUnresolvedChecksums() {
        val spec = EmbeddingModels.POTION_MULTILINGUAL_128M
        assertEquals("potion-multilingual-128M", spec.id)
        assertEquals("minishlab/potion-multilingual-128M", spec.repository)
        assertEquals(256, spec.dimension)
        assertEquals("onnx/model.onnx", spec.model.remotePath)
        assertEquals(512_365_657L, spec.model.sizeBytes)
        assertEquals("tokenizer.json", spec.vocab.remotePath)
        assertEquals("tokenizer.json", spec.vocab.localName)
        assertEquals(18_616_131L, spec.vocab.sizeBytes)
        assertEquals(TokenizerFormat.TOKENIZER_JSON, spec.tokenizerFormat)
        assertEquals(530_981_788L, spec.downloadBytes)
        assertTrue(spec.needsHashes)
        assertEquals("100+ languages incl. Spanish", spec.languageNote)
    }

    @Test fun catalogListsBothModelsAndLookupsResolveIds() {
        assertEquals(listOf(EmbeddingModels.POTION_BASE_2M, EmbeddingModels.POTION_MULTILINGUAL_128M), EmbeddingModels.all)
        assertEquals(EmbeddingModels.POTION_BASE_2M, EmbeddingModels.find("potion-base-2M"))
        assertEquals(EmbeddingModels.POTION_MULTILINGUAL_128M, EmbeddingModels.find("potion-multilingual-128M"))
        assertEquals(EmbeddingModels.POTION_BASE_2M, EmbeddingModels.find("bge-small-en-v1.5-int8"))
        assertNull(EmbeddingModels.find(EmbeddingModels.LEXICAL_ID))
        assertNull(EmbeddingModels.find("no-such-model"))
    }

    @Test fun tokenizerFormatIsChosenByFileName() {
        assertEquals(TokenizerFormat.TOKENIZER_JSON, TokenizerFormat.fromFileName("tokenizer.json"))
        assertEquals(TokenizerFormat.TOKENIZER_JSON, TokenizerFormat.fromFileName("TOKENIZER.JSON"))
        assertEquals(TokenizerFormat.WORDPIECE_VOCAB, TokenizerFormat.fromFileName("vocab.txt"))
    }

    @Test fun resolvedPinsReplaceEmptyChecksumsAndCommit() {
        val spec = EmbeddingModels.POTION_MULTILINGUAL_128M
        val commit = "a".repeat(40)
        val pin = ModelPin(
            commit = commit,
            sha256ByPath = mapOf("onnx/model.onnx" to "b".repeat(64), "tokenizer.json" to "c".repeat(64))
        )
        assertTrue(pin.covers(spec))
        val pinned = spec.withPins(pin)
        assertEquals(commit, pinned.revision)
        assertEquals("b".repeat(64), pinned.model.sha256)
        assertEquals("c".repeat(64), pinned.vocab.sha256)
        assertFalse(pinned.needsHashes)
        assertEquals(pin, pinned.toPin())
        assertTrue(pinned.url(pinned.model).contains("/resolve/$commit/onnx/model.onnx"))
    }

    @Test fun pinMissingAFileDoesNotCoverTheSpec() {
        val pin = ModelPin(commit = "a".repeat(40), sha256ByPath = mapOf("onnx/model.onnx" to "b".repeat(64)))
        assertFalse(pin.covers(EmbeddingModels.POTION_MULTILINGUAL_128M))
        try {
            EmbeddingModels.POTION_MULTILINGUAL_128M.withPins(pin)
            fail("Expected missing checksum to fail")
        } catch (expected: IOException) {
            assertTrue(expected.message.orEmpty().contains("tokenizer.json"))
        }
    }
}
