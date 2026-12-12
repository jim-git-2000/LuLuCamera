package com.lulucamera.app.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class GalleryExportTest {
    @get:Rule val folder = TemporaryFolder()
    private val capture = CaptureSnapshot("id", "original", "instant", "mask", "metadata", 100, 200, true, 0)
    private val instant = PreviewSelection()
    private val original = instant.select(PreviewVariant.ORIGINAL)
    private val hd = instant.select(PreviewVariant.HD)

    @Test fun singleSaveMatchesCurrentTab() {
        assertEquals("instant", instant.images(capture, "hd", false).single().path)
        assertEquals("original", original.images(capture, null, false).single().path)
        assertEquals("hd", hd.images(capture, "hd", false).single().path)
    }

    @Test fun comparisonRetainsLastSelectedReplacement() {
        for (selection in listOf(instant, original, hd.select(PreviewVariant.INSTANT))) {
            assertEquals(listOf("instant", "original"), selection.images(capture, "hd", true).map { it.path })
        }
        val compare = hd.select(PreviewVariant.ORIGINAL)
        assertEquals("original", compare.images(capture, "hd", false).single().path)
        assertEquals(listOf("hd", "original"), compare.images(capture, "hd", true).map { it.path })
        assertThrows(IllegalArgumentException::class.java) { hd.images(capture, null, true) }
    }

    @Test fun noReplacementProducesJustOneOriginalEvenWithRememberedPreference() {
        for (selection in listOf(instant, original, hd)) {
            val images = selection.images(capture.copy(hasReplacements = false), null, true)
            assertEquals(PreviewVariant.ORIGINAL, images.single().variant)
        }
    }

    private class FakeSink(private val fault: String? = null, private val refuseCleanup: Boolean = false) : GallerySink<Int> {
        val names = mutableListOf<String>()
        val written = mutableMapOf<Int, String>()
        val deleted = mutableListOf<Int>()
        val visible = mutableListOf<Int>()
        override fun reserve(name: String): Int {
            if (names.size == 1 && fault == "reserve") throw IOException()
            names.add(name)
            return names.size
        }
        override fun write(id: Int, source: File) {
            if (id == 2 && fault == "write") throw IOException()
            assertTrue(visible.isEmpty())
            written[id] = source.readText()
        }
        override fun publish(ids: List<Int>) {
            assertEquals(ids.toSet(), written.keys)
            visible.add(ids.first())
            if (fault == "publish") throw IOException()
            visible.addAll(ids.drop(1))
        }
        override fun delete(id: Int) {
            deleted.add(id)
            if (id == 2 && refuseCleanup) throw IOException()
            visible.remove(id)
        }
    }

    private fun pair() = instant.images(capture, null, true).map {
        val file = folder.newFile(it.path)
        file.writeText(it.path)
        it.copy(path = file.absolutePath)
    }

    @Test fun bothFilesSharePrefixAndPublishAfterWriting() {
        val sink = FakeSink()
        assertEquals(listOf(1, 2), exportImages(pair(), sink))
        assertEquals(mapOf(1 to "instant", 2 to "original"), sink.written)
        assertEquals(listOf(1, 2), sink.visible)
        assertEquals(sink.names.first().removeSuffix("_lulu.png"), sink.names.last().removeSuffix("_original.png"))
        assertNotEquals(sink.names.first(), sink.names.last())
        assertTrue(sink.deleted.isEmpty())
    }

    @Test fun partialFailuresRollbackOnlyTheCreatedEntriesAndAllowRetry() {
        val images = pair()
        for (fault in listOf("reserve", "write", "publish")) {
            val sink = FakeSink(fault)
            val error = assertThrows(ExportFailure::class.java) { exportImages(images, sink) }
            assertFalse(error.cleanupFailed)
            assertEquals(if (fault == "reserve") listOf(1) else listOf(2, 1), sink.deleted)
            assertTrue(sink.visible.isEmpty())
        }
        assertEquals(2, exportImages(images, FakeSink()).size)
    }

    @Test fun failedCleanupDoesNotSkipOtherEntries() {
        val sink = FakeSink("publish", refuseCleanup = true)
        val failure = assertThrows(ExportFailure::class.java) { exportImages(pair(), sink) }
        assertTrue(failure.cleanupFailed)
        assertEquals(listOf(2, 1), sink.deleted)
        assertTrue(sink.visible.isEmpty())
    }

    @Test fun missingSecondFileNeverTouchesGallery() {
        val images = pair()
        File(images.last().path).delete()
        val sink = FakeSink()
        assertThrows(ExportFailure::class.java) { exportImages(images, sink) }
        assertTrue(sink.names.isEmpty())
    }
}
