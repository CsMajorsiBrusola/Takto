package com.takto.app.ui.settings

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Build
import android.os.Bundle
import android.util.TypedValue
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import com.takto.app.R
import kotlin.math.roundToInt

/** A vertical, half-decibel fader with touch, keyboard, and range-based accessibility controls. */
internal class EqualizerGainSlider(
    context: Context,
    private val label: String,
    initialGainDb: Float,
    private val onGainChanged: (Float) -> Unit,
) : View(context) {
    private val champagne = context.getColor(R.color.player_champagne)
    private val ivory = context.getColor(R.color.takto_portrait_primary)
    private val rail = context.getColor(R.color.player_graphite)
    private val trackWidth = dp(12f)
    private val knobRadius = trackWidth / 2f
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    var gainDb: Float = quantize(initialGainDb)
        private set

    init {
        isFocusable = true
        isClickable = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        contentDescription = accessibilityLabel()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val centerX = width / 2f
        val top = paddingTop + knobRadius
        val bottom = height - paddingBottom - knobRadius
        if (bottom <= top) return
        val zeroY = yForGain(0f, top, bottom)
        val knobY = yForGain(gainDb, top, bottom)
        paint.color = rail
        paint.strokeWidth = trackWidth
        paint.strokeCap = Paint.Cap.ROUND
        canvas.drawLine(centerX, top, centerX, bottom, paint)
        paint.color = ivory
        paint.strokeWidth = dp(2f)
        canvas.drawLine(centerX - dp(8f), zeroY, centerX + dp(8f), zeroY, paint)
        paint.color = champagne
        paint.strokeWidth = trackWidth
        canvas.drawLine(centerX, zeroY, centerX, knobY, paint)
        canvas.drawCircle(centerX, knobY, knobRadius, paint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                updateFromY(event.y)
                return true
            }
            MotionEvent.ACTION_UP -> {
                updateFromY(event.y)
                performClick()
                return true
            }
            MotionEvent.ACTION_CANCEL -> return true
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = "android.widget.SeekBar"
        info.contentDescription = accessibilityLabel()
        info.setRangeInfo(AccessibilityNodeInfo.RangeInfo.obtain(
            AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_FLOAT, -12f, 12f, gainDb,
        ))
        info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS)
        info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD)
        info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) info.stateDescription = valueDescription()
    }

    override fun performAccessibilityAction(action: Int, arguments: Bundle?): Boolean {
        when (action) {
            AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.id -> {
                val value = arguments?.getFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE)
                    ?: return false
                setGain(value, notify = true)
            }
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> setGain(gainDb + STEP_DB, notify = true)
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> setGain(gainDb - STEP_DB, notify = true)
            else -> return super.performAccessibilityAction(action, arguments)
        }
        return true
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val next = when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_RIGHT -> gainDb + STEP_DB
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT -> gainDb - STEP_DB
            else -> return super.onKeyDown(keyCode, event)
        }
        setGain(next, notify = true)
        return true
    }

    private fun updateFromY(y: Float) {
        val top = paddingTop + knobRadius
        val bottom = height - paddingBottom - knobRadius
        if (bottom <= top) return
        val fraction = (1f - ((y - top) / (bottom - top))).coerceIn(0f, 1f)
        setGain(-MAX_GAIN_DB + fraction * MAX_GAIN_DB * 2f, notify = true)
    }

    private fun setGain(value: Float, notify: Boolean) {
        val next = quantize(value)
        if (gainDb == next) return
        gainDb = next
        contentDescription = accessibilityLabel()
        invalidate()
        if (notify) onGainChanged(next)
    }

    private fun yForGain(value: Float, top: Float, bottom: Float): Float =
        bottom - ((value + MAX_GAIN_DB) / (MAX_GAIN_DB * 2f)) * (bottom - top)

    private fun accessibilityLabel() = "$label, ${valueDescription()}"

    private fun valueDescription(): String =
        context.getString(R.string.equalizer_gain_value, gainDb)

    private fun dp(value: Float): Float = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, value, resources.displayMetrics,
    )

    private fun quantize(value: Float): Float =
        if (value.isFinite()) {
            (value.coerceIn(-MAX_GAIN_DB, MAX_GAIN_DB) * 2f).roundToInt() / 2f
        } else 0f

    private companion object {
        const val MAX_GAIN_DB = 12f
        const val STEP_DB = 0.5f
    }
}
