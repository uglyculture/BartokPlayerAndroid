package com.bartokplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SinglePieceTest {
    private val piece = SinglePiece(100_000, 200_000)

    @Test
    fun `it is over shortly after its end`() {
        assertEquals(1_000L, piece.checkAgainIn(100_000))
        assertEquals(500L, piece.checkAgainIn(202_500))
        assertFalse(piece.isOver)
        assertNull(piece.checkAgainIn(203_000))
        assertTrue(piece.isOver)
        assertEquals(100_000L, piece.restart())
        assertFalse(piece.isOver)
    }

    @Test
    fun `steps stay within it`() {
        assertEquals(150_000L, piece.jump(150_000, seek = true))
        assertEquals(100_000L, piece.jump(70_000, seek = true))
        assertNull(piece.jump(230_000, seek = true))
    }

    @Test
    fun `choosing another place in the programme leaves it`() {
        assertEquals(150_000L, piece.jump(150_000, seek = false))
        assertNull(piece.jump(100_000, seek = false))   // its own row in the programme's list
        assertNull(piece.jump(90_000, seek = false))
        assertNull(piece.jump(230_000, seek = false))
    }

    @Test
    fun `once over, a step back replays its end and resuming starts it again`() {
        piece.checkAgainIn(203_000)
        assertEquals(100_000L, piece.jump(203_000, seek = true))
        piece.checkAgainIn(203_000)
        assertEquals(188_000L, piece.jump(188_000, seek = true))
        assertFalse(piece.isOver)
    }
}
