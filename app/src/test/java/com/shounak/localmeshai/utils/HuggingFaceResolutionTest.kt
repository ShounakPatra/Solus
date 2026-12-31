package com.shounak.localmeshai.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class HuggingFaceResolutionTest {

    @Test
    fun testProductionSelectionWithPlusCharacterInUrl() {
        val files = listOf(
            RepoFile(path = "models/model+chat.gguf", sizeBytes = 1000L),
            RepoFile(path = "models/model chat.gguf", sizeBytes = 2000L)
        )
        val allVariants = HuggingFaceModelResolver.groupVariants(
            ResolvedRepoInfo(repoId = "owner/repo", requestedRevision = "main", commitSha = "sha1", files = files)
        )

        // URL containing literal '+' in path must match model+chat.gguf, NOT model chat.gguf
        val input = "https://huggingface.co/owner/repo/blob/main/models/model+chat.gguf"
        val parsed = HuggingFaceModelResolver.parseInput(input)
        assertEquals("models/model+chat.gguf", parsed.path)

        val selection = HuggingFaceModelResolver.selectVariants(parsed, allVariants)
        assertNotNull("Preselected variant must not be null", selection.preselectedVariant)
        assertEquals("models/model+chat.gguf", selection.preselectedVariant?.mainFiles?.first()?.path)
        assertEquals(1000L, selection.preselectedVariant?.mainFiles?.first()?.sizeBytes)
    }

    @Test
    fun testProductionSelectionWithEncodedPlusInUrl() {
        val files = listOf(
            RepoFile(path = "models/model+chat.gguf", sizeBytes = 1000L),
            RepoFile(path = "models/model chat.gguf", sizeBytes = 2000L)
        )
        val allVariants = HuggingFaceModelResolver.groupVariants(
            ResolvedRepoInfo(repoId = "owner/repo", requestedRevision = "main", commitSha = "sha1", files = files)
        )

        // URL containing '%2B' in path decodes once to '+' and matches model+chat.gguf without double-decoding to space
        val input = "https://huggingface.co/owner/repo/blob/main/models/model%2Bchat.gguf"
        val parsed = HuggingFaceModelResolver.parseInput(input)
        assertEquals("models/model+chat.gguf", parsed.path)

        val selection = HuggingFaceModelResolver.selectVariants(parsed, allVariants)
        assertNotNull(selection.preselectedVariant)
        assertEquals("models/model+chat.gguf", selection.preselectedVariant?.mainFiles?.first()?.path)
    }

    @Test
    fun testProductionSelectionWithPercentTwentyEncodingInUrl() {
        val files = listOf(
            RepoFile(path = "models/model%20chat.gguf", sizeBytes = 1500L),
            RepoFile(path = "models/model chat.gguf", sizeBytes = 2500L)
        )
        val allVariants = HuggingFaceModelResolver.groupVariants(
            ResolvedRepoInfo(repoId = "owner/repo", requestedRevision = "main", commitSha = "sha1", files = files)
        )

        // URL containing '%2520' decodes to literal '%20' and must match model%20chat.gguf, NOT model chat.gguf
        val input = "https://huggingface.co/owner/repo/blob/main/models/model%2520chat.gguf"
        val parsed = HuggingFaceModelResolver.parseInput(input)
        assertEquals("models/model%20chat.gguf", parsed.path)

        val selection = HuggingFaceModelResolver.selectVariants(parsed, allVariants)
        assertNotNull(selection.preselectedVariant)
        assertEquals("models/model%20chat.gguf", selection.preselectedVariant?.mainFiles?.first()?.path)
        assertEquals(1500L, selection.preselectedVariant?.mainFiles?.first()?.sizeBytes)
    }

    @Test
    fun testProductionSelectionWithSpacesInUrl() {
        val files = listOf(
            RepoFile(path = "models/model chat.gguf", sizeBytes = 2500L)
        )
        val allVariants = HuggingFaceModelResolver.groupVariants(
            ResolvedRepoInfo(repoId = "owner/repo", requestedRevision = "main", commitSha = "sha1", files = files)
        )

        val input = "https://huggingface.co/owner/repo/blob/main/models/model%20chat.gguf"
        val parsed = HuggingFaceModelResolver.parseInput(input)
        assertEquals("models/model chat.gguf", parsed.path)

        val selection = HuggingFaceModelResolver.selectVariants(parsed, allVariants)
        assertNotNull(selection.preselectedVariant)
        assertEquals("models/model chat.gguf", selection.preselectedVariant?.mainFiles?.first()?.path)
    }

    @Test
    fun testProductionSelectionDistinguishesIdenticalBasenamesInDifferentFolders() {
        val files = listOf(
            RepoFile(path = "folder-A/model.gguf", sizeBytes = 1000L),
            RepoFile(path = "folder-B/model.gguf", sizeBytes = 2000L)
        )
        val allVariants = HuggingFaceModelResolver.groupVariants(
            ResolvedRepoInfo(repoId = "owner/repo", requestedRevision = "main", commitSha = "sha1", files = files)
        )

        val inputB = "https://huggingface.co/owner/repo/blob/main/folder-B/model.gguf"
        val parsedB = HuggingFaceModelResolver.parseInput(inputB)
        val selectionB = HuggingFaceModelResolver.selectVariants(parsedB, allVariants)
        assertNotNull(selectionB.preselectedVariant)
        assertEquals("folder-B/model.gguf", selectionB.preselectedVariant?.mainFiles?.first()?.path)
        assertEquals(2000L, selectionB.preselectedVariant?.mainFiles?.first()?.sizeBytes)

        val inputA = "https://huggingface.co/owner/repo/blob/main/folder-A/model.gguf"
        val parsedA = HuggingFaceModelResolver.parseInput(inputA)
        val selectionA = HuggingFaceModelResolver.selectVariants(parsedA, allVariants)
        assertNotNull(selectionA.preselectedVariant)
        assertEquals("folder-A/model.gguf", selectionA.preselectedVariant?.mainFiles?.first()?.path)
        assertEquals(1000L, selectionA.preselectedVariant?.mainFiles?.first()?.sizeBytes)
    }

    @Test
    fun testProductionSelectionThrowsOnMissingExactFile() {
        val files = listOf(
            RepoFile(path = "folder-A/model.gguf", sizeBytes = 1000L)
        )
        val allVariants = HuggingFaceModelResolver.groupVariants(
            ResolvedRepoInfo(repoId = "owner/repo", requestedRevision = "main", commitSha = "sha1", files = files)
        )

        val inputMissing = "https://huggingface.co/owner/repo/blob/main/folder-B/model.gguf"
        val parsedMissing = HuggingFaceModelResolver.parseInput(inputMissing)

        assertThrows(NoSuchElementException::class.java) {
            HuggingFaceModelResolver.selectVariants(parsedMissing, allVariants)
        }
    }

    @Test
    fun testProductionSelectionSelectsCompleteVariantForExactShard() {
        val files = listOf(
            RepoFile(path = "sub/model-00001-of-00002.gguf", sizeBytes = 1000L),
            RepoFile(path = "sub/model-00002-of-00002.gguf", sizeBytes = 1000L)
        )
        val allVariants = HuggingFaceModelResolver.groupVariants(
            ResolvedRepoInfo(repoId = "owner/repo", requestedRevision = "main", commitSha = "sha1", files = files)
        )
        assertEquals(1, allVariants.size)

        val inputShard = "https://huggingface.co/owner/repo/blob/main/sub/model-00002-of-00002.gguf"
        val parsedShard = HuggingFaceModelResolver.parseInput(inputShard)

        val selection = HuggingFaceModelResolver.selectVariants(parsedShard, allVariants)
        val matched = selection.preselectedVariant
        assertNotNull(matched)
        assertTrue("Must be identified as split", matched!!.isSplit)
        assertEquals("Must contain all 2 shards", 2, matched.mainFiles.size)
        assertEquals("sub/model-00001-of-00002.gguf", matched.mainFiles[0].path)
        assertEquals("sub/model-00002-of-00002.gguf", matched.mainFiles[1].path)
    }

    @Test
    fun testProductionSelectionRequiresExplicitSelectionForRepoAndFolder() {
        val files = listOf(
            RepoFile(path = "folder-A/model1.gguf", sizeBytes = 1000L),
            RepoFile(path = "folder-B/model2.gguf", sizeBytes = 2000L)
        )
        val allVariants = HuggingFaceModelResolver.groupVariants(
            ResolvedRepoInfo(repoId = "owner/repo", requestedRevision = "main", commitSha = "sha1", files = files)
        )

        // Repo home link requires explicit selection (preselected = null)
        val repoParsed = HuggingFaceModelResolver.parseInput("https://huggingface.co/owner/repo")
        val repoSelection = HuggingFaceModelResolver.selectVariants(repoParsed, allVariants)
        assertNull("Repository link must require explicit variant selection", repoSelection.preselectedVariant)
        assertEquals(2, repoSelection.variants.size)

        // Folder link requires explicit selection and filters to folder
        val folderParsed = HuggingFaceModelResolver.parseInput("https://huggingface.co/owner/repo/tree/main/folder-A")
        val folderSelection = HuggingFaceModelResolver.selectVariants(folderParsed, allVariants)
        assertNull("Folder link must require explicit variant selection", folderSelection.preselectedVariant)
        assertEquals(1, folderSelection.variants.size)
        assertEquals("folder-A/model1.gguf", folderSelection.variants.first().mainFiles.first().path)
    }

    @Test
    fun testVisionAutoDetectionAndGenericProjectorMatching() {
        assertTrue(HuggingFaceModelResolver.detectIsVision(pipelineTag = "image-text-to-text", repoId = "org/model"))
        assertTrue(HuggingFaceModelResolver.detectIsVision(repoId = "unsloth/gemma-4-E2B-it-GGUF"))
        assertTrue(
            HuggingFaceModelResolver.detectIsVision(
                repoId = "org/custom",
                files = listOf(RepoFile("model.gguf"), RepoFile("mmproj-Q8_0.gguf"))
            )
        )
        assertFalse(HuggingFaceModelResolver.detectIsVision(pipelineTag = "text-to-image", repoId = "org/flux-vision"))
        assertFalse(HuggingFaceModelResolver.detectIsVision(pipelineTag = "text-generation", repoId = "org/llama-3.2-1b"))

        val gemmaRepo = ResolvedRepoInfo(
            repoId = "unsloth/gemma-4-E2B-it-GGUF",
            requestedRevision = "main",
            commitSha = "abc123",
            files = listOf(
                RepoFile("gemma-4-E2B-it-IQ4_NL.gguf", 4_030_000_000L),
                RepoFile("mmproj-BF16.gguf", 900_000_000L),
                RepoFile("mmproj-Q8_0.gguf", 600_000_000L)
            )
        )
        val gemmaVariant = HuggingFaceModelResolver.groupVariants(gemmaRepo).single()
        assertEquals("mmproj-Q8_0.gguf", gemmaVariant.projectorFile?.fileName)
        assertTrue(gemmaVariant.hasVisionCapability)
        val gemmaSpec = HuggingFaceModelResolver.createDownloadSpec(gemmaRepo, gemmaVariant, "gemma-v", gemmaVariant.projectorFile)
        assertTrue(gemmaSpec.capabilities.supportsVision)

        val liteRtVisionRepo = ResolvedRepoInfo(
            repoId = "google/gemma-4-E2B-it-litert",
            requestedRevision = "main",
            commitSha = "def456",
            pipelineTag = "image-text-to-text",
            files = listOf(RepoFile("gemma-4-E2B-it.litertlm", 2_500_000_000L))
        )
        val liteRtVariant = HuggingFaceModelResolver.groupVariants(liteRtVisionRepo).single()
        assertTrue(liteRtVisionRepo.isVision)
        assertTrue(liteRtVisionRepo.isAudio)
        assertTrue(liteRtVisionRepo.isMultimodal)
        assertTrue(liteRtVariant.hasVisionCapability)
        assertTrue(liteRtVariant.hasAudioCapability)
        assertTrue(liteRtVariant.hasMultimodalCapability)
        val liteRtSpec = HuggingFaceModelResolver.createDownloadSpec(liteRtVisionRepo, liteRtVariant, "gemma-l")
        assertTrue(liteRtSpec.capabilities.supportsVision)
        assertTrue(liteRtSpec.capabilities.supportsAudio)

        // Audio-only ASR repo detects audio, not vision.
        assertTrue(HuggingFaceModelResolver.detectIsAudio(pipelineTag = "automatic-speech-recognition", repoId = "openai/whisper-small"))
        assertFalse(HuggingFaceModelResolver.detectIsVision(pipelineTag = "automatic-speech-recognition", repoId = "openai/whisper-small"))
        // Omni repo detects both vision and audio.
        assertTrue(HuggingFaceModelResolver.detectIsAudio(pipelineTag = "any-to-any", repoId = "Qwen/Qwen2.5-Omni-3B"))
        assertTrue(HuggingFaceModelResolver.detectIsVision(pipelineTag = "any-to-any", repoId = "Qwen/Qwen2.5-Omni-3B"))
        // Text-to-image repos must never be flagged as audio or vision input.
        assertFalse(HuggingFaceModelResolver.detectIsAudio(pipelineTag = "text-to-image", repoId = "org/omni-flux"))
        assertFalse(HuggingFaceModelResolver.detectIsVision(pipelineTag = "text-to-image", repoId = "org/omni-flux"))
        assertFalse(HuggingFaceModelResolver.detectIsSpeech(pipelineTag = "text-to-image", repoId = "org/whisper-flux"))
        // Pure text repo remains text-only.
        assertFalse(HuggingFaceModelResolver.detectIsAudio(pipelineTag = "text-generation", repoId = "org/llama-3.2-1b"))
        assertFalse(HuggingFaceModelResolver.detectIsSpeech(pipelineTag = "text-generation", repoId = "org/llama-3.2-1b"))

        // Dedicated Speech Recognition (STT/ASR) repo detection & task mapping.
        val whisperRepo = ResolvedRepoInfo(
            repoId = "openai/whisper-tiny",
            requestedRevision = "main",
            commitSha = "111222",
            pipelineTag = "automatic-speech-recognition",
            files = listOf(RepoFile("whisper-tiny.onnx", 45_000_000L))
        )
        assertTrue(whisperRepo.isSpeech)
        assertTrue(whisperRepo.isSpeechRecognition)
        assertFalse(whisperRepo.isTextToSpeech)
        assertFalse(whisperRepo.isVision)
        assertFalse(whisperRepo.isMultimodal)
        val whisperVariant = HuggingFaceModelResolver.groupVariants(whisperRepo).single()
        assertTrue(whisperVariant.isSpeechModel)
        assertEquals("Speech (STT) • Onnx", whisperVariant.backendDisplayLabel)
        val whisperSpec = HuggingFaceModelResolver.createDownloadSpec(whisperRepo, whisperVariant, "whisper-tiny")
        assertEquals(com.shounak.localmeshai.models.ModelTask.SpeechRecognition, whisperSpec.capabilities.task)
        assertTrue(whisperSpec.capabilities.supportsAudio)
        assertFalse(whisperSpec.capabilities.supportsText)

        // Dedicated Text-to-Speech (TTS) repo detection.
        val kokoroRepo = ResolvedRepoInfo(
            repoId = "hexgrad/Kokoro-82M",
            requestedRevision = "main",
            commitSha = "333444",
            pipelineTag = "text-to-speech",
            files = listOf(RepoFile("kokoro-82m.onnx", 85_000_000L))
        )
        assertTrue(kokoroRepo.isSpeech)
        assertTrue(kokoroRepo.isTextToSpeech)
        assertFalse(kokoroRepo.isSpeechRecognition)
        assertFalse(kokoroRepo.isVision)
        val kokoroVariant = HuggingFaceModelResolver.groupVariants(kokoroRepo).single()
        assertTrue(kokoroVariant.isTextToSpeechModel)
        assertEquals("Speech (TTS) • Onnx", kokoroVariant.backendDisplayLabel)

        // General multimodal chat models like Gemma 4 must NOT be classified as speech-only.
        assertFalse(liteRtVisionRepo.isSpeech)
        assertTrue(liteRtVisionRepo.isMultimodal)

        assertEquals("2m", HuggingFaceModelResolver.formatCompactCount(2_000_000L))
        assertEquals("173.95k", HuggingFaceModelResolver.formatCompactCount(173_950L))
        assertEquals("404", HuggingFaceModelResolver.formatCompactCount(404L))
    }
}
