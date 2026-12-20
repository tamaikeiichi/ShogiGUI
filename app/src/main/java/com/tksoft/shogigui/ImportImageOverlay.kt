package com.tksoft.shogigui

import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.PointF
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

// 画像から読み取った局面を直すときに、元の画像 (盤のまわり) を切り出しておく
object ImportImageCrop {
    // 盤の四隅のまわりを、持ち駒や対局者名が入るよう少し広めに切り出す。
    // rotate なら 180° 回す (後手から見た画像や、裏返した盤を、画面の盤と同じ向きにする)
    fun crop(bitmap: Bitmap, corners: List<PointF>, rotate: Boolean): Bitmap? {
        if (corners.size != 4) return null
        val l = corners.minOf { it.x }; val r = corners.maxOf { it.x }
        val t = corners.minOf { it.y }; val b = corners.maxOf { it.y }
        val cell = maxOf(r - l, b - t) / 9
        if (cell < 2) return null
        val x0 = (l - 2.5f * cell).coerceIn(0f, bitmap.width - 1f).toInt()
        val x1 = (r + 2.5f * cell).coerceIn(x0 + 1f, bitmap.width.toFloat()).toInt()
        val y0 = (t - 1.5f * cell).coerceIn(0f, bitmap.height - 1f).toInt()
        val y1 = (b + 1.5f * cell).coerceIn(y0 + 1f, bitmap.height.toFloat()).toInt()
        val m = Matrix().apply { if (rotate) postRotate(180f) }
        return runCatching { Bitmap.createBitmap(bitmap, x0, y0, x1 - x0, y1 - y0, m, true) }.getOrNull()
    }
}

// 元の画像を半透明の小窓で盤の上に重ねる。1 本指で動かし、ピンチで拡大・縮小し、× で閉じる
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ImportImageOverlay(image: Bitmap, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val density = LocalDensity.current
    val img = remember(image) { image.asImageBitmap() }
    var dx by remember { mutableFloatStateOf(0f) }
    var dy by remember { mutableFloatStateOf(0f) }
    // 窓の幅 (画面の幅に対する割合)。最初は 4 割
    var frac by remember { mutableFloatStateOf(0.4f) }
    BoxWithConstraints(modifier) {
        val boxWPx = with(density) { maxWidth.toPx() }; val boxHPx = with(density) { maxHeight.toPx() }
        val aspect = image.width.toFloat() / image.height
        // 窓の幅は画面の幅の 2 割から、画面に収まる大きさまで
        val maxFrac = minOf(0.95f, boxHPx * 0.9f * aspect / boxWPx)
        fun widthPx(f: Float) = boxWPx * f.coerceIn(minOf(0.2f, maxFrac), maxFrac)
        val wPx = widthPx(frac)
        Surface(
            shape = MaterialTheme.shapes.large,
            shadowElevation = 8.dp,
            tonalElevation = 3.dp,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 56.dp, end = 12.dp)
                .offset { IntOffset(dx.roundToInt(), dy.roundToInt()) }
                .size(with(density) { wPx.toDp() }, with(density) { (wPx / aspect).toDp() })
                .alpha(0.8f)  // 下の盤も透けて見えるように
                .pointerInput(boxWPx, boxHPx, aspect) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        // 拡大・縮小は窓の真ん中を中心にする (窓は右上を基準に置いているので、その分ずらす)
                        val oldW = widthPx(frac)
                        frac = (frac * zoom).coerceIn(minOf(0.2f, maxFrac), maxFrac)
                        val newW = widthPx(frac)
                        val keep = 48.dp.toPx()
                        // 窓が画面の外へ出きらないよう、少なくとも 48dp は画面に残す
                        dx = (dx + pan.x + (newW - oldW) / 2).coerceIn(-(boxWPx - keep), (newW - keep).coerceAtLeast(0f))
                        dy = (dy + pan.y - (newW - oldW) / aspect / 2).coerceIn(-(56.dp.toPx() + newW / aspect - keep), boxHPx - keep)
                    }
                }
        ) {
            Box {
                Image(img, contentDescription = stringResource(R.string.edit_source_image), contentScale = ContentScale.FillBounds, modifier = Modifier.fillMaxSize())
                FilledTonalIconButton(
                    onClick = onClose,
                    modifier = Modifier.align(Alignment.TopEnd).padding(4.dp).size(IconButtonDefaults.extraSmallContainerSize())
                ) { Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.edit_hide_source_image), modifier = Modifier.size(IconButtonDefaults.extraSmallIconSize)) }
            }
        }
    }
}
