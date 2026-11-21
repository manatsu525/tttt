package com.lanxiangqi.app.model

import org.junit.Assert.*
import org.junit.Test

class XiangqiEngineTest {

    @Test
    fun testInitialSetupAndRedMovesFirst() {
        val engine = XiangqiEngine()
        assertEquals(Side.RED, engine.currentTurn)
        assertFalse(engine.isGameOver)
        assertEquals(PieceType.GENERAL, engine.getPiece(9, 4)?.type)
        assertEquals(PieceType.GENERAL, engine.getPiece(0, 4)?.type)
        // 红方兵只能向前走一格
        val soldierMoves = engine.getLegalMoves(Pos(6, 0))
        assertEquals(listOf(Pos(5, 0)), soldierMoves)
    }

    @Test
    fun testFlyingGeneralForbidden() {
        val engine = XiangqiEngine()
        val board = Array(XiangqiEngine.ROWS) { arrayOfNulls<Piece>(XiangqiEngine.COLS) }
        board[0][4] = Piece(Side.BLACK, PieceType.GENERAL)
        board[9][4] = Piece(Side.RED, PieceType.GENERAL)
        board[5][4] = Piece(Side.RED, PieceType.CHARIOT)
        engine.loadCustomBoard(board, Side.RED)

        // 红车在4路中间挡住将帅，不能横向移开导致照面
        val chariotMoves = engine.getLegalMoves(Pos(5, 4))
        assertTrue(chariotMoves.none { it.col != 4 })
        assertTrue(Pos(4, 4) in chariotMoves)
    }

    @Test
    fun testHorseLegBlockedAndUnblocked() {
        val engine = XiangqiEngine()
        // 初始局面红马(9,1)被(7,1)炮不挡，马腿(8,1)为空，可以跳到(7,0)和(7,2)
        val horseMoves = engine.getLegalMoves(Pos(9, 1))
        assertEquals(setOf(Pos(7, 0), Pos(7, 2)), horseMoves.toSet())
    }

    @Test
    fun testCheckmateDetection() {
        val engine = XiangqiEngine()
        val board = Array(XiangqiEngine.ROWS) { arrayOfNulls<Piece>(XiangqiEngine.COLS) }
        board[0][4] = Piece(Side.BLACK, PieceType.GENERAL)
        board[9][3] = Piece(Side.RED, PieceType.GENERAL)
        board[2][4] = Piece(Side.RED, PieceType.CHARIOT)
        board[1][0] = Piece(Side.RED, PieceType.CHARIOT)
        engine.loadCustomBoard(board, Side.RED)

        // 红车(1,0)走到(0,0)将死黑将（双车错/绝杀）
        val outcome = engine.makeMove(Pos(1, 0), Pos(0, 0))
        assertNotNull(outcome)
        assertTrue(outcome!!.isCheck)
        assertTrue(outcome.isCheckmate)
        assertEquals(Side.RED, outcome.winner)
        assertTrue(engine.isGameOver)
    }

    @Test
    fun testStalemateDetection() {
        val engine = XiangqiEngine()
        val board = Array(XiangqiEngine.ROWS) { arrayOfNulls<Piece>(XiangqiEngine.COLS) }
        board[0][3] = Piece(Side.BLACK, PieceType.GENERAL)
        board[9][4] = Piece(Side.RED, PieceType.GENERAL)
        board[1][5] = Piece(Side.RED, PieceType.CHARIOT) // 封锁第1行
        board[2][4] = Piece(Side.RED, PieceType.CHARIOT) // 封锁第4列
        engine.loadCustomBoard(board, Side.RED)

        // 黑将(0,3)无子可动：如果红把第0行也封锁但不直接将军？
        // 换个典型困毙：黑将(0,3)，红车(1,5)，红兵(1,3)不行；用红帅(9,4)控4列，红车(1,8)控1行，红兵(2,3)？
        // 这里验证：黑将(0,3)当前未被将军，若红方走(2,4)->(2,3)？黑将还能走(0,4)。
        // 精确困毙局：黑将(0,3)，红帅(9,4)控4列，红车(1,8)控1行，黑将唯一能走的是(0,4)但受红帅(9,4)照面限制！
        val stalemateBoard = Array(XiangqiEngine.ROWS) { arrayOfNulls<Piece>(XiangqiEngine.COLS) }
        stalemateBoard[0][3] = Piece(Side.BLACK, PieceType.GENERAL)
        stalemateBoard[9][4] = Piece(Side.RED, PieceType.GENERAL)
        stalemateBoard[2][8] = Piece(Side.RED, PieceType.CHARIOT)
        engine.loadCustomBoard(stalemateBoard, Side.RED)

        val outcome = engine.makeMove(Pos(2, 8), Pos(1, 8))
        assertNotNull(outcome)
        assertFalse(outcome!!.isCheck)
        assertTrue(outcome.isStalemate)
        assertEquals(Side.RED, outcome.winner)
    }

    @Test
    fun testUndoOwnLastMove() {
        val engine = XiangqiEngine()
        // 红炮平中
        assertNotNull(engine.makeMove(Pos(7, 1), Pos(7, 4)))
        // 红方刚走完，红方悔棋 -> 回退1步
        assertEquals(0, engine.undoTargetFor(Side.RED))
        assertNull(engine.undoTargetFor(Side.BLACK))
        // 黑马跳
        assertNotNull(engine.makeMove(Pos(0, 1), Pos(2, 2)))
        // 黑方已应着，红方悔棋 -> 回退2步
        assertEquals(0, engine.undoTargetFor(Side.RED))
        assertEquals(1, engine.undoTargetFor(Side.BLACK))
        assertTrue(engine.undoTo(0))
        assertEquals(0, engine.moveCount)
        assertEquals(Side.RED, engine.currentTurn)
        assertEquals(PieceType.CANNON, engine.getPiece(7, 1)?.type)
        assertNull(engine.getPiece(7, 4))
        assertEquals(PieceType.HORSE, engine.getPiece(0, 1)?.type)
        assertNull(engine.lastMove)
    }

    @Test
    fun testUndoAfterResignNotAllowed() {
        val engine = XiangqiEngine()
        engine.makeMove(Pos(7, 1), Pos(7, 4))
        engine.resign(Side.BLACK)
        assertNull(engine.undoTargetFor(Side.RED))
        assertFalse(engine.undoTo(0))
    }
}
