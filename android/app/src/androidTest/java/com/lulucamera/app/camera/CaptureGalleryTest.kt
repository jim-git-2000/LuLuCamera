package com.lulucamera.app.camera

import android.content.Context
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
import java.io.File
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
        // 仅供 Actions 全新模拟器下一步从主界面复测。普通 instrumentation 测试不更改当前预览。
        if (InstrumentationRegistry.getArguments().getString("preparePreview") == "yes") {
            val prefs = context.getSharedPreferences("active-capture", Context.MODE_PRIVATE)
            check(!prefs.contains("captureId") && !prefs.contains("saveBoth"))
            val tracks = listOf(person(0, CharacterId.LULU_A, 6, 11))
            val display = SnapshotCompositor.render(bitmap, tracks)
            val preview = store.create(CameraFrame(bitmap, display, tracks, 1), false)
            check(prefs.edit().putString("captureId", preview.captureId).commit())
            display.recycle()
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
}
