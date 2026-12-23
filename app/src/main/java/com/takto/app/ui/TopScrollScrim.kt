package com.takto.app.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.view.View
import androidx.core.graphics.ColorUtils
import com.takto.app.AppThemeSettings
import com.takto.app.nonessentialAnimationsEnabled

/** A non-interactive fade behind persistent controls and system status icons. */
internal class TopScrollScrim(context: Context) : View(context) {
    private val paint = Paint()
    private var tint = AppThemeSettings.surfaceColor(context)
    private var colorAnimator: ValueAnimator? = null

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun setColor(color: Int, animate: Boolean = false) {
        if (tint == color) return
        colorAnimator?.cancel()
        colorAnimator = null
        if (animate && context.nonessentialAnimationsEnabled()) {
            val start = tint
            colorAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 300L
                addUpdateListener {
                    tint = ColorUtils.blendARGB(start, color, it.animatedValue as Float)
                    updateGradient()
                }
                start()
            }
            return
        }
        tint = color
        updateGradient()
    }

    override fun onDetachedFromWindow() {
        colorAnimator?.cancel()
        colorAnimator = null
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        updateGradient()
    }

    private fun updateGradient() {
        if (height == 0) return
        paint.shader = LinearGradient(
            0f, 0f, 0f, height.toFloat(),
            intArrayOf(
                ColorUtils.setAlphaComponent(tint, 242),
                ColorUtils.setAlphaComponent(tint, 231),
                ColorUtils.setAlphaComponent(tint, 210),
                ColorUtils.setAlphaComponent(tint, 0),
            ),
            floatArrayOf(0f, .45f, .82f, 1f),
            Shader.TileMode.CLAMP,
        )
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
    }
}
