package com.lanxiangqi.app.model

import kotlin.math.abs
import kotlin.random.Random

/** Rates legal moves and samples among the sound options for a casual game. */
object CasualOpponent {
    fun choose(engine: XiangqiEngine, random: Random = Random.Default): MoveRecord? {
        val position = engine.positionCopy()
        val side = position.currentTurn
        val candidates = legalMoves(position)
        if (candidates.isEmpty()) return null
        val scored = candidates.map { move ->
            val outcome = checkNotNull(position.makeMove(move.from, move.to))
            val score = if (outcome.winner == side) {
                100_000
            } else {
                value(move.capturedPiece) + activity(move) +
                    (if (outcome.isCheck) 20 else 0) - strongestCapture(position) * 3 / 4
            }
            check(position.undoTo(0))
            move to score
        }.sortedByDescending { it.second }

        val best = scored.first().second
        if (best == 100_000) return scored.takeWhile { it.second == best }.random(random).first

        val options = scored.takeWhile { it.second >= best - 50 }.take(12)
        val weights = options.map { (_, score) -> 51 - (best - score) }
        var ticket = random.nextInt(weights.sum())
        for (index in options.indices) {
            ticket -= weights[index]
            if (ticket < 0) return options[index].first
        }
        return options.last().first
    }

    private fun legalMoves(position: XiangqiEngine): List<MoveRecord> = buildList {
        for (row in 0 until XiangqiEngine.ROWS) {
            for (col in 0 until XiangqiEngine.COLS) {
                val piece = position.getPiece(row, col) ?: continue
                if (piece.side != position.currentTurn) continue
                val from = Pos(row, col)
                for (to in position.getLegalMoves(from)) {
                    add(MoveRecord(from, to, piece, position.getPiece(to)))
                }
            }
        }
    }

    private fun strongestCapture(position: XiangqiEngine): Int {
        var best = 0
        for (row in 0 until XiangqiEngine.ROWS) {
            for (col in 0 until XiangqiEngine.COLS) {
                val from = Pos(row, col)
                if (position.getPiece(from)?.side != position.currentTurn) continue
                for (to in position.getLegalMoves(from)) {
                    best = maxOf(best, value(position.getPiece(to)))
                }
            }
        }
        return best
    }

    private fun activity(move: MoveRecord): Int {
        val piece = move.movedPiece
        val forward = (move.to.row - move.from.row) * (if (piece.side == Side.RED) -1 else 1)
        val center = abs(move.from.col - 4) - abs(move.to.col - 4)
        return when (piece.type) {
            PieceType.GENERAL -> -24
            PieceType.ADVISOR, PieceType.ELEPHANT -> -10
            PieceType.SOLDIER -> forward * 15 + center * 6
            PieceType.HORSE -> forward * 9 + center * 8
            PieceType.CHARIOT, PieceType.CANNON -> forward.coerceIn(-2, 2) * 5 + center * 6
        }
    }

    private fun value(piece: Piece?): Int = when (piece?.type) {
        PieceType.GENERAL -> 10_000
        PieceType.CHARIOT -> 500
        PieceType.CANNON -> 280
        PieceType.HORSE -> 260
        PieceType.ADVISOR, PieceType.ELEPHANT -> 115
        PieceType.SOLDIER -> 75
        null -> 0
    }
}
