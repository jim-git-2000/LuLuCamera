package com.lulucamera.app.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BackgroundFillTest {
    @Test fun reconstructsGradientAndLeavesOutsidePixelsAlone() {
        val colors = IntArray(81) { (it % 9) * 20 + (it / 9) * 4 }
        val mask = ByteArray(81)
        val center = 40
        mask[center] = BackgroundFill.TARGET
        colors[center] = 0xff0000
        val result = BackgroundFill.patch(colors, mask, 9, 9)
        assertEquals(0xff000060.toInt(), result[center])
        assertEquals(0, result[0])
        assertEquals(0xff0000, colors[center])
    }

    @Test fun bystanderNeverProvidesFillColorAndIsNotPainted() {
        val colors = IntArray(81) { 0x123456 }
        val mask = ByteArray(81)
        mask[40] = BackgroundFill.TARGET
        mask[41] = BackgroundFill.PROTECTED
        colors[41] = 0xff0000
        val result = BackgroundFill.patch(colors, mask, 9, 9)
        assertEquals(0, result[41])
        assertEquals(0xff123456.toInt(), result[40])
    }

    @Test fun noUsableBackgroundLeavesPatchTransparent() {
        val result = BackgroundFill.patch(IntArray(20), ByteArray(20) { BackgroundFill.TARGET }, 4, 5)
        assertTrue(result.all { it == 0 })
    }
}
