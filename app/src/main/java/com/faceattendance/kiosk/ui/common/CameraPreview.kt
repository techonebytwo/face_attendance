package com.faceattendance.kiosk.ui.common

import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.faceattendance.kiosk.camera.CameraController
import com.faceattendance.kiosk.camera.FramePipeline

/**
 * Front-camera preview bound to the composition's lifecycle. The pipeline and controller are created on
 * entry and fully released (camera unbound, detector closed, buffers dropped) on dispose.
 */
@Composable
fun CameraPreview(
    pipelineFactory: () -> FramePipeline,
    watchdogMs: () -> Long,
    onController: (CameraController?) -> Unit = {},
    onError: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val previewView = remember { PreviewView(context).apply { scaleType = PreviewView.ScaleType.FILL_CENTER } }
    DisposableEffect(owner) {
        val controller = CameraController(context, owner, previewView, pipelineFactory(), watchdogMs, onError)
        controller.start(scope)
        onController(controller)
        onDispose { onController(null); controller.stop() }
    }
    AndroidView(factory = { previewView }, modifier = modifier.fillMaxSize())
}

/** Dims everything outside a face-sized oval and draws the oval in [color]. */
@Composable
fun OvalGuide(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.fillMaxSize()) {
        val w = size.width * 0.62f
        val h = (w * 1.3f).coerceAtMost(size.height * 0.62f)
        val topLeft = Offset((size.width - w) / 2, (size.height - h) / 2.3f)
        val oval = Path().apply { addOval(androidx.compose.ui.geometry.Rect(topLeft, Size(w, h))) }
        clipPath(oval, clipOp = ClipOp.Difference) { drawRect(Color.Black.copy(alpha = 0.55f)) }
        drawOval(color, topLeft, Size(w, h), style = Stroke(width = 8f))
    }
}
