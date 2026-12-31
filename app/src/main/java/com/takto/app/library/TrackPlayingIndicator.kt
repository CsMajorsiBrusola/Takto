package com.takto.app.library

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import com.takto.app.R
import com.takto.app.ui.pillAnimationsEnabled
import kotlin.math.sin

internal class TrackPlayingIndicator(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.getColor(R.color.player_champagne)
        strokeCap = Paint.Cap.ROUND
    }
    private var running = false

    /** False holds the bars still, for a paused track. */
    var moving = true
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        running = isVisible && pillAnimationsEnabled()
        if (running) invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val phase = if (running && moving) (SystemClock.uptimeMillis() % 900) / 900f * 6.283185f else 0f
        paint.strokeWidth = width / 8f
        for (bar in 0..2) {
            val x = width * (.18f + .30f * bar)
            val amplitude = .47f + .23f * sin(phase + bar * 1.9f)
            canvas.drawLine(x, height * (.82f - amplitude), x, height * .82f, paint)
        }
        if (running && moving) postInvalidateDelayed(33)
    }
}
