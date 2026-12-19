package com.tksoft.shogigui

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject

// parseInfo()が生成するcpスコア行 ("+120 (先手指しやすい)" など) を判別するための正規表現。
// ラベル文言はローカライズ対象なので、代わりに数値+カッコの形で判定する。
val scoreLineRegex = Regex("""^[+-]?\d+ \(.*\)$""")

// USIのinfo行を解析して読みやすい文字列にする
fun parseInfo(
    context: Context,
    line: String,
    currentBoard: Map<Pair<Int, Int>, Piece>,
    turn: Player,
    lastTo: Pair<Int, Int>? = null
): String {
    val parts = line.split(Regex("\\s+"))
    var score = ""
    var pv = ""
    var i = 0
    while (i < parts.size) {
        when (parts[i]) {
            "score" -> {
                if (i + 2 < parts.size) {
                    val type = parts[++i]
                    val value = parts[++i]
                    score = when (type) {
                        "cp" -> {
                            val rawV = value.toIntOrNull() ?: 0
                            //先手視点でスコアを変換
                            val v = if (turn == Player.SENTE) rawV else -rawV
                            val sign = if (v > 0) "+" else ""
                            val status = when {
                                v in -200..200 -> context.getString(R.string.eval_status_even)
                                v in 201..500 -> context.getString(R.string.eval_status_sente_slight_edge)
                                v in -500..-201 -> context.getString(R.string.eval_status_gote_slight_edge)
                                v in 501..1000 -> context.getString(R.string.eval_status_sente_advantage)
                                v in -1000..-501 -> context.getString(R.string.eval_status_gote_advantage)
                                v in 1001..2000 -> context.getString(R.string.eval_status_sente_dominant)
                                v in -2000..-1001 -> context.getString(R.string.eval_status_gote_dominant)
                                v > 2000 -> context.getString(R.string.eval_status_sente_winning)
                                v < -2000 -> context.getString(R.string.eval_status_gote_winning)
                                else -> ""
                            }
                            "$sign$v ($status)"
                        }
                        "mate" -> {
                            val v = value.toIntOrNull() ?: 0
                            val isLosing = value.startsWith("-")  // "-0" や "-N" は手番側が負け
                            val sideToMoveWins = when {
                                v != 0 -> v > 0
                                else -> !isLosing
                            }
                            val senteWins = sideToMoveWins == (turn == Player.SENTE)
                            val winner = context.getString(if (senteWins) R.string.result_sente_wins else R.string.result_gote_wins)
                            val moves = kotlin.math.abs(v)
                            val mate = if (moves > 0) context.getString(R.string.mate_in_moves, moves) else context.getString(R.string.mate_now)
                            "$mate\n$winner"
                        }
                        else -> ""
                    }
                }
            }
            "pv" -> {
                val usiMoveRegex = Regex("^([1-9][a-i][1-9][a-i][+]?|[PNSLGBR]\\*[1-9][a-i])$")
                val pvMoves = parts.drop(i + 1).filter { usiMoveRegex.matches(it) }
                if (pvMoves.isNotEmpty()) {
                    val formattedMoves = mutableListOf<String>()
                    var tempTurn = turn
                    var tempBoard = currentBoard
                    var tempLastTo = lastTo
                    pvMoves.take(6).forEach { moveStr ->
                        Log.d("pv_move", "move=$moveStr turn=$tempTurn")
                        val symbol = if (tempTurn == Player.SENTE) "▲" else "△"
                        val formatted = formatUsiMove(moveStr, tempBoard, tempLastTo)
                        formattedMoves.add("$symbol$formatted")
                        tempLastTo = if (moveStr.length >= 4 && moveStr[1] != '*')
                            Pair(moveStr[3] - 'a', 9 - (moveStr[2] - '0')) else null
                        tempBoard = applyUsiMove(moveStr, tempBoard, tempTurn)
                        tempTurn = if (tempTurn == Player.SENTE) Player.GOTE else Player.SENTE
                    }
                    pv = formattedMoves.joinToString(" ")
                }
                break
            }
        }
        i++
    }
    val result = mutableListOf<String>()
    if (score.isNotEmpty()) result.add(score)
    if (pv.isNotEmpty()) result.add(pv)
    return result.joinToString("\n")
}

// parseInfo() が出力した詰みの表示 ("3手詰\n先手勝ち" / "Mate in 3\nSente wins" 等) から勝者を返す。
// 詰みでなければ null。表示は現在の言語の文字列なので、同じ文字列リソースと照合する
fun mateWinnerIsSente(context: Context, pvText: String): Boolean? {
    val lines = pvText.lines()
    val mateNow = context.getString(R.string.mate_now)
    val format = context.getString(R.string.mate_in_moves).split("%1\$d")
    val mateInRegex = Regex(Regex.escape(format[0]) + "\\d+" + Regex.escape(format.getOrElse(1) { "" }))
    val idx = lines.indexOfFirst { it == mateNow || mateInRegex.matches(it) }
    if (idx < 0) return null
    return lines.getOrNull(idx + 1) == context.getString(R.string.result_sente_wins)
}

fun extractScore(context: Context, pvText: String, turn: Player): Int {
    val isSenteWin = mateWinnerIsSente(context, pvText)
    if (isSenteWin != null) {
        // 詰みの手数も評価に反映する（勝ちなら短い詰みほど、負けなら長く粘るほど良い）。
        // 手数を無視すると全部同点になり、7手詰より9手詰が上位に並ぶことがある
        val format = context.getString(R.string.mate_in_moves).split("%1\$d")
        val mateInRegex = Regex(Regex.escape(format[0]) + "(\\d+)" + Regex.escape(format.getOrElse(1) { "" }))
        val moves = pvText.lines().firstNotNullOfOrNull { mateInRegex.matchEntire(it)?.groupValues?.get(1)?.toIntOrNull() }
            ?.coerceIn(0, 10000) ?: 0
        val sideToMoveWins = if (turn == Player.SENTE) isSenteWin else !isSenteWin
        return if (sideToMoveWins) Int.MAX_VALUE - moves else Int.MIN_VALUE + moves
    }
    val scoreLine = pvText.lines().find { scoreLineRegex.matches(it) } ?: return 0
    val vStr = scoreLine.substringBefore(" ")
    // score行の値は常に先手視点で格納されているため、手番側 (turn) から見た評価値に変換する。
    // これをしないと、後手番のときに「候補1番目」が先手にとって都合の良い手になってしまう。
    val v = vStr.toIntOrNull() ?: 0
    return if (turn == Player.SENTE) v else -v
}

// 本譜上の局面なら、実際に指された次の手の局面を返す。分岐の上や最終手なら null。
// isOnMainLine は PV 手順の表示中 (pvBranchPath != null) は常に false になり、
// 分岐から樹形図・矢印ボタンで本譜へ戻っても false のままのことがあるので、木構造だけで判定する
fun actualNextNode(node: KifuNode): KifuNode? {
    val onMainLine = generateSequence(node) { it.parent }
        .all { n -> n.parent?.let { it.children.firstOrNull { c -> !c.isPvBranch } === n } ?: true }
    return if (onMainLine) node.children.firstOrNull { !it.isPvBranch } else null
}

// usiMove が node の局面から next の局面へ進む手と同じか。成・不成も区別する
fun isSameMove(usiMove: String, node: KifuNode, next: KifuNode): Boolean {
    val (from, to) = usiMoveSquares(usiMove) ?: return false
    if (from != next.lastFrom || to != next.lastTo) return false
    val moved = next.board[to] ?: return false
    if (from == null) return usiDropPieceType(usiMove) == moved.type
    val promoted = moved.isPromoted && node.board[from]?.isPromoted != true
    return usiMove.endsWith("+") == promoted
}

fun formatUsiMove(usiMove: String, board: Map<Pair<Int, Int>, Piece>? = null, lastTo: Pair<Int, Int>? = null): String {
    if (usiMove.length < 4) return usiMove
    fun colToNum(c: Char) = c.toString()
    fun rowToKanji(c: Char) = when (c) {
        'a' -> "一"; 'b' -> "二"; 'c' -> "三"; 'd' -> "四"; 'e' -> "五"
        'f' -> "六"; 'g' -> "七"; 'h' -> "八"; 'i' -> "九"
        else -> c.toString()
    }
    return try {
        if (usiMove[1] == '*') {
            val piece = when (usiMove[0]) {
                'P' -> "歩"; 'L' -> "香"; 'N' -> "桂"; 'S' -> "銀"
                'G' -> "金"; 'B' -> "角"; 'R' -> "飛"
                else -> usiMove[0].toString()
            }
            "${colToNum(usiMove[2])}${rowToKanji(usiMove[3])}${piece}打"
        } else {
            val fromCol = usiMove[0] - '0'
            val fromRow = usiMove[1] - 'a'
            val piece = board?.get(Pair(fromRow, 9 - fromCol))
            val pieceLabel = piece?.let { if (it.isPromoted) it.type.promotedLabel ?: it.type.label else it.type.label } ?: ""
            val toRowIdx = usiMove[3] - 'a'
            val toColNum = usiMove[2] - '0'
            val toPos = Pair(toRowIdx, 9 - toColNum)
            val prom = if (usiMove.endsWith("+")) "成" else ""
            if (lastTo != null && toPos == lastTo) {
                "同${pieceLabel}${prom}"
            } else {
                "${colToNum(usiMove[2])}${rowToKanji(usiMove[3])}${pieceLabel}${prom}"
            }
        }
    } catch (e: Exception) { usiMove }
}

// USI形式の指し手 (例: "7g7f", "P*5e") を盤上の(移動元, 移動先)マス座標に変換する
// 移動元は駒打ちの場合 null。座標系は Piece の格納に使う Pair(row, col) と同一。
fun usiMoveSquares(usiMove: String): Pair<Pair<Int, Int>?, Pair<Int, Int>>? {
    if (usiMove.length < 4) return null
    return try {
        val toCol = usiMove[2] - '0'
        val toRow = usiMove[3] - 'a'
        val to = Pair(toRow, 9 - toCol)
        if (usiMove[1] == '*') {
            Pair(null, to)
        } else {
            val fromCol = usiMove[0] - '0'
            val fromRow = usiMove[1] - 'a'
            Pair(Pair(fromRow, 9 - fromCol), to)
        }
    } catch (e: Exception) { null }
}

// USI形式の駒打ち (例: "P*5e") から駒種を取得する。駒打ちでなければ null。
fun usiDropPieceType(usiMove: String): PieceType? {
    if (usiMove.length < 2 || usiMove[1] != '*') return null
    return when (usiMove[0]) {
        'P' -> PieceType.PAWN; 'L' -> PieceType.LANCE; 'N' -> PieceType.KNIGHT
        'S' -> PieceType.SILVER; 'G' -> PieceType.GOLD; 'B' -> PieceType.BISHOP
        'R' -> PieceType.ROOK
        else -> null
    }
}

fun copyAssetsToFileDir(
    assetName: String,
    subDir: String = "",
    baseDir: java.io.File,
    assetManager: android.content.res.AssetManager,
    targetName: String = assetName
) {
    val targetDir = if (subDir.isNotEmpty()) {
        val dir = java.io.File(baseDir, subDir)
        if (!dir.exists()) dir.mkdirs()
        dir
    } else baseDir
    val file = java.io.File(targetDir, targetName)
    try {
        assetManager.open(assetName).use { inputStream ->
            file.outputStream().use { outputStream -> inputStream.copyTo(outputStream) }
        }
    } catch (e: Exception) { Log.e("ShogiGUI", "Copy failed: ${e.message}") }
}

fun boardToSfen(board: Map<Pair<Int, Int>, Piece>, turn: Player, senteHand: Map<PieceType, Int>, goteHand: Map<PieceType, Int>): String {
    val sfen = StringBuilder()
    for (row in 0 until 9) {
        var emptyCount = 0
        for (col in 0 until 9) {
            val piece = board[Pair(row, col)]
            if (piece == null) { emptyCount++ } else {
                if (emptyCount > 0) { sfen.append(emptyCount); emptyCount = 0 }
                val char = when (piece.type) {
                    PieceType.KING -> 'k'; PieceType.ROOK -> 'r'; PieceType.BISHOP -> 'b'
                    PieceType.GOLD -> 'g'; PieceType.SILVER -> 's'; PieceType.KNIGHT -> 'n'
                    PieceType.LANCE -> 'l'; PieceType.PAWN -> 'p'
                }
                val sfenChar = if (piece.owner == Player.SENTE) char.uppercaseChar() else char
                if (piece.isPromoted) sfen.append('+')
                sfen.append(sfenChar)
            }
        }
        if (emptyCount > 0) sfen.append(emptyCount)
        if (row < 8) sfen.append('/')
    }
    sfen.append(if (turn == Player.SENTE) " b " else " w ")
    if (senteHand.isEmpty() && goteHand.isEmpty()) { sfen.append("-") } else {
        fun appendHand(hand: Map<PieceType, Int>, isSente: Boolean) {
            val types = listOf(PieceType.ROOK to 'R', PieceType.BISHOP to 'B', PieceType.GOLD to 'G', PieceType.SILVER to 'S', PieceType.KNIGHT to 'N', PieceType.LANCE to 'L', PieceType.PAWN to 'P')
            for ((type, char) in types) {
                val count = hand[type] ?: 0
                if (count > 0) { if (count > 1) sfen.append(count); sfen.append(if (isSente) char else char.lowercaseChar()) }
            }
        }
        appendHand(senteHand, true); appendHand(goteHand, false)
    }
    sfen.append(" 1")
    return sfen.toString()
}

private val sfenPieceChars = mapOf(
    'k' to PieceType.KING, 'r' to PieceType.ROOK, 'b' to PieceType.BISHOP,
    'g' to PieceType.GOLD, 's' to PieceType.SILVER, 'n' to PieceType.KNIGHT,
    'l' to PieceType.LANCE, 'p' to PieceType.PAWN
)

data class SfenPosition(
    val board: Map<Pair<Int, Int>, Piece>,
    val turn: Player,
    val senteHand: Map<PieceType, Int>,
    val goteHand: Map<PieceType, Int>
)

// boardToSfen の逆変換。一括エクスポートで盤面をコンパクトに保存するために使う
fun sfenToBoard(sfen: String): SfenPosition {
    val parts = sfen.trim().split(" ")
    val board = mutableMapOf<Pair<Int, Int>, Piece>()
    val rows = parts[0].split("/")
    for (row in rows.indices) {
        var col = 0
        var pendingPromote = false
        for (ch in rows[row]) {
            when {
                ch == '+' -> pendingPromote = true
                ch.isDigit() -> { col += ch.digitToInt(); pendingPromote = false }
                else -> {
                    val type = sfenPieceChars[ch.lowercaseChar()] ?: continue
                    board[Pair(row, col)] = Piece(type, if (ch.isUpperCase()) Player.SENTE else Player.GOTE, pendingPromote)
                    col++; pendingPromote = false
                }
            }
        }
    }
    val turn = if (parts.getOrNull(1) == "w") Player.GOTE else Player.SENTE
    val senteHand = mutableMapOf<PieceType, Int>()
    val goteHand = mutableMapOf<PieceType, Int>()
    val handStr = parts.getOrNull(2) ?: "-"
    if (handStr != "-") {
        var count = 0
        for (ch in handStr) {
            if (ch.isDigit()) { count = count * 10 + ch.digitToInt() } else {
                val type = sfenPieceChars[ch.lowercaseChar()] ?: continue
                val n = if (count == 0) 1 else count
                if (ch.isUpperCase()) senteHand[type] = (senteHand[type] ?: 0) + n
                else goteHand[type] = (goteHand[type] ?: 0) + n
                count = 0
            }
        }
    }
    return SfenPosition(board, turn, senteHand, goteHand)
}

fun formatRemainingTime(context: Context, ms: Long): String {
    if (ms < 0L) {
        // 初期時間不明：消費時間を表示（格納値 = -(consumed + 1)）
        val totalSecs = (-ms - 1L) / 1000L
        val m = totalSecs / 60; val s = totalSecs % 60
        return context.getString(R.string.time_used, "${m}:${s.toString().padStart(2, '0')}")
    }
    val totalSecs = ms / 1000L
    val h = totalSecs / 3600
    val m = (totalSecs % 3600) / 60
    val s = totalSecs % 60
    val time = if (h > 0) "$h:${m.toString().padStart(2, '0')}:${s.toString().padStart(2, '0')}"
               else "${m}:${s.toString().padStart(2, '0')}"
    return context.getString(R.string.time_remaining, time)
}

// gameResult はアプリ内部では日本語表記 ("先手勝ち（投了）" 等) で保存・CSA変換に使っているので、
// 表示するときだけ現在の言語の文字列に変換する。未知の表記はそのまま返す。
fun localizeGameResult(context: Context, gameResult: String): String {
    fun reasonRes(reason: String): Int? = when (reason) {
        "投了" -> R.string.result_reason_resign
        "時間切れ" -> R.string.result_reason_time_up
        "反則負け" -> R.string.result_reason_illegal_move
        "詰み" -> R.string.result_reason_checkmate
        "入玉宣言" -> R.string.result_reason_entering_king
        "反則勝ち" -> R.string.result_reason_opponent_foul
        "先手反則" -> R.string.result_reason_sente_foul
        "後手反則" -> R.string.result_reason_gote_foul
        else -> null
    }
    Regex("""^(先手|後手)勝ち(?:（(.+)）)?$""").matchEntire(gameResult)?.let { m ->
        val winner = context.getString(if (m.groupValues[1] == "先手") R.string.result_sente_wins else R.string.result_gote_wins)
        val reason = m.groupValues[2]
        if (reason.isEmpty()) return winner
        val reasonText = reasonRes(reason)?.let { context.getString(it) } ?: reason
        return context.getString(R.string.result_with_reason, winner, reasonText)
    }
    return when (gameResult) {
        "千日手" -> context.getString(R.string.result_sennichite)
        "持将棋" -> context.getString(R.string.result_jishogi)
        "中断" -> context.getString(R.string.result_suspended)
        "引き分け" -> context.getString(R.string.result_draw)
        else -> gameResult
    }
}

fun createInitialBoard(): Map<Pair<Int, Int>, Piece> {
    val board = mutableMapOf<Pair<Int, Int>, Piece>()
    val firstRowTypes = listOf(PieceType.LANCE, PieceType.KNIGHT, PieceType.SILVER, PieceType.GOLD, PieceType.KING, PieceType.GOLD, PieceType.SILVER, PieceType.KNIGHT, PieceType.LANCE)
    for (col in 0 until 9) {
        board[Pair(8, col)] = Piece(firstRowTypes[col], Player.SENTE)
        board[Pair(0, col)] = Piece(firstRowTypes[col], Player.GOTE)
    }
    board[Pair(7, 7)] = Piece(PieceType.ROOK, Player.SENTE); board[Pair(7, 1)] = Piece(PieceType.BISHOP, Player.SENTE)
    board[Pair(1, 1)] = Piece(PieceType.ROOK, Player.GOTE); board[Pair(1, 7)] = Piece(PieceType.BISHOP, Player.GOTE)
    for (col in 0 until 9) {
        board[Pair(6, col)] = Piece(PieceType.PAWN, Player.SENTE); board[Pair(2, col)] = Piece(PieceType.PAWN, Player.GOTE)
    }
    return board.toMap()
}

fun isValidMovePattern(from: Pair<Int, Int>, to: Pair<Int, Int>, piece: Piece, board: Map<Pair<Int, Int>, Piece>): Boolean {
    val r1 = from.first; val c1 = from.second; val r2 = to.first; val c2 = to.second
    val dr = r2 - r1; val dc = c2 - c1; val adr = Math.abs(dr); val adc = Math.abs(dc)
    val forward = if (piece.owner == Player.SENTE) -1 else 1
    fun isPathClear(): Boolean {
        val stepR = if (dr == 0) 0 else dr / adr; val stepC = if (dc == 0) 0 else dc / adc
        var currR = r1 + stepR; var currC = c1 + stepC
        while (currR != r2 || currC != c2) { if (board[Pair(currR, currC)] != null) return false; currR += stepR; currC += stepC }
        return true
    }
    return if (piece.isPromoted) {
        when (piece.type) {
            PieceType.ROOK -> (dr == 0 || dc == 0) && isPathClear() || (adr <= 1 && adc <= 1)
            PieceType.BISHOP -> (adr == adc) && isPathClear() || (adr <= 1 && adc <= 1)
            else -> (dr == forward && adc <= 1) || (dr == 0 && adc == 1) || (dr == -forward && dc == 0)
        }
    } else {
        when (piece.type) {
            PieceType.PAWN -> dr == forward && dc == 0
            PieceType.LANCE -> dc == 0 && dr * forward > 0 && isPathClear()
            PieceType.KNIGHT -> dr == 2 * forward && adc == 1
            PieceType.SILVER -> (dr == forward && adc <= 1) || (dr == -forward && adc == 1)
            PieceType.GOLD -> (dr == forward && adc <= 1) || (dr == 0 && adc == 1) || (dr == -forward && dc == 0)
            PieceType.KING -> adr <= 1 && adc <= 1
            PieceType.ROOK -> (dr == 0 || dc == 0) && isPathClear()
            PieceType.BISHOP -> (adr == adc) && isPathClear()
        }
    }
}

// 行き所のない駒になる段か（先手は0段目=一段目が奥）。歩・香は奥の1段、桂は奥の2段
fun isDeadSquare(type: PieceType, owner: Player, row: Int): Boolean {
    val depth = if (owner == Player.SENTE) row else 8 - row
    return when (type) {
        PieceType.PAWN, PieceType.LANCE -> depth == 0
        PieceType.KNIGHT -> depth <= 1
        else -> false
    }
}

// player の玉に相手の駒の利きがあるか（玉が無い局面では false）
fun isKingInCheck(board: Map<Pair<Int, Int>, Piece>, player: Player): Boolean {
    val king = board.entries.find { it.value.type == PieceType.KING && it.value.owner == player }?.key ?: return false
    return board.any { (pos, p) -> p.owner != player && isValidMovePattern(pos, king, p, board) }
}

// 盤上の駒の移動が、駒の動き・自駒の取り・王手放置の点で合法か（成り/不成の選択は別に判定する）
fun isLegalBoardMove(board: Map<Pair<Int, Int>, Piece>, from: Pair<Int, Int>, to: Pair<Int, Int>): Boolean {
    val piece = board[from] ?: return false
    if (from == to || board[to]?.owner == piece.owner) return false
    if (!isValidMovePattern(from, to, piece, board)) return false
    val after = board.toMutableMap().apply { remove(from); put(to, piece) }
    return !isKingInCheck(after, piece.owner)
}

// 駒打ちが合法か: 空きマス・行き所のない駒・二歩・王手放置・打ち歩詰め
fun isLegalDrop(board: Map<Pair<Int, Int>, Piece>, type: PieceType, player: Player, to: Pair<Int, Int>): Boolean {
    if (board[to] != null || isDeadSquare(type, player, to.first)) return false
    if (type == PieceType.PAWN && board.any { (pos, p) ->
            pos.second == to.second && p.owner == player && p.type == PieceType.PAWN && !p.isPromoted }) return false
    val after = board + (to to Piece(type, player))
    if (isKingInCheck(after, player)) return false
    if (type == PieceType.PAWN) {
        val opponent = if (player == Player.SENTE) Player.GOTE else Player.SENTE
        // 歩の王手は隣接しているので合い駒できない。相手に王手を外す盤上の手が無ければ打ち歩詰め
        if (isKingInCheck(after, opponent)) {
            val escapes = after.entries.filter { it.value.owner == opponent }.any { (from, _) ->
                (0 until 9).any { r -> (0 until 9).any { c -> isLegalBoardMove(after, from, Pair(r, c)) } }
            }
            if (!escapes) return false
        }
    }
    return true
}

fun executeMove(from: Pair<Int, Int>?, to: Pair<Int, Int>, piece: Piece, captured: Piece?, promote: Boolean, parentNode: KifuNode, label: String, isPvBranch: Boolean = false, onSaveRequested: (KifuNode) -> Unit, onUpdate: (KifuNode) -> Unit) {
    // 同じ手が既にあればそのノードへ移動する。表記 ("5八金" 等) には右・左・直の区別が無く、
    // 別の駒の手でも同じ表記になるので、移動元・移動先・指した後の駒で比べる
    val placed = piece.copy(isPromoted = promote || piece.isPromoted)
    val existing = parentNode.children.find { !it.isPvBranch && it.lastFrom == from && it.lastTo == to && it.board[to] == placed }
    if (existing != null) { onUpdate(existing); return }
    val newBoard = parentNode.board.toMutableMap()
    var newSenteHand = parentNode.senteHand; var newGoteHand = parentNode.goteHand
    if (from == null) {
        if (piece.owner == Player.SENTE) {
            newSenteHand = newSenteHand.toMutableMap().apply { this[piece.type] = (this[piece.type] ?: 1) - 1 }.filterValues { it > 0 }
        } else {
            newGoteHand = newGoteHand.toMutableMap().apply { this[piece.type] = (this[piece.type] ?: 1) - 1 }.filterValues { it > 0 }
        }
    }
    if (captured != null && captured.type != PieceType.KING) {
        if (piece.owner == Player.SENTE) { newSenteHand = newSenteHand.toMutableMap().apply { this[captured.type] = (this[captured.type] ?: 0) + 1 } }
        else { newGoteHand = newGoteHand.toMutableMap().apply { this[captured.type] = (this[captured.type] ?: 0) + 1 } }
    }
    if (from != null) newBoard.remove(from)
    newBoard[to] = placed
    val newNode = KifuNode(newBoard, newSenteHand, newGoteHand, if (parentNode.currentPlayer == Player.SENTE) Player.GOTE else Player.SENTE, label, parentNode, from, to, isPvBranch = isPvBranch)
    parentNode.children.add(newNode)
    var root = newNode; while (root.parent != null) root = root.parent!!
    onSaveRequested(root)
    onUpdate(newNode)
}

fun kifuTreeToJson(node: KifuNode): JSONObject {
    val json = JSONObject()
    json.put("turn", node.currentPlayer.name); json.put("label", node.moveLabel)
    val boardJson = JSONObject()
    node.board.forEach { (pos, piece) ->
        val pJson = JSONObject()
        pJson.put("t", piece.type.name); pJson.put("o", piece.owner.name); pJson.put("p", piece.isPromoted)
        boardJson.put("${pos.first},${pos.second}", pJson)
    }
    json.put("board", boardJson)
    val sHandJson = JSONObject(); node.senteHand.forEach { (t, c) -> sHandJson.put(t.name, c) }; json.put("senteHand", sHandJson)
    val gHandJson = JSONObject(); node.goteHand.forEach { (t, c) -> gHandJson.put(t.name, c) }; json.put("goteHand", gHandJson)
    json.put("lastFrom", if (node.lastFrom != null) "${node.lastFrom.first},${node.lastFrom.second}" else null)
    json.put("lastTo", if (node.lastTo != null) "${node.lastTo.first},${node.lastTo.second}" else null)
    node.senteRemainingMs?.let { json.put("senteRem", it) }
    node.goteRemainingMs?.let { json.put("goteRem", it) }
    // 解析で得た評価値（形勢グラフ）も保存する
    node.evalScore?.let { json.put("eval", it) }
    val childrenJson = JSONArray(); node.children.filter { !it.isPvBranch }.forEach { childrenJson.put(kifuTreeToJson(it)) }; json.put("children", childrenJson)
    return json
}

fun jsonToKifuTree(json: JSONObject, parent: KifuNode? = null): KifuNode {
    val board = mutableMapOf<Pair<Int, Int>, Piece>()
    val boardJson = json.getJSONObject("board")
    boardJson.keys().forEach { key ->
        val pos = key.split(",").let { Pair(it[0].toInt(), it[1].toInt()) }
        val pJson = boardJson.getJSONObject(key)
        board[pos] = Piece(PieceType.valueOf(pJson.getString("t")), Player.valueOf(pJson.getString("o")), pJson.getBoolean("p"))
    }
    val senteHand = mutableMapOf<PieceType, Int>()
    val sHandJson = json.getJSONObject("senteHand")
    sHandJson.keys().forEach { senteHand[PieceType.valueOf(it)] = sHandJson.getInt(it) }
    val goteHand = mutableMapOf<PieceType, Int>()
    val gHandJson = json.getJSONObject("goteHand")
    gHandJson.keys().forEach { goteHand[PieceType.valueOf(it)] = gHandJson.getInt(it) }
    val lastFrom = json.optString("lastFrom", null)?.takeIf { it != "null" && it.isNotEmpty() }?.split(",")?.let { Pair(it[0].toInt(), it[1].toInt()) }
    val lastTo = json.optString("lastTo", null)?.takeIf { it != "null" && it.isNotEmpty() }?.split(",")?.let { Pair(it[0].toInt(), it[1].toInt()) }
    val node = KifuNode(board, senteHand, goteHand, Player.valueOf(json.getString("turn")), json.getString("label"), parent, lastFrom, lastTo)
    node.senteRemainingMs = json.optLong("senteRem", Long.MIN_VALUE).takeIf { it != Long.MIN_VALUE }
    node.goteRemainingMs = json.optLong("goteRem", Long.MIN_VALUE).takeIf { it != Long.MIN_VALUE }
    if (json.has("eval")) node.evalScore = json.getInt("eval")
    val childrenJson = json.getJSONArray("children")
    for (i in 0 until childrenJson.length()) { node.children.add(jsonToKifuTree(childrenJson.getJSONObject(i), node)) }
    return node
}

// 一括エクスポート用のコンパクトな棋譜表現。通常の kifuTreeToJson は
// 各局面ごとに盤面・持ち駒を丸ごと保存するため1000局規模だと非常に大きくなる。
// こちらはルート局面だけSFENで保存し、以降は指し手の差分（駒を置いた升目・成りの有無など）
// だけを保存し、読み込み時に executeMove と同じロジックで盤面を再現する。
fun kifuTreeToCompactJson(node: KifuNode): JSONObject {
    val json = JSONObject()
    json.put("l", node.moveLabel)
    val parent = node.parent
    if (parent == null) {
        json.put("sfen", boardToSfen(node.board, node.currentPlayer, node.senteHand, node.goteHand))
    } else {
        val to = node.lastTo
        val from = node.lastFrom
        if (to != null) json.put("t", "${to.first},${to.second}")
        if (from != null) {
            json.put("f", "${from.first},${from.second}")
        } else {
            to?.let { node.board[it]?.let { placed -> json.put("d", placed.type.name) } }
        }
        val wasPromoted = from?.let { parent.board[it]?.isPromoted } ?: false
        val nowPromoted = to?.let { node.board[it]?.isPromoted } ?: false
        if (nowPromoted && !wasPromoted) json.put("p", true)
    }
    node.senteRemainingMs?.let { json.put("sr", it) }
    node.goteRemainingMs?.let { json.put("gr", it) }
    val childrenJson = JSONArray()
    node.children.filter { !it.isPvBranch }.forEach { childrenJson.put(kifuTreeToCompactJson(it)) }
    json.put("c", childrenJson)
    return json
}

fun compactJsonToKifuTree(json: JSONObject, parent: KifuNode? = null): KifuNode {
    val label = json.optString("l", "")
    val node: KifuNode
    if (parent == null) {
        val pos = sfenToBoard(json.getString("sfen"))
        node = KifuNode(pos.board, pos.senteHand, pos.goteHand, pos.turn, label, null, null, null)
    } else {
        val to = json.getString("t").split(",").let { Pair(it[0].toInt(), it[1].toInt()) }
        val from = json.optString("f", "").takeIf { it.isNotEmpty() }
            ?.split(",")?.let { Pair(it[0].toInt(), it[1].toInt()) }
        val newBoard = parent.board.toMutableMap()
        var newSenteHand = parent.senteHand
        var newGoteHand = parent.goteHand
        val mover = parent.currentPlayer
        val piece: Piece
        if (from != null) {
            piece = parent.board[from] ?: throw org.json.JSONException("no piece at $from")
            newBoard.remove(from)
        } else {
            val dropType = PieceType.valueOf(json.getString("d"))
            piece = Piece(dropType, mover, false)
            if (mover == Player.SENTE) {
                newSenteHand = newSenteHand.toMutableMap().apply { this[dropType] = (this[dropType] ?: 1) - 1 }.filterValues { it > 0 }
            } else {
                newGoteHand = newGoteHand.toMutableMap().apply { this[dropType] = (this[dropType] ?: 1) - 1 }.filterValues { it > 0 }
            }
        }
        val captured = parent.board[to]
        if (captured != null && captured.type != PieceType.KING) {
            if (mover == Player.SENTE) { newSenteHand = newSenteHand.toMutableMap().apply { this[captured.type] = (this[captured.type] ?: 0) + 1 } }
            else { newGoteHand = newGoteHand.toMutableMap().apply { this[captured.type] = (this[captured.type] ?: 0) + 1 } }
        }
        val promoteFlag = json.optBoolean("p", false)
        newBoard[to] = piece.copy(isPromoted = promoteFlag || piece.isPromoted)
        val nextTurn = if (mover == Player.SENTE) Player.GOTE else Player.SENTE
        node = KifuNode(newBoard, newSenteHand, newGoteHand, nextTurn, label, parent, from, to)
    }
    node.senteRemainingMs = json.optLong("sr", Long.MIN_VALUE).takeIf { it != Long.MIN_VALUE }
    node.goteRemainingMs = json.optLong("gr", Long.MIN_VALUE).takeIf { it != Long.MIN_VALUE }
    val childrenJson = json.optJSONArray("c") ?: JSONArray()
    for (i in 0 until childrenJson.length()) { node.children.add(compactJsonToKifuTree(childrenJson.getJSONObject(i), node)) }
    return node
}

private fun pieceTypeToCsa(type: PieceType, isPromoted: Boolean): String = when {
    isPromoted -> when (type) {
        PieceType.PAWN -> "TO"; PieceType.LANCE -> "NY"; PieceType.KNIGHT -> "NK"
        PieceType.SILVER -> "NG"; PieceType.BISHOP -> "UM"; PieceType.ROOK -> "RY"
        else -> "OU"
    }
    else -> when (type) {
        PieceType.PAWN -> "FU"; PieceType.LANCE -> "KY"; PieceType.KNIGHT -> "KE"
        PieceType.SILVER -> "GI"; PieceType.GOLD -> "KI"; PieceType.BISHOP -> "KA"
        PieceType.ROOK -> "HI"; PieceType.KING -> "OU"
    }
}

private fun csaCodeToPiece(code: String): Pair<PieceType, Boolean>? = when (code) {
    "FU" -> PieceType.PAWN to false; "KY" -> PieceType.LANCE to false; "KE" -> PieceType.KNIGHT to false
    "GI" -> PieceType.SILVER to false; "KI" -> PieceType.GOLD to false; "KA" -> PieceType.BISHOP to false
    "HI" -> PieceType.ROOK to false; "OU" -> PieceType.KING to false
    "TO" -> PieceType.PAWN to true; "NY" -> PieceType.LANCE to true; "NK" -> PieceType.KNIGHT to true
    "NG" -> PieceType.SILVER to true; "UM" -> PieceType.BISHOP to true; "RY" -> PieceType.ROOK to true
    else -> null
}

// CSAの升目表記（筋の数字, 段の数字）を内部の (row, col) に変換する。
// 指し手表記 ("+7776FU" 等) と同じ変換式 (col = 9-筋, row = 段-1)。
private fun csaSquareToPos(fileDigit: Char, rankDigit: Char): Pair<Int, Int> =
    Pair((rankDigit - '0') - 1, 9 - (fileDigit - '0'))

data class CsaInitialPosition(
    val board: Map<Pair<Int, Int>, Piece>,
    val senteHand: Map<PieceType, Int>,
    val goteHand: Map<PieceType, Int>,
    val turn: Player
)

// CSAのヘッダー部（PI／P1-P9／P+／P-／手番行）を解析し、駒落ちなど非標準の
// 初期配置にも対応する。該当する行が無ければ平手の初期配置を返す。
private fun parseCsaInitialPosition(text: String): CsaInitialPosition {
    var board = createInitialBoard().toMutableMap()
    val senteHand = mutableMapOf<PieceType, Int>()
    val goteHand = mutableMapOf<PieceType, Int>()
    var turn = Player.SENTE
    val squarePieceRegex = Regex("(\\d)(\\d)([A-Z]{2})")

    for (rawLine in text.lines()) {
        val t = rawLine.trim()
        if (t.isEmpty()) continue
        // 指し手行またはゲーム終了行に入ったら初期配置の解析を終える
        if (t.matches(Regex("^[+-]\\d{4}[A-Z]{2}.*")) || t.startsWith("%")) break

        when {
            t == "+" -> turn = Player.SENTE
            t == "-" -> turn = Player.GOTE
            t.startsWith("PI") -> {
                // 平手から指定升の駒を取り除く形式（駒落ちの標準的な表記）
                board = createInitialBoard().toMutableMap()
                squarePieceRegex.findAll(t.removePrefix("PI")).forEach { m ->
                    board.remove(csaSquareToPos(m.groupValues[1][0], m.groupValues[2][0]))
                }
            }
            t.length >= 2 && t[0] == 'P' && t[1] in '1'..'9' -> {
                // 盤面を1段ずつすべて明示する形式（P{段}が9升×3文字=27文字続く）
                val row = (t[1] - '0') - 1
                // 行末の空き升 " * " の空白は trim() で消えるので、9升分 (27文字) に戻す
                val body = t.substring(2).padEnd(27)
                for (col in 0 until 9) {
                    val start = col * 3
                    if (start + 3 > body.length) break
                    val cell = body.substring(start, start + 3)
                    val pos = Pair(row, col)
                    val sign = cell[0]
                    if (sign != '+' && sign != '-') { board.remove(pos); continue }
                    val (type, promoted) = csaCodeToPiece(cell.substring(1, 3)) ?: continue
                    board[pos] = Piece(type, if (sign == '+') Player.SENTE else Player.GOTE, promoted)
                }
            }
            t.startsWith("P+") || t.startsWith("P-") -> {
                // 駒別に升目（持ち駒は00）を指定する形式
                val owner = if (t.startsWith("P+")) Player.SENTE else Player.GOTE
                val hand = if (owner == Player.SENTE) senteHand else goteHand
                squarePieceRegex.findAll(t.drop(2)).forEach { m ->
                    val fileDigit = m.groupValues[1][0]; val rankDigit = m.groupValues[2][0]
                    val (type, promoted) = csaCodeToPiece(m.groupValues[3]) ?: return@forEach
                    if (fileDigit == '0' && rankDigit == '0') {
                        hand[type] = (hand[type] ?: 0) + 1
                    } else {
                        board[csaSquareToPos(fileDigit, rankDigit)] = Piece(type, owner, promoted)
                    }
                }
            }
        }
    }
    return CsaInitialPosition(board.toMap(), senteHand.toMap(), goteHand.toMap(), turn)
}

// gameResult (アプリ内部の日本語表記) を標準CSAの対局終了タグに変換する。
// 該当タグが無い/不明な場合は "中断" として扱う。
private fun gameResultToCsaEndTag(gameResult: String): String = when {
    gameResult.contains("投了") -> "%TORYO"
    gameResult.contains("時間切れ") -> "%TIME_UP"
    gameResult.contains("入玉") -> "%KACHI"
    gameResult.contains("詰み") -> "%TSUMI"
    // 反則勝ち（KIF の「反則勝ち」行由来）は相手側の反則として記録する
    gameResult.startsWith("先手勝ち（反則勝ち）") -> "%-ILLEGAL_ACTION"
    gameResult.startsWith("後手勝ち（反則勝ち）") -> "%+ILLEGAL_ACTION"
    gameResult.contains("反則") -> "%ILLEGAL_MOVE"
    gameResult.contains("千日手") -> "%SENNICHITE"
    gameResult.contains("持将棋") -> "%JISHOGI"
    gameResult.contains("引き分け") -> "%HIKIWAKE"
    else -> "%CHUDAN"
}

fun exportMainLineToCsa(
    rootNode: KifuNode,
    senteName: String,
    goteName: String,
    // null の場合は従来通り常に %TORYO を出力する（メニューの「本譜をエクスポート」用、
    // 対局途中でも共有できるようにするための簡易挙動）。値を渡した場合は実際の結果に
    // 応じたタグに変換する（過去棋譜の一括エクスポート用）。
    gameResult: String? = null,
    gameDate: String? = null
): String {
    val sb = StringBuilder()
    sb.appendLine("V2.2")
    sb.appendLine("N+$senteName")
    sb.appendLine("N-$goteName")
    gameDate?.let { sb.appendLine("\$START_TIME:$it") }

    for (rank in 0 until 9) {
        sb.append("P${rank + 1}")
        for (col in 0 until 9) {
            val piece = rootNode.board[Pair(rank, col)]
            if (piece == null) {
                sb.append(" * ")
            } else {
                val sign = if (piece.owner == Player.SENTE) "+" else "-"
                sb.append("$sign${pieceTypeToCsa(piece.type, piece.isPromoted)}")
            }
        }
        sb.appendLine()
    }
    if (rootNode.senteHand.isNotEmpty()) {
        sb.append("P+")
        rootNode.senteHand.forEach { (type, count) -> repeat(count) { sb.append("00${pieceTypeToCsa(type, false)}") } }
        sb.appendLine()
    }
    if (rootNode.goteHand.isNotEmpty()) {
        sb.append("P-")
        rootNode.goteHand.forEach { (type, count) -> repeat(count) { sb.append("00${pieceTypeToCsa(type, false)}") } }
        sb.appendLine()
    }
    sb.appendLine(if (rootNode.currentPlayer == Player.SENTE) "+" else "-")

    var node = rootNode
    while (true) {
        val next = node.children.firstOrNull { !it.isPvBranch } ?: break
        val to = next.lastTo ?: break
        val from = next.lastFrom
        val turn = if (node.currentPlayer == Player.SENTE) "+" else "-"
        val destPiece = next.board[to] ?: break
        val toFile = 9 - to.second; val toRank = to.first + 1
        val moveStr = if (from == null) {
            "${turn}00${toFile}${toRank}${pieceTypeToCsa(destPiece.type, destPiece.isPromoted)}"
        } else {
            val fromFile = 9 - from.second; val fromRank = from.first + 1
            "${turn}${fromFile}${fromRank}${toFile}${toRank}${pieceTypeToCsa(destPiece.type, destPiece.isPromoted)}"
        }
        sb.appendLine(moveStr)
        node = next
    }
    sb.append(if (gameResult == null) "%TORYO" else gameResultToCsaEndTag(gameResult))
    return sb.toString()
}

private val kifEndLineRegex =
    Regex("""^(\d+)\s+(投了|切れ負け|時間切れ|反則負け|詰み|入玉勝ち|宣言勝ち|反則勝ち|千日手|持将棋|中断)(?:\s|\(|$)""")

fun extractGameResult(text: String): String? {
    var lastTurn: Char? = null
    val goteFirst = kifGoteMovesFirst(text)
    for (line in text.lines()) {
        val t = line.trim()
        // CSA は1行にカンマ区切りで複数の手を書けるので、行の最後の手で判定する
        if (t.matches(Regex("[+-]\\d{4}[A-Z]{2}.*"))) {
            Regex("(?:^|,)([+-])\\d{4}[A-Z]{2}").findAll(t).lastOrNull()?.let { lastTurn = it.groupValues[1][0] }
        }
        if (t.startsWith("結果：") || t.startsWith("結果:")) {
            val v = t.substringAfterLast("：").substringAfterLast(":").trim()
            if (v.isNotEmpty()) return v
        }
        val kifMatch = Regex("""まで\d+手で(先手|後手)の勝ち""").find(t)
        if (kifMatch != null) return "${kifMatch.groupValues[1]}勝ち"
        // KIF の終局行（例: "109 投了   ( 0:03/00:04:42)"）。手数が奇数なら先手の手番での終局（駒落ち・後手番の局面図からは逆）。
        // 「まで〜の勝ち」行が無い棋譜（将棋ウォーズ等）でも勝敗を取れるようにする
        kifEndLineRegex.find(t)?.let { m ->
            val moverIsSente = (m.groupValues[1].toInt() % 2 == 1) != goteFirst
            val mover = if (moverIsSente) "先手" else "後手"
            val other = if (moverIsSente) "後手" else "先手"
            when (m.groupValues[2]) {
                // 手番側の負け
                "投了" -> return "${other}勝ち（投了）"
                "切れ負け", "時間切れ" -> return "${other}勝ち（時間切れ）"
                "反則負け" -> return "${other}勝ち（反則負け）"
                "詰み" -> return "${other}勝ち（詰み）"
                // 手番側の勝ち
                "入玉勝ち", "宣言勝ち" -> return "${mover}勝ち（入玉宣言）"
                "反則勝ち" -> return "${mover}勝ち（反則勝ち）"
                "千日手", "持将棋", "中断" -> return m.groupValues[2]
            }
        }
        // %TORYO/%TIME_UP/%ILLEGAL_MOVE: 手番側（lastTurnの相手）が負け
        // %KACHI/%TSUMI: 最後に指した側が勝ち
        when (t) {
            "%TORYO"          -> return when (lastTurn) { '+' -> "先手勝ち（投了）";      '-' -> "後手勝ち（投了）";      else -> null }
            "%TIME_UP"        -> return when (lastTurn) { '+' -> "先手勝ち（時間切れ）";  '-' -> "後手勝ち（時間切れ）";  else -> null }
            "%ILLEGAL_MOVE"   -> return when (lastTurn) { '+' -> "先手勝ち（反則負け）";  '-' -> "後手勝ち（反則負け）";  else -> null }
            "%KACHI"          -> return when (lastTurn) { '+' -> "後手勝ち（入玉宣言）";  '-' -> "先手勝ち（入玉宣言）";  else -> null }
            "%TSUMI"          -> return when (lastTurn) { '+' -> "先手勝ち（詰み）";      '-' -> "後手勝ち（詰み）";      else -> null }
            "%+ILLEGAL_ACTION"-> return "後手勝ち（先手反則）"
            "%-ILLEGAL_ACTION"-> return "先手勝ち（後手反則）"
            "%HIKIWAKE"       -> return "引き分け（入玉）"
            "%SENNICHITE"     -> return "千日手"
            "%JISHOGI"        -> return "持将棋"
            "%CHUDAN"         -> return "中断"
            "%MAX_MOVES"      -> return "最大手数"
            "%FUZUMI"         -> return "不詰"
            "%ERROR"          -> return "エラー"
        }
        if (t.startsWith("'")) when {
            t.contains("先手勝ち") -> return "先手勝ち"
            t.contains("後手勝ち") -> return "後手勝ち"
            t.contains("引き分け") -> return "引き分け"
            t.contains("持将棋") -> return "持将棋"
            t.contains("千日手") -> return "千日手"
        }
        if (t in listOf("持将棋", "千日手", "引き分け")) return t
    }
    return null
}

data class PlayerNames(val sente: String?, val gote: String?)

fun extractPlayerNames(text: String): PlayerNames {
    var sente: String? = null; var gote: String? = null
    text.lines().forEach { line ->
        val t = line.trim()
        when {
            t.startsWith("先手：") || t.startsWith("先手:") -> sente = t.substringAfter("：").substringAfter(":").trim().ifEmpty { null }
            t.startsWith("後手：") || t.startsWith("後手:") -> gote = t.substringAfter("：").substringAfter(":").trim().ifEmpty { null }
            t.startsWith("N+") -> sente = t.removePrefix("N+").trim().ifEmpty { null }
            t.startsWith("N-") -> gote = t.removePrefix("N-").trim().ifEmpty { null }
        }
    }
    return PlayerNames(sente, gote)
}

// KIF の「手合割」の駒落ちで、上手（後手）が取り除く駒の升。平手・未対応の手合は null。
// 「左」「右」は上手から見た向きで、上手の左は1筋側（香落ち = 1一の香を落とす）
private fun kifHandicapRemovedSquares(name: String): List<Pair<Int, Int>>? {
    fun sq(file: Int, rank: Int) = Pair(rank - 1, 9 - file)
    val rook = sq(8, 2); val bishop = sq(2, 2)
    val lanceL = sq(1, 1); val lanceR = sq(9, 1)
    val knightL = sq(2, 1); val knightR = sq(8, 1)
    val silvers = listOf(sq(3, 1), sq(7, 1)); val golds = listOf(sq(4, 1), sq(6, 1))
    val twoPieces = listOf(rook, bishop)
    return when (name) {
        "香落ち" -> listOf(lanceL)
        "右香落ち" -> listOf(lanceR)
        "角落ち" -> listOf(bishop)
        "飛車落ち" -> listOf(rook)
        "飛香落ち" -> listOf(rook, lanceL)
        "二枚落ち" -> twoPieces
        "三枚落ち" -> twoPieces + lanceL
        "四枚落ち" -> twoPieces + lanceL + lanceR
        "五枚落ち" -> twoPieces + lanceL + lanceR + knightL
        "左五枚落ち" -> twoPieces + lanceL + lanceR + knightR
        "六枚落ち" -> twoPieces + lanceL + lanceR + knightL + knightR
        "八枚落ち" -> twoPieces + lanceL + lanceR + knightL + knightR + silvers
        "十枚落ち" -> twoPieces + lanceL + lanceR + knightL + knightR + silvers + golds
        else -> null
    }
}

private fun kanjiNumber(s: String): Int? {
    if (s.isEmpty()) return 1
    s.toIntOrNull()?.let { return it }
    val digits = "一二三四五六七八九"
    var n = 0; var cur = 0
    for (c in s) {
        when {
            c == '十' -> { n += if (cur == 0) 10 else cur * 10; cur = 0 }
            digits.indexOf(c) >= 0 -> cur = digits.indexOf(c) + 1
            else -> return null
        }
    }
    return n + cur
}

private fun bodPieceOf(c: Char): Pair<PieceType, Boolean>? = when (c) {
    '玉', '王' -> PieceType.KING to false
    '飛' -> PieceType.ROOK to false; '龍', '竜' -> PieceType.ROOK to true
    '角' -> PieceType.BISHOP to false; '馬' -> PieceType.BISHOP to true
    '金' -> PieceType.GOLD to false
    '銀' -> PieceType.SILVER to false; '全' -> PieceType.SILVER to true
    '桂' -> PieceType.KNIGHT to false; '圭' -> PieceType.KNIGHT to true
    '香' -> PieceType.LANCE to false; '杏' -> PieceType.LANCE to true
    '歩' -> PieceType.PAWN to false; 'と' -> PieceType.PAWN to true
    else -> null
}

// KIF の持駒行の値（例: "歩二　香"、"なし"）を解析する
private fun parseBodHand(value: String): Map<PieceType, Int> {
    val hand = mutableMapOf<PieceType, Int>()
    value.split(Regex("[\\s　]+")).filter { it.isNotEmpty() }.forEach { token ->
        val (type, promoted) = bodPieceOf(token[0]) ?: return@forEach
        if (promoted || type == PieceType.KING) return@forEach
        val count = kanjiNumber(token.substring(1)) ?: return@forEach
        if (count > 0) hand[type] = (hand[type] ?: 0) + count
    }
    return hand
}

// KIF の局面図（BOD 形式: "| ・v飛 ・ …|一" の9行と持駒行、手番行）を読む。局面図が無ければ null
private data class BodPosition(
    val board: Map<Pair<Int, Int>, Piece>,
    val senteHand: Map<PieceType, Int>,
    val goteHand: Map<PieceType, Int>,
    val turn: Player
)

private fun parseKifBod(text: String): BodPosition? {
    val board = mutableMapOf<Pair<Int, Int>, Piece>()
    var senteHand: Map<PieceType, Int> = emptyMap()
    var goteHand: Map<PieceType, Int> = emptyMap()
    var turn = Player.SENTE
    var rows = 0
    val handRegex = Regex("""^(先手|後手|下手|上手)の持駒[：:](.*)$""")
    for (line in text.lines()) {
        val t = line.trim()
        if (t.startsWith("手数") || Regex("""^[0-9]+\s""").containsMatchIn(t)) break  // 指し手セクション開始（Android の \d は全角数字にも一致するので [0-9] で判定する）
        handRegex.find(t)?.let { m ->
            val hand = parseBodHand(m.groupValues[2])
            if (m.groupValues[1] == "先手" || m.groupValues[1] == "下手") senteHand = hand else goteHand = hand
        }
        when (t) {
            "先手番", "下手番" -> turn = Player.SENTE
            "後手番", "上手番" -> turn = Player.GOTE
        }
        if (t.startsWith("|") && t.lastIndexOf('|') > 0 && rows < 9) {
            val body = t.substring(1, t.lastIndexOf('|'))
            if (body.length < 18) continue
            for (col in 0 until 9) {
                val mark = body[col * 2]; val pc = body[col * 2 + 1]
                val (type, promoted) = bodPieceOf(pc) ?: continue
                board[Pair(rows, col)] = Piece(type, if (mark == 'v' || mark == 'V') Player.GOTE else Player.SENTE, promoted)
            }
            rows++
        }
    }
    if (rows != 9) return null
    return BodPosition(board, senteHand, goteHand, turn)
}

// KIF で1手目を後手が指すか（駒落ち、または局面図が「後手番」）。手数の偶奇から手番を判定するのに使う
private fun kifGoteMovesFirst(text: String): Boolean {
    for (line in text.lines()) {
        val t = line.trim()
        if (t.startsWith("手数") || Regex("""^[0-9]+\s""").containsMatchIn(t)) break
        if (t == "後手番" || t == "上手番") return true
        if (t == "先手番" || t == "下手番") return false
        Regex("""^手合割[：:]\s*(\S+)""").find(t)?.let { m ->
            if (kifHandicapRemovedSquares(m.groupValues[1]) != null) return true
        }
    }
    return false
}

fun parseKif(text: String, root: KifuNode, onSaveRequested: (KifuNode) -> Unit): KifuNode? {
    var tempNode = root; var lastToPos: Pair<Int, Int>? = null

    // ヘッダーから持ち時間を抽出（指し手行が来る前まで走査）
    var initialMs: Long? = null
    for (line in text.lines()) {
        val t = line.trim()
        // 指し手セクション開始（局面図の筋番号 "９ ８ ７…" は全角なので半角数字だけで判定する）
        if (t.isNotEmpty() && t[0] in '0'..'9') break
        Regex("""持ち時間[：:][各両]?(\d+)分""").find(t)?.let { m ->
            initialMs = m.groupValues[1].toLong() * 60000L
        }
        Regex("""\${'$'}TIME_LIMIT:(\d+):(\d+)""").find(t)?.let { m ->
            initialMs = (m.groupValues[1].toLong() * 60 + m.groupValues[2].toLong()) * 60000L
        }
        // 駒落ち: 上手（後手）の駒を取り除き、上手から指す
        Regex("""^手合割[：:]\s*(\S+)""").find(t)?.let { m ->
            kifHandicapRemovedSquares(m.groupValues[1])?.let { removed ->
                root.board = createInitialBoard() - removed.toSet()
                root.currentPlayer = Player.GOTE
            }
        }
    }
    // 局面図があれば開始局面をその局面にする（手合割より優先）
    parseKifBod(text)?.let { pos ->
        root.board = pos.board; root.senteHand = pos.senteHand; root.goteHand = pos.goteHand
        root.currentPlayer = pos.turn
    }
    // 0手目に初期持ち時間をセット（持ち時間不明なら消費0として -1L）
    root.senteRemainingMs = initialMs ?: -1L
    root.goteRemainingMs = initialMs ?: -1L
    var senteConsumedMs = 0L
    var goteConsumedMs = 0L

    val moveLineRegex = Regex("""^[0-9]+\s+(.+?)(?:\s*\(\s*\d+:\d+\s*/\s*(\d+):(\d+):(\d+)\s*\))?\s*$""")
    val variationRegex = Regex("""^変化[：:]\s*(\d+)手""")
    // 本譜の最後の局面（変化の手順を読む前に記録しておく）
    var mainLineEnd: KifuNode? = null
    text.lines().forEach { rawLine ->
        val line = rawLine.trim()
        if (line.startsWith("*") || line.startsWith("#")) return@forEach
        // 「変化：N手」以降はN手目の別の手順。直前に読んだ手順のN-1手目の局面から分岐させる
        variationRegex.find(line)?.let { m ->
            if (mainLineEnd == null) mainLineEnd = tempNode
            val branchMove = m.groupValues[1].toInt()
            var p = tempNode
            while (p.moveCount > branchMove - 1 && p.parent != null) p = p.parent!!
            tempNode = p
            lastToPos = p.lastTo
            // 分岐点までの消費時間に戻す（残り時間 = 持ち時間 - 消費、不明なら -(消費+1) で格納）
            fun consumedOf(rem: Long?) = when {
                rem == null -> 0L
                initialMs != null -> initialMs!! - rem
                else -> -rem - 1L
            }
            senteConsumedMs = consumedOf(p.senteRemainingMs)
            goteConsumedMs = consumedOf(p.goteRemainingMs)
            return@forEach
        }
        if (listOf("中断", "投了", "持将棋", "千日手", "切れ負け", "詰み", "まで").any { line.contains(it) }) return@forEach
        val lineMatch = moveLineRegex.find(line) ?: return@forEach
        val movePart = lineMatch.groupValues[1].trim()

        // 累計消費時間（HH:MM:SS）の抽出
        val cumH = lineMatch.groupValues[2].toLongOrNull()
        val cumM = lineMatch.groupValues[3].toLongOrNull()
        val cumS = lineMatch.groupValues[4].toLongOrNull()
        val cumulativeMs = if (cumH != null && cumM != null && cumS != null)
            (cumH * 3600 + cumM * 60 + cumS) * 1000L else null
        try {
            val toPos = if (movePart.startsWith("同")) lastToPos ?: return@forEach else {
                // 筋は全角 ("７六歩") と半角 ("7六歩") のどちらも受け付ける
                val col = "１２３４５６７８９".indexOf(movePart[0]).takeIf { it >= 0 } ?: "123456789".indexOf(movePart[0])
                val row = "一二三四五六七八九".indexOf(movePart[1])
                if (col == -1 || row == -1) return@forEach
                Pair(row, 8 - col)
            }
            lastToPos = toPos
            val isDrop = movePart.contains("打")
            val fromMatch = Regex("""\((\d)(\d)\)""").find(movePart)
            val fromPos = if (isDrop) null else fromMatch?.let { Pair(it.groupValues[2].toInt() - 1, 9 - it.groupValues[1].toInt()) } ?: return@forEach
            val piece = if (isDrop) {
                val type = PieceType.entries.find { movePart.contains(it.label) } ?: return@forEach
                Piece(type, tempNode.currentPlayer)
            } else {
                tempNode.board[fromPos!!] ?: return@forEach
            }
            // 「成」でも「不成」「成銀」(成駒の移動) は成りではない
            val promote = !piece.isPromoted && piece.type.promotedLabel != null && movePart.contains("成") &&
                !movePart.contains("不成") && !movePart.contains("成${piece.type.label}")
            val label = if (isDrop) {
                "${9 - toPos.second}${when (toPos.first) {
                    0 -> "一"; 1 -> "二"; 2 -> "三"; 3 -> "四"; 4 -> "五"; 5 -> "六"; 6 -> "七"; 7 -> "八"; 8 -> "九"
                    else -> ""
                }}${piece.type.label}打"
            } else {
                val fp = fromPos ?: return@forEach  // ここで non-null にする
                formatUsiMove(
                    "${9 - fp.second}${('a' + fp.first)}${9 - toPos.second}${('a' + toPos.first)}${if (promote) "+" else ""}",
                    tempNode.board,
                    tempNode.lastTo
                )
            }

            executeMove(fromPos, toPos, piece, tempNode.board[toPos], promote, tempNode, label, false, onSaveRequested) { tempNode = it }

            // 残り時間をノードにセット（指した側 = tempNode.currentPlayer の反対）
            if (cumulativeMs != null) {
                if (tempNode.currentPlayer == Player.GOTE) {
                    senteConsumedMs = cumulativeMs
                } else {
                    goteConsumedMs = cumulativeMs
                }
                if (initialMs != null) {
                    tempNode.senteRemainingMs = initialMs - senteConsumedMs
                    tempNode.goteRemainingMs = initialMs - goteConsumedMs
                } else {
                    // 持ち時間不明 → 消費時間を -(consumed+1) で格納（UIで「消費 X:XX」表示）
                    tempNode.senteRemainingMs = -(senteConsumedMs + 1L)
                    tempNode.goteRemainingMs = -(goteConsumedMs + 1L)
                }
            }
        } catch (e: Exception) { Log.e("parseKif", "Error: ${e.message}, line: $line") }
    }
    val end = mainLineEnd ?: tempNode
    return if (end != root) end else null
}

fun parseCsa(text: String, root: KifuNode, onSaveRequested: (KifuNode) -> Unit): KifuNode? {
    // 駒落ちなど非標準の初期配置（PI/P1-P9/P+/P-）を反映する
    val initialPosition = parseCsaInitialPosition(text)
    root.board = initialPosition.board
    root.senteHand = initialPosition.senteHand
    root.goteHand = initialPosition.goteHand
    root.currentPlayer = initialPosition.turn

    var tempNode = root
    val moveRegex = Regex("^[+-](\\d{2})(\\d{2})([A-Z]{2})")

    // ヘッダーから持ち時間を抽出（ヘッダー全行を走査して優先度順に上書き）
    var initialSenteMs: Long? = null
    var initialGoteMs: Long? = null
    var fischerIncrementMs: Long = 0L
    for (line in text.lines()) {
        val t = line.trim()
        // 指し手行（+/-で始まる）またはゲーム内容に入ったら終了
        if (t.matches(Regex("[+-]\\d{4}[A-Z]{2}.*")) || t.startsWith("%")) break

        // V2.2: $TIME_LIMIT:HH:MM+SS（HH=時間、MM=分）
        Regex("""\${'$'}TIME_LIMIT:(\d+):(\d+)(?:\+\d+)?""").find(t)?.let { m ->
            val ms = (m.groupValues[1].toLong() * 60 + m.groupValues[2].toLong()) * 60000L
            if (initialSenteMs == null) initialSenteMs = ms
            if (initialGoteMs == null) initialGoteMs = ms
        }
        // V3.0: $TIME:initial+byoyomi+fisher（秒単位、小数あり）共通
        Regex("""\${'$'}TIME:([\d.]+)\+[\d.]+\+([\d.]+)""").find(t)?.let { m ->
            val ms = (m.groupValues[1].toDoubleOrNull() ?: 0.0).times(1000).toLong()
            initialSenteMs = ms; initialGoteMs = ms
            if (fischerIncrementMs == 0L) fischerIncrementMs = (m.groupValues[2].toDoubleOrNull() ?: 0.0).times(1000).toLong()
        }
        // V3.0: $TIME+: 先手個別
        Regex("""\${'$'}TIME\+:([\d.]+)\+""").find(t)?.let { m ->
            initialSenteMs = (m.groupValues[1].toDoubleOrNull() ?: 0.0).times(1000).toLong()
        }
        // V3.0: $TIME-: 後手個別
        Regex("""\${'$'}TIME-:([\d.]+)\+""").find(t)?.let { m ->
            initialGoteMs = (m.groupValues[1].toDoubleOrNull() ?: 0.0).times(1000).toLong()
        }
        // 旧形式フォールバック: $TOTAL_TIME:秒数
        if (t.startsWith("\$TOTAL_TIME:")) {
            t.substringAfter(":").trim().toLongOrNull()?.let {
                if (initialSenteMs == null) initialSenteMs = it * 1000L
                if (initialGoteMs == null) initialGoteMs = it * 1000L
            }
        }
        // フラッドゲート形式: $EVENT:...floodgate-初期秒-加算秒[F]...
        Regex("""\${'$'}EVENT:.*?floodgate-(\d+)-(\d+)""").find(t)?.let { m ->
            val initialSecs = m.groupValues[1].toLongOrNull() ?: 0L
            val incSecs = m.groupValues[2].toLongOrNull() ?: 0L
            if (initialSenteMs == null) initialSenteMs = initialSecs * 1000L
            if (initialGoteMs == null) initialGoteMs = initialSecs * 1000L
            if (fischerIncrementMs == 0L) fischerIncrementMs = incSecs * 1000L
        }
        // コメント行フィッシャー加算: 'Increment:N（秒）
        Regex("""'Increment:(\d+)""").find(t)?.let { m ->
            val incMs = (m.groupValues[1].toLongOrNull() ?: 0L) * 1000L
            if (fischerIncrementMs == 0L) fischerIncrementMs = incMs
        }
    }

    var senteRemainingMs = initialSenteMs
    var goteRemainingMs = initialGoteMs
    // 0手目に初期持ち時間をセット
    root.senteRemainingMs = initialSenteMs
    root.goteRemainingMs = initialGoteMs
    var lastMovedPlayer: Player? = null

    // CSA は1行にカンマ区切りで複数の文を書ける ("+7776FU,T12" / "+7776FU,-3334FU") ので、文ごとに処理する
    text.lines().flatMap { it.split(',') }.forEach { line ->
        val t = line.trim()

        // T行：直前の指し手の消費時間（秒、小数ミリ秒対応）
        Regex("^T(\\d+(?:\\.\\d{1,3})?)$").find(t)?.let { m ->
            val consumed = (m.groupValues[1].toDoubleOrNull() ?: 0.0).times(1000).toLong()
            when (lastMovedPlayer) {
                Player.SENTE -> {
                    senteRemainingMs = senteRemainingMs?.let { it + fischerIncrementMs - consumed }
                    tempNode.senteRemainingMs = senteRemainingMs
                    tempNode.goteRemainingMs = goteRemainingMs
                }
                Player.GOTE -> {
                    goteRemainingMs = goteRemainingMs?.let { it + fischerIncrementMs - consumed }
                    tempNode.senteRemainingMs = senteRemainingMs
                    tempNode.goteRemainingMs = goteRemainingMs
                }
                else -> {}
            }
            lastMovedPlayer = null
            return@forEach
        }

        moveRegex.find(t)?.let { match ->
            try {
                val movedPlayer = if (t[0] == '+') Player.SENTE else Player.GOTE
                val fromStr = match.groupValues[1]; val toStr = match.groupValues[2]; val pieceStr = match.groupValues[3]
                val fromCol = if (fromStr == "00") null else 9 - (fromStr[0] - '0'); val fromRow = if (fromStr == "00") null else (fromStr[1] - '0') - 1
                val toCol = 9 - (toStr[0] - '0'); val toRow = (toStr[1] - '0') - 1
                val (type, isPromoted) = csaCodeToPiece(pieceStr) ?: return@let
                val fromPos = if (fromCol != null && fromRow != null) Pair(fromRow, fromCol) else null
                val movingPiece = if (fromPos == null) Piece(type, tempNode.currentPlayer) else tempNode.board[fromPos] ?: return@let
                val label = if (fromPos == null) "${toStr[0]}${when(toRow){0->"一";1->"二";2->"三";3->"四";4->"五";5->"六";6->"七";7->"八";8->"九";else->""}}${type.label}打" else formatUsiMove("${fromStr[0]}${('a' + fromRow!!)}${toStr[0]}${('a' + toRow)}${if (isPromoted && !movingPiece.isPromoted) "+" else ""}", tempNode.board, tempNode.lastTo)
                executeMove(fromPos, Pair(toRow, toCol), movingPiece, tempNode.board[Pair(toRow, toCol)], isPromoted && !movingPiece.isPromoted, tempNode, label, false, onSaveRequested) { tempNode = it }
                lastMovedPlayer = movedPlayer
            } catch (e: Exception) {}
        }
    }
    return if (tempNode != root) tempNode else null
}

// USI の局面指定 "sfen <盤面> <手番> <持ち駒> [手数]" を探す
private val usiSfenRegex = Regex("""\bsfen\s+(\S+)\s+([bw])\s+(\S+)""")

// テキストが USI の sfen 局面指定を含むか（棋譜の形式の判定用）
fun containsUsiSfen(text: String): Boolean = usiSfenRegex.containsMatchIn(text)

fun parseKifu(text: String, root: KifuNode, onSaveRequested: (KifuNode) -> Unit): KifuNode? {
    // "position sfen ..." なら開始局面をその局面にする（"startpos" や局面指定なしは平手のまま）
    val sfenMatch = usiSfenRegex.find(text.substringBefore("moves"))
    if (sfenMatch != null) {
        val (boardPart, turnPart, handPart) = sfenMatch.destructured
        val pos = sfenToBoard("$boardPart $turnPart $handPart")
        root.board = pos.board; root.senteHand = pos.senteHand; root.goteHand = pos.goteHand; root.currentPlayer = pos.turn
    }
    val moves = (if (text.contains("moves")) text.substringAfter("moves").trim() else if (sfenMatch != null) "" else text.trim())
        .split(Regex("\\s+")).filter { it.length >= 4 }
    var tempNode = root
    moves.forEach { moveStr ->
        try {
            if (moveStr[1] == '*') {
                val type = when (moveStr[0]) { 'P' -> PieceType.PAWN; 'L' -> PieceType.LANCE; 'N' -> PieceType.KNIGHT; 'S' -> PieceType.SILVER; 'G' -> PieceType.GOLD; 'B' -> PieceType.BISHOP; 'R' -> PieceType.ROOK; else -> return@forEach }
                val toPos = Pair(moveStr[3] - 'a', 9 - (moveStr[2] - '0'))
                executeMove(null, toPos, Piece(type, tempNode.currentPlayer), null, false, tempNode, "${moveStr[2]}${when(toPos.first){0->"一";1->"二";2->"三";3->"四";4->"五";5->"六";6->"七";7->"八";8->"九";else->""}}${type.label}打", false, onSaveRequested) { tempNode = it }
            } else {
                val fromPos = Pair(moveStr[1] - 'a', 9 - (moveStr[0] - '0')); val toPos = Pair(moveStr[3] - 'a', 9 - (moveStr[2] - '0'))
                val piece = tempNode.board[fromPos] ?: return@forEach
                executeMove(fromPos, toPos, piece, tempNode.board[toPos], moveStr.endsWith("+"), tempNode, formatUsiMove(moveStr, tempNode.board, tempNode.lastTo), false, onSaveRequested) { tempNode = it }
            }
        } catch (e: Exception) {}
    }
    // 手が無くても sfen で局面を指定していれば、その局面を読み込む
    return if (tempNode != root || sfenMatch != null) tempNode else null
}

fun applyUsiMoveToNode(
    usiMove: String,
    parentNode: KifuNode,
    onSaveRequested: (KifuNode) -> Unit,
    onUpdate: (KifuNode) -> Unit
) {
    try {
        if (usiMove.length < 4) return
        if (usiMove[1] == '*') {
            val type = when (usiMove[0]) {
                'P' -> PieceType.PAWN; 'L' -> PieceType.LANCE; 'N' -> PieceType.KNIGHT
                'S' -> PieceType.SILVER; 'G' -> PieceType.GOLD; 'B' -> PieceType.BISHOP
                'R' -> PieceType.ROOK; else -> return
            }
            val toPos = Pair(usiMove[3] - 'a', 9 - (usiMove[2] - '0'))
            val rowKanji = when (toPos.first) { 0->"一";1->"二";2->"三";3->"四";4->"五";5->"六";6->"七";7->"八";8->"九";else->"" }
            executeMove(null, toPos, Piece(type, parentNode.currentPlayer), null, false, parentNode, "${usiMove[2]}${rowKanji}${type.label}打", false, onSaveRequested, onUpdate)
        } else {
            val fromPos = Pair(usiMove[1] - 'a', 9 - (usiMove[0] - '0'))
            val toPos = Pair(usiMove[3] - 'a', 9 - (usiMove[2] - '0'))
            val piece = parentNode.board[fromPos] ?: return
            executeMove(fromPos, toPos, piece, parentNode.board[toPos], usiMove.endsWith("+"), parentNode, formatUsiMove(usiMove, parentNode.board, parentNode.lastTo), false, onSaveRequested, onUpdate)
        }
    } catch (e: Exception) { Log.e("ShogiGUI", "applyUsiMoveToNode: ${e.message}") }
}

fun applyUsiMove(
    usiMove: String,
    board: Map<Pair<Int, Int>, Piece>,
    player: Player = Player.SENTE
): Map<Pair<Int, Int>, Piece> {
    if (usiMove.length < 4) return board
    val newBoard = board.toMutableMap()
    return try {
        if (usiMove[1] == '*') {
            val type = when (usiMove[0]) {
                'P' -> PieceType.PAWN; 'L' -> PieceType.LANCE; 'N' -> PieceType.KNIGHT
                'S' -> PieceType.SILVER; 'G' -> PieceType.GOLD
                'B' -> PieceType.BISHOP; 'R' -> PieceType.ROOK; else -> return board
            }
            Log.d("applyUsiMove_player", player.toString())
            newBoard[Pair(usiMove[3] - 'a', 9 - (usiMove[2] - '0'))] = Piece(type, player)
            newBoard
        } else {
            val fromPos = Pair(usiMove[1] - 'a', 9 - (usiMove[0] - '0'))
            val toPos = Pair(usiMove[3] - 'a', 9 - (usiMove[2] - '0'))
            val piece = newBoard[fromPos] ?: return board
            newBoard.remove(fromPos)
            newBoard[toPos] = piece.copy(isPromoted = piece.isPromoted || usiMove.endsWith("+"))
            newBoard
        }
    } catch (e: Exception) { board }
}

fun extractGameDate(text: String): String? {
    for (line in text.lines()) {
        val t = line.trim()
        when {
            t.startsWith("開始日時：") || t.startsWith("開始日時:") -> {
                val v = if (t.contains("：")) t.substringAfter("：").trim()
                        else t.substringAfter(":").trim()
                if (v.isNotEmpty()) return v
            }
            t.startsWith("\$START_TIME:") -> {
                val v = t.substringAfter(":").trim()
                if (v.isNotEmpty()) return v
            }
        }
    }
    return null
}

fun rowToKanji(c: Char) = when (c) {
    'a' -> "一"; 'b' -> "二"; 'c' -> "三"; 'd' -> "四"; 'e' -> "五"
    'f' -> "六"; 'g' -> "七"; 'h' -> "八"; 'i' -> "九"
    else -> c.toString()
}

// (row, col) → USI 座標文字列 (例: row=0,col=6 → "3a")
private fun squareToUsi(pos: Pair<Int, Int>): String {
    val file = 9 - pos.second
    val rank = 'a' + pos.first
    return "$file$rank"
}

// 親ノード→子ノード間の USI 手を再構成する。取得できない場合は null を返す
fun nodeToUsiMove(parent: KifuNode, child: KifuNode): String? {
    val to = child.lastTo ?: return null
    val toStr = squareToUsi(to)
    val from = child.lastFrom
    return if (from == null) {
        // 打ち駒：どの駒が減ったかで判定
        val player = parent.currentPlayer
        val parentHand = if (player == Player.SENTE) parent.senteHand else parent.goteHand
        val childHand  = if (player == Player.SENTE) child.senteHand  else child.goteHand
        val dropped = PieceType.entries.find { (parentHand[it] ?: 0) > (childHand[it] ?: 0) } ?: return null
        val ch = when (dropped) {
            PieceType.ROOK   -> "R"; PieceType.BISHOP -> "B"; PieceType.GOLD   -> "G"
            PieceType.SILVER -> "S"; PieceType.KNIGHT -> "N"; PieceType.LANCE  -> "L"
            PieceType.PAWN   -> "P"; else -> return null
        }
        "$ch*$toStr"
    } else {
        val fromStr = squareToUsi(from)
        val promoted = !(parent.board[from]?.isPromoted ?: false) && (child.board[to]?.isPromoted ?: false)
        "$fromStr$toStr${if (promoted) "+" else ""}"
    }
}

// parent から child への 1 手が、手番の側の駒を動かす (打つ) 手で、二歩でもないか
fun isPlausibleStep(parent: KifuNode, child: KifuNode): Boolean {
    val to = child.lastTo ?: return false
    val player = parent.currentPlayer
    if (parent.board[to]?.owner == player) return false
    val moved = child.board[to] ?: return false
    if (moved.owner != player) return false
    val from = child.lastFrom
    if (from != null) return parent.board[from]?.owner == player
    if (moved.type == PieceType.PAWN) {
        val twoPawns = parent.board.any { (pos, pc) -> pos.second == to.second && pc.owner == player && pc.type == PieceType.PAWN && !pc.isPromoted }
        if (twoPawns) return false
    }
    return true
}

// rootNode から currentNode までの指し手列を使った position コマンドを生成する
fun buildPositionCommand(rootNode: KifuNode, currentNode: KifuNode): String? {
    val path = mutableListOf<KifuNode>()
    var p: KifuNode? = currentNode
    while (p != null) { path.add(0, p); if (p === rootNode) break; p = p.parent }
    if (path.isEmpty() || path[0] !== rootNode) return null

    // 途中に局面編集で作った局面があれば、指し手ではつながらないので、最後のその局面を開始局面にする
    val start = path.indexOfLast { it.moveLabel == EDITED_POSITION_LABEL }.coerceAtLeast(0)
    val base = path[start]
    val rootSfen = boardToSfen(base.board, base.currentPlayer, base.senteHand, base.goteHand)
    if (rootSfen.isEmpty()) return null

    val moves = mutableListOf<String>()
    for (i in start + 1 until path.size) {
        // 手番でない側の手・二歩など、エンジンが受け付けない手が手順にあれば (壊れた棋譜)、
        // 手順は送らない (呼び出し側が今の局面だけを送る)。送るとエンジンがエラーで落ち続ける
        if (!isPlausibleStep(path[i - 1], path[i])) return null
        moves.add(nodeToUsiMove(path[i - 1], path[i]) ?: return null)
    }
    return "position sfen $rootSfen" + if (moves.isEmpty()) "" else " moves ${moves.joinToString(" ")}"
}
