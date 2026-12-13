package com.tksoft.shogigui

import org.junit.Assert.*
import org.junit.Test

// 座標は Pair(row, col)。row 0 = 一段目, col 0 = 9筋
class KifuParseTest {
    private fun sq(file: Int, rank: Int) = Pair(rank - 1, 9 - file)
    private fun freshRoot() = KifuNode(createInitialBoard(), emptyMap(), emptyMap(), Player.SENTE)

    @Test
    fun usiSfenSetsStartPosition() {
        val root = freshRoot()
        val leaf = parseKifu("position sfen lnsgkgsn1/1r5b1/ppppppppp/9/9/9/PPPPPPPPP/1B5R1/LNSGKGSNL w - 1 moves 3c3d 7g7f", root, {})!!
        assertNull(root.board[sq(1, 1)])
        assertEquals(Player.GOTE, root.currentPlayer)
        assertEquals(2, leaf.moveCount)
        assertEquals(Player.GOTE, leaf.currentPlayer)
    }

    @Test
    fun usiSfenWithoutMovesLoadsPosition() {
        val root = freshRoot()
        assertNotNull(parseKifu("sfen 4k4/9/4P4/9/9/9/9/9/4K4 b G 1", root, {}))
        assertEquals(mapOf(PieceType.GOLD to 1), root.senteHand)
        assertEquals(3, root.board.size)
    }

    @Test
    fun kifHandicapRemovesPiecesAndGoteMovesFirst() {
        val kif = """
            手合割：二枚落ち
            手数----指手---------消費時間--
               1 ６二銀(71)
               2 ７六歩(77)
        """.trimIndent()
        val root = freshRoot()
        val leaf = parseKif(kif, root, {})!!
        assertNull(root.board[sq(8, 2)])
        assertNull(root.board[sq(2, 2)])
        assertEquals(Player.GOTE, root.currentPlayer)
        assertEquals(2, leaf.moveCount)
        assertEquals(Piece(PieceType.SILVER, Player.GOTE), leaf.board[sq(6, 2)])
    }

    @Test
    fun kifAcceptsHalfWidthFileDigits() {
        val kif = """
            手数----指手---------消費時間--
               1 7六歩(77)
               2 3四歩(33)
        """.trimIndent()
        val leaf = parseKif(kif, freshRoot(), {})!!
        assertEquals(2, leaf.moveCount)
        assertEquals(Piece(PieceType.PAWN, Player.GOTE), leaf.board[sq(3, 4)])
    }

    @Test
    fun csaCommaSeparatedMovesAreAllRead() {
        val csa = "PI\n+\n+7776FU,T3\n-3334FU,T5\n+2726FU,-8384FU\n%TORYO\n"
        val leaf = parseCsa(csa, freshRoot(), {})!!
        assertEquals(4, leaf.moveCount)
        assertEquals("後手勝ち（投了）", extractGameResult(csa))
    }

    @Test
    fun csaBoardRowsWithTrailingEmptySquareClearThe1File() {
        val e = " * "
        val rows = (1..9).joinToString("\n") { r ->
            val cells = MutableList(9) { e }
            if (r == 1) cells[4] = "-OU"
            if (r == 9) cells[4] = "+OU"
            "P$r" + cells.joinToString("")
        }
        val csa = "$rows\n+\n+5958OU\n"
        val root = freshRoot()
        parseCsa(csa, root, {})
        assertEquals(2, root.board.size)
    }

    @Test
    fun kifBoardDiagramSetsStartPosition() {
        val kif = """
            手合割：平手
            初期局面：スプリント
            後手の持駒：歩二 香
              ９ ８ ７ ６ ５ ４ ３ ２ １
            +---------------------------+
            | ・v飛 ・ ・ ・ ・ ・v桂v香|一
            | ・ ・v玉 ・v金v歩v銀v金 ・|二
            | ・ ・v桂v銀 ・ ・v歩v歩 ・|三
            | ・ ・v歩 ・v歩 歩 ・ ・v歩|四
            |v香 ・ ・ 歩 ・ 銀 角 桂 ・|五
            | ・ ・ 歩 銀 歩 ・ ・ 歩 歩|六
            |v馬 歩 桂 飛 ・ ・ 歩 ・ 香|七
            | ・ ・ 金 玉 金 ・ ・ ・ ・|八
            |vと ・ ・ ・ ・ ・ ・ ・ ・|九
            +---------------------------+
            先手の持駒：歩
            先手番
            手数----指手---------消費時間--
            1 ６四歩(65)   ( 0:38/00:00:38)
            2 ６四銀(63)   ( 0:03/00:00:03)
            3 ６五桂(77)   ( 0:11/00:00:49)
            4 ６五桂(73)   ( 0:04/00:00:07)
            5 ６五銀(66)   ( 0:02/00:00:51)
            6 ６三金(52)   ( 0:13/00:00:20)
            7 ９三歩打   ( 0:25/00:01:16)
            31 投了
        """.trimIndent()
        val root = freshRoot()
        val leaf = parseKif(kif, root, {})!!
        assertEquals(Piece(PieceType.BISHOP, Player.GOTE, true), root.board[sq(9, 7)])
        assertEquals(Piece(PieceType.KING, Player.SENTE), root.board[sq(6, 8)])
        assertEquals(mapOf(PieceType.PAWN to 2, PieceType.LANCE to 1), root.goteHand)
        assertEquals(mapOf(PieceType.PAWN to 1), root.senteHand)
        assertEquals(Player.SENTE, root.currentPlayer)
        assertEquals(7, leaf.moveCount)
        assertEquals(Piece(PieceType.PAWN, Player.SENTE), leaf.board[sq(9, 3)])
        assertEquals("後手勝ち（投了）", extractGameResult(kif))
    }

    @Test
    fun kifHandicapResultCountsGoteAsFirstMover() {
        val kif = "手合割：二枚落ち\n手数----指手---------消費時間--\n   1 ６二銀(71)\n   2 投了\n"
        assertEquals("後手勝ち（投了）", extractGameResult(kif))
    }
}
