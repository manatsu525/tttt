package com.lanxiangqi.app.model

import kotlin.math.abs

class XiangqiEngine {

    companion object {
        const val ROWS = 10
        const val COLS = 9
    }

    private var board: Array<Array<Piece?>> = Array(ROWS) { arrayOfNulls(COLS) }

    var currentTurn: Side = Side.RED
        private set

    var lastMove: MoveRecord? = null
        private set

    var isGameOver: Boolean = false
        private set

    var winner: Side? = null
        private set

    var endReason: String? = null
        private set

    var checkedSide: Side? = null
        private set

    /** 是否因认输结束（认输后不允许悔棋） */
    var endedByResign: Boolean = false
        private set

    private class Snapshot(
        val board: Array<Array<Piece?>>,
        val turn: Side,
        val checkedSide: Side?
    )

    /** 每一步走子之前的局面快照，用于悔棋 */
    private val history = ArrayList<Snapshot>()
    private val moveRecords = ArrayList<MoveRecord>()

    /** 已走的总步数（半回合） */
    val moveCount: Int
        get() = history.size

    init {
        reset()
    }

    fun reset() {
        board = Array(ROWS) { arrayOfNulls(COLS) }
        currentTurn = Side.RED
        lastMove = null
        isGameOver = false
        winner = null
        endReason = null
        checkedSide = null
        endedByResign = false
        history.clear()
        moveRecords.clear()

        // 黑方（上方，0..4行）
        board[0][0] = Piece(Side.BLACK, PieceType.CHARIOT)
        board[0][1] = Piece(Side.BLACK, PieceType.HORSE)
        board[0][2] = Piece(Side.BLACK, PieceType.ELEPHANT)
        board[0][3] = Piece(Side.BLACK, PieceType.ADVISOR)
        board[0][4] = Piece(Side.BLACK, PieceType.GENERAL)
        board[0][5] = Piece(Side.BLACK, PieceType.ADVISOR)
        board[0][6] = Piece(Side.BLACK, PieceType.ELEPHANT)
        board[0][7] = Piece(Side.BLACK, PieceType.HORSE)
        board[0][8] = Piece(Side.BLACK, PieceType.CHARIOT)

        board[2][1] = Piece(Side.BLACK, PieceType.CANNON)
        board[2][7] = Piece(Side.BLACK, PieceType.CANNON)

        for (c in listOf(0, 2, 4, 6, 8)) {
            board[3][c] = Piece(Side.BLACK, PieceType.SOLDIER)
        }

        // 红方（下方，5..9行）
        board[9][0] = Piece(Side.RED, PieceType.CHARIOT)
        board[9][1] = Piece(Side.RED, PieceType.HORSE)
        board[9][2] = Piece(Side.RED, PieceType.ELEPHANT)
        board[9][3] = Piece(Side.RED, PieceType.ADVISOR)
        board[9][4] = Piece(Side.RED, PieceType.GENERAL)
        board[9][5] = Piece(Side.RED, PieceType.ADVISOR)
        board[9][6] = Piece(Side.RED, PieceType.ELEPHANT)
        board[9][7] = Piece(Side.RED, PieceType.HORSE)
        board[9][8] = Piece(Side.RED, PieceType.CHARIOT)

        board[7][1] = Piece(Side.RED, PieceType.CANNON)
        board[7][7] = Piece(Side.RED, PieceType.CANNON)

        for (c in listOf(0, 2, 4, 6, 8)) {
            board[6][c] = Piece(Side.RED, PieceType.SOLDIER)
        }
    }

    fun getPiece(row: Int, col: Int): Piece? {
        if (!inBounds(row, col)) return null
        return board[row][col]
    }

    fun getPiece(pos: Pos): Piece? = getPiece(pos.row, pos.col)

    fun loadCustomBoard(customBoard: Array<Array<Piece?>>, turn: Side) {
        for (r in 0 until ROWS) {
            for (c in 0 until COLS) {
                board[r][c] = customBoard[r][c]
            }
        }
        currentTurn = turn
        lastMove = null
        isGameOver = false
        winner = null
        endReason = null
        endedByResign = false
        history.clear()
        moveRecords.clear()
        checkedSide = if (isInCheck(board, turn)) turn else null
    }

    fun positionCopy(): XiangqiEngine = XiangqiEngine().also {
        it.loadCustomBoard(board, currentTurn)
        it.isGameOver = isGameOver
    }

    fun getLegalMoves(from: Pos): List<Pos> {
        if (isGameOver) return emptyList()
        val piece = getPiece(from) ?: return emptyList()
        if (piece.side != currentTurn) return emptyList()
        return getLegalMovesForBoard(board, from, piece)
    }

    fun makeMove(from: Pos, to: Pos): MoveOutcome? {
        if (isGameOver) return null
        val piece = getPiece(from) ?: return null
        if (piece.side != currentTurn) return null
        val legalMoves = getLegalMovesForBoard(board, from, piece)
        if (to !in legalMoves) return null

        history.add(Snapshot(copyBoard(board), currentTurn, checkedSide))
        val captured = board[to.row][to.col]
        board[to.row][to.col] = piece
        board[from.row][from.col] = null
        lastMove = MoveRecord(from, to, piece, captured)
        moveRecords.add(lastMove!!)

        val nextTurn = piece.side.opposite()
        val opponentInCheck = isInCheck(board, nextTurn)
        val opponentHasMoves = hasAnyLegalMove(board, nextTurn)

        var isCheckmate = false
        var isStalemate = false

        if (!opponentHasMoves) {
            isGameOver = true
            winner = piece.side
            if (opponentInCheck) {
                isCheckmate = true
                endReason = "将死"
            } else {
                isStalemate = true
                endReason = "困毙"
            }
        }

        currentTurn = nextTurn
        checkedSide = if (opponentInCheck) nextTurn else null

        return MoveOutcome(
            movedPiece = piece,
            capturedPiece = captured,
            nextTurn = nextTurn,
            isCheck = opponentInCheck,
            isCheckmate = isCheckmate,
            isStalemate = isStalemate,
            winner = winner
        )
    }

    fun resign(side: Side) {
        if (isGameOver) return
        isGameOver = true
        winner = side.opposite()
        endReason = "${side.label()}认输"
        endedByResign = true
    }

    /**
     * 计算 [requester] 想悔掉"自己的上一步"时，局面应回退到的步数。
     * 若轮到对手走（自己刚走完），回退 1 步；若对手已应着，回退 2 步。
     * 返回 null 表示无法悔棋。
     */
    fun undoTargetFor(requester: Side): Int? {
        if (endedByResign) return null
        // 找到 requester 最近一次走子的下标
        for (i in moveRecords.indices.reversed()) {
            if (moveRecords[i].movedPiece.side == requester) return i
        }
        return null
    }

    /** 回退到第 [target] 步之前的局面（target 为保留的步数） */
    fun undoTo(target: Int): Boolean {
        if (endedByResign) return false
        if (target < 0 || target >= history.size) return false
        val snap = history[target]
        board = copyBoard(snap.board)
        currentTurn = snap.turn
        checkedSide = snap.checkedSide
        while (history.size > target) history.removeAt(history.size - 1)
        while (moveRecords.size > target) moveRecords.removeAt(moveRecords.size - 1)
        lastMove = moveRecords.lastOrNull()
        isGameOver = false
        winner = null
        endReason = null
        return true
    }

    fun findGeneral(side: Side): Pos? = findGeneralOnBoard(board, side)

    private fun getLegalMovesForBoard(
        state: Array<Array<Piece?>>,
        from: Pos,
        piece: Piece
    ): List<Pos> {
        val candidates = getPseudoLegalMoves(state, from, piece)
        val result = ArrayList<Pos>(candidates.size)
        for (to in candidates) {
            val next = copyBoard(state)
            next[to.row][to.col] = piece
            next[from.row][from.col] = null
            if (!generalsFacing(next) && !isInCheck(next, piece.side)) {
                result.add(to)
            }
        }
        return result
    }

    private fun hasAnyLegalMove(state: Array<Array<Piece?>>, side: Side): Boolean {
        for (r in 0 until ROWS) {
            for (c in 0 until COLS) {
                val p = state[r][c]
                if (p != null && p.side == side) {
                    if (getLegalMovesForBoard(state, Pos(r, c), p).isNotEmpty()) {
                        return true
                    }
                }
            }
        }
        return false
    }

    private fun isInCheck(state: Array<Array<Piece?>>, side: Side): Boolean {
        val generalPos = findGeneralOnBoard(state, side) ?: return true
        val enemy = side.opposite()
        for (r in 0 until ROWS) {
            for (c in 0 until COLS) {
                val p = state[r][c]
                if (p != null && p.side == enemy) {
                    val moves = getPseudoLegalMoves(state, Pos(r, c), p)
                    if (generalPos in moves) {
                        return true
                    }
                }
            }
        }
        return false
    }

    private fun generalsFacing(state: Array<Array<Piece?>>): Boolean {
        val redG = findGeneralOnBoard(state, Side.RED) ?: return false
        val blackG = findGeneralOnBoard(state, Side.BLACK) ?: return false
        if (redG.col != blackG.col) return false
        val minRow = minOf(redG.row, blackG.row) + 1
        val maxRow = maxOf(redG.row, blackG.row) - 1
        for (r in minRow..maxRow) {
            if (state[r][redG.col] != null) return false
        }
        return true
    }

    private fun findGeneralOnBoard(state: Array<Array<Piece?>>, side: Side): Pos? {
        val rowRange = if (side == Side.RED) 7..9 else 0..2
        for (r in rowRange) {
            for (c in 3..5) {
                val p = state[r][c]
                if (p != null && p.side == side && p.type == PieceType.GENERAL) {
                    return Pos(r, c)
                }
            }
        }
        return null
    }

    private fun getPseudoLegalMoves(
        state: Array<Array<Piece?>>,
        from: Pos,
        piece: Piece
    ): List<Pos> {
        val moves = ArrayList<Pos>()
        val r = from.row
        val c = from.col

        when (piece.type) {
            PieceType.GENERAL -> {
                val dirs = listOf(-1 to 0, 1 to 0, 0 to -1, 0 to 1)
                for ((dr, dc) in dirs) {
                    val nr = r + dr
                    val nc = c + dc
                    if (inPalace(nr, nc, piece.side) && canLand(state, nr, nc, piece.side)) {
                        moves.add(Pos(nr, nc))
                    }
                }
            }

            PieceType.ADVISOR -> {
                val dirs = listOf(-1 to -1, -1 to 1, 1 to -1, 1 to 1)
                for ((dr, dc) in dirs) {
                    val nr = r + dr
                    val nc = c + dc
                    if (inPalace(nr, nc, piece.side) && canLand(state, nr, nc, piece.side)) {
                        moves.add(Pos(nr, nc))
                    }
                }
            }

            PieceType.ELEPHANT -> {
                val dirs = listOf(-2 to -2, -2 to 2, 2 to -2, 2 to 2)
                for ((dr, dc) in dirs) {
                    val nr = r + dr
                    val nc = c + dc
                    val eyeR = r + dr / 2
                    val eyeC = c + dc / 2
                    if (inOwnHalf(nr, nc, piece.side) &&
                        state[eyeR][eyeC] == null &&
                        canLand(state, nr, nc, piece.side)
                    ) {
                        moves.add(Pos(nr, nc))
                    }
                }
            }

            PieceType.HORSE -> {
                val jumps = listOf(
                    -2 to -1, -2 to 1, 2 to -1, 2 to 1,
                    -1 to -2, -1 to 2, 1 to -2, 1 to 2
                )
                for ((dr, dc) in jumps) {
                    val nr = r + dr
                    val nc = c + dc
                    if (!inBounds(nr, nc)) continue
                    val legR = if (abs(dr) == 2) r + dr / 2 else r
                    val legC = if (abs(dc) == 2) c + dc / 2 else c
                    if (state[legR][legC] == null && canLand(state, nr, nc, piece.side)) {
                        moves.add(Pos(nr, nc))
                    }
                }
            }

            PieceType.CHARIOT -> {
                val dirs = listOf(-1 to 0, 1 to 0, 0 to -1, 0 to 1)
                for ((dr, dc) in dirs) {
                    var nr = r + dr
                    var nc = c + dc
                    while (inBounds(nr, nc)) {
                        val target = state[nr][nc]
                        if (target == null) {
                            moves.add(Pos(nr, nc))
                        } else {
                            if (target.side != piece.side) {
                                moves.add(Pos(nr, nc))
                            }
                            break
                        }
                        nr += dr
                        nc += dc
                    }
                }
            }

            PieceType.CANNON -> {
                val dirs = listOf(-1 to 0, 1 to 0, 0 to -1, 0 to 1)
                for ((dr, dc) in dirs) {
                    var nr = r + dr
                    var nc = c + dc
                    var jumped = false
                    while (inBounds(nr, nc)) {
                        val target = state[nr][nc]
                        if (!jumped) {
                            if (target == null) {
                                moves.add(Pos(nr, nc))
                            } else {
                                jumped = true
                            }
                        } else {
                            if (target != null) {
                                if (target.side != piece.side) {
                                    moves.add(Pos(nr, nc))
                                }
                                break
                            }
                        }
                        nr += dr
                        nc += dc
                    }
                }
            }

            PieceType.SOLDIER -> {
                val forward = if (piece.side == Side.RED) -1 else 1
                val crossedRiver = if (piece.side == Side.RED) r <= 4 else r >= 5
                val nr = r + forward
                if (inBounds(nr, c) && canLand(state, nr, c, piece.side)) {
                    moves.add(Pos(nr, c))
                }
                if (crossedRiver) {
                    for (dc in listOf(-1, 1)) {
                        val nc = c + dc
                        if (inBounds(r, nc) && canLand(state, r, nc, piece.side)) {
                            moves.add(Pos(r, nc))
                        }
                    }
                }
            }
        }
        return moves
    }

    private fun canLand(state: Array<Array<Piece?>>, r: Int, c: Int, side: Side): Boolean {
        val target = state[r][c]
        return target == null || target.side != side
    }

    private fun inBounds(r: Int, c: Int): Boolean = r in 0 until ROWS && c in 0 until COLS

    private fun inPalace(r: Int, c: Int, side: Side): Boolean {
        if (c !in 3..5) return false
        return if (side == Side.RED) r in 7..9 else r in 0..2
    }

    private fun inOwnHalf(r: Int, c: Int, side: Side): Boolean {
        if (!inBounds(r, c)) return false
        return if (side == Side.RED) r in 5..9 else r in 0..4
    }

    private fun copyBoard(src: Array<Array<Piece?>>): Array<Array<Piece?>> {
        return Array(ROWS) { r -> src[r].clone() }
    }
}
