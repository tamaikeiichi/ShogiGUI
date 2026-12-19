package com.tksoft.shogigui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.exp
import kotlin.math.ln

class BoardCnnTest {
    // アプリの CNN の計算が、学習した PyTorch のモデルと同じ答えを出すか (tools/board_recognition/train.py が書き出した入力と出力で確かめる)
    @Test
    fun matchesPyTorch() {
        val cnn = File("src/main/assets/board_cnn.weights").inputStream().use { BoardCnn(it) }
        val bytes = javaClass.getResourceAsStream("/board_cnn_parity.dat")!!.readBytes()
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val n = buf.int
        val px = cnn.cell * cnn.cell * cnn.channels
        val images = List(n) { FloatArray(px) { (buf.get().toInt() and 0xff).toFloat() } }
        val logits = List(n) { FloatArray(cnn.numClasses) { buf.float } }
        for (i in 0 until n) {
            val got = cnn.logProbs(images[i])
            val m = logits[i].max()
            val lse = m + ln(logits[i].sumOf { exp((it - m).toDouble()) }.toFloat())
            for (k in 0 until cnn.numClasses) assertEquals("image $i class $k", logits[i][k] - lse, got[k], 1e-3f)
        }
        assertTrue(n > 0)
    }
}
