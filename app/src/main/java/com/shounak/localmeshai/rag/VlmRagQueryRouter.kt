package com.shounak.localmeshai.rag

import com.shounak.localmeshai.models.state.WorkspaceCitation
import com.shounak.localmeshai.rag.parsing.ContentBlockType
import com.shounak.localmeshai.rag.store.RagSearchResult
import java.io.File

data class VlmRagRoutingResult(
    val effectivePrompt: String,
    val attachedFigureFiles: List<File>,
    val usedVisualAttachments: Boolean
)

/**
 * Coordinates on-demand Visual Inspection at query time (without any ingestion-time VLM calls):
 * - When retrieved chunks include `IMAGE` blocks and the loaded runtime supports Vision and VLM-enhanced
 *   RAG is enabled, attaches the top 1-2 unique figure images alongside their text/caption context.
 * - When running on a text-only model or when toggled off, attaches zero images and relies cleanly
 *   on the injected `[Page X, Figure]` caption and surrounding text.
 */
object VlmRagQueryRouter {

    const val DEFAULT_MAX_ATTACHED_FIGURES = 2

    fun route(
        prompt: String,
        ragMatches: List<RagSearchResult> = emptyList(),
        workspaceCitations: List<WorkspaceCitation> = emptyList(),
        modelSupportsVision: Boolean,
        enableVlmEnhancedRag: Boolean,
        maxAttachedFigures: Int = DEFAULT_MAX_ATTACHED_FIGURES,
        imagePreparationForVision: ((File) -> File?)? = null
    ): VlmRagRoutingResult {
        val candidatePaths = LinkedHashSet<String>()

        workspaceCitations
            .sortedByDescending { it.hybridScore }
            .forEach { hit ->
                val mp = hit.mediaPath?.trim()
                if (!mp.isNullOrBlank() && (hit.blockType == ContentBlockType.IMAGE.wireName || File(mp).isFile)) {
                    candidatePaths.add(mp)
                }
            }

        ragMatches
            .sortedByDescending { it.similarity }
            .forEach { match ->
                val mp = match.chunk.mediaPath?.trim()
                if (!mp.isNullOrBlank() && (match.chunk.blockType == ContentBlockType.IMAGE.wireName || File(mp).isFile)) {
                    candidatePaths.add(mp)
                }
            }

        if (!modelSupportsVision || !enableVlmEnhancedRag || maxAttachedFigures <= 0 || candidatePaths.isEmpty()) {
            return VlmRagRoutingResult(
                effectivePrompt = prompt,
                attachedFigureFiles = emptyList(),
                usedVisualAttachments = false
            )
        }

        val attachedFiles = ArrayList<File>(maxAttachedFigures)
        for (rawPath in candidatePaths) {
            if (attachedFiles.size >= maxAttachedFigures) break
            val source = File(rawPath)
            if (!source.isFile || source.length() <= 0L) continue
            val prepared = imagePreparationForVision?.invoke(source)?.takeIf { it.isFile && it.length() > 0L } ?: source
            if (attachedFiles.none { it.absolutePath == prepared.absolutePath }) {
                attachedFiles.add(prepared)
            }
        }

        if (attachedFiles.isEmpty()) {
            return VlmRagRoutingResult(
                effectivePrompt = prompt,
                attachedFigureFiles = emptyList(),
                usedVisualAttachments = false
            )
        }

        val visualInstruction =
            "\n\n[Visual RAG Inspection: ${attachedFiles.size} retrieved document figure image(s) are attached alongside their text captions above. Inspect the visual charts/diagrams directly to answer accurately.]"
        val augmented = if (prompt.contains("[Visual RAG Inspection:")) prompt else "$prompt$visualInstruction"

        return VlmRagRoutingResult(
            effectivePrompt = augmented,
            attachedFigureFiles = attachedFiles,
            usedVisualAttachments = true
        )
    }
}
