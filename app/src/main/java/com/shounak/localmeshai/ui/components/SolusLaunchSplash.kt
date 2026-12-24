package com.shounak.localmeshai.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shounak.localmeshai.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Aurora Glass launch animation built around the real Solus circular logo PNG.
 * Runs non-blockingly over the live app (~1.3s total), tap anywhere to skip immediately,
 * and dismisses immediately when reduced motion is enabled.
 */
@Composable
fun SolusLaunchSplash(
    reduceMotion: Boolean,
    darkTheme: Boolean = true,
    onFinished: () -> Unit
) {
    val bgColor = if (darkTheme) Color(0xFF0A0F14) else Color(0xFFF4F7F9)
    val titleColor = if (darkTheme) Color.White else Color(0xFF0F172A)
    val subtitleColor = if (darkTheme) Color(0xFF7DD3FC).copy(alpha = 0.86f) else Color(0xFF0369A1).copy(alpha = 0.86f)

    val bloom = remember { Animatable(if (reduceMotion) 1f else 0.22f) }
    val logoAlpha = remember { Animatable(if (reduceMotion) 1f else 0f) }
    val tilt = remember { Animatable(if (reduceMotion) 0f else -16f) }
    val ripple1 = remember { Animatable(0f) }
    val ripple2 = remember { Animatable(0f) }
    val orbit = remember { Animatable(0f) }
    val sheen = remember { Animatable(-0.5f) }
    val haloPulse = remember { Animatable(0f) }
    val textProgress = remember { Animatable(0f) }
    val exitAlpha = remember { Animatable(1f) }
    val exitScale = remember { Animatable(1f) }

    LaunchedEffect(reduceMotion) {
        if (reduceMotion) {
            onFinished()
            return@LaunchedEffect
        }
        launch {
            logoAlpha.animateTo(1f, tween(durationMillis = 240, easing = FastOutSlowInEasing))
        }
        launch {
            bloom.animateTo(
                targetValue = 1f,
                animationSpec = spring(dampingRatio = 0.56f, stiffness = 220f)
            )
        }
        launch {
            tilt.animateTo(
                targetValue = 0f,
                animationSpec = spring(dampingRatio = 0.62f, stiffness = 175f)
            )
        }
        launch {
            orbit.animateTo(
                targetValue = 390f,
                animationSpec = tween(durationMillis = 1080, easing = FastOutSlowInEasing)
            )
        }
        launch {
            delay(110)
            ripple1.animateTo(1f, tween(durationMillis = 820, easing = FastOutSlowInEasing))
        }
        launch {
            delay(260)
            ripple2.animateTo(1f, tween(durationMillis = 820, easing = FastOutSlowInEasing))
        }
        launch {
            delay(200)
            haloPulse.animateTo(1f, tween(durationMillis = 420, easing = FastOutSlowInEasing))
            haloPulse.animateTo(0.68f, tween(durationMillis = 360, easing = LinearEasing))
        }
        launch {
            delay(320)
            sheen.animateTo(1.55f, tween(durationMillis = 560, easing = FastOutSlowInEasing))
        }
        launch {
            delay(250)
            textProgress.animateTo(
                targetValue = 1f,
                animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow)
            )
        }
        delay(1060)
        launch {
            exitScale.animateTo(1.08f, tween(durationMillis = 260, easing = FastOutSlowInEasing))
        }
        exitAlpha.animateTo(0f, tween(durationMillis = 240, easing = FastOutSlowInEasing))
        onFinished()
    }

    val skipInteraction = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                alpha = exitAlpha.value
                scaleX = exitScale.value
                scaleY = exitScale.value
            }
            .background(bgColor)
            .clickable(
                interactionSource = skipInteraction,
                indication = null,
                onClick = onFinished
            ),
        contentAlignment = Alignment.Center
    ) {
        // Ambient aurora glow & concentric shockwave rings behind the real logo
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2f, size.height / 2f - 26.dp.toPx())
            val maxR = size.minDimension * 0.70f * (0.55f + 0.45f * bloom.value)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color(0xFF22D3EE).copy(alpha = (if (darkTheme) 0.18f else 0.14f) * bloom.value),
                        Color(0xFF3B82F6).copy(alpha = (if (darkTheme) 0.13f else 0.10f) * bloom.value),
                        Color(0xFF7C3AED).copy(alpha = (if (darkTheme) 0.08f else 0.06f) * bloom.value),
                        Color.Transparent
                    ),
                    center = center,
                    radius = maxR
                ),
                center = center,
                radius = maxR
            )

            // Shockwave ring 1
            val r1 = ripple1.value
            if (r1 > 0.01f && r1 < 0.99f) {
                val ringRadius = (74.dp.toPx() + 92.dp.toPx() * r1)
                drawCircle(
                    color = Color(0xFF38BDF8).copy(alpha = (1f - r1) * 0.36f),
                    radius = ringRadius,
                    center = center,
                    style = Stroke(width = (2.2.dp.toPx() * (1f - r1 * 0.65f)).coerceAtLeast(0.6f))
                )
            }
            // Shockwave ring 2
            val r2 = ripple2.value
            if (r2 > 0.01f && r2 < 0.99f) {
                val ringRadius = (74.dp.toPx() + 126.dp.toPx() * r2)
                drawCircle(
                    color = Color(0xFF8B5CF6).copy(alpha = (1f - r2) * 0.28f),
                    radius = ringRadius,
                    center = center,
                    style = Stroke(width = (1.6.dp.toPx() * (1f - r2 * 0.65f)).coerceAtLeast(0.5f))
                )
            }
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Box(
                modifier = Modifier.size(188.dp),
                contentAlignment = Alignment.Center
            ) {
                // Orbital arc + glowing comet bead framing the real Solus logo
                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            alpha = logoAlpha.value.coerceIn(0f, 1f)
                        }
                ) {
                    val cx = size.width / 2f
                    val cy = size.height / 2f
                    val arcRadius = size.minDimension * 0.43f
                    val progressFade = (1f - orbit.value / 460f).coerceIn(0.20f, 1f)

                    // Soft circular aurora halo right around the emblem rim
                    val haloIntensity = haloPulse.value.coerceIn(0f, 1f)
                    if (haloIntensity > 0.01f) {
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(
                                    Color(0xFF22D3EE).copy(alpha = 0.28f * haloIntensity),
                                    Color(0xFF6366F1).copy(alpha = 0.16f * haloIntensity),
                                    Color.Transparent
                                ),
                                center = Offset(cx, cy),
                                radius = arcRadius * 1.18f
                            ),
                            center = Offset(cx, cy),
                            radius = arcRadius * 1.18f,
                            blendMode = if (darkTheme) BlendMode.Screen else BlendMode.SrcOver
                        )
                    }

                    // Sweeping orbital arc
                    val startAngle = orbit.value - 110f
                    val sweepAngle = 148f
                    drawArc(
                        brush = Brush.sweepGradient(
                            colors = listOf(
                                Color.Transparent,
                                Color(0xFF22D3EE).copy(alpha = 0.78f * progressFade),
                                Color(0xFF60A5FA).copy(alpha = 0.85f * progressFade),
                                Color(0xFF8B5CF6).copy(alpha = 0.65f * progressFade),
                                Color.Transparent
                            ),
                            center = Offset(cx, cy)
                        ),
                        startAngle = startAngle,
                        sweepAngle = sweepAngle,
                        useCenter = false,
                        topLeft = Offset(cx - arcRadius, cy - arcRadius),
                        size = Size(arcRadius * 2f, arcRadius * 2f),
                        style = Stroke(width = 2.6.dp.toPx(), cap = StrokeCap.Round)
                    )

                    // Glowing comet bead at the leading edge of the arc
                    val leadRad = ((startAngle + sweepAngle) * PI / 180.0)
                    val beadX = cx + (arcRadius * cos(leadRad)).toFloat()
                    val beadY = cy + (arcRadius * sin(leadRad)).toFloat()
                    val beadCenter = Offset(beadX, beadY)
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                Color.White.copy(alpha = 0.95f * progressFade),
                                Color(0xFF38BDF8).copy(alpha = 0.65f * progressFade),
                                Color.Transparent
                            ),
                            center = beadCenter,
                            radius = 12.dp.toPx()
                        ),
                        center = beadCenter,
                        radius = 12.dp.toPx(),
                        blendMode = if (darkTheme) BlendMode.Screen else BlendMode.SrcOver
                    )
                    drawCircle(
                        color = Color.White.copy(alpha = progressFade),
                        radius = 2.6.dp.toPx(),
                        center = beadCenter
                    )
                }

                // Real Solus circular logo PNG with spring bloom, tilt settle & diagonal glass sheen
                Box(
                    modifier = Modifier
                        .size(134.dp)
                        .graphicsLayer {
                            alpha = logoAlpha.value.coerceIn(0f, 1f)
                            scaleX = bloom.value
                            scaleY = bloom.value
                            rotationZ = tilt.value
                        }
                        .clip(CircleShape)
                        .border(
                            width = 1.2.dp,
                            brush = Brush.linearGradient(
                                colors = listOf(
                                    Color(0xFF7DD3FC).copy(alpha = 0.55f),
                                    Color(0xFF6366F1).copy(alpha = 0.28f),
                                    Color(0xFFA855F7).copy(alpha = 0.45f)
                                )
                            ),
                            shape = CircleShape
                        )
                        .drawWithContent {
                            drawContent()
                            val s = sheen.value
                            if (s in -0.45f..1.5f) {
                                val band = size.width * 0.42f
                                val x0 = s * size.width - band
                                val x1 = x0 + band
                                drawRect(
                                    brush = Brush.linearGradient(
                                        colors = listOf(
                                            Color.Transparent,
                                            Color.White.copy(alpha = 0.28f),
                                            Color(0xFFBAE6FD).copy(alpha = 0.16f),
                                            Color.Transparent
                                        ),
                                        start = Offset(x0, 0f),
                                        end = Offset(x1, size.height)
                                    ),
                                    blendMode = BlendMode.Screen
                                )
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.splash_logo),
                        contentDescription = "Solus Logo",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.graphicsLayer {
                    alpha = textProgress.value.coerceIn(0f, 1f)
                    translationY = (1f - textProgress.value) * 18.dp.toPx()
                }
            ) {
                Text(
                    text = "Solus",
                    color = titleColor,
                    fontSize = 30.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.4.sp
                )
                Spacer(modifier = Modifier.height(5.dp))
                Text(
                    text = "PRIVATE · ON-DEVICE AI",
                    color = subtitleColor,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    letterSpacing = 2.4.sp
                )
            }
        }
    }
}
