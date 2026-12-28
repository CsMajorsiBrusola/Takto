package com.takto.app.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.animation.DecelerateInterpolator
import android.widget.CompoundButton
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import com.takto.app.R
import kotlin.math.roundToInt

/**
 * Shared Takto capsule toggle switch using Graphite/Champagne track and Ivory thumb.
 */
internal class TaktoSwitch @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : CompoundButton(context, attrs) {

    private val trackWidth = dp(50f)
    private val trackHeight = dp(28f)
    private val thumbInset = dp(3f)

    private val champagne = ContextCompat.getColor(context, R.color.player_champagne)
    private val graphite = ContextCompat.getColor(context, R.color.player_graphite)
    private val ivory = ContextCompat.getColor(context, R.color.player_ivory)

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = ivory
    }
    private val trackRect = RectF()
    private val interpolator = DecelerateInterpolator()

    private var progress = if (isChecked) 1f else 0f
    private var animator: ValueAnimator? = null

    init {
        isClickable = true
        isFocusable = true
    }

    override fun getAccessibilityClassName(): CharSequence = "android.widget.Switch"

    override fun setChecked(checked: Boolean) {
        val changed = isChecked != checked
        super.setChecked(checked)
        if (!changed) return
        val target = if (checked) 1f else 0f
        if (!isAttachedToWindow || !isLaidOut || !pillAnimationsEnabled()) {
            animator?.cancel()
            progress = target
            invalidate()
            return
        }
        animator?.cancel()
        animator = ValueAnimator.ofFloat(progress, target).apply {
            duration = 160L
            this.interpolator = this@TaktoSwitch.interpolator
            addUpdateListener {
                progress = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val desiredWidth = trackWidth.roundToInt() + paddingLeft + paddingRight
        val desiredHeight = trackHeight.roundToInt() + paddingTop + paddingBottom
        setMeasuredDimension(
            resolveSize(desiredWidth, widthMeasureSpec),
            resolveSize(desiredHeight, heightMeasureSpec),
        )
    }

    override fun onDraw(canvas: Canvas) {
        val left = paddingLeft + (width - paddingLeft - paddingRight - trackWidth) / 2f
        val top = paddingTop + (height - paddingTop - paddingBottom - trackHeight) / 2f
        trackRect.set(left, top, left + trackWidth, top + trackHeight)

        val alphaScale = if (isEnabled) 1f else 0.45f
        val blendedTrack = ColorUtils.blendARGB(graphite, champagne, progress)
        trackPaint.color = applyAlpha(blendedTrack, alphaScale)
        thumbPaint.color = applyAlpha(ivory, alphaScale)

        val trackRadius = trackHeight / 2f
        canvas.drawRoundRect(trackRect, trackRadius, trackRadius, trackPaint)

        val thumbDiameter = trackHeight - thumbInset * 2f
        val thumbRadius = thumbDiameter / 2f
        val travel = trackWidth - thumbInset * 2f - thumbDiameter
        val cx = left + thumbInset + thumbRadius + progress * travel
        val cy = top + trackHeight / 2f
        canvas.drawCircle(cx, cy, thumbRadius, thumbPaint)
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        super.onDetachedFromWindow()
    }

    private fun applyAlpha(color: Int, factor: Float): Int {
        if (factor >= 1f) return color
        val alpha = ((color ushr 24) * factor).roundToInt().coerceIn(0, 255)
        return (color and 0x00FFFFFF) or (alpha shl 24)
    }

    private fun dp(value: Float): Float = value * resources.displayMetrics.density
}
