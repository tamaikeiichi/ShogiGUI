package com.tksoft.shogigui

import org.junit.Assert.assertEquals
import org.junit.Test

class PositionEditSwapTest {
    private fun state() = PositionEditState(KifuNode(createInitialBoard(), emptyMap(), emptyMap(), Player.SENTE))

    @Test fun tappingAnotherPieceSwapsThem() {
        val st = state()
        val a = 6 to 0; val b = 8 to 1  // 先手の 9 筋の歩と 8 筋の桂
        val pa = st.board[a]; val pb = st.board[b]
        st.onSquareTap(a)
        st.onSquareTap(b)
        assertEquals(pb, st.board[a])
        assertEquals(pa, st.board[b])
        assertEquals(null, st.selection)
    }

    @Test fun handPieceOntoAPieceSendsThatPieceToTheHand() {
        val st = PositionEditState(KifuNode(createInitialBoard() - (6 to 0), mapOf(PieceType.PAWN to 1), emptyMap(), Player.SENTE))
        st.onHandTap(Player.SENTE, PieceType.PAWN)
        st.onSquareTap(8 to 1)  // 桂のマス
        assertEquals(Piece(PieceType.PAWN, Player.SENTE), st.board[8 to 1])
        assertEquals(mapOf(PieceType.KNIGHT to 1), st.senteHand)
    }

    @Test fun piecesOnNeitherBoardNorHandStartInTheTrash() {
        // 先手の 9 筋の歩と 8 筋の桂を盤から除き、歩は先手の持ち駒にした: 桂だけがゴミ箱に入る
        val st = PositionEditState(KifuNode(createInitialBoard() - (6 to 0) - (8 to 1), mapOf(PieceType.PAWN to 1), emptyMap(), Player.SENTE))
        assertEquals(listOf(PieceType.KNIGHT), st.trash.map { it.type })
    }

    @Test fun swapPathStaysOnTheBoard() {
        val m = PieceMotion(8 to 0, 8 to 8, Piece(PieceType.LANCE, Player.SENTE), arc = true)
        for (k in 0..10) {
            val (x, y) = m.position(k / 10f)
            assert(x in 0f..8f && y in 0f..8f)
        }
    }

    @Test fun reviewStepsMoveThePiece() {
        val root = KifuNode(createInitialBoard(), emptyMap(), emptyMap(), Player.SENTE)
        val pawn = root.board[6 to 2]!!
        val next = KifuNode(root.board - (6 to 2) + ((5 to 2) to pawn), emptyMap(), emptyMap(), Player.GOTE,
            parent = root, lastFrom = 6 to 2, lastTo = 5 to 2)
        val forward = nodeMotion(root, next, 1)!!.moves.single()
        assertEquals((6 to 2) to (5 to 2), forward.from to forward.to)
        val back = nodeMotion(next, root, 2)!!.moves.single()
        assertEquals((5 to 2) to (6 to 2), back.from to back.to)
        // 一度に何手も飛んだときは動かさない
        assertEquals(null, nodeMotion(null, next, 3))
    }

    @Test fun brokenMoveListIsNotSentToTheEngine() {
        val root = KifuNode(createInitialBoard(), emptyMap(), emptyMap(), Player.SENTE)
        // 先手番なのに後手の歩が動いている (開始局面が失われた棋譜)
        val pawn = root.board[2 to 3]!!
        val bad = KifuNode(root.board - (2 to 3) + ((3 to 3) to pawn), emptyMap(), emptyMap(), Player.GOTE,
            parent = root, lastFrom = 2 to 3, lastTo = 3 to 3)
        assertEquals(null, buildPositionCommand(root, bad))
        val good = KifuNode(root.board - (6 to 2) + ((5 to 2) to root.board[6 to 2]!!), emptyMap(), emptyMap(), Player.GOTE,
            parent = root, lastFrom = 6 to 2, lastTo = 5 to 2)
        assert(buildPositionCommand(root, good)!!.endsWith("moves 7g7f"))
    }
}
