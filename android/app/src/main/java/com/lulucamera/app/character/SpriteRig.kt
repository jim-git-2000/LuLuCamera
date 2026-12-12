package com.lulucamera.app.character

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import com.lulucamera.app.model.CharacterId
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * 两张原画的关节和裁切线使用各自 PNG 的像素坐标。加载时切出紧凑纹理，
 * 预览复用位图，屈肘时仅弯曲手臂网格。躯干与肢体在关节处有少量重叠。
 */
internal class SpriteRig(id: CharacterId, sprite: Bitmap) {
    private val bonnet = id == CharacterId.LULU_B
    private val bounds = if (bonnet) RectF(131f, 15f, 943f, 1441f) else RectF(142f, 32f, 917f, 1401f)
    private val neck = if (bonnet) 803f else 772f
    private val shoulder = if (bonnet) 855f else 817f
    private val foot = if (bonnet) 1270f else 1240f
    private val center = bounds.centerX()

    private class Part(val bitmap: Bitmap, val rect: RectF) {
        fun draw(canvas: Canvas, paint: Paint) = canvas.drawBitmap(bitmap, null, rect, paint)

        // 沿肘部圆弧布置截面，保持短臂厚度。上臂固定，腕部沿弧线末端的切线延伸。
        fun drawBent(canvas: Canvas, paint: Paint, pivotX: Float, elbowY: Float, degrees: Float) {
            if (abs(degrees) < 1f) {
                draw(canvas, paint)
                return
            }
            val radians = Math.toRadians(degrees.toDouble()).toFloat()
            val length = 156f
            val radius = length / radians
            val start = elbowY - length / 2f
            val rows = 20
            val cols = 4
            val vertices = FloatArray((cols + 1) * (rows + 1) * 2)
            var index = 0
            for (i in 0..rows) {
                val y = rect.top + rect.height() * i / rows
                val t = ((y - start) / length).coerceIn(0f, 1f)
                val tail = y - start - length * t
                val c = cos(t * radians)
                val s = sin(t * radians)
                for (j in 0..cols) {
                    val offset = rect.left + rect.width() * j / cols - pivotX
                    vertices[index++] = pivotX + (radius + offset) * c - radius - tail * s
                    vertices[index++] = start + (radius + offset) * s + tail * c
                }
            }
            canvas.drawBitmapMesh(bitmap, cols, rows, vertices, 0, null, 0, paint)
        }
    }

    private fun part(sprite: Bitmap, area: RectF, contour: Path.() -> Unit): Part {
        val bitmap = Bitmap.createBitmap(area.width().toInt(), area.height().toInt(), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.translate(-area.left, -area.top)
        val edge = Path().apply(contour).apply { close() }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawPath(edge, paint)
        paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
        canvas.drawBitmap(sprite, null, bounds, paint)
        return Part(bitmap, area)
    }

    private val head = part(sprite, RectF(bounds.left, bounds.top, bounds.right, neck + 32f)) {
        moveTo(bounds.left, bounds.top)
        lineTo(bounds.right, bounds.top)
        if (bonnet) {
            lineTo(bounds.right, 753f)
            lineTo(751f, 777f)
            quadTo(540f, 852f, 300f, 779f)
            lineTo(bounds.left, 755f)
        } else {
            lineTo(bounds.right, 711f)
            lineTo(781f, 738f)
            quadTo(540f, 837f, 282f, 738f)
            lineTo(bounds.left, 704f)
        }
    }
    private val torso = part(sprite, RectF(192f, neck - 52f, 860f, foot + 43f)) {
        if (bonnet) {
            moveTo(292f, 789f)
            cubicTo(342f, 767f, 691f, 767f, 745f, 787f)
            cubicTo(712f, 842f, 728f, 917f, 765f, 1004f)
            lineTo(784f, 1069f)
            lineTo(829f, 1102f)
            lineTo(849f, 1194f)
            lineTo(817f, 1240f)
            quadTo(718f, 1301f, 516f, 1295f)
            quadTo(314f, 1290f, 235f, 1248f)
            lineTo(203f, 1122f)
            lineTo(239f, 1084f)
            quadTo(286f, 1065f, 293f, 984f)
            cubicTo(327f, 915f, 346f, 825f, 292f, 789f)
        } else {
            moveTo(290f, 751f)
            cubicTo(318f, 720f, 749f, 720f, 779f, 751f)
            cubicTo(754f, 819f, 785f, 899f, 810f, 1009f)
            lineTo(827f, 1022f)
            lineTo(852f, 1070f)
            lineTo(837f, 1225f)
            lineTo(793f, 1261f)
            quadTo(650f, 1282f, 520f, 1266f)
            quadTo(345f, 1279f, 249f, 1258f)
            lineTo(213f, 1196f)
            lineTo(222f, 1010f)
            quadTo(230f, 988f, 246f, 984f)
            cubicTo(280f, 890f, 312f, 790f, 290f, 751f)
        }
    }
    // A 左手被小鸟包局部遮住，复用镜像的完整右臂。B 保留两侧不同的袖边。
    private val rightArm = part(sprite, RectF(688f, neck - 40f, bounds.right, 1100f)) {
        if (bonnet) {
            moveTo(749f, 777f)
            lineTo(936f, 771f)
            lineTo(936f, 1094f)
            lineTo(815f, 1094f)
            quadTo(767f, 1066f, 755f, 990f)
            cubicTo(736f, 947f, 686f, 817f, 749f, 777f)
        } else {
            moveTo(782f, 740f)
            lineTo(917f, 775f)
            lineTo(917f, 1040f)
            lineTo(846f, 1037f)
            quadTo(816f, 1018f, 804f, 990f)
            cubicTo(792f, 918f, 726f, 798f, 782f, 740f)
        }
    }
    private val leftArm = if (!bonnet) rightArm else part(sprite, RectF(131f, 768f, 372f, 1094f)) {
        moveTo(302f, 778f)
        lineTo(131f, 779f)
        lineTo(131f, 1093f)
        lineTo(227f, 1093f)
        quadTo(274f, 1081f, 300f, 990f)
        cubicTo(337f, 928f, 380f, 813f, 302f, 778f)
    }
    private val leftLeg = leg(sprite, true)
    private val rightLeg = leg(sprite, false)
    private fun leg(sprite: Bitmap, left: Boolean): Part {
        val seam = if (bonnet) 519f else 530f
        val area = RectF(if (left) 247f else seam, foot, if (left) seam else 810f, bounds.bottom)
        return part(sprite, area) { addRect(area, Path.Direction.CW) }
    }

    fun draw(canvas: Canvas, paint: Paint, pose: CharacterPose, w: Int, h: Int) {
        val height = pose.scale * h
        val top = pose.top * h
        val naturalWidth = height * bounds.width() / bounds.height()
        val closeUp = ((.75f - pose.visibleFraction) / .20f).coerceIn(0f, 1f)
        // 竖屏自拍时给脸颊留出空间。缩短头部后由衣服补齐高度，脚仍在画外。
        val waving = (maxOf(abs(pose.left.armDegrees), abs(pose.right.armDegrees)) / 90f).coerceIn(0f, 1f)
        val width = min(naturalWidth * pose.widthFactor, w * (.98f + .25f * closeUp - .16f * waving))
        // 中间入镜时为头饰、脸颊和举起的手预留空间。靠边入镜时仍保留镜头的自然裁切。
        val x = if (pose.centerX in .32f..0.68f) {
            val margin = min(w * .5f, width * .516f)
            (pose.centerX * w).coerceIn(margin, w - margin)
        } else pose.centerX * w
        val sx = width / bounds.width()
        val sy = height / bounds.height()
        val headScale = min(sy, maxOf(sy * .72f, sx * 1.09f))
        val neckY = top + (neck - bounds.top) * headScale
        val bodyScale = (height - (neckY - top)) / (bounds.bottom - neck)
        val saved = canvas.save()
        if (pose.visibleFraction < 1f && pose.bottom < .995f) {
            canvas.clipRect(0f, 0f, w.toFloat(), pose.bottom * h)
        }
        if (pose.grounded) {
            canvas.save()
            canvas.translate(x, top + height * .996f)
            canvas.scale(width * .44f, height * .028f)
            paint.shader = RadialGradient(0f, 0f, 1f, 0x61000000, Color.TRANSPARENT, Shader.TileMode.CLAMP)
            canvas.drawCircle(0f, 0f, 1f, paint)
            paint.shader = null
            canvas.restore()
        }
        canvas.translate(x, neckY)
        canvas.rotate(pose.bodyTiltDegrees)
        canvas.save()
        canvas.scale(sx, bodyScale)
        canvas.translate(-center, -neck)
        drawLeg(canvas, paint, pose.left, leftLeg, if (bonnet) 395f else 380f)
        drawLeg(canvas, paint, pose.right, rightLeg, if (bonnet) 650f else 659f)
        drawArm(canvas, paint, pose.left, true)
        drawArm(canvas, paint, pose.right, false)
        torso.draw(canvas, paint)
        canvas.restore()

        // 歪头时沿着倾斜方向下沉，覆盖颈部接缝。
        canvas.translate(width * pose.headOffset, height * abs(pose.headTiltDegrees) * .0015f)
        canvas.scale(sx, headScale)
        canvas.translate(-center, -neck)
        canvas.rotate(pose.headTiltDegrees, center, neck - bounds.height() * .19f)
        head.draw(canvas, paint)
        canvas.restoreToCount(saved)
    }

    private fun drawArm(canvas: Canvas, paint: Paint, motion: SidePose, left: Boolean) {
        val pivot = if (bonnet) { if (left) 294f else 767f } else { if (left) 277f else 783f }
        val reach = (abs(motion.armDegrees) / 90f).coerceAtMost(1f)
        canvas.save()
        canvas.rotate(motion.armDegrees, pivot, shoulder)
        canvas.scale(1f, 1f + reach * .22f, pivot, shoulder)
        val mirroredArm = left && !bonnet
        if (mirroredArm) canvas.scale(-1f, 1f, 530f, shoulder)
        val part = if (left) leftArm else rightArm
        val elbowX = if (bonnet && left) 253f else 830f
        part.drawBent(canvas, paint, elbowX, shoulder + 86f,
            if (mirroredArm) -motion.elbowBend else motion.elbowBend)
        canvas.restore()
    }

    private fun drawLeg(canvas: Canvas, paint: Paint, motion: SidePose, part: Part, pivot: Float) {
        canvas.save()
        canvas.rotate(motion.legDegrees, pivot, foot)
        canvas.translate(0f, -motion.footLift * (bounds.bottom - foot))
        part.draw(canvas, paint)
        canvas.restore()
    }
}
