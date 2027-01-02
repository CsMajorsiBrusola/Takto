package com.takto.app.ui.settings

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.Bundle
import android.util.TypedValue
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.VelocityTracker
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.HorizontalScrollView
import androidx.core.graphics.ColorUtils
import com.takto.app.R
import kotlin.math.abs
import kotlin.math.roundToInt

/** A bipolar vertical fader with touch, keyboard, and range-based accessibility controls. */
internal class EqualizerGainSlider(
    context: Context,
    private val label: String,
    initialGainDb: Float,
    private val onGainChanged: (Float) -> Unit,
) : View(context) {
    private val champagne = context.getColor(R.color.player_champagne)
    private val rail = context.getColor(R.color.player_graphite)
    private val trackWidth = dp(4f)
    private val centerGap = dp(2f)
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val trackRect = RectF()
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var verticalDrag = false
    private var horizontalGesture = false
    private var velocityTracker: VelocityTracker? = null
    var gainDb: Float = quantize(initialGainDb)
        private set

    init {
        isFocusable = true
        isClickable = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        contentDescription = accessibilityLabel()
        background = RippleDrawable(
            ColorStateList.valueOf(ColorUtils.setAlphaComponent(champagne, 0x33)),
            null,
            null,
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val centerX = width / 2f
        val top = paddingTop + dp(2f)
        val bottom = height - paddingBottom - dp(2f)
        if (bottom <= top) return
        val zeroY = yForGain(0f, top, bottom)
        val topOfGap = zeroY - centerGap / 2f
        val bottomOfGap = zeroY + centerGap / 2f
        drawBar(canvas, centerX, top, topOfGap, rail)
        drawBar(canvas, centerX, bottomOfGap, bottom, rail)
        val valueY = yForGain(gainDb, top, bottom)
        when {
            gainDb > 0f -> drawBar(canvas, centerX, valueY, topOfGap, champagne)
            gainDb < 0f -> drawBar(canvas, centerX, bottomOfGap, valueY, champagne)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                velocityTracker?.recycle()
                velocityTracker = VelocityTracker.obtain().also { it.addMovement(event) }
                downX = event.x
                downY = event.y
                lastX = event.x
                verticalDrag = false
                horizontalGesture = false
                isPressed = true
                parent?.requestDisallowInterceptTouchEvent(true)
                background?.setHotspot(event.x, event.y)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                velocityTracker?.addMovement(event)
                if (!verticalDrag && !horizontalGesture) {
                    val dx = abs(event.x - downX)
                    val dy = abs(event.y - downY)
                    if (dx > touchSlop && dx > dy) {
                        horizontalGesture = true
                        isPressed = false
                    }
                    if (!horizontalGesture && dy > touchSlop && dy >= dx) {
                        verticalDrag = true
                    }
                }
                if (horizontalGesture) {
                    horizontalScrollView()?.scrollBy((lastX - event.x).toInt(), 0)
                } else if (verticalDrag) {
                    updateFromY(event.y)
                }
                lastX = event.x
                return true
            }
            MotionEvent.ACTION_UP -> {
                velocityTracker?.addMovement(event)
                if (!horizontalGesture) {
                    updateFromY(event.y)
                    performClick()
                } else {
                    velocityTracker?.computeCurrentVelocity(1000)
                    horizontalScrollView()?.fling(-(velocityTracker?.xVelocity?.toInt() ?: 0))
                }
                velocityTracker?.recycle()
                velocityTracker = null
                isPressed = false
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                velocityTracker?.recycle()
                velocityTracker = null
                isPressed = false
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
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
        val top = paddingTop + dp(2f)
        val bottom = height - paddingBottom - dp(2f)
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

    private fun drawBar(canvas: Canvas, centerX: Float, startY: Float, endY: Float, color: Int) {
        val top = minOf(startY, endY)
        val bottom = maxOf(startY, endY)
        if (bottom <= top) return
        trackRect.set(
            centerX - trackWidth / 2f,
            top,
            centerX + trackWidth / 2f,
            bottom,
        )
        paint.color = color
        val radius = minOf(trackWidth / 2f, (bottom - top) / 2f)
        canvas.drawRoundRect(trackRect, radius, radius, paint)
    }

    private fun horizontalScrollView(): HorizontalScrollView? {
        var current = parent
        while (current is View) {
            if (current is HorizontalScrollView) return current
            current = current.parent
        }
        return null
    }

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
