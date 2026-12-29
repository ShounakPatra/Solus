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
    "Warming up on-device compute kernels…",
    "Preparing your private offline engine…",
    "Checking cached runtime shaders & graphs…",
    "Setting up KV cache inside device RAM…",
    "Tuning CPU/accelerator threads for this chip…",
    "Loading tokenizer and chat template locally…",
    "Almost ready — finalizing engine buffers…",
    "Zero cloud servers involved — loading right on your phone…",
    "Large quantized models take a moment on first load…",
    "Subsequent loads are faster thanks to cached kernels…"
)

private val THINKING_FIRST_TOKEN_MESSAGES = listOf(
    "Working through your prompt for the first token…",
    "Running attention layers offline — zero cloud calls…",
    "The app may look quiet, but your phone is crunching tokens…",
    "Reading your conversation context into the KV cache…",
    "Processing system instructions and active tools…",
    "Computing matrix multiplies on local hardware…",
    "Weighing possible next tokens before speaking…",
    "Prefilling prompt embeddings — first token coming up…",
    "Still working locally — longer prompts take a few extra seconds…",
    "Holding everything in RAM for private offline speed…",
    "Warming the decoder path for smooth streaming…",
    "Double-checking context before drafting a reply…",
    "Turning your words into tokens and hidden states…",
    "Almost there — first word takes the longest, then it flows…"
)

private val USING_TOOLS_MESSAGES = listOf(
    "Running local tool call…",
    "Gathering tool results before replying…",
    "Checking tool output so the answer stays grounded…",
    "Waiting for tool result to finish…",
    "Combining tool data with local context…",
    "Almost done fetching tool info…"
)

@Composable
fun AnimatedInferenceStatusBanner(
    progress: RequestProgress,
    modifier: Modifier = Modifier,
    turnKey: Any = Unit
) {
    val colors = MaterialTheme.colorScheme
    val reduceMotion = LocalWorkspaceVisuals.current.reduceMotion

    // Key timer state on the message/turn (not progress::class) so the elapsed pill
    // never resets back to 0s when phases or rotating status messages change.
    var elapsedMs by remember(turnKey) { mutableLongStateOf(0L) }
    var messageIdx by remember(turnKey) { mutableIntStateOf(0) }

    LaunchedEffect(turnKey) {
        val t0 = android.os.SystemClock.elapsedRealtime()
        while (true) {
            delay(500L)
            elapsedMs = (android.os.SystemClock.elapsedRealtime() - t0).coerceAtLeast(0L)
            val nextIdx = (elapsedMs / 3500L).toInt()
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
        is RequestProgress.UsingTools -> USING_TOOLS_MESSAGES[messageIdx % USING_TOOLS_MESSAGES.size]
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
            val totalSeconds = elapsedMs / 1000L
            val formattedElapsed = if (totalSeconds >= 60L) {
                String.format(Locale.US, "%dm %02ds", totalSeconds / 60L, totalSeconds % 60L)
            } else {
                String.format(Locale.US, "%ds", totalSeconds)
            }
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = colors.primary.copy(alpha = 0.12f),
                border = BorderStroke(0.6.dp, colors.primary.copy(alpha = 0.30f))
            ) {
                Text(
                    text = formattedElapsed,
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                    fontWeight = FontWeight.SemiBold,
                    color = colors.primary,
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                )
            }
        }
    }
}
