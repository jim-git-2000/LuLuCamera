package com.lulucamera.app.character

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.lulucamera.app.model.CharacterId
import java.security.MessageDigest

/** 只有两张正式角色图都能解码才允许替换，不把占位图保存到用户相册。 */
object CharacterCatalog {
    @Volatile private var sprites = emptyMap<CharacterId, Bitmap>()
    @Volatile var version = "unavailable"
        private set

    @Synchronized
    fun load(context: Context) {
        if (sprites.isNotEmpty()) return
        val digest = MessageDigest.getInstance("SHA-256")
        val files = mapOf(CharacterId.LULU_A to "lulu_a.png", CharacterId.LULU_B to "lulu_b.png")
        val decoded = files.mapValues { (_, name) ->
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
            checkNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options))
                .also(::clearTransparentNoise)
        }
        version = "png-" + digest.digest().take(8).joinToString("") { "%02x".format(it.toInt() and 255) }
        sprites = decoded
    }

    // 透明留白中散落的 alpha=1 像素会在合成后把背景颜色改动一级。
    // 解码时分块清理一次，保留主体边缘的抗锯齿，不修改源文件。
    private fun clearTransparentNoise(bitmap: Bitmap) {
        val width = bitmap.width
        val rows = 64
        val pixels = IntArray(width * rows)
        for (y in 0 until bitmap.height step rows) {
            val height = minOf(rows, bitmap.height - y)
            bitmap.getPixels(pixels, 0, width, 0, y, width, height)
            var changed = false
            for (i in 0 until width * height) {
                if (pixels[i] ushr 24 == 1) {
                    pixels[i] = 0
                    changed = true
                }
            }
            if (changed) bitmap.setPixels(pixels, 0, width, 0, y, width, height)
        }
    }

    fun sprite(id: CharacterId): Bitmap? = sprites[id]
}
