package com.lulucamera.app.character

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.lulucamera.app.model.CharacterId
import java.security.MessageDigest

/** 只有两张正式角色图都能解码才允许替换，不把占位图保存到用户相册。 */
object CharacterCatalog {
    private data class Art(val bitmap: Bitmap, val rig: SpriteRig)
    @Volatile private var sprites = emptyMap<CharacterId, Art>()
    @Volatile var version = "unavailable"
        private set

    @Synchronized
    fun load(context: Context) {
        if (sprites.isNotEmpty()) return
        val digest = MessageDigest.getInstance("SHA-256")
        val files = mapOf(CharacterId.LULU_A to "lulu_a.png", CharacterId.LULU_B to "lulu_b.png")
        val decoded = files.mapValues { (id, name) ->
            val bytes = context.assets.open("characters/$name").use { it.readBytes() }
            digest.update(bytes)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            require(bounds.outWidth > 0 && bounds.outHeight > 0) { "无法读取角色尺寸" }
            // Android 默认的 inSampleSize 可以为 0，计算前显式指定原始倍率。
            val options = BitmapFactory.Options().apply {
                inSampleSize = 1
                inMutable = true
            }
            while (maxOf(bounds.outWidth, bounds.outHeight) / options.inSampleSize > 1536) {
                options.inSampleSize *= 2
            }
            val bitmap = prepareSprite(checkNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)))
            Art(bitmap, SpriteRig(id, bitmap))
        }
        version = "png-" + digest.digest().take(8).joinToString("") { "%02x".format(it.toInt() and 255) }
        sprites = decoded
    }

    // 按可见轮廓计算高度，避免素材底部留白使脚底悬空。只在加载时处理，不修改源文件。
    private fun prepareSprite(bitmap: Bitmap): Bitmap {
        val width = bitmap.width
        var left = width
        var top = bitmap.height
        var right = -1
        var bottom = -1
        val rows = 64
        val pixels = IntArray(width * rows)
        for (y in 0 until bitmap.height step rows) {
            val height = minOf(rows, bitmap.height - y)
            bitmap.getPixels(pixels, 0, width, 0, y, width, height)
            var changed = false
            for (i in 0 until width * height) {
                val alpha = pixels[i] ushr 24
                if (alpha == 1) {
                    // 留白里散落的 alpha=1 像素会把背景颜色改动一级。
                    pixels[i] = 0
                    changed = true
                } else if (alpha >= 24) {
                    val px = i % width
                    val py = y + i / width
                    left = minOf(left, px)
                    top = minOf(top, py)
                    right = maxOf(right, px)
                    bottom = maxOf(bottom, py)
                }
            }
            if (changed) bitmap.setPixels(pixels, 0, width, 0, y, width, height)
        }
        require(right >= left && bottom >= top) { "角色图片缺少可见主体" }
        // 留少量抗锯齿边缘。
        left = maxOf(0, left - 3)
        top = maxOf(0, top - 3)
        val w = minOf(width, right + 4) - left
        val h = minOf(bitmap.height, bottom + 4) - top
        val trimmed = Bitmap.createBitmap(bitmap, left, top, w, h)
        if (trimmed !== bitmap) bitmap.recycle()
        return trimmed
    }

    fun sprite(id: CharacterId): Bitmap? = sprites[id]?.bitmap
    internal fun rig(id: CharacterId) = checkNotNull(sprites[id]).rig
}
