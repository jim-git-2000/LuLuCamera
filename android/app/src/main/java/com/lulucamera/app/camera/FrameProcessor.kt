package com.lulucamera.app.camera

import android.os.SystemClock
import com.lulucamera.app.character.PoseMapper
import com.lulucamera.app.model.CharacterId
import com.lulucamera.app.model.PersonTrack
import com.lulucamera.app.model.PointN
import com.lulucamera.app.model.TrackState
import com.lulucamera.app.tracking.PersonTracker
import com.lulucamera.app.vision.PoseLandmarkerEngine.VisionResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 主线程负责追踪与选人，后台只处理不可变快照。忙时只保留下一张最新帧。 */
class FrameProcessor(
    scope: CoroutineScope,
    onFrame: (CameraFrame, Long, Int) -> Unit,
    onError: (String) -> Unit,
) {
    private data class Request(
        val result: VisionResult,
        val tracks: List<PersonTrack>,
        val revision: Long,
    )

    private val tracker = PersonTracker()
    private val rate = FrameRateMeter()
    private val queue = Channel<Request>(Channel.CONFLATED)
    private var revision = 0L
    private var latest: VisionResult? = null

    init {
        scope.launch {
            val mapper = PoseMapper()
            for (request in queue) {
                if (request.revision != revision) continue
                try {
                    val result = request.result
                    val frame = withContext(Dispatchers.Default) {
                        mapper.retain(request.tracks.map { it.trackId }.toSet())
                        val tracks = request.tracks.map { track ->
                            val pose = if (track.state == TrackState.TRACKED && track.selectedCharacter != CharacterId.HUMAN) {
                                val observation = track.observation
                                mapper.map(track.trackId, observation.pose, observation.mask?.visibleBounds(),
                                    result.imageWidth.toFloat() / result.imageHeight)
                            } else null
                            TrackedCharacter(track, pose)
                        }
                        val display = SnapshotCompositor.render(result.frameBitmap, tracks)
                        CameraFrame(result.frameBitmap, display, tracks, result.timestampMs, result.frameId > 0)
                    }
                    if (request.revision == revision) {
                        val now = SystemClock.uptimeMillis()
                        onFrame(frame, now - request.result.timestampMs, rate.record(now))
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    if (request.revision == revision) onError("角色合成失败，请重新选择人物")
                }
            }
        }
    }

    fun submit(result: VisionResult) {
        latest = result
        queue.trySend(Request(result, tracker.update(result.observations), revision))
    }

    fun choose(id: Long, character: CharacterId): Boolean {
        val result = latest ?: return false
        if (!tracker.selectCharacter(id, character)) return false
        revision++
        queue.trySend(Request(result, tracker.snapshot(), revision))
        return true
    }

    fun reset() {
        revision++
        rate.reset()
        latest = null
        queue.tryReceive()
        tracker.reset()
    }

    fun hitTest(frame: CameraFrame, point: PointN): Long? =
        tracker.hitTest(point, frame.tracks.map { it.track })?.trackId
}
