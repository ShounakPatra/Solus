package com.shounak.localmeshai.ui.components

import com.shounak.localmeshai.ui.screens.SettingsSearchIndex
import com.shounak.localmeshai.ui.screens.SettingsSubMenu
import com.shounak.localmeshai.utils.AppSettings
import com.shounak.localmeshai.utils.AppSettingsData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EditColorsPickerTest {

    @Test
    fun `hsvToRgb and rgbToHsv round trip primary and arbitrary colors cleanly`() {
        val samples = listOf(
            Triple(0, 0, 0),
            Triple(255, 255, 255),
            Triple(255, 0, 0),
            Triple(0, 255, 0),
            Triple(0, 0, 255),
            Triple(56, 189, 248),
            Triple(245, 158, 11),
            Triple(168, 85, 247)
        )
        for ((r, g, b) in samples) {
            val (h, s, v) = ColorPickerMath.rgbToHsv(r, g, b)
            val (rtR, rtG, rtB) = ColorPickerMath.hsvToRgb(h, s, v)
            assertTrue("R mismatch for ($r,$g,$b) -> ($rtR,$rtG,$rtB)", kotlin.math.abs(r - rtR) <= 1)
            assertTrue("G mismatch for ($r,$g,$b) -> ($rtR,$rtG,$rtB)", kotlin.math.abs(g - rtG) <= 1)
            assertTrue("B mismatch for ($r,$g,$b) -> ($rtR,$rtG,$rtB)", kotlin.math.abs(b - rtB) <= 1)
        }
    }

    @Test
    fun `parseHexColorRgb preserves white and black and rejects malformed inputs`() {
        val whiteArgb = AppSettings.parseHexColorRgb("#FFFFFF")
        assertEquals(0xFFFFFFFF.toInt(), whiteArgb)
        assertEquals("#FFFFFF", AppSettings.formatHexColorRgb(whiteArgb!!))

        val blackArgb = AppSettings.parseHexColorRgb("000000")
        assertEquals(0xFF000000.toInt(), blackArgb)
        assertEquals("#000000", AppSettings.formatHexColorRgb(blackArgb!!))

        val cyanArgb = AppSettings.parseHexColorRgb(" #38bdf8 ")
        assertEquals("#38BDF8", AppSettings.formatHexColorRgb(cyanArgb!!))

        assertNull(AppSettings.parseHexColorRgb("#FFF"))
        assertNull(AppSettings.parseHexColorRgb("#GGGGGG"))
        assertNull(AppSettings.parseHexColorRgb(""))
    }

    @Test
    fun `custom color swatches encode decode deduplicates and defaults customTextColorArgb to null`() {
        val defaults = AppSettingsData()
        assertNull(defaults.customTextColorArgb)
        assertTrue(defaults.customColorSwatches.isEmpty())

        val raw = listOf(0x38BDF8, 0xFF38BDF8.toInt(), 0xFFFF7B86.toInt(), 0x000000)
        val encoded = AppSettings.encodeColorSwatches(raw)
        assertEquals("#38BDF8,#FF7B86,#000000", encoded)

        val decoded = AppSettings.decodeColorSwatches(encoded)
        assertEquals(listOf(0xFF38BDF8.toInt(), 0xFFFF7B86.toInt(), 0xFF000000.toInt()), decoded)
    }

    @Test
    fun `app text color option is searchable in Appearance settings`() {
        val results = SettingsSearchIndex.search("text color rgb hex")
        assertTrue(results.any { it.id == "app_custom_text_color" && it.targetSubMenu == SettingsSubMenu.APPEARANCE })
    }

    @Test
    fun `resolveConfirmCustomColor keeps default null when OK pressed unchanged from default`() {
        val defaultOnSurface = 0xFFE2E8F0.toInt()
        // Default active, OK pressed without picking a new color -> stays null (Default)
        assertNull(
            ColorPickerMath.resolveConfirmCustomColor(
                hasCustomTextColor = false,
                initialColorArgb = defaultOnSurface,
                chosenArgb = defaultOnSurface
            )
        )
        // Default active, user picks a new color -> applies chosen color
        val pickedCyan = 0xFF38BDF8.toInt()
        assertEquals(
            pickedCyan,
            ColorPickerMath.resolveConfirmCustomColor(
                hasCustomTextColor = false,
                initialColorArgb = defaultOnSurface,
                chosenArgb = pickedCyan
            )
        )
        // Custom active, OK pressed unchanged -> preserves custom color
        assertEquals(
            defaultOnSurface,
            ColorPickerMath.resolveConfirmCustomColor(
                hasCustomTextColor = true,
                initialColorArgb = defaultOnSurface,
                chosenArgb = defaultOnSurface
            )
        )
    }
}
