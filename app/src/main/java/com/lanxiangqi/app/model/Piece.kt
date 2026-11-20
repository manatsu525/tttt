package com.lanxiangqi.app.model

enum class Side {
    RED,
    BLACK;

    fun opposite(): Side = if (this == RED) BLACK else RED

    fun label(): String = if (this == RED) "红方" else "黑方"
}

enum class PieceType {
    GENERAL,
    ADVISOR,
    ELEPHANT,
    HORSE,
    CHARIOT,
    CANNON,
    SOLDIER
}

data class Piece(
    val side: Side,
    val type: PieceType
) {
    fun displayName(): String = when (side) {
        Side.RED -> when (type) {
            PieceType.GENERAL -> "帥"
            PieceType.ADVISOR -> "仕"
            PieceType.ELEPHANT -> "相"
            PieceType.HORSE -> "傌"
            PieceType.CHARIOT -> "俥"
            PieceType.CANNON -> "炮"
            PieceType.SOLDIER -> "兵"
        }
        Side.BLACK -> when (type) {
            PieceType.GENERAL -> "將"
            PieceType.ADVISOR -> "士"
            PieceType.ELEPHANT -> "象"
            PieceType.HORSE -> "馬"
            PieceType.CHARIOT -> "車"
            PieceType.CANNON -> "砲"
            PieceType.SOLDIER -> "卒"
        }
    }
}

data class Pos(val row: Int, val col: Int)

data class MoveRecord(
    val from: Pos,
    val to: Pos,
    val movedPiece: Piece,
    val capturedPiece: Piece?
)

data class MoveOutcome(
    val movedPiece: Piece,
    val capturedPiece: Piece?,
    val nextTurn: Side,
    val isCheck: Boolean,
    val isCheckmate: Boolean,
    val isStalemate: Boolean,
    val winner: Side?
)
