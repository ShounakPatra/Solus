package com.shounak.localmeshai.rag

import com.shounak.localmeshai.features.FeatureTestPreferences
import com.shounak.localmeshai.rag.embedding.EmbeddingModelRegistry
import com.shounak.localmeshai.rag.embedding.LocalModelEntry
import com.shounak.localmeshai.rag.embedding.ModelPin
import com.shounak.localmeshai.rag.embedding.TokenizerFormat
import com.shounak.localmeshai.rag.embedding.localModelId
import com.shounak.localmeshai.rag.embedding.parseEmbeddingDimension
import com.shounak.localmeshai.rag.embedding.planLocalImport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalEmbeddingImportTest {

    private val goodConfig = """{"model_type":"model2vec","hidden_dim":256}"""

    @Test fun completeFolderPlansModelTokenizerAndDimension() {
        val plan = planLocalImport(listOf("model.onnx", "tokenizer.json", "config.json", "README.md"), goodConfig).getOrThrow()
        assertEquals("model.onnx", plan.modelSource)
        assertEquals("tokenizer.json", plan.tokenizerSource)
        assertEquals(256, plan.dimension)
    }

    @Test fun singleOnnxWithAnotherNameIsAcceptedAsTheModel() {
        val plan = planLocalImport(listOf("potion.onnx", "vocab.txt", "config.json"), """{"dimension":64}""").getOrThrow()
        assertEquals("potion.onnx", plan.modelSource)
        assertEquals("vocab.txt", plan.tokenizerSource)
        assertEquals(64, plan.dimension)
    }

    @Test fun modelOnnxWinsOverOtherOnnxFiles() {
        val plan = planLocalImport(
            listOf("model.onnx", "int8.onnx", "tokenizer.json", "config.json"), goodConfig
        ).getOrThrow()
        assertEquals("model.onnx", plan.modelSource)
    }

    @Test fun tokenizerJsonIsPreferredOverVocabTxt() {
        val plan = planLocalImport(listOf("model.onnx", "vocab.txt", "tokenizer.json", "config.json"), goodConfig).getOrThrow()
        assertEquals("tokenizer.json", plan.tokenizerSource)
        assertEquals(TokenizerFormat.TOKENIZER_JSON, TokenizerFormat.fromFileName(plan.tokenizerSource))
    }

    @Test fun ambiguousOnnxFilesAreReportedWithTheFix() {
        val error = planLocalImport(listOf("a.onnx", "b.onnx", "tokenizer.json", "config.json"), goodConfig).exceptionOrNull()
        assertTrue(error?.message.orEmpty().contains("single .onnx file (found 2"))
    }

    @Test fun everyMissingItemIsListed() {
        val error = planLocalImport(listOf("notes.txt"), null).exceptionOrNull()
        val message = error?.message.orEmpty()
        assertTrue(message.contains("a model .onnx file"))
        assertTrue(message.contains("tokenizer.json or vocab.txt"))
        assertTrue(message.contains("config.json with a hidden_dim or dimension field"))
    }

    @Test fun configWithoutUsableDimensionIsRejected() {
        val zero = planLocalImport(listOf("model.onnx", "tokenizer.json"), """{"hidden_dim":0}""").exceptionOrNull()
        assertTrue(zero?.message.orEmpty().contains("hidden_dim or dimension"))
        val broken = planLocalImport(listOf("model.onnx", "tokenizer.json"), "{not json").exceptionOrNull()
        assertTrue(broken?.message.orEmpty().contains("hidden_dim or dimension"))
    }

    @Test fun dimensionPrefersHiddenDimAndRejectsOutOfRange() {
        assertEquals(256, parseEmbeddingDimension("""{"hidden_dim":256,"dimension":64}"""))
        assertEquals(64, parseEmbeddingDimension("""{"dimension":64}"""))
        assertNull(parseEmbeddingDimension("""{"hidden_dim":-4}"""))
        assertNull(parseEmbeddingDimension("""{"hidden_dim":"wide"}"""))
        assertNull(parseEmbeddingDimension("""{}"""))
    }

    @Test fun localIdIsFilesystemSafeAndStable() {
        assertEquals("local-my-models-v2-" + java.lang.Long.toString(1000L, 36), localModelId("My Models (v2)", 1000L))
        assertEquals("local-folder-" + java.lang.Long.toString(5L, 36), localModelId("!!!", 5L))
        val long = localModelId("a".repeat(80), 1L)
        assertTrue(long.startsWith("local-" + "a".repeat(24) + "-"))
    }

    @Test fun importedEntryBecomesAnOfflineSpec() {
        val spec = entry().toSpec()
        assertEquals("Local: field notes", spec.displayName)
        assertFalse(spec.isRemote)
        assertFalse(spec.needsHashes)
        assertEquals(TokenizerFormat.TOKENIZER_JSON, spec.tokenizerFormat)
        assertEquals(256, spec.dimension)
        assertEquals(listOf("model.onnx", "tokenizer.json"), spec.files.map { it.localName })
    }

    @Test fun registryPersistsImportsAndPinsAcrossReload() {
        val prefs = FeatureTestPreferences()
        val registry = EmbeddingModelRegistry(prefs)
        assertTrue(registry.localEntries().isEmpty())

        registry.putLocal(entry())
        registry.putLocal(entry().copy(id = "local-other-1", folderName = "other"))
        registry.putLocal(entry().copy(dimension = 128)) // same id replaces the earlier entry
        val reloaded = EmbeddingModelRegistry(prefs)
        assertEquals(listOf("local-field-notes-1", "local-other-1"), reloaded.localEntries().map { it.id }.sorted())
        assertEquals(128, reloaded.localEntries().first { it.id == "local-field-notes-1" }.dimension)

        reloaded.removeLocal("local-other-1")
        assertEquals(listOf("local-field-notes-1"), EmbeddingModelRegistry(prefs).localEntries().map { it.id })

        val pin = ModelPin(commit = "f".repeat(40), sha256ByPath = mapOf("onnx/model.onnx" to "9".repeat(64)))
        registry.savePin("potion-multilingual-128M", pin)
        assertEquals(pin, EmbeddingModelRegistry(prefs).pin("potion-multilingual-128M"))
        assertNull(EmbeddingModelRegistry(prefs).pin("potion-base-2M"))
    }

    @Test fun corruptRegistryJsonReadsAsEmpty() {
        assertTrue(EmbeddingModelRegistry.decodeLocal("[oops").isEmpty())
        assertTrue(EmbeddingModelRegistry.decodePins("{oops").isEmpty())
        assertTrue(EmbeddingModelRegistry.decodeLocal("""[{"id":"","dimension":0}]""").isEmpty())
    }

    private fun entry() = LocalModelEntry(
        id = "local-field-notes-1",
        folderName = "field notes",
        dimension = 256,
        modelBytes = 1_000L,
        tokenizerFileName = "tokenizer.json",
        tokenizerBytes = 500L
    )
}
