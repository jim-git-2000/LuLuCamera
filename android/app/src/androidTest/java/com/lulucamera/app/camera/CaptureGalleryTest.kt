package com.lulucamera.app.camera

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.lulucamera.app.character.CharacterCatalog
import com.lulucamera.app.character.PoseMapper
import com.lulucamera.app.model.CharacterId
import com.lulucamera.app.model.PersonMask
import com.lulucamera.app.model.PersonObservation
import com.lulucamera.app.model.PersonPose
import com.lulucamera.app.model.PersonTrack
import com.lulucamera.app.model.TrackState
import com.lulucamera.app.model.PointN
import com.lulucamera.app.vision.PoseLandmarkerEngine
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CaptureGalleryTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun captureRestoreExportAndReadBackBothFiles() {
        CharacterCatalog.load(context)
        val store = CaptureStore(context)
        val bitmap = Bitmap.createBitmap(180, 320, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.BLUE)
        fun person(index: Int, id: CharacterId, left: Int, right: Int): TrackedCharacter {
            val mask = PersonMask(18, 32, ByteArray(18 * 32) {
                if (it % 18 in left..right && it / 18 in 2..29) 255.toByte() else 0
            })
            val bounds = requireNotNull(mask.visibleBounds())
            val pose = PersonPose(emptyMap())
            val detection = PersonObservation(1, 1, index, bounds, pose, true, .9f, mask)
            val track = PersonTrack(index.toLong(), TrackState.TRACKED, detection, id, 3, 0, 1)
            return TrackedCharacter(track, PoseMapper().map(track.trackId, pose, bounds))
        }
        val bystander = person(1, CharacterId.HUMAN, 13, 15)
        for (character in listOf(CharacterId.LULU_A, CharacterId.LULU_B)) {
            val sprite = requireNotNull(CharacterCatalog.sprite(character))
            val foot = IntArray(sprite.width)
            sprite.getPixels(foot, 0, sprite.width, 0, sprite.height - 4, sprite.width, 1)
            assertTrue("角色脚底留白过多", foot.any { Color.alpha(it) >= 24 })
            val tracks = listOf(person(0, character, 6, 11), bystander)
            val display = SnapshotCompositor.render(bitmap, tracks)
            assertEquals(Color.BLUE, bitmap.getPixel(90, 160))
            assertNotEquals(Color.BLUE, display.getPixel(90, 160))
            assertEquals(Color.BLUE, display.getPixel(140, 160))
            val snapshot = store.create(CameraFrame(bitmap, display, tracks, 1), true)
            var uris = emptyList<Uri>()
            try {
                assertEquals(snapshot, store.restore(snapshot.captureId))
                val pair = PreviewSelection().images(snapshot, null, true)
                uris = exportImages(pair, MediaStoreSink(context))
                assertEquals(2, uris.distinct().size)
                uris.forEachIndexed { i, uri ->
                    val resolver = context.contentResolver
                    val content = resolver.openInputStream(uri)!!.use { it.readBytes() }
                    assertArrayEquals(File(pair[i].path).readBytes(), content)
                    val columns = arrayOf(MediaStore.Images.Media.IS_PENDING, MediaStore.Images.Media.DISPLAY_NAME)
                    resolver.query(uri, columns, null, null, null)!!.use {
                        assertTrue(it.moveToFirst())
                        assertEquals(0, it.getInt(0))
                        assertTrue(it.getString(1).endsWith("_${pair[i].variant.suffix}.png"))
                    }
                }
            } finally {
                uris.forEach { context.contentResolver.delete(it, null, null) }
                File(snapshot.originalPath).parentFile!!.deleteRecursively()
                display.recycle()
            }
        }
        val original = store.create(CameraFrame(bitmap, bitmap, emptyList(), 2), false)
        try {
            val restored = requireNotNull(store.restore(original.captureId))
            assertFalse(restored.hasReplacements)
            assertEquals(1, PreviewSelection().images(restored, null, true).size)
            assertFalse(File(restored.maskPath).exists())
        } finally {
            File(original.originalPath).parentFile!!.deleteRecursively()
            bitmap.recycle()
        }
    }

    @Test fun detectsTwoPeopleAndReplacesOnlyTheChosenSubject() {
        CharacterCatalog.load(context)
        val bitmap = InstrumentationRegistry.getInstrumentation().context.assets.open("two_adults.png").use {
            requireNotNull(BitmapFactory.decodeStream(it))
        }
        val scope = CoroutineScope(Dispatchers.Main)
        val frames = Channel<CameraFrame>(Channel.UNLIMITED)
        try {
            val processor = FrameProcessor(scope,
                onFrame = { frame, _, _ -> frames.trySend(frame) },
                onError = { frames.close(IllegalStateException(it)) })
            val left = PointN(.26f, .35f)
            val right = PointN(.73f, .35f)
            val processed = runBlocking {
                withTimeout(60_000) {
                    PoseLandmarkerEngine(context).use { engine ->
                        repeat(3) {
                            val result = engine.detectFrame(bitmap.copy(Bitmap.Config.ARGB_8888, false))
                            withContext(Dispatchers.Main) { processor.submit(result) }
                            if (it < 2) frames.receive()
                        }
                    }
                    val tracked = frames.receive()
                    val first = requireNotNull(processor.hitTest(tracked, left)) { "左侧人物未识别" }
                    val second = requireNotNull(processor.hitTest(tracked, right)) { "右侧人物未识别" }
                    assertNotEquals(first, second)
                    assertEquals(2, tracked.tracks.count { it.track.observation.mask != null && it.track.missedFrames == 0 })
                    withContext(Dispatchers.Main) { check(processor.choose(first, CharacterId.LULU_A)) }
                    val single = frames.receive()
                    assertEquals(1, single.tracks.count { it.isReplaced })
                    withContext(Dispatchers.Main) { check(processor.choose(second, CharacterId.LULU_B)) }
                    val both = frames.receive()
                    assertEquals(2, both.tracks.count { it.isReplaced })
                    assertTrue(both.tracks.any { it.track.trackId == second && it.track.selectedCharacter == CharacterId.LULU_B })
                    assertFalse(both.display.sameAs(single.display))
                    if (InstrumentationRegistry.getArguments().getString("preparePreview") == "yes") {
                        File(context.filesDir, "example-both.png").outputStream().use {
                            check(both.display.compress(Bitmap.CompressFormat.PNG, 100, it))
                        }
                    }
                    single
                }
            }
            assertTrue(processed.original.sameAs(bitmap))
            val x = (bitmap.width * left.x).toInt()
            val y = (bitmap.height * left.y).toInt()
            assertNotEquals(bitmap.getPixel(x, y), processed.display.getPixel(x, y))
            // 样片右侧人物与左侧分离，逐行校验右侧 45% 的所有像素。
            val start = (bitmap.width * .55f).toInt()
            val width = bitmap.width - start
            val before = IntArray(width)
            val after = IntArray(width)
            for (row in 0 until bitmap.height) {
                bitmap.getPixels(before, 0, width, start, row, width, 1)
                processed.display.getPixels(after, 0, width, start, row, width, 1)
                assertArrayEquals("旁人区域发生变化，行号 $row", before, after)
            }
            // 仅供 Actions 全新模拟器从主界面复测。普通仪器测试不更改当前预览。
            if (InstrumentationRegistry.getArguments().getString("preparePreview") == "yes") {
                val prefs = context.getSharedPreferences("active-capture", Context.MODE_PRIVATE)
                check(!prefs.contains("captureId") && !prefs.contains("saveBoth"))
                val preview = CaptureStore(context).create(processed, false)
                check(prefs.edit().putString("captureId", preview.captureId).commit())
            }
        } finally {
            scope.cancel()
            bitmap.recycle()
        }
    }
}
