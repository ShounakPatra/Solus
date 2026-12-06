package com.shounak.localmeshai.utils

import com.shounak.localmeshai.models.ModelInfo
import com.shounak.localmeshai.models.ModelStatus

/**
 * Matches imported/custom model definitions against built-in catalog models (and other existing
 * entries) by normalized download URL, Hugging Face repository + primary artifact filename, or
 * SHA-256 digest so the same model never appears twice in Model Manager.
 */
internal object CatalogImportDeduplicator {

    data class ReconciliationResult(
        val adoptedCatalogModels: List<ModelInfo>,
        val unmatchedCustomModels: List<ModelInfo>,
        val adoptedCustomIdsByCatalogId: Map<String, Set<String>>
    )

    fun extractHuggingFaceRepo(rawUrlOrRepo: String?): String? {
        val clean = rawUrlOrRepo?.trim()?.takeIf { it.isNotBlank() } ?: return null
        if (!clean.contains("://")) {
            val parts = clean.split('/').filter { it.isNotBlank() }
            return if (parts.size >= 2 && !parts[0].contains('@') && !parts[0].contains(':')) {
                "${parts[0]}/${parts[1]}".lowercase()
            } else null
        }
        val uri = runCatching { java.net.URI(clean) }.getOrNull() ?: return null
        val host = uri.host?.lowercase() ?: return null
        if (host != "huggingface.co" && host != "www.huggingface.co") return null
        val segments = uri.path.orEmpty().split('/').filter { it.isNotBlank() }
        if (segments.size < 2) return null
        return "${segments[0]}/${segments[1]}".lowercase()
    }

    fun canonicalDownloadUrl(rawUrl: String?): String? {
        val clean = rawUrl?.trim()?.takeIf { it.isNotBlank() } ?: return null
        val normalized = ModelDownloadUrlPolicy.normalizeUrl(clean)
        val withoutDownloadQuery = normalized
            .replace(Regex("""([?&])download=true(&|$)""", RegexOption.IGNORE_CASE)) { m ->
                if (m.groupValues[1] == "?" && m.groupValues[2] == "&") "?"
                else if (m.groupValues[2] == "&") "&"
                else ""
            }
            .trimEnd('?', '&', '/')
        return withoutDownloadQuery.lowercase()
    }

    private fun primaryUrl(model: ModelInfo): String? =
        model.url?.takeIf { it.isNotBlank() }
            ?: model.downloadSpec?.artifacts?.firstOrNull()?.downloadUrl?.takeIf { it.isNotBlank() }

    private fun primarySha256(model: ModelInfo): String? =
        model.sha256?.takeIf { it.isNotBlank() }
            ?: model.downloadSpec?.artifacts?.firstOrNull()?.expectedSha256?.takeIf { it.isNotBlank() }

    private fun primaryFileName(model: ModelInfo): String =
        model.fileName.ifBlank {
            model.downloadSpec?.artifacts?.firstOrNull()?.fileName.orEmpty()
        }.substringAfterLast('/').trim()

    private fun primaryRepo(model: ModelInfo): String? =
        model.downloadSpec?.repository?.trim()?.takeIf { it.isNotBlank() }?.lowercase()
            ?: extractHuggingFaceRepo(primaryUrl(model))
            ?: extractHuggingFaceRepo(model.modelPageUrl)

    fun matches(
        existing: ModelInfo,
        candidateUrl: String? = null,
        candidateRepo: String? = null,
        candidateFileName: String? = null,
        candidateSha256: String? = null
    ): Boolean {
        val existingSha = primarySha256(existing)?.trim()?.lowercase()
        val targetSha = candidateSha256?.trim()?.lowercase()?.takeIf { it.isNotBlank() }
        if (!existingSha.isNullOrBlank() && !targetSha.isNullOrBlank() && existingSha == targetSha) {
            return true
        }

        val existingCanonicalUrl = canonicalDownloadUrl(primaryUrl(existing))
        val targetCanonicalUrl = canonicalDownloadUrl(candidateUrl)
        if (!existingCanonicalUrl.isNullOrBlank() && !targetCanonicalUrl.isNullOrBlank() &&
            existingCanonicalUrl == targetCanonicalUrl
        ) {
            return true
        }

        val existingRepo = primaryRepo(existing)
        val targetRepo = candidateRepo?.trim()?.lowercase()?.takeIf { it.isNotBlank() }
            ?: extractHuggingFaceRepo(candidateUrl)
        val existingFile = primaryFileName(existing)
        val targetFile = candidateFileName?.substringAfterLast('/')?.trim().orEmpty()
        if (!existingRepo.isNullOrBlank() && !targetRepo.isNullOrBlank() &&
            existingRepo == targetRepo &&
            existingFile.isNotBlank() && targetFile.isNotBlank() &&
            existingFile.equals(targetFile, ignoreCase = true)
        ) {
            return true
        }
        return false
    }

    fun findMatch(
        models: List<ModelInfo>,
        candidateUrl: String? = null,
        candidateRepo: String? = null,
        candidateFileName: String? = null,
        candidateSha256: String? = null
    ): ModelInfo? {
        // Prefer built-in catalog models over custom entries if both somehow exist
        return models.firstOrNull { !it.isCustom && matches(it, candidateUrl, candidateRepo, candidateFileName, candidateSha256) }
            ?: models.firstOrNull { matches(it, candidateUrl, candidateRepo, candidateFileName, candidateSha256) }
    }

    fun reconcileCatalogAndCustom(
        catalogModels: List<ModelInfo>,
        customModels: List<ModelInfo>
    ): ReconciliationResult {
        val mutableCatalog = catalogModels.toMutableList()
        val unmatchedCustom = mutableListOf<ModelInfo>()
        val adoptedIds = linkedMapOf<String, MutableSet<String>>()

        for (custom in customModels) {
            val matchIdx = mutableCatalog.indexOfFirst { catalog ->
                matches(
                    existing = catalog,
                    candidateUrl = primaryUrl(custom),
                    candidateRepo = primaryRepo(custom),
                    candidateFileName = primaryFileName(custom),
                    candidateSha256 = primarySha256(custom)
                )
            }
            if (matchIdx < 0) {
                unmatchedCustom.add(custom)
                continue
            }

            val catalog = mutableCatalog[matchIdx]
            adoptedIds.getOrPut(catalog.id) { linkedSetOf() }.add(custom.id)

            val shouldAdoptState = when {
                catalog.status == ModelStatus.Available && catalog.localPath != null -> false
                custom.status == ModelStatus.Available && !custom.localPath.isNullOrBlank() -> true
                catalog.status == ModelStatus.NotDownloaded && custom.status != ModelStatus.NotDownloaded -> true
                else -> false
            }

            if (shouldAdoptState) {
                mutableCatalog[matchIdx] = catalog.copy(
                    status = custom.status,
                    progress = if (custom.status == ModelStatus.Available) 1f else custom.progress,
                    downloadedBytes = custom.downloadedBytes,
                    totalBytes = custom.totalBytes.takeIf { it > 0L } ?: catalog.totalBytes,
                    localPath = custom.localPath,
                    errorMessage = custom.errorMessage,
                    downloadedAt = custom.downloadedAt,
                    bundle = custom.bundle ?: catalog.bundle,
                    loadRestriction = custom.loadRestriction ?: catalog.loadRestriction,
                    downloadStartedAt = custom.downloadStartedAt
                )
            }
        }

        return ReconciliationResult(
            adoptedCatalogModels = mutableCatalog,
            unmatchedCustomModels = unmatchedCustom,
            adoptedCustomIdsByCatalogId = adoptedIds
        )
    }
}
