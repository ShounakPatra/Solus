package com.shounak.localmeshai.ui.components

import android.os.Build
import com.shounak.localmeshai.ui.screens.SettingsSearchIndex
import com.shounak.localmeshai.ui.screens.SettingsSubMenu
import com.shounak.localmeshai.utils.AppSettings
import com.shounak.localmeshai.utils.AppSettingsData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatBackgroundMediaTest {

    @Test
    fun `detectMediaFormat recognizes GIF87a GIF89a PNG JPEG WebP BMP and rejects text`() {
        assertEquals(
            ChatBackgroundStorage.MediaFormat.GIF,
            ChatBackgroundStorage.detectMediaFormat("GIF89a\u0001\u0000\u0001\u0000".toByteArray(Charsets.US_ASCII))
        )
        assertEquals(
            ChatBackgroundStorage.MediaFormat.GIF,
            ChatBackgroundStorage.detectMediaFormat("GIF87a\u0010\u0000\u0010\u0000".toByteArray(Charsets.US_ASCII))
        )
        assertEquals(
            ChatBackgroundStorage.MediaFormat.WEBP,
            ChatBackgroundStorage.detectMediaFormat("RIFF\u0020\u0000\u0000\u0000WEBP".toByteArray(Charsets.US_ASCII))
        )
        assertEquals(
            ChatBackgroundStorage.MediaFormat.PNG,
            ChatBackgroundStorage.detectMediaFormat(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
        )
        assertEquals(
            ChatBackgroundStorage.MediaFormat.JPEG,
            ChatBackgroundStorage.detectMediaFormat(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()))
        )
        assertEquals(
            ChatBackgroundStorage.MediaFormat.BMP,
            ChatBackgroundStorage.detectMediaFormat(byteArrayOf('B'.code.toByte(), 'M'.code.toByte(), 0x00, 0x00))
        )
        assertNull(
            ChatBackgroundStorage.detectMediaFormat("<!DOCTYPE html><html>not an image".toByteArray(Charsets.UTF_8))
        )
    }

    @Test
    fun `computeTargetDecodeSize caps low-RAM devices at 960px and preserves small images`() {
        // 4 GiB RAM (e.g. Galaxy A17) caps large 4K background to max 960px dimension
        val lowRamScaled = ChatBackgroundStorage.computeTargetDecodeSize(
            srcWidth = 3840,
            srcHeight = 2160,
            totalRamGiB = 4.0
        )
        assertEquals(960 to 540, lowRamScaled)

        // 12 GiB RAM caps large media at 1280px
        val highRamScaled = ChatBackgroundStorage.computeTargetDecodeSize(
            srcWidth = 2560,
            srcHeight = 1440,
            totalRamGiB = 12.0
        )
        assertEquals(1280 to 720, highRamScaled)

        // Compact GIF (480x360) is never upscaled
        val smallAsset = ChatBackgroundStorage.computeTargetDecodeSize(
            srcWidth = 480,
            srcHeight = 360,
            totalRamGiB = 4.0
        )
        assertEquals(480 to 360, smallAsset)
    }

    @Test
    fun `settings normalization clamps dim blur and mode cleanly`() {
        val defaults = AppSettingsData()
        assertEquals(AppSettings.CHAT_BG_AURORA, defaults.chatBackgroundMode)
        assertEquals("", defaults.chatBackgroundPath)
        assertEquals(0.45f, defaults.chatBackgroundDim, 0.0001f)
        assertEquals(0f, defaults.chatBackgroundBlurDp, 0.0001f)
        assertFalse(defaults.pauseBackgroundWhenTypingOrBusy)

        assertEquals(AppSettings.CHAT_BG_GIF, AppSettings.normalizeChatBackgroundMode(" gif "))
        assertEquals(AppSettings.CHAT_BG_IMAGE, AppSettings.normalizeChatBackgroundMode("IMAGE"))
        assertEquals(AppSettings.CHAT_BG_AURORA, AppSettings.normalizeChatBackgroundMode("invalid"))

        assertEquals(0.85f, AppSettings.normalizeChatBackgroundDim(1.5f), 0.0001f)
        assertEquals(0f, AppSettings.normalizeChatBackgroundDim(-0.2f), 0.0001f)
        assertEquals(0.45f, AppSettings.normalizeChatBackgroundDim(Float.NaN), 0.0001f)

        assertEquals(24f, AppSettings.normalizeChatBackgroundBlurDp(48f), 0.0001f)
        assertEquals(0f, AppSettings.normalizeChatBackgroundBlurDp(-4f), 0.0001f)

        // Android 11 (API 30) softens contrast when blur > 0 since RenderEffect requires API 31+
        assertTrue(ChatBackgroundStorage.effectiveScrimAlpha(0.45f, 12f, Build.VERSION_CODES.R) > 0.45f)
        assertEquals(0.45f, ChatBackgroundStorage.effectiveScrimAlpha(0.45f, 12f, Build.VERSION_CODES.S), 0.0001f)
    }

    @Test
    fun `chat background settings are searchable under Appearance`() {
        val gifResults = SettingsSearchIndex.search("gif background")
        assertTrue(gifResults.isNotEmpty())
        assertTrue(gifResults.any { it.targetSubMenu == SettingsSubMenu.APPEARANCE })

        val pauseResults = SettingsSearchIndex.search("pause typing battery saver")
        assertTrue(pauseResults.any { it.id == "app_chat_background_pause" })
    }
}
