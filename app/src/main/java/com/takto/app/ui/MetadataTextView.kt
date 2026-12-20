package com.takto.app.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.os.Build
import android.provider.Settings
import android.text.Layout
import android.text.StaticLayout
import android.util.AttributeSet
import android.view.animation.LinearInterpolator
import androidx.appcompat.widget.AppCompatTextView
import androidx.core.graphics.withClip
import kotlin.math.ceil
import kotlin.math.roundToLong

/** Keep the TextView's typography, measurement and accessibility text. Only overflow is drawn twice. */
class MetadataTextView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : AppCompatTextView(context, attrs) {
    private val density = resources.displayMetrics.density
    private var strip: StaticLayout? = null
    private var dirty = true
    private var overflowing = false
    private var visibleToUser = false
    private var suspended = false
    private var distance = 0f
    private var animator: ValueAnimator? = null
    internal var offsetPx = 0f
        private set
    internal var marqueeAfterLastLine = false
        set(value) {
            if (field == value) return
            field = value
            restart()
        }

    fun suspendScroll(value: Boolean) {
        if (suspended == value) return
        suspended = value
        // Stationary labels don't need a new draw at either end of a swipe.
        if (overflowing) restart()
    }

    fun restart() {
        cancelScroll()
        dirty = true
        invalidate()
    }

    override fun onTextChanged(text: CharSequence?, start: Int, before: Int, count: Int) {
        super.onTextChanged(text, start, before, count)
        // TextView already schedules a draw when its text changes.
        cancelScroll()
        dirty = true
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        restart()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (visibleToUser == isVisible) return
        visibleToUser = isVisible
        restart()
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        restart()
    }

    override fun onDetachedFromWindow() {
        visibleToUser = false
        cancelScroll()
        super.onDetachedFromWindow()
    }

    private fun cancelScroll() {
        strip = null
        animator?.cancel()
        offsetPx = 0f
    }

    private fun motionEnabled() = if (Build.VERSION.SDK_INT >= 26) {
        ValueAnimator.areAnimatorsEnabled()
    } else {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
    }

    private fun prepare(available: Int) {
        dirty = false
        val lines = layout ?: return
        overflowing = if (marqueeAfterLastLine) {
            lines.lineCount > 0 && lines.getEllipsisCount(lines.lineCount - 1) > 0
        } else {
            lines.lineCount > 1 || (lines.lineCount == 1 &&
                (lines.getEllipsisCount(0) > 0 || lines.getLineWidth(0) > available))
        }
        if (!overflowing || suspended || !visibleToUser || !hasWindowFocus() || available <= 0 || !motionEnabled()) return
        val label = text.toString().replace('\n', ' ')
        val width = ceil(Layout.getDesiredWidth(label, paint)).toInt()
        if (width <= available) return
        strip = StaticLayout.Builder.obtain(label, 0, label.length, paint, width)
            .setIncludePad(false).setMaxLines(1).build()
        distance = width + 40f * density
        val scroll = animator ?: ValueAnimator.ofFloat(0f, 1f).apply {
            interpolator = LinearInterpolator()
            startDelay = 1500L
            addUpdateListener {
                offsetPx = distance * it.animatedFraction
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    // The second copy now occupies exactly the first copy's starting position.
                    offsetPx = 0f
                    if (strip != null && motionEnabled()) animation.start()
                }
            })
        }.also { animator = it }
        scroll.duration = (distance * 1000 / (30f * density)).roundToLong()
        scroll.start()
    }

    override fun onDraw(canvas: Canvas) {
        val available = width - compoundPaddingLeft - compoundPaddingRight
        if (dirty) prepare(available)
        val line = strip
        if (line == null) {
            super.onDraw(canvas)
            return
        }
        canvas.withClip(compoundPaddingLeft, 0, width - compoundPaddingRight, height) {
            paint.color = currentTextColor
            translate(compoundPaddingLeft - offsetPx, (height - line.height) / 2f)
            line.draw(canvas)
            if (distance - offsetPx < available) {
                translate(distance, 0f)
                line.draw(canvas)
            }
        }
    }
}
