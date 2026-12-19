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
}
