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
}
