package com.tksoft.shogigui

import android.graphics.Bitmap
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sqrt

// 盤のマスの画像から駒を見分ける小さな CNN。学習は tools/board_recognition/train.py で行い、
// 重み (assets/board_cnn.weights) をここで読んで、端末の中だけで計算する (ライブラリもサーバーも使わない)
class BoardCnn(input: InputStream) {
    private class Conv(val outC: Int, val inC: Int, val w: FloatArray, val b: FloatArray)
    private class Dense(val out: Int, val inN: Int, val w: FloatArray, val b: FloatArray)

    val numClasses: Int
    val cell: Int
    private val convs: List<Conv>
    private val dense: List<Dense>

    init {
        val buf = ByteBuffer.wrap(input.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        val magic = ByteArray(4).also { buf.get(it) }
        require(String(magic) == "SGCN") { "not a board CNN weights file" }
        require(buf.int == 1) { "unsupported weights version" }
        numClasses = buf.int
        cell = buf.int
        val nConv = buf.int
        fun floats(n: Int) = FloatArray(n).also { buf.asFloatBuffer().get(it); buf.position(buf.position() + n * 4) }
        convs = List(nConv) {
            val o = buf.int; val i = buf.int
            Conv(o, i, floats(o * i * 9), floats(o))
        }
        dense = List(2) {
            val o = buf.int; val i = buf.int
            Dense(o, i, floats(o * i), floats(o))
        }
    }

    // 入力の枚数。1 = 明るさだけ、2 = 明るさと赤さ (R - G)
    val channels: Int get() = convs[0].inC

    // input: channels 枚の cell*cell (0..255)。明るさ、続いて赤さ。返り値はクラスごとの確率
    fun classify(input: FloatArray): FloatArray {
        // 明るさは 1 枚ごとに平均 0・標準偏差 1 に、赤さは平均を引いて 32 で割る (学習と同じ)
        val n = cell * cell
        val x0 = FloatArray(input.size)
        val mean = (0 until n).sumOf { input[it].toDouble() }.toFloat() / n
        var v = 0f
        for (i in 0 until n) v += (input[i] - mean) * (input[i] - mean)
        val std = max(sqrt(v / (n - 1)), 8f)
        for (i in 0 until n) x0[i] = (input[i] - mean) / std
        if (channels > 1) {
            val rMean = (n until 2 * n).sumOf { input[it].toDouble() }.toFloat() / n
            for (i in n until 2 * n) x0[i] = (input[i] - rMean) / 32f
        }
        var x = x0
        var side = cell
        for (c in convs) {
            x = maxPool(relu(conv3x3(x, c, side)), c.outC, side)
            side /= 2
        }
        val h = relu(denseForward(x, dense[0]))
        return softmax(denseForward(h, dense[1]))
    }

    private fun conv3x3(x: FloatArray, c: Conv, side: Int): FloatArray {
        val out = FloatArray(c.outC * side * side)
        val plane = side * side
        for (o in 0 until c.outC) {
            val ob = o * plane
            java.util.Arrays.fill(out, ob, ob + plane, c.b[o])
            for (i in 0 until c.inC) {
                val ib = i * plane
                val wb = (o * c.inC + i) * 9
                for (ky in 0..2) for (kx in 0..2) {
                    val w = c.w[wb + ky * 3 + kx]
                    val dy = ky - 1; val dx = kx - 1
                    val y0 = max(0, -dy); val y1 = minOf(side, side - dy)
                    val x0 = max(0, -dx); val x1 = minOf(side, side - dx)
                    for (y in y0 until y1) {
                        val orow = ob + y * side
                        val irow = ib + (y + dy) * side + dx
                        for (xx in x0 until x1) out[orow + xx] += w * x[irow + xx]
                    }
                }
            }
        }
        return out
    }

    private fun relu(x: FloatArray): FloatArray { for (i in x.indices) if (x[i] < 0f) x[i] = 0f; return x }

    private fun maxPool(x: FloatArray, ch: Int, side: Int): FloatArray {
        val half = side / 2
        val out = FloatArray(ch * half * half)
        for (c in 0 until ch) for (y in 0 until half) for (xx in 0 until half) {
            val b = c * side * side + 2 * y * side + 2 * xx
            out[c * half * half + y * half + xx] = maxOf(x[b], x[b + 1], x[b + side], x[b + side + 1])
        }
        return out
    }

    private fun denseForward(x: FloatArray, d: Dense): FloatArray = FloatArray(d.out) { o ->
        var s = d.b[o]
        val wb = o * d.inN
        for (i in 0 until d.inN) s += d.w[wb + i] * x[i]
        s
    }

    // テスト用: 確率の対数 (log softmax)
    fun logProbs(input: FloatArray): FloatArray {
        val probs = classify(input)
        return FloatArray(probs.size) { kotlin.math.ln(max(probs[it], 1e-30f)) }
    }

    private fun softmax(z: FloatArray): FloatArray {
        val m = z.max()
        val e = FloatArray(z.size) { exp(z[it] - m) }
        val s = e.sum()
        for (i in e.indices) e[i] /= s
        return e
    }
}

// 盤の写真やスクショから読み取った結果。board は盤上の駒、confidence はマスごとの確からしさ (0..1)
data class RecognizedBoard(
    val board: Map<Pair<Int, Int>, Piece>,
    val confidence: Array<FloatArray>,
    // 詰将棋として読み込む: 盤上にない駒は全部後手の持ち駒にする
    val tsume: Boolean = false,
    // 自信がなくて空きにしたが、ある程度ありそうな駒。局面編集で半透明に見せ、タップすると置ける
    val guesses: Map<Pair<Int, Int>, Piece> = emptyMap(),
    // 盤の外から読み取った持ち駒 (駒の向きで先手・後手を決める)
    val senteHand: Map<PieceType, Int> = emptyMap(),
    val goteHand: Map<PieceType, Int> = emptyMap(),
    // 盤の外から読み取った対局者名 (読めなければ null)
    val senteName: String? = null,
    val goteName: String? = null,
) {
    // 詰将棋にする。玉は後手だけが持つので、盤上の玉は後手の玉にする (「王」は上下が同じ形で、向きでは分からない)。
    // 2 枚あれば確からしい方だけを残す
    fun looksLikeTsume(): Boolean = board.values.count { it.type == PieceType.KING } == 1

    fun asTsume(): RecognizedBoard {
        val kings = board.filterValues { it.type == PieceType.KING }.keys
            .sortedByDescending { confidence[it.first][it.second] }
        val b = board.toMutableMap()
        kings.drop(1).forEach { b.remove(it) }
        kings.firstOrNull()?.let { b[it] = Piece(PieceType.KING, Player.GOTE) }
        return copy(board = b, tsume = true, guesses = guesses.filterValues { it.type != PieceType.KING })
    }

    // 確からしさが低く、見直してほしいマス
    fun uncertainSquares(threshold: Float = 0.6f): Set<Pair<Int, Int>> =
        (0 until 9).flatMap { r -> (0 until 9).map { c -> Pair(r, c) } }
            .filter { (r, c) -> confidence[r][c] < threshold }.toSet()
}

object BoardRecognizer {
    private const val GUESS_MIN = 0.2f
    // 持ち駒: 1 枚だけで駒とみなす確からしさと、よく読めた駒のそばなら駒とみなす確からしさ
    private const val HAND_ALONE = 0.9f
    private const val HAND_NEAR = 0.6f
    // クラスの並びは tools/board_recognition/common.py と同じ: 0=空き、1..14=先手、15..28=後手
    private val KINDS = listOf(
        PieceType.KING to false, PieceType.ROOK to false, PieceType.BISHOP to false, PieceType.GOLD to false,
        PieceType.SILVER to false, PieceType.KNIGHT to false, PieceType.LANCE to false, PieceType.PAWN to false,
        PieceType.ROOK to true, PieceType.BISHOP to true, PieceType.SILVER to true,
        PieceType.KNIGHT to true, PieceType.LANCE to true, PieceType.PAWN to true,
    )

    // 29 = 駒ではないもの、30..37 = 持ち駒の数 2..9 (tools/board_recognition/common.py と同じ)
    private const val OTHER = 29
    private const val DIGIT0 = 30

    fun pieceOf(cls: Int): Piece? {
        if (cls <= 0 || cls > 28) return null
        val k = (cls - 1) % 14
        val (type, promoted) = KINDS[k]
        return Piece(type, if (cls <= 14) Player.SENTE else Player.GOTE, promoted)
    }

    // 盤の四隅 (左上・右上・右下・左下、画像の座標) から 81 マスを切り出して読み取る。
    // 盤は 1筋が右、一段目が上に見える向き (先手から見た向き) とする
    fun recognize(cnn: BoardCnn, bitmap: Bitmap, corners: List<android.graphics.PointF>): RecognizedBoard {
        val size = cnn.cell * 9
        val warped = warpBoard(bitmap, corners, size)
        val px = IntArray(size * size)
        warped.getPixels(px, 0, size, 0, 0, size, size)
        val probsAll = Array(9) { r -> Array(9) { c ->
            val n = cnn.cell * cnn.cell
            val input = FloatArray(n * cnn.channels)
            for (y in 0 until cnn.cell) for (x in 0 until cnn.cell) {
                val p = px[(r * cnn.cell + y) * size + c * cnn.cell + x]
                val red = p shr 16 and 0xff; val green = p shr 8 and 0xff; val blue = p and 0xff
                input[y * cnn.cell + x] = (red * 299 + green * 587 + blue * 114) / 1000f
                // 赤さ: 成駒の赤い字を見分ける
                if (cnn.channels > 1) input[n + y * cnn.cell + x] = maxOf(0, red - green).toFloat()
            }
            cnn.classify(input)
        } }
        return decode(probsAll)
    }

    // 盤の外 (上下左右) から持ち駒を探す。マスと同じくらいの窓を少しずつずらしながら読み、
    // 駒と、その横の数 (「2」「二」など) を見つける。数がなければ、同じ駒が並んでいる枚数を数える。
    // 先手か後手かは駒の向きで決める (後手の持ち駒は逆さまに描かれる)
    fun recognizeHands(cnn: BoardCnn, bitmap: Bitmap, corners: List<android.graphics.PointF>): Pair<Map<PieceType, Int>, Map<PieceType, Int>> {
        val l = corners.minOf { it.x }; val r = corners.maxOf { it.x }
        val t = corners.minOf { it.y }; val b = corners.maxOf { it.y }
        val cw = (r - l) / 9; val ch = (b - t) / 9
        // 「駒ではないもの」と数を学んだモデルでないと、名前などの字を駒と見間違える
        if (cw < 4 || ch < 4 || cnn.numClasses <= DIGIT0) return Pair(emptyMap(), emptyMap())
        // 探す所: 盤の上下 (横長の持ち駒欄) と左右 (駒台)
        val regions = listOf(
            android.graphics.RectF(l - cw, t - 2.6f * ch, r + cw, t - 0.05f * ch),
            android.graphics.RectF(l - cw, b + 0.05f * ch, r + cw, b + 2.6f * ch),
            android.graphics.RectF(l - 3.5f * cw, t - ch, l - 0.05f * cw, b + ch),
            android.graphics.RectF(r + 0.05f * cw, t - ch, r + 3.5f * cw, b + ch),
        )
        val win = cnn.cell
        // 窓 1 つがマスの 0.9 倍になるよう縮める (持ち駒は盤の駒より少し小さく描かれることが多い)
        val scale = win / (0.9f * cw)
        val scaleY = win / (0.9f * ch)
        val stride = win / 3  // 窓を 1/3 ずつずらす (細かくしても見つかる駒はほとんど増えず、遅くなる)
        data class Hit(val x: Float, val y: Float, val cls: Int, val p: Float)
        val hits = java.util.Collections.synchronizedList(mutableListOf<Hit>())
        for (rg in regions) {
            val x0 = rg.left.coerceIn(0f, bitmap.width.toFloat()); val x1 = rg.right.coerceIn(0f, bitmap.width.toFloat())
            val y0 = rg.top.coerceIn(0f, bitmap.height.toFloat()); val y1 = rg.bottom.coerceIn(0f, bitmap.height.toFloat())
            if (x1 - x0 < 0.8f * cw || y1 - y0 < 0.8f * ch) continue
            val sw = ((x1 - x0) * scale).toInt(); val sh = ((y1 - y0) * scaleY).toInt()
            if (sw < win || sh < win) continue
            val crop = Bitmap.createBitmap(bitmap, x0.toInt(), y0.toInt(), (x1 - x0).toInt().coerceAtLeast(1), (y1 - y0).toInt().coerceAtLeast(1))
            val small = Bitmap.createScaledBitmap(crop, sw, sh, true)
            val px = IntArray(sw * sh)
            small.getPixels(px, 0, sw, 0, 0, sw, sh)
            val starts = (0..(sh - win) step stride).flatMap { yy -> (0..(sw - win) step stride).map { xx -> Pair(xx, yy) } }
            java.util.stream.IntStream.range(0, starts.size).parallel().forEach { i ->
                val (wx, wy) = starts[i]
                val n = win * win
                val input = FloatArray(n * cnn.channels)
                var sum = 0f; var sq = 0f
                for (y in 0 until win) for (x in 0 until win) {
                    val p = px[(wy + y) * sw + wx + x]
                    val red = p shr 16 and 0xff; val green = p shr 8 and 0xff; val blue = p and 0xff
                    val g = (red * 299 + green * 587 + blue * 114) / 1000f
                    input[y * win + x] = g
                    if (cnn.channels > 1) input[n + y * win + x] = maxOf(0, red - green).toFloat()
                    sum += g; sq += g * g
                }
                // 無地の所は読まない (速くするため)
                val mean = sum / n
                if (sq / n - mean * mean < 60f) return@forEach
                val prob = cnn.classify(input)
                val best = prob.indices.maxBy { prob[it] }
                // しきい値は撮った写真で確かめて決めた。駒台の駒は傾いて重なっていて読みにくいので、
                // ここでは低めに拾い、後で「よく読めた駒のそば」のものだけを残す
                val isPiece = best in 1..28 && prob[best] >= HAND_NEAR
                val isDigit = best >= DIGIT0 && prob[best] >= 0.5f
                if (isPiece || isDigit) {
                    hits.add(Hit(x0 + (wx + win / 2f) / scale, y0 + (wy + win / 2f) / scaleY, best, prob[best]))
                }
            }
        }
        // 重なった窓は一番確かなものだけを残す
        val kept = mutableListOf<Hit>()
        for (h in hits.sortedByDescending { it.p }) {
            if (kept.none { kotlin.math.abs(it.x - h.x) < 0.55f * cw && kotlin.math.abs(it.y - h.y) < 0.55f * ch }) kept.add(h)
        }
        // 1 枚だけ離れている駒は、よく読めたもの (HAND_ALONE 以上) だけを残す。よく読めた同じ側の駒から
        // 2 マス以内なら、少し自信がなくても駒台の駒とみなす (駒でない所を駒と読んだものは、たいてい 1 つだけ離れている)
        fun isGote(cls: Int) = cls > 14
        val strong = kept.filter { it.cls in 1..28 && it.p >= HAND_ALONE }
        kept.retainAll { h ->
            h.cls >= DIGIT0 || h.p >= HAND_ALONE || strong.any { s ->
                isGote(s.cls) == isGote(h.cls) && kotlin.math.abs(s.x - h.x) < 2 * cw && kotlin.math.abs(s.y - h.y) < 2 * ch
            }
        }
        val digits = kept.filter { it.cls >= DIGIT0 }.toMutableList()
        val sente = mutableMapOf<PieceType, Int>(); val gote = mutableMapOf<PieceType, Int>()
        for (h in kept.filter { it.cls in 1..28 }) {
            val piece = pieceOf(h.cls) ?: continue
            if (piece.type == PieceType.KING) continue
            // 駒のすぐ横 (か下) の数がその駒の枚数
            val d = digits.filter {
                val dx = kotlin.math.abs(it.x - h.x); val dy = kotlin.math.abs(it.y - h.y)
                (dx < 1.3f * cw && dy < 0.6f * ch) || (dx < 0.6f * cw && dy < 1.3f * ch)
            }.minByOrNull { kotlin.math.hypot(it.x - h.x, it.y - h.y) }
            val count = if (d != null) { digits.remove(d); d.cls - DIGIT0 + 2 } else 1
            val hand = if (piece.owner == Player.SENTE) sente else gote
            hand[piece.type] = (hand[piece.type] ?: 0) + count
        }
        return Pair(sente, gote)
    }

    // 台形に写った盤を、真上から見た正方形 (size x size) に直す
    private fun warpBoard(bitmap: Bitmap, corners: List<android.graphics.PointF>, size: Int): Bitmap {
        val src = floatArrayOf(corners[0].x, corners[0].y, corners[1].x, corners[1].y, corners[2].x, corners[2].y, corners[3].x, corners[3].y)
        val s = size.toFloat()
        val dst = floatArrayOf(0f, 0f, s, 0f, s, s, 0f, s)
        val m = android.graphics.Matrix()
        m.setPolyToPoly(src, 0, dst, 0, 4)
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(out)
        canvas.drawColor(android.graphics.Color.WHITE)
        canvas.drawBitmap(bitmap, m, android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG or android.graphics.Paint.ANTI_ALIAS_FLAG))
        return out
    }

    // マスごとの確率から盤を決める。玉が多すぎるなど、ありえない読み取りは確からしさの順に直す
    fun decode(probs: Array<Array<FloatArray>>): RecognizedBoard {
        // 盤の中は空きか駒のどれか。「駒ではないもの」(盤の模様など) や数と読んだマスは空きにする
        val choice = Array(9) { r -> IntArray(9) { c ->
            val p = probs[r][c]
            val best = p.indices.maxBy { p[it] }
            if (best > 28) 0 else best
        } }
        // 自信のない駒も一番ありそうな駒のまま置く (確からしさが低いので「?」が付く)。
        // 撮った写真で確かめると、自信のない駒を空きにするより、そのまま置く方が正しいマスが多かった
        val unsure = Array(9) { BooleanArray(9) }
        // 各陣の玉は 1 枚まで: 確からしさの低い玉は、玉以外で一番確かなものにする
        for (owner in listOf(1, 15)) {
            val kings = (0 until 81).filter { choice[it / 9][it % 9] == owner }
                .sortedByDescending { probs[it / 9][it % 9][owner] }
            for (sq in kings.drop(1)) {
                val p = probs[sq / 9][sq % 9]
                choice[sq / 9][sq % 9] = p.indices.filter { it != owner }.maxBy { p[it] }
            }
        }
        // 二歩: 同じ筋に同じ側の (成っていない) 歩が 2 枚あれば、確からしさの低い方を次の候補にする
        for (pawn in listOf(8, 22)) for (c in 0 until 9) {
            val rows = (0 until 9).filter { choice[it][c] == pawn }.sortedByDescending { probs[it][c][pawn] }
            for (r in rows.drop(1)) {
                val p = probs[r][c]
                choice[r][c] = p.indices.filter { it != pawn }.maxBy { p[it] }
            }
        }
        // 駒の数の上限: 種類ごと (成った駒も元の駒として数える) と全部で 40 枚。
        // 多すぎるときは、その種類の駒のうち、次の候補 (数に余裕のある駒か空き) に変えても確からしさが
        // 一番落ちないもの (確からしさの比が一番小さいもの) を変える。例えば銀が 6 枚あり、うち 2 枚の
        // 次の候補が金なら、その 2 枚を金にする (金と成銀は字の形がよく似ている)
        val limit = mapOf(
            PieceType.KING to 2, PieceType.ROOK to 2, PieceType.BISHOP to 2, PieceType.GOLD to 4,
            PieceType.SILVER to 4, PieceType.KNIGHT to 4, PieceType.LANCE to 4, PieceType.PAWN to 18,
        )
        fun typeAt(sq: Int) = pieceOf(choice[sq / 9][sq % 9])?.type
        fun count(type: PieceType) = (0 until 81).count { typeAt(it) == type }
        while (true) {
            val overType = limit.entries.firstOrNull { (t, max) -> count(t) > max }?.key
            val tooMany = (0 until 81).count { choice[it / 9][it % 9] != 0 } > 40
            if (overType == null && !tooMany) break
            val candidates = (0 until 81).filter { if (overType != null) typeAt(it) == overType else choice[it / 9][it % 9] != 0 }
            var bestSq = -1; var bestAlt = 0; var bestCost = Double.MAX_VALUE
            for (sq in candidates) {
                val p = probs[sq / 9][sq % 9]
                // 駒が多すぎるだけなら空きにするしかない。種類が多すぎるなら、数に余裕のある別の種類にもできる
                val alt = (0..28).filter { k ->
                    k == 0 || (overType != null && pieceOf(k)!!.type.let { t -> t != overType && count(t) < limit.getValue(t) })
                }.maxBy { p[it] }
                val cost = ln(p[choice[sq / 9][sq % 9]].toDouble() + 1e-6) - ln(p[alt].toDouble() + 1e-6)
                if (cost < bestCost) { bestCost = cost; bestSq = sq; bestAlt = alt }
            }
            choice[bestSq / 9][bestSq % 9] = bestAlt
            // 変えたマスは見直してほしいので「?」を付ける
            unsure[bestSq / 9][bestSq % 9] = true
        }

        val board = mutableMapOf<Pair<Int, Int>, Piece>()
        val conf = Array(9) { FloatArray(9) }
        for (r in 0 until 9) for (c in 0 until 9) {
            pieceOf(choice[r][c])?.let { board[Pair(r, c)] = it }
            // 数の上限で変えたマスは見直してほしいので、確からしさを 0 にして「?」を付ける
            // 空きの確からしさは、空き・駒ではないもの・数を合わせたもの
            conf[r][c] = if (unsure[r][c]) 0f
                else if (choice[r][c] == 0) probs[r][c].withIndex().filter { (k, _) -> k == 0 || k > 28 }.sumOf { it.value.toDouble() }.toFloat()
                else probs[r][c][choice[r][c]]
        }
        // 空きにしたマスで、駒の候補がある程度ありそうなら、半透明の候補として残す
        val guesses = mutableMapOf<Pair<Int, Int>, Piece>()
        for (r in 0 until 9) for (c in 0 until 9) {
            if (choice[r][c] != 0 || conf[r][c] >= 0.6f) continue
            val p = probs[r][c]
            val best = (1..28).maxBy { p[it] }
            if (p[best] >= GUESS_MIN) pieceOf(best)?.let { guesses[Pair(r, c)] = it }
        }
        return RecognizedBoard(board, conf, guesses = guesses)
    }

    // 盤上にない駒 (平手の 40 枚から盤上の駒を引いた残り)。持ち駒かどうかは写真からは分からないので、
    // 局面編集のゴミ箱に入れて、ユーザーが駒台へ置けるようにする
    fun missingPieces(board: Map<Pair<Int, Int>, Piece>): List<Piece> {
        val full = mapOf(
            PieceType.KING to 2, PieceType.ROOK to 2, PieceType.BISHOP to 2, PieceType.GOLD to 4,
            PieceType.SILVER to 4, PieceType.KNIGHT to 4, PieceType.LANCE to 4, PieceType.PAWN to 18,
        )
        val used = board.values.groupingBy { it.type }.eachCount()
        return full.flatMap { (t, n) -> List(max(0, n - (used[t] ?: 0))) { Piece(t, Player.SENTE) } }
    }
}

// スクショや写真の中から盤 (9x9 の罫線) を探す。見つけた四隅は、ユーザーが指で直せる初めの位置になる
object BoardLocator {
    // 返り値: 左上・右上・右下・左下 (画像の座標)。斜めの盤も探し、見つからなければまっすぐな盤を探し、
    // それでもなければ画像の真ん中の正方形
    fun locate(bitmap: Bitmap): List<android.graphics.PointF> = TiltedBoardLocator.find(bitmap) ?: find(bitmap) ?: run {
        val side = minOf(bitmap.width, bitmap.height) * 0.9f
        val l = (bitmap.width - side) / 2; val t = (bitmap.height - side) / 2
        listOf(l to t, l + side to t, l + side to t + side, l to t + side).map { (x, y) -> android.graphics.PointF(x, y) }
    }

    // 盤を探す。見つからなければ null。maxSide は探すときに縮める長い辺の大きさ (カメラの映像では小さくして速くする)
    fun find(bitmap: Bitmap, maxSide: Int = 900): List<android.graphics.PointF>? {
        val scale = minOf(1f, maxSide.toFloat() / maxOf(bitmap.width, bitmap.height))
        val w = maxOf(1, (bitmap.width * scale).toInt())
        val h = maxOf(1, (bitmap.height * scale).toInt())
        val small = if (scale < 1f) Bitmap.createScaledBitmap(bitmap, w, h, true) else bitmap
        val px = IntArray(w * h)
        small.getPixels(px, 0, w, 0, 0, w, h)
        val g = FloatArray(w * h) { val p = px[it]; ((p shr 16 and 0xff) * 299 + (p shr 8 and 0xff) * 587 + (p and 0xff) * 114) / 1000f }
        val ys = bestGrid(lineScores(g, w, h, horizontal = true), minOf(w, h)) ?: return null
        val xs = bestGrid(lineScores(g, w, h, horizontal = false), minOf(w, h)) ?: return null
        return listOf(xs.first to ys.first, xs.second to ys.first, xs.second to ys.second, xs.first to ys.second)
            .map { (x, y) -> android.graphics.PointF(x / scale, y / scale) }
    }

    // 行 (または列) ごとの罫線らしさ: 上下 (左右) 3 画素より暗い (明るい) 画素の数。
    // 駒が罫線の上に重なって線が途切れていても数えられるよう、続いている長さではなく数で見る
    private fun lineScores(g: FloatArray, w: Int, h: Int, horizontal: Boolean): Pair<FloatArray, FloatArray> {
        val n = if (horizontal) h else w
        val len = if (horizontal) w else h
        fun at(i: Int, j: Int) = if (horizontal) g[i * w + j] else g[j * w + i]
        val out = FloatArray(n)
        for (i in 3 until n - 3) {
            var dark = 0; var light = 0
            for (j in 0 until len) {
                val v = at(i, j)
                val a = at(i - 3, j); val b = at(i + 3, j)
                if (minOf(a, b) - v > 18f) dark++
                if (v - maxOf(a, b) > 18f) light++
            }
            out[i] = maxOf(dark, light).toFloat()
        }
        // 写真で少し傾いた線や太い線は隣の行に分かれるので、探すときは前後 1 行の和で見る。
        // 端の線の位置を合わせるときは元の値を使う
        return Pair(FloatArray(n) { i -> (maxOf(0, i - 1)..minOf(n - 1, i + 1)).sumOf { out[it].toDouble() }.toFloat() }, out)
    }

    // 等間隔に並ぶ 10 本の線を探す。返り値は最初と最後の線の位置
    private fun bestGrid(scores: Pair<FloatArray, FloatArray>, shortSide: Int): Pair<Float, Float>? {
        val (score, exact) = scores
        val n = score.size
        // 細い線でも少しのずれで外さないよう、前後 2 画素の最大値で見る
        val near = FloatArray(n) { i -> (maxOf(0, i - 2)..minOf(n - 1, i + 2)).maxOf { score[it] } }
        var best = 0f; var bestO = 0f; var bestS = 0f
        var bestEnds = Pair(false, false)
        val peak = near.max()
        var s = shortSide / 30f
        while (s <= n / 9f) {
            // 盤の幅の半分以上が線の行で、しかも画像で一番はっきりした線の 1/4 以上のものだけを数える
            // (駒の縁などの弱い線で、半分の間隔の偽の格子ができないように)
            val need = maxOf(s * 9 * 0.5f, peak * 0.25f)
            var o = 0f
            while (o + 9 * s < n) {
                var total = 0f; var hits = 0; var inner = 0
                var first = false; var last = false
                for (k in 0..9) {
                    val v = near[(o + k * s).toInt().coerceIn(0, n - 1)]
                    if (v >= need) {
                        total += minOf(v, s * 9); hits++
                        if (k in 1..8) inner++
                        if (k == 0) first = true
                        if (k == 9) last = true
                    }
                }
                // 内側の 8 本を最優先する (外枠は線ではなく盤の縁のことがあり、欠けるならたいてい両端)。
                // 次に線に当たった本数、同じなら線が長い (盤が大きい) ほど良い
                val value = inner * 2_000_000f + hits * 1_000_000f + total
                if (hits >= 8 && value > best) { best = value; bestO = o; bestS = s; bestEnds = Pair(first, last) }
                o += 1f
            }
            s += 0.25f
        }
        if (best <= 0f) return null
        // 線が見つかった端は、近くで一番はっきりした線の位置に合わせ直す。見つからなかった端は内側の線の間隔から決める
        fun refine(p: Float, found: Boolean): Float {
            if (!found) return p
            val r = (bestS * 0.3f).toInt()
            val c = p.toInt()
            return (maxOf(0, c - r)..minOf(n - 1, c + r)).maxBy { exact[it] }.toFloat()
        }
        return Pair(refine(bestO, bestEnds.first), refine(bestO + 9 * bestS, bestEnds.second))
    }
}
