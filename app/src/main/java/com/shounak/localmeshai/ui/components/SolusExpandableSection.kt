package com.shounak.localmeshai.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.unit.IntSize

/**
 * Shared motion tokens for expandable Model Manager cards (Model Advisor, Specialized AI Models).
 * Opening uses a lively bouncy spring anchored strictly to [Alignment.Top] with clipToBounds()
 * so it feels playful without ever clipping from the top or ghosting into the header; closing uses
 * a snappy damped spring so content collapses cleanly in lockstep with LazyColumn items below.
 */
object SolusExpandMotion {
    const val DURATION_MS = 280
    val EASING: Easing = FastOutSlowInEasing

    val expandSizeSpec: FiniteAnimationSpec<IntSize> = spring(
        dampingRatio = 0.68f,
        stiffness = Spring.StiffnessMediumLow
    )
    val collapseSizeSpec: FiniteAnimationSpec<IntSize> = spring(
        dampingRatio = 0.94f,
        stiffness = Spring.StiffnessMedium
    )
    val fadeInSpec: FiniteAnimationSpec<Float> = tween(
        durationMillis = 200,
        easing = EASING
    )
    val fadeOutSpec: FiniteAnimationSpec<Float> = tween(
        durationMillis = 150,
        easing = EASING
    )

    @Composable
    fun chevronRotation(expanded: Boolean, reduceMotion: Boolean, label: String = "expand_chevron"): Float {
        val rotation by animateFloatAsState(
            targetValue = if (expanded) 180f else 0f,
            animationSpec = if (reduceMotion) snap() else spring(
                dampingRatio = 0.56f,
                stiffness = Spring.StiffnessMediumLow
            ),
            label = label
        )
        return rotation
    }
}

/**
 * Reusable top-anchored bouncy expandable container clipped to bounds so collapsing content never
 * bleeds or ghosts into the card header.
 */
@Composable
fun SolusExpandableSection(
    expanded: Boolean,
    reduceMotion: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    AnimatedVisibility(
        visible = expanded,
        modifier = modifier.clipToBounds(),
        enter = if (reduceMotion) {
            fadeIn(snap())
        } else {
            expandVertically(
                expandFrom = Alignment.Top,
                animationSpec = SolusExpandMotion.expandSizeSpec
            ) + scaleIn(
                initialScale = 0.96f,
                transformOrigin = TransformOrigin(0.5f, 0f),
                animationSpec = spring(
                    dampingRatio = 0.65f,
                    stiffness = Spring.StiffnessMediumLow
                )
            ) + fadeIn(animationSpec = SolusExpandMotion.fadeInSpec)
        },
        exit = if (reduceMotion) {
            fadeOut(snap())
        } else {
            shrinkVertically(
                shrinkTowards = Alignment.Top,
                animationSpec = SolusExpandMotion.collapseSizeSpec
            ) + scaleOut(
                targetScale = 0.98f,
                transformOrigin = TransformOrigin(0.5f, 0f),
                animationSpec = tween(durationMillis = 150, easing = SolusExpandMotion.EASING)
            ) + fadeOut(animationSpec = SolusExpandMotion.fadeOutSpec)
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clipToBounds()
        ) {
            content()
        }
    }
}
