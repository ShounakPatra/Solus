package com.shounak.localmeshai.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.shounak.localmeshai.utils.AppSettings
import com.shounak.localmeshai.utils.GlassDispersionCard
import com.shounak.localmeshai.utils.LiquidGlassButton
import com.shounak.localmeshai.utils.fluidReveal
import dev.chrisbanes.haze.HazeState
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure HSV / RGB / ARGB conversion helpers and basic color swatches for [EditColorsDialog].
 */
object ColorPickerMath {
    private const val OPAQUE_MASK = 0xFF000000.toInt()

    val BASIC_COLOR_PALETTE: List<Int> = listOf(
        // Row 1: soft reds, coral, mint, cyan, blue, navy
        0xFFFF9AA2.toInt(), 0xFFEF4444.toInt(), 0xFF883939.toInt(), 0xFF7F4F4F.toInt(),
        0xFF99F6E4.toInt(), 0xFF38BDF8.toInt(), 0xFF2563EB.toInt(), 0xFF1E3A8A.toInt(),
        // Row 2: creams, yellows, orange, indigo, slate, purple
        0xFFFEF08A.toInt(), 0xFFFACC15.toInt(), 0xFFFB923C.toInt(), 0xFFF97316.toInt(),
        0xFF818CF8.toInt(), 0xFF6366F1.toInt(), 0xFF475569.toInt(), 0xFF7E22CE.toInt(),
        // Row 3: greens, sage, pinks, magenta, rose, plum
        0xFF86EFAC.toInt(), 0xFF4ADE80.toInt(), 0xFF16A34A.toInt(), 0xFF15803D.toInt(),
        0xFFF9A8D4.toInt(), 0xFFF472B6.toInt(), 0xFFD946EF.toInt(), 0xFF9D174D.toInt(),
        // Row 4: forest, teal, neutrals from black to crisp white
        0xFF166534.toInt(), 0xFF0D9488.toInt(), 0xFF0F766E.toInt(), 0xFF6B21A8.toInt(),
        0xFF000000.toInt(), 0xFF64748B.toInt(), 0xFFCBD5E1.toInt(), 0xFFFFFFFF.toInt()
    )

    fun rgbToArgb(r: Int, g: Int, b: Int): Int {
        val rc = r.coerceIn(0, 255)
        val gc = g.coerceIn(0, 255)
        val bc = b.coerceIn(0, 255)
        return OPAQUE_MASK or (rc shl 16) or (gc shl 8) or bc
    }

    /**
     * Preserves default theme text color (`null`) when the user opens the picker while no custom
     * color is set and presses OK without choosing a different color.
     */
    fun resolveConfirmCustomColor(
        hasCustomTextColor: Boolean,
        initialColorArgb: Int,
        chosenArgb: Int
    ): Int? {
        val normalizedChosen = chosenArgb or OPAQUE_MASK
        val normalizedInitial = initialColorArgb or OPAQUE_MASK
        return if (!hasCustomTextColor && normalizedChosen == normalizedInitial) {
            null
        } else {
            normalizedChosen
        }
    }

    fun argbToRgb(argb: Int): Triple<Int, Int, Int> {
        val r = (argb ushr 16) and 0xFF
        val g = (argb ushr 8) and 0xFF
        val b = argb and 0xFF
        return Triple(r, g, b)
    }

    fun hsvToRgb(hue: Float, saturation: Float, value: Float): Triple<Int, Int, Int> {
        val hRaw = if (hue.isFinite()) hue else 0f
        val h = ((hRaw % 360f) + 360f) % 360f
        val s = (if (saturation.isFinite()) saturation else 0f).coerceIn(0f, 1f)
        val v = (if (value.isFinite()) value else 0f).coerceIn(0f, 1f)

        val c = v * s
        val x = c * (1f - abs((h / 60f) % 2f - 1f))
        val m = v - c

        val (r1, g1, b1) = when {
            h < 60f -> Triple(c, x, 0f)
            h < 120f -> Triple(x, c, 0f)
            h < 180f -> Triple(0f, c, x)
            h < 240f -> Triple(0f, x, c)
            h < 300f -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        return Triple(
            ((r1 + m) * 255f).roundToInt().coerceIn(0, 255),
            ((g1 + m) * 255f).roundToInt().coerceIn(0, 255),
            ((b1 + m) * 255f).roundToInt().coerceIn(0, 255)
        )
    }

    fun rgbToHsv(r: Int, g: Int, b: Int): Triple<Float, Float, Float> {
        val rf = r.coerceIn(0, 255) / 255f
        val gf = g.coerceIn(0, 255) / 255f
        val bf = b.coerceIn(0, 255) / 255f

        val maxC = max(rf, max(gf, bf))
        val minC = min(rf, min(gf, bf))
        val delta = maxC - minC

        val hue = when {
            delta < 1e-6f -> 0f
            maxC == rf -> 60f * (((gf - bf) / delta) % 6f)
            maxC == gf -> 60f * (((bf - rf) / delta) + 2f)
            else -> 60f * (((rf - gf) / delta) + 4f)
        }.let { if (it < 0f) it + 360f else it }

        val sat = if (maxC <= 1e-6f) 0f else (delta / maxC).coerceIn(0f, 1f)
        val value = maxC.coerceIn(0f, 1f)
        return Triple(hue, sat, value)
    }
}

private const val CUSTOM_SWATCH_SLOTS = 16

/**
 * Aurora Glass HSV / Hex / RGB color editor styled after classic color pickers, allowing the user
 * to customize every app text color or pick from Basic / Custom color swatches.
 */
@Composable
fun EditColorsDialog(
    initialColorArgb: Int,
    hasCustomTextColor: Boolean,
    savedCustomSwatches: List<Int>,
    hazeState: HazeState,
    onConfirm: (Int) -> Unit,
    onSaveCustomSwatch: (Int) -> Unit,
    onRemoveCustomSwatch: (Int) -> Unit = {},
    onResetToDefault: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val initialRgb = remember(initialColorArgb) { ColorPickerMath.argbToRgb(initialColorArgb) }
    val initialHsv = remember(initialRgb) {
        ColorPickerMath.rgbToHsv(initialRgb.first, initialRgb.second, initialRgb.third)
    }

    var hue by remember { mutableFloatStateOf(initialHsv.first) }
    var saturation by remember { mutableFloatStateOf(initialHsv.second) }
    var brightness by remember { mutableFloatStateOf(initialHsv.third) }
    var hexInput by remember { mutableStateOf(AppSettings.formatHexColorRgb(initialColorArgb)) }
    var redInput by remember { mutableStateOf(initialRgb.first.toString()) }
    var greenInput by remember { mutableStateOf(initialRgb.second.toString()) }
    var blueInput by remember { mutableStateOf(initialRgb.third.toString()) }

    val currentRgb = ColorPickerMath.hsvToRgb(hue, saturation, brightness)
    val currentArgb = ColorPickerMath.rgbToArgb(currentRgb.first, currentRgb.second, currentRgb.third)

    fun syncInputsFromRgb(r: Int, g: Int, b: Int) {
        val argb = ColorPickerMath.rgbToArgb(r, g, b)
        hexInput = AppSettings.formatHexColorRgb(argb)
        redInput = r.toString()
        greenInput = g.toString()
        blueInput = b.toString()
    }

    fun applyHsv(newH: Float, newS: Float, newV: Float) {
        hue = newH.coerceIn(0f, 360f)
        saturation = newS.coerceIn(0f, 1f)
        brightness = newV.coerceIn(0f, 1f)
        val (r, g, b) = ColorPickerMath.hsvToRgb(hue, saturation, brightness)
        syncInputsFromRgb(r, g, b)
    }

    fun applyRgb(r: Int, g: Int, b: Int, updateChannelInputs: Boolean = false) {
        val rc = r.coerceIn(0, 255)
        val gc = g.coerceIn(0, 255)
        val bc = b.coerceIn(0, 255)
        val (h, s, v) = ColorPickerMath.rgbToHsv(rc, gc, bc)
        hue = h
        saturation = s
        brightness = v
        hexInput = AppSettings.formatHexColorRgb(ColorPickerMath.rgbToArgb(rc, gc, bc))
        if (updateChannelInputs) {
            redInput = rc.toString()
            greenInput = gc.toString()
            blueInput = bc.toString()
        }
    }

    fun applyArgb(argb: Int) {
        val (r, g, b) = ColorPickerMath.argbToRgb(argb)
        applyRgb(r, g, b, updateChannelInputs = true)
    }

    val maxDialogHeight = (LocalConfiguration.current.screenHeightDp.dp - 44.dp).coerceAtLeast(360.dp)

    SolusDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            contentAlignment = Alignment.Center
        ) {
            GlassDispersionCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 500.dp)
                    .heightIn(max = maxDialogHeight)
                    .wrapContentHeight()
                    .fluidReveal(initialScale = 0.94f, initialYOffset = 12.dp),
                hazeState = hazeState,
                cornerRadius = 24.dp,
                blurRadius = 30.dp,
                tintColor = colors.surfaceContainerHigh.copy(alpha = 0.78f),
                borderAlpha = 0.48f,
                contentPadding = PaddingValues(18.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "Edit colors",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = colors.onSurface
                    )

                    // Live readable preview pill over current surface theme
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = colors.surface.copy(alpha = 0.85f),
                        border = BorderStroke(0.8.dp, colors.outlineVariant.copy(alpha = 0.45f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Preview: Solus interface & chat text",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                color = Color(currentArgb),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = AppSettings.formatHexColorRgb(currentArgb),
                                style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                                color = Color(currentArgb)
                            )
                        }
                    }

                    // 2D Hue/Saturation square + live swatch + Vertical Brightness slider
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(172.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        HueSaturationSpectrumSquare(
                            hue = hue,
                            saturation = saturation,
                            onChange = { nextH, nextS ->
                                applyHsv(nextH, nextS, brightness)
                            },
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                        )

                        // Live swatch strip (matches Paint center bar)
                        Box(
                            modifier = Modifier
                                .width(26.dp)
                                .fillMaxHeight()
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color(currentArgb))
                                .border(1.dp, colors.outlineVariant.copy(alpha = 0.65f), RoundedCornerShape(10.dp))
                        )

                        // Vertical value/brightness bar
                        BrightnessValueSlider(
                            hue = hue,
                            saturation = saturation,
                            brightness = brightness,
                            onChange = { nextV ->
                                applyHsv(hue, saturation, nextV)
                            },
                            modifier = Modifier
                                .width(24.dp)
                                .fillMaxHeight()
                        )
                    }

                    // Hex + RGB numeric fields
                    val fieldColors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = colors.primary,
                        unfocusedBorderColor = colors.outlineVariant.copy(alpha = 0.55f),
                        focusedContainerColor = colors.surfaceContainerLow.copy(alpha = 0.55f),
                        unfocusedContainerColor = colors.surfaceContainerLow.copy(alpha = 0.40f),
                        focusedTextColor = colors.onSurface,
                        unfocusedTextColor = colors.onSurface
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = hexInput,
                            onValueChange = { raw ->
                                val filtered = raw.uppercase().filter { it == '#' || it in '0'..'9' || it in 'A'..'F' }.take(7)
                                hexInput = filtered
                                AppSettings.parseHexColorRgb(filtered)?.let { parsedArgb ->
                                    val (r, g, b) = ColorPickerMath.argbToRgb(parsedArgb)
                                    val (h, s, v) = ColorPickerMath.rgbToHsv(r, g, b)
                                    hue = h
                                    saturation = s
                                    brightness = v
                                    redInput = r.toString()
                                    greenInput = g.toString()
                                    blueInput = b.toString()
                                }
                            },
                            label = { Text("Hex", style = MaterialTheme.typography.labelSmall) },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                            shape = RoundedCornerShape(12.dp),
                            colors = fieldColors,
                            modifier = Modifier.weight(1.35f)
                        )

                        OutlinedTextField(
                            value = redInput,
                            onValueChange = { raw ->
                                val digits = raw.filter { it.isDigit() }.take(3)
                                redInput = digits
                                digits.toIntOrNull()?.let { r ->
                                    if (r in 0..255) applyRgb(r, currentRgb.second, currentRgb.third)
                                }
                            },
                            label = { Text("R", style = MaterialTheme.typography.labelSmall) },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodySmall,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            shape = RoundedCornerShape(12.dp),
                            colors = fieldColors,
                            modifier = Modifier.weight(1f)
                        )

                        OutlinedTextField(
                            value = greenInput,
                            onValueChange = { raw ->
                                val digits = raw.filter { it.isDigit() }.take(3)
                                greenInput = digits
                                digits.toIntOrNull()?.let { g ->
                                    if (g in 0..255) applyRgb(currentRgb.first, g, currentRgb.third)
                                }
                            },
                            label = { Text("G", style = MaterialTheme.typography.labelSmall) },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodySmall,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            shape = RoundedCornerShape(12.dp),
                            colors = fieldColors,
                            modifier = Modifier.weight(1f)
                        )

                        OutlinedTextField(
                            value = blueInput,
                            onValueChange = { raw ->
                                val digits = raw.filter { it.isDigit() }.take(3)
                                blueInput = digits
                                digits.toIntOrNull()?.let { b ->
                                    if (b in 0..255) applyRgb(currentRgb.first, currentRgb.second, b)
                                }
                            },
                            label = { Text("B", style = MaterialTheme.typography.labelSmall) },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodySmall,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            shape = RoundedCornerShape(12.dp),
                            colors = fieldColors,
                            modifier = Modifier.weight(1f)
                        )
                    }

                    // Basic colors grid (4 rows x 8 columns)
                    Text(
                        text = "Basic colors",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.onSurfaceVariant
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        ColorPickerMath.BASIC_COLOR_PALETTE.chunked(8).forEach { rowColors ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                rowColors.forEach { swatchArgb ->
                                    ColorSwatchDot(
                                        argb = swatchArgb,
                                        selected = swatchArgb == currentArgb,
                                        onClick = { applyArgb(swatchArgb) }
                                    )
                                }
                            }
                        }
                    }

                    // Custom colors grid + '+' add swatch button
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Custom colors",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.onSurfaceVariant
                        )
                        LiquidGlassButton(
                            onClick = { onSaveCustomSwatch(currentArgb) },
                            hazeState = hazeState,
                            shape = RoundedCornerShape(10.dp),
                            tintColor = colors.primary.copy(alpha = 0.16f),
                            modifier = Modifier
                                .height(30.dp)
                                .border(0.8.dp, colors.primary.copy(alpha = 0.45f), RoundedCornerShape(10.dp)),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp)
                        ) {
                            Icon(
                                imageVector = AppIcons.Add,
                                contentDescription = "Save to Custom colors",
                                tint = colors.primary,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = "Save",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.primary
                            )
                        }
                    }

                    val haptic = LocalHapticFeedback.current
                    var pendingDeleteSwatchArgb by remember { mutableStateOf<Int?>(null) }

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (rowIndex in 0 until 2) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                for (colIndex in 0 until 8) {
                                    val slotIdx = rowIndex * 8 + colIndex
                                    val swatchArgb = savedCustomSwatches.getOrNull(slotIdx)
                                    if (swatchArgb != null) {
                                        ColorSwatchDot(
                                            argb = swatchArgb,
                                            selected = swatchArgb == currentArgb,
                                            onClick = { applyArgb(swatchArgb) },
                                            onLongClick = {
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                pendingDeleteSwatchArgb = swatchArgb
                                            }
                                        )
                                    } else {
                                        EmptyCustomSwatchSlot(borderColor = colors.outlineVariant.copy(alpha = 0.55f))
                                    }
                                }
                            }
                        }
                    }

                    pendingDeleteSwatchArgb?.let { targetArgb ->
                        SolusDialog(
                            onDismissRequest = { pendingDeleteSwatchArgb = null },
                            properties = DialogProperties(usePlatformDefaultWidth = false)
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 24.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                GlassDispersionCard(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .widthIn(max = 380.dp)
                                        .fluidReveal(initialScale = 0.94f, initialYOffset = 10.dp),
                                    hazeState = hazeState,
                                    cornerRadius = 22.dp,
                                    contentPadding = PaddingValues(20.dp)
                                ) {
                                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(30.dp)
                                                    .clip(CircleShape)
                                                    .background(Color(targetArgb))
                                                    .border(1.2.dp, colors.outline.copy(alpha = 0.7f), CircleShape)
                                            )
                                            Column {
                                                Text(
                                                    text = "Delete Custom Color",
                                                    style = MaterialTheme.typography.titleMedium,
                                                    fontWeight = FontWeight.Bold,
                                                    color = colors.onSurface
                                                )
                                                Text(
                                                    text = AppSettings.formatHexColorRgb(targetArgb),
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontFamily = FontFamily.Monospace,
                                                    color = colors.onSurfaceVariant
                                                )
                                            }
                                        }
                                        Text(
                                            text = "Remove this saved swatch from your custom color palette?",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.onSurfaceVariant
                                        )
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            LiquidGlassButton(
                                                onClick = { pendingDeleteSwatchArgb = null },
                                                hazeState = hazeState,
                                                shape = RoundedCornerShape(12.dp),
                                                tintColor = colors.surfaceContainerHighest.copy(alpha = 0.45f),
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .height(40.dp)
                                            ) {
                                                Text(
                                                    text = "Cancel",
                                                    style = MaterialTheme.typography.labelLarge,
                                                    color = colors.onSurface
                                                )
                                            }
                                            LiquidGlassButton(
                                                onClick = {
                                                    onRemoveCustomSwatch(targetArgb)
                                                    pendingDeleteSwatchArgb = null
                                                },
                                                hazeState = hazeState,
                                                shape = RoundedCornerShape(12.dp),
                                                tintColor = colors.error.copy(alpha = 0.25f),
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .height(40.dp)
                                                    .border(
                                                        1.dp,
                                                        colors.error.copy(alpha = 0.55f),
                                                        RoundedCornerShape(12.dp)
                                                    )
                                            ) {
                                                Text(
                                                    text = "Delete",
                                                    style = MaterialTheme.typography.labelLarge,
                                                    fontWeight = FontWeight.Bold,
                                                    color = colors.error
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Footer buttons: Default/Reset, Cancel, OK
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (hasCustomTextColor) {
                            LiquidGlassButton(
                                onClick = onResetToDefault,
                                hazeState = hazeState,
                                shape = RoundedCornerShape(12.dp),
                                tintColor = colors.surfaceContainerHighest.copy(alpha = 0.45f),
                                modifier = Modifier.height(42.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp)
                            ) {
                                Text(
                                    text = "Default",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = colors.onSurface
                                )
                            }
                        }
                        LiquidGlassButton(
                            onClick = onDismiss,
                            hazeState = hazeState,
                            shape = RoundedCornerShape(12.dp),
                            tintColor = colors.surfaceContainerHighest.copy(alpha = 0.45f),
                            modifier = Modifier
                                .weight(1f)
                                .height(42.dp)
                        ) {
                            Text(
                                text = "Cancel",
                                style = MaterialTheme.typography.labelLarge,
                                color = colors.onSurface
                            )
                        }
                        LiquidGlassButton(
                            onClick = {
                                val resolved = ColorPickerMath.resolveConfirmCustomColor(
                                    hasCustomTextColor = hasCustomTextColor,
                                    initialColorArgb = initialColorArgb,
                                    chosenArgb = currentArgb
                                )
                                if (resolved == null) {
                                    onResetToDefault()
                                } else {
                                    onConfirm(resolved)
                                }
                            },
                            hazeState = hazeState,
                            shape = RoundedCornerShape(12.dp),
                            tintColor = colors.primary.copy(alpha = 0.25f),
                            modifier = Modifier
                                .weight(1f)
                                .height(42.dp)
                                .border(1.dp, colors.primary.copy(alpha = 0.55f), RoundedCornerShape(12.dp))
                        ) {
                            Text(
                                text = "OK",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = colors.primary
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HueSaturationSpectrumSquare(
    hue: Float,
    saturation: Float,
    onChange: (Float, Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val currentOnChange by rememberUpdatedState(onChange)
    val hueStops = remember {
        listOf(
            Color(0xFFFF0000),
            Color(0xFFFFFF00),
            Color(0xFF00FF00),
            Color(0xFF00FFFF),
            Color(0xFF0000FF),
            Color(0xFFFF00FF),
            Color(0xFFFF0000)
        )
    }

    Canvas(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .border(0.9.dp, Color.White.copy(alpha = 0.28f), RoundedCornerShape(14.dp))
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    val w = size.width.toFloat().coerceAtLeast(1f)
                    val h = size.height.toFloat().coerceAtLeast(1f)
                    val nextH = ((offset.x / w).coerceIn(0f, 1f)) * 360f
                    val nextS = 1f - (offset.y / h).coerceIn(0f, 1f)
                    currentOnChange(nextH, nextS)
                }
            }
            .pointerInput(Unit) {
                detectDragGestures { change, _ ->
                    change.consume()
                    val w = size.width.toFloat().coerceAtLeast(1f)
                    val h = size.height.toFloat().coerceAtLeast(1f)
                    val nextH = ((change.position.x / w).coerceIn(0f, 1f)) * 360f
                    val nextS = 1f - (change.position.y / h).coerceIn(0f, 1f)
                    currentOnChange(nextH, nextS)
                }
            }
    ) {
        drawRoundRect(
            brush = Brush.horizontalGradient(hueStops),
            cornerRadius = CornerRadius(14.dp.toPx())
        )
        drawRoundRect(
            brush = Brush.verticalGradient(listOf(Color.Transparent, Color.White)),
            cornerRadius = CornerRadius(14.dp.toPx())
        )
        val cx = ((hue / 360f).coerceIn(0f, 1f)) * size.width
        val cy = (1f - saturation.coerceIn(0f, 1f)) * size.height
        val radius = 7.dp.toPx()
        drawCircle(
            color = Color.Black.copy(alpha = 0.65f),
            radius = radius + 1.5.dp.toPx(),
            center = Offset(cx, cy),
            style = Stroke(width = 2.dp.toPx())
        )
        drawCircle(
            color = Color.White,
            radius = radius,
            center = Offset(cx, cy),
            style = Stroke(width = 2.dp.toPx())
        )
    }
}

@Composable
private fun BrightnessValueSlider(
    hue: Float,
    saturation: Float,
    brightness: Float,
    onChange: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val currentOnChange by rememberUpdatedState(onChange)
    val topRgb = ColorPickerMath.hsvToRgb(hue, saturation, 1f)
    val topColor = Color(ColorPickerMath.rgbToArgb(topRgb.first, topRgb.second, topRgb.third))

    Canvas(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .border(0.9.dp, Color.White.copy(alpha = 0.28f), RoundedCornerShape(12.dp))
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    val h = size.height.toFloat().coerceAtLeast(1f)
                    val nextV = 1f - (offset.y / h).coerceIn(0f, 1f)
                    currentOnChange(nextV)
                }
            }
            .pointerInput(Unit) {
                detectDragGestures { change, _ ->
                    change.consume()
                    val h = size.height.toFloat().coerceAtLeast(1f)
                    val nextV = 1f - (change.position.y / h).coerceIn(0f, 1f)
                    currentOnChange(nextV)
                }
            }
    ) {
        drawRoundRect(
            brush = Brush.verticalGradient(listOf(topColor, Color.Black)),
            cornerRadius = CornerRadius(12.dp.toPx())
        )
        val y = (1f - brightness.coerceIn(0f, 1f)) * size.height
        val cx = size.width / 2f
        val r = 7.dp.toPx()
        drawCircle(
            color = Color.Black.copy(alpha = 0.55f),
            radius = r + 1.dp.toPx(),
            center = Offset(cx, y)
        )
        drawCircle(
            color = Color.White,
            radius = r,
            center = Offset(cx, y)
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ColorSwatchDot(
    argb: Int,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null
) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .size(28.dp)
            .clip(CircleShape)
            .background(Color(argb))
            .border(
                width = if (selected) 2.2.dp else 0.8.dp,
                color = if (selected) colors.primary else colors.outlineVariant.copy(alpha = 0.55f),
                shape = CircleShape
            )
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            )
    )
}

@Composable
private fun EmptyCustomSwatchSlot(borderColor: Color) {
    Canvas(modifier = Modifier.size(28.dp)) {
        val stroke = Stroke(
            width = 1.2.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()), 0f)
        )
        drawCircle(
            color = borderColor,
            style = stroke
        )
    }
}
