package com.shounak.localmeshai.ui.components

import android.content.Context
import android.graphics.ImageDecoder
import android.graphics.drawable.Animatable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.widget.ImageView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.shounak.localmeshai.features.LocalWorkspaceVisuals
import com.shounak.localmeshai.utils.AppSettings
import com.shounak.localmeshai.utils.DeviceUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Storage, validation, and low-RAM decode helpers for custom chat background images and GIFs.
 * Copies selected media into `filesDir/chat_backgrounds/` so backgrounds work 100% offline
 * across restarts without relying on transient gallery URI permissions.
 */
object ChatBackgroundStorage {
    const val MAX_BACKGROUND_FILE_BYTES = 25L * 1024L * 1024L
    private const val STORAGE_DIR_NAME = "chat_backgrounds"

    enum class MediaFormat(val ext: String, val isAnimatedContainer: Boolean) {
        GIF("gif", true),
        WEBP("webp", true),
        PNG("png", false),
        JPEG("jpg", false),
        BMP("bmp", false),
        HEIF("heic", false)
    }

    data class ImportedChatBackground(
        val filePath: String,
        val resolvedMode: String,
        val displayName: String,
        val format: MediaFormat,
        val fileSizeBytes: Long
    )

    internal fun detectMediaFormat(header: ByteArray): MediaFormat? {
        if (header.size >= 6) {
            val prefix6 = header.copyOfRange(0, 6).toString(Charsets.US_ASCII)
            if (prefix6 == "GIF87a" || prefix6 == "GIF89a") {
                return MediaFormat.GIF
            }
        }
        if (header.size >= 12) {
            val riff = header.copyOfRange(0, 4).toString(Charsets.US_ASCII)
            val webp = header.copyOfRange(8, 12).toString(Charsets.US_ASCII)
            if (riff == "RIFF" && webp == "WEBP") {
                return MediaFormat.WEBP
            }
            val box = header.copyOfRange(4, 8).toString(Charsets.US_ASCII)
            if (box == "ftyp") {
                val brand = header.copyOfRange(8, 12).toString(Charsets.US_ASCII).lowercase()
                if (brand in setOf("heic", "heix", "hevc", "mif1", "msf1", "avif")) {
                    return MediaFormat.HEIF
                }
            }
        }
        if (header.size >= 8 &&
            header[0] == 0x89.toByte() &&
            header[1] == 0x50.toByte() &&
            header[2] == 0x4E.toByte() &&
            header[3] == 0x47.toByte() &&
            header[4] == 0x0D.toByte() &&
            header[5] == 0x0A.toByte() &&
            header[6] == 0x1A.toByte() &&
            header[7] == 0x0A.toByte()
        ) {
            return MediaFormat.PNG
        }
        if (header.size >= 3 &&
            header[0] == 0xFF.toByte() &&
            header[1] == 0xD8.toByte() &&
            header[2] == 0xFF.toByte()
        ) {
            return MediaFormat.JPEG
        }
        if (header.size >= 2 && header[0] == 'B'.code.toByte() && header[1] == 'M'.code.toByte()) {
            return MediaFormat.BMP
        }
        return null
    }

    internal fun computeTargetDecodeSize(
        srcWidth: Int,
        srcHeight: Int,
        totalRamGiB: Double
    ): Pair<Int, Int> {
        val safeW = srcWidth.coerceAtLeast(1)
        val safeH = srcHeight.coerceAtLeast(1)
        val maxDim = when {
            !totalRamGiB.isFinite() || totalRamGiB <= 4.5 -> 960
            totalRamGiB <= 7.0 -> 1080
            else -> 1280
        }
        val largest = max(safeW, safeH)
        if (largest <= maxDim) {
            return safeW to safeH
        }
        val scale = maxDim.toFloat() / largest.toFloat()
        val dstW = (safeW * scale).roundToInt().coerceAtLeast(1)
        val dstH = (safeH * scale).roundToInt().coerceAtLeast(1)
        return dstW to dstH
    }

    internal fun effectiveScrimAlpha(dimAlpha: Float, blurDp: Float, sdkInt: Int): Float {
        val clampedDim = if (dimAlpha.isFinite()) {
            dimAlpha.coerceIn(AppSettings.MIN_CHAT_BG_DIM, AppSettings.MAX_CHAT_BG_DIM)
        } else {
            AppSettings.DEFAULT_CHAT_BG_DIM
        }
        if (sdkInt < Build.VERSION_CODES.S && blurDp.isFinite() && blurDp > 0.5f) {
            val boost = (blurDp.coerceIn(0f, AppSettings.MAX_CHAT_BG_BLUR_DP) / AppSettings.MAX_CHAT_BG_BLUR_DP) * 0.18f
            return (clampedDim + boost).coerceAtMost(0.90f)
        }
        return clampedDim
    }

    suspend fun importFromUri(
        context: Context,
        uri: Uri,
        requestedMode: String
    ): Result<ImportedChatBackground> = withContext(Dispatchers.IO) {
        runCatching {
            val appCtx = context.applicationContext
            val resolver = appCtx.contentResolver
            var displayName = uri.lastPathSegment?.substringAfterLast('/')?.trim().orEmpty()
            var reportedSize = -1L
            try {
                resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (nameIdx >= 0) {
                            displayName = cursor.getString(nameIdx)?.trim().orEmpty().ifBlank { displayName }
                        }
                        val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                        if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                            reportedSize = cursor.getLong(sizeIdx)
                        }
                    }
                }
            } catch (_: Throwable) {
            }
            if (reportedSize > MAX_BACKGROUND_FILE_BYTES) {
                throw IllegalArgumentException("File exceeds 25 MB limit (${reportedSize / (1024 * 1024)} MB).")
            }

            val dir = File(appCtx.filesDir, STORAGE_DIR_NAME).apply { mkdirs() }
            val tempFile = File(dir, "pending_${System.currentTimeMillis()}.tmp")
            var totalBytes = 0L
            try {
                val input = resolver.openInputStream(uri)
                    ?: throw IllegalArgumentException("Could not open selected file.")
                input.use { stream ->
                    FileOutputStream(tempFile).use { out ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            val read = stream.read(buffer)
                            if (read <= 0) break
                            totalBytes += read
                            if (totalBytes > MAX_BACKGROUND_FILE_BYTES) {
                                throw IllegalArgumentException("File exceeds 25 MB limit.")
                            }
                            out.write(buffer, 0, read)
                        }
                    }
                }
                if (totalBytes <= 0L) {
                    throw IllegalArgumentException("Selected file is empty.")
                }

                val header = ByteArray(32)
                val headerLen = tempFile.inputStream().use { it.read(header) }.coerceAtLeast(0)
                val format = detectMediaFormat(header.copyOf(headerLen))
                    ?: throw IllegalArgumentException("Unsupported file format. Choose PNG, JPG, WebP, or GIF.")

                val targetFile = File(dir, "chat_bg_${System.currentTimeMillis()}.${format.ext}")
                if (!tempFile.renameTo(targetFile)) {
                    tempFile.copyTo(targetFile, overwrite = true)
                    tempFile.delete()
                }
                dir.listFiles()?.forEach { existing ->
                    if (existing.absolutePath != targetFile.absolutePath) {
                        existing.delete()
                    }
                }

                val resolvedMode = when {
                    format == MediaFormat.GIF -> AppSettings.CHAT_BG_GIF
                    requestedMode == AppSettings.CHAT_BG_GIF && !format.isAnimatedContainer -> AppSettings.CHAT_BG_IMAGE
                    requestedMode == AppSettings.CHAT_BG_GIF -> AppSettings.CHAT_BG_GIF
                    else -> AppSettings.CHAT_BG_IMAGE
                }

                ImportedChatBackground(
                    filePath = targetFile.absolutePath,
                    resolvedMode = resolvedMode,
                    displayName = displayName.ifBlank { targetFile.name },
                    format = format,
                    fileSizeBytes = totalBytes
                )
            } catch (t: Throwable) {
                tempFile.delete()
                throw t
            }
        }
    }

    fun clearImportedBackgrounds(context: Context) {
        val dir = File(context.applicationContext.filesDir, STORAGE_DIR_NAME)
        if (dir.isDirectory) {
            dir.listFiles()?.forEach { file ->
                try {
                    file.delete()
                } catch (_: Throwable) {
                }
            }
        }
    }
}

/**
 * Renders an optional custom image or animated GIF behind the chat inside the active `hazeSource`
 * so Aurora Glass top bars, composer pills, and cards frost directly over the background media.
 */
@Composable
fun ChatBackgroundMediaLayer(
    backgroundPath: String,
    mode: String,
    dimAlpha: Float,
    blurDp: Float,
    pauseAnimation: Boolean,
    isDarkMode: Boolean,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val reduceMotion = LocalWorkspaceVisuals.current.reduceMotion
    var isLifecycleResumed by remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, _ ->
            isLifecycleResumed = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val totalRamGiB = remember(context) {
        runCatching { DeviceUtils.getTotalRamGB(context) }.getOrDefault(4.0)
    }
    val drawable by produceState<Drawable?>(initialValue = null, backgroundPath, totalRamGiB) {
        value = withContext(Dispatchers.IO) {
            val file = backgroundPath.takeIf { it.isNotBlank() }?.let(::File)
            if (file == null || !file.exists() || !file.isFile) return@withContext null
            runCatching {
                val source = ImageDecoder.createSource(file)
                ImageDecoder.decodeDrawable(source) { decoder, info, _ ->
                    val (dstW, dstH) = ChatBackgroundStorage.computeTargetDecodeSize(
                        srcWidth = info.size.width,
                        srcHeight = info.size.height,
                        totalRamGiB = totalRamGiB
                    )
                    decoder.setTargetSize(dstW, dstH)
                    decoder.isMutableRequired = false
                }
            }.getOrNull()
        }
    }

    val shouldAnimate = mode == AppSettings.CHAT_BG_GIF &&
        isLifecycleResumed &&
        !reduceMotion &&
        !pauseAnimation

    LaunchedEffect(drawable, shouldAnimate) {
        val anim = drawable as? Animatable ?: return@LaunchedEffect
        if (shouldAnimate) {
            if (!anim.isRunning) anim.start()
        } else {
            if (anim.isRunning) anim.stop()
        }
    }

    DisposableEffect(drawable) {
        val currentDrawable = drawable
        onDispose {
            (currentDrawable as? Animatable)?.stop()
        }
    }

    if (drawable != null) {
        val clampedBlur = AppSettings.normalizeChatBackgroundBlurDp(blurDp)
        val mediaModifier = if (clampedBlur > 0.5f && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Modifier.fillMaxSize().blur(clampedBlur.dp, edgeTreatment = BlurredEdgeTreatment.Rectangle)
        } else {
            Modifier.fillMaxSize()
        }
        val scrimAlpha = ChatBackgroundStorage.effectiveScrimAlpha(
            dimAlpha = dimAlpha,
            blurDp = clampedBlur,
            sdkInt = Build.VERSION.SDK_INT
        )
        val scrimColor = if (isDarkMode) {
            Color.Black.copy(alpha = scrimAlpha)
        } else {
            MaterialTheme.colorScheme.background.copy(alpha = scrimAlpha)
        }

        Box(modifier = modifier.fillMaxSize()) {
            AndroidView(
                factory = { ctx ->
                    ImageView(ctx).apply {
                        scaleType = ImageView.ScaleType.CENTER_CROP
                    }
                },
                update = { view ->
                    if (view.drawable !== drawable) {
                        view.setImageDrawable(drawable)
                    }
                    val anim = drawable as? Animatable
                    if (anim != null) {
                        if (shouldAnimate && !anim.isRunning) {
                            anim.start()
                        } else if (!shouldAnimate && anim.isRunning) {
                            anim.stop()
                        }
                    }
                },
                modifier = mediaModifier
            )
            if (scrimAlpha > 0.005f) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(scrimColor)
                )
            }
        }
    }
}
