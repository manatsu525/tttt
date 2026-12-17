package com.docreader.app.ui

import android.content.Context
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.VelocityTracker
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.OverScroller
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Custom 2D pan + pinch-zoom container for vertical PDF RecyclerView.
 * Always anchors the zoomed child at left=0 and clamps translationX strictly to
 * [-(contentWidth - viewportWidth), 0], guaranteeing both left and right edges
 * are 100% reachable with zero clipping.
 */
class PdfPanZoomLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    var onZoomCommitted: ((zoom: Float, contentWidthPx: Int) -> Unit)? = null

    private var zoomFactor: Float = 1.0f
    private var panX: Float = 0f
    private var viewportWidth: Int = 0
    private var contentWidth: Int = 0

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val minFlingVelocity = ViewConfiguration.get(context).scaledMinimumFlingVelocity
    private val maxFlingVelocity = ViewConfiguration.get(context).scaledMaximumFlingVelocity
    private val scroller = OverScroller(context)

    private var velocityTracker: VelocityTracker? = null
    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var activePointerId = MotionEvent.INVALID_POINTER_ID
    private var isPinching = false
    private var livePinchScale = 1f
    private var pinchFocusX = 0f

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
                isPinching = true
                livePinchScale = 1f
                pinchFocusX = detector.focusX
                scroller.forceFinished(true)
                return true
            }

            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val targetTotal = (zoomFactor * livePinchScale * detector.scaleFactor)
                    .coerceIn(MIN_ZOOM, MAX_ZOOM)
                livePinchScale = targetTotal / zoomFactor
                val child = getChildAt(0) ?: return true
                child.pivotX = (pinchFocusX - panX).coerceIn(0f, contentWidth.toFloat())
                child.pivotY = detector.focusY
                child.scaleX = livePinchScale
                child.scaleY = livePinchScale
                return true
            }

            override fun onScaleEnd(detector: ScaleGestureDetector) {
                val child = getChildAt(0)
                if (child != null) {
                    child.scaleX = 1f
                    child.scaleY = 1f
                }
                val committedZoom = (zoomFactor * livePinchScale).coerceIn(MIN_ZOOM, MAX_ZOOM)
                livePinchScale = 1f
                isPinching = false
                setZoom(committedZoom, focalViewportX = pinchFocusX)
            }
        }
    )

    private val gestureDetector = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDoubleTap(e: MotionEvent): Boolean {
                val nextZoom = if (zoomFactor > 1.15f) 1.0f else 1.75f
                setZoom(nextZoom, focalViewportX = e.x)
                return true
            }
        }
    )

    fun getZoom(): Float = zoomFactor

    fun setZoom(newZoom: Float, focalViewportX: Float = viewportWidth / 2f) {
        val clamped = newZoom.coerceIn(MIN_ZOOM, MAX_ZOOM)
        val oldWidth = contentWidth.coerceAtLeast(viewportWidth).coerceAtLeast(1)
        val focalContentRatio = ((focalViewportX - panX) / oldWidth.toFloat()).coerceIn(0f, 1f)

        zoomFactor = clamped
        if (viewportWidth > 0) {
            val newContentWidth = max(viewportWidth, (viewportWidth * zoomFactor).roundToInt())
            contentWidth = newContentWidth
            val minPan = -(newContentWidth - viewportWidth).toFloat()
            panX = if (newContentWidth <= viewportWidth) {
                0f
            } else {
                (focalViewportX - focalContentRatio * newContentWidth).coerceIn(minPan, 0f)
            }
            applyTranslation()
            requestLayout()
            onZoomCommitted?.invoke(zoomFactor, newContentWidth)
        }
    }

    fun resetZoom() {
        scroller.forceFinished(true)
        setZoom(1.0f)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        val viewportChanged = (w > 0 && w != viewportWidth)
        viewportWidth = w
        contentWidth = max(w, (w * zoomFactor).roundToInt())

        val child = getChildAt(0)
        if (child != null) {
            val childWSpec = MeasureSpec.makeMeasureSpec(contentWidth, MeasureSpec.EXACTLY)
            val childHSpec = MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY)
            child.measure(childWSpec, childHSpec)
        }
        setMeasuredDimension(w, h)

        val minPan = -(contentWidth - viewportWidth).toFloat().coerceAtLeast(0f)
        panX = panX.coerceIn(minPan, 0f)
        applyTranslation()

        if (viewportChanged && w > 0) {
            post { onZoomCommitted?.invoke(zoomFactor, contentWidth) }
        }
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val child = getChildAt(0) ?: return
        val w = max(right - left, contentWidth)
        val h = bottom - top
        // Always anchor child at left=0 so panX=0 shows 100% of the left edge
        child.layout(0, 0, w, h)
        applyTranslation()
    }

    override fun computeScroll() {
        if (scroller.computeScrollOffset()) {
            val minPan = -(contentWidth - viewportWidth).toFloat().coerceAtLeast(0f)
            panX = scroller.currX.toFloat().coerceIn(minPan, 0f)
            applyTranslation()
            postInvalidateOnAnimation()
        }
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(ev)
        gestureDetector.onTouchEvent(ev)

        if (isPinching || ev.pointerCount >= 2) {
            if (ev.actionMasked == MotionEvent.ACTION_POINTER_DOWN) {
                val cancel = MotionEvent.obtain(ev).apply { action = MotionEvent.ACTION_CANCEL }
                super.dispatchTouchEvent(cancel)
                cancel.recycle()
            }
            return true
        }

        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                scroller.forceFinished(true)
                velocityTracker?.recycle()
                velocityTracker = VelocityTracker.obtain().apply { addMovement(ev) }
                activePointerId = ev.getPointerId(0)
                lastTouchX = ev.x
                lastTouchY = ev.y
            }

            MotionEvent.ACTION_MOVE -> {
                val idx = ev.findPointerIndex(activePointerId)
                if (idx >= 0) {
                    val x = ev.getX(idx)
                    val y = ev.getY(idx)
                    val dx = x - lastTouchX
                    val dy = y - lastTouchY
                    lastTouchX = x
                    lastTouchY = y
                    velocityTracker?.addMovement(ev)

                    if (contentWidth > viewportWidth && abs(dx) > 0f) {
                        val minPan = -(contentWidth - viewportWidth).toFloat()
                        panX = (panX + dx).coerceIn(minPan, 0f)
                        applyTranslation()
                    }
                    // Keep RecyclerView vertical scroll smooth simultaneously
                    if (abs(dx) > touchSlop && abs(dy) < touchSlop / 2f) {
                        parent?.requestDisallowInterceptTouchEvent(true)
                    }
                }
            }

            MotionEvent.ACTION_UP -> {
                if (contentWidth > viewportWidth) {
                    velocityTracker?.let { vt ->
                        vt.addMovement(ev)
                        vt.computeCurrentVelocity(1000, maxFlingVelocity.toFloat())
                        val vx = vt.getXVelocity(activePointerId)
                        if (abs(vx) > minFlingVelocity) {
                            val minPan = -(contentWidth - viewportWidth)
                            scroller.fling(
                                panX.roundToInt(), 0,
                                vx.roundToInt(), 0,
                                minPan, 0,
                                0, 0
                            )
                            postInvalidateOnAnimation()
                        }
                    }
                }
                releaseTracker()
            }

            MotionEvent.ACTION_CANCEL -> {
                releaseTracker()
            }

            MotionEvent.ACTION_POINTER_UP -> {
                val pointerIdx = ev.actionIndex
                if (ev.getPointerId(pointerIdx) == activePointerId) {
                    val newIdx = if (pointerIdx == 0) 1 else 0
                    if (newIdx < ev.pointerCount) {
                        activePointerId = ev.getPointerId(newIdx)
                        lastTouchX = ev.getX(newIdx)
                        lastTouchY = ev.getY(newIdx)
                    }
                }
            }
        }

        return super.dispatchTouchEvent(ev)
    }

    private fun releaseTracker() {
        velocityTracker?.recycle()
        velocityTracker = null
        activePointerId = MotionEvent.INVALID_POINTER_ID
    }

    private fun applyTranslation() {
        getChildAt(0)?.translationX = panX
    }

    companion object {
        const val MIN_ZOOM = 1.0f
        const val MAX_ZOOM = 3.0f
    }
}
