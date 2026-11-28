package dev.thedutch.smsrelay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View

/** The day's SMS budget: one segment per SMS, filled as they are used. */
class PipMeter(context: Context, attrs: AttributeSet?) : View(context, attrs) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var total = 0
    private var used = 0
    private var filledColor = 0
    private var emptyColor = 0

    fun set(total: Int, used: Int, filledColor: Int, emptyColor: Int) {
        this.total = total
        this.used = used.coerceIn(0, total.coerceAtLeast(0))
        this.filledColor = filledColor
        this.emptyColor = emptyColor
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        if (total <= 0) return
        val h = height.toFloat()
        val w = width.toFloat()
        val r = h / 2
        if (total > MAX_SEGMENTS) {
            // Too many to tell apart: draw one bar instead.
            paint.color = emptyColor
            canvas.drawRoundRect(0f, 0f, w, h, r, r, paint)
            paint.color = filledColor
            if (used > 0) canvas.drawRoundRect(0f, 0f, w * used / total, h, r, r, paint)
            return
        }
        val gap = 6 * resources.displayMetrics.density
        val segment = (w - gap * (total - 1)) / total
        for (i in 0 until total) {
            val left = i * (segment + gap)
            paint.color = if (i < used) filledColor else emptyColor
            canvas.drawRoundRect(left, 0f, left + segment, h, r, r, paint)
        }
    }

    private companion object {
        const val MAX_SEGMENTS = 20
    }
}
