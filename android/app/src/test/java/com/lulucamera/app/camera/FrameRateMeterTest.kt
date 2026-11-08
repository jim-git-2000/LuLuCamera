package com.lulucamera.app.camera

import org.junit.Assert.assertEquals
import org.junit.Test

class FrameRateMeterTest {
    @Test
    fun `counts delivered frame intervals over elapsed time`() {
        val meter = FrameRateMeter()
        for (time in 0L..1000L step 50) meter.record(time)
        assertEquals(20, meter.record(1050))
    }

    @Test
    fun `pause and camera reset discard old measurements`() {
        val meter = FrameRateMeter()
        for (time in 0L..1000L step 50) meter.record(time)
        assertEquals(0, meter.record(5000))
        meter.reset()
        assertEquals(0, meter.record(6000))
    }
}
