package com.lulucamera.app.model

/** 复制到 JVM 的独立置信度掩码，生命周期不依赖 MediaPipe native buffer。 */
class PersonMask(val width: Int, val height: Int, private val confidence: ByteArray) {
    init { require(width > 0 && height > 0 && confidence.size == width * height) }
    fun valueAt(x: Int, y: Int): Int = confidence[y * width + x].toInt() and 255
    /** 过滤零星误分割点，用有效行的边缘估算包含头顶和鞋底的可见高度。 */
    fun visibleBounds(): RectN? {
        var left = width
        var right = -1
        var top = height
        var bottom = -1
        for (y in 0 until height) {
            var start = width
            var end = -1
            var count = 0
            for (x in 0 until width) {
                if (valueAt(x, y) < 128) continue
                if (count++ == 0) start = x
                end = x
            }
            if (count < maxOf(1, width / 64)) continue
            left = minOf(left, start)
            right = maxOf(right, end)
            top = minOf(top, y)
            bottom = y
        }
        if (bottom < top) return null
        return RectN(left.toFloat() / width, top.toFloat() / height,
            (right + 1f) / width, (bottom + 1f) / height)
    }

    fun contains(point: PointN): Boolean {
        if (point.x !in 0f..1f || point.y !in 0f..1f) return false
        return valueAt((point.x * width).toInt().coerceAtMost(width - 1),
            (point.y * height).toInt().coerceAtMost(height - 1)) >= 128
    }
}
