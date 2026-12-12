package com.lulucamera.app.camera

import android.content.Context
import android.graphics.Bitmap
import com.lulucamera.app.character.CharacterCatalog
import com.lulucamera.app.model.CharacterId
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

data class CaptureSnapshot(
    val captureId: String,
    val originalPath: String,
    val instantPath: String,
    val maskPath: String,
    val metadataPath: String,
    val width: Int,
    val height: Int,
    val hasReplacements: Boolean,
    val createdAtMs: Long,
)

class CaptureStore(private val context: Context) {
    fun create(frame: CameraFrame, frontCamera: Boolean): CaptureSnapshot {
        val captureId = UUID.randomUUID().toString()
        val directory = File(context.filesDir, "captures/$captureId")
        check(directory.mkdirs()) { "无法创建拍照目录，请检查剩余空间" }
        val source = frame.original
        val tracks = frame.tracks
        val hasReplacements = tracks.any { it.isReplaced }
        val original = File(directory, "original.png")
        val instant = if (hasReplacements) File(directory, "instant.png") else original
        val editMask = File(directory, "edit-mask.png")
        val metadata = File(directory, "metadata.json")
        try {
            writePng(source, original)
            if (hasReplacements) {
                writePng(frame.display, instant)
                writeTemporary(SnapshotCompositor.createEditMask(source.width, source.height, tracks), editMask)
                if (tracks.filter { it.track.missedFrames == 0 }.all { it.track.observation.mask != null }) {
                    writeTemporary(SnapshotCompositor.createInstanceMask(source.width, source.height, tracks),
                        File(directory, "instances.png"))
                }
            }
            val createdAt = System.currentTimeMillis()
            buildMetadata(captureId, source, tracks, frontCamera).apply {
                put("createdAtMs", createdAt)
                put("hasReplacements", hasReplacements)
                metadata.writeText(toString())
            }
            return CaptureSnapshot(captureId, original.absolutePath, instant.absolutePath,
                editMask.absolutePath, metadata.absolutePath, source.width, source.height,
                hasReplacements, createdAt)
        } catch (error: Exception) {
            directory.deleteRecursively()
            throw error
        }
    }

    fun restore(captureId: String): CaptureSnapshot? = runCatching {
        require(UUID.fromString(captureId).toString() == captureId)
        val directory = File(context.filesDir, "captures/$captureId")
        val metadata = File(directory, "metadata.json")
        val data = JSONObject(metadata.readText())
        require(data.getString("captureId") == captureId)
        val people = data.getJSONArray("people")
        val replaced = if (data.has("hasReplacements")) data.getBoolean("hasReplacements") else {
            // 兼容旧版只记录人物选择的快照。
            (0 until people.length()).any {
                val person = people.getJSONObject(it)
                person.optString("character") != "HUMAN" && person.optString("state") == "TRACKED"
            }
        }
        val original = File(directory, "original.png")
        val instant = if (replaced) File(directory, "instant.png") else original
        val mask = File(directory, "edit-mask.png")
        require(original.length() > 0 && instant.length() > 0 && (!replaced || mask.length() > 0))
        CaptureSnapshot(captureId, original.absolutePath, instant.absolutePath, mask.absolutePath,
            metadata.absolutePath, data.getInt("width"), data.getInt("height"), replaced,
            data.optLong("createdAtMs", metadata.lastModified()))
    }.getOrNull()

    private fun writeTemporary(bitmap: Bitmap, file: File) {
        try { writePng(bitmap, file) } finally { bitmap.recycle() }
    }

    private fun writePng(bitmap: Bitmap, file: File) {
        FileOutputStream(file).use { output ->
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) { "照片编码失败" }
        }
    }

    private fun buildMetadata(
        captureId: String,
        source: Bitmap,
        tracks: List<TrackedCharacter>,
        frontCamera: Boolean,
    ): JSONObject = JSONObject().apply {
        put("schemaVersion", 1)
        put("captureId", captureId)
        put("width", source.width)
        put("height", source.height)
        put("frontCamera", frontCamera)
        put("orientation", "upright")
        put("characterAssetVersion", CharacterCatalog.version)
        put("people", JSONArray().apply {
            tracks.filter { it.track.missedFrames == 0 }.forEach { tracked ->
                val track = tracked.track
                put(JSONObject().apply {
                    put("trackId", track.trackId)
                    put("maskLabel", track.observation.sourceIndex + 1)
                    put("character", if (tracked.isReplaced) track.selectedCharacter.name else CharacterId.HUMAN.name)
                    put("state", track.state.name)
                    put("confidence", track.observation.confidence.toDouble())
                    put("bounds", JSONArray(listOf(
                        track.observation.bounds.left,
                        track.observation.bounds.top,
                        track.observation.bounds.right,
                        track.observation.bounds.bottom,
                    )))
                    put("pose", JSONObject().apply {
                        track.observation.pose.joints.forEach { (joint, keypoint) ->
                            put(joint.name, JSONArray(listOf(
                                keypoint.point.x,
                                keypoint.point.y,
                                keypoint.visibility,
                                keypoint.presence,
                            )))
                        }
                    })
                })
            }
        })
    }
}
