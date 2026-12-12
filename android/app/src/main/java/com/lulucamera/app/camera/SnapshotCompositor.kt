package com.lulucamera.app.camera

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import com.lulucamera.app.character.CharacterCatalog
import com.lulucamera.app.model.Joint
import com.lulucamera.app.model.PointN
import kotlin.math.roundToInt

object SnapshotCompositor {
    /** 只在后台合成一次。快门保存已经显示的这张图，选择框由 UI 独立绘制。 */
    fun render(source: Bitmap, tracks: List<TrackedCharacter>): Bitmap {
        val actors = tracks.filter { it.isReplaced }
        if (actors.isEmpty()) return source
        val w = source.width
        val h = source.height
        val scale = minOf(1f, 224f / maxOf(w, h))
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

        val layer = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(layer)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val rect = RectF(0f, 0f, w.toFloat(), h.toFloat())
        val grid = Bitmap.createScaledBitmap(source, mw, mh, true)
        val pixels = IntArray(mw * mh)
        grid.getPixels(pixels, 0, mw, 0, 0, mw, mh)
        if (grid !== source) grid.recycle()
        val patch = BackgroundFill.patch(pixels, labels, mw, mh)
        drawGrid(canvas, patch, mw, mh, rect, paint)
        actors.sortedBy { it.track.observation.bounds.bottom }.forEach { person ->
            val pose = requireNotNull(person.pose)
            val sprite = checkNotNull(CharacterCatalog.sprite(person.track.selectedCharacter))
            val height = pose.scale * h
            val width = height * sprite.width / sprite.height
            val x = pose.anchor.x * w
            val y = pose.anchor.y * h
            canvas.save()
            canvas.rotate(pose.bodyTiltDegrees, x, y)
            // 只在全身入镜时绘制脚底的柔和接触阴影，避免半身自拍出现悬浮阴影。
            val joints = person.track.observation.pose
            if (y + height / 2 < h && joints.reliablePoint(Joint.LEFT_ANKLE) != null &&
                joints.reliablePoint(Joint.RIGHT_ANKLE) != null) {
                canvas.save()
                canvas.translate(x, y + height * .496f)
                canvas.scale(width * .44f, height * .028f)
                paint.shader = RadialGradient(0f, 0f, 1f, 0x61000000, Color.TRANSPARENT, Shader.TileMode.CLAMP)
                canvas.drawCircle(0f, 0f, 1f, paint)
                paint.shader = null
                canvas.restore()
            }
            canvas.drawBitmap(sprite, null, RectF(x - width / 2, y - height / 2,
                x + width / 2, y + height / 2), paint)
            canvas.restore()
        }
        if (hasBystanders) {
            for (i in pixels.indices) pixels[i] = if (labels[i] == BackgroundFill.PROTECTED) Color.BLACK else 0
            paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
            paint.isFilterBitmap = false
            drawGrid(canvas, pixels, mw, mh, rect, paint)
        }
        paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OVER)
        canvas.drawBitmap(source, null, rect, paint)
        return layer
    }

    private fun drawGrid(canvas: Canvas, pixels: IntArray, w: Int, h: Int, rect: RectF, paint: Paint) {
        val bitmap = Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
        try { canvas.drawBitmap(bitmap, null, rect, paint) } finally { bitmap.recycle() }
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
