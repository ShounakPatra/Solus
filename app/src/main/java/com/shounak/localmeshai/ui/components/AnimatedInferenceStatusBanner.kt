package com.shounak.localmeshai.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shounak.localmeshai.ai.RequestProgress
import com.shounak.localmeshai.features.LocalWorkspaceVisuals
import kotlinx.coroutines.delay
import java.util.Locale

private val LOADING_MESSAGES = listOf(
    "The app may look frozen, but it's working hard behind the scenes…",
    "Mapping model weights into local memory…",
    "Warming up on-device compute kernels…"
)

private val THINKING_FIRST_TOKEN_MESSAGES = listOf(
    "Working through your prompt for the first token…",
    "Running attention layers offline — zero cloud calls…",
    "The app may look quiet, but your phone is crunching tokens…"
)

@Composable
fun AnimatedInferenceStatusBanner(
    progress: RequestProgress,
    modifier: Modifier = Modifier
) {
    val colors = MaterialTheme.colorScheme
    val reduceMotion = LocalWorkspaceVisuals.current.reduceMotion

    var messageIdx by remember(progress::class) { mutableIntStateOf(0) }
    var elapsedMs by remember(progress::class) { mutableLongStateOf(0L) }

    LaunchedEffect(progress::class) {
        val t0 = System.currentTimeMillis()
        while (true) {
            delay(500L)
            elapsedMs = System.currentTimeMillis() - t0
            val nextIdx = ((elapsedMs / 3500L).toInt())
            if (nextIdx != messageIdx) messageIdx = nextIdx
        }
    }

    val headline = when (progress) {
        is RequestProgress.LoadingModel -> LOADING_MESSAGES[messageIdx % LOADING_MESSAGES.size]
        is RequestProgress.ProcessingPrompt,
        is RequestProgress.Generating -> THINKING_FIRST_TOKEN_MESSAGES[messageIdx % THINKING_FIRST_TOKEN_MESSAGES.size]
        is RequestProgress.PreparingInput -> "Preparing prompt & attachments…"
        is RequestProgress.ValidatingBackend -> "Testing hardware accelerator compatibility…"
        is RequestProgress.RecoveringOnCpu -> "GPU initialization failed; falling back safely to CPU…"
        is RequestProgress.UsingTools -> "Running local tool call…"
        is RequestProgress.RetryingWithoutTools -> "Retrying answer cleanly without tool calls…"
        is RequestProgress.StoppingAfterTimeout -> "Stopping model cleanly after timeout…"
    }

    val infinite = rememberInfiniteTransition(label = "inference_wait_pulse")
    val pulse by infinite.animateFloat(
        initialValue = 0.45f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "inference_wait_dot"
    )
    val effectivePulse = if (reduceMotion) 0.85f else pulse

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .size(10.dp)
                .graphicsLayer {
                    scaleX = 0.82f + 0.35f * effectivePulse
                    scaleY = 0.82f + 0.35f * effectivePulse
                    alpha = effectivePulse
                }
                .clip(CircleShape)
                .background(
                    Brush.radialGradient(
                        listOf(Color(0xFF38BDF8), colors.primary)
                    )
                )
        )

        AnimatedContent(
            targetState = headline,
            transitionSpec = { fadeIn(tween(240)) togetherWith fadeOut(tween(180)) },
            label = "inference_status_headline",
            modifier = Modifier.weight(1f)
        ) { text ->
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant
            )
        }

        if (elapsedMs >= 1500L) {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = colors.primary.copy(alpha = 0.12f),
                border = BorderStroke(0.6.dp, colors.primary.copy(alpha = 0.30f))
            ) {
                Text(
                    text = String.format(Locale.US, "%.0fs", elapsedMs / 1000.0),
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                    fontWeight = FontWeight.SemiBold,
                    color = colors.primary,
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                )
            }
        }
    }
}
