package com.tksoft.shogigui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// 局面編集で選んでいるもの: 盤上のマス、持ち駒、ゴミ箱の駒
sealed interface EditSelection {
    data class Square(val pos: Pair<Int, Int>) : EditSelection
    data class Hand(val player: Player, val type: PieceType) : EditSelection
    data class Trash(val index: Int) : EditSelection
}

// 局面編集の状態。ルールに関係なく駒を動かせる。ゴミ箱に捨てた駒は取り出して置き直せる
class PositionEditState(start: KifuNode) {
    var board by mutableStateOf(start.board)
    var senteHand by mutableStateOf(start.senteHand.filterValues { it > 0 })
    var goteHand by mutableStateOf(start.goteHand.filterValues { it > 0 })
    var turn by mutableStateOf(start.currentPlayer)
    val trash = mutableStateListOf<Piece>()
    var selection by mutableStateOf<EditSelection?>(null)
    // 成・不成・逆向きのポップアップを出しているマス
    var popupSquare by mutableStateOf<Pair<Int, Int>?>(null)
    private val startSfen = sfen()

    fun sfen() = boardToSfen(board, turn, senteHand, goteHand)
    val isChanged get() = sfen() != startSfen

    // 盤上で選んでいるマス（盤のハイライト用）
    val selectedSquare get() = (selection as? EditSelection.Square)?.pos
    // 選んでいる持ち駒（持ち駒のハイライト用）
    val selectedHand get() = (selection as? EditSelection.Hand)?.let { Pair(it.player, it.type) }

    private fun handOf(p: Player) = if (p == Player.SENTE) senteHand else goteHand
    private fun setHand(p: Player, h: Map<PieceType, Int>) {
        val cleaned = h.filterValues { it > 0 }
        if (p == Player.SENTE) senteHand = cleaned else goteHand = cleaned
    }
    private fun addToHand(p: Player, t: PieceType) {
        val h = handOf(p); setHand(p, h + (t to (h[t] ?: 0) + 1))
    }
    private fun takeFromHand(p: Player, t: PieceType): Boolean {
        val h = handOf(p); val n = h[t] ?: 0
        if (n <= 0) return false
        setHand(p, h + (t to n - 1)); return true
    }

    // マスをタップした。選んだ駒を空いたマスに置くと、そのマスに成・不成・逆向きのポップアップを出す。
    // 選んでいる駒をもう一度タップしてもポップアップを出す。駒のあるマスをタップするとその駒を選ぶ
    fun onSquareTap(pos: Pair<Int, Int>) {
        popupSquare = null
        val sel = selection
        val occupant = board[pos]
        if (sel is EditSelection.Square && sel.pos == pos) {
            selection = null; popupSquare = pos; return
        }
        if (occupant != null) { selection = EditSelection.Square(pos); return }
        when (sel) {
            null -> {}
            is EditSelection.Square -> board[sel.pos]?.let { p ->
                board = board - sel.pos + (pos to p); popupSquare = pos
            }
            is EditSelection.Hand -> if (takeFromHand(sel.player, sel.type)) {
                board = board + (pos to Piece(sel.type, sel.player)); popupSquare = pos
            }
            is EditSelection.Trash -> trash.getOrNull(sel.index)?.let { p ->
                trash.removeAt(sel.index); board = board + (pos to p); popupSquare = pos
            }
        }
        selection = null
    }

    // 駒台をタップした (type は持ち駒の駒、駒台の空いた所なら null)。選んでいる駒をその駒台へ移す。
    // 何も選んでいなければ、その持ち駒を選ぶ。玉は持ち駒にできない
    fun onHandTap(player: Player, type: PieceType?) {
        popupSquare = null
        when (val sel = selection) {
            null -> if (type != null) selection = EditSelection.Hand(player, type)
            is EditSelection.Square -> {
                board[sel.pos]?.takeIf { it.type != PieceType.KING }?.let { p ->
                    board = board - sel.pos; addToHand(player, p.type)
                }
                selection = null
            }
            is EditSelection.Trash -> {
                trash.getOrNull(sel.index)?.takeIf { it.type != PieceType.KING }?.let { p ->
                    trash.removeAt(sel.index); addToHand(player, p.type)
                }
                selection = null
            }
            is EditSelection.Hand -> selection = when {
                sel.player != player -> { if (takeFromHand(sel.player, sel.type)) addToHand(player, sel.type); null }
                type != null && type != sel.type -> EditSelection.Hand(player, type)
                else -> null
            }
        }
    }

    // ゴミ箱をタップした。選んでいる駒を捨てる。何も選んでいなければ true を返す（捨てた駒の一覧を開く）
    fun onTrashTap(): Boolean {
        popupSquare = null
        when (val sel = selection) {
            null -> return trash.isNotEmpty()
            is EditSelection.Square -> board[sel.pos]?.let { trash.add(it); board = board - sel.pos }
            is EditSelection.Hand -> if (takeFromHand(sel.player, sel.type)) trash.add(Piece(sel.type, sel.player))
            is EditSelection.Trash -> {}
        }
        selection = null
        return false
    }

    fun setPromoted(pos: Pair<Int, Int>, promoted: Boolean) {
        val p = board[pos] ?: return
        if (p.type.promotedLabel != null) board = board + (pos to p.copy(isPromoted = promoted))
    }

    fun flipOwner(pos: Pair<Int, Int>) {
        val p = board[pos] ?: return
        board = board + (pos to p.copy(owner = if (p.owner == Player.SENTE) Player.GOTE else Player.SENTE))
    }

    // 平手の初期配置に戻す
    fun resetToInitial() {
        board = createInitialBoard(); senteHand = emptyMap(); goteHand = emptyMap()
        trash.clear(); turn = Player.SENTE; selection = null; popupSquare = null
    }

    // 盤上と駒台の駒をすべてゴミ箱へ入れる（そこから並べていく）
    fun clearAll() {
        board.values.forEach { trash.add(it) }
        senteHand.forEach { (t, n) -> repeat(n) { trash.add(Piece(t, Player.SENTE)) } }
        goteHand.forEach { (t, n) -> repeat(n) { trash.add(Piece(t, Player.GOTE)) } }
        board = emptyMap(); senteHand = emptyMap(); goteHand = emptyMap()
        selection = null; popupSquare = null
    }

    fun toRootNode(): KifuNode = KifuNode(board, senteHand, goteHand, turn)
}

// 盤のマス (row, col) の画面 (ウィンドウ) 上の範囲。盤を 180° 回して表示していても正しい範囲になる
private fun squareRectInWindow(coords: LayoutCoordinates, pos: Pair<Int, Int>): Rect {
    val w = coords.size.width / 9f
    val h = coords.size.height / 9f
    val a = coords.localToWindow(Offset(pos.second * w, pos.first * h))
    val b = coords.localToWindow(Offset((pos.second + 1) * w, (pos.first + 1) * h))
    return Rect(min(a.x, b.x), min(a.y, b.y), max(a.x, b.x), max(a.y, b.y))
}

// 指定した範囲 (マス) の右隣りにポップアップを置く。右に入らなければ左隣り
private class BesideRectPositionProvider(val rect: Rect, val gap: Int) : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
        var x = rect.right.roundToInt() + gap
        if (x + popupContentSize.width > windowSize.width) x = rect.left.roundToInt() - gap - popupContentSize.width
        x = x.coerceIn(0, max(0, windowSize.width - popupContentSize.width))
        val y = (rect.center.y - popupContentSize.height / 2f).roundToInt()
            .coerceIn(0, max(0, windowSize.height - popupContentSize.height))
        return IntOffset(x, y)
    }
}

// ボタンの上に (入らなければ下に) ポップアップを置く
private class AboveAnchorPositionProvider(val gap: Int) : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
        var y = anchorBounds.top - gap - popupContentSize.height
        if (y < 0) y = anchorBounds.bottom + gap
        val x = anchorBounds.left.coerceIn(0, max(0, windowSize.width - popupContentSize.width))
        return IntOffset(x, y.coerceIn(0, max(0, windowSize.height - popupContentSize.height)))
    }
}

// 開くときにバネで弾むように拡大して出す (M3 Expressive の空間的な動き)
@Composable
private fun SpringPopupContent(content: @Composable () -> Unit) {
    val visible = remember { MutableTransitionState(false).apply { targetState = true } }
    AnimatedVisibility(
        visibleState = visible,
        enter = scaleIn(spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium), initialScale = 0.6f) + fadeIn(),
        exit = scaleOut() + fadeOut()
    ) { content() }
}

// 駒の右隣りに出す「成・不成・逆向き」のポップアップ。操作しても閉じず、外側をタップすると閉じる
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun EditPiecePopup(state: PositionEditState, boardCoords: LayoutCoordinates?) {
    val pos = state.popupSquare ?: return
    val piece = state.board[pos] ?: return
    val coords = boardCoords?.takeIf { it.isAttached } ?: return
    val rect = squareRectInWindow(coords, pos)
    val gap = with(LocalDensity.current) { 6.dp.roundToPx() }
    Popup(
        popupPositionProvider = remember(rect, gap) { BesideRectPositionProvider(rect, gap) },
        onDismissRequest = { state.popupSquare = null },
        properties = PopupProperties(focusable = true)
    ) {
        SpringPopupContent {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                shadowElevation = 6.dp,
                modifier = Modifier.padding(8.dp)
            ) {
                Row(
                    modifier = Modifier.padding(6.dp),
                    horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val canPromote = piece.type.promotedLabel != null
                    ToggleButton(
                        checked = canPromote && piece.isPromoted,
                        onCheckedChange = { state.setPromoted(pos, true) },
                        enabled = canPromote,
                        shapes = ButtonGroupDefaults.connectedLeadingButtonShapes()
                    ) { Text(stringResource(R.string.edit_promote)) }
                    ToggleButton(
                        checked = canPromote && !piece.isPromoted,
                        onCheckedChange = { state.setPromoted(pos, false) },
                        enabled = canPromote,
                        shapes = ButtonGroupDefaults.connectedMiddleButtonShapes()
                    ) { Text(stringResource(R.string.edit_unpromote)) }
                    ToggleButton(
                        checked = false,
                        onCheckedChange = { state.flipOwner(pos) },
                        shapes = ButtonGroupDefaults.connectedTrailingButtonShapes()
                    ) {
                        Icon(Icons.Outlined.SwapVert, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.edit_reverse))
                    }
                }
            }
        }
    }
}

// 盤の外に置くゴミ箱。駒を選んでからタップすると捨てる。何も選ばずにタップすると、捨てた駒の一覧を出し、
// 選んだ駒を盤 (空いたマス) か駒台に置き直せる
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TrashButton(state: PositionEditState, modifier: Modifier = Modifier) {
    var showList by remember { mutableStateOf(false) }
    val sel = state.selection
    val held = (sel as? EditSelection.Trash)?.let { state.trash.getOrNull(it.index) }
    // 駒を選んでいる間は捨てられることが分かるよう、ゴミ箱を目立たせて少し大きくする
    val armed = sel is EditSelection.Square || sel is EditSelection.Hand
    val container by animateColorAsState(
        when {
            armed -> MaterialTheme.colorScheme.errorContainer
            held != null -> pieceSelectionColor()
            else -> MaterialTheme.colorScheme.surfaceContainerLowest
        }, label = "trashColor"
    )
    val scale by animateFloatAsState(
        if (armed) 1.12f else 1f,
        spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium), label = "trashScale"
    )
    Box(modifier = modifier) {
        BadgedBox(badge = { if (state.trash.isNotEmpty()) Badge { Text(state.trash.size.toString()) } }) {
            Surface(
                onClick = { if (state.onTrashTap()) showList = true },
                shape = CircleShape,
                color = container,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                shadowElevation = 1.dp,
                modifier = Modifier.size(48.dp).scale(scale)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    if (held != null) PieceView(held, fontSize = 20.sp)
                    else Icon(Icons.Outlined.Delete, stringResource(R.string.edit_trash),
                        tint = if (armed) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurface)
                }
            }
        }
        if (showList) {
            val gap = with(LocalDensity.current) { 8.dp.roundToPx() }
            Popup(
                popupPositionProvider = remember(gap) { AboveAnchorPositionProvider(gap) },
                onDismissRequest = { showList = false },
                properties = PopupProperties(focusable = true)
            ) {
                SpringPopupContent {
                    Surface(
                        shape = MaterialTheme.shapes.extraLarge,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shadowElevation = 6.dp,
                        modifier = Modifier.padding(8.dp).widthIn(max = 320.dp)
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text(stringResource(R.string.edit_trash_restore), style = MaterialTheme.typography.titleSmall,
                                modifier = Modifier.padding(start = 4.dp, bottom = 8.dp))
                            // 同じ駒 (種類・成り・向き) はまとめて枚数を出す
                            val groups = state.trash.withIndex().groupBy { it.value }.entries
                                .sortedWith(compareBy({ it.key.owner }, { it.key.type.ordinal }, { it.key.isPromoted }))
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                groups.forEach { (piece, items) ->
                                    Surface(
                                        onClick = {
                                            state.selection = EditSelection.Trash(items.first().index)
                                            showList = false
                                        },
                                        shape = MaterialTheme.shapes.medium,
                                        color = MaterialTheme.colorScheme.surfaceContainerLowest,
                                        modifier = Modifier.size(44.dp, 48.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            PieceView(piece, fontSize = 20.sp)
                                            if (items.size > 1) Text(
                                                items.size.toString(), fontSize = 11.sp, fontWeight = FontWeight.Bold,
                                                modifier = Modifier.align(Alignment.TopEnd).padding(end = 3.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

// 局面編集中に、形勢グラフとボタンの代わりに出す欄。手番の切り替え・平手に戻す・盤を空にする・完了
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun PositionEditPanel(state: PositionEditState, onDone: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.edit_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            // 手番 (つながったボタンのグループ)
            Row(horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)) {
                ToggleButton(
                    checked = state.turn == Player.SENTE,
                    onCheckedChange = { state.turn = Player.SENTE },
                    shapes = ButtonGroupDefaults.connectedLeadingButtonShapes()
                ) { Text(stringResource(R.string.edit_sente_turn)) }
                ToggleButton(
                    checked = state.turn == Player.GOTE,
                    onCheckedChange = { state.turn = Player.GOTE },
                    shapes = ButtonGroupDefaults.connectedTrailingButtonShapes()
                ) { Text(stringResource(R.string.edit_gote_turn)) }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            FilledTonalButton(onClick = { state.resetToInitial() }, modifier = Modifier.weight(1f).height(48.dp), contentPadding = PaddingValues(horizontal = 10.dp)) {
                Icon(Icons.Outlined.RestartAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.edit_initial), maxLines = 1)
            }
            FilledTonalButton(onClick = { state.clearAll() }, modifier = Modifier.weight(1f).height(48.dp), contentPadding = PaddingValues(horizontal = 10.dp)) {
                Icon(Icons.Outlined.DeleteSweep, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.edit_clear), maxLines = 1)
            }
            Button(onClick = onDone, modifier = Modifier.weight(1f).height(48.dp), contentPadding = PaddingValues(horizontal = 10.dp)) {
                Icon(Icons.Outlined.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.edit_done), maxLines = 1)
            }
        }
    }
}
