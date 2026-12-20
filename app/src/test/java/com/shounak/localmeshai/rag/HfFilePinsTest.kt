package com.shounak.localmeshai.rag

import com.shounak.localmeshai.rag.embedding.EmbeddingModels
import com.shounak.localmeshai.rag.embedding.HfFilePins
import com.shounak.localmeshai.rag.embedding.HubFileEntry
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import java.io.IOException

class HfFilePinsTest {
    private val commit = "0123456789abcdef0123456789abcdef01234567"
    private val modelSha = "ab".repeat(32)
    private val tokenizerSha = "cd".repeat(32)
    private lateinit var server: MockWebServer

    @Before fun start() {
        server = MockWebServer()
        server.start()
    }

    @After fun stop() {
        server.shutdown()
    }

    @Test fun parsesCommitShaFromRevisionMetadata() {
        assertEquals(commit, HfFilePins.parseCommitSha("""{"id":"x/y","sha":"$commit"}"""))
        assertThrows(IOException::class.java) { HfFilePins.parseCommitSha("""{"id":"x/y"}""") }
        assertThrows(IOException::class.java) { HfFilePins.parseCommitSha("not json") }
    }

    @Test fun keepsOnlyRegularFilesWithValidLfsChecksums() {
        val json = """
            [
              {"type":"directory","path":"onnx","oid":"tree"},
              {"type":"file","path":"onnx/model.onnx","size":131,
               "lfs":{"oid":"${modelSha.uppercase()}","size":512365657}},
              {"type":"file","path":"tokenizer.json","size":900,
               "lfs":{"oid":"$tokenizerSha","size":18616131}},
              {"type":"file","path":"README.md","size":40},
              {"type":"file","path":"bad.bin","lfs":{"oid":"not-a-hash","size":1}},
              {"type":"file","path":"","lfs":{"oid":"$tokenizerSha","size":1}}
            ]
        """.trimIndent()
        val entries = HfFilePins.parseTreeEntries(json)
        assertEquals(setOf("onnx/model.onnx", "tokenizer.json"), entries.keys)
        assertEquals(HubFileEntry("onnx/model.onnx", 512_365_657L, modelSha), entries["onnx/model.onnx"])
        assertEquals(HubFileEntry("tokenizer.json", 18_616_131L, tokenizerSha), entries["tokenizer.json"])
    }

    @Test fun fallsBackToTopLevelSizeWhenLfsHasNone() {
        val json = """[{"type":"file","path":"a.bin","size":7,"lfs":{"oid":"$modelSha"}}]"""
        assertEquals(7L, HfFilePins.parseTreeEntries(json)["a.bin"]?.sizeBytes)
    }

    @Test fun unreadableTreeIsAnIoError() {
        assertThrows(IOException::class.java) { HfFilePins.parseTreeEntries("{") }
        assertNull(HfFilePins.parseTreeEntries("[]")["onnx/model.onnx"])
    }

    @Test fun resolvesCommitAndChecksumsFromHubListings() = runBlocking {
        server.dispatcher = hubDispatcher(modelSize = 4L, tokenizerSize = 3L)
        val spec = testSpec(modelSize = 4L, tokenizerSize = 3L)
        val resolved = HfFilePins.resolve(OkHttpClient(), spec, hubBase = hubBase())
        assertEquals(commit, resolved.revision)
        assertEquals(modelSha, resolved.model.sha256)
        assertEquals(tokenizerSha, resolved.vocab.sha256)
        assertEquals(false, resolved.needsHashes)
        assertEquals(spec.repository, resolved.repository)
    }

    @Test fun sizeMismatchOnHubFailsResolution() = runBlocking {
        server.dispatcher = hubDispatcher(modelSize = 999L, tokenizerSize = 3L)
        val spec = testSpec(modelSize = 4L, tokenizerSize = 3L)
        try {
            HfFilePins.resolve(OkHttpClient(), spec, hubBase = hubBase())
            throw AssertionError("Expected a size mismatch")
        } catch (expected: IOException) {
            assertEquals(true, expected.message.orEmpty().contains("expected 4"))
        }
    }

    private fun testSpec(modelSize: Long, tokenizerSize: Long) = EmbeddingModels.POTION_MULTILINGUAL_128M.copy(
        repository = "acme/tiny-embedder",
        model = EmbeddingModels.RemoteFile("onnx/model.onnx", "model.onnx", modelSize, ""),
        vocab = EmbeddingModels.RemoteFile("tokenizer.json", "tokenizer.json", tokenizerSize, "")
    )

    private fun hubBase(): String = server.url("/").toString().trimEnd('/')

    private fun hubDispatcher(modelSize: Long, tokenizerSize: Long) = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
            val path = request.path.orEmpty()
            val body = when {
                path == "/api/models/acme/tiny-embedder/revision/main" -> """{"id":"acme/tiny-embedder","sha":"$commit"}"""
                path == "/api/models/acme/tiny-embedder/tree/$commit" -> """
                    [{"type":"file","path":"tokenizer.json","lfs":{"oid":"$tokenizerSha","size":$tokenizerSize}},
                     {"type":"directory","path":"onnx"}]
                """.trimIndent()
                path == "/api/models/acme/tiny-embedder/tree/$commit/onnx" -> """
                    [{"type":"file","path":"onnx/model.onnx","lfs":{"oid":"$modelSha","size":$modelSize}}]
                """.trimIndent()
                else -> return MockResponse().setResponseCode(404)
            }
            return MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody(body)
        }
    }
}
