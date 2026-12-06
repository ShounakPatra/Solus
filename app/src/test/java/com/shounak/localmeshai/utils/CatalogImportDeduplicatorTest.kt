package com.shounak.localmeshai.utils

import com.shounak.localmeshai.ai.image.StableDiffusionCatalog
import com.shounak.localmeshai.models.ModelCatalog
import com.shounak.localmeshai.models.ModelFormat
import com.shounak.localmeshai.models.ModelInfo
import com.shounak.localmeshai.models.ModelStatus
import com.shounak.localmeshai.models.ModelType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogImportDeduplicatorTest {
    @Test
    fun `findMatch identifies built-in catalog model from same HF link or repo and filename`() {
        val catalog = ModelCatalog.defaultModels

        val byDirectUrl = CatalogImportDeduplicator.findMatch(
            models = catalog,
            candidateUrl = "https://huggingface.co/darkmaniac7/TokForge-DreamShaper-LCM-GGUF-q4/resolve/main/dreamshaper-7-lcm-q4_0.gguf"
        )
        assertNotNull(byDirectUrl)
        assertEquals(StableDiffusionCatalog.DREAMSHAPER_LCM_Q4_MODEL_ID, byDirectUrl!!.id)

        val byBlobUrl = CatalogImportDeduplicator.findMatch(
            models = catalog,
            candidateUrl = "https://huggingface.co/darkmaniac7/TokForge-DreamShaper-LCM-GGUF-q4/blob/main/dreamshaper-7-lcm-q4_0.gguf"
        )
        assertEquals(StableDiffusionCatalog.DREAMSHAPER_LCM_Q4_MODEL_ID, byBlobUrl?.id)

        val byRepoAndFile = CatalogImportDeduplicator.findMatch(
            models = catalog,
            candidateRepo = "darkmaniac7/TokForge-DreamShaper-LCM-GGUF-q4",
            candidateFileName = "dreamshaper-7-lcm-q4_0.gguf"
        )
        assertEquals(StableDiffusionCatalog.DREAMSHAPER_LCM_Q4_MODEL_ID, byRepoAndFile?.id)

        val differentFileInSameRepo = CatalogImportDeduplicator.findMatch(
            models = catalog,
            candidateRepo = "darkmaniac7/TokForge-DreamShaper-LCM-GGUF-q4",
            candidateFileName = "dreamshaper-7-lcm-f16.gguf"
        )
        assertNull(differentFileInSameRepo)
    }

    @Test
    fun `reconcileCatalogAndCustom merges downloaded custom import onto matching catalog card without duplicate`() {
        val catalogCard = StableDiffusionCatalog.createCatalogModelInfo()
        val importedCustom = ModelInfo(
            id = "custom_dreamshaper_123",
            name = "dreamshaper-7-lcm-q4_0",
            size = "1.5 GiB",
            status = ModelStatus.Available,
            type = ModelType.Text,
            fileName = "dreamshaper-7-lcm-q4_0.gguf",
            description = "Image • stable-diffusion.cpp GGUF model from darkmaniac7/TokForge-DreamShaper-LCM-GGUF-q4",
            backend = StableDiffusionCatalog.SD_BACKEND_LABEL,
            deviceTarget = "All supported chipsets",
            url = "https://huggingface.co/darkmaniac7/TokForge-DreamShaper-LCM-GGUF-q4/resolve/main/dreamshaper-7-lcm-q4_0.gguf?download=true",
            modelPageUrl = "https://huggingface.co/darkmaniac7/TokForge-DreamShaper-LCM-GGUF-q4",
            localPath = "/data/user/0/com.shounak.localmeshai/files/models/custom_dreamshaper_123/dreamshaper-7-lcm-q4_0.gguf",
            progress = 1f,
            downloadedBytes = 1_625_041_920L,
            totalBytes = 1_625_041_920L,
            downloadedAt = 123456L
        )
        val unrelatedCustom = ModelInfo(
            id = "custom_other_456",
            name = "Some Other Custom",
            size = "500 MiB",
            status = ModelStatus.Available,
            type = ModelType.Text,
            fileName = "other-q4.gguf",
            description = "Custom",
            backend = ModelFormat.GGUF.backendLabel,
            deviceTarget = "All supported chipsets",
            url = "https://huggingface.co/someone/other-gguf/resolve/main/other-q4.gguf?download=true"
        )

        val result = CatalogImportDeduplicator.reconcileCatalogAndCustom(
            catalogModels = listOf(catalogCard),
            customModels = listOf(importedCustom, unrelatedCustom)
        )

        assertEquals(1, result.adoptedCatalogModels.size)
        val mergedCatalog = result.adoptedCatalogModels.single()
        assertEquals(catalogCard.id, mergedCatalog.id)
        assertEquals("DreamShaper 7 LCM (Q4_0 GGUF)", mergedCatalog.name)
        assertEquals(ModelStatus.Available, mergedCatalog.status)
        assertEquals(importedCustom.localPath, mergedCatalog.localPath)
        assertEquals(1f, mergedCatalog.progress, 0.001f)
        assertEquals(setOf("custom_dreamshaper_123"), result.adoptedCustomIdsByCatalogId[catalogCard.id])

        assertEquals(1, result.unmatchedCustomModels.size)
        assertEquals("custom_other_456", result.unmatchedCustomModels.single().id)
        assertFalse(result.unmatchedCustomModels.any { it.id == "custom_dreamshaper_123" })
    }
}
