package io.github.lootfinder

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Point
import android.graphics.Rect
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import kotlin.math.max
import kotlin.math.min

internal class CalibrationImage(
    context: Context, private val screenshot: Bitmap, existing: List<Rect>?
) : View(context) {
    val areas: MutableList<Rect?> = MutableList(5) { index -> existing?.get(index)?.let { Rect(it) } }
    var selected: Int = 0
        private set
    var afterSelection: () -> Unit = {}
    var onPoint: ((Point) -> Unit)? = null
    private val fixed = existing != null
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val dest = RectF()
    private var corner: Point? = null
    private val palette = intArrayOf(Color.YELLOW, 0xfff68bef.toInt(), Color.CYAN, Color.GREEN, Color.WHITE)

    fun select(index: Int) {
        selected = index
        corner = null
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val scale = min(width.toFloat() / screenshot.width, height.toFloat() / screenshot.height)
        val left = (width - screenshot.width * scale) / 2
        val top = (height - screenshot.height * scale) / 2
        dest.set(left, top, left + screenshot.width * scale, top + screenshot.height * scale)
        paint.style = Paint.Style.FILL
        paint.color = Color.WHITE
        canvas.drawBitmap(screenshot, null, dest, paint)
        areas.forEachIndexed { i, area ->
            if (area == null) return@forEachIndexed
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = if (i == selected) 3f else 1.5f
            paint.color = palette[i]
            canvas.drawRect(left + area.left * scale, top + area.top * scale,
                left + area.right * scale, top + area.bottom * scale, paint)
        }
        corner?.let {
            paint.style = Paint.Style.FILL
            paint.color = palette[selected]
            canvas.drawCircle(left + it.x * scale, top + it.y * scale, 5f, paint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (fixed) return false
        if (event.action != MotionEvent.ACTION_UP) return true
        if (!dest.contains(event.x, event.y)) return true
        performClick()
        val point = Point(
            ((event.x - dest.left) * screenshot.width / dest.width()).toInt(),
            ((event.y - dest.top) * screenshot.height / dest.height()).toInt()
        )
        onPoint?.let {
            it(point)
            invalidate()
            return true
        }
        val first = corner
        if (first == null) {
            corner = point
        } else {
            val area = Rect(min(first.x, point.x), min(first.y, point.y),
                max(first.x, point.x) + 1, max(first.y, point.y) + 1)
            if (area.width() >= 8 && area.height() >= 8) {
                areas[selected] = area
                selected = if (selected < areas.lastIndex) selected + 1 else selected
            }
            corner = null
            afterSelection()
        }
        invalidate()
        return true
    }

    override fun performClick(): Boolean = super.performClick()
}
