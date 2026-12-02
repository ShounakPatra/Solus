package com.shounak.localmeshai.rag.parsing

/** Canonical modality tag for typed RAG content blocks. */
enum class ContentBlockType(val wireName: String) {
    TEXT("text"),
    TABLE("table"),
    IMAGE("image"),
    EQUATION("equation");

    companion object {
        fun fromWire(value: String?): ContentBlockType {
            val normalized = value?.trim()?.lowercase() ?: return TEXT
            return entries.firstOrNull { it.wireName == normalized } ?: TEXT
        }
    }
}

/**
 * Lightweight, zero-LLM multimodal content unit modeled on RAG-Anything's content_list contract.
 */
sealed interface MultimodalContentBlock {
    val blockType: ContentBlockType
    val pageIdx: Int
    val sectionHeading: String?

    data class TextBlock(
        val text: String,
        override val pageIdx: Int = 0,
        override val sectionHeading: String? = null
    ) : MultimodalContentBlock {
        override val blockType: ContentBlockType = ContentBlockType.TEXT
    }

    data class TableBlock(
        val markdownTable: String,
        val caption: String? = null,
        override val pageIdx: Int = 0,
        override val sectionHeading: String? = null
    ) : MultimodalContentBlock {
        override val blockType: ContentBlockType = ContentBlockType.TABLE
    }

    data class ImageBlock(
        val localImgPath: String,
        val caption: String? = null,
        val surroundingText: String = "",
        override val pageIdx: Int = 0,
        override val sectionHeading: String? = null
    ) : MultimodalContentBlock {
        override val blockType: ContentBlockType = ContentBlockType.IMAGE
    }

    data class EquationBlock(
        val latex: String,
        val surroundingText: String = "",
        override val pageIdx: Int = 0,
        override val sectionHeading: String? = null
    ) : MultimodalContentBlock {
        override val blockType: ContentBlockType = ContentBlockType.EQUATION
    }
}

/** Media & citation formatting helpers that enrich static embeddings without LLM ingestion calls. */
object MultimodalBlockFormatter {

    fun mediaPathOrNull(block: MultimodalContentBlock): String? =
        (block as? MultimodalContentBlock.ImageBlock)?.localImgPath?.takeIf { it.isNotBlank() }

    /**
     * Builds the deterministic string passed into embedding & hybrid lexical indexing.
     * Prepends section heading and figure/table caption so static `potion-base-2M` vectors
     * retain structural and visual context without building an LLM knowledge graph.
     */
    fun toIndexedText(block: MultimodalContentBlock): String {
        val heading = block.sectionHeading?.trim()?.takeIf { it.isNotBlank() }
        return buildString {
            if (heading != null) {
                append("[Section: ").append(heading).append("]\n")
            }
            when (block) {
                is MultimodalContentBlock.TextBlock -> {
                    append(block.text.trim())
                }
                is MultimodalContentBlock.TableBlock -> {
                    append("[Page ").append(block.pageIdx + 1).append(", Table]\n")
                    val cap = block.caption?.trim()?.takeIf { it.isNotBlank() }
                    if (cap != null) {
                        append("Caption: ").append(cap).append('\n')
                    }
                    append(block.markdownTable.trim())
                }
                is MultimodalContentBlock.ImageBlock -> {
                    append("[Page ").append(block.pageIdx + 1).append(", Figure]\n")
                    val cap = block.caption?.trim()?.takeIf { it.isNotBlank() }
                    if (cap != null) {
                        append("Caption: ").append(cap).append('\n')
                    }
                    val context = block.surroundingText.trim()
                    if (context.isNotBlank()) {
                        append("Context: ").append(context)
                    }
                }
                is MultimodalContentBlock.EquationBlock -> {
                    append("[Page ").append(block.pageIdx + 1).append(", Equation]\n")
                    append(block.latex.trim())
                    val context = block.surroundingText.trim()
                    if (context.isNotBlank()) {
                        append('\n').append("Context: ").append(context)
                    }
                }
            }
        }.trim()
    }

    /** Formats a human/prompt-friendly fallback representation for text-only models. */
    fun formatTextOnlyFallbackCitation(
        pageIdx: Int?,
        sectionHeading: String?,
        text: String
    ): String {
        val pageLabel = if (pageIdx != null && pageIdx >= 0) "Page ${pageIdx + 1}, Figure" else "Figure"
        val clean = text.trim()
        val hasTag = clean.contains(", Figure]", ignoreCase = true)
        return buildString {
            if (!hasTag) {
                append('[').append(pageLabel).append(']')
                if (!sectionHeading.isNullOrBlank()) {
                    append(" (Section: ").append(sectionHeading.trim()).append(')')
                }
                append(' ')
            }
            append(clean)
        }.trim()
    }
}
