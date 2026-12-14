package com.shounak.localmeshai.rag.parsing

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import com.shounak.localmeshai.utils.DocumentExtractionBudget
import com.shounak.localmeshai.utils.DocumentTextExtractor
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

data class MultimodalExtractionResult(
    val blocks: List<MultimodalContentBlock>,
    val plainText: String,
    val extractedImageCount: Int
)

/**
 * Unified offline multimodal document extractor supporting PDF (text + stripped headers/footers +
 * tables + equations + bounded 672px images), Markdown (GFM tables + LaTeX + local images),
 * and structured text fallback via [DocumentTextExtractor].
 */
object MultimodalDocumentExtractor {

    private const val DEFAULT_MAX_PDF_BYTES = 20L * 1024L * 1024L

    fun extractFromUri(
        context: Context,
        uri: Uri,
        fileName: String,
        mimeType: String = "",
        mediaOutputDir: File,
        maxInputBytes: Long = DEFAULT_MAX_PDF_BYTES,
        onFailure: ((String) -> Unit)? = null
    ): MultimodalExtractionResult {
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.US)
        val isPdf = ext == "pdf" || mimeType.equals("application/pdf", ignoreCase = true)
        if (isPdf) {
            val size = queryFileSize(context, uri)
            if (size != null && size > maxInputBytes) {
                onFailure?.invoke("PDF exceeds the ${(maxInputBytes / (1024 * 1024))} MB ingestion limit.")
                return MultimodalExtractionResult(emptyList(), "", 0)
            }
            val bytes = readUriBytesBounded(context, uri, maxInputBytes)
            if (bytes == null || bytes.isEmpty()) {
                onFailure?.invoke("Could not read PDF '$fileName' within size limits.")
                return MultimodalExtractionResult(emptyList(), "", 0)
            }
            return runCatching {
                extractPdfBytes(context, bytes, mediaOutputDir)
            }.getOrElse { err ->
                onFailure?.invoke("Failed to parse PDF '$fileName': ${err.message}")
                MultimodalExtractionResult(emptyList(), "", 0)
            }
        }

        var extractionError: String? = null
        val text = DocumentTextExtractor.extract(
            context = context,
            uri = uri,
            fileName = fileName,
            mimeType = mimeType,
            budget = DocumentExtractionBudget(
                maxExtractedChars = 200_000,
                limitDescription = "200,000 characters per workspace document",
                maxInputBytes = maxInputBytes
            ),
            onFailure = { extractionError = it }
        )
        if (text.isBlank() || extractionError != null) {
            onFailure?.invoke(extractionError ?: "Could not extract text from $fileName")
            return MultimodalExtractionResult(emptyList(), "", 0)
        }
        val baseDir = uri.takeIf { it.scheme.equals("file", ignoreCase = true) }
            ?.path
            ?.let { File(it).parentFile }
        return extractStructuredText(
            rawText = text,
            fileName = fileName,
            baseDir = baseDir,
            mediaOutputDir = mediaOutputDir
        )
    }

    fun extractPdfBytes(
        context: Context?,
        pdfBytes: ByteArray,
        mediaOutputDir: File?,
        parser: PdfMultimodalParser = PdfMultimodalParser()
    ): MultimodalExtractionResult {
        val blocks = parser.parseBytes(context = context, pdfBytes = pdfBytes, mediaOutputDir = mediaOutputDir)
        val plain = blocks.joinToString("\n\n") { MultimodalBlockFormatter.toIndexedText(it) }.trim()
        val imageCount = blocks.count { it is MultimodalContentBlock.ImageBlock }
        return MultimodalExtractionResult(blocks = blocks, plainText = plain, extractedImageCount = imageCount)
    }

    fun extractStructuredText(
        rawText: String,
        fileName: String,
        baseDir: File? = null,
        mediaOutputDir: File? = null
    ): MultimodalExtractionResult {
        val (blocks, _) = StructuredContentAnalyzer.parseLines(
            text = rawText,
            pageIdx = 0,
            context = StructuredContentAnalyzer.ParseContext(
                baseDir = baseDir,
                mediaOutputDir = mediaOutputDir,
                imageCopier = { source, outDir, targetName ->
                    downscaleOrCopyLocalImage(source, outDir, targetName, PdfMultimodalParser.MAX_IMAGE_EDGE_PX)
                }
            )
        )
        val effectiveBlocks = blocks.ifEmpty {
            val trimmed = rawText.trim()
            if (trimmed.isNotEmpty()) listOf(MultimodalContentBlock.TextBlock(trimmed, pageIdx = 0))
            else emptyList()
        }
        val plain = effectiveBlocks.joinToString("\n\n") { MultimodalBlockFormatter.toIndexedText(it) }.trim()
        val imageCount = effectiveBlocks.count { it is MultimodalContentBlock.ImageBlock }
        return MultimodalExtractionResult(
            blocks = effectiveBlocks,
            plainText = plain,
            extractedImageCount = imageCount
        )
    }

    private fun downscaleOrCopyLocalImage(
        source: File,
        outDir: File,
        targetName: String,
        maxEdgePx: Int
    ): File? {
        if (!source.isFile) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        try { BitmapFactory.decodeFile(source.absolutePath, bounds) } catch (_: Throwable) {}
        val rawW = bounds.outWidth
        val rawH = bounds.outHeight
        if (rawW <= 0 || rawH <= 0) {
            // Host JVM unit tests (BitmapFactory returns default 0) or non-raster formats fall back cleanly.
            val dest = File(outDir, targetName)
            source.copyTo(dest, overwrite = true)
            return dest
        }
        var inSampleSize = 1
        while ((rawW / inSampleSize) > maxEdgePx * 2 || (rawH / inSampleSize) > maxEdgePx * 2) {
            inSampleSize *= 2
        }
        val opts = BitmapFactory.Options().apply { this.inSampleSize = inSampleSize }
        val decoded = runCatching { BitmapFactory.decodeFile(source.absolutePath, opts) }.getOrNull()
        if (decoded == null) {
            val dest = File(outDir, targetName)
            source.copyTo(dest, overwrite = true)
            return dest
        }
        var scaled: Bitmap? = null
        return try {
            val target = if (decoded.width > maxEdgePx || decoded.height > maxEdgePx) {
                val scale = maxEdgePx.toFloat() / maxOf(decoded.width, decoded.height).toFloat()
                Bitmap.createScaledBitmap(
                    decoded,
                    (decoded.width * scale).toInt().coerceAtLeast(1),
                    (decoded.height * scale).toInt().coerceAtLeast(1),
                    true
                ).also { scaled = it }
            } else decoded
            val hasAlpha = target.hasAlpha()
            val baseName = targetName.substringBeforeLast('.')
            val outFile = File(outDir, if (hasAlpha) "$baseName.png" else "$baseName.jpg")
            FileOutputStream(outFile).use { fos ->
                target.compress(
                    if (hasAlpha) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG,
                    if (hasAlpha) 100 else 86,
                    fos
                )
            }
            outFile.takeIf { it.isFile && it.length() > 0L }
        } finally {
            if (scaled != null && scaled !== decoded) try { scaled.recycle() } catch (_: Throwable) {}
            try { decoded.recycle() } catch (_: Throwable) {}
        }
    }

    private fun queryFileSize(context: Context, uri: Uri): Long? {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (idx != -1 && !cursor.isNull(idx)) {
                    return cursor.getLong(idx).takeIf { it >= 0L }
                }
            }
        }
        return null
    }

    private fun readUriBytesBounded(context: Context, uri: Uri, maxBytes: Long): ByteArray? {
        return context.contentResolver.openInputStream(uri)?.use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            val out = java.io.ByteArrayOutputStream()
            var total = 0L
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                total += read
                if (total > maxBytes) return null
                out.write(buffer, 0, read)
            }
            out.toByteArray()
        }
    }
}
