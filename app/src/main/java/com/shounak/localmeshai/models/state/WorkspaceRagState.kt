package com.shounak.localmeshai.models.state

import androidx.compose.runtime.Immutable

enum class WorkspaceIndexStatus {
    READY,
    NEEDS_REINDEX,
    CORRUPT
}

@Immutable
data class KnowledgeWorkspaceMetadata(
    val id: String,
    val name: String,
    val description: String = "",
    val embedderId: String,
    val dimension: Int,
    val distanceMetric: String = "cosine",
    val documentCount: Int = 0,
    val chunkCount: Int = 0,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val status: WorkspaceIndexStatus = WorkspaceIndexStatus.READY,
    val statusReason: String? = null
)

@Immutable
data class WorkspaceCitation(
    val workspaceId: String,
    val workspaceName: String,
    val documentId: String,
    val documentName: String,
    val chunkIndex: Int,
    val text: String,
    val denseScore: Float,
    val lexicalScore: Float,
    val hybridScore: Float,
    val sectionHeading: String? = null,
    val blockType: String = "text",
    val pageIdx: Int? = null,
    val mediaPath: String? = null
) {
    val scorePercent: Int
        get() = (hybridScore.coerceIn(0f, 1f) * 100f).toInt()
}

@Immutable
data class WorkspaceRagUiState(
    val workspaces: List<KnowledgeWorkspaceMetadata> = emptyList(),
    val activeEmbedderId: String = "universal-fnv1a-384",
    val activeDimension: Int = 384,
    val isLoading: Boolean = false,
    val isBusy: Boolean = false,
    val error: String? = null
)
