package com.shounak.localmeshai.ui.components

import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.view.ViewGroup
import android.view.WindowManager
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import com.shounak.localmeshai.features.LocalWorkspaceVisuals
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Ref-counted backdrop blur state for a host surface behind dialogs or modal sheets.
 * Using unique tokens keeps [acquire] and [release] idempotent across recompositions.
 */
class DialogBlurController {
    private val lock = Any()
    private val activeTokens = linkedSetOf<Any>()
    private val _isBlurred = MutableStateFlow(false)
    val isBlurred: StateFlow<Boolean> = _isBlurred.asStateFlow()

    val activeDialogCount: Int
        get() = synchronized(lock) { activeTokens.size }

    fun acquire(token: Any): Int = synchronized(lock) {
        activeTokens.add(token)
        _isBlurred.value = true
        activeTokens.size
    }

    fun release(token: Any): Int = synchronized(lock) {
        activeTokens.remove(token)
        _isBlurred.value = activeTokens.isNotEmpty()
        activeTokens.size
    }
}

val LocalParentBlurController = compositionLocalOf<DialogBlurController?> { null }

/**
 * Wraps [content] so that whenever any descendant dialog or sheet acquires this host's
 * [DialogBlurController], the entire host surface smoothly blurs and dims behind the dialog.
 */
@Composable
fun BlurredDialogHost(
    modifier: Modifier = Modifier,
    blurRadius: Dp = 18.dp,
    dimAlpha: Float = 0.30f,
    content: @Composable () -> Unit
) {
    val controller = remember { DialogBlurController() }
    val isBlurred by controller.isBlurred.collectAsState()
    val reduceMotion = LocalWorkspaceVisuals.current.reduceMotion

    val animatedBlur by animateDpAsState(
        targetValue = if (isBlurred) blurRadius else 0.dp,
        animationSpec = if (reduceMotion) snap() else tween(durationMillis = 170),
        label = "dialog_backdrop_blur"
    )
    val animatedDim by animateFloatAsState(
        targetValue = if (isBlurred) dimAlpha else 0f,
        animationSpec = if (reduceMotion) snap() else tween(durationMillis = 170),
        label = "dialog_backdrop_dim"
    )

    val blurModifier = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && animatedBlur > 0.5.dp) {
        Modifier.blur(radius = animatedBlur, edgeTreatment = BlurredEdgeTreatment.Rectangle)
    } else {
        Modifier
    }

    CompositionLocalProvider(LocalParentBlurController provides controller) {
        Box(modifier = modifier) {
            Box(modifier = blurModifier) {
                content()
            }
            if (animatedDim > 0.005f) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .background(Color.Black.copy(alpha = animatedDim))
                )
            }
        }
    }
}

/**
 * Applies blur outside the current dialog/sheet window both by acquiring the enclosing
 * [BlurredDialogHost] and by configuring Android's dialog window cleanly.
 */
@Composable
fun ApplyDialogBackdropBlur(
    dimAmount: Float = 0.42f,
    blurBehindRadiusPx: Int = 48
) {
    val parentController = LocalParentBlurController.current
    val token = remember { Any() }
    DisposableEffect(parentController) {
        parentController?.acquire(token)
        onDispose {
            parentController?.release(token)
        }
    }

    val window = (LocalView.current.parent as? DialogWindowProvider)?.window
    SideEffect {
        window?.let { w ->
            val hostBlursFullScreen = parentController != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
            if (hostBlursFullScreen) {
                w.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                w.clearFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                w.setDimAmount(0f)
                val attrs = w.attributes
                if (attrs.blurBehindRadius != 0) {
                    attrs.blurBehindRadius = 0
                    w.attributes = attrs
                }
            } else {
                w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                w.setDimAmount(dimAmount)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    w.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                    val attrs = w.attributes
                    if (attrs.blurBehindRadius != blurBehindRadiusPx) {
                        attrs.blurBehindRadius = blurBehindRadiusPx
                        w.attributes = attrs
                    }
                }
            }
        }
    }
}

/**
 * Standard Solus dialog container that spans edge-to-edge cleanly (avoiding floating window
 * elevation/blur seam lines), blurs everything outside the dialog, and provides a nested
 * [BlurredDialogHost] for child dialogs. Content is laid out inside the system-bar/cutout/IME insets
 * (see [applySystemInsets]) so tall dialogs never run under the bars.
 */
@Composable
fun SolusDialog(
    onDismissRequest: () -> Unit,
    properties: DialogProperties = DialogProperties(),
    dimAmount: Float = 0.42f,
    blurBehindRadiusPx: Int = 48,
    hostDimAlpha: Float = 0f,
    transparentWindowBackground: Boolean = true,
    applySystemInsets: Boolean = true,
    content: @Composable () -> Unit
) {
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(
            dismissOnBackPress = properties.dismissOnBackPress,
            dismissOnClickOutside = properties.dismissOnClickOutside,
            securePolicy = properties.securePolicy,
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect {
            window?.apply {
                // Edge-to-edge MATCH_PARENT window prevents OEM floating-dialog frame/shadow lines
                // from cutting across above and below dialog cards.
                setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                if (transparentWindowBackground) {
                    setBackgroundDrawable(ColorDrawable(android.graphics.Color.TRANSPARENT))
                }
                WindowCompat.setDecorFitsSystemWindows(this, false)
                @Suppress("DEPRECATION")
                run {
                    statusBarColor = android.graphics.Color.TRANSPARENT
                    navigationBarColor = android.graphics.Color.TRANSPARENT
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    isNavigationBarContrastEnforced = false
                }
                decorView.elevation = 0f
            }
        }
        ApplyDialogBackdropBlur(
            dimAmount = dimAmount,
            blurBehindRadiusPx = blurBehindRadiusPx
        )
        var contentBounds by remember { mutableStateOf<Rect?>(null) }
        val widthConstrainedModifier = if (properties.usePlatformDefaultWidth) {
            Modifier.widthIn(max = 560.dp).padding(horizontal = 16.dp)
        } else {
            Modifier
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (properties.dismissOnClickOutside) {
                        Modifier.pointerInput(onDismissRequest) {
                            detectTapGestures { offset ->
                                val bounds = contentBounds
                                if (bounds == null || !bounds.contains(offset)) {
                                    onDismissRequest()
                                }
                            }
                        }
                    } else {
                        Modifier
                    }
                )
                // Keep the dialog card clear of the status bar, display cutout, navigation bar and
                // keyboard. The scrim still spans the whole window (the tap target above is outside
                // this padding). Full-screen dialogs that paint behind the bars themselves opt out.
                .then(
                    if (applySystemInsets) Modifier.windowInsetsPadding(WindowInsets.safeDrawing) else Modifier
                ),
            contentAlignment = Alignment.Center
        ) {
            val reduceMotion = com.shounak.localmeshai.features.LocalWorkspaceVisuals.current.reduceMotion
            var visible by remember { mutableStateOf(reduceMotion) }
            LaunchedEffect(Unit) { visible = true }
            val dialogScale by androidx.compose.animation.core.animateFloatAsState(
                targetValue = if (visible) 1f else 0.91f,
                animationSpec = if (reduceMotion) {
                    androidx.compose.animation.core.snap()
                } else {
                    androidx.compose.animation.core.spring(
                        dampingRatio = androidx.compose.animation.core.Spring.DampingRatioMediumBouncy,
                        stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow
                    )
                },
                label = "solus_dialog_scale"
            )
            val dialogAlpha by androidx.compose.animation.core.animateFloatAsState(
                targetValue = if (visible) 1f else 0f,
                animationSpec = if (reduceMotion) {
                    androidx.compose.animation.core.snap()
                } else {
                    androidx.compose.animation.core.tween(durationMillis = 150)
                },
                label = "solus_dialog_alpha"
            )
            Box(
                modifier = widthConstrainedModifier
                    .graphicsLayer {
                        scaleX = dialogScale
                        scaleY = dialogScale
                        alpha = dialogAlpha
                    }
                    .onGloballyPositioned { coords ->
                        contentBounds = coords.boundsInRoot()
                    }
            ) {
                BlurredDialogHost(dimAlpha = hostDimAlpha) {
                    content()
                }
            }
        }
    }
}
