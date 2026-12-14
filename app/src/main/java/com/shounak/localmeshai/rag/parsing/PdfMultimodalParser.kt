package com.shounak.localmeshai.rag.parsing

import android.content.Context
import android.graphics.Bitmap
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream

/**
 * Deterministic, zero-LLM PDF parser built on `pdfbox-android`.
 *
 * Extracts per-page text with cross-page header/footer/page-number removal, detects tables
 * and display equations, and saves embedded figures downscaled to at most [MAX_IMAGE_EDGE_PX]px
 * in [mediaOutputDir] (strictly scoped to the owning document id).
 */
class PdfMultimodalParser(
    private val bitmapSaver: ImageDownscaleSaver = AndroidPdfBitmapSaver
) {

    interface ImageDownscaleSaver {
        fun saveDownscaled(image: PDImageXObject, targetBasePathWithoutExt: File, maxEdgePx: Int): File?
    }

    data class ParseLimits(
        val maxPages: Int = DEFAULT_MAX_PAGES,
        val maxImagesPerDoc: Int = DEFAULT_MAX_IMAGES_PER_DOC,
        val maxImagesPerPage: Int = DEFAULT_MAX_IMAGES_PER_PAGE,
        val minImageEdgePx: Int = DEFAULT_MIN_IMAGE_EDGE_PX,
        val maxImageEdgePx: Int = MAX_IMAGE_EDGE_PX
    )

    fun parseBytes(
        context: Context?,
        pdfBytes: ByteArray,
        mediaOutputDir: File?,
        limits: ParseLimits = ParseLimits()
    ): List<MultimodalContentBlock> {
        if (pdfBytes.isEmpty()) return emptyList()
        if (context != null) {
            PDFBoxResourceLoader.init(context.applicationContext)
        }
        return PDDocument.load(ByteArrayInputStream(pdfBytes)).use { document ->
            parseDocument(document, mediaOutputDir, limits)
        }
    }

    internal fun parseDocument(
        document: PDDocument,
        mediaOutputDir: File?,
        limits: ParseLimits = ParseLimits()
    ): List<MultimodalContentBlock> {
        val totalPages = document.numberOfPages.coerceAtMost(limits.maxPages)
        if (totalPages <= 0) return emptyList()

        val rawPages = ArrayList<String>(totalPages)
        val stripper = PDFTextStripper().apply {
            setSortByPosition(true)
        }
        for (pageNumber in 1..totalPages) {
            stripper.startPage = pageNumber
            stripper.endPage = pageNumber
            rawPages.add(runCatching { stripper.getText(document) }.getOrDefault(""))
        }

        return parsePageTexts(rawPages) { pageIdx, cleanedText, pageHeading ->
            if (mediaOutputDir == null) {
                emptyList()
            } else {
                val page = document.getPage(pageIdx)
                val figureCaptions = StructuredContentAnalyzer.extractFigureCaptions(cleanedText)
                val pageFallbackContext = cleanedText.lines()
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .take(4)
                    .joinToString(" ")
                    .take(260)

                extractPageImages(
                    page = page,
                    pageIdx = pageIdx,
                    mediaOutputDir = mediaOutputDir,
                    remainingBudget = limits.maxImagesPerDoc,
                    limits = limits,
                    sectionHeading = pageHeading,
                    captions = figureCaptions,
                    surroundingFallback = pageFallbackContext
                )
            }
        }
    }

    internal fun parsePageTexts(
        rawPages: List<String>,
        imageExtractor: ((pageIdx: Int, cleanedText: String, pageHeading: String?) -> List<MultimodalContentBlock.ImageBlock>)? = null
    ): List<MultimodalContentBlock> {
        val cleanedPages = HeaderFooterStripper.strip(rawPages)
        val blocks = mutableListOf<MultimodalContentBlock>()
        var runningHeading: String? = null
        var extractedImageCount = 0

        for (pageIdx in cleanedPages.indices) {
            val cleanedText = cleanedPages[pageIdx]
            val (pageBlocks, nextHeading) = StructuredContentAnalyzer.parseLines(
                text = cleanedText,
                pageIdx = pageIdx,
                context = StructuredContentAnalyzer.ParseContext(
                    initialSectionHeading = runningHeading
                )
            )
            runningHeading = nextHeading
            blocks.addAll(pageBlocks)

            if (imageExtractor != null && extractedImageCount < DEFAULT_MAX_IMAGES_PER_DOC) {
                val pageHeading = pageBlocks.lastOrNull { !it.sectionHeading.isNullOrBlank() }?.sectionHeading
                    ?: runningHeading
                val images = imageExtractor(pageIdx, cleanedText, pageHeading)
                    .take(DEFAULT_MAX_IMAGES_PER_DOC - extractedImageCount)
                extractedImageCount += images.size
                blocks.addAll(images)
            }
        }
        return blocks
    }

    private fun extractPageImages(
        page: PDPage,
        pageIdx: Int,
        mediaOutputDir: File,
        remainingBudget: Int,
        limits: ParseLimits,
        sectionHeading: String?,
        captions: List<String>,
        surroundingFallback: String
    ): List<MultimodalContentBlock.ImageBlock> {
        val resources = page.resources ?: return emptyList()
        val xObjectNames = resources.xObjectNames ?: return emptyList()
        val extracted = mutableListOf<MultimodalContentBlock.ImageBlock>()
        val seenCosObjects = HashSet<Any>()
        var pageCount = 0

        for (name in xObjectNames) {
            if (pageCount >= limits.maxImagesPerPage || extracted.size >= remainingBudget) break
            val xObject = runCatching { resources.getXObject(name) }.getOrNull() ?: continue
            if (xObject !is PDImageXObject) continue

            // Deduplicate repeated logos/stamps pointing to the exact same COS stream
            val cosKey = xObject.cosObject
            if (cosKey != null && !seenCosObjects.add(cosKey)) continue

            // Skip tiny icons, hairlines, masks, or extreme aspect dividers
            val w = xObject.width
            val h = xObject.height
            if (w < limits.minImageEdgePx || h < limits.minImageEdgePx) continue
            if (xObject.isStencil) continue

            mediaOutputDir.mkdirs()
            val baseFile = File(mediaOutputDir, "page_${pageIdx + 1}_fig_${pageCount + 1}")
            val savedFile = runCatching {
                bitmapSaver.saveDownscaled(xObject, baseFile, limits.maxImageEdgePx)
            }.getOrNull() ?: continue

            val caption = captions.getOrNull(pageCount)
            val surrounding = buildSurroundingContext(caption, surroundingFallback)
            extracted.add(
                MultimodalContentBlock.ImageBlock(
                    localImgPath = savedFile.absolutePath,
                    caption = caption,
                    surroundingText = surrounding,
                    pageIdx = pageIdx,
                    sectionHeading = sectionHeading
                )
            )
            pageCount++
        }
        return extracted
    }

    private fun buildSurroundingContext(caption: String?, pageContext: String): String {
        if (caption.isNullOrBlank()) return pageContext
        if (pageContext.contains(caption)) return pageContext
        return "$caption. $pageContext".trim().take(320)
    }

    object AndroidPdfBitmapSaver : ImageDownscaleSaver {
        override fun saveDownscaled(
            image: PDImageXObject,
            targetBasePathWithoutExt: File,
            maxEdgePx: Int
        ): File? {
            val bitmap = runCatching { image.image }.getOrNull() ?: return null
            var scaled: Bitmap? = null
            return try {
                val width = bitmap.width
                val height = bitmap.height
                if (width <= 0 || height <= 0) return null
                val target = if (width > maxEdgePx || height > maxEdgePx) {
                    val scale = maxEdgePx.toFloat() / maxOf(width, height).toFloat()
                    val destW = (width * scale).toInt().coerceAtLeast(1)
                    val destH = (height * scale).toInt().coerceAtLeast(1)
                    Bitmap.createScaledBitmap(bitmap, destW, destH, true).also { scaled = it }
                } else {
                    bitmap
                }
                val hasAlpha = target.hasAlpha()
                val format = if (hasAlpha) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
                val ext = if (hasAlpha) "png" else "jpg"
                val quality = if (hasAlpha) 100 else 86
                val outFile = File("${targetBasePathWithoutExt.absolutePath}.$ext")
                FileOutputStream(outFile).use { fos ->
                    if (!target.compress(format, quality, fos)) {
                        return null
                    }
                }
                outFile.takeIf { it.isFile && it.length() > 0L }
            } finally {
                if (scaled != null && scaled !== bitmap) {
                    try { scaled.recycle() } catch (_: Throwable) {}
                }
                try { bitmap.recycle() } catch (_: Throwable) {}
            }
        }
    }

    companion object {
        const val MAX_IMAGE_EDGE_PX = 672
        const val DEFAULT_MAX_PAGES = 150
        const val DEFAULT_MAX_IMAGES_PER_DOC = 24
        const val DEFAULT_MAX_IMAGES_PER_PAGE = 4
        const val DEFAULT_MIN_IMAGE_EDGE_PX = 48
    }
}
