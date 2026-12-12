package com.lulucamera.app.camera

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorSpace
import android.graphics.HardwareRenderer
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.RenderNode
import android.hardware.HardwareBuffer
import android.media.ImageReader
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.lulucamera.app.character.CharacterCatalog
import com.lulucamera.app.character.PoseMapper
import com.lulucamera.app.model.CharacterId
import com.lulucamera.app.model.PersonObservation
import com.lulucamera.app.model.PersonTrack
import com.lulucamera.app.model.TrackState
import com.lulucamera.app.vision.PoseLandmarkerEngine
import java.io.File
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PortraitRenderTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private fun sample(name: String) = instrumentation.context.assets.open(name).use {
        requireNotNull(BitmapFactory.decodeStream(it))
    }

    private fun detect(source: Bitmap): PersonObservation {
        CharacterCatalog.load(context)
        return PoseLandmarkerEngine(context).use { engine ->
            val result = engine.detectFrame(source)
            requireNotNull(result.observations.maxByOrNull { it.bounds.area }) { "半身照片未能检出人物" }
        }
    }

    private fun frame(source: Bitmap, observation: PersonObservation, id: CharacterId): CameraFrame {
        val track = PersonTrack(1, TrackState.TRACKED, observation, id, 3, 0, 1)
        val visible = requireNotNull(observation.mask?.visibleBounds())
        val pose = requireNotNull(PoseMapper().map(1, observation.pose, visible, source.width.toFloat() / source.height))
        return CameraFrame(source, listOf(TrackedCharacter(track, pose)), 1)
    }

    @Test fun wavingPortraitUsesUpperBodyAndMirrorsPreviewAtCapture() {
        val source = sample("waving_adult.png")
        val detected = detect(source)
        val first = frame(source, detected, CharacterId.LULU_A)
        val second = frame(source, detected, CharacterId.LULU_B)
        export("wave-a", first.display)
        export("wave-b", second.display)
        val actor = first.tracks.single()
        val pose = requireNotNull(actor.pose)
        assertTrue("半身比例错误 $pose", pose.visibleFraction in 0.55f..0.84f)
        assertTrue("角色鞋子不该入镜 $pose", pose.top + pose.scale * .90f > 1f)
        assertFalse(pose.grounded)
        assertTrue("举手方向错误 $pose", pose.left.armDegrees > 50f && abs(pose.right.armDegrees) < 20f)
        assertTrue("手腕高于肘部时应弯起短臂 $pose", pose.left.elbowBend > 20f)
        assertTrue("没有跟随头部倾斜 $pose", abs(pose.headTiltDegrees) > 3f)
        val rest = CameraFrame(source, listOf(actor.copy(pose = pose.copy(left = pose.left.copy(armDegrees = 0f, elbowBend = 0f)))), 1)
        assertFalse("手臂没有参与绘制", first.display.sameAs(rest.display))
        assertFalse("A 和 B 应分别加载", first.display.sameAs(second.display))
        val cpu = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        first.drawPreview(Canvas(cpu), RectF(0f, 0f, source.width.toFloat(), source.height.toFloat()))
        assertTrue("相同画幅下预览与保存使用同一组绘制参数", first.display.sameAs(cpu))
        cpu.recycle()
        val snapshot = CaptureStore(context).create(second, true)
        try {
            assertTrue(source.sameAs(BitmapFactory.decodeFile(snapshot.originalPath)))
            assertTrue(second.display.sameAs(BitmapFactory.decodeFile(snapshot.instantPath)))
        } finally {
            File(snapshot.originalPath).parentFile!!.deleteRecursively()
        }
    }

    @Test fun waistAndCloseUpHaveDifferentFraming() {
        val adults = sample("two_adults.png")
        val half = Bitmap.createBitmap(adults, 632, 0, 599, 646)
        val waist = frame(half, detect(half), CharacterId.LULU_A)
        export("waist", waist.display)
        val close = Bitmap.createBitmap(adults, 762, 5, 337, 369)
        val portrait = frame(close, detect(close), CharacterId.LULU_B)
        export("close", portrait.display)
        assertEquals(599, waist.original.width)
        assertEquals(337, portrait.display.width)
        val a = requireNotNull(waist.tracks.single().pose)
        val b = requireNotNull(portrait.tracks.single().pose)
        assertTrue("未识别腰部裁切 $a", a.visibleFraction < .86f)
        assertTrue("近景应比半身显示更少的身体 $a, $b", b.visibleFraction < a.visibleFraction)
    }

    @Test fun hardwareCanvasRendersTheSamePoseAsPng() {
        val source = sample("waving_adult.png")
        val frame = frame(source, detect(source), CharacterId.LULU_B)
        val w = 448
        val h = 560
        val dst = RectF(0f, 0f, w.toFloat(), h.toFloat())
        val usage = HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE or HardwareBuffer.USAGE_GPU_COLOR_OUTPUT
        val reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2, usage)
        val renderer = HardwareRenderer()
        val node = RenderNode("LuLuPreview")
        try {
            node.setPosition(0, 0, w, h)
            val canvas = node.beginRecording()
            assertTrue(canvas.isHardwareAccelerated)
            frame.drawPreview(canvas, dst)
            node.endRecording()
            renderer.setSurface(reader.surface)
            renderer.setContentRoot(node)
            renderer.createRenderRequest().setWaitForPresent(true).syncAndDraw()
            val output = requireNotNull(reader.acquireNextImage()).use { image ->
                requireNotNull(image.hardwareBuffer).use { buffer ->
                    val hardware = requireNotNull(Bitmap.wrapHardwareBuffer(buffer, ColorSpace.get(ColorSpace.Named.SRGB)))
                    val copy = requireNotNull(hardware.copy(Bitmap.Config.ARGB_8888, false))
                    hardware.recycle()
                    copy
                }
            }
            val reference = Bitmap.createScaledBitmap(frame.display, w, h, true)
            var total = 0L
            var samples = 0
            for (y in 0 until h step 3) for (x in 0 until w step 3) {
                val pixel = output.getPixel(x, y)
                val match = reference.getPixel(x, y)
                total += abs(Color.red(pixel) - Color.red(match)) + abs(Color.green(pixel) - Color.green(match)) +
                    abs(Color.blue(pixel) - Color.blue(match))
                samples += 3
            }
            val error = total.toDouble() / samples
            assertTrue("硬件预览与保存画面平均通道差异过大 $error", error < 6)
            assertEquals(255, Color.alpha(output.getPixel(w / 2, h / 2)))
            export("hardware", output)
            evidence("gpu.txt", "mean_absolute_channel_error=$error\nchannels=$samples\n")
        } finally {
            renderer.destroy()
            node.discardDisplayList()
            reader.close()
        }
    }

    private fun export(name: String, bitmap: Bitmap) {
        if (InstrumentationRegistry.getArguments().getString("preparePreview") == "yes") {
            File(context.filesDir, "$name.png").outputStream().use {
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        }
    }

    private fun evidence(name: String, text: String) {
        if (InstrumentationRegistry.getArguments().getString("preparePreview") == "yes") {
            File(context.filesDir, name).writeText(text)
        }
    }
}
