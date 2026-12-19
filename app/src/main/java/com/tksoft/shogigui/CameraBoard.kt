package com.tksoft.shogigui

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.PointF
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import java.util.concurrent.Executors

// カメラで盤を写す画面。映像の中から盤の枠をその場で探して重ねて見せ、シャッターで撮った写真と枠を返す
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun CameraBoardScreen(
    onCaptured: (bitmap: Bitmap, corners: List<PointF>) -> Unit,
    onCancel: () -> Unit,
    // 前に使ったときの拡大率。戻ってきたときに同じ拡大で始める
    zoom: Float = 1f,
    onZoomChanged: (Float) -> Unit = {},
) {
    val context = LocalContext.current
    var granted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        granted = ok
        if (!ok) onCancel()
    }
    LaunchedEffect(Unit) { if (!granted) permission.launch(Manifest.permission.CAMERA) }

    Column(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding()) {
        Text(
            stringResource(R.string.camera_hint), color = Color.White,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.fillMaxWidth().padding(16.dp)
        )
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            if (granted) CameraWithGrid(onCaptured, zoom, onZoomChanged)
        }
        Row(
            Modifier.fillMaxWidth().padding(16.dp),
            horizontalArrangement = Arrangement.Center
        ) {
            OutlinedButton(onClick = onCancel, modifier = Modifier.height(56.dp),
                colors = androidx.compose.material3.ButtonDefaults.outlinedButtonColors(contentColor = Color.White)) {
                Icon(Icons.Outlined.Close, contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.dialog_cancel))
            }
        }
    }
}

// 映像の縦横比 (縦長に持ったとき 3:4) にそろえたプレビューと、見つけた枠
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun CameraWithGrid(onCaptured: (Bitmap, List<PointF>) -> Unit, zoom: Float, onZoomChanged: (Float) -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    // 見つけた枠の四隅 (映像の幅・高さに対する 0..1 の位置)。見つからなければ null
    var grid by remember { mutableStateOf<List<PointF>?>(null) }
    var busy by remember { mutableStateOf(false) }
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
    val ratio = remember {
        ResolutionSelector.Builder().setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY).build()
    }
    val controller = remember {
        LifecycleCameraController(context).apply {
            setEnabledUseCases(CameraController.IMAGE_CAPTURE or CameraController.IMAGE_ANALYSIS)
            previewResolutionSelector = ratio
            imageCaptureResolutionSelector = ratio
            imageAnalysisResolutionSelector = ratio
            imageAnalysisBackpressureStrategy = androidx.camera.core.ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST
            setImageAnalysisAnalyzer(analysisExecutor) { image ->
                // 古い映像は捨てて、最新の 1 枚だけ盤を探す (小さく縮めて探すので速い)
                val bmp = image.toUprightBitmap()
                image.close()
                val found = TiltedBoardLocator.find(bmp, maxSide = 480) ?: BoardLocator.find(bmp, maxSide = 480)
                grid = found?.map { PointF(it.x / bmp.width, it.y / bmp.height) }
            }
        }
    }
    DisposableEffect(lifecycleOwner) {
        controller.bindToLifecycle(lifecycleOwner)
        // カメラの準備ができたら前の拡大率に戻し、それからは指で拡大するたびに覚えておく
        controller.initializationFuture.addListener({
            if (zoom > 1f) controller.setZoomRatio(zoom)
            controller.zoomState.observe(lifecycleOwner) { onZoomChanged(it.zoomRatio) }
        }, ContextCompat.getMainExecutor(context))
        onDispose { controller.zoomState.removeObservers(lifecycleOwner); controller.unbind(); analysisExecutor.shutdown() }
    }

    Box(Modifier.fillMaxWidth().aspectRatio(3f / 4f)) {
        AndroidView(
            factory = { ctx ->
                PreviewView(ctx).apply {
                    scaleType = PreviewView.ScaleType.FIT_CENTER
                    this.controller = controller
                }
            },
            modifier = Modifier.fillMaxSize()
        )
        val color = MaterialTheme.colorScheme.primary
        Canvas(Modifier.fillMaxSize()) {
            val g = grid ?: return@Canvas
            val p = g.map { Offset(it.x * size.width, it.y * size.height) }
            fun lerp(a: Offset, b: Offset, t: Float) = a + (b - a) * t
            // 9x9 のマス目を四隅から描く
            for (i in 0..9) {
                val t = i / 9f
                val w = if (i == 0 || i == 9) 3.dp.toPx() else 1.dp.toPx()
                drawLine(color, lerp(p[0], p[1], t), lerp(p[3], p[2], t), w)
                drawLine(color, lerp(p[0], p[3], t), lerp(p[1], p[2], t), w)
            }
            val outline = Path().apply { moveTo(p[0].x, p[0].y); p.drop(1).forEach { lineTo(it.x, it.y) }; close() }
            drawPath(outline, color.copy(alpha = 0.15f))
            drawPath(outline, color, style = Stroke(3.dp.toPx()))
        }
        // シャッター。枠が見つかっているときは目立つ色になる
        Button(
            onClick = {
                busy = true
                controller.takePicture(ContextCompat.getMainExecutor(context), object : ImageCapture.OnImageCapturedCallback() {
                    override fun onCaptureSuccess(image: ImageProxy) {
                        val raw = image.toUprightBitmap()
                        image.close()
                        // 大きすぎる写真は長い辺 2000px までに縮める (読み取りにはそれで十分)
                        val s = minOf(1f, 2000f / maxOf(raw.width, raw.height))
                        val bmp = if (s < 1f) Bitmap.createScaledBitmap(raw, (raw.width * s).toInt(), (raw.height * s).toInt(), true) else raw
                        // 撮った写真でもう一度探す。見つからなければ、直前の映像で見つけた枠を使う
                        val corners = TiltedBoardLocator.find(bmp) ?: BoardLocator.find(bmp)
                            ?: grid?.map { PointF(it.x * bmp.width, it.y * bmp.height) }
                            ?: BoardLocator.locate(bmp)
                        busy = false
                        onCaptured(bmp, corners)
                    }
                    override fun onError(exception: ImageCaptureException) { busy = false }
                })
            },
            enabled = !busy,
            modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp).size(72.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)
        ) {
            if (busy) LoadingIndicator(Modifier.size(32.dp))
            else Icon(Icons.Outlined.CameraAlt, contentDescription = stringResource(R.string.camera_shutter), modifier = Modifier.size(32.dp))
        }
    }
}

// カメラの画像を、画面で見たとおりの向き (縦長に持てば縦長) の Bitmap にする
private fun ImageProxy.toUprightBitmap(): Bitmap {
    val bmp = toBitmap()
    val deg = imageInfo.rotationDegrees
    if (deg == 0) return bmp
    val m = android.graphics.Matrix().apply { postRotate(deg.toFloat()) }
    return Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
}
