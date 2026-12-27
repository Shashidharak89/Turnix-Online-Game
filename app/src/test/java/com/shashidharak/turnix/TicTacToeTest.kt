package com.shashidharak.turnix

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class TicTacToeTest {
    @Test fun botTakesWinBeforeBlocking() {
        val board = listOf("O", "O", "", "X", "X", "", "", "", "X")
        assertEquals(2, TicTacToe.mediumMove(board))
    }

    @Test fun botBlocksImmediateLoss() {
        val board = listOf("X", "X", "", "", "O", "", "", "", "")
        assertEquals(2, TicTacToe.mediumMove(board))
    }

    @Test fun botPlaysLegalMovesAcrossSeeds() {
        val board = listOf("X", "O", "X", "X", "O", "", "O", "X", "")
        repeat(100) { seed ->
            assertTrue(TicTacToe.mediumMove(board, random = Random(seed)) in listOf(5, 8))
        }
    }

    @Test fun terminalGamesHaveNoBotMove() {
        assertNull(TicTacToe.mediumMove(listOf("X", "X", "X", "", "O", "", "O", "", "")))
        val draw = listOf("X", "O", "X", "X", "O", "O", "O", "X", "X")
        assertTrue(TicTacToe.done(draw))
        assertNull(TicTacToe.winner(draw))
        assertNull(TicTacToe.mediumMove(draw))
    }
}
