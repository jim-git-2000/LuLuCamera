package com.lulucamera.app.camera

/** 统计实际交付的分析画面频率，不将屏幕重绘次数当作相机帧率。仅在主线程调用。 */
class FrameRateMeter {
    private var startedAt: Long? = null
    private var intervals = 0
    private var fps = 0

    fun record(nowMs: Long): Int {
        val start = startedAt
        if (start == null || nowMs < start || nowMs - start > 3000) {
            reset()
            startedAt = nowMs
            return 0
        }
        intervals++
        val elapsed = nowMs - start
        if (elapsed >= 1000) {
            fps = (intervals * 1000L / elapsed).toInt()
            startedAt = nowMs
            intervals = 0
        }
        return fps
    }

    fun reset() {
        startedAt = null
        intervals = 0
        fps = 0
    }
}
