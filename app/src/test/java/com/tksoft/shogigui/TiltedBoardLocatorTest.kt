package com.tksoft.shogigui

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.hypot

class TiltedBoardLocatorTest {
    // 画像を長い辺 640 に縮めた明るさにする (アプリと同じ縮め方ではないが、線を探すには十分近い)
    private fun gray(f: File, side: Double = 640.0): Triple<FloatArray, Int, Int> {
        val src = ImageIO.read(f)
        val sc = minOf(1.0, side / maxOf(src.width, src.height))
        val w = (src.width * sc).toInt(); val h = (src.height * sc).toInt()
        val img = java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_RGB)
        val gr = img.createGraphics()
        gr.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR)
        gr.drawImage(src, 0, 0, w, h, null); gr.dispose()
        val g = FloatArray(w * h) { val p = img.getRGB(it % w, it / w); ((p shr 16 and 0xff) * 299 + (p shr 8 and 0xff) * 587 + (p and 0xff) * 114) / 1000f }
        return Triple(g, w, h)
    }

    // 斜めから撮った合成の盤 (tools/board_recognition で作った画像と、正しい四隅)
    @Test
    fun findsTiltedSyntheticBoard() {
        val f = File("src/test/resources/tilted_board.png")
        val (g, w, h) = gray(f)
        val truth = File("src/test/resources/tilted_board.txt").readText().trim().split(" ").map { it.toFloat() }
        val c = TiltedBoardLocator.findGray(g, w, h)
        assertNotNull(c)
        val cell = hypot(truth[2] - truth[0], truth[3] - truth[1]) / 9
        for (i in 0 until 4) {
            val err = hypot(c!![i][0] - truth[2 * i], c[i][1] - truth[2 * i + 1])
            assertTrue("corner $i off by $err (cell $cell)", err < cell * 0.2f)
        }
    }

    // 手元にある写真で確かめる (BOARD_PHOTOS にフォルダを指定したときだけ。写真はリポジトリに入れない)
    @Test
    fun printsCornersForLocalPhotos() {
        val dir = System.getenv("BOARD_PHOTOS")
        assumeTrue(dir != null)
        File(dir!!).listFiles { f -> f.name.matches(Regex("phone\\d+r\\.png")) }!!.sorted().forEach { f ->
            val src = ImageIO.read(f)
            val sides = (System.getenv("LOC_SIDE") ?: "1280,640").split(",").map { it.toDouble() }
            var c: List<FloatArray>? = null; var best = -1f; var sc = 1.0
            // アプリの find と同じく、いくつかの大きさで探して格子がよく乗るほうにする (LOC_SIDE で変えられる)
            for (side in sides) {
                val (g, w, h) = gray(f, side)
                val r = TiltedBoardLocator.findGrayScored(g, w, h) ?: continue
                if (r.first > best) { best = r.first; c = r.second; sc = minOf(1.0, side / maxOf(src.width, src.height)) }
            }
            println("${f.name} " + (c?.joinToString { "(${(it[0] / sc).toInt()}, ${(it[1] / sc).toInt()})" } ?: "none"))
        }
    }
}
