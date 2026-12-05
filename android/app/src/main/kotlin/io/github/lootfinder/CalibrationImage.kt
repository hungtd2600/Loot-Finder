package io.github.lootfinder

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Point
import android.graphics.PointF
import android.graphics.Rect
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

internal class CalibrationImage(
    context: Context,
    private val screenshot: Bitmap,
    regionCount: Int = 1,
    existing: List<Rect?>? = null,
    advance: Boolean = false,
    private val overlayLabels: List<String>? = null,
) : View(context) {
    val areas = MutableList<Rect?>(regionCount) { index -> existing?.getOrNull(index)?.let(::Rect) }
    var selected = 0
        private set
    var afterSelection: () -> Unit = {}
    var onPoint: ((Point) -> Unit)? = null
    var onZoom: (Float) -> Unit = {}

    private val density = resources.displayMetrics.density
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val dest = RectF()
    private val palette = intArrayOf(Color.YELLOW, 0xfff68bef.toInt(), Color.CYAN, Color.GREEN, Color.WHITE)
    private var zoom = 1f
    private var origin = PointF()
    private var down = PointF()
    private var anchor: Point? = null
    private var draft: Rect? = null
    private var moved = false
    private var resized = false
    private var moving: Rect? = null
    private var multiTouch = false
    private var pinchCenter: PointF? = null
    private var pinchSpan = 0f
    private var followOrder = advance && existing == null
    private val scale: Float get() = min(width.toFloat() / screenshot.width, height.toFloat() / screenshot.height) * zoom

    init {
        setBackgroundColor(0xff121719.toInt())
        isClickable = true
        contentDescription = "Ảnh lấy mẫu"
    }

    fun select(index: Int) {
        selected = index
        followOrder = false
        draft = null
        anchor = null
        invalidate()
    }

    fun clearSelection() {
        followOrder = false
        areas[selected] = null
        draft = null
        afterSelection()
        invalidate()
    }

    fun zoomBy(factor: Float) {
        if (scale <= 0f) return
        val center = PointF(width / 2f, height / 2f)
        zoomAt(zoom * factor, center, center)
    }

    fun resetZoom() {
        if (scale <= 0f) return
        zoomAt(1f, origin, origin)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val oldScale = min(oldw.toFloat() / screenshot.width, oldh.toFloat() / screenshot.height) * zoom
        if (oldScale > 0f) {
            val imageX = (oldw / 2f - origin.x) / oldScale
            val imageY = (oldh / 2f - origin.y) / oldScale
            origin.set(w / 2f - imageX * scale, h / 2f - imageY * scale)
        }
        centerOrClamp()
        onZoom(zoom)
    }

    private fun centerOrClamp() {
        val imageWidth = screenshot.width * scale
        val imageHeight = screenshot.height * scale
        fun axis(position: Float, viewport: Int, extent: Float): Float =
            if (extent <= viewport) (viewport - extent) / 2f else position.coerceIn(viewport - extent, 0f)
        origin.x = axis(origin.x, width, imageWidth)
        origin.y = axis(origin.y, height, imageHeight)
        dest.set(origin.x, origin.y, origin.x + imageWidth, origin.y + imageHeight)
        invalidate()
    }

    private fun zoomAt(requested: Float, before: PointF, after: PointF) {
        val originalScale = scale
        val imageX = (before.x - origin.x) / originalScale
        val imageY = (before.y - origin.y) / originalScale
        zoom = requested.coerceIn(1f, 8f)
        origin.set(after.x - imageX * scale, after.y - imageY * scale)
        centerOrClamp()
        onZoom(zoom)
    }

    override fun onDraw(canvas: Canvas) {
        paint.style = Paint.Style.FILL
        paint.color = Color.WHITE
        canvas.drawBitmap(screenshot, null, dest, paint)
        areas.forEachIndexed { index, saved ->
            val active = index == selected
            val area = (if (active) draft ?: saved else saved) ?: return@forEachIndexed
            val left = origin.x + area.left * scale
            val top = origin.y + area.top * scale
            val right = origin.x + area.right * scale
            val bottom = origin.y + area.bottom * scale
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = (if (active) 2.5f else 1.5f) * density
            paint.color = palette[index % palette.size]
            if(onPoint != null) {
                canvas.drawCircle((left+right)/2,(top+bottom)/2,if(active) 8*density else 6*density,paint)
                if(index>1) areas.getOrNull(index-1)?.let { previous ->
                    canvas.drawLine(origin.x+previous.centerX()*scale,origin.y+previous.centerY()*scale,(left+right)/2,(top+bottom)/2,paint)
                }
            } else canvas.drawRect(left, top, right, bottom, paint)
            val label = overlayLabels?.getOrNull(index)
            if (label != null) {
                paint.style = Paint.Style.FILL
                paint.textSize = 13f * density
                val baseline = if (top >= paint.textSize + 4 * density) top - 4 * density else top + paint.textSize
                canvas.drawRect(left, baseline - paint.textSize, left + paint.measureText(label) + 8 * density,
                    baseline + 3 * density, paint)
                paint.color = Color.BLACK
                canvas.drawText(label, left + 4 * density, baseline, paint)
            }
            if (active && onPoint == null) {
                paint.style = Paint.Style.FILL
                paint.color = palette[index % palette.size]
                for (x in floatArrayOf(left, right)) for (y in floatArrayOf(top, bottom)) {
                    canvas.drawCircle(x, y, 4.5f * density, paint)
                }
            }
        }
    }

    private fun imagePoint(x: Float, y: Float) = Point(
        ((x - origin.x) / scale).roundToInt().coerceIn(0, screenshot.width),
        ((y - origin.y) / scale).roundToInt().coerceIn(0, screenshot.height),
    )

    private fun oppositeCorner(x: Float, y: Float): Point? {
        val area = areas[selected] ?: return null
        val nearX = if (x < origin.x + area.exactCenterX() * scale) area.left else area.right
        val nearY = if (y < origin.y + area.exactCenterY() * scale) area.top else area.bottom
        val handle = (min(area.width(), area.height()) * scale * 0.45f).coerceIn(8 * density, 22 * density)
        if (hypot(x - origin.x - nearX * scale, y - origin.y - nearY * scale) > handle) return null
        return Point(if (nearX == area.left) area.right else area.left,
            if (nearY == area.top) area.bottom else area.top)
    }

    private fun trackPinch(event: MotionEvent) {
        if (event.pointerCount < 2) return
        val focus = PointF((event.getX(0) + event.getX(1)) / 2, (event.getY(0) + event.getY(1)) / 2)
        val span = hypot(event.getX(0) - event.getX(1), event.getY(0) - event.getY(1))
        val previous = pinchCenter
        if (previous != null && pinchSpan > 0f && span > 0f) zoomAt(zoom * span / pinchSpan, previous, focus)
        pinchCenter = focus
        pinchSpan = span
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (scale <= 0f) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent.requestDisallowInterceptTouchEvent(true)
                if(onPoint!=null) {
                    areas.withIndex().filter {it.value!=null}.minByOrNull {(_,r) ->
                        hypot(event.x-origin.x-r!!.centerX()*scale,event.y-origin.y-r.centerY()*scale)
                    }?.let {(i,r) ->
                        if(hypot(event.x-origin.x-r!!.centerX()*scale,event.y-origin.y-r.centerY()*scale)<22*density) selected=i
                    }
                }
                down.set(event.x, event.y)
                moved = false
                multiTouch = false
                pinchCenter = null
                val corner = if (onPoint == null) oppositeCorner(event.x, event.y) else null
                resized = corner != null
                val point = if (dest.contains(event.x, event.y)) imagePoint(event.x, event.y) else null
                moving = areas[selected]?.takeIf {
                    onPoint == null && corner == null && point != null && it.contains(point.x, point.y)
                }
                anchor = corner ?: point
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                multiTouch = true
                draft = null
                anchor = null
                moving = null
                pinchCenter = null
                trackPinch(event)
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                if (multiTouch) {
                    trackPinch(event)
                    return true
                }
                moved = moved || hypot(event.x - down.x, event.y - down.y) > touchSlop
                if(moved && onPoint!=null && anchor!=null) {
                    val p=imagePoint(event.x,event.y)
                    p.x=p.x.coerceAtMost(screenshot.width-1);p.y=p.y.coerceAtMost(screenshot.height-1)
                    onPoint?.invoke(p)
                }
                if (moved && onPoint == null) {
                    anchor?.let { first ->
                        val end = imagePoint(event.x, event.y)
                        val current = moving
                        draft = if (current == null) {
                            Rect(minOf(first.x, end.x), minOf(first.y, end.y),
                                maxOf(first.x, end.x), maxOf(first.y, end.y))
                        } else Rect(current).apply {
                            offset((end.x - first.x).coerceIn(-left, screenshot.width - right),
                                (end.y - first.y).coerceIn(-top, screenshot.height - bottom))
                        }
                        invalidate()
                    }
                }
            }
            MotionEvent.ACTION_POINTER_UP -> pinchCenter = null
            MotionEvent.ACTION_UP -> {
                if (!multiTouch) {
                    val pointHandler = onPoint
                    val region = draft
                    if (pointHandler != null && !moved && anchor != null && dest.contains(event.x, event.y)) {
                        val point = imagePoint(event.x, event.y)
                        point.x = point.x.coerceAtMost(screenshot.width - 1)
                        point.y = point.y.coerceAtMost(screenshot.height - 1)
                        performClick()
                        pointHandler(point)
                    } else if (region != null && region.width() >= 8 && region.height() >= 8) {
                        val firstSelection = areas[selected] == null
                        areas[selected] = region
                        if (followOrder && firstSelection && !resized && selected < areas.lastIndex) selected += 1
                        afterSelection()
                    }
                }
                finishGesture()
            }
            MotionEvent.ACTION_CANCEL -> finishGesture()
        }
        return true
    }

    private fun finishGesture() {
        draft = null
        anchor = null
        pinchCenter = null
        parent.requestDisallowInterceptTouchEvent(false)
        invalidate()
    }

    override fun performClick(): Boolean = super.performClick()
}
