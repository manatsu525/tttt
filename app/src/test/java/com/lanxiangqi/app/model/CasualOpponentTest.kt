package com.lanxiangqi.app.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class CasualOpponentTest {
    @Test
    fun sameOpeningCanLeadToDifferentLegalResponses() {
        val engine = XiangqiEngine()
        assertNotNull(engine.makeMove(Pos(6, 4), Pos(5, 4)))
        val previous = engine.lastMove
        val choices = (1..12).map { seed ->
            val move = checkNotNull(CasualOpponent.choose(engine, Random(seed)))
            assertTrue(move.to in engine.getLegalMoves(move.from))
            move.from to move.to
        }

        assertTrue(choices.distinct().size > 1)
        assertEquals(1, engine.moveCount)
        assertEquals(Side.BLACK, engine.currentTurn)
        assertEquals(previous, engine.lastMove)
    }

    @Test
    fun noMoveAfterResignation() {
        val engine = XiangqiEngine()
        engine.resign(Side.BLACK)
        assertNull(CasualOpponent.choose(engine, Random(1)))
    }
}
