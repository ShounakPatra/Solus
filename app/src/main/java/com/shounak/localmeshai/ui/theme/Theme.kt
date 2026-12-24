package com.shounak.localmeshai.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.ripple.RippleAlpha
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import kotlinx.coroutines.launch

/**
 * Global Aurora Glass tap indication: replaces harsh circular Material ripples with a soft,
 * vertical specular sheen wash that feels like tapping translucent glass.
 */
private data class SolusGlassIndication(private val isDark: Boolean) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode =
        SolusGlassIndicationNode(interactionSource, isDark)

    private class SolusGlassIndicationNode(
        private val interactionSource: InteractionSource,
        private val isDark: Boolean
    ) : Modifier.Node(), DrawModifierNode {
        private val sheen = Animatable(0f)

        override fun onAttach() {
            coroutineScope.launch {
                val activePresses = mutableListOf<PressInteraction.Press>()
                interactionSource.interactions.collect { interaction ->
                    when (interaction) {
                        is PressInteraction.Press -> {
                            activePresses.add(interaction)
                            launch {
                                sheen.animateTo(
                                    targetValue = if (isDark) 0.11f else 0.07f,
                                    animationSpec = tween(durationMillis = 70),
                                    block = { invalidateDraw() }
                                )
                            }
                        }
                        is PressInteraction.Release -> {
                            activePresses.remove(interaction.press)
                            if (activePresses.isEmpty()) {
                                launch {
                                    sheen.animateTo(
                                        targetValue = 0f,
                                        animationSpec = tween(durationMillis = 190),
                                        block = { invalidateDraw() }
                                    )
                                }
                            }
                        }
                        is PressInteraction.Cancel -> {
                            activePresses.remove(interaction.press)
                            if (activePresses.isEmpty()) {
                                launch {
                                    sheen.animateTo(
                                        targetValue = 0f,
                                        animationSpec = tween(durationMillis = 140),
                                        block = { invalidateDraw() }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        override fun ContentDrawScope.draw() {
            drawContent()
            val alpha = sheen.value
            if (alpha > 0.002f) {
                val tint = if (isDark) Color.White else Color.Black
                drawRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            tint.copy(alpha = alpha),
                            tint.copy(alpha = alpha * 0.35f)
                        )
                    )
                )
            }
        }
    }
}

private val DarkColorScheme = darkColorScheme(
    primary = AccentBlue,
    onPrimary = Color(0xFF002B3B),
    primaryContainer = Color(0xFF123E52),
    onPrimaryContainer = Color(0xFFCDEFFF),
    secondary = StatusAmber,
    onSecondary = Color(0xFF3F2600),
    secondaryContainer = Color(0xFF49351F),
    onSecondaryContainer = Color(0xFFFFDDB5),
    tertiary = StatusGreen,
    onTertiary = Color(0xFF00391E),
    tertiaryContainer = Color(0xFF163D2A),
    onTertiaryContainer = Color(0xFFB7F3CE),
    error = StatusRed,
    errorContainer = Color(0xFF4A2027),
    onErrorContainer = Color(0xFFFFDADD),
    background = Slate925,
    onBackground = Slate100,
    surface = Slate850,
    onSurface = Slate100,
    surfaceVariant = Slate750,
    onSurfaceVariant = Slate300,
    outline = Slate500,
    outlineVariant = Color(0xFF2D3B47),
    surfaceBright = Slate650,
    surfaceContainerLowest = Slate950,
    surfaceContainerLow = Slate900,
    surfaceContainer = Slate800,
    surfaceContainerHigh = Slate750,
    surfaceContainerHighest = Slate700,
    surfaceDim = Slate925,
    surfaceTint = AccentBlue
)

private val LightColorScheme = lightColorScheme(
    primary = AccentBlueDark,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFC6EDFF),
    onPrimaryContainer = Color(0xFF003548),
    secondary = Color(0xFFA45B00),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFFFDDB5),
    onSecondaryContainer = Color(0xFF3A2200),
    tertiary = Color(0xFF167A46),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFB7F3CE),
    onTertiaryContainer = Color(0xFF00391E),
    error = Color(0xFFBA4050),
    errorContainer = Color(0xFFFFDADD),
    onErrorContainer = Color(0xFF40000A),
    background = Color(0xFFF4F7F9),
    onBackground = Color(0xFF111820),
    surface = Color.White,
    onSurface = Color(0xFF111820),
    surfaceVariant = Color(0xFFDDE5EB),
    onSurfaceVariant = Color(0xFF465664),
    outline = Color(0xFF71818E),
    outlineVariant = Color(0xFFC5D0D8),
    surfaceBright = Color.White,
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF7F9FA),
    surfaceContainer = Color(0xFFEEF2F5),
    surfaceContainerHigh = Color(0xFFE6ECEF),
    surfaceContainerHighest = Color(0xFFDDE5EA),
    surfaceDim = Color(0xFFD8E0E6),
    surfaceTint = AccentBlueDark
)

// A compact, consistent radius scale shared by cards, controls, and dialogs.
private val ExpressiveShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LocalMeshAITheme(
    darkTheme: Boolean = true,
    dynamicColor: Boolean = false,
    customTextColorArgb: Int? = null,
    content: @Composable () -> Unit
) {
    val baseColorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> DarkColorScheme
        else -> LightColorScheme
    }
    val colorScheme = if (customTextColorArgb != null) {
        val customText = Color(customTextColorArgb or 0xFF000000.toInt())
        val subtleText = customText.copy(alpha = 0.78f)
        baseColorScheme.copy(
            onBackground = customText,
            onSurface = customText,
            onSurfaceVariant = subtleText,
            onPrimaryContainer = customText,
            onSecondaryContainer = customText,
            onTertiaryContainer = customText,
            onErrorContainer = customText
        )
    } else {
        baseColorScheme
    }
    val view = LocalView.current
    if (!view.isInEditMode) {
        // Only update status/nav bar icon appearance when dark-theme state
        // actually changes.  enableEdgeToEdge() in MainActivity already sets
        // the bar colours to transparent once; repeating that in a SideEffect
        // on every recomposition can cause some GPUs to briefly invalidate the
        // window surface, flashing the underlying windowBackground colour.
        LaunchedEffect(darkTheme) {
            val window = (view.context as Activity).window
            val insetsController = WindowCompat.getInsetsController(window, view)
            insetsController.isAppearanceLightStatusBars = !darkTheme
            insetsController.isAppearanceLightNavigationBars = !darkTheme
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                window.isNavigationBarContrastEnforced = false
            }
        }
    }

    val glassIndication = remember(darkTheme) { SolusGlassIndication(isDark = darkTheme) }
    val glassRippleConfig = remember(darkTheme) {
        RippleConfiguration(
            color = if (darkTheme) Color.White else Color.Black,
            rippleAlpha = RippleAlpha(
                draggedAlpha = 0.08f,
                focusedAlpha = 0.08f,
                hoveredAlpha = 0.05f,
                pressedAlpha = if (darkTheme) 0.09f else 0.06f
            )
        )
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        shapes = ExpressiveShapes
    ) {
        CompositionLocalProvider(
            LocalContentColor provides colorScheme.onSurface,
            LocalIndication provides glassIndication,
            LocalRippleConfiguration provides glassRippleConfig
        ) {
            content()
        }
    }
}
