package com.lulucamera.app.camera

import android.graphics.Bitmap
import com.lulucamera.app.character.CharacterPose
import com.lulucamera.app.model.CharacterId
import com.lulucamera.app.model.PersonTrack
import com.lulucamera.app.model.TrackState

data class TrackedCharacter(val track: PersonTrack, val pose: CharacterPose?) {
    val isReplaced: Boolean get() = track.state == TrackState.TRACKED &&
        track.selectedCharacter != CharacterId.HUMAN && pose != null
}

/** 从识别到保存只传递这一组不可变引用。无替换时两张图共享同一 Bitmap。 */
class CameraFrame(
    val original: Bitmap,
    val display: Bitmap,
    val tracks: List<TrackedCharacter>,
    val timestampMs: Long,
    val recognitionReady: Boolean = true,
)
