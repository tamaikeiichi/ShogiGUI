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

    @Test fun tooManySilversBecomeTheirSecondChoice() {
        // 金 2 枚を成銀 (0.83) と読み、2 番目の候補が金 (0.08) だった。銀 4 枚は確からしさ 0.7 で、
        // 2 番目の候補はほとんどない。銀 (成銀を含む) が 6 枚で多すぎるので、成銀の 2 枚を金にする
        val silver = 5; val promotedSilver = 11; val gold = 4
        val p = Array(9) { Array(9) { FloatArray(29) { if (it == 0) 1f else 0f } } }
        fun put(r: Int, c: Int, vararg cp: Pair<Int, Float>) { p[r][c].fill(0.001f); cp.forEach { (k, v) -> p[r][c][k] = v } }
        put(7, 4, promotedSilver to 0.83f, gold to 0.08f)
        put(8, 5, promotedSilver to 0.85f, gold to 0.05f)
        for (c in 0 until 4) put(6, c, silver to 0.7f)
        val rec = BoardRecognizer.decode(p)
        assertEquals(PieceType.GOLD, rec.board[7 to 4]?.type)
        assertEquals(PieceType.GOLD, rec.board[8 to 5]?.type)
        assertEquals(4, rec.board.values.count { it.type == PieceType.SILVER })
        assertTrue((7 to 4) in rec.uncertainSquares())
    }

    @Test fun notAPieceIsEmpty() {
        // 盤の模様を「駒ではないもの」(0.9) と読み、駒の中では龍が一番 (0.02) だった: 空きで、見直しも要らない
        val p = Array(9) { Array(9) { FloatArray(38) { if (it == 0) 1f else 0f } } }
        p[3][3].fill(0f); p[3][3][29] = 0.9f; p[3][3][9] = 0.02f; p[3][3][0] = 0.08f
        val rec = BoardRecognizer.decode(p)
        assertTrue(rec.board.isEmpty())
        assertTrue(rec.uncertainSquares().isEmpty())
    }

    @Test fun atMostFortyPieces() {
        // 歩を 9 筋に 2 枚ずつ (二歩にならないよう先手と後手)、他も種類の上限まで並べると 40 枚を超える
        val kinds = listOf(8, 22, 3, 17, 2, 16, 4, 18, 5, 19, 6, 20, 7, 21, 1, 15)
        val rec = BoardRecognizer.decode(probs { r, c -> kinds[(r * 9 + c) % kinds.size] to 0.9f })
        assertTrue(rec.board.size <= 40)
    }
}
