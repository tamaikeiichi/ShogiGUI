package com.tksoft.shogigui

import android.graphics.Bitmap
import android.graphics.PointF
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.magnifier
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DocumentScanner
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlin.math.hypot

// 画像から局面を読み込む画面。画像の上に盤の枠 (9x9 のマス目) を重ねて見せ、四隅の丸を指で動かして盤に合わせてから読み取る
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun BoardImportScreen(
    bitmap: Bitmap,
    initialCorners: List<PointF>,
    busy: Boolean,
    onRecognize: (corners: List<PointF>, fromGote: Boolean) -> Unit,
    initialFromGote: Boolean = false,
    onCancel: () -> Unit,
) {
    val corners = remember(bitmap) { mutableStateListOf(*initialCorners.map { Offset(it.x, it.y) }.toTypedArray()) }
    var fromGote by remember { mutableStateOf(initialFromGote) }
    val image = remember(bitmap) { bitmap.asImageBitmap() }
    Surface(color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            Text(stringResource(R.string.import_title), style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(start = 24.dp, top = 16.dp, end = 24.dp))
            Text(stringResource(R.string.import_hint), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                // 画像を画面に収まるように縮めて置く。画像の座標と画面の座標を行き来する
                val density = LocalDensity.current
                val boxW = with(density) { maxWidth.toPx() }
                val boxH = with(density) { maxHeight.toPx() }
                val k = minOf(boxW / bitmap.width, boxH / bitmap.height)
                val ox = (boxW - bitmap.width * k) / 2
                val oy = (boxH - bitmap.height * k) / 2
                fun toScreen(p: Offset) = Offset(ox + p.x * k, oy + p.y * k)
                Image(image, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                val frame = MaterialTheme.colorScheme.primary
                val handle = MaterialTheme.colorScheme.primaryContainer
                var dragging by remember { mutableStateOf(-1) }
                // 角をつかんでいる間は、指で隠れる所を拡大鏡で指の上に大きく見せる
                val loupeOffset = with(density) { 96.dp.toPx() }
                Canvas(
                    Modifier.fillMaxSize()
                        .magnifier(
                            sourceCenter = { if (dragging >= 0) toScreen(corners[dragging]) else Offset.Unspecified },
                            magnifierCenter = { if (dragging >= 0) toScreen(corners[dragging]) - Offset(0f, loupeOffset) else Offset.Unspecified },
                            zoom = 2.5f,
                            size = androidx.compose.ui.unit.DpSize(120.dp, 120.dp),
                            cornerRadius = 60.dp,
                        )
                        .pointerInput(bitmap, k) {
                        detectDragGestures(
                            onDragStart = { start ->
                                // 一番近い角をつかむ
                                val i = corners.indices.minBy { val s = toScreen(corners[it]); hypot(s.x - start.x, s.y - start.y) }
                                val s = toScreen(corners[i])
                                dragging = if (hypot(s.x - start.x, s.y - start.y) < 48.dp.toPx()) i else -1
                            },
                            onDragEnd = { dragging = -1 },
                            onDragCancel = { dragging = -1 },
                        ) { change, amount ->
                            if (dragging >= 0) {
                                change.consume()
                                val p = corners[dragging]
                                corners[dragging] = Offset(
                                    (p.x + amount.x / k).coerceIn(0f, bitmap.width.toFloat()),
                                    (p.y + amount.y / k).coerceIn(0f, bitmap.height.toFloat()))
                            }
                        }
                    }
                ) {
                    val c = corners.map { toScreen(it) }
                    // 四隅の間を割って、マス目を描く
                    fun lerp(a: Offset, b: Offset, t: Float) = Offset(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t)
                    for (i in 0..9) {
                        val t = i / 9f
                        val w = if (i == 0 || i == 9) 3.dp.toPx() else 1.dp.toPx()
                        drawLine(frame, lerp(c[0], c[3], t), lerp(c[1], c[2], t), w)
                        drawLine(frame, lerp(c[0], c[1], t), lerp(c[3], c[2], t), w)
                    }
                    c.forEachIndexed { i, p ->
                        if (i == dragging) {
                            // つかんでいる角は、拡大鏡で下が見えるよう中を抜いた輪と十字にする
                            val r = 16.dp.toPx()
                            drawCircle(frame, r, p, style = Stroke(2.dp.toPx()))
                            val t = 1.dp.toPx()
                            drawLine(frame, p - Offset(r, 0f), p + Offset(r, 0f), t)
                            drawLine(frame, p - Offset(0f, r), p + Offset(0f, r), t)
                        } else {
                            val r = 12.dp.toPx()
                            drawCircle(handle, r, p)
                            drawCircle(frame, r, p, style = Stroke(3.dp.toPx()))
                        }
                    }
                }
            }
            // 盤が後手から見た向き (9筋が右) で写っているとき
            ToggleButton(checked = fromGote, onCheckedChange = { fromGote = it }, enabled = !busy,
                modifier = Modifier.align(Alignment.CenterHorizontally).height(48.dp)) {
                Icon(Icons.Outlined.SwapVert, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.import_from_gote), maxLines = 1)
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(onClick = onCancel, enabled = !busy, modifier = Modifier.weight(1f).height(56.dp)) {
                    Icon(Icons.Outlined.Close, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.dialog_cancel), maxLines = 1)
                }
                Button(onClick = { onRecognize(corners.map { PointF(it.x, it.y) }, fromGote) }, enabled = !busy, modifier = Modifier.weight(1f).height(56.dp)) {
                    if (busy) LoadingIndicator(Modifier.size(24.dp))
                    else Icon(Icons.Outlined.DocumentScanner, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.import_recognize), maxLines = 1)
                }
            }
        }
    }
}

// 後手から見た向きで写っていた盤を、先手から見た向きに直す (盤を 180° 回し、駒の持ち主も入れ替える)
fun RecognizedBoard.rotated(): RecognizedBoard = RecognizedBoard(
    board.entries.associate { (pos, p) ->
        Pair(8 - pos.first, 8 - pos.second) to p.copy(owner = if (p.owner == Player.SENTE) Player.GOTE else Player.SENTE)
    },
    Array(9) { r -> FloatArray(9) { c -> confidence[8 - r][8 - c] } },
    tsume,
    guesses.entries.associate { (pos, p) ->
        Pair(8 - pos.first, 8 - pos.second) to p.copy(owner = if (p.owner == Player.SENTE) Player.GOTE else Player.SENTE)
    },
    senteHand = goteHand,
    goteHand = senteHand,
    senteName = goteName,
    goteName = senteName,
)
