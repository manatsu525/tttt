package com.lanxiangqi.app.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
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

    private companion object {
        val STAR_POINTS = listOf(
            2 to 1, 2 to 7, 7 to 1, 7 to 7,
            3 to 0, 3 to 2, 3 to 4, 3 to 6, 3 to 8,
            6 to 0, 6 to 2, 6 to 4, 6 to 6, 6 to 8
        )
    }

    var onSquareTapped: ((Pos) -> Unit)? = null

    private var engine: XiangqiEngine? = null
    private var flipBoard: Boolean = false
    private var selectedPos: Pos? = null
    private var legalMoves: Set<Pos> = emptySet()

    private var moving: MoveRecord? = null
    private var moveProgress = 1f
    private var animator: ValueAnimator? = null

    private var cellSize = 0f
    private var startX = 0f
    private var startY = 0f

    private val outer = RectF()
    private val inner = RectF()
    private val grain = Path()
    private val grainPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#1A8B4C25")
        style = Paint.Style.STROKE
    }
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#58392B") }
    private val boardBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#EDC48C")
        style = Paint.Style.FILL
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F2D294")
        style = Paint.Style.STROKE
        strokeWidth = 6f
    }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#774D31")
        style = Paint.Style.STROKE
        strokeWidth = 2.5f
    }
    private val riverPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#79462F")
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
    }
    private val lastMovePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#B08C4B")
        style = Paint.Style.STROKE
        strokeWidth = 5f
    }
    private val selectedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#276352")
        style = Paint.Style.STROKE
        strokeWidth = 6f
    }
    private val checkGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#B33936")
        style = Paint.Style.STROKE
        strokeWidth = 8f
    }
    private val hintDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#CC326B50")
        style = Paint.Style.FILL
    }
    private val hintCapturePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#DD326B50")
        style = Paint.Style.STROKE
        strokeWidth = 6f
    }
    private val pieceShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#44000000")
        style = Paint.Style.FILL
    }
    private val pieceFillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pieceEdgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#AD7848") }
    private val ivoryLight = Color.parseColor("#FFF5D8")
    private val ivoryShade = Color.parseColor("#D5A470")
    private val redInk = Color.parseColor("#9E302D")
    private val blackInk = Color.parseColor("#26342D")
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
        if (moving != null && engine.lastMove !== moving) clearMoveAnimation()
        invalidate()
    }

    fun animateMove(move: MoveRecord) {
        clearMoveAnimation()
        if (android.os.Build.VERSION.SDK_INT >= 26 && !ValueAnimator.areAnimatorsEnabled()) return
        moving = move
        moveProgress = 0f
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = if (move.capturedPiece != null) 320L else 235L
            interpolator = DecelerateInterpolator(1.4f)
            addUpdateListener {
                moveProgress = it.animatedValue as Float
                if (moveProgress == 1f) moving = null
                invalidate()
            }
            start()
        }
    }

    private fun clearMoveAnimation() {
        animator?.cancel()
        animator = null
        moving = null
        moveProgress = 1f
    }

    override fun onDetachedFromWindow() {
        clearMoveAnimation()
        super.onDetachedFromWindow()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val targetH = (w * 10.5f / 9.5f).roundToInt()
        setMeasuredDimension(resolveSize(w, widthMeasureSpec), resolveSize(targetH, heightMeasureSpec))
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w == 0 || h == 0) return
        cellSize = min(w / 9.65f, h / 10.65f)
        val boardW = cellSize * 8f
        val boardH = cellSize * 9f
        startX = (w - boardW) / 2f
        startY = (h - boardH) / 2f
        val pad = cellSize * 0.79f
        outer.set(startX - pad, startY - pad, startX + boardW + pad, startY + boardH + pad)
        inner.set(outer)
        inner.inset(cellSize * 0.14f, cellSize * 0.14f)

        boardBgPaint.shader = LinearGradient(
            inner.left, inner.top, inner.right, inner.bottom,
            intArrayOf(0xFFF6D8A2.toInt(), 0xFFECC18A.toInt(), 0xFFF0CD96.toInt()),
            null, Shader.TileMode.CLAMP
        )
        linePaint.strokeWidth = (cellSize * 0.031f).coerceAtLeast(1f)
        borderPaint.strokeWidth = cellSize * 0.035f
        grainPaint.strokeWidth = cellSize * 0.018f
        lastMovePaint.strokeWidth = cellSize * 0.051f
        selectedPaint.strokeWidth = cellSize * 0.065f
        checkGlowPaint.strokeWidth = cellSize * 0.071f
        hintCapturePaint.strokeWidth = cellSize * 0.059f
        pieceBorderPaint.strokeWidth = cellSize * 0.026f
        pieceFillPaint.shader = LinearGradient(
            -cellSize * 0.15f, -cellSize * 0.42f, cellSize * 0.2f, cellSize * 0.45f,
            intArrayOf(ivoryLight, 0xFFF1D5A5.toInt(), ivoryShade),
            floatArrayOf(0f, 0.65f, 1f), Shader.TileMode.CLAMP
        )

        grain.reset()
        for (index in 0..30) {
            val y = inner.top + (index + 1) * inner.height() / 32f
            val offset = ((index * 17) % 9 - 4) * cellSize * 0.06f
            grain.moveTo(inner.left + cellSize * 0.13f, y)
            grain.cubicTo(
                inner.left + inner.width() * 0.30f, y + offset,
                inner.left + inner.width() * 0.66f, y - offset,
                inner.right - cellSize * 0.13f, y + offset * 0.22f
            )
        }
    }

    private val railInk = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(108, 75, 42)
        textAlign = Paint.Align.CENTER
        typeface = android.graphics.Typeface.SERIF
    }

    private val brass = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(191, 151, 90)
        style = Paint.Style.STROKE
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (cellSize <= 0f || width == 0 || height == 0) return
        val corner = cellSize * 0.37f
        canvas.drawRoundRect(outer, corner, corner, rimPaint)
        canvas.drawRoundRect(inner, corner * 0.64f, corner * 0.64f, boardBgPaint)
        canvas.drawRoundRect(inner, corner * 0.64f, corner * 0.64f, borderPaint)
        canvas.drawPath(grain, grainPaint)

        brass.strokeWidth = cellSize * 0.025f
        val inset = cellSize * 0.065f
        canvas.drawRoundRect(outer.left + inset, outer.top + inset, outer.right - inset,
            outer.bottom - inset, corner * 0.85f, corner * 0.85f, brass)

        railInk.textSize = cellSize * 0.20f
        val centerOffset = -(railInk.ascent() + railInk.descent()) / 2
        for (col in 0..8) {
            val red = "九八七六五四三二一"[col].toString()
            val black = (col + 1).toString()
            val x = toScreenX(col)
            canvas.drawText(if (flipBoard) red else black, x, startY - cellSize * 0.54f + centerOffset, railInk)
            canvas.drawText(if (flipBoard) black else red, x, startY + cellSize * 9.54f + centerOffset, railInk)
        }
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

        riverPaint.textSize = cellSize * 0.49f
        val fm = riverPaint.fontMetrics
        val riverY = startY + 4.5f * cellSize - (fm.ascent + fm.descent) / 2f
        val leftText = if (flipBoard) "漢 界" else "楚 河"
        val rightText = if (flipBoard) "楚 河" else "漢 界"
        canvas.drawText(leftText, startX + 2f * cellSize, riverY, riverPaint)
        canvas.drawText(rightText, startX + 6f * cellSize, riverY, riverPaint)
    }

    private fun drawStarMarkers(canvas: Canvas) {
        val points = STAR_POINTS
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
        val motion = moving
        for (r in 0 until XiangqiEngine.ROWS) {
            for (c in 0 until XiangqiEngine.COLS) {
                if (motion != null && motion.to.row == r && motion.to.col == c) continue
                val piece = engine.getPiece(r, c) ?: continue
                drawPiece(canvas, piece, toScreenX(c), toScreenY(r))
            }
        }

        if (motion != null) {
            val tx = toScreenX(motion.to.col)
            val ty = toScreenY(motion.to.row)
            val fx = toScreenX(motion.from.col)
            val fy = toScreenY(motion.from.row)
            val captured = motion.capturedPiece
            if (captured != null && moveProgress < 0.85f) {
                val shrink = 1f - 0.42f * moveProgress
                canvas.save()
                canvas.scale(shrink, shrink, tx, ty)
                drawPiece(canvas, captured, tx, ty, (220 * (1 - moveProgress)).roundToInt())
                canvas.restore()
            }
            val lift = cellSize * 0.13f * kotlin.math.sin(moveProgress * Math.PI).toFloat()
            drawPiece(canvas, motion.movedPiece, fx + (tx - fx) * moveProgress, fy + (ty - fy) * moveProgress - lift)
        }
    }

    private fun drawPiece(canvas: Canvas, piece: Piece, x: Float, y: Float, alpha: Int = 255) {
        val radius = cellSize * 0.423f
        val color = if (piece.side == Side.RED) redInk else blackInk
        canvas.save()
        canvas.translate(x, y)
        pieceShadowPaint.alpha = alpha / 5
        canvas.drawCircle(cellSize * 0.035f, cellSize * 0.07f, radius, pieceShadowPaint)
        pieceEdgePaint.alpha = alpha
        canvas.drawCircle(0f, cellSize * 0.036f, radius, pieceEdgePaint)
        pieceFillPaint.alpha = alpha
        canvas.drawCircle(0f, 0f, radius, pieceFillPaint)
        pieceBorderPaint.color = color
        pieceBorderPaint.alpha = alpha * 3 / 4
        canvas.drawCircle(0f, 0f, radius * 0.83f, pieceBorderPaint)
        pieceTextPaint.color = color
        pieceTextPaint.alpha = alpha
        pieceTextPaint.textSize = cellSize * 0.51f
        canvas.drawText(piece.displayName(), 0f, -(pieceTextPaint.ascent() + pieceTextPaint.descent()) / 2f, pieceTextPaint)
        canvas.restore()
    }

    private fun drawLegalHints(canvas: Canvas, engine: XiangqiEngine) {
        for (pos in legalMoves) {
            val cx = toScreenX(pos.col)
            val cy = toScreenY(pos.row)
            val target = engine.getPiece(pos)
            if (target == null) {
                canvas.drawCircle(cx, cy, cellSize * 0.11f, hintDotPaint)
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
                if (distX <= cellSize * 0.50f && distY <= cellSize * 0.50f) {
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
