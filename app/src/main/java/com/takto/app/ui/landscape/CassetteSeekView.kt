package com.takto.app.ui.landscape

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.SeekBar
import com.takto.app.R

internal class CassetteSeekView(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var progress = 0f
    private var pointer = MotionEvent.INVALID_POINTER_ID
    var onStart: ((Float) -> Boolean)? = null
    var onPreview: ((Float) -> Unit)? = null
    var onCommit: ((Float) -> Unit)? = null
    var onCancel: (() -> Unit)? = null
    var onAdjust: ((Float) -> Boolean)? = null

    init {
        isFocusable = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        contentDescription = context.getString(R.string.seek_position)
    }

    fun showProgress(fraction: Float) {
        if (progress == fraction) return
        progress = fraction
        invalidate()
    }

    fun cancelGesture() {
        if (pointer == MotionEvent.INVALID_POINTER_ID) return
        releasePointer()
        onCancel?.invoke()
    }

    private fun releasePointer() {
        pointer = MotionEvent.INVALID_POINTER_ID
        parent?.requestDisallowInterceptTouchEvent(false)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val saved = canvas.save()
        canvas.scale(width / 160f, height / 62f)
        paint.style = Paint.Style.FILL
        paint.color = 0xFF414136.toInt()
        canvas.drawRoundRect(0f, 0f, 160f, 62f, 4f, 4f, paint)
        if (isFocused && isEnabled) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 1f
            paint.color = 0xFFDDC9A0.toInt()
            canvas.drawRoundRect(1f, 1f, 159f, 61f, 4f, 4f, paint)
        }
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 4f
        paint.strokeCap = Paint.Cap.ROUND
        paint.color = 0xFF777465.toInt()
        canvas.drawLine(12f, 31f, 148f, 31f, paint)
        val thumb = 12f + 136f * progress
        paint.color = if (isEnabled) 0xFFDDC9A0.toInt() else 0x59DDC9A0
        canvas.drawLine(12f, 31f, thumb, 31f, paint)
        paint.style = Paint.Style.FILL
        canvas.drawCircle(thumb, 31f, 5.5f, paint)
        canvas.restoreToCount(saved)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled || width == 0) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (onStart?.invoke(fraction(event.x)) != true) return false
                pointer = event.getPointerId(0)
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE -> {
                val index = event.findPointerIndex(pointer)
                if (index != -1) onPreview?.invoke(fraction(event.getX(index)))
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val index = event.actionIndex
                if (event.getPointerId(index) == pointer) {
                    releasePointer()
                    onCommit?.invoke(fraction(event.getX(index)))
                    performClick()
                }
            }
            MotionEvent.ACTION_CANCEL -> cancelGesture()
        }
        return true
    }

    override fun performClick(): Boolean = super.performClick()

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (isEnabled) {
            val target = when (keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MINUS -> progress - STEP
                KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_PLUS -> progress + STEP
                KeyEvent.KEYCODE_MOVE_HOME -> 0f
                KeyEvent.KEYCODE_MOVE_END -> 1f
                else -> null
            }
            if (target != null && adjust(target)) return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun getAccessibilityClassName(): CharSequence = SeekBar::class.java.name

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        if (!isEnabled) return
        info.rangeInfo = AccessibilityNodeInfo.RangeInfo.obtain(
            AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_PERCENT, 0f, 1f, progress,
        )
        info.isScrollable = true
        info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS)
        if (progress < 1f) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD)
        if (progress > 0f) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD)
    }

    override fun performAccessibilityAction(action: Int, arguments: Bundle?): Boolean {
        if (isEnabled) {
            val target = when (action) {
                AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.id ->
                    arguments?.takeIf { it.containsKey(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE) }
                        ?.getFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE)
                AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD.id -> progress + STEP
                AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD.id -> progress - STEP
                else -> null
            }
            if (target != null && adjust(target)) return true
        }
        return super.performAccessibilityAction(action, arguments)
    }

    private fun adjust(target: Float): Boolean {
        if (!target.isFinite()) return false
        return onAdjust?.invoke(target.coerceIn(0f, 1f)) == true
    }

    private fun fraction(x: Float): Float = ((x * 160f / width - 12f) / 136f).coerceIn(0f, 1f)

    private companion object {
        const val STEP = .05f
    }
}
