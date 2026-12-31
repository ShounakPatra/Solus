package com.shounak.localmeshai.ui.components

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.shounak.localmeshai.features.LocalWorkspaceVisuals
import com.shounak.localmeshai.models.state.ImageGenerationState
import com.shounak.localmeshai.utils.LiquidGlassButton
import com.shounak.localmeshai.utils.glassEffect
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private val BlueGlow = Color(0xFF5CC8FF)
private val DeepBlueGlow = Color(0xFF007EAE)

@Composable
fun ImageGenerationProgressCard(
    state: ImageGenerationState,
    hazeState: HazeState,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (!state.isActive) return
    val colors = MaterialTheme.colorScheme
    val reduceMotion = LocalWorkspaceVisuals.current.reduceMotion
    val genState = state as? ImageGenerationState.Generating
    val elapsedText = genState?.let { gen ->
        String.format(Locale.US, "%.1fs", gen.elapsedMs / 1000.0)
    }
    val progressTarget = genState?.progressFraction?.coerceIn(0.03f, 0.98f)
    val animatedFraction by animateFloatAsState(
        targetValue = progressTarget ?: 0f,
        animationSpec = tween(durationMillis = 360),
        label = "img_gen_fraction"
    )

    val infinite = rememberInfiniteTransition(label = "diffusion_wave")
    // Full 0..2π loop with integer harmonics (k * t) so frame 2π == frame 0 cleanly with zero jump.
    val phase by infinite.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 5200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "diffusion_phase"
    )

    val previewWidth = state.targetWidth.coerceAtLeast(1)
    val previewHeight = state.targetHeight.coerceAtLeast(1)
    val previewAspect = previewWidth.toFloat() / previewHeight.toFloat()

    Box(
        modifier = modifier
            .fillMaxWidth()
            .glassEffect(
                hazeState = hazeState,
                shape = RoundedCornerShape(20.dp),
                blurRadius = 22.dp,
                tintColor = colors.surfaceContainerHigh.copy(alpha = 0.88f),
                borderAlpha = 0.42f
            )
            .padding(14.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Subtle frosted Solus slate/blue latent preview matching target output aspect ratio
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(previewAspect)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xFF0A1118))
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val t = if (reduceMotion) 0.4f else phase
                    val w = size.width
                    val h = size.height
                    val orbScale = maxOf(w, h)
                    val progressBoost = (animatedFraction * 0.14f).coerceIn(0f, 0.14f)

                    // Only integer harmonics of t so cos/sin wrap seamlessly at 2π -> 0.
                    val primaryCenter = Offset(
                        x = w * (0.50f + 0.14f * cos(t)),
                        y = h * (0.48f + 0.12f * sin(t))
                    )
                    val secondaryCenter = Offset(
                        x = w * (0.50f - 0.16f * sin(t)),
                        y = h * (0.52f + 0.14f * cos(2f * t) * 0.5f)
                    )

                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                DeepBlueGlow.copy(alpha = 0.24f + progressBoost * 0.5f),
                                Color.Transparent
                            ),
                            center = primaryCenter,
                            radius = orbScale * 0.65f
                        ),
                        radius = orbScale * 0.65f,
                        center = primaryCenter
                    )
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                BlueGlow.copy(alpha = 0.16f + progressBoost),
                                Color.Transparent
                            ),
                            center = secondaryCenter,
                            radius = orbScale * 0.48f
                        ),
                        radius = orbScale * 0.48f,
                        center = secondaryCenter
                    )

                    if (!reduceMotion) {
                        val pulseAlpha = 0.04f + 0.04f * (0.5f - 0.5f * cos(t))
                        val sweepOffset = 0.5f + 0.42f * sin(t)
                        val sweepX = w * sweepOffset
                        drawRect(
                            brush = Brush.horizontalGradient(
                                colors = listOf(
                                    Color.Transparent,
                                    BlueGlow.copy(alpha = pulseAlpha),
                                    Color.Transparent
                                ),
                                startX = sweepX - w * 0.28f,
                                endX = sweepX + w * 0.28f
                            )
                        )
                    }
                }

                // Subtle centered generation badge
                Surface(
                    modifier = Modifier.align(Alignment.Center),
                    shape = RoundedCornerShape(999.dp),
                    color = Color(0xFF0E1822).copy(alpha = 0.72f),
                    border = BorderStroke(0.8.dp, BlueGlow.copy(alpha = 0.30f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = AppIcons.AutoAwesome,
                            contentDescription = null,
                            tint = BlueGlow,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = genState?.stageLabel ?: when (state) {
                                is ImageGenerationState.UnloadingChatModel -> "Freeing memory…"
                                is ImageGenerationState.LoadingEngine -> "Loading weights…"
                                else -> "Generating…"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Medium,
                            color = Color.White
                        )
                    }
                }

                Row(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(10.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = Color.Black.copy(alpha = 0.46f),
                        border = BorderStroke(0.6.dp, Color.White.copy(alpha = 0.18f))
                    ) {
                        Text(
                            text = when {
                                genState != null && genState.totalSteps > 0 && genState.stepIndex > 0 ->
                                    "${previewWidth}×${previewHeight} • Step ${genState.stepIndex}/${genState.totalSteps}"
                                else -> "${previewWidth}×${previewHeight}"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }

                    if (elapsedText != null) {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = Color.Black.copy(alpha = 0.46f),
                            border = BorderStroke(0.6.dp, BlueGlow.copy(alpha = 0.32f))
                        ) {
                            Text(
                                text = elapsedText,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = BlueGlow,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            }

            if (progressTarget != null) {
                LinearProgressIndicator(
                    progress = { animatedFraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(RoundedCornerShape(999.dp)),
                    color = BlueGlow,
                    trackColor = colors.surfaceContainerHighest.copy(alpha = 0.65f)
                )
            } else {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(RoundedCornerShape(999.dp)),
                    color = BlueGlow,
                    trackColor = colors.surfaceContainerHighest.copy(alpha = 0.65f)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = state.statusText ?: "Preparing offline image engine…",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    val subtitle = when (state) {
                        is ImageGenerationState.UnloadingChatModel -> "Freeing LLM RAM to avoid Android low-memory kill"
                        is ImageGenerationState.LoadingEngine -> "Preparing offline diffusion pipeline"
                        is ImageGenerationState.Generating -> buildString {
                            if (!state.detailLabel.isNullOrBlank()) {
                                append(state.detailLabel)
                            } else {
                                append(state.modelName)
                                append(" • Seed ")
                                append(state.seed)
                            }
                        }
                        else -> "100% offline • Zero telemetry"
                    }
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                LiquidGlassButton(
                    onClick = onCancel,
                    hazeState = hazeState,
                    modifier = Modifier.height(34.dp),
                    shape = RoundedCornerShape(10.dp),
                    tintColor = colors.errorContainer.copy(alpha = 0.28f),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp)
                ) {
                    Icon(AppIcons.Close, contentDescription = "Cancel", tint = colors.error, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Cancel", style = MaterialTheme.typography.labelSmall, color = colors.error)
                }
            }
        }
    }
}

@Composable
fun GeneratedImageBubbleContent(
    imagePath: String,
    promptText: String,
    seed: Long?,
    generationTimeMs: Long?,
    modelName: String?,
    stageTimingsSummary: String? = null,
    hazeState: HazeState,
    canRegenerate: Boolean,
    onSaveToGallery: () -> Unit,
    onRegenerateNewSeed: () -> Unit,
    onFullscreenClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = MaterialTheme.colorScheme
    val bitmap by produceState<Bitmap?>(initialValue = null, key1 = imagePath) {
        value = withContext(Dispatchers.IO) {
            val file = File(imagePath)
            if (file.isFile && file.length() > 0L) {
                com.shounak.localmeshai.utils.ImagePreviewDecoder.decode(file)
            } else {
                null
            }
        }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        val bmp = bitmap
        if (bmp != null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(bmp.width.toFloat() / bmp.height.coerceAtLeast(1).toFloat())
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xFF0E0E14))
                    .clickable(onClick = onFullscreenClick)
            ) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = promptText.ifBlank { "Offline generated image" },
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = Color.Black.copy(alpha = 0.56f),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp)
                ) {
                    Icon(
                        imageVector = AppIcons.Fullscreen,
                        contentDescription = "Full-screen preview",
                        tint = Color.White,
                        modifier = Modifier
                            .padding(5.dp)
                            .size(16.dp)
                    )
                }
            }
        } else {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = colors.surfaceContainerHighest.copy(alpha = 0.45f),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(140.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(AppIcons.Image, contentDescription = null, tint = colors.onSurfaceVariant)
                        Text(
                            text = if (File(imagePath).isFile) "Loading generated image…" else "Image file missing on disk",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant
                        )
                    }
                }
            }
        }

        // Metadata badges (seed, time, model)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (!modelName.isNullOrBlank()) {
                MetadataPill(text = modelName)
            }
            if (generationTimeMs != null && generationTimeMs > 0L) {
                MetadataPill(text = String.format(Locale.US, "%.1fs", generationTimeMs / 1000.0))
            }
            if (seed != null) {
                MetadataPill(text = "Seed $seed")
            }
        }
        if (!stageTimingsSummary.isNullOrBlank()) {
            MetadataPill(text = stageTimingsSummary)
        }

        // Quick Actions: Save to Gallery and Regenerate (new seed)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            LiquidGlassButton(
                onClick = onSaveToGallery,
                enabled = bitmap != null,
                hazeState = hazeState,
                modifier = Modifier
                    .weight(1f)
                    .height(34.dp),
                shape = RoundedCornerShape(10.dp),
                tintColor = colors.primary.copy(alpha = 0.16f),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
            ) {
                Icon(AppIcons.Download, contentDescription = null, tint = colors.primary, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(4.dp))
                Text("Save", style = MaterialTheme.typography.labelSmall, color = colors.onSurface, maxLines = 1)
            }

            LiquidGlassButton(
                onClick = onRegenerateNewSeed,
                enabled = canRegenerate && promptText.isNotBlank(),
                hazeState = hazeState,
                modifier = Modifier
                    .weight(1f)
                    .height(34.dp),
                shape = RoundedCornerShape(10.dp),
                tintColor = BlueGlow.copy(alpha = 0.18f),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
            ) {
                Icon(AppIcons.Refresh, contentDescription = null, tint = BlueGlow, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(4.dp))
                Text("New Seed", style = MaterialTheme.typography.labelSmall, color = colors.onSurface, maxLines = 1)
            }
        }
    }
}

@Composable
private fun MetadataPill(text: String) {
    Surface(
        shape = RoundedCornerShape(7.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.55f),
        border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}

@Composable
fun GeneratedImageFullscreenDialog(
    imagePath: String,
    promptText: String,
    seed: Long?,
    generationTimeMs: Long?,
    modelName: String?,
    stageTimingsSummary: String? = null,
    hazeState: HazeState,
    onSaveToGallery: () -> Unit,
    onOpenExternal: () -> Unit,
    onClose: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val bitmap by produceState<Bitmap?>(initialValue = null, key1 = imagePath) {
        value = withContext(Dispatchers.IO) {
            val file = File(imagePath)
            if (file.isFile && file.length() > 0L) {
                com.shounak.localmeshai.utils.ImagePreviewDecoder.decode(file)
            } else {
                null
            }
        }
    }

    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect {
            window?.apply {
                setLayout(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT
                )
                setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.BLACK))
                androidx.core.view.WindowCompat.setDecorFitsSystemWindows(this, false)
                val controller = androidx.core.view.WindowCompat.getInsetsController(this, decorView)
                controller.isAppearanceLightStatusBars = false
                controller.isAppearanceLightNavigationBars = false
                @Suppress("DEPRECATION")
                run {
                    statusBarColor = android.graphics.Color.TRANSPARENT
                    navigationBarColor = android.graphics.Color.TRANSPARENT
                }
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                    isNavigationBarContrastEnforced = false
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .systemBarsPadding()
                .padding(16.dp)
        ) {
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(
                            text = modelName ?: "Generated Image",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val infoParts = listOfNotNull(
                            seed?.let { "Seed $it" },
                            generationTimeMs?.takeIf { it > 0L }?.let { String.format(Locale.US, "%.1fs", it / 1000.0) },
                            stageTimingsSummary?.takeIf { it.isNotBlank() }
                        ).joinToString(" • ")
                        if (infoParts.isNotEmpty()) {
                            Text(
                                text = infoParts,
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White.copy(alpha = 0.72f)
                            )
                        }
                    }

                    LiquidGlassButton(
                        onClick = onClose,
                        hazeState = hazeState,
                        modifier = Modifier.size(40.dp),
                        shape = RoundedCornerShape(20.dp),
                        contentPadding = PaddingValues(0.dp)
                    ) {
                        Icon(AppIcons.Close, contentDescription = "Close", tint = Color.White, modifier = Modifier.size(20.dp))
                    }
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(vertical = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    if (bitmap != null) {
                        Image(
                            bitmap = bitmap!!.asImageBitmap(),
                            contentDescription = promptText,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(RoundedCornerShape(16.dp))
                        )
                    } else {
                        CircularProgressIndicator(color = BlueGlow)
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (promptText.isNotBlank()) {
                        Text(
                            text = promptText,
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White.copy(alpha = 0.85f),
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        LiquidGlassButton(
                            onClick = onSaveToGallery,
                            hazeState = hazeState,
                            modifier = Modifier.weight(1f).height(44.dp),
                            shape = RoundedCornerShape(12.dp),
                            tintColor = colors.primary.copy(alpha = 0.28f)
                        ) {
                            Icon(AppIcons.Download, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Save to Gallery", style = MaterialTheme.typography.labelLarge, color = Color.White)
                        }

                        LiquidGlassButton(
                            onClick = onOpenExternal,
                            hazeState = hazeState,
                            modifier = Modifier.weight(1f).height(44.dp),
                            shape = RoundedCornerShape(12.dp),
                            tintColor = Color.White.copy(alpha = 0.14f)
                        ) {
                            Icon(AppIcons.OpenExternal, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("External Viewer", style = MaterialTheme.typography.labelLarge, color = Color.White)
                        }
                    }
                }
            }
        }
    }
}
