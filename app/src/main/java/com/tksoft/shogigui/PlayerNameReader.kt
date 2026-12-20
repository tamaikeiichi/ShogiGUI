package com.tksoft.shogigui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.PointF
import android.util.Log
import com.googlecode.tesseract.android.TessBaseAPI
import java.io.File

// 盤の写真やスクリーンショットから、盤の上下に書かれた対局者名を Tesseract で読む。
// 「▲」「☗」「先手」の付いた行は先手、「△」「☖」「後手」の付いた行は後手の名前とする。
// ▲ と △ は Tesseract では「A」などに化けて見分けられないので、印らしいものが頭に付いた行は、
// 盤の下なら先手、上なら後手とする (後手から見た盤なら後で入れ替える)。
// 印のない行は使わない: 説明文などを名前と取り違えやすいため
object PlayerNameReader {
    private const val TAG = "PlayerNameReader"
    private const val LANGS = "jpn+eng"
    private var api: TessBaseAPI? = null

    // 文字認識の準備: assets の学習データを、Tesseract が読めるようにファイルへ書き出す
    private fun api(context: Context): TessBaseAPI? {
        api?.let { return it }
        val dir = File(context.filesDir, "tessdata").apply { mkdirs() }
        for (lang in LANGS.split('+')) {
            val name = "$lang.traineddata"
            val out = File(dir, name)
            val size = context.assets.openFd("tessdata/$name").use { it.length }
            if (out.length() != size) {
                context.assets.open("tessdata/$name").use { input -> out.outputStream().use { input.copyTo(it) } }
            }
        }
        val t = TessBaseAPI()
        if (!t.init(context.filesDir.absolutePath, LANGS)) {
            t.recycle()
            return null
        }
        api = t
        return t
    }

    private data class Line(val text: String, val conf: Float)

    // (先手の名前, 後手の名前)。読めなかった方は null
    @Synchronized
    fun read(context: Context, bitmap: Bitmap, corners: List<PointF>): Pair<String?, String?> {
        val t = try { api(context) } catch (e: Exception) { Log.w(TAG, "init", e); null } ?: return Pair(null, null)
        val l = corners.minOf { it.x }; val r = corners.maxOf { it.x }
        val top = corners.minOf { it.y }; val bottom = corners.maxOf { it.y }
        val cw = (r - l) / 9; val ch = (bottom - top) / 9
        if (cw < 4 || ch < 4) return Pair(null, null)
        // 名前を探す所: 盤の上と下 (持ち駒の欄の先まで)
        val above = readLines(t, bitmap, l - 3 * cw, top - 4 * ch, r + 3 * cw, top - 0.1f * ch, ch)
        val below = readLines(t, bitmap, l - 3 * cw, bottom + 0.1f * ch, r + 3 * cw, bottom + 4 * ch, ch)
        Log.d(TAG, "above $above below $below")
        var sente: String? = null
        var gote: String? = null
        for ((lines, isBelow) in listOf(below to true, above to false)) {
            for (line in lines.sortedByDescending { it.conf }) {
                if (line.conf < 50) continue
                val (side, rest) = splitMark(line.text) ?: continue
                val name = cleanName(rest) ?: continue
                val isSente = side ?: isBelow
                if (isSente && sente == null) sente = name
                if (!isSente && gote == null) gote = name
            }
        }
        return Pair(sente, gote)
    }

    private fun readLines(t: TessBaseAPI, bitmap: Bitmap, x0f: Float, y0f: Float, x1f: Float, y1f: Float, ch: Float): List<Line> {
        val x0 = x0f.coerceIn(0f, bitmap.width.toFloat()).toInt(); val x1 = x1f.coerceIn(0f, bitmap.width.toFloat()).toInt()
        val y0 = y0f.coerceIn(0f, bitmap.height.toFloat()).toInt(); val y1 = y1f.coerceIn(0f, bitmap.height.toFloat()).toInt()
        if (x1 - x0 < ch || y1 - y0 < 0.3f * ch) return emptyList()
        // 1 マスの高さが 80 px ほどになるよう拡大・縮小する (名前の字はマスの 1/3 ほどの大きさが多い)
        val sc = (80f / ch).coerceIn(0.2f, 4f)
        val crop = Bitmap.createBitmap(bitmap, x0, y0, x1 - x0, y1 - y0)
        val img = Bitmap.createScaledBitmap(crop, ((x1 - x0) * sc).toInt().coerceAtLeast(1), ((y1 - y0) * sc).toInt().coerceAtLeast(1), true)
        val lines = mutableListOf<Line>()
        t.pageSegMode = TessBaseAPI.PageSegMode.PSM_SPARSE_TEXT
        t.setImage(img)
        t.utF8Text  // 認識を走らせる
        val it = t.resultIterator ?: return emptyList()
        try {
            it.begin()
            do {
                val text = it.getUTF8Text(TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE) ?: continue
                lines += Line(joinCjk(text.trim()), it.confidence(TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE))
            } while (it.next(TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE))
        } finally {
            it.delete()
            t.clear()
        }
        return lines.filter { it.text.isNotEmpty() }
    }

    private fun isCjk(c: Char) = c.code >= 0x3000

    // Tesseract は日本語の字の間に空白を入れるので、日本語どうしの間の空白を詰める
    internal fun joinCjk(s: String): String {
        val sb = StringBuilder()
        for ((i, c) in s.withIndex()) {
            if (c == ' ' && i > 0 && i + 1 < s.length && (isCjk(s[i - 1]) || isCjk(s[i + 1]))) continue
            sb.append(c)
        }
        return sb.toString()
    }

    // 先手・後手の印の付いた行なら (先手なら true・後手なら false・どちらか分からなければ null, 印より後ろ)
    internal fun splitMark(text: String): Pair<Boolean?, String>? {
        Regex("(▲|☗|先手|△|☖|▽|後手)[:：\\s]*").find(text)?.let { m ->
            return Pair(m.groupValues[1] in listOf("▲", "☗", "先手"), text.substring(m.range.last + 1))
        }
        // ▲・△ が化けた字 1 つと空白で始まる行
        Regex("^[AaΔ4VvY◆◇]\\s+(.+)$").find(text)?.let { return Pair(null, it.groupValues[1]) }
        return null
    }

    // 名前の決まり: 2〜20 字、字か仮名か漢字を含む。持ち時間・駒の名前・数字だけの行などは名前でない
    private val NOT_NAME = listOf("持ち時間", "持時間", "残り", "秒", "手目", "なし", "投了", "詰み", "勝ち", "負け", "切れ", "先手番", "後手番", "手番", "対局", "Instagram")
    private const val PIECE_CHARS = "歩香桂銀金角飛玉王と成馬龍竜杏圭全0123456789一二三四五六七八九十×x "

    internal fun cleanName(raw: String): String? {
        var s = raw.trim()
        // 名前の後ろに付く段級位や持ち時間などの括弧書きは除く
        s = s.replace(Regex("[(（\\[［].*$"), "").trim()
        s = s.trim(' ', ':', '：', '・', '.', ',', '-', '_', '|', '｜', '"', '\'')
        if (s.length !in 2..20) return null
        // 文の一部 (句読点を含む) は名前でない
        if (s.any { it in "。、！？!?" }) return null
        if (NOT_NAME.any { s.contains(it) }) return null
        if (s.all { it in PIECE_CHARS }) return null
        if (!s.any { it.isLetter() }) return null
        // 盤の筋の数字 (9 8 7 … 1) などを読み違えた、記号やばらばらの字ばかりのものは名前でない:
        // 名前らしい記号以外を含まず、字が 2 つ以上続く所があること
        if (s.any { !it.isLetterOrDigit() && it !in " -_.・'" }) return null
        if (!Regex("\\p{L}{2}").containsMatchIn(s)) return null
        // 時刻 (05:25 など) を含むものは名前でない
        if (Regex("\\d{1,2}[:：]\\d{2}").containsMatchIn(s)) return null
        return s
    }
}
