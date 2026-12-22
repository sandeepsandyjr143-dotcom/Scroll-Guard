package com.scrollguard.tasks

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import androidx.core.content.ContextCompat
import com.scrollguard.R
import kotlin.math.abs

/**
 * Smooth slide-to-confirm control for task attention acknowledgement.
 * Uses zero permanent animation loops; animates only on finger release.
 */
class SwipeAcknowledgeView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    /** Fired once per deliberate full swipe (or a screen-reader activation); never on a tap. */
    var onAcknowledged: (() -> Unit)? = null

    /** Track label; the reminder sets "Swipe when task is completed". */
    var label: String = "Swipe to confirm"
        set(value) { field = value; contentDescription = "$value. Double-tap to confirm."; invalidate() }

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.mm_orange_container)
        style = Paint.Style.FILL
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.mm_orange)
        style = Paint.Style.STROKE
        strokeWidth = dp(1.5f)
    }
    private val progressPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.mm_orange)
        style = Paint.Style.FILL
        alpha = 40
    }
    private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.mm_orange)
        style = Paint.Style.FILL
    }
    private val arrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.sg_white)
        textSize = sp(20f)
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.mm_on_orange_container)
        textSize = sp(15f)
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }

    private val trackRect = RectF()
    private val progressRect = RectF()
    private var thumbOffsetPx = 0f
    private var downX = 0f
    private var dragging = false
    private var triggered = false
    private var resetAnim: ValueAnimator? = null

    private val insetPx = dp(6f)

    init {
        contentDescription = "$label. Double-tap to confirm."
        isClickable = true
    }

    /**
     * Screen readers cannot drag a slider: their double-tap (performClick with touch exploration
     * on) is the accessible equivalent. A plain finger tap never completes anything.
     */
    override fun performClick(): Boolean {
        val handled = super.performClick()
        val am = context.getSystemService(android.view.accessibility.AccessibilityManager::class.java)
        if (am?.isTouchExplorationEnabled == true && isEnabled && !triggered) {
            triggered = true
            thumbOffsetPx = maxTravel()
            invalidate()
            onAcknowledged?.invoke()
            return true
        }
        return handled
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val desiredH = dp(60f).toInt()
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = resolveSize(desiredH, heightMeasureSpec)
        setMeasuredDimension(w, h)
    }

    private fun thumbRadius(): Float = (height - insetPx * 2f) / 2f
    private fun maxTravel(): Float = (width - insetPx * 2f - thumbRadius() * 2f).coerceAtLeast(1f)

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val r = height / 2f
        trackRect.set(0f, 0f, width.toFloat(), height.toFloat())
        canvas.drawRoundRect(trackRect, r, r, trackPaint)
        canvas.drawRoundRect(trackRect, r, r, borderPaint)

        val thumbR = thumbRadius()
        val cx = insetPx + thumbR + thumbOffsetPx
        val cy = height / 2f

        if (thumbOffsetPx > 0f) {
            progressRect.set(0f, 0f, (cx + thumbR + insetPx).coerceAtMost(width.toFloat()), height.toFloat())
            canvas.drawRoundRect(progressRect, r, r, progressPaint)
        }

        val progress = (thumbOffsetPx / maxTravel()).coerceIn(0f, 1f)
        labelPaint.alpha = ((1f - progress * 1.4f).coerceIn(0f, 1f) * 255).toInt()
        val labelY = cy - (labelPaint.descent() + labelPaint.ascent()) / 2f
        canvas.drawText("$label →", width / 2f + thumbR * 0.4f, labelY, labelPaint)

        canvas.drawCircle(cx, cy, thumbR, thumbPaint)
        val arrowY = cy - (arrowPaint.descent() + arrowPaint.ascent()) / 2f
        canvas.drawText("→", cx, arrowY, arrowPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled || triggered) return false
        val thumbR = thumbRadius()
        val max = maxTravel()

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                resetAnim?.cancel()
                val thumbCenter = insetPx + thumbR + thumbOffsetPx
                if (abs(event.x - thumbCenter) <= thumbR * 1.8f) {
                    dragging = true
                    downX = event.x - thumbOffsetPx
                    parent?.requestDisallowInterceptTouchEvent(true)
                    return true
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (dragging) {
                    thumbOffsetPx = (event.x - downX).coerceIn(0f, max)
                    invalidate()
                    if (thumbOffsetPx >= max * 0.85f && !triggered) {
                        triggered = true
                        dragging = false
                        thumbOffsetPx = max
                        invalidate()
                        performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                        onAcknowledged?.invoke()
                    }
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (dragging) {
                    dragging = false
                    parent?.requestDisallowInterceptTouchEvent(false)
                    if (!triggered) springBack()
                    return true
                }
            }
        }
        return super.onTouchEvent(event)
    }

    fun resetSlider() {
        triggered = false
        thumbOffsetPx = 0f
        invalidate()
    }

    private fun springBack() {
        resetAnim?.cancel()
        resetAnim = ValueAnimator.ofFloat(thumbOffsetPx, 0f).apply {
            duration = 180L
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                thumbOffsetPx = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun dp(v: Float): Float = v * resources.displayMetrics.density
    private fun sp(v: Float): Float = v * resources.displayMetrics.scaledDensity
}
