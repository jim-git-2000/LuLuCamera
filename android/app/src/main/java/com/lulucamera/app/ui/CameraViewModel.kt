package com.lulucamera.app.ui

import android.app.Application
import android.content.Context
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.lulucamera.app.camera.CameraFrame
import com.lulucamera.app.camera.CaptureSnapshot
import com.lulucamera.app.camera.CaptureStore
import com.lulucamera.app.camera.ExportFailure
import com.lulucamera.app.camera.FrameProcessor
import com.lulucamera.app.camera.MediaStoreSink
import com.lulucamera.app.camera.PreviewSelection
import com.lulucamera.app.camera.PreviewVariant
import com.lulucamera.app.camera.exportImages
import com.lulucamera.app.character.CharacterCatalog
import com.lulucamera.app.generation.GenerationJob
import com.lulucamera.app.generation.GenerationRepository
import com.lulucamera.app.model.CharacterId
import com.lulucamera.app.model.PointN
import com.lulucamera.app.vision.PoseLandmarkerEngine
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class AppPage { CAMERA, PREVIEW }

data class CameraUiState(
    val frame: CameraFrame? = null,
    val selectedTrackId: Long? = null,
    val inferenceTimeMs: Long = 0,
    val analysisFps: Int = 0,
    val frontCamera: Boolean = false,
    val capture: CaptureSnapshot? = null,
    val selection: PreviewSelection = PreviewSelection(),
    val saveBoth: Boolean = false,
    val generationJob: GenerationJob? = null,
    val generationMode: String = "unknown",
    val assetsReady: Boolean = false,
    val changingCharacter: Boolean = false,
    val busy: Boolean = false,
    val message: String? = null,
) {
    val page get() = if (capture == null) AppPage.CAMERA else AppPage.PREVIEW
    val tracks get() = frame?.tracks.orEmpty()
    val waitingForPerson get() = tracks.any { it.track.selectedCharacter != CharacterId.HUMAN && !it.isReplaced }
    val canCapture get() = frame != null && !busy && !changingCharacter && !waitingForPerson
    val preview get() = capture?.let { selection.images(it, generationJob?.resultPath, false).single() }
    val exports get() = capture?.let { selection.images(it, generationJob?.resultPath, saveBoth) }.orEmpty()
}

class CameraViewModel(application: Application) : AndroidViewModel(application) {
    private val preferences = application.getSharedPreferences("active-capture", Context.MODE_PRIVATE)
    private val captureStore = CaptureStore(application)
    private val gallery = MediaStoreSink(application)
    private val generationRepository = GenerationRepository(application)
    private val mutableState = MutableStateFlow(CameraUiState(saveBoth = preferences.getBoolean("saveBoth", false)))
    val state = mutableState.asStateFlow()
    private var generationObserver: Job? = null
    val recentJobs = generationRepository.observeRecent().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val generationConfigured: Boolean get() = generationRepository.isConfigured

    private val processor = FrameProcessor(viewModelScope, onFrame = { frame, elapsed, fps ->
        mutableState.update { current ->
            if (current.busy || current.capture != null) current else current.copy(
                frame = frame, changingCharacter = false, inferenceTimeMs = elapsed, analysisFps = fps,
                selectedTrackId = current.selectedTrackId?.takeIf { id -> frame.tracks.any { it.track.trackId == id } },
            )
        }
    }, onError = { message -> mutableState.update { it.copy(changingCharacter = false, message = message) } })

    init {
        viewModelScope.launch {
            runCatching { withContext(Dispatchers.IO) { CharacterCatalog.load(application) } }
                .onSuccess { mutableState.update { it.copy(assetsReady = true) } }
                .onFailure { showError("角色加载失败，仍可拍摄原图。请重新打开相机") }
        }
        viewModelScope.launch {
            runCatching {
                generationRepository.resumePending()
                val id = preferences.getString("captureId", null) ?: return@runCatching
                val snapshot = withContext(Dispatchers.IO) { captureStore.restore(id) } ?: return@runCatching
                if (state.value.capture != null || state.value.busy || state.value.selectedTrackId != null) return@runCatching
                openPreview(snapshot)
                generationRepository.forCapture(snapshot.originalPath)?.let {
                    if (state.value.capture?.captureId == snapshot.captureId) observeGeneration(it.localId)
                }
            }.onFailure { showError("上次任务恢复失败，可重新拍照") }
        }
    }

    fun onVisionResult(result: PoseLandmarkerEngine.VisionResult, frontCamera: Boolean) {
        val current = state.value
        if (current.capture != null || current.busy || current.frontCamera != frontCamera) {
            result.frameBitmap.recycle()
        } else processor.submit(result)
    }

    fun selectAt(point: PointN) {
        val current = state.value
        if (current.busy) return
        val frame = current.frame ?: return
        val id = processor.hitTest(frame, point)
        mutableState.update { it.copy(selectedTrackId = id, message = null) }
    }

    fun chooseCharacter(character: CharacterId) {
        val current = state.value
        if (!current.assetsReady || current.busy) return
        val id = current.selectedTrackId ?: return
        if (processor.choose(id, character)) mutableState.update { it.copy(changingCharacter = true, message = null) }
    }

    fun switchCamera() {
        if (state.value.busy) return
        processor.reset()
        mutableState.update { CameraUiState(frontCamera = !it.frontCamera, saveBoth = it.saveBoth, assetsReady = it.assetsReady) }
    }

    fun capture() {
        val current = state.value
        if (!current.canCapture) return
        val frame = current.frame ?: return
        if (SystemClock.uptimeMillis() - frame.timestampMs > 1500) {
            showError("相机画面尚未准备好，请稍后重试")
            return
        }
        mutableState.update { it.copy(busy = true, message = null) }
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) { captureStore.create(frame, current.frontCamera) }
            }.onSuccess(::openPreview)
                .onFailure { mutableState.update { it.copy(busy = false, message = "拍照失败，请检查剩余空间后再试") } }
        }
    }

    private fun openPreview(snapshot: CaptureSnapshot) {
        generationObserver?.cancel()
        processor.reset()
        preferences.edit().putString("captureId", snapshot.captureId).apply()
        mutableState.update { CameraUiState(frontCamera = it.frontCamera, saveBoth = it.saveBoth,
            assetsReady = it.assetsReady, capture = snapshot) }
    }

    fun showPreview(variant: PreviewVariant) {
        val current = state.value
        if (current.busy || (variant == PreviewVariant.HD && current.generationJob?.resultPath == null)) return
        mutableState.update { it.copy(selection = it.selection.select(variant), message = null) }
    }

    fun setSaveBoth(enabled: Boolean) {
        if (state.value.busy || state.value.capture?.hasReplacements != true) return
        preferences.edit().putBoolean("saveBoth", enabled).apply()
        mutableState.update { it.copy(saveBoth = enabled, message = null) }
    }

    fun saveCurrent() {
        val current = state.value
        if (current.busy || current.capture == null) return
        val images = current.exports
        mutableState.update { it.copy(busy = true, message = null) }
        viewModelScope.launch {
            val message = try {
                withContext(Dispatchers.IO) { exportImages(images, gallery) }
                "已保存 ${images.size} 张到相册 · LuLuCamera"
            } catch (failure: ExportFailure) {
                if (failure.cleanupFailed) "未能全部保存，请先检查相册中是否有残留照片"
                else "保存失败，请检查剩余空间后重试"
            }
            mutableState.update { it.copy(busy = false, message = message) }
        }
    }

    fun requestGeneration() {
        val snapshot = mutableState.value.capture ?: return
        if (!snapshot.hasReplacements) {
            showError("这张照片没有选择噜噜，请重拍并先为人物选择噜噜 A 或 B")
            return
        }
        if (!generationConfigured) {
            showError("高清服务尚未配置，原图和即时噜噜图仍可正常保存")
            return
        }
        if (mutableState.value.generationJob != null || mutableState.value.busy) return
        mutableState.update { it.copy(busy = true) }
        viewModelScope.launch {
            runCatching { generationRepository.enqueue(snapshot) }
                .onSuccess { observeGeneration(it) }
                .onFailure { showError("无法创建任务，请稍后重试") }
            mutableState.update { it.copy(busy = false) }
        }
    }

    fun openGeneration(job: GenerationJob) {
        if (mutableState.value.busy) return
        mutableState.update { it.copy(busy = true) }
        viewModelScope.launch {
            val captureId = File(job.originalPath).parentFile?.name
            val snapshot = runCatching { withContext(Dispatchers.IO) { captureId?.let(captureStore::restore) } }.getOrNull()
            if (snapshot == null) {
                mutableState.update { it.copy(busy = false, message = "本地照片已清理，请查看已保存的相册照片") }
            } else {
                openPreview(snapshot)
                observeGeneration(job.localId)
            }
        }
    }

    fun retryGeneration() {
        val localId = mutableState.value.generationJob?.localId ?: return
        viewModelScope.launch { runCatching { generationRepository.retry(localId) }.onFailure { showError("重试失败，请稍后再试") } }
    }

    fun cancelGeneration() {
        val localId = mutableState.value.generationJob?.localId ?: return
        viewModelScope.launch { runCatching { generationRepository.cancel(localId) }.onFailure { showError("取消失败，请稍后再试") } }
    }

    fun retake() {
        if (state.value.busy) return
        processor.reset()
        preferences.edit().remove("captureId").apply()
        generationObserver?.cancel()
        mutableState.update { CameraUiState(frontCamera = it.frontCamera, saveBoth = it.saveBoth, assetsReady = it.assetsReady) }
    }

    fun showError(message: String) {
        mutableState.update { it.copy(message = message) }
    }

    fun clearMessage() {
        mutableState.update { it.copy(message = null) }
    }

    private fun observeGeneration(localId: String) {
        generationObserver?.cancel()
        generationObserver = viewModelScope.launch {
            generationRepository.observe(localId).collect { job ->
                val mode = withContext(Dispatchers.IO) {
                    job?.resultPath?.let { path ->
                        runCatching { File(File(path).parentFile, "generation-mode.txt").readText() }.getOrNull()
                    } ?: "unknown"
                }
                mutableState.update { current ->
                    if (current.capture?.captureId != localId) return@update current
                    val selection = when {
                        job?.resultPath == null -> current.selection.copy(replacement = PreviewVariant.INSTANT)
                        current.generationJob?.resultPath == null && !current.busy && !current.selection.compareOriginal ->
                            PreviewSelection(PreviewVariant.HD)
                        else -> current.selection
                    }
                    current.copy(generationJob = job, selection = selection, generationMode = mode)
                }
            }
        }
    }
}
