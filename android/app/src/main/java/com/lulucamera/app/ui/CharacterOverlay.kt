package com.lulucamera.app.ui

import android.graphics.RectF
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import com.lulucamera.app.camera.FrameGeometry
import com.lulucamera.app.camera.FrameTransform
import com.lulucamera.app.model.PointN
import com.lulucamera.app.model.TrackState

@Composable
fun CharacterOverlay(state: CameraUiState, modifier: Modifier = Modifier, onTap: (PointN) -> Unit) {
    val camera = state.frame ?: return
    val frame = camera.original
    Canvas(modifier.pointerInput(frame.width, frame.height) {
        detectTapGestures { offset ->
            val transform = FrameTransform(FrameGeometry(frame.width, frame.height,
                size.width.toFloat(), size.height.toFloat()))
            onTap(transform.toImage(PointN(offset.x, offset.y)))
        }
    }) {
        val transform = FrameTransform(FrameGeometry(frame.width, frame.height, size.width, size.height))
        val origin = transform.toView(PointN(0f, 0f))
        val end = transform.toView(PointN(1f, 1f))
        camera.drawPreview(drawContext.canvas.nativeCanvas, RectF(origin.x, origin.y, end.x, end.y))
        state.tracks.firstOrNull { it.track.trackId == state.selectedTrackId && it.track.state == TrackState.TRACKED }?.let {
            val bounds = transform.toView(it.track.observation.bounds)
            drawRoundRect(Color(0xFFFFD18C), Offset(bounds.left, bounds.top), Size(bounds.width, bounds.height),
                cornerRadius = CornerRadius(24f, 24f), style = Stroke(4f))
        }
    }
}
