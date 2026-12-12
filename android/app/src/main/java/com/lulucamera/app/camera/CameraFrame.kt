package com.lulucamera.app.camera

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.RectF
import com.lulucamera.app.character.CharacterPose
import com.lulucamera.app.model.CharacterId
import com.lulucamera.app.model.PersonTrack
import com.lulucamera.app.model.TrackState

data class TrackedCharacter(val track: PersonTrack, val pose: CharacterPose?) {
    val isReplaced: Boolean get() = track.state == TrackState.TRACKED &&
        track.selectedCharacter != CharacterId.HUMAN && pose != null
}

/** 从识别到保存只传递这一组不可变引用。无替换时两张图共享同一 Bitmap。 */
class CameraFrame internal constructor(
    val original: Bitmap,
    val tracks: List<TrackedCharacter>,
    val timestampMs: Long,
    val recognitionReady: Boolean = true,
    buffers: SnapshotCompositor.Buffers = SnapshotCompositor.Buffers(),
) {
    private val scene = SnapshotCompositor.prepare(original, tracks, buffers)
    // 只在快门冻结后或仪器测试时生成全尺寸位图，不从 GPU 回读预览。
    val display: Bitmap by lazy { scene.render() }

    fun drawPreview(canvas: Canvas, target: RectF) {
        val saved = canvas.save()
        canvas.clipRect(target)
        canvas.translate(target.left, target.top)
        canvas.scale(target.width() / original.width, target.height() / original.height)
        scene.draw(canvas)
        canvas.restoreToCount(saved)
    }
}
