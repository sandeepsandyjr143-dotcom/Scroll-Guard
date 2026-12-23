package com.scrollguard.ui.sleep

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import androidx.core.content.ContextCompat
import com.scrollguard.R

/**
 * Rounded horizontal segmented progress indicator for the Free Time Wallet
 * (e.g., 10 segments with 8 filled in warm orange and 2 muted dark grey).
 *
 * Lightweight, zero bitmap allocation, zero background redraw loops.
 */
class SegmentedProgressBar @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var totalSegments: Int = 10
    private var filledSegments: Int = 8

    private val filledPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = ContextCompat.getColor(context, R.color.sleep_accent)
    }
    private val emptyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = ContextCompat.getColor(context, R.color.sleep_segment_empty)
    }
    private val segmentRect = RectF()
    private val density = context.resources.displayMetrics.density
    private var gapPx = 6f * density
    private var cornerRadiusPx = 6f * density

    fun setState(filled: Int, total: Int) {
        val safeTotal = total.coerceIn(1, 20)
        val safeFilled = filled.coerceIn(0, safeTotal)
        if (totalSegments == safeTotal && filledSegments == safeFilled) return
        totalSegments = safeTotal
        filledSegments = safeFilled
        contentDescription = "$safeFilled of $safeTotal minutes remaining"
        invalidate()
    }

    fun setColors(filledColor: Int, emptyColor: Int) {
        filledPaint.color = filledColor
        emptyPaint.color = emptyColor
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val desiredHeight = (20f * density).toInt() + paddingTop + paddingBottom
        val height = resolveSize(desiredHeight, heightMeasureSpec)
        val width = MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(width, height)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val availW = (width - paddingLeft - paddingRight).toFloat()
        val availH = (height - paddingTop - paddingBottom).toFloat()
        if (availW <= 0f || availH <= 0f || totalSegments <= 0) return

        val dynamicGap = if (totalSegments > 12) 3f * density else gapPx
        val totalGaps = dynamicGap * (totalSegments - 1)
        val segW = ((availW - totalGaps) / totalSegments).coerceAtLeast(2f)
        val radius = minOf(cornerRadiusPx, segW / 2f, availH / 2.8f)

        var x = paddingLeft.toFloat()
        val top = paddingTop.toFloat()
        val bottom = top + availH

        for (i in 0 until totalSegments) {
            segmentRect.set(x, top, x + segW, bottom)
            canvas.drawRoundRect(segmentRect, radius, radius, if (i < filledSegments) filledPaint else emptyPaint)
            x += segW + dynamicGap
        }
    }
}
