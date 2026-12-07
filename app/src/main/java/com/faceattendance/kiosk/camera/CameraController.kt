package com.faceattendance.kiosk.camera

import android.content.Context
import android.os.SystemClock
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.faceattendance.kiosk.core.log.SafeLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Binds front-camera Preview + ImageAnalysis to a lifecycle and runs a watchdog that rebinds the camera if
 * no frame arrives for [watchdogMs] (camera HAL hangs are common on low-cost kiosk tablets).
 */
class CameraController(
    private val context: Context,
    private val lifecycleOwner: LifecycleOwner,
    private val previewView: PreviewView,
    private val pipeline: FramePipeline,
    private val watchdogMs: () -> Long,
    private val onCameraError: (String) -> Unit,
) {
    private val executor: ExecutorService = Executors.newSingleThreadExecutor { r -> Thread(r, "face-analysis") }
    private var provider: ProcessCameraProvider? = null
    private var watchdog: Job? = null
    var restarts = 0
        private set

    fun start(scope: CoroutineScope) {
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            try {
                provider = future.get()
                bind()
            } catch (e: Exception) {
                SafeLog.e("camera provider failed", e); onCameraError("camera_unavailable")
            }
        }, ContextCompat.getMainExecutor(context))
        watchdog = scope.launch(Dispatchers.Main) {
            delay(watchdogMs())
            while (isActive) {
                delay(2_000)
                val last = pipeline.lastFrameElapsed
                if (provider != null && SystemClock.elapsedRealtime() - last > watchdogMs()) {
                    SafeLog.w("camera watchdog: no frames, rebinding")
                    restarts++
                    rebind()
                    delay(watchdogMs())
                }
            }
        }
    }

    private fun bind() {
        val p = provider ?: return
        val selector = if (p.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA)) CameraSelector.DEFAULT_FRONT_CAMERA
        else if (p.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)) CameraSelector.DEFAULT_BACK_CAMERA
        else { onCameraError("no_camera"); return }
        val resolution = ResolutionSelector.Builder()
            .setResolutionStrategy(ResolutionStrategy(android.util.Size(640, 480), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER))
            .build()
        val preview = Preview.Builder().setResolutionSelector(resolution).build().also { it.surfaceProvider = previewView.surfaceProvider }
        val analysis = ImageAnalysis.Builder()
            .setResolutionSelector(resolution)
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
            .build()
        analysis.setAnalyzer(executor, pipeline)
        try {
            p.unbindAll()
            p.bindToLifecycle(lifecycleOwner, selector, preview, analysis)
        } catch (e: Exception) {
            SafeLog.e("camera bind failed", e); onCameraError("camera_bind_failed")
        }
    }

    fun rebind() {
        try { provider?.unbindAll() } catch (_: Exception) {}
        bind()
    }

    /** Releases everything: call from onDispose/onDestroy. */
    fun stop() {
        watchdog?.cancel()
        try { provider?.unbindAll() } catch (_: Exception) {}
        executor.execute { pipeline.close() }
        executor.shutdown()
    }
}
