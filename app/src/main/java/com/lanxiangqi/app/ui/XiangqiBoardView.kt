package com.lanxiangqi.app.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import com.lanxiangqi.app.model.MoveRecord
import com.lanxiangqi.app.model.Piece
import com.lanxiangqi.app.model.Pos
import com.lanxiangqi.app.model.Side
import com.lanxiangqi.app.model.XiangqiEngine
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

class XiangqiBoardView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var onSquareTapped: ((Pos) -> Unit)? = null

    private var engine: XiangqiEngine? = null
    private var flipBoard: Boolean = false
    private var selectedPos: Pos? = null
    private var legalMoves: Set<Pos> = emptySet()

    private var cellSize = 0f
    private var startX = 0f
    private var startY = 0f

    private val boardBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#EED29E")
        style = Paint.Style.FILL
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#5C2D0C")
        style = Paint.Style.STROKE
        strokeWidth = 6f
    }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#4A2C11")
        style = Paint.Style.STROKE
        strokeWidth = 2.5f
    }
    private val riverPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#6B4226")
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
    }
    private val lastMovePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#88D4AF37")
        style = Paint.Style.STROKE
        strokeWidth = 5f
    }
    private val selectedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#1976D2")
        style = Paint.Style.STROKE
        strokeWidth = 6f
    }
    private val checkGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#CCFF1744")
        style = Paint.Style.STROKE
        strokeWidth = 8f
    }
    private val hintDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#BB2E7D32")
        style = Paint.Style.FILL
    }
    private val hintCapturePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#DD2E7D32")
        style = Paint.Style.STROKE
        strokeWidth = 6f
    }
    private val pieceShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#44000000")
        style = Paint.Style.FILL
    }
    private val pieceFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FBF2DF")
        style = Paint.Style.FILL
    }
    private val pieceBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3.5f
    }
    private val pieceTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
    }

    fun updateState(
        engine: XiangqiEngine,
        flipBoard: Boolean,
        selectedPos: Pos?,
        legalMoves: List<Pos>
    ) {
        this.engine = engine
        this.flipBoard = flipBoard
        this.selectedPos = selectedPos
        this.legalMoves = legalMoves.toSet()
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        val desiredW = w
        val desiredH = (w * 10.6f / 9.6f).roundToInt()
        val finalH = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.AT_MOST) {
            min(h, desiredH)
        } else {
            desiredH
        }
        val finalW = min(desiredW, (finalH * 9.6f / 10.6f).roundToInt())
        setMeasuredDimension(finalW, finalH)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        cellSize = min(w / 9.4f, h / 10.4f)
        val boardW = cellSize * 8f
        val boardH = cellSize * 9f
        startX = (w - boardW) / 2f
        startY = (h - boardH) / 2f

        val pad = cellSize * 0.58f
        val bgRect = RectF(startX - pad, startY - pad, startX + boardW + pad, startY + boardH + pad)
        canvas.drawRoundRect(bgRect, 16f, 16f, boardBgPaint)
        canvas.drawRoundRect(bgRect, 16f, 16f, borderPaint)

        drawGrid(canvas)
        drawPalaceAndRiver(canvas)
        drawStarMarkers(canvas)

        val currentEngine = engine ?: return
        drawHighlights(canvas, currentEngine)
        drawPieces(canvas, currentEngine)
        drawLegalHints(canvas, currentEngine)
    }

    private fun toScreenX(col: Int): Float {
        val dc = if (flipBoard) 8 - col else col
        return startX + dc * cellSize
    }

    private fun toScreenY(row: Int): Float {
        val dr = if (flipBoard) 9 - row else row
        return startY + dr * cellSize
    }

    private fun drawGrid(canvas: Canvas) {
        // 10条横线
        for (r in 0 until XiangqiEngine.ROWS) {
            val y = startY + r * cellSize
            canvas.drawLine(startX, y, startX + 8 * cellSize, y, linePaint)
        }
        // 左右两条贯通竖线
        canvas.drawLine(startX, startY, startX, startY + 9 * cellSize, linePaint)
        canvas.drawLine(startX + 8 * cellSize, startY, startX + 8 * cellSize, startY + 9 * cellSize, linePaint)

        // 中间7条竖线（楚河汉界断开）
        for (c in 1..7) {
            val x = startX + c * cellSize
            canvas.drawLine(x, startY, x, startY + 4 * cellSize, linePaint)
            canvas.drawLine(x, startY + 5 * cellSize, x, startY + 9 * cellSize, linePaint)
        }
    }

    private fun drawPalaceAndRiver(canvas: Canvas) {
        // 上方九宫
        canvas.drawLine(startX + 3 * cellSize, startY, startX + 5 * cellSize, startY + 2 * cellSize, linePaint)
        canvas.drawLine(startX + 5 * cellSize, startY, startX + 3 * cellSize, startY + 2 * cellSize, linePaint)
        // 下方九宫
        canvas.drawLine(startX + 3 * cellSize, startY + 7 * cellSize, startX + 5 * cellSize, startY + 9 * cellSize, linePaint)
        canvas.drawLine(startX + 5 * cellSize, startY + 7 * cellSize, startX + 3 * cellSize, startY + 9 * cellSize, linePaint)

        riverPaint.textSize = cellSize * 0.48f
        val fm = riverPaint.fontMetrics
        val riverY = startY + 4.5f * cellSize - (fm.ascent + fm.descent) / 2f
        val leftText = if (flipBoard) "漢 界" else "楚 河"
        val rightText = if (flipBoard) "楚 河" else "漢 界"
        canvas.drawText(leftText, startX + 2f * cellSize, riverY, riverPaint)
        canvas.drawText(rightText, startX + 6f * cellSize, riverY, riverPaint)
    }

    private fun drawStarMarkers(canvas: Canvas) {
        val points = listOf(
            2 to 1, 2 to 7, 7 to 1, 7 to 7,
            3 to 0, 3 to 2, 3 to 4, 3 to 6, 3 to 8,
            6 to 0, 6 to 2, 6 to 4, 6 to 6, 6 to 8
        )
        val gap = cellSize * 0.08f
        val len = cellSize * 0.18f
        for ((r, c) in points) {
            val cx = startX + c * cellSize
            val cy = startY + r * cellSize
            if (c > 0) {
                drawCorner(canvas, cx - gap, cy - gap, -len, -len)
                drawCorner(canvas, cx - gap, cy + gap, -len, len)
            }
            if (c < 8) {
                drawCorner(canvas, cx + gap, cy - gap, len, -len)
                drawCorner(canvas, cx + gap, cy + gap, len, len)
            }
        }
    }

    private fun drawCorner(canvas: Canvas, x: Float, y: Float, dx: Float, dy: Float) {
        canvas.drawLine(x, y, x + dx, y, linePaint)
        canvas.drawLine(x, y, x, y + dy, linePaint)
    }

    private fun drawHighlights(canvas: Canvas, engine: XiangqiEngine) {
        val radius = cellSize * 0.45f
        val last: MoveRecord? = engine.lastMove
        if (last != null) {
            val fx = toScreenX(last.from.col)
            val fy = toScreenY(last.from.row)
            val tx = toScreenX(last.to.col)
            val ty = toScreenY(last.to.row)
            canvas.drawCircle(fx, fy, radius * 0.72f, lastMovePaint)
            canvas.drawCircle(tx, ty, radius * 1.04f, lastMovePaint)
        }

        val checked = engine.checkedSide
        if (checked != null) {
            val gPos = engine.findGeneral(checked)
            if (gPos != null) {
                canvas.drawCircle(toScreenX(gPos.col), toScreenY(gPos.row), radius * 1.08f, checkGlowPaint)
            }
        }

        val sel = selectedPos
        if (sel != null) {
            canvas.drawCircle(toScreenX(sel.col), toScreenY(sel.row), radius * 1.06f, selectedPaint)
        }
    }

    private fun drawPieces(canvas: Canvas, engine: XiangqiEngine) {
        val radius = cellSize * 0.42f
        pieceTextPaint.textSize = cellSize * 0.48f
        val fm = pieceTextPaint.fontMetrics
        val textOffsetY = -(fm.ascent + fm.descent) / 2f

        for (r in 0 until XiangqiEngine.ROWS) {
            for (c in 0 until XiangqiEngine.COLS) {
                val piece: Piece = engine.getPiece(r, c) ?: continue
                val cx = toScreenX(c)
                val cy = toScreenY(r)

                canvas.drawCircle(cx + 3f, cy + 4f, radius, pieceShadowPaint)
                canvas.drawCircle(cx, cy, radius, pieceFillPaint)

                val color = if (piece.side == Side.RED) {
                    Color.parseColor("#B71C1C")
                } else {
                    Color.parseColor("#212121")
                }
                pieceBorderPaint.color = color
                pieceTextPaint.color = color

                canvas.drawCircle(cx, cy, radius * 0.86f, pieceBorderPaint)
                canvas.drawText(piece.displayName(), cx, cy + textOffsetY, pieceTextPaint)
            }
        }
    }

    private fun drawLegalHints(canvas: Canvas, engine: XiangqiEngine) {
        for (pos in legalMoves) {
            val cx = toScreenX(pos.col)
            val cy = toScreenY(pos.row)
            val target = engine.getPiece(pos)
            if (target == null) {
                canvas.drawCircle(cx, cy, cellSize * 0.16f, hintDotPaint)
            } else {
                canvas.drawCircle(cx, cy, cellSize * 0.46f, hintCapturePaint)
            }
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_UP && cellSize > 0f) {
            val dc = ((event.x - startX) / cellSize).roundToInt()
            val dr = ((event.y - startY) / cellSize).roundToInt()
            if (dc in 0..8 && dr in 0..9) {
                val distX = abs(event.x - (startX + dc * cellSize))
                val distY = abs(event.y - (startY + dr * cellSize))
                if (distX <= cellSize * 0.48f && distY <= cellSize * 0.48f) {
                    val canonicalRow = if (flipBoard) 9 - dr else dr
                    val canonicalCol = if (flipBoard) 8 - dc else dc
                    onSquareTapped?.invoke(Pos(canonicalRow, canonicalCol))
                    performClick()
                    return true
                }
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}
