package com.tksoft.shogigui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BoardDecodeTest {
    private fun probs(f: (Int, Int) -> Pair<Int, Float>) = Array(9) { r -> Array(9) { c ->
        val (cls, p) = f(r, c)
        FloatArray(29) { if (it == cls) p else (1 - p) / 28 }
    } }

    @Test fun unsurePiecesStayButAreMarked() {
        // 空きマスかもしれないマスを 0.3 の確からしさで龍と読んだ: 龍のまま置き、「?」を付ける
        val rec = BoardRecognizer.decode(probs { r, c -> if (r == 4 && c == 4) 9 to 0.3f else 0 to 0.99f })
        assertEquals(setOf(4 to 4), rec.board.keys)
        assertEquals(setOf(4 to 4), rec.uncertainSquares())
    }

    @Test fun pieceCountsAreLimited() {
        // 全部のマスを先手の金 (確からしさはマスごとに違う) と読んだ: 金は 4 枚まで
        val rec = BoardRecognizer.decode(probs { r, c -> 4 to 0.7f + (r * 9 + c) / 400f })
        assertEquals(4, rec.board.size)
        // 残ったのは一番確かな 4 マス
        assertEquals(setOf(8 to 5, 8 to 6, 8 to 7, 8 to 8), rec.board.keys)
    }

    @Test fun atMostFortyPieces() {
        // 歩を 9 筋に 2 枚ずつ (二歩にならないよう先手と後手)、他も種類の上限まで並べると 40 枚を超える
        val kinds = listOf(8, 22, 3, 17, 2, 16, 4, 18, 5, 19, 6, 20, 7, 21, 1, 15)
        val rec = BoardRecognizer.decode(probs { r, c -> kinds[(r * 9 + c) % kinds.size] to 0.9f })
        assertTrue(rec.board.size <= 40)
    }
}
