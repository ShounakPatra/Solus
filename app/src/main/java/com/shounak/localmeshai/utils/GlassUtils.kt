package com.shounak.localmeshai.utils

import android.app.ActivityManager
import android.content.Context
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import android.os.PowerManager
import androidx.annotation.RequiresApi
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupProperties
import dev.chrisbanes.haze.HazeProgressive
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.max

// ── Custom AGSL Dispersion Shader for Android 13+ ──────────────────────────────────────
const val DISPERSION_AGSL = """
    uniform shader content;
    uniform float2 size;
    uniform float  refractionStrength;
    uniform float  dispersionAmount;

    half4 main(float2 coord) {
        float2 center  = size * 0.5;
        float2 delta   = coord - center;
        float  dist    = length(delta);
        float  maxDist = length(center);

        // 0.0 = dead center, 1.0 = corner
        float edgeFactor = clamp(dist / maxDist, 0.0, 1.0);

        // Convex-lens refraction — bends content toward centre
        float2 refDir    = dist > 0.001 ? delta / dist : float2(0.0);
        float2 refracted = refDir * (dist * dist / maxDist) * refractionStrength;

        // Dispersion: RGB channels split at different angles
        // Strongest near edges — physically correct
        float disp = dispersionAmount * (0.2 + edgeFactor * 0.8);

        float2 coordR = coord - refracted * (1.0 + disp);
        float2 coordG = coord - refracted;
        float2 coordB = coord - refracted * (1.0 - disp);

        half r = content.eval(coordR).r;
        half g = content.eval(coordG).g;
        half b = content.eval(coordB).b;
        half a = content.eval(coord  ).a;

        // Fresnel rim: edges catch light like real glass
        half rim = half(pow(edgeFactor, 2.5) * 0.14);

        return half4(r + rim, g + rim, b + rim, a);
    }
"""

private const val CAUSTIC_AGSL = """
    uniform float time;
    uniform float2 size;
    uniform float intensity;

    half4 main(float2 coord) {
        float2 uv = coord / size;
        float a = sin(uv.x * 8.0 + time * 0.55) + cos(uv.y * 7.0 - time * 0.42);
        float b = sin((uv.x + uv.y) * 10.0 - time * 0.36);
        float c = pow(clamp((a + b) * 0.22 + 0.5, 0.0, 1.0), 5.0);
        return half4(
            half(c * intensity * 0.75),
            half(c * intensity),
            half(c * intensity * 1.35),
            half(c * intensity * 0.7)
        );
    }
"""

enum class LiquidGlassQuality {
    Full,
    Balanced,
    Fallback
}

@Volatile
private var cachedLiquidGlassQuality: LiquidGlassQuality? = null

private fun resolveLiquidGlassQuality(context: Context): LiquidGlassQuality {
    cachedLiquidGlassQuality?.let { return it }
    return synchronized(LiquidGlassQuality::class.java) {
        cachedLiquidGlassQuality ?: run {
            val activityManager =
                context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val powerManager =
                context.getSystemService(Context.POWER_SERVICE) as PowerManager
            val totalRamGb = DeviceUtils.getTotalRamGB(context)
            val hasHighEndGpuProfile = DeviceUtils.supportsLiteRtLmGpu()
            when {
                activityManager.isLowRamDevice || powerManager.isPowerSaveMode ->
                    LiquidGlassQuality.Fallback
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    hasHighEndGpuProfile && totalRamGb >= 14.0 ->
                    LiquidGlassQuality.Full
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    hasHighEndGpuProfile && totalRamGb >= 9.0 ->
                    LiquidGlassQuality.Balanced
                else -> LiquidGlassQuality.Fallback
            }.also { cachedLiquidGlassQuality = it }
        }
    }
}

@Composable
fun rememberLiquidGlassQuality(): LiquidGlassQuality {
    val context = LocalContext.current
    return remember(context.applicationContext) {
        resolveLiquidGlassQuality(context.applicationContext)
    }
}

@Composable
fun Modifier.fluidReveal(
    delayMillis: Int = 0,
    initialScale: Float = 0.96f,
    initialYOffset: Dp = 14.dp,
    initialXOffset: Dp = 0.dp,
    initialRotationZ: Float = 0f
): Modifier {
    if (com.shounak.localmeshai.features.LocalWorkspaceVisuals.current.reduceMotion) return this
    val quality = rememberLiquidGlassQuality()
    val density = LocalDensity.current
    var hasRevealed by rememberSaveable { mutableStateOf(false) }
    val progress = remember { Animatable(if (hasRevealed) 1f else 0f) }
    LaunchedEffect(delayMillis, initialScale, initialYOffset, initialXOffset, initialRotationZ) {
        if (hasRevealed) {
            progress.snapTo(1f)
            return@LaunchedEffect
        }
        if (quality == LiquidGlassQuality.Fallback && delayMillis > 180) {
            progress.snapTo(1f)
            hasRevealed = true
            return@LaunchedEffect
        }
        progress.snapTo(0f)
        val effectiveDelay = if (quality == LiquidGlassQuality.Fallback) {
            delayMillis.coerceAtMost(80)
        } else {
            delayMillis.coerceAtMost(250)
        }
        if (effectiveDelay > 0) delay(effectiveDelay.toLong())
        progress.animateTo(
            targetValue = 1f,
            animationSpec = spring(
                dampingRatio = if (quality == LiquidGlassQuality.Fallback) 0.85f else 0.76f,
                stiffness = if (quality == LiquidGlassQuality.Fallback) 600f else 380f,
                visibilityThreshold = 0.005f
            )
        )
        hasRevealed = true
    }
    val movementScale = if (quality == LiquidGlassQuality.Fallback) 0.45f else 1f
    val effectiveInitialScale = if (quality == LiquidGlassQuality.Fallback) {
        initialScale.coerceAtLeast(0.985f)
    } else {
        initialScale
    }
    val offsetYPx = with(density) { initialYOffset.toPx() } * movementScale
    val offsetXPx = with(density) { initialXOffset.toPx() } * movementScale
    val effectiveRotation = if (quality == LiquidGlassQuality.Fallback) 0f else initialRotationZ
    return this.graphicsLayer {
        alpha = progress.value.coerceIn(0f, 1f)
        scaleX = effectiveInitialScale + (1f - effectiveInitialScale) * progress.value
        scaleY = effectiveInitialScale + (1f - effectiveInitialScale) * progress.value
        translationY = (1f - progress.value) * offsetYPx
        translationX = (1f - progress.value) * offsetXPx
        rotationZ = (1f - progress.value) * effectiveRotation
    }
}

@Composable
fun Modifier.animatedGlassHalo(
    enabled: Boolean = true,
    shape: Shape? = null,
    alpha: Float = 0.085f,
    durationMillis: Int = 3_800,
    accentColor: Color? = null
): Modifier {
    val reduceMotion = com.shounak.localmeshai.features.LocalWorkspaceVisuals.current.reduceMotion
    val animatedAlpha by animateFloatAsState(
        targetValue = if (enabled) alpha else 0f,
        animationSpec = if (reduceMotion) {
            androidx.compose.animation.core.snap()
        } else {
            spring(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = if (enabled) Spring.StiffnessHigh else Spring.StiffnessMediumLow
            )
        },
        label = "glass_halo_alpha"
    )
    if (animatedAlpha <= 0.002f) return this
    val accent = accentColor ?: MaterialTheme.colorScheme.primary
    return this.drawWithCache {
        val center = Offset(
            x = size.width * 0.34f,
            y = size.height * 0.24f
        )
        val radius = max(size.width, size.height) * 0.82f
        val haloBrush = Brush.radialGradient(
            colors = listOf(
                Color.White.copy(alpha = animatedAlpha),
                accent.copy(alpha = animatedAlpha * 0.72f),
                accent.copy(alpha = animatedAlpha * 0.22f),
                Color.Transparent
            ),
            center = center,
            radius = radius
        )
        val outline = shape?.createOutline(size, layoutDirection, this)
        val cachedPath = when (outline) {
            is Outline.Rounded -> Path().apply { addRoundRect(outline.roundRect) }
            is Outline.Generic -> outline.path
            else -> null
        }
        onDrawWithContent {
            drawContent()
            if (cachedPath != null) {
                clipPath(cachedPath) {
                    drawCircle(
                        brush = haloBrush,
                        center = center,
                        radius = radius,
                        blendMode = BlendMode.Screen
                    )
                }
            } else if (outline is Outline.Rectangle) {
                clipRect(
                    left = outline.rect.left,
                    top = outline.rect.top,
                    right = outline.rect.right,
                    bottom = outline.rect.bottom
                ) {
                    drawCircle(
                        brush = haloBrush,
                        center = center,
                        radius = radius,
                        blendMode = BlendMode.Screen
                    )
                }
            } else {
                drawCircle(
                    brush = haloBrush,
                    center = center,
                    radius = radius,
                    blendMode = BlendMode.Screen
                )
            }
        }
    }
}

@Composable
fun LiquidGlassBackdrop(
    hazeState: HazeState,
    content: @Composable () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    // A full-window Haze source allocates an off-screen texture. Some mobile GPUs
    // cap that texture below the physical display width, producing a dark strip at
    // the edge; it can also flash black while the capture surface is initialised.
    // Draw the deliberate low-saturation backdrop directly so every frame covers
    // the complete window with the same deterministic pixels.
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        colors.background,
                        colors.surfaceContainerLowest,
                        colors.surfaceContainerLow
                    )
                )
            )
    ) {
        content()
    }
}

@Composable
fun LiquidGlassBox(
    modifier: Modifier = Modifier,
    hazeState: HazeState,
    cornerRadius: Dp = 16.dp,
    refractionHeight: Dp = 20.dp,
    dispersion: Float = 0.5f,
    blurRadius: Dp = 15.dp,
    animatedCaustics: Boolean = false,
    content: @Composable () -> Unit
) {
    GlassDispersionCard(
        modifier = modifier,
        hazeState = hazeState,
        cornerRadius = cornerRadius,
        blurRadius = blurRadius,
        refractionStrength = (refractionHeight.value / 180f).coerceIn(0.05f, 0.18f),
        dispersionAmount = (dispersion * 0.024f).coerceIn(0f, 0.032f),
        contentPadding = PaddingValues(0.dp),
        animatedCaustics = animatedCaustics
    ) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            content()
        }
    }
}

@Composable
fun Modifier.glassEffect(
    hazeState: HazeState,
    shape: Shape = RoundedCornerShape(24.dp),
    blurRadius: Dp = 20.dp,
    tintColor: Color = Color.White.copy(alpha = 0.10f),
    borderAlpha: Float = 0.25f,
    borderColor: Color? = null
): Modifier {
    val colors = MaterialTheme.colorScheme
    val isSurfaceLevel = tintColor == colors.surfaceContainerLowest ||
        tintColor == colors.surfaceContainerLow ||
        tintColor == colors.surfaceContainer ||
        tintColor == colors.surfaceContainerHigh ||
        tintColor == colors.surfaceContainerHighest ||
        tintColor == colors.primaryContainer ||
        tintColor == colors.primary
    val effectiveTint = if (isSurfaceLevel) {
        tintColor
    } else {
        val resolvedAlpha = if (tintColor.alpha <= 0.40f) {
            tintColor.alpha
        } else {
            (tintColor.alpha * 0.38f).coerceAtMost(0.24f)
        }
        tintColor
            .copy(alpha = resolvedAlpha)
            .compositeOver(colors.surfaceContainer)
    }
    // List items use cached translucent paint instead of a live background blur.
    // A haze pass for every visible row is one of the most expensive operations
    // Compose can perform while the rows are moving.
    val blurred = this
        .clip(shape)
        .background(effectiveTint, shape)

    return blurred.drawWithCache {
        val effectiveBorder = borderColor ?: colors.primary
        val surfaceBrush = Brush.linearGradient(
            colors = listOf(
                colors.surfaceContainerHigh.copy(alpha = borderAlpha * 0.34f),
                Color.Transparent,
                effectiveBorder.copy(alpha = borderAlpha * 0.10f),
                Color.Transparent
            ),
            start = Offset(-size.width * 0.20f, -size.height * 0.10f),
            end = Offset(size.width * 1.10f, size.height * 0.85f)
        )
        val outline = shape.createOutline(size, layoutDirection, this)
        val outlineBrush = Brush.linearGradient(
            listOf(
                (borderColor ?: colors.outline).copy(alpha = borderAlpha * 1.15f),
                colors.outlineVariant.copy(alpha = borderAlpha * 0.72f),
                effectiveBorder.copy(alpha = borderAlpha * 0.42f),
                colors.outlineVariant.copy(alpha = borderAlpha * 0.62f)
            )
        )
        val outlineStroke = Stroke(width = 0.8.dp.toPx())
        onDrawWithContent {
            drawContent()
            drawRect(brush = surfaceBrush)
            drawOutline(
                outline = outline,
                brush = outlineBrush,
                style = outlineStroke
            )
        }
    }
}

@Composable
fun LiquidGlassButton(
    onClick: () -> Unit,
    hazeState: HazeState,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = RoundedCornerShape(50),
    tintColor: Color = Color.White.copy(alpha = 0.10f),
    contentPadding: PaddingValues = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
    blurRadius: Dp = 20.dp,
    content: @Composable RowScope.() -> Unit
) {
    val visuals = com.shounak.localmeshai.features.LocalWorkspaceVisuals.current
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val haptic = LocalHapticFeedback.current
    val animatedScaleX by animateFloatAsState(
        targetValue = if (isPressed && !visuals.reduceMotion) 0.935f else 1f,
        animationSpec = if (visuals.reduceMotion) {
            androidx.compose.animation.core.snap()
        } else {
            spring(
                dampingRatio = if (isPressed) 0.72f else Spring.DampingRatioMediumBouncy,
                stiffness = if (isPressed) Spring.StiffnessHigh else Spring.StiffnessMediumLow,
                visibilityThreshold = 0.001f
            )
        },
        label = "liquid_button_scale_x"
    )
    val animatedScaleY by animateFloatAsState(
        targetValue = if (isPressed && !visuals.reduceMotion) 0.91f else 1f,
        animationSpec = if (visuals.reduceMotion) {
            androidx.compose.animation.core.snap()
        } else {
            spring(
                dampingRatio = if (isPressed) 0.74f else Spring.DampingRatioMediumBouncy,
                stiffness = if (isPressed) Spring.StiffnessHigh else Spring.StiffnessMediumLow,
                visibilityThreshold = 0.001f
            )
        },
        label = "liquid_button_scale_y"
    )
    val pressGlow by animateFloatAsState(
        targetValue = if (isPressed && !visuals.reduceMotion) 1f else 0f,
        animationSpec = if (visuals.reduceMotion) {
            androidx.compose.animation.core.snap()
        } else {
            spring(
                dampingRatio = Spring.DampingRatioMediumBouncy,
                stiffness = Spring.StiffnessMedium
            )
        },
        label = "liquid_button_glow"
    )

    Row(
        modifier = (if (visuals.largeControls) Modifier.minimumInteractiveComponentSize().then(modifier) else modifier)
            .graphicsLayer {
                scaleX = animatedScaleX
                scaleY = animatedScaleY
                alpha = if (enabled) 1f else 0.48f
                translationY = pressGlow * density * 1.4f
            }
            .glassEffect(
                hazeState = hazeState,
                shape = shape,
                blurRadius = blurRadius,
                tintColor = tintColor,
                borderAlpha = 0.34f + pressGlow * 0.38f
            )
            .animatedGlassHalo(
                enabled = enabled && isPressed,
                shape = shape,
                alpha = 0.16f,
                durationMillis = 220,
                accentColor = Color.White
            )
            .clickable(
                enabled = enabled,
                role = androidx.compose.ui.semantics.Role.Button,
                interactionSource = interactionSource,
                indication = null
            ) {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                onClick()
            }
            .padding(contentPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
        content = content
    )
}

/**
 * Compact Solus Glass replacement for Material [androidx.compose.material3.TextButton]
 * (e.g. Re-measure, Refresh, Show more, Clear). Uses bouncy glass squash-and-sheen feedback.
 */
@Composable
fun SolusGlassTextButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    accentColor: Color? = null,
    contentPadding: PaddingValues = PaddingValues(horizontal = 11.dp, vertical = 6.dp),
    content: @Composable RowScope.() -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val visuals = com.shounak.localmeshai.features.LocalWorkspaceVisuals.current
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val haptic = LocalHapticFeedback.current
    val accent = accentColor ?: colors.primary
    val shape = RoundedCornerShape(12.dp)
    val scale by animateFloatAsState(
        targetValue = if (isPressed && !visuals.reduceMotion) 0.92f else 1f,
        animationSpec = if (visuals.reduceMotion) androidx.compose.animation.core.snap() else spring(
            dampingRatio = if (isPressed) 0.70f else Spring.DampingRatioMediumBouncy,
            stiffness = if (isPressed) Spring.StiffnessHigh else Spring.StiffnessMediumLow
        ),
        label = "solus_text_btn_scale"
    )
    val glow by animateFloatAsState(
        targetValue = if (isPressed && !visuals.reduceMotion) 1f else 0f,
        animationSpec = if (visuals.reduceMotion) androidx.compose.animation.core.snap() else tween(140),
        label = "solus_text_btn_glow"
    )

    Row(
        modifier = (if (visuals.largeControls) Modifier.minimumInteractiveComponentSize().then(modifier) else modifier)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                alpha = if (enabled) 1f else 0.45f
            }
            .clip(shape)
            .background(accent.copy(alpha = 0.09f + glow * 0.11f), shape)
            .border(0.8.dp, accent.copy(alpha = 0.24f + glow * 0.30f), shape)
            .animatedGlassHalo(enabled = enabled && isPressed, shape = shape, alpha = 0.18f, accentColor = Color.White)
            .clickable(
                enabled = enabled,
                role = androidx.compose.ui.semantics.Role.Button,
                interactionSource = interactionSource,
                indication = null
            ) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            }
            .padding(contentPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        androidx.compose.runtime.CompositionLocalProvider(
            androidx.compose.material3.LocalContentColor provides accent
        ) {
            androidx.compose.material3.ProvideTextStyle(
                MaterialTheme.typography.labelMedium.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
            ) {
                content()
            }
        }
    }
}

/**
 * Translucent bordered Solus Glass replacement for Material [androidx.compose.material3.OutlinedButton].
 */
@Composable
fun SolusGlassOutlinedButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    accentColor: Color? = null,
    shape: Shape = RoundedCornerShape(14.dp),
    contentPadding: PaddingValues = PaddingValues(horizontal = 14.dp, vertical = 9.dp),
    content: @Composable RowScope.() -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val visuals = com.shounak.localmeshai.features.LocalWorkspaceVisuals.current
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val haptic = LocalHapticFeedback.current
    val accent = accentColor ?: colors.onSurface
    val scale by animateFloatAsState(
        targetValue = if (isPressed && !visuals.reduceMotion) 0.93f else 1f,
        animationSpec = if (visuals.reduceMotion) androidx.compose.animation.core.snap() else spring(
            dampingRatio = if (isPressed) 0.72f else Spring.DampingRatioMediumBouncy,
            stiffness = if (isPressed) Spring.StiffnessHigh else Spring.StiffnessMediumLow
        ),
        label = "solus_outlined_btn_scale"
    )
    val glow by animateFloatAsState(
        targetValue = if (isPressed && !visuals.reduceMotion) 1f else 0f,
        animationSpec = if (visuals.reduceMotion) androidx.compose.animation.core.snap() else tween(140),
        label = "solus_outlined_btn_glow"
    )

    Row(
        modifier = (if (visuals.largeControls) Modifier.minimumInteractiveComponentSize().then(modifier) else modifier)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                alpha = if (enabled) 1f else 0.45f
            }
            .clip(shape)
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        colors.surfaceContainerHigh.copy(alpha = 0.62f + glow * 0.14f),
                        colors.surfaceContainer.copy(alpha = 0.48f + glow * 0.10f)
                    )
                ),
                shape
            )
            .border(
                width = 0.9.dp,
                brush = Brush.verticalGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.24f + glow * 0.24f),
                        (accentColor ?: colors.outline).copy(alpha = 0.30f + glow * 0.22f)
                    )
                ),
                shape = shape
            )
            .animatedGlassHalo(enabled = enabled && isPressed, shape = shape, alpha = 0.16f, accentColor = Color.White)
            .clickable(
                enabled = enabled,
                role = androidx.compose.ui.semantics.Role.Button,
                interactionSource = interactionSource,
                indication = null
            ) {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                onClick()
            }
            .padding(contentPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        androidx.compose.runtime.CompositionLocalProvider(
            androidx.compose.material3.LocalContentColor provides accent
        ) {
            androidx.compose.material3.ProvideTextStyle(
                MaterialTheme.typography.labelLarge.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
            ) {
                content()
            }
        }
    }
}

/**
 * Luminous Aurora Glass replacement for Material [androidx.compose.material3.Button] and
 * [androidx.compose.material3.FilledTonalButton].
 */
@Composable
fun SolusGlassFilledButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    containerColor: Color? = null,
    contentColor: Color? = null,
    shape: Shape = RoundedCornerShape(16.dp),
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
    content: @Composable RowScope.() -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val visuals = com.shounak.localmeshai.features.LocalWorkspaceVisuals.current
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val haptic = LocalHapticFeedback.current
    val baseBg = containerColor ?: colors.primary.copy(alpha = 0.28f)
    val effectiveFg = contentColor ?: if (containerColor == colors.primary) colors.onPrimary else colors.onSurface
    val scale by animateFloatAsState(
        targetValue = if (isPressed && !visuals.reduceMotion) 0.925f else 1f,
        animationSpec = if (visuals.reduceMotion) androidx.compose.animation.core.snap() else spring(
            dampingRatio = if (isPressed) 0.72f else Spring.DampingRatioMediumBouncy,
            stiffness = if (isPressed) Spring.StiffnessHigh else Spring.StiffnessMediumLow
        ),
        label = "solus_filled_btn_scale"
    )
    val glow by animateFloatAsState(
        targetValue = if (isPressed && !visuals.reduceMotion) 1f else 0f,
        animationSpec = if (visuals.reduceMotion) androidx.compose.animation.core.snap() else tween(140),
        label = "solus_filled_btn_glow"
    )

    Row(
        modifier = (if (visuals.largeControls) Modifier.minimumInteractiveComponentSize().then(modifier) else modifier)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                alpha = if (enabled) 1f else 0.45f
            }
            .clip(shape)
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        baseBg.copy(alpha = (baseBg.alpha + 0.10f + glow * 0.12f).coerceAtMost(1f)),
                        baseBg.copy(alpha = (baseBg.alpha + glow * 0.08f).coerceAtMost(1f))
                    )
                ),
                shape
            )
            .border(
                width = 1.dp,
                brush = Brush.verticalGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.34f + glow * 0.24f),
                        baseBg.copy(alpha = 0.45f)
                    )
                ),
                shape = shape
            )
            .animatedGlassHalo(enabled = enabled && isPressed, shape = shape, alpha = 0.20f, accentColor = Color.White)
            .clickable(
                enabled = enabled,
                role = androidx.compose.ui.semantics.Role.Button,
                interactionSource = interactionSource,
                indication = null
            ) {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                onClick()
            }
            .padding(contentPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        androidx.compose.runtime.CompositionLocalProvider(
            androidx.compose.material3.LocalContentColor provides effectiveFg
        ) {
            androidx.compose.material3.ProvideTextStyle(
                MaterialTheme.typography.labelLarge.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
            ) {
                content()
            }
        }
    }
}

/**
 * Sleek Aurora Glass tap feedback: bouncy squash-and-release scale plus a soft white specular
 * sheen wash clipped to [shape]. Avoids harsh Material ripple circles on dark translucent glass.
 */
@Composable
fun Modifier.liquidGlassTap(
    interactionSource: MutableInteractionSource,
    shape: Shape = RoundedCornerShape(14.dp),
    pressedScale: Float = 0.95f,
    sheenAlpha: Float = 0.10f
): Modifier {
    val reduceMotion = com.shounak.localmeshai.features.LocalWorkspaceVisuals.current.reduceMotion
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed && !reduceMotion) pressedScale else 1f,
        animationSpec = if (reduceMotion) {
            androidx.compose.animation.core.snap()
        } else {
            spring(
                dampingRatio = if (isPressed) 0.70f else Spring.DampingRatioMediumBouncy,
                stiffness = if (isPressed) Spring.StiffnessHigh else Spring.StiffnessMediumLow,
                visibilityThreshold = 0.001f
            )
        },
        label = "liquid_glass_tap_scale"
    )
    val wash by animateFloatAsState(
        targetValue = if (isPressed) sheenAlpha else 0f,
        animationSpec = if (reduceMotion) {
            androidx.compose.animation.core.snap()
        } else {
            tween(durationMillis = if (isPressed) 75 else 180)
        },
        label = "liquid_glass_tap_wash"
    )
    return this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .clip(shape)
        .drawWithCache {
            val outline = shape.createOutline(size, layoutDirection, this)
            val path = when (outline) {
                is Outline.Rounded -> Path().apply { addRoundRect(outline.roundRect) }
                is Outline.Generic -> outline.path
                else -> null
            }
            onDrawWithContent {
                drawContent()
                if (wash > 0.002f) {
                    val brush = Brush.verticalGradient(
                        colors = listOf(
                            Color.White.copy(alpha = wash),
                            Color.White.copy(alpha = wash * 0.35f)
                        )
                    )
                    if (path != null) {
                        clipPath(path) { drawRect(brush = brush) }
                    } else {
                        drawRect(brush = brush)
                    }
                }
            }
        }
}

/** Bouncy press-and-release scale feedback that respects the reduced-motion accessibility setting. */
@Composable
fun Modifier.bouncyPressScale(
    interactionSource: MutableInteractionSource,
    pressedScale: Float = 0.94f
): Modifier {
    val reduceMotion = com.shounak.localmeshai.features.LocalWorkspaceVisuals.current.reduceMotion
    if (reduceMotion) return this
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) pressedScale else 1f,
        animationSpec = spring(
            dampingRatio = if (isPressed) 0.72f else Spring.DampingRatioMediumBouncy,
            stiffness = if (isPressed) Spring.StiffnessHigh else Spring.StiffnessMediumLow,
            visibilityThreshold = 0.001f
        ),
        label = "bouncy_press_scale"
    )
    return this.graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/** Gentle bouncy pop scale when a search bar or input field gains focus. */
@Composable
fun Modifier.bouncyFocusPop(
    isFocused: Boolean,
    focusedScale: Float = 1.022f
): Modifier {
    val reduceMotion = com.shounak.localmeshai.features.LocalWorkspaceVisuals.current.reduceMotion
    if (reduceMotion) return this
    val scale by animateFloatAsState(
        targetValue = if (isFocused) focusedScale else 1f,
        animationSpec = spring(
            dampingRatio = 0.56f,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "bouncy_focus_pop"
    )
    return this.graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/**
 * Toggle state for dropdown menus that prevents the outside-tap dismiss + anchor click race so
 * tapping an open menu's anchor button always closes it instead of immediately reopening.
 */
@Stable
class DropdownToggleState(initialExpanded: Boolean = false) {
    var expanded by mutableStateOf(initialExpanded)
        private set
    private var lastDismissedAtMs: Long = 0L

    fun toggle() {
        val now = android.os.SystemClock.uptimeMillis()
        if (expanded) {
            expanded = false
            lastDismissedAtMs = now
        } else if (now - lastDismissedAtMs > 300L) {
            expanded = true
        }
    }

    fun dismiss() {
        if (expanded) {
            expanded = false
            lastDismissedAtMs = android.os.SystemClock.uptimeMillis()
        }
    }

    fun close() {
        expanded = false
        lastDismissedAtMs = android.os.SystemClock.uptimeMillis()
    }
}

@Composable
fun rememberDropdownToggle(initialExpanded: Boolean = false): DropdownToggleState =
    remember { DropdownToggleState(initialExpanded) }

@Composable
fun Modifier.jellyOnTouch(sensitivity: Float = 6f): Modifier {
    if (com.shounak.localmeshai.features.LocalWorkspaceVisuals.current.reduceMotion) return this
    val rotationX = remember { Animatable(0f) }
    val rotationY = remember { Animatable(0f) }
    val pressScale = remember { Animatable(1f) }
    val scope = rememberCoroutineScope()

    return this
        .graphicsLayer {
            this.rotationX = rotationX.value
            this.rotationY = rotationY.value
            scaleX = pressScale.value
            scaleY = pressScale.value
            cameraDistance = 18f * density
        }
        .pointerInput(sensitivity) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val centerX = size.width / 2f
                val centerY = size.height / 2f
                val x = ((down.position.x - centerX) / centerX).coerceIn(-1f, 1f)
                val y = ((down.position.y - centerY) / centerY).coerceIn(-1f, 1f)
                scope.launch {
                    pressScale.animateTo(
                        0.965f,
                        spring(dampingRatio = 0.88f, stiffness = 760f)
                    )
                }
                scope.launch {
                    rotationY.animateTo(
                        x * sensitivity,
                        spring(dampingRatio = 0.55f, stiffness = 520f)
                    )
                }
                scope.launch {
                    rotationX.animateTo(
                        -y * sensitivity,
                        spring(dampingRatio = 0.55f, stiffness = 520f)
                    )
                }
                waitForUpOrCancellation()
                scope.launch {
                    rotationX.animateTo(
                        0f,
                        spring(dampingRatio = 0.72f, stiffness = 420f)
                    )
                }
                scope.launch {
                    rotationY.animateTo(
                        0f,
                        spring(dampingRatio = 0.72f, stiffness = 420f)
                    )
                }
                scope.launch {
                    pressScale.animateTo(
                        1f,
                        spring(dampingRatio = 0.72f, stiffness = 380f)
                    )
                }
            }
        }
}

// ── Legacy/Static Glassmorphic Modifier retained as fallback ─────────────────────────────
@Composable
fun Modifier.glassmorphic(
    shape: androidx.compose.foundation.shape.CornerBasedShape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
    borderWidth: Dp = 1.dp
): Modifier {
    val colors = MaterialTheme.colorScheme
    val baseColor = colors.surfaceContainer
    val borderColors = listOf(
        colors.outline.copy(alpha = 0.48f),
        colors.outlineVariant.copy(alpha = 0.72f)
    )

    return this.then(
        Modifier
            .background(
                color = baseColor,
                shape = shape
            )
            .border(
                width = borderWidth,
                brush = Brush.linearGradient(borderColors),
                shape = shape
            )
    )
}

@Composable
fun GlassDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    hazeState: HazeState? = null,
    modifier: Modifier = Modifier,
    offset: DpOffset = DpOffset(0.dp, 0.dp),
    transformOrigin: TransformOrigin = TransformOrigin(0.14f, 0f),
    properties: PopupProperties = PopupProperties(focusable = false),
    centerUnderAnchor: Boolean = false,
    tintColor: Color? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(22.dp)
    val visibilityState = remember { MutableTransitionState(false) }

    LaunchedEffect(expanded) {
        visibilityState.targetState = expanded
    }

    if (!expanded && !visibilityState.currentState && visibilityState.isIdle) return

    val reduceMotion = com.shounak.localmeshai.features.LocalWorkspaceVisuals.current.reduceMotion
    val transition = rememberTransition(visibilityState, label = "glass_dropdown_transition")
    val menuScale by transition.animateFloat(
        transitionSpec = {
            if (reduceMotion) {
                androidx.compose.animation.core.snap()
            } else if (targetState) {
                spring(
                    dampingRatio = Spring.DampingRatioMediumBouncy,
                    stiffness = Spring.StiffnessMediumLow
                )
            } else {
                spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMedium
                )
            }
        },
        label = "glass_dropdown_scale"
    ) { isVisible -> if (isVisible) 1f else 0.88f }

    val menuAlpha by transition.animateFloat(
        transitionSpec = {
            if (reduceMotion) androidx.compose.animation.core.snap()
            else tween(durationMillis = if (targetState) 160 else 110)
        },
        label = "glass_dropdown_alpha"
    ) { isVisible -> if (isVisible) 1f else 0f }

    val gradientColors = if (tintColor != null) {
        val highBase = colors.surfaceContainerHigh.copy(alpha = 0.76f)
        val midBase = colors.surfaceContainer.copy(alpha = 0.70f)
        listOf(
            tintColor.copy(alpha = 0.14f).compositeOver(highBase),
            tintColor.copy(alpha = 0.08f).compositeOver(midBase),
            tintColor.copy(alpha = 0.14f).compositeOver(highBase)
        )
    } else {
        listOf(
            colors.surfaceContainerHighest,
            colors.surfaceContainerHigh,
            colors.surfaceContainerHighest
        )
    }

    val surfaceModifier = modifier
        .clip(shape)
        .background(
            brush = Brush.linearGradient(gradientColors),
            shape = shape
        )
        .border(
            width = 0.85.dp,
            brush = Brush.linearGradient(
                listOf(
                    colors.outline.copy(alpha = 0.44f),
                    colors.outlineVariant.copy(alpha = 0.28f),
                    colors.primary.copy(alpha = 0.22f),
                    colors.outlineVariant.copy(alpha = 0.28f)
                )
            ),
            shape = shape
        )

    if (centerUnderAnchor) {
        val animatedGlassModifier = Modifier
            .graphicsLayer {
                scaleX = menuScale
                scaleY = menuScale
                alpha = menuAlpha
                this.transformOrigin = transformOrigin
            }
            .then(surfaceModifier)
        val density = LocalDensity.current
        val horizontalMarginPx = with(density) { 12.dp.roundToPx() }
        val offsetXPx = with(density) { offset.x.roundToPx() }
        val offsetYPx = with(density) { offset.y.roundToPx() }
        val positionProvider = remember(horizontalMarginPx, offsetXPx, offsetYPx) {
            object : androidx.compose.ui.window.PopupPositionProvider {
                override fun calculatePosition(
                    anchorBounds: androidx.compose.ui.unit.IntRect,
                    windowSize: androidx.compose.ui.unit.IntSize,
                    layoutDirection: androidx.compose.ui.unit.LayoutDirection,
                    popupContentSize: androidx.compose.ui.unit.IntSize
                ): androidx.compose.ui.unit.IntOffset {
                    val maxX = (windowSize.width - popupContentSize.width - horizontalMarginPx)
                        .coerceAtLeast(horizontalMarginPx)
                    val centeredX = anchorBounds.left + (anchorBounds.width - popupContentSize.width) / 2 + offsetXPx
                    val x = centeredX.coerceIn(horizontalMarginPx, maxX)
                    val belowY = anchorBounds.bottom + offsetYPx
                    val maxY = (windowSize.height - popupContentSize.height - horizontalMarginPx)
                        .coerceAtLeast(horizontalMarginPx)
                    val y = if (belowY + popupContentSize.height <= windowSize.height - horizontalMarginPx) {
                        belowY
                    } else {
                        (anchorBounds.top - popupContentSize.height - offsetYPx).coerceIn(horizontalMarginPx, maxY)
                    }
                    return androidx.compose.ui.unit.IntOffset(x, y)
                }
            }
        }
        androidx.compose.ui.window.Popup(
            popupPositionProvider = positionProvider,
            onDismissRequest = onDismissRequest,
            properties = properties
        ) {
            Column(
                modifier = animatedGlassModifier.padding(vertical = 8.dp),
                content = content
            )
        }
    } else {
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = onDismissRequest,
            modifier = surfaceModifier,
            shape = shape,
            containerColor = Color.Transparent,
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
            offset = offset,
            properties = properties,
            border = null,
            content = content
        )
    }
}

// ── Glass Dispersion Card using AGSL Shaders (Android 13+) ───────────────────────────────
@Composable
fun GlassDispersionCard(
    hazeState:          HazeState,
    modifier:           Modifier = Modifier,
    refractionStrength: Float    = 0.12f,
    dispersionAmount:   Float    = 0.020f,
    blurRadius:         Dp       = 22.dp,
    cornerRadius:       Dp       = 24.dp,
    tintColor:          Color    = Color.White.copy(alpha = 0.10f),
    borderAlpha:        Float    = 0.25f,
    backdropAlpha:      Float    = 1f,
    contentPadding:     PaddingValues = PaddingValues(16.dp),
    animatedCaustics:   Boolean  = false,
    content: @Composable BoxScope.() -> Unit = {}
) {
    var cardSize by remember { mutableStateOf(IntSize.Zero) }
    val quality = rememberLiquidGlassQuality()
    val colors = MaterialTheme.colorScheme
    val baseBackdrop = colors.surfaceContainerHigh.copy(alpha = backdropAlpha.coerceIn(0f, 1f))
    val elevatedTint = tintColor
        .copy(alpha = (tintColor.alpha * 0.35f).coerceAtMost(0.14f))
        .compositeOver(baseBackdrop)
    val isBusy by ModelRuntimeCoordinator.isRuntimeBusy.collectAsState()
    val causticShader = remember(quality, isBusy) {
        if (!isBusy && quality == LiquidGlassQuality.Full &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
        ) {
            runCatching { createCausticShader() }.getOrNull()
        } else {
            null
        }
    }

    val dispersionEffect: RenderEffect? =
        if (!isBusy && quality == LiquidGlassQuality.Full &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            cardSize != IntSize.Zero
        ) {
            remember(cardSize, refractionStrength, dispersionAmount, isBusy) {
                runCatching {
                    createDispersionRenderEffect(
                        cardSize = cardSize,
                        refractionStrength = refractionStrength,
                        dispersionAmount = dispersionAmount
                    )
                }.getOrNull()
            }
        } else null

    val boxShape = remember(cornerRadius) { RoundedCornerShape(cornerRadius) }
    Box(
        modifier = modifier
            .animatedGlassHalo(
                enabled = animatedCaustics,
                shape = boxShape,
                alpha = if (quality == LiquidGlassQuality.Full) 0.07f else 0.045f,
                durationMillis = 4_600
            )
            .onSizeChanged { cardSize = it }
            .clip(boxShape)
    ) {

        Box(
            modifier = Modifier
                .matchParentSize()
                .graphicsLayer {
                    if (dispersionEffect != null) {
                        renderEffect = dispersionEffect.asComposeRenderEffect()
                    }
                }
                // Keep card elevation independent from asynchronous background
                // capture. The cached tint is visually consistent and avoids a
                // black intermediate frame on GPU/driver combinations where live
                // blur setup is delayed.
                .background(elevatedTint)
        )

        Canvas(modifier = Modifier.matchParentSize()) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && causticShader != null) {
                drawCausticShader(
                    shader = causticShader,
                    time = 0.35f,
                    animatedCaustics = animatedCaustics
                )
            } else {
                drawCircle(
                    brush = Brush.radialGradient(
                        listOf(
                            Color.White.copy(alpha = 0.05f),
                            Color.Transparent
                        ),
                        center = Offset(size.width * 0.16f, 0f),
                        radius = max(size.width, size.height) * 0.64f
                    ),
                    center = Offset(size.width * 0.16f, 0f),
                    radius = max(size.width, size.height) * 0.64f,
                    blendMode = BlendMode.Screen
                )
            }
        }

        Canvas(
            modifier = Modifier
                .matchParentSize()
                .align(Alignment.TopCenter)
        ) {
            val highlightHeight = size.height * 0.22f
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(Color.White.copy(alpha = (borderAlpha * 0.32f).coerceAtMost(0.08f)), Color.Transparent),
                    endY = highlightHeight
                ),
                size = Size(size.width, highlightHeight)
            )
        }

        Box(
            modifier = Modifier
                .matchParentSize()
                .border(
                    width = 0.8.dp,
                    brush = Brush.linearGradient(
                        listOf(
                            colors.outline.copy(alpha = borderAlpha * 1.10f),
                            colors.outlineVariant.copy(alpha = borderAlpha * 0.72f),
                            colors.primary.copy(alpha = borderAlpha * 0.48f),
                            colors.outlineVariant.copy(alpha = borderAlpha * 0.62f)
                        )
                    ),
                    shape = RoundedCornerShape(cornerRadius)
                )
        )

        Box(
            modifier = Modifier
                .padding(contentPadding),
            content  = content
        )
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun createCausticShader(): RuntimeShader = RuntimeShader(CAUSTIC_AGSL)

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun createDispersionRenderEffect(
    cardSize: IntSize,
    refractionStrength: Float,
    dispersionAmount: Float
): RenderEffect {
    val shader = RuntimeShader(DISPERSION_AGSL)
    shader.setFloatUniform(
        "size",
        cardSize.width.toFloat(),
        cardSize.height.toFloat()
    )
    shader.setFloatUniform("refractionStrength", refractionStrength)
    shader.setFloatUniform("dispersionAmount", dispersionAmount)
    return RenderEffect.createRuntimeShaderEffect(shader, "content")
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun DrawScope.drawCausticShader(
    shader: RuntimeShader,
    time: Float,
    animatedCaustics: Boolean
) {
    shader.setFloatUniform("time", time)
    shader.setFloatUniform("size", size.width, size.height)
    shader.setFloatUniform(
        "intensity",
        if (animatedCaustics) 0.11f else 0.045f
    )
    drawRect(
        brush = ShaderBrush(shader),
        blendMode = BlendMode.Screen
    )
}

@Stable
class SendFlightState internal constructor(
    val progress: Animatable<Float, AnimationVector1D>,
    private val triggerState: MutableIntState
) {
    fun launch() {
        triggerState.intValue += 1
    }
}

/**
 * Crash- and cancellation-safe send icon pulse/flight driver.
 * Always resets to 0f inside [NonCancellable] cleanup and whenever [resetImmediately] flips true
 * so interruptions or inference errors never leave the send button frozen mid-flight.
 */
@Composable
fun rememberSendFlightState(resetImmediately: Boolean): SendFlightState {
    val progress = remember { Animatable(0f) }
    val trigger = remember { mutableIntStateOf(0) }
    LaunchedEffect(trigger.intValue) {
        if (trigger.intValue == 0) return@LaunchedEffect
        try {
            progress.snapTo(0f)
            progress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 150)
            )
            progress.animateTo(
                targetValue = 0f,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioMediumBouncy,
                    stiffness = Spring.StiffnessMediumLow
                )
            )
        } finally {
            withContext(NonCancellable) {
                progress.snapTo(0f)
            }
        }
    }
    LaunchedEffect(resetImmediately) {
        if (resetImmediately && progress.value != 0f) {
            progress.snapTo(0f)
        }
    }
    return remember(progress, trigger) { SendFlightState(progress, trigger) }
}

/**
 * Renders an edge-to-edge progressive blur across the top status bar area so scrolling content
 * and live aurora gradients soften smoothly underneath system icons without a hard seam.
 */
@Composable
fun StatusBarProgressiveBlur(
    hazeState: HazeState,
    modifier: Modifier = Modifier,
    fadeHeight: Dp = 44.dp
) {
    val colors = MaterialTheme.colorScheme
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    if (statusTop <= 0.dp) return
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(statusTop + fadeHeight)
            .hazeEffect(state = hazeState) {
                style = HazeStyle(
                    backgroundColor = colors.background,
                    blurRadius = 20.dp,
                    tint = HazeTint(colors.background.copy(alpha = 0.14f)),
                    noiseFactor = 0f
                )
                progressive = HazeProgressive.verticalGradient(
                    startIntensity = 1f,
                    endIntensity = 0f,
                    preferPerformance = false
                )
            }
            .background(
                Brush.verticalGradient(
                    0f to colors.background.copy(alpha = 0.40f),
                    0.5f to colors.background.copy(alpha = 0.14f),
                    1f to Color.Transparent
                )
            )
    )
}
