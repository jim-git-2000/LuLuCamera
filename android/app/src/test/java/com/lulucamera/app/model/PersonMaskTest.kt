package com.lulucamera.app.model

import org.junit.Assert.*
import org.junit.Test

class PersonMaskTest {
    @Test fun boundsIgnoreNoiseAndIncludeLastRow() {
        val pixels = ByteArray(128 * 10)
        pixels[0] = 127
        pixels[1] = 255.toByte()
        for (y in 2..9) for (x in 32..95) pixels[y * 128 + x] = 128.toByte()
        assertEquals(RectN(.25f, .2f, .75f, 1f), PersonMask(128, 10, pixels).visibleBounds())
        assertNull(PersonMask(4, 4, ByteArray(16)).visibleBounds())
    }

    @Test fun thresholdAndImageEdges() {
        val mask = PersonMask(2, 2, byteArrayOf(0, 127, 128.toByte(), 255.toByte()))
        assertFalse(mask.contains(PointN(.25f, .25f)))
        assertFalse(mask.contains(PointN(.75f, .25f)))
        assertTrue(mask.contains(PointN(.25f, .75f)))
        assertTrue(mask.contains(PointN(1f, 1f)))
        assertFalse(mask.contains(PointN(-.1f, .5f)))
        assertFalse(mask.contains(PointN(Float.NaN, .5f)))
    }
}
