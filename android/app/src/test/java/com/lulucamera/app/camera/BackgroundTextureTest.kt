package com.lulucamera.app.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class BackgroundTextureTest {
    @Test fun carriesFineBackgroundPatternAcrossFormerSilhouetteAndPreservesSimilarEdges() {
        val w = 240
        val side = 60
        val grid = IntArray(side * side) { 0x818181 }
        val labels = ByteArray(grid.size) {
            if (it % side in 23..36 && it / side in 18..41) BackgroundFill.TARGET else 0
        }
        val source = IntArray(w * w) { if (it % 2 == 0) 0xff797979.toInt() else 0xff898989.toInt() }
        val patch = BackgroundFill.patch(grid, labels, side, side)
        val result = IntArray(w * w)
        BackgroundTexture.restore(source, result, w, w, labels, patch, side, side)
        val center = 120 * w + 120
        assertTrue(abs((result[center] and 255) - (result[center + 1] and 255)) >= 14)
        // 轮廓旁的格子原本有补色，纹理还原后无需覆盖这些背景像素。
        assertTrue(patch[30 * side + 22] != 0)
        assertEquals(0, result[120 * w + 90])
        assertEquals(0, result[0])
        // 一条深色发丝和两侧的半透明过渡像素必须一起清除。
        source[120 * w + 89] = 0xff212121.toInt()
        source[120 * w + 90] = 0xff777777.toInt()
        BackgroundTexture.restore(source, result, w, w, labels, patch, side, side)
        assertEquals(255, result[120 * w + 89] ushr 24)
        assertEquals(255, result[120 * w + 90] ushr 24)
    }

    @Test fun protectedTextureIsNeverCopiedAndUnevenTileSizesAreSafe() {
        val side = 72
        val w = 277
        val h = 263
        val grid = IntArray(side * side) { 0x789abc }
        val labels = ByteArray(grid.size)
        val source = IntArray(w * h) { 0xff789abc.toInt() }
        for (y in 0 until side) for (x in 0 until side) {
            if (x !in 24..45 && x !in 50..58) continue
            val index = y * side + x
            labels[index] = if (x > 45) BackgroundFill.PROTECTED else BackgroundFill.TARGET
            grid[index] = 0xff0000
            for (py in y * h / side until (y + 1) * h / side)
                for (px in x * w / side until (x + 1) * w / side)
                    source[py * w + px] = if (px % 2 == 0) 0xffff0000.toInt() else 0xff00ff00.toInt()
        }
        val out = IntArray(w * h)
        val patch = BackgroundFill.patch(grid, labels, side, side)
        BackgroundTexture.restore(source, out, w, h, labels, patch, side, side)
        assertTrue(out.all { it == 0 || it == 0xff789abc.toInt() })
        assertEquals(0xff789abc.toInt(), out[w / 2])
        assertEquals(0, out[w * 54 / side])
    }
}
