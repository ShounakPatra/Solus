package com.shounak.localmeshai.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DialogBlurControllerTest {

    @Test
    fun `acquire and release tracks nested dialogs idempotently`() {
        val controller = DialogBlurController()
        assertFalse(controller.isBlurred.value)
        assertEquals(0, controller.activeDialogCount)

        val outerToken = Any()
        val innerToken = Any()

        controller.acquire(outerToken)
        controller.acquire(outerToken) // idempotent duplicate acquire
        assertTrue(controller.isBlurred.value)
        assertEquals(1, controller.activeDialogCount)

        controller.acquire(innerToken)
        assertTrue(controller.isBlurred.value)
        assertEquals(2, controller.activeDialogCount)

        controller.release(innerToken)
        assertTrue(controller.isBlurred.value)
        assertEquals(1, controller.activeDialogCount)

        controller.release(outerToken)
        controller.release(outerToken) // extra release stays non-negative
        assertFalse(controller.isBlurred.value)
        assertEquals(0, controller.activeDialogCount)
    }
}
