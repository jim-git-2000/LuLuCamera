package com.lulucamera.app.camera

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import com.lulucamera.app.character.CharacterCatalog
import com.lulucamera.app.model.PointN
import kotlin.math.roundToInt

object SnapshotCompositor {
    /** 分析线程准备小尺寸补色纹理。预览与相册导出复用同一帧的绘制参数。 */
    internal class Scene(
        val source: Bitmap,
        private val actors: List<TrackedCharacter>,
        private val patch: Bitmap? = null,
        private val protection: Bitmap? = null,
    ) {
        private val rect = RectF(0f, 0f, source.width.toFloat(), source.height.toFloat())

        fun draw(canvas: Canvas) {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            canvas.drawBitmap(source, null, rect, paint)
            if (patch == null) return
            // 只有旁人保护需要离屏图层。不能在宿主画布上直接清除取景画面。
            val layer = if (protection != null) canvas.saveLayer(rect, null) else null
            canvas.drawBitmap(patch, null, rect, paint)
            for (person in actors) {
                CharacterCatalog.rig(person.track.selectedCharacter).draw(canvas, paint,
                    requireNotNull(person.pose), source.width, source.height)
            }
            if (layer != null) {
                paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
                paint.isFilterBitmap = false
                canvas.drawBitmap(requireNotNull(protection), null, rect, paint)
                canvas.restoreToCount(layer)
            }
        }

        fun render(): Bitmap {
            if (patch == null) return source
            val result = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
            draw(Canvas(result))
            return result
        }
    }

    // 同一条后台处理队列顺序复用。生成的纹理会复制像素，后续帧不会改到旧画面。
    internal class Buffers {
        private var sourcePixels = IntArray(0)
        private var result = IntArray(0)
        fun texture(source: Bitmap, labels: ByteArray, patch: IntArray, mw: Int, mh: Int): Bitmap {
            val ratio = minOf(1f, 1440f / maxOf(source.width, source.height))
            val w = (source.width * ratio).roundToInt().coerceAtLeast(mw)
            val h = (source.height * ratio).roundToInt().coerceAtLeast(mh)
            if (sourcePixels.size < w * h) {
                sourcePixels = IntArray(w * h)
                result = IntArray(w * h)
            }
            val image = Bitmap.createScaledBitmap(source, w, h, true)
            image.getPixels(sourcePixels, 0, w, 0, 0, w, h)
            if (image !== source) image.recycle()
            BackgroundTexture.restore(sourcePixels, result, w, h, labels, patch, mw, mh)
            return Bitmap.createBitmap(result, w, h, Bitmap.Config.ARGB_8888)
        }
    }

    internal fun prepare(source: Bitmap, tracks: List<TrackedCharacter>, buffers: Buffers): Scene {
        val actors = tracks.filter { it.isReplaced }.sortedBy { it.pose?.bottom }
        if (actors.isEmpty()) return Scene(source, actors)
        val w = source.width
        val h = source.height
        val scale = minOf(1f, 256f / maxOf(w, h))
        val mw = (w * scale).roundToInt().coerceAtLeast(1)
        val mh = (h * scale).roundToInt().coerceAtLeast(1)
        val labels = ByteArray(mw * mh)
        val current = tracks.filter { it.track.missedFrames == 0 }
        var hasBystanders = false
        for (person in current) {
            val observation = person.track.observation
            val mask = observation.mask
            val target = person.isReplaced
            if (target && mask == null) continue
            for (y in 0 until mh) {
                val py = (y + .5f) / mh
                for (x in 0 until mw) {
                    val i = y * mw + x
                    if (labels[i] == BackgroundFill.PROTECTED) continue
                    val px = (x + .5f) / mw
                    val hit = mask?.let {
                        it.valueAt((px * it.width).toInt(), (py * it.height).toInt()) >= 96
                    } ?: observation.bounds.contains(PointN(px, py))
                    if (!hit) continue
                    if (!target || labels[i] == BackgroundFill.TARGET) {
                        hasBystanders = true
                        labels[i] = BackgroundFill.PROTECTED
                    } else {
                        labels[i] = BackgroundFill.TARGET
                    }
                }
            }
        }

        val grid = Bitmap.createScaledBitmap(source, mw, mh, true)
        val pixels = IntArray(mw * mh)
        grid.getPixels(pixels, 0, mw, 0, 0, mw, mh)
        if (grid !== source) grid.recycle()
        val patch = buffers.texture(source, labels, BackgroundFill.patch(pixels, labels, mw, mh), mw, mh)
        val protection = if (hasBystanders) {
            for (i in pixels.indices) pixels[i] = if (labels[i] == BackgroundFill.PROTECTED) Color.BLACK else 0
            Bitmap.createBitmap(pixels, mw, mh, Bitmap.Config.ARGB_8888)
        } else null
        return Scene(source, actors, patch, protection)
    }

    fun createInstanceMask(width: Int, height: Int, tracks: List<TrackedCharacter>): Bitmap {
        val current = tracks.filter { it.track.missedFrames == 0 }
        val pixels = IntArray(width * height)
        for (person in current) {
            val observation = person.track.observation
            val mask = observation.mask ?: continue
            val label = observation.sourceIndex + 1
            val color = Color.rgb(label, label, label)
            for (y in 0 until height) {
                val row = ((y + .5f) * mask.height / height).toInt()
                for (x in 0 until width) {
                    if (mask.valueAt(((x + .5f) * mask.width / width).toInt(), row) < 128) continue
                    val i = y * width + x
                    pixels[i] = if (pixels[i] == 0) color else Color.WHITE
                }
            }
        }
        for (i in pixels.indices) if (pixels[i] == 0) pixels[i] = Color.BLACK
        return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
    }

    fun createEditMask(width: Int, height: Int, tracks: List<TrackedCharacter>): Bitmap {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.BLACK)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        tracks.filter { it.isReplaced }.forEach { tracked ->
            val bounds = tracked.track.observation.bounds
            val padX = bounds.width * 0.14f
            val padY = bounds.height * 0.10f
            canvas.drawRoundRect(
                RectF(
                    ((bounds.left - padX).coerceAtLeast(0f) * width),
                    ((bounds.top - padY).coerceAtLeast(0f) * height),
                    ((bounds.right + padX).coerceAtMost(1f) * width),
                    ((bounds.bottom + padY).coerceAtMost(1f) * height),
                ),
                width * 0.025f,
                width * 0.025f,
                paint,
            )
        }
        return bitmap
    }
}
