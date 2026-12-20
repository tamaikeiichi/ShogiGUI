package com.tksoft.shogigui

import android.graphics.Bitmap
import android.graphics.PointF
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

// 斜めから撮った写真でも盤の四隅を見つける (tools/board_recognition/locate_persp.py と同じ方法)。
// 1. 罫線らしい画素を、横向きの線用と縦向きの線用に分けて拾う
// 2. ハフ変換で、横に近い直線と縦に近い直線の候補を出す (傾きは ±30° まで)
// 3. 横・縦それぞれで、遠近で間隔が少しずつ変わる 10 本の並びの候補を出す (外枠が線でなければ内側から延ばす)
// 4. 横と縦の候補を全部組み合わせ、格子の内側の線が段ごと・筋ごとによく本当の線に乗るものをいくつか選ぶ
// 5. それぞれの四隅を少しずつ動かして合わせ直し、一番よく乗るものにする
//    (交点から作った四隅は少しずれていて、正しい枠でも合わせ直す前は一段ずれた枠に負けることがある)
object TiltedBoardLocator {
    private const val TILT = 30f
    private const val ANGLE_STEP = 0.5f
    private const val RIDGE = 14f
    // 合わせ直してから比べる候補の数
    private const val REFINE_N = 8

    // 直線 x cosθ + y sinθ = ρ (θ は度)
    private data class Line(val theta: Float, val rho: Float, val votes: Float)

    // 返り値: 左上・右上・右下・左下 (画像の座標)。見つからなければ null。
    // 長い辺 maxSide と、alsoHalf ならその半分の大きさでも探し、格子がよく乗るほうにする
    // (配信画面の小さな盤は細い線が縮めると消えるので大きく、写真の太い線や文字の多い画面は小さいほうが合うことがある)
    fun find(bitmap: Bitmap, maxSide: Int = 1280, alsoHalf: Boolean = maxSide >= 1280): List<PointF>? {
        var best: Pair<Float, List<PointF>>? = null
        for (side in if (alsoHalf) listOf(maxSide, maxSide / 2) else listOf(maxSide)) {
            val sc = min(1f, side.toFloat() / max(bitmap.width, bitmap.height))
            val w = max(8, (bitmap.width * sc).toInt()); val h = max(8, (bitmap.height * sc).toInt())
            val small = if (sc < 1f) Bitmap.createScaledBitmap(bitmap, w, h, true) else bitmap
            val px = IntArray(w * h)
            small.getPixels(px, 0, w, 0, 0, w, h)
            val g = FloatArray(w * h) { val p = px[it]; ((p shr 16 and 0xff) * 299 + (p shr 8 and 0xff) * 587 + (p and 0xff) * 114) / 1000f }
            val r = findGrayScored(g, w, h) ?: continue
            if (best == null || r.first > best.first) best = Pair(r.first, r.second.map { PointF(it[0] / sc, it[1] / sc) })
        }
        return best?.second
    }

    // 縮めた画像の明るさ (w x h) から四隅を探す。返り値はその縮めた画像の座標 (テストでも使う)
    fun findGray(g: FloatArray, w: Int, h: Int): List<FloatArray>? = findGrayScored(g, w, h)?.second

    // findGray と同じだが、格子が線に乗る度合い (大きいほど良い) も返す
    fun findGrayScored(g: FloatArray, w: Int, h: Int): Pair<Float, List<FloatArray>>? {
        // 横の線らしさ (上下 2 画素より暗い・明るい) と縦の線らしさ
        val hMap = FloatArray(w * h); val vMap = FloatArray(w * h)
        for (y in 2 until h - 2) for (x in 2 until w - 2) {
            val c = g[y * w + x]
            val up = g[(y - 2) * w + x]; val dn = g[(y + 2) * w + x]
            val lf = g[y * w + x - 2]; val rt = g[y * w + x + 2]
            hMap[y * w + x] = max(min(up, dn) - c, c - max(up, dn))
            vMap[y * w + x] = max(min(lf, rt) - c, c - max(lf, rt))
        }
        val short = min(w, h).toFloat()
        val thH = angles(90f - TILT, 90f + TILT)
        val thV = angles(-TILT, TILT)
        val hl = peaks(hough(w, h, thH) { i -> hMap[i] > RIDGE && hMap[i] > vMap[i] }, thH, w + h, short * 0.12f)
        val vl = peaks(hough(w, h, thV) { i -> vMap[i] > RIDGE && vMap[i] > hMap[i] }, thV, w + h, short * 0.12f)
        var hs = bestTen(hl, w / 2f, short, w.toFloat(), true)
        var vs = bestTen(vl, h / 2f, short, h.toFloat(), false)
        if (hs.isEmpty() || vs.isEmpty()) return null
        // 縦の線が決まったら、その真ん中で横の線を選び直す (中央からずれた盤でも間隔を正しく見る)
        val cx = (linePos(vs[0].first, h / 2f) + linePos(vs[0].second, h / 2f)) / 2
        val cy = (linePos(hs[0].first, w / 2f) + linePos(hs[0].second, w / 2f)) / 2
        bestTen(hl, cx, short, w.toFloat(), true).let { if (it.isNotEmpty()) hs = it }
        bestTen(vl, cy, short, h.toFloat(), false).let { if (it.isNotEmpty()) vs = it }
        // 横と縦の候補を全部組み合わせ、格子が線に乗る度合いの高い順にいくつかを選ぶ。
        // 線の交点から作った四隅は少しずれていることが多いので、それぞれ合わせ直してから比べる
        val raw = mutableListOf<Pair<Float, List<FloatArray>>>()
        for ((top, bottom) in hs) for ((left, right) in vs) {
            val c = listOf(intersect(top, left), intersect(top, right), intersect(bottom, right), intersect(bottom, left))
            if (c.any { it == null }) continue
            val corners = c.map { it!! }
            val sup = gridSupport(corners, hMap, vMap, w, h) ?: continue
            raw.add(Pair(sup, corners))
        }
        raw.sortByDescending { it.first }
        var best = -1f
        var bestC: List<FloatArray>? = null
        val tried = mutableListOf<List<FloatArray>>()
        for ((_, c) in raw) {
            if (tried.size >= REFINE_N) break
            if (tried.any { t -> (0..3).all { hypot(t[it][0] - c[it][0], t[it][1] - c[it][1]) < short * 0.02f } }) continue
            tried.add(c)
            val r = refine(c, hMap, vMap, w, h, short)
            val sup = gridSupport(r, hMap, vMap, w, h) ?: continue
            if (sup > best) { best = sup; bestC = r }
        }
        return bestC?.let { Pair(best, it) }
    }

    private fun angles(from: Float, to: Float): FloatArray {
        val n = ((to - from) / ANGLE_STEP).roundToInt() + 1
        return FloatArray(n) { from + it * ANGLE_STEP }
    }

    // ハフ変換の票。行が角度、列が ρ + offset (offset = w + h)
    private fun hough(w: Int, h: Int, thetas: FloatArray, use: (Int) -> Boolean): Array<FloatArray> {
        val off = w + h
        val nr = 2 * off + 2
        val cs = FloatArray(thetas.size) { cos(Math.toRadians(thetas[it].toDouble())).toFloat() }
        val sn = FloatArray(thetas.size) { sin(Math.toRadians(thetas[it].toDouble())).toFloat() }
        val acc = Array(thetas.size) { FloatArray(nr) }
        for (y in 0 until h) for (x in 0 until w) {
            if (!use(y * w + x)) continue
            for (j in thetas.indices) {
                val r = (x * cs[j] + y * sn[j]).roundToInt() + off
                acc[j][r] += 1f
            }
        }
        return acc
    }

    // 票の多い直線を、近いもの (角度 ±3°・ρ ±4) を除きながら選ぶ
    private fun peaks(acc: Array<FloatArray>, thetas: FloatArray, off: Int, minVotes: Float, maxN: Int = 40): List<Line> {
        // 少し太い線や、わずかに曲がった線の票を寄せる
        val a = Array(acc.size) { j ->
            val row = acc[j]
            FloatArray(row.size) { i -> row[i] + 0.5f * (if (i > 0) row[i - 1] else 0f) + 0.5f * (if (i < row.size - 1) row[i + 1] else 0f) }
        }
        val da = (3f / ANGLE_STEP).roundToInt()
        val out = mutableListOf<Line>()
        repeat(maxN) {
            var bj = 0; var bi = 0; var bv = -1f
            for (j in a.indices) { val row = a[j]; for (i in row.indices) if (row[i] > bv) { bv = row[i]; bj = j; bi = i } }
            if (bv < minVotes) return out
            out.add(Line(thetas[bj], (bi - off).toFloat(), bv))
            for (j in max(0, bj - da)..min(a.size - 1, bj + da)) for (i in max(0, bi - 4)..min(a[j].size - 1, bi + 4)) a[j][i] = 0f
        }
        return out
    }

    // 直線と、もう一方の向きの線 (横の線なら x = along) との交わる位置
    private fun linePos(l: Line, along: Float): Float {
        val t = Math.toRadians(l.theta.toDouble())
        val s = sin(t).toFloat(); val c = cos(t).toFloat()
        return if (abs(s) > abs(c)) (l.rho - along * c) / s else (l.rho - along * s) / c
    }

    private fun lineThrough(x1: Float, y1: Float, x2: Float, y2: Float): Line {
        var nx = -(y2 - y1); var ny = x2 - x1
        val n = hypot(nx, ny); nx /= n; ny /= n
        return Line(Math.toDegrees(atan2(ny, nx).toDouble()).toFloat(), nx * x1 + ny * y1, 0f)
    }

    // 遠近で間隔が等比に近く変わる 10 本の並びの候補 (両端の線の組)。良い順に、両端の位置が違うものを 6 つまで
    private fun bestTen(lines: List<Line>, along: Float, short: Float, size: Float, horizontal: Boolean): List<Pair<Line, Line>> {
        if (lines.size < 6) return emptyList()
        val sorted = lines.map { Pair(linePos(it, along), it) }.sortedBy { it.first }
        val ps = FloatArray(sorted.size) { sorted[it].first }
        val votes = FloatArray(sorted.size) { sorted[it].second.votes }
        class Cand(val score: Float, val a: Int, val b: Int, val ka: Int, val kb: Int, val f: FloatArray,
                   val has0: Boolean, val has9: Boolean, val nearest: IntArray, val p0: Float, val p9: Float)
        val cands = mutableListOf<Cand>()
        val n = ps.size
        val ratios = floatArrayOf(0.7f, 0.8f, 0.9f, 1f, 1.1f, 1.25f, 1.4f)
        val anchors = listOf(0 to 9, 1 to 9, 0 to 8, 1 to 8)
        val pred = FloatArray(10)
        for (a in 0 until n) for (b in a + 1 until n) {
            val span = ps[b] - ps[a]
            if (span < short * 0.2f) continue
            for ((ka, kb) in anchors) for (r in ratios) {
                val q = r.toDouble().pow(1.0 / 8).toFloat()
                val f = FloatArray(10)
                var acc = 0f; var qk = 1f
                for (k in 1..9) { acc += qk; f[k] = acc; qk *= q }
                for (k in 0..9) pred[k] = ps[a] + (f[k] - f[ka]) / (f[kb] - f[ka]) * span
                var minSp = Float.MAX_VALUE
                for (k in 0 until 9) minSp = min(minSp, pred[k + 1] - pred[k])
                val tol = minSp * 0.18f
                val nearest = IntArray(10); val hit = BooleanArray(10)
                for (k in 0..9) {
                    var bi = 0; var bd = Float.MAX_VALUE
                    for (i in 0 until n) { val d = abs(ps[i] - pred[k]); if (d < bd) { bd = d; bi = i } }
                    nearest[k] = bi; hit[k] = bd <= tol
                }
                val inner = (1..8).count { hit[it] }
                val total = hit.count { it }
                if (total < 8 || inner < 7) continue
                var v = 0f
                for (k in 0..9) if (hit[k]) v += votes[nearest[k]]
                cands.add(Cand(inner * 2e7f + total * 1e7f + v, a, b, ka, kb, f, hit[0], hit[9], nearest, pred[0], pred[9]))
            }
        }
        cands.sortByDescending { it.score }
        val out = mutableListOf<Pair<Line, Line>>()
        val seen = mutableListOf<Pair<Float, Float>>()
        for (c in cands) {
            if (seen.any { abs(c.p0 - it.first) < 3f && abs(c.p9 - it.second) < 3f }) continue
            seen.add(Pair(c.p0, c.p9))
            val la = sorted[c.a].second; val lb = sorted[c.b].second
            // 両端の線: 見つかっていればその線、なければ 2 か所で位置を延ばして線を作る
            fun end(k: Int): Line {
                if ((k == 0 && c.has0) || (k == 9 && c.has9)) return sorted[c.nearest[k]].second
                val pts = listOf(size * 0.25f, size * 0.75f).map { t ->
                    val pa = linePos(la, t); val pb = linePos(lb, t)
                    val v = pa + (c.f[k] - c.f[c.ka]) / (c.f[c.kb] - c.f[c.ka]) * (pb - pa)
                    if (horizontal) Pair(t, v) else Pair(v, t)
                }
                return lineThrough(pts[0].first, pts[0].second, pts[1].first, pts[1].second)
            }
            out.add(Pair(end(0), end(9)))
            if (out.size >= 40) break
        }
        return out
    }

    private fun intersect(l1: Line, l2: Line): FloatArray? {
        val a = cos(Math.toRadians(l1.theta.toDouble())); val b = sin(Math.toRadians(l1.theta.toDouble()))
        val c = cos(Math.toRadians(l2.theta.toDouble())); val d = sin(Math.toRadians(l2.theta.toDouble()))
        val det = a * d - b * c
        if (abs(det) < 1e-6) return null
        val x = (l1.rho * d - b * l2.rho) / det
        val y = (a * l2.rho - l1.rho * c) / det
        return floatArrayOf(x.toFloat(), y.toFloat())
    }

    // 単位正方形 (0,0)(1,0)(1,1)(0,1) を四隅へ写す射影変換の係数
    private fun homography(c: List<FloatArray>): DoubleArray? {
        val src = arrayOf(doubleArrayOf(0.0, 0.0), doubleArrayOf(1.0, 0.0), doubleArrayOf(1.0, 1.0), doubleArrayOf(0.0, 1.0))
        val m = Array(8) { DoubleArray(9) }
        for (i in 0 until 4) {
            val u = src[i][0]; val v = src[i][1]; val x = c[i][0].toDouble(); val y = c[i][1].toDouble()
            m[2 * i] = doubleArrayOf(u, v, 1.0, 0.0, 0.0, 0.0, -u * x, -v * x, x)
            m[2 * i + 1] = doubleArrayOf(0.0, 0.0, 0.0, u, v, 1.0, -u * y, -v * y, y)
        }
        // ガウスの消去法
        for (col in 0 until 8) {
            val piv = (col until 8).maxBy { abs(m[it][col]) }
            if (abs(m[piv][col]) < 1e-12) return null
            val t = m[col]; m[col] = m[piv]; m[piv] = t
            for (r in 0 until 8) if (r != col) {
                val f = m[r][col] / m[col][col]
                for (k in col..8) m[r][k] -= f * m[col][k]
            }
        }
        return DoubleArray(8) { m[it][8] / m[it][it] }
    }

    // 格子の内側の線が、段ごと・筋ごとにどれだけ本当の線に乗るか。全体の平均と一番悪い段・筋の半々で見る
    private fun gridSupport(c: List<FloatArray>, hMap: FloatArray, vMap: FloatArray, w: Int, h: Int): Float? {
        val hm = homography(c) ?: return null
        fun onLine(u: Double, v: Double, map: FloatArray): Boolean {
            val den = hm[6] * u + hm[7] * v + 1
            val x = ((hm[0] * u + hm[1] * v + hm[2]) / den).roundToInt()
            val y = ((hm[3] * u + hm[4] * v + hm[5]) / den).roundToInt()
            if (x < 1 || x >= w - 1 || y < 1 || y >= h - 1) return false
            for (dy in -1..1) for (dx in -1..1) if (map[(y + dy) * w + x + dx] > RIDGE) return true
            return false
        }
        val fs = doubleArrayOf(0.15, 0.35, 0.5, 0.65, 0.85)
        var sum = 0f; var worst = 1f
        for (i in 0 until 9) {
            var vOk = 0; var hOk = 0
            for (k in 1..8) for (f in fs) {
                val t = (i + f) / 9
                if (onLine(k / 9.0, t, vMap)) vOk++
                if (onLine(t, k / 9.0, hMap)) hOk++
            }
            val vb = vOk / 40f; val hb = hOk / 40f
            sum += vb + hb; worst = min(worst, min(vb, hb))
        }
        return 0.5f * sum / 18 + 0.5f * worst
    }

    // 四隅を少しずつ動かして、格子がより線に乗る位置を探す (延ばして作った外枠のずれを直す)
    private fun refine(c0: List<FloatArray>, hMap: FloatArray, vMap: FloatArray, w: Int, h: Int, short: Float): List<FloatArray> {
        val c = c0.map { it.copyOf() }
        var cur = gridSupport(c, hMap, vMap, w, h) ?: return c
        var step = short * 0.01f
        repeat(3) {
            var moved = false
            for (i in 0 until 4) for ((dx, dy) in listOf(step to 0f, -step to 0f, 0f to step, 0f to -step)) {
                c[i][0] += dx; c[i][1] += dy
                val v = gridSupport(c, hMap, vMap, w, h)
                if (v != null && v > cur + 1e-4f) { cur = v; moved = true } else { c[i][0] -= dx; c[i][1] -= dy }
            }
            if (!moved) step /= 2
        }
        return c
    }
}
