package com.lulucamera.app.camera

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import java.io.File
import java.io.IOException
import java.util.UUID

enum class PreviewVariant(val suffix: String) { ORIGINAL("original"), INSTANT("lulu"), HD("hd") }

data class GalleryImage(val variant: PreviewVariant, val path: String)

/** 原图仅充当对比视图，来回切换不会丢失用户选中的替换版本。 */
data class PreviewSelection(
    val replacement: PreviewVariant = PreviewVariant.INSTANT,
    val compareOriginal: Boolean = false,
) {
    init { require(replacement != PreviewVariant.ORIGINAL) }

    fun select(variant: PreviewVariant): PreviewSelection = when (variant) {
        PreviewVariant.ORIGINAL -> copy(compareOriginal = true)
        else -> PreviewSelection(variant)
    }

    fun images(capture: CaptureSnapshot, hdPath: String?, both: Boolean): List<GalleryImage> {
        val original = GalleryImage(PreviewVariant.ORIGINAL, capture.originalPath)
        if (!capture.hasReplacements || (compareOriginal && !both)) return listOf(original)
        val edited = when (replacement) {
            PreviewVariant.HD -> GalleryImage(replacement, requireNotNull(hdPath))
            PreviewVariant.INSTANT -> GalleryImage(replacement, capture.instantPath)
            PreviewVariant.ORIGINAL -> error("无效的替换版本")
        }
        return if (both) listOf(edited, original) else listOf(edited)
    }
}

internal interface GallerySink<Id> {
    fun reserve(name: String): Id
    fun write(id: Id, source: File)
    fun publish(ids: List<Id>)
    fun delete(id: Id)
}

internal class ExportFailure(val cleanupFailed: Boolean, cause: Exception) : IOException(cause)

/** 每次导出独立的一组文件。写完所有挂起项后统一发布，失败只回收本次新建的 URI。 */
internal fun <Id> exportImages(images: List<GalleryImage>, sink: GallerySink<Id>): List<Id> {
    require(images.size in 1..2 && images.distinctBy { it.path }.size == images.size)
    val prefix = "LuLuCamera_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(8)}"
    val ids = mutableListOf<Id>()
    try {
        val files = images.map { File(it.path) }
        check(files.all { it.isFile && it.length() > 0 }) { "照片文件已失效" }
        images.forEachIndexed { index, image ->
            val id = sink.reserve("${prefix}_${image.variant.suffix}.png")
            ids.add(id)
            sink.write(id, files[index])
        }
        sink.publish(ids)
        return ids
    } catch (error: Exception) {
        var cleanupFailed = false
        ids.asReversed().forEach { id ->
            try {
                sink.delete(id)
            } catch (cleanup: Exception) {
                cleanupFailed = true
                error.addSuppressed(cleanup)
            }
        }
        throw ExportFailure(cleanupFailed, error)
    }
}

internal class MediaStoreSink(context: Context) : GallerySink<Uri> {
    private val resolver = context.contentResolver
    private val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)

    override fun reserve(name: String): Uri {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/LuLuCamera")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        return checkNotNull(resolver.insert(collection, values)) { "无法创建相册文件" }
    }

    override fun write(id: Uri, source: File) {
        val size = source.length()
        val bytes = checkNotNull(resolver.openOutputStream(id, "w")).use { output ->
            source.inputStream().use { input -> input.copyTo(output) }
        }
        check(bytes > 0 && bytes == size) { "照片写入不完整" }
    }

    override fun publish(ids: List<Uri>) {
        val values = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
        val operations = ArrayList(ids.map { uri ->
            android.content.ContentProviderOperation.newUpdate(uri)
                .withValues(values).withExpectedCount(1).build()
        })
        val results = resolver.applyBatch(MediaStore.AUTHORITY, operations)
        check(results.size == ids.size && results.all { it.count == 1 }) { "照片未能全部发布" }
    }

    override fun delete(id: Uri) {
        check(resolver.delete(id, null, null) == 1)
    }
}
