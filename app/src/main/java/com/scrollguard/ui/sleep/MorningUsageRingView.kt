package com.scrollguard.ui.sleep

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.provider.Settings
import android.util.AttributeSet
import android.view.View
import android.view.animation.DecelerateInterpolator
import androidx.core.content.ContextCompat
import com.scrollguard.R

/**
 * Circular arc usage indicator for the Good Morning Report screen.
 * Displays an understated thick charcoal track with a warm orange rounded-cap arc.
 * Respects system reduced-motion preferences.
 */
class MorningUsageRingView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val density = context.resources.displayMetrics.density
    private val strokePx = 12f * density
    private val arcRect = RectF()
    private var displayedFraction = 0f
    private var animator: ValueAnimator? = null

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = strokePx
        strokeCap = Paint.Cap.ROUND
        color = ContextCompat.getColor(context, R.color.sleep_segment_empty)
    }

    private val progressPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = strokePx
        strokeCap = Paint.Cap.ROUND
        color = ContextCompat.getColor(context, R.color.sleep_accent)
    }

    fun setProgressFraction(fraction: Float, animate: Boolean = true) {
        val target = fraction.coerceIn(0f, 1f)
        animator?.cancel()
        val motionScale = runCatching {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        }.getOrDefault(1f)
        if (!animate || motionScale <= 0f) {
            displayedFraction = target
            invalidate()
            return
        }
        animator = ValueAnimator.ofFloat(displayedFraction, target).apply {
            duration = 420L
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                displayedFraction = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val inset = strokePx / 2f + 2f * density
        val size = minOf(width - paddingLeft - paddingRight, height - paddingTop - paddingBottom).toFloat()
        val left = paddingLeft + (width - paddingLeft - paddingRight - size) / 2f + inset
        val top = paddingTop + (height - paddingTop - paddingBottom - size) / 2f + inset
        val right = left + size - inset * 2f
        val bottom = top + size - inset * 2f
        arcRect.set(left, top, right, bottom)

        canvas.drawArc(arcRect, 0f, 360f, false, trackPaint)
        if (displayedFraction > 0.004f) {
            canvas.drawArc(arcRect, -90f, displayedFraction * 360f, false, progressPaint)
        }
    }
}
