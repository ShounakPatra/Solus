package com.shounak.localmeshai.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SharedRequestPipelineTest {

    @Test
    fun testRequestProgressStatesAreDistinct() {
        val states: List<RequestProgress> = listOf(
            RequestProgress.PreparingInput,
            RequestProgress.LoadingModel,
            RequestProgress.ValidatingBackend,
            RequestProgress.ProcessingPrompt,
            RequestProgress.Generating
        )
        assertEquals(5, states.distinct().size)
    }

    @Test
    fun testRequestTerminalStatusValues() {
        assertEquals(3, RequestTerminalStatus.values().size)
        assertTrue(RequestTerminalStatus.values().contains(RequestTerminalStatus.Completed))
        assertTrue(RequestTerminalStatus.values().contains(RequestTerminalStatus.Stopped))
        assertTrue(RequestTerminalStatus.values().contains(RequestTerminalStatus.Failed))
    }

    @Test
    fun testPreparedAttachmentLifecycleAndOwnership() {
        val dummyFile = File("dummy.pdf")
        val attachment = PreparedAttachment(
            name = "document.pdf",
            mimeType = "application/pdf",
            durableFile = dummyFile,
            extractedText = "Sample document content extracted once.",
            ownsResources = false
        )

        assertEquals("document.pdf", attachment.name)
        assertEquals("application/pdf", attachment.mimeType)
        assertEquals("Sample document content extracted once.", attachment.extractedText)
        assertFalse(attachment.ownsResources)

        // Closing without owned resources is a safe no-op
        attachment.close()
    }

    @Test
    fun testInferenceExecutionResultProperties() {
        val metrics = InferenceMetrics(
            requestId = "req-1",
            sessionId = "sess-1",
            attempt = 1,
            ackLatencyMs = 12L,
            decodeDurationMs = 500L,
            generatedTokens = 15,
            isTokenCountEstimated = false,
            decodeThroughputTokPerSec = 30.0
        )

        val result = InferenceExecutionResult(
            text = "Hello world",
            status = RequestTerminalStatus.Completed,
            error = null,
            metrics = metrics
        )

        assertEquals("Hello world", result.text)
        assertEquals(RequestTerminalStatus.Completed, result.status)
        assertNull(result.error)
        assertNotNull(result.metrics)
        assertEquals(30.0, result.metrics?.decodeThroughputTokPerSec!!, 0.001)
    }

    @Test
    fun testFallbackRuntimeTrackedAndReleasedByCoordinator() = kotlinx.coroutines.runBlocking {
        val tempDir = java.nio.file.Files.createTempDirectory("fallback_lease_test").toFile()
        try {
            val modelFile = File(tempDir, "model.gguf").apply { writeBytes(ByteArray(32)) }
            val fakeCtx = object : android.content.ContextWrapper(null) {
                override fun getApplicationContext(): android.content.Context = this
                override fun getCacheDir(): File = File(tempDir, "cache").apply { mkdirs() }
                override fun getFilesDir(): File = File(tempDir, "files").apply { mkdirs() }
            }
            val manager = ChatInferenceManager(fakeCtx)
            val lease = com.shounak.localmeshai.utils.ModelArtifactStorage.leaseArtifact(modelFile)
            ChatInferenceManager::class.java.getDeclaredField("activeModelLease").apply {
                isAccessible = true
                set(manager, lease)
            }
            SharedRequestCoordinator.javaClass.getDeclaredField("fallbackChatManager").apply {
                isAccessible = true
                set(SharedRequestCoordinator, manager)
            }
            SharedRequestCoordinator.javaClass.getDeclaredField("loadedApiModelId").apply {
                isAccessible = true
                set(SharedRequestCoordinator, "custom_text_api_test")
            }
            SharedRequestCoordinator.javaClass.getDeclaredField("loadedApiModelPath").apply {
                isAccessible = true
                set(SharedRequestCoordinator, modelFile.absolutePath)
            }

            assertTrue(com.shounak.localmeshai.utils.ModelArtifactStorage.isArtifactLeased(modelFile))
            assertTrue(com.shounak.localmeshai.utils.ModelRuntimeCoordinator.isModelOrPathActive("custom_text_api_test"))
            assertTrue(com.shounak.localmeshai.utils.ModelRuntimeCoordinator.isModelOrPathActive(null, listOf(tempDir.canonicalPath)))

            // Releasing an unrelated model must NOT close the fallback manager.
            val unrelated = com.shounak.localmeshai.utils.ModelRuntimeCoordinator.releaseMatchingModel("other_model")
            assertEquals(ShutdownResult.Success, unrelated)
            assertTrue(com.shounak.localmeshai.utils.ModelArtifactStorage.isArtifactLeased(modelFile))

            // Releasing the matching model must close the fallback manager and drop its lease.
            val released = com.shounak.localmeshai.utils.ModelRuntimeCoordinator.releaseMatchingModel("custom_text_api_test")
            assertEquals(ShutdownResult.Success, released)
            assertFalse(com.shounak.localmeshai.utils.ModelArtifactStorage.isArtifactLeased(modelFile))
            assertFalse(com.shounak.localmeshai.utils.ModelRuntimeCoordinator.isModelOrPathActive("custom_text_api_test"))
        } finally {
            SharedRequestCoordinator.releaseFallbackChatRuntime()
            tempDir.deleteRecursively()
        }
    }

}
