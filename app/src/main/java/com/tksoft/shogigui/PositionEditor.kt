package com.tksoft.shogigui

import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.graphicsLayer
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
import androidx.compose.foundation.layout.IntrinsicSize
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material3.OutlinedButton
import androidx.compose.material.icons.outlined.Crop
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Delete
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
import androidx.compose.material3.ToggleButtonShapes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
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
class PositionEditState(val start: KifuNode, recognized: RecognizedBoard? = null) {
    var board by mutableStateOf(start.board)
    var senteHand by mutableStateOf(start.senteHand.filterValues { it > 0 })
    var goteHand by mutableStateOf(start.goteHand.filterValues { it > 0 })
    var turn by mutableStateOf(start.currentPlayer)
    val trash = mutableStateListOf<Piece>()
    var selection by mutableStateOf<EditSelection?>(null)
    // 成・不成・逆向きのポップアップを出しているマス
    var popupSquare by mutableStateOf<Pair<Int, Int>?>(null)
    private val startSfen = sfen()
    // 画像から読み取った局面を編集しているか。そのときは完了すると、今の棋譜とは別の新しい棋譜になる
    val fromImage = recognized != null
    // 詰将棋として読んだか (学習用の見本に残す)
    val tsume = recognized?.tsume == true
    // 読み取った直後の局面 (学習用の見本に、直した局面と並べて残す)
    var recognizedSfen: String? = null
        private set
    // 画像から読み取った対局者名。完了すると新しい棋譜の名前になる
    var senteName by mutableStateOf(recognized?.senteName)
    var goteName by mutableStateOf(recognized?.goteName)
    // 読み取りに自信がなく、見直してほしいマス。そのマスを触ると印を消す
    val uncertain = mutableStateListOf<Pair<Int, Int>>()
    // 「?」のマスに半透明で見せる駒の候補。タップするとゴミ箱 (詰将棋なら後手の持ち駒) から取って置く
    val guesses = mutableStateMapOf<Pair<Int, Int>, Piece>()
    // 盤に見せる、いま動いた駒のアニメーション (盤の中の移動・入れ替え、盤の外から置いた駒)
    var motion by mutableStateOf<BoardMotion?>(null)
        private set
    private fun animate(vararg moves: PieceMotion, exits: List<ExitMotion> = emptyList()) {
        motion = BoardMotion(nextMotionId(), moves.toList(), exits)
    }

    init {
        if (recognized != null) {
            board = recognized.board; senteHand = emptyMap(); goteHand = emptyMap(); turn = Player.SENTE
            val missing = BoardRecognizer.missingPieces(recognized.board).toMutableList()
            // 読み取った持ち駒を、盤上にない駒の中から駒台へ置く (多すぎる分は捨てる)
            fun take(hand: Map<PieceType, Int>): Map<PieceType, Int> = hand.mapValues { (type, n) ->
                var got = 0
                repeat(n) { val i = missing.indexOfFirst { it.type == type }; if (i >= 0) { missing.removeAt(i); got++ } }
                got
            }.filterValues { it > 0 }
            senteHand = take(recognized.senteHand)
            goteHand = take(recognized.goteHand)
            if (recognized.tsume) {
                // 詰将棋: 盤上にない駒は全部後手の持ち駒 (先手の持ち駒は、そこから先手の駒台へ移す)
                missing.filter { it.type != PieceType.KING }.forEach { goteHand = goteHand + (it.type to (goteHand[it.type] ?: 0) + 1) }
            } else {
                // 盤上にない駒は、持ち駒かどうか分からないのでゴミ箱に入れておく (駒台へ置ける)
                trash.addAll(missing)
            }
            uncertain.addAll(recognized.uncertainSquares())
            guesses.putAll(recognized.guesses)
            recognizedSfen = sfen()
        } else {
            // 盤にも駒台にもない駒 (ゴミ箱に入れたまま完了した駒など) は、ゴミ箱に入れておく
            val missing = BoardRecognizer.missingPieces(board).toMutableList()
            for (hand in listOf(senteHand, goteHand)) for ((type, n) in hand) {
                repeat(n) { val i = missing.indexOfFirst { it.type == type }; if (i >= 0) missing.removeAt(i) }
            }
            trash.addAll(missing)
        }
    }

    // 元に戻すための、編集前の局面の履歴。上限なしで、最初の局面までいくらでも戻せる
    private data class Snapshot(
        val board: Map<Pair<Int, Int>, Piece>, val senteHand: Map<PieceType, Int>,
        val goteHand: Map<PieceType, Int>, val turn: Player, val trash: List<Piece>
    )
    private val undoStack = mutableStateListOf<Snapshot>()
    val canUndo get() = undoStack.isNotEmpty()
    private fun snapshot() = Snapshot(board, senteHand, goteHand, turn, trash.toList())

    // 局面を変える操作をまとめる。何か変わったときだけ、変わる前の局面を履歴に積む
    private inline fun <T> recording(block: () -> T): T {
        val before = snapshot()
        val result = block()
        if (snapshot() != before) undoStack.add(before)
        return result
    }

    // 1つ前の局面に戻す
    fun undo() {
        val s = undoStack.removeLastOrNull() ?: return
        board = s.board; senteHand = s.senteHand; goteHand = s.goteHand; turn = s.turn
        trash.clear(); trash.addAll(s.trash)
        selection = null; popupSquare = null
    }

    fun changeTurn(p: Player) = recording { turn = p }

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
    // 選んでいる駒をもう一度タップしてもポップアップを出す。駒のあるマスをタップするとその駒を選び、
    // 駒を選んでいるときに別の駒をタップすると入れ替える
    fun onSquareTap(pos: Pair<Int, Int>) = recording {
        popupSquare = null
        uncertain.remove(pos)
        val guess = guesses.remove(pos)
        val sel = selection
        val occupant = board[pos]
        // 何も選ばずに候補の駒のマスをタップしたら、その駒を置く (ゴミ箱か後手の持ち駒から取る)
        if (guess != null && occupant == null && sel == null) {
            val i = trash.indexOfFirst { it.type == guess.type }
            val taken = if (i >= 0) { trash.removeAt(i); true } else takeFromHand(Player.GOTE, guess.type)
            if (taken) {
                board = board + (pos to guess)
                animate(PieceMotion(null, pos, guess, source = if (i >= 0) MotionSource.Trash else MotionSource.Hand(Player.GOTE)))
                return@recording
            }
        }
        if (sel is EditSelection.Square && sel.pos == pos) {
            selection = null; popupSquare = pos; return@recording
        }
        if (occupant != null) {
            // 駒を選んでいるときに別の駒をタップしたら、2 つを入れ替える。
            // 持ち駒やゴミ箱の駒を選んでいたら、タップした駒はその駒台やゴミ箱へ移る (玉は駒台へ置けないので選び直す)
            when (sel) {
                is EditSelection.Square -> board[sel.pos]?.let { p ->
                    board = board + (sel.pos to occupant) + (pos to p)
                    // 2 枚が 1 つの楕円の半分ずつを通って入れ替わる
                    animate(PieceMotion(sel.pos, pos, p, arc = true), PieceMotion(pos, sel.pos, occupant, arc = true))
                    selection = null; return@recording
                }
                is EditSelection.Hand -> if (occupant.type != PieceType.KING && takeFromHand(sel.player, sel.type)) {
                    addToHand(sel.player, occupant.type)
                    board = board + (pos to Piece(sel.type, sel.player))
                    animate(PieceMotion(null, pos, Piece(sel.type, sel.player), source = MotionSource.Hand(sel.player)),
                        exits = listOf(ExitMotion(pos, null, Piece(occupant.type, sel.player), MotionSource.Hand(sel.player))))
                    selection = null; popupSquare = pos; return@recording
                }
                is EditSelection.Trash -> trash.getOrNull(sel.index)?.let { p ->
                    trash[sel.index] = occupant
                    board = board + (pos to p)
                    animate(PieceMotion(null, pos, p, source = MotionSource.Trash),
                        exits = listOf(ExitMotion(pos, null, occupant, MotionSource.Trash)))
                    selection = null; popupSquare = pos; return@recording
                }
                null -> {}
            }
            selection = EditSelection.Square(pos); return@recording
        }
        when (sel) {
            null -> {}
            is EditSelection.Square -> board[sel.pos]?.let { p ->
                board = board - sel.pos + (pos to p); popupSquare = pos
                animate(PieceMotion(sel.pos, pos, p))
            }
            is EditSelection.Hand -> if (takeFromHand(sel.player, sel.type)) {
                board = board + (pos to Piece(sel.type, sel.player)); popupSquare = pos
                animate(PieceMotion(null, pos, Piece(sel.type, sel.player), source = MotionSource.Hand(sel.player)))
            }
            is EditSelection.Trash -> trash.getOrNull(sel.index)?.let { p ->
                trash.removeAt(sel.index); board = board + (pos to p); popupSquare = pos
                animate(PieceMotion(null, pos, p, source = MotionSource.Trash))
            }
        }
        selection = null
    }

    // 駒台をタップした (type は持ち駒の駒、駒台の空いた所なら null)。選んでいる駒をその駒台へ移す。
    // 何も選んでいなければ、その持ち駒を選ぶ。玉は持ち駒にできない
    fun onHandTap(player: Player, type: PieceType?) = recording {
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
    fun onTrashTap(): Boolean = recording {
        popupSquare = null
        when (val sel = selection) {
            null -> return@recording trash.isNotEmpty()
            is EditSelection.Square -> board[sel.pos]?.let {
                trash.add(it); board = board - sel.pos
                animate(exits = listOf(ExitMotion(sel.pos, null, it, MotionSource.Trash)))
            }
            is EditSelection.Hand -> if (takeFromHand(sel.player, sel.type)) {
                trash.add(Piece(sel.type, sel.player))
                animate(exits = listOf(ExitMotion(null, MotionSource.Hand(sel.player), Piece(sel.type, sel.player), MotionSource.Trash)))
            }
            is EditSelection.Trash -> {}
        }
        selection = null
        false
    }

    fun setPromoted(pos: Pair<Int, Int>, promoted: Boolean) = recording {
        val p = board[pos] ?: return@recording
        if (p.type.promotedLabel != null) board = board + (pos to p.copy(isPromoted = promoted))
    }

    fun flipOwner(pos: Pair<Int, Int>) = recording {
        val p = board[pos] ?: return@recording
        if (p.type == PieceType.KING) return@recording
        board = board + (pos to p.copy(owner = if (p.owner == Player.SENTE) Player.GOTE else Player.SENTE))
    }

    // 平手の初期配置に戻す
    fun resetToInitial() = recording {
        board = createInitialBoard(); senteHand = emptyMap(); goteHand = emptyMap()
        trash.clear(); turn = Player.SENTE; selection = null; popupSquare = null
    }

    fun toRootNode(): KifuNode = KifuNode(board, senteHand, goteHand, turn)

    // 編集を始めた局面から分かれる、編集した局面のノード
    fun toBranchNode(): KifuNode = KifuNode(board, senteHand, goteHand, turn, moveLabel = EDITED_POSITION_LABEL, parent = start)
}

// 盤のマス (row, col) の画面 (ウィンドウ) 上の範囲。盤を 180° 回して表示していても正しい範囲になる
internal fun squareRectInWindow(coords: LayoutCoordinates, pos: Pair<Int, Int>): Rect {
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

// つながったボタンの形。グループの外側の角だけ大きく丸め、隣と接する角は小さく丸める。押すと角が締まり、選ばれると丸くなる
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
private fun connectedShapes(topStart: Boolean, topEnd: Boolean, bottomStart: Boolean, bottomEnd: Boolean): ToggleButtonShapes {
    val outer = 20.dp; val inner = 4.dp
    fun r(o: Boolean) = if (o) outer else inner
    return ToggleButtonShapes(
        shape = RoundedCornerShape(topStart = r(topStart), topEnd = r(topEnd), bottomStart = r(bottomStart), bottomEnd = r(bottomEnd)),
        pressedShape = RoundedCornerShape(8.dp),
        checkedShape = CircleShape
    )
}

// 駒の右隣りに出す「成・不成・逆向き」のポップアップ。操作しても閉じず、外側をタップすると閉じる (そのタップは盤にも届く)
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun EditPiecePopup(state: PositionEditState, boardCoords: LayoutCoordinates?) {
    val pos = state.popupSquare ?: return
    val piece = state.board[pos] ?: return
    // 玉は成れず、各陣に1枚なので向きも変えられない。選べるものがないのでポップアップを出さない
    if (piece.type == PieceType.KING) return
    val coords = boardCoords?.takeIf { it.isAttached } ?: return
    val rect = squareRectInWindow(coords, pos)
    val gap = with(LocalDensity.current) { 6.dp.roundToPx() }
    Popup(
        popupPositionProvider = remember(rect, gap) { BesideRectPositionProvider(rect, gap) },
        onDismissRequest = { state.popupSquare = null },
        // フォーカスを取らないので、外側のタップは下の盤や駒台にも届く。他の駒をタップすると、
        // ワンタップでポップアップが閉じてその駒が選ばれる
        properties = PopupProperties(focusable = false, dismissOnClickOutside = true)
    ) {
        SpringPopupContent {
            Surface(
                shape = RoundedCornerShape(28.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                shadowElevation = 6.dp,
                modifier = Modifier.padding(8.dp)
            ) {
                // 上の段に成・不成を横に並べ、下の段に逆向きを置く。上下の段の幅をそろえる
                Column(
                    modifier = Modifier.padding(6.dp).width(IntrinsicSize.Max),
                    verticalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)
                ) {
                    val canPromote = piece.type.promotedLabel != null
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)
                    ) {
                    ToggleButton(
                        checked = canPromote && piece.isPromoted,
                        onCheckedChange = { state.setPromoted(pos, true) },
                        enabled = canPromote,
                        shapes = connectedShapes(topStart = true, topEnd = false, bottomStart = false, bottomEnd = false),
                        modifier = Modifier.weight(1f)
                    ) { Text(stringResource(R.string.edit_promote)) }
                    ToggleButton(
                        checked = canPromote && !piece.isPromoted,
                        onCheckedChange = { state.setPromoted(pos, false) },
                        enabled = canPromote,
                        shapes = connectedShapes(topStart = false, topEnd = true, bottomStart = false, bottomEnd = false),
                        modifier = Modifier.weight(1f)
                    ) { Text(stringResource(R.string.edit_unpromote)) }
                    }
                    ToggleButton(
                        checked = false,
                        onCheckedChange = { state.flipOwner(pos) },
                        shapes = connectedShapes(topStart = false, topEnd = false, bottomStart = true, bottomEnd = true),
                        modifier = Modifier.fillMaxWidth()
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

// 局面編集中に、形勢グラフとボタンの代わりに出す欄。手番の切り替え・平手に戻す・元に戻す・完了
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun PositionEditPanel(
    state: PositionEditState,
    onBackToImage: (() -> Unit)? = null,
    // 読み込んだ画像の小窓を出しているか (null なら画像がないのでボタンを出さない) と、その切り替え
    sourceImageShown: Boolean? = null,
    onToggleSourceImage: () -> Unit = {},
    onDone: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.edit_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            // 読み込んだ画像を見ながら直すための小窓の表示・非表示
            if (sourceImageShown != null) {
                ToggleButton(checked = sourceImageShown, onCheckedChange = { onToggleSourceImage() }) {
                    Icon(Icons.Outlined.Image, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.edit_show_source_image), maxLines = 1)
                }
                Spacer(Modifier.width(8.dp))
            }
            // 手番 (つながったボタンのグループ)
            Row(horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)) {
                ToggleButton(
                    checked = state.turn == Player.SENTE,
                    onCheckedChange = { state.changeTurn(Player.SENTE) },
                    shapes = ButtonGroupDefaults.connectedLeadingButtonShapes()
                ) { Text(stringResource(R.string.edit_sente_turn)) }
                ToggleButton(
                    checked = state.turn == Player.GOTE,
                    onCheckedChange = { state.changeTurn(Player.GOTE) },
                    shapes = ButtonGroupDefaults.connectedTrailingButtonShapes()
                ) { Text(stringResource(R.string.edit_gote_turn)) }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            // 画像から読み取った局面なら、写真 (枠を合わせる画面) へ戻れる
            if (onBackToImage != null) {
                OutlinedButton(onClick = onBackToImage, modifier = Modifier.weight(1f).height(48.dp), contentPadding = PaddingValues(horizontal = 10.dp)) {
                    Icon(Icons.Outlined.Crop, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.edit_back_to_image), maxLines = 1)
                }
            }
            FilledTonalButton(onClick = { state.resetToInitial() }, modifier = Modifier.weight(1f).height(48.dp), contentPadding = PaddingValues(horizontal = 10.dp)) {
                Icon(Icons.Outlined.RestartAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.edit_initial), maxLines = 1)
            }
            // 元に戻す。最初の局面まで何回でも戻せる
            FilledTonalButton(onClick = { state.undo() }, enabled = state.canUndo, modifier = Modifier.weight(1f).height(48.dp), contentPadding = PaddingValues(horizontal = 10.dp)) {
                Icon(Icons.AutoMirrored.Outlined.Undo, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.edit_undo), maxLines = 1)
            }
            Button(onClick = onDone, modifier = Modifier.weight(1f).height(48.dp), contentPadding = PaddingValues(horizontal = 10.dp)) {
                Icon(Icons.Outlined.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.edit_done), maxLines = 1)
            }
        }
    }
}

// 局面編集で、持ち駒やゴミ箱から盤へ置いた駒が飛んでいくところを、画面全体の上に描く。
// 盤のほうは、動いている間その行き先のマスを空けておく (ShogiBoard の motion)
@Composable
fun EditFlyOverlay(
    motion: BoardMotion?,
    progress: () -> Float,
    boardCoords: LayoutCoordinates?,
    // 駒が出ていく所 (画面上の範囲)。持ち駒は最後の 1 枚だと置いた後には消えているので、最後に見えていた範囲
    sourceRect: (MotionSource, Piece) -> Rect?,
    isFlipped: Boolean,
    modifier: Modifier = Modifier,
) {
    var own by remember { mutableStateOf<LayoutCoordinates?>(null) }
    Box(modifier.onGloballyPositioned { own = it }) {
        val t = progress()
        if (motion == null || t >= 1f) return@Box
        val o = own?.takeIf { it.isAttached } ?: return@Box
        val board = boardCoords?.takeIf { it.isAttached } ?: return@Box
        val density = LocalDensity.current
        // ゴミ箱は駒を吸い込む・吐き出すように、小さくして出し入れする
        fun scaleAt(where: MotionSource?) = if (where == MotionSource.Trash) 0.15f else 1f
        val flights = motion.moves.mapNotNull { m ->
            val src = m.source?.let { sourceRect(it, m.piece) } ?: return@mapNotNull null
            val dst = squareRectInWindow(board, m.to)
            // ゴミ箱から出てくる駒は、ゴミ箱の近く (飛ぶ道のりの初めの 2 割) で元の大きさに戻る
            val k = scaleAt(m.source)
            val grow = (t / NEAR_TRASH).coerceAtMost(1f)
            Flight(src.center, dst.center, dst, m.piece, k + (1f - k) * grow, 1f)
        } + motion.exits.mapNotNull { e ->
            val start = e.from?.let { squareRectInWindow(board, it) } ?: e.source?.let { sourceRect(it, e.piece) } ?: return@mapNotNull null
            val end = sourceRect(e.dest, e.piece) ?: return@mapNotNull null
            val cell = squareRectInWindow(board, 0 to 0)
            // ゴミ箱へ入る駒は、ゴミ箱の近く (道のりの終わりの 2 割) まで元の大きさのまま飛び、そこで吸い込まれる
            val k = scaleAt(e.dest)
            val shrink = ((t - (1f - NEAR_TRASH)) / NEAR_TRASH).coerceIn(0f, 1f)
            Flight(start.center, end.center, cell, e.piece, 1f + (k - 1f) * shrink, if (e.dest == MotionSource.Trash) 1f - 0.6f * shrink else 1f)
        }
        for (f in flights) {
            val p = if (f.eased != null) f.eased else t
            val a = o.windowToLocal(f.start)
            val b = o.windowToLocal(f.end)
            val x = a.x + (b.x - a.x) * p
            val y = a.y + (b.y - a.y) * p
            val w = f.cell.width; val h = f.cell.height
            with(density) {
                ShogiSquare(
                    modifier = Modifier
                        .offset { IntOffset((x - w / 2).roundToInt(), (y - h / 2).roundToInt()) }
                        .size(w.toDp(), h.toDp())
                        .graphicsLayer { scaleX = f.scale; scaleY = f.scale; alpha = f.alpha }
                        .rotate(if (isFlipped) 180f else 0f),
                    piece = f.piece,
                    isFlipped = isFlipped,
                    fontSize = (w * pieceFontToCellRatio).toSp()
                )
            }
        }
    }
}

private class Flight(val start: Offset, val end: Offset, val cell: Rect, val piece: Piece, val scale: Float, val alpha: Float, val eased: Float? = null)

// ゴミ箱への出し入れで駒の大きさが変わるのは、ゴミ箱の近くのこの割合の道のりだけ
private const val NEAR_TRASH = 0.2f
