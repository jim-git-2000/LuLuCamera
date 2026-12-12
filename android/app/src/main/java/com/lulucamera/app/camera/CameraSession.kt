package com.lulucamera.app.camera

import android.content.Context
import android.util.Size
import android.os.SystemClock
import com.lulucamera.app.vision.upright
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.UseCaseGroup
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.core.view.doOnLayout
import androidx.lifecycle.LifecycleOwner
import com.lulucamera.app.vision.PoseLandmarkerEngine
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

class CameraSession(
    context: Context,
    private val onVisionResult: (PoseLandmarkerEngine.VisionResult, Boolean) -> Unit,
    private val onError: (String) -> Unit,
) : AutoCloseable {
    private val appContext = context.applicationContext
    private val mainExecutor = ContextCompat.getMainExecutor(appContext)
    private val analyzerExecutor = Executors.newSingleThreadExecutor()
    private val closed = AtomicBoolean(false)
    private val generation = AtomicLong(0)
    // 只在 analyzerExecutor 上访问 engine。
    private var engine: PoseLandmarkerEngine? = null
    private var initializationFailed = false
    private var provider: ProcessCameraProvider? = null
    private var preview: Preview? = null
    private var analysis: ImageAnalysis? = null

    fun bind(lifecycleOwner: LifecycleOwner, previewView: PreviewView, frontCamera: Boolean) {
        val token = generation.incrementAndGet()
        previewView.doOnLayout {
            val future = ProcessCameraProvider.getInstance(appContext)
            future.addListener({
                if (closed.get() || token != generation.get()) return@addListener
                runCatching {
                    val cameraProvider = future.get().also { provider = it }
                    unbindOwned()
                    analyzerExecutor.execute {
                        engine?.close(); engine = null; initializationFailed = false
                    }
                    val selector = if (frontCamera) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
                    check(cameraProvider.hasCamera(selector)) { "当前设备没有该镜头，请切换另一镜头" }
                    val nextPreview = Preview.Builder().build().also { it.surfaceProvider = previewView.surfaceProvider }
                    val nextAnalysis = ImageAnalysis.Builder()
                        .setResolutionSelector(ResolutionSelector.Builder()
                            .setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
                            .setResolutionStrategy(ResolutionStrategy(Size(1280, 720),
                                ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER))
                            .build())
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888).build()
                    nextAnalysis.setAnalyzer(analyzerExecutor) { image ->
                        try {
                            if (closed.get() || token != generation.get()) return@setAnalyzer
                            if (engine == null && !initializationFailed) {
                                try {
                                    engine = PoseLandmarkerEngine(appContext)
                                } catch (error: LinkageError) {
                                    initializationFailed = true
                                } catch (error: Exception) {
                                    initializationFailed = true
                                }
                                if (initializationFailed) mainExecutor.execute {
                                    if (!closed.get() && token == generation.get()) {
                                        onError("人体识别启动失败，可拍原图或切换镜头重试")
                                    }
                                }
                            }
                            val result = engine?.detect(image, frontCamera) ?: image.upright(frontCamera).let { frame ->
                                PoseLandmarkerEngine.VisionResult(0, SystemClock.uptimeMillis(), frame.width,
                                    frame.height, 0, emptyList(), frame)
                            }
                            mainExecutor.execute {
                                if (closed.get() || token != generation.get()) result.frameBitmap.recycle()
                                else onVisionResult(result, frontCamera)
                            }
                        } catch (error: Exception) {
                            mainExecutor.execute {
                                if (!closed.get() && token == generation.get()) onError("人体识别暂不可用，请重新打开相机")
                            }
                        } finally { image.close() }
                    }
                    preview = nextPreview; analysis = nextAnalysis
                    val group = UseCaseGroup.Builder().addUseCase(nextPreview).addUseCase(nextAnalysis)
                    previewView.viewPort?.let { group.setViewPort(it) }
                    cameraProvider.bindToLifecycle(lifecycleOwner, selector, group.build())
                }.onFailure { onError(it.message ?: "相机启动失败，请重试") }
            }, mainExecutor)
        }
    }

    private fun unbindOwned() {
        analysis?.clearAnalyzer()
        preview?.let { provider?.unbind(it) }
        analysis?.let { provider?.unbind(it) }
        preview = null; analysis = null
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        generation.incrementAndGet()
        unbindOwned()
        analyzerExecutor.execute { engine?.close(); engine = null }
        analyzerExecutor.shutdown()
    }
}
