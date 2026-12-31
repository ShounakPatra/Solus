package com.shounak.localmeshai.ui.components

import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

private val SplashDarkBg = Color(0xFF0A0F14)
private val OrbitalGlideEasing = CubicBezierEasing(0.35f, 0.0f, 0.25f, 1.0f)

/**
 * Signature 3-stage Solus opening animation (~1.6s total):
 *  1. Ignition & Bloom (0–460ms): intersecting blades unfold (0.92f -> 1.0f) with pulsing aurora glow.
 *  2. Orbital Light Sweep (180–1280ms): graceful 1100ms comet sweep using a gentle uniform easing
 *     curve, twinkling all 4 corner star-points in sequence as the head glides past each vertex.
 *  3. Seamless Exit Reveal (1280–1600ms): logo dissolves upward (1.0f -> 1.12f, alpha -> 0f) BEFORE
 *     the dark scrim fades so it never overlaps the Chat UI, while driving [onRevealProgress] so the
 *     main UI rises cleanly into place.
 */
@Composable
fun SolusOpeningSplash(
    playKey: Int,
    reduceMotion: Boolean,
    onRevealProgress: (Float) -> Unit,
    onFinished: () -> Unit
) {
    val context = LocalContext.current
    val animatorScale = remember(context, playKey) {
        runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            )
        }.getOrDefault(1f)
    }
    val skipAnimation = reduceMotion || animatorScale <= 0f

    // 0 -> 1 drivers (all read exclusively inside draw/graphicsLayer phases: zero recompositions/frame).
    val bladeBloom = remember(playKey) { Animatable(0f) }       // Stage 1: 0–460ms
    val glowPulse = remember(playKey) { Animatable(0f) }        // Stage 1: 0–1240ms
    val orbitProgress = remember(playKey) { Animatable(0f) }    // Stage 2: 180–1280ms
    val orbitAlpha = remember(playKey) { Animatable(0f) }       // Stage 2 fade in/out across full 1100ms
    val logoExit = remember(playKey) { Animatable(0f) }         // Stage 3a: 1280–1470ms
    val scrimExit = remember(playKey) { Animatable(0f) }        // Stage 3b: 1335–1600ms

    val dur = { ms: Int ->
        (ms * animatorScale.coerceIn(0.25f, 1.5f)).toInt().coerceAtLeast(1)
    }

    LaunchedEffect(playKey, skipAnimation) {
        if (skipAnimation) {
            onRevealProgress(1f)
            onFinished()
            return@LaunchedEffect
        }
        onRevealProgress(0f)

        // Stage 1 — Ignition & Bloom (0–460ms)
        launch {
            bladeBloom.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = dur(460), easing = FastOutSlowInEasing)
            )
        }
        launch {
            glowPulse.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = dur(360), easing = FastOutSlowInEasing)
            )
            glowPulse.animateTo(
                targetValue = 0.68f,
                animationSpec = tween(durationMillis = dur(880), easing = FastOutSlowInEasing)
            )
        }

        // Stage 2 — Graceful Orbital Light Sweep (180–1280ms, 1100ms full 360° glide)
        launch {
            delay(dur(180).toLong())
            launch {
                orbitAlpha.animateTo(1f, tween(durationMillis = dur(180), easing = OrbitalGlideEasing))
                delay(dur(740).toLong())
                orbitAlpha.animateTo(0f, tween(durationMillis = dur(180), easing = OrbitalGlideEasing))
            }
            orbitProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = dur(1100), easing = OrbitalGlideEasing)
            )
        }

        // Stage 3 — Seamless Exit Reveal (1280–1600ms)
        // Starts cleanly after the 1100ms orbit completes; logo dissolves BEFORE the main UI reveal
        // finishes so it never clashes with the Chat screen.
        delay(dur(1280).toLong())
        launch {
            logoExit.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = dur(190), easing = FastOutSlowInEasing)
            )
        }
        delay(dur(55).toLong())
        scrimExit.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = dur(265), easing = FastOutSlowInEasing)
        ) {
            onRevealProgress(value)
        }
        onRevealProgress(1f)
        onFinished()
    }

    val skipInteraction = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .clickable(
                interactionSource = skipInteraction,
                indication = null,
                onClick = {
                    onRevealProgress(1f)
                    onFinished()
                }
            ),
        contentAlignment = Alignment.Center
    ) {
        // Solid dark scrim layer (fades independently AFTER logo starts dissolving)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = (1f - scrimExit.value).coerceIn(0f, 1f) }
                .background(SplashDarkBg)
        )

        // Unclipped generous 240dp canvas so the orbital halo, twinkles & 1.12f exit bloom never clip.
        // The emblem disc itself is drawn at exactly 112dp diameter (r=56dp), matching the 288dp
        // system splash vector 1:1 pixel-for-pixel for a seamless handoff.
        Canvas(
            modifier = Modifier
                .size(240.dp)
                .graphicsLayer {
                    val exit = logoExit.value
                    val s = 1f + 0.12f * exit
                    scaleX = s
                    scaleY = s
                    alpha = (1f - exit).coerceIn(0f, 1f)
                }
        ) {
            val cx = size.width / 2f
            val cy = size.height / 2f
            val center = Offset(cx, cy)
            // Exact 1:1 unit matching splash_logo_vector.xml's 288dp viewport (1 unit = 1.dp)
            val u = 1.dp.toPx()
            val discR = 56f * u
            val orbitR = 66f * u

            // Helper converting vector coords (centered at 144,144) to Canvas px
            fun vx(x: Float): Float = cx + (x - 144f) * u
            fun vy(y: Float): Float = cy + (y - 144f) * u

            val bloom = bladeBloom.value
            val glow = glowPulse.value
            val orbitT = orbitProgress.value
            val oAlpha = orbitAlpha.value

            // Stage 1: Pulsing cyan-to-violet radial ambient glow behind the mark
            val ambientR = (104f + 16f * glow) * u
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color(0xFF22D3EE).copy(alpha = 0.20f * glow),
                        Color(0xFF6366F1).copy(alpha = 0.14f * glow),
                        Color(0xFF7C3AED).copy(alpha = 0.06f * glow),
                        Color.Transparent
                    ),
                    center = center,
                    radius = ambientR
                ),
                center = center,
                radius = ambientR,
                blendMode = BlendMode.Screen
            )

            // Emblem obsidian circular base (locked at r=56dp to match system splash icon exactly)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color(0xFF0E1629),
                        Color(0xFF060910),
                        Color(0xFF04060B)
                    ),
                    center = center,
                    radius = discR
                ),
                center = center,
                radius = discR
            )

            // Exact measured blade paths (from splash_logo.png via splash_logo_vector.xml)
            val backPath = Path().apply {
                moveTo(vx(113.61f), vy(176.41f))
                quadraticTo(vx(163.22f), vy(164.91f), vx(181.56f), vy(117.40f))
                quadraticTo(vx(131.95f), vy(128.90f), vx(113.61f), vy(176.41f))
                close()
            }
            val frontPath = Path().apply {
                moveTo(vx(122.29f), vy(103.48f))
                quadraticTo(vx(118.43f), vy(155.47f), vx(158.47f), vy(188.86f))
                quadraticTo(vx(162.34f), vy(136.87f), vx(122.29f), vy(103.48f))
                close()
            }

            // Stage 1: blades softly bloom/unfold (scale 0.92f -> 1.0f, gentle scissor unfold)
            val bladeScale = 0.92f + 0.08f * bloom
            val backFoldDeg = (1f - bloom) * 9f
            val frontFoldDeg = (1f - bloom) * -9f

            // Back blade (BL -> TR)
            rotate(degrees = backFoldDeg, pivot = center) {
                scale(scale = bladeScale, pivot = center) {
                    drawPath(
                        path = backPath,
                        brush = Brush.linearGradient(
                            colorStops = arrayOf(
                                0.00f to Color(0xFF02175B),
                                0.28f to Color(0xFF052F8C),
                                0.54f to Color(0xFF5975E9),
                                0.78f to Color(0xFF99C5D9),
                                1.00f to Color(0xFFC1D0D7)
                            ),
                            start = Offset(vx(113.61f), vy(176.41f)),
                            end = Offset(vx(181.56f), vy(117.40f))
                        )
                    )
                }
            }

            // Front blade (TL -> BR)
            rotate(degrees = frontFoldDeg, pivot = center) {
                scale(scale = bladeScale, pivot = center) {
                    drawPath(
                        path = frontPath,
                        alpha = 0.94f,
                        brush = Brush.linearGradient(
                            colorStops = arrayOf(
                                0.00f to Color(0xFF56D9E8),
                                0.28f to Color(0xFF3FB7E5),
                                0.50f to Color(0xFF7192EE),
                                0.78f to Color(0xFF521BAF),
                                1.00f to Color(0xFF3C1D79)
                            ),
                            start = Offset(vx(122.29f), vy(103.48f)),
                            end = Offset(vx(158.47f), vy(188.86f))
                        )
                    )
                }
            }

            // Central luminous crossing bloom
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color(0xFF8CC8FF).copy(alpha = 0.52f * (0.6f + 0.4f * glow)),
                        Color(0xFF6366F1).copy(alpha = 0.22f),
                        Color.Transparent
                    ),
                    center = Offset(vx(143f), vy(146f)),
                    radius = 20f * u
                ),
                center = Offset(vx(143f), vy(146f)),
                radius = 20f * u,
                blendMode = BlendMode.Screen
            )

            // Subtle circular rim around the emblem
            drawCircle(
                color = Color(0xFF7DD3FC).copy(alpha = 0.28f + 0.16f * glow),
                center = center,
                radius = discR,
                style = Stroke(width = 0.9f * u)
            )

            // Current comet angle sweeping clockwise from 225° -> 585° (one full crisp orbit)
            val cometAngleDeg = 225f + 360f * orbitT

            // Helper for Gaussian twinkle intensity as the comet head glides past a star-point angle
            fun twinkleAt(targetDeg: Float): Float {
                if (oAlpha <= 0.01f) return 0f
                val d = abs(cometAngleDeg - targetDeg)
                return (exp(-(d * d) / (2f * 22f * 22f)) * oAlpha).coerceIn(0f, 1f)
            }

            fun drawCornerStar(
                tip: Offset,
                haloColor: Color,
                targetAngleDeg: Float
            ) {
                val tw = twinkleAt(targetAngleDeg)
                val baseHaloR = 5.5f * u
                val haloR = baseHaloR * (1f + 1.15f * tw)
                val coreR = (1.5f + 0.9f * tw) * u

                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            haloColor.copy(alpha = (0.85f + 0.15f * tw).coerceAtMost(1f)),
                            haloColor.copy(alpha = 0.35f + 0.35f * tw),
                            Color.Transparent
                        ),
                        center = tip,
                        radius = haloR
                    ),
                    center = tip,
                    radius = haloR,
                    blendMode = BlendMode.Screen
                )

                // Crisp micro 4-point star glint while twinkling
                if (tw > 0.05f) {
                    val arm = (4.5f + 5.0f * tw) * u
                    val strokeW = (0.9f + 0.6f * tw) * u
                    drawLine(
                        color = Color.White.copy(alpha = 0.88f * tw),
                        start = Offset(tip.x - arm, tip.y),
                        end = Offset(tip.x + arm, tip.y),
                        strokeWidth = strokeW,
                        cap = StrokeCap.Round,
                        blendMode = BlendMode.Screen
                    )
                    drawLine(
                        color = Color.White.copy(alpha = 0.88f * tw),
                        start = Offset(tip.x, tip.y - arm),
                        end = Offset(tip.x, tip.y + arm),
                        strokeWidth = strokeW,
                        cap = StrokeCap.Round,
                        blendMode = BlendMode.Screen
                    )
                }

                drawCircle(
                    color = Color.White,
                    radius = coreR,
                    center = tip
                )
            }

            // All 4 corner stars twinkle in exact sequence as the comet sweeps past them
            scale(scale = bladeScale, pivot = center) {
                rotate(degrees = frontFoldDeg, pivot = center) {
                    drawCornerStar(Offset(vx(122.29f), vy(103.48f)), Color(0xFF56D9E8), 241.8f)
                    drawCornerStar(Offset(vx(158.47f), vy(188.86f)), Color(0xFFA855F7), 432.1f)
                }
                rotate(degrees = backFoldDeg, pivot = center) {
                    drawCornerStar(Offset(vx(181.56f), vy(117.40f)), Color(0xFFE0F2FE), 324.7f)
                    drawCornerStar(Offset(vx(113.61f), vy(176.41f)), Color(0xFF60A5FA), 493.2f)
                }
            }

            // Stage 2: Sleek comet-like orbital light sweep with fading gradient tail + glowing head dot
            if (oAlpha > 0.01f) {
                val tailSweepDeg = 122f
                val tailStartDeg = cometAngleDeg - tailSweepDeg

                // Rotate canvas so sweepGradient's 0° sits cleanly at the tail start with zero seam
                rotate(degrees = tailStartDeg, pivot = center) {
                    drawArc(
                        brush = Brush.sweepGradient(
                            colorStops = arrayOf(
                                0.00f to Color.Transparent,
                                0.14f to Color(0xFF7C3AED).copy(alpha = 0.25f * oAlpha),
                                0.26f to Color(0xFF38BDF8).copy(alpha = 0.78f * oAlpha),
                                0.34f to Color.White.copy(alpha = 0.96f * oAlpha),
                                0.36f to Color.Transparent
                            ),
                            center = center
                        ),
                        startAngle = 0f,
                        sweepAngle = tailSweepDeg,
                        useCenter = false,
                        topLeft = Offset(cx - orbitR, cy - orbitR),
                        size = Size(orbitR * 2f, orbitR * 2f),
                        style = Stroke(width = 2.6f * u, cap = StrokeCap.Round),
                        blendMode = BlendMode.Screen
                    )
                }

                // Glowing comet head dot
                val headRad = cometAngleDeg * PI / 180.0
                val headOffset = Offset(
                    cx + (orbitR * cos(headRad)).toFloat(),
                    cy + (orbitR * sin(headRad)).toFloat()
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            Color.White.copy(alpha = 0.98f * oAlpha),
                            Color(0xFF38BDF8).copy(alpha = 0.75f * oAlpha),
                            Color(0xFF8B5CF6).copy(alpha = 0.28f * oAlpha),
                            Color.Transparent
                        ),
                        center = headOffset,
                        radius = 12f * u
                    ),
                    center = headOffset,
                    radius = 12f * u,
                    blendMode = BlendMode.Screen
                )
                drawCircle(
                    color = Color.White.copy(alpha = oAlpha),
                    radius = 2.6f * u,
                    center = headOffset
                )
            }
        }
    }
}
