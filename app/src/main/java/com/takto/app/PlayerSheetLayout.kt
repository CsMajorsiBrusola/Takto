package com.takto.app

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.ViewConfiguration
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import androidx.core.view.isVisible
import com.takto.app.ui.pillAnimationsEnabled
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Cohesive vertically draggable player sheet with two resting states: [State.COLLAPSED] and [State.EXPANDED].
 */
internal class PlayerSheetLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : FrameLayout(context, attrs) {

    enum class State { COLLAPSED, EXPANDED }

    private val configuration = ViewConfiguration.get(context)
    private val touchSlop = configuration.scaledTouchSlop
    private val minFlingVelocity = configuration.scaledMinimumFlingVelocity * 5f
    private val maxFlingVelocity = configuration.scaledMaximumFlingVelocity.toFloat()
    private val interpolator = DecelerateInterpolator()

    private var state = State.COLLAPSED
    private var dragStartState = State.COLLAPSED
    private var animator: ValueAnimator? = null
    private var velocityTracker: VelocityTracker? = null
    private var activePointerId = MotionEvent.INVALID_POINTER_ID
    private var downRawX = 0f
    private var downRawY = 0f
    private var dragOriginRawY = 0f
    private var dragStartTranslationY = 0f
    private var dragging = false
    private var settled = true
    private var hardwareLayerActive = false

    var onStateChanged: ((State) -> Unit)? = null
    var onDragStarted: (() -> Unit)? = null
    var canDragDown: (() -> Boolean)? = null

    val currentState: State
        get() = state

    val isDragging: Boolean
        get() = dragging

    init {
        isVisible = false
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (h <= 0) return
        if (settled && animator?.isRunning != true && !dragging) {
            translationY = if (state == State.EXPANDED) 0f else h.toFloat()
        }
    }

    fun expand(animate: Boolean = true) {
        if (state == State.EXPANDED && settled && isVisible && translationY == 0f) return
        state = State.EXPANDED
        settled = false
        isVisible = true
        if (!animate || height <= 0 || !pillAnimationsEnabled()) {
            animator?.cancel()
            setHardwareLayer(false)
            translationY = 0f
            settled = true
            onStateChanged?.invoke(State.EXPANDED)
            return
        }
        if (translationY == 0f && !dragging) {
            translationY = height.toFloat()
        }
        animateTo(0f, State.EXPANDED)
    }

    fun collapse(animate: Boolean = true) {
        if (state == State.COLLAPSED && settled && !isVisible) return
        state = State.COLLAPSED
        settled = false
        if (!animate || height <= 0 || !pillAnimationsEnabled()) {
            animator?.cancel()
            setHardwareLayer(false)
            translationY = height.toFloat()
            isVisible = false
            settled = true
            onStateChanged?.invoke(State.COLLAPSED)
            return
        }
        animateTo(height.toFloat(), State.COLLAPSED)
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (!isVisible || height <= 0) return false
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                activePointerId = ev.getPointerId(0)
                downRawX = ev.rawX
                downRawY = ev.rawY
                dragging = false
                if (animator?.isRunning == true) {
                    animator?.cancel()
                    settled = false
                    beginDrag(downRawY)
                    initVelocityTracker(ev)
                    return true
                }
                initVelocityTracker(ev)
            }
            MotionEvent.ACTION_MOVE -> {
                val index = ev.findPointerIndex(activePointerId)
                if (index < 0) return false
                addVelocityMovement(ev)
                val rawX = rawXForIndex(ev, index)
                val rawY = rawYForIndex(ev, index)
                val dx = rawX - downRawX
                val dy = rawY - downRawY
                if (abs(dy) > touchSlop && abs(dy) > abs(dx)) {
                    val pullingDown = dy > 0f && (canDragDown?.invoke() != false)
                    val pullingUpWhenPartiallyOpen = dy < 0f && translationY > 0f
                    if (pullingDown || pullingUpWhenPartiallyOpen) {
                        beginDrag(rawY)
                        parent?.requestDisallowInterceptTouchEvent(true)
                        return true
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragging = false
                recycleVelocityTracker()
            }
        }
        return dragging
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (!isVisible || height <= 0) return false
        addVelocityMovement(ev)
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                activePointerId = ev.getPointerId(0)
                downRawX = ev.rawX
                downRawY = ev.rawY
                initVelocityTracker(ev)
                return true
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                val actionIndex = ev.actionIndex
                activePointerId = ev.getPointerId(actionIndex)
                if (dragging) {
                    dragStartTranslationY = translationY
                    dragOriginRawY = rawYForIndex(ev, actionIndex)
                }
            }
            MotionEvent.ACTION_MOVE -> {
                val index = ev.findPointerIndex(activePointerId)
                if (index < 0) return true
                val rawY = rawYForIndex(ev, index)
                if (!dragging && abs(rawY - downRawY) > touchSlop) {
                    beginDrag(rawY)
                }
                if (dragging) {
                    translationY = (dragStartTranslationY + (rawY - dragOriginRawY))
                        .coerceIn(0f, height.toFloat())
                }
            }
            MotionEvent.ACTION_POINTER_UP -> {
                val pointerIndex = ev.actionIndex
                if (ev.getPointerId(pointerIndex) == activePointerId) {
                    val newIndex = if (pointerIndex == 0) 1 else 0
                    activePointerId = ev.getPointerId(newIndex)
                    if (dragging) {
                        dragStartTranslationY = translationY
                        dragOriginRawY = rawYForIndex(ev, newIndex)
                    }
                }
            }
            MotionEvent.ACTION_UP -> {
                if (dragging) {
                    finishDrag(cancelled = false)
                }
                dragging = false
                activePointerId = MotionEvent.INVALID_POINTER_ID
                recycleVelocityTracker()
            }
            MotionEvent.ACTION_CANCEL -> {
                if (dragging) {
                    finishDrag(cancelled = true)
                }
                dragging = false
                activePointerId = MotionEvent.INVALID_POINTER_ID
                recycleVelocityTracker()
            }
        }
        return true
    }

    fun onExternalDragEvent(ev: MotionEvent) {
        val sheetHeight = dragSheetHeight()
        if (sheetHeight <= 0) return
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                if (!dragging) {
                    animator?.cancel()
                    if (!isVisible || height <= 0 || (state == State.COLLAPSED && translationY == 0f)) {
                        translationY = sheetHeight.toFloat()
                    }
                    isVisible = true
                    activePointerId = ev.getPointerId(ev.actionIndex)
                    initVelocityTracker(ev)
                    beginDrag(rawYForIndex(ev, ev.actionIndex))
                    return
                }
                addVelocityMovement(ev)
                val index = ev.findPointerIndex(activePointerId)
                if (index < 0) return
                val rawY = rawYForIndex(ev, index)
                translationY = (dragStartTranslationY + (rawY - dragOriginRawY))
                    .coerceIn(0f, sheetHeight.toFloat())
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (!dragging) return
                addVelocityMovement(ev)
                val actionIndex = ev.actionIndex
                activePointerId = ev.getPointerId(actionIndex)
                dragStartTranslationY = translationY
                dragOriginRawY = rawYForIndex(ev, actionIndex)
            }
            MotionEvent.ACTION_POINTER_UP -> {
                if (!dragging) return
                addVelocityMovement(ev)
                val pointerIndex = ev.actionIndex
                if (ev.getPointerId(pointerIndex) == activePointerId) {
                    val newIndex = if (pointerIndex == 0) 1 else 0
                    activePointerId = ev.getPointerId(newIndex)
                    dragStartTranslationY = translationY
                    dragOriginRawY = rawYForIndex(ev, newIndex)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (dragging) {
                    addVelocityMovement(ev)
                    finishDrag(cancelled = ev.actionMasked == MotionEvent.ACTION_CANCEL)
                }
                dragging = false
                activePointerId = MotionEvent.INVALID_POINTER_ID
                recycleVelocityTracker()
            }
        }
    }

    private fun dragSheetHeight(): Int =
        if (height > 0) height
        else (parent as? android.view.View)?.height?.takeIf { it > 0 }
            ?: resources.displayMetrics.heightPixels

    private fun beginDrag(originRawY: Float) {
        dragging = true
        settled = false
        dragStartState = state
        dragStartTranslationY = translationY
        dragOriginRawY = originRawY
        setHardwareLayer(true)
        onDragStarted?.invoke()
    }

    private fun finishDrag(cancelled: Boolean) {
        val sheetHeight = dragSheetHeight()
        val targetState = if (cancelled) {
            dragStartState
        } else {
            val tracker = velocityTracker
            tracker?.computeCurrentVelocity(1000, maxFlingVelocity)
            val yVelocity = tracker?.getYVelocity(activePointerId) ?: 0f
            val projectedY = translationY + yVelocity * 0.16f
            when {
                abs(yVelocity) >= minFlingVelocity -> if (yVelocity > 0f) State.COLLAPSED else State.EXPANDED
                dragStartState == State.COLLAPSED -> if (projectedY < sheetHeight * 0.6f) State.EXPANDED else State.COLLAPSED
                else -> if (projectedY > sheetHeight * 0.4f) State.COLLAPSED else State.EXPANDED
            }
        }
        state = targetState
        val targetY = if (targetState == State.EXPANDED) 0f else sheetHeight.toFloat()
        animateTo(targetY, targetState)
    }

    private fun animateTo(targetY: Float, targetState: State) {
        animator?.cancel()
        val startY = translationY
        if (abs(startY - targetY) < 0.5f || !pillAnimationsEnabled()) {
            setHardwareLayer(false)
            translationY = targetY
            isVisible = targetState == State.EXPANDED
            settled = true
            onStateChanged?.invoke(targetState)
            return
        }
        setHardwareLayer(true)
        val fraction = (abs(targetY - startY) / dragSheetHeight().coerceAtLeast(1)).coerceIn(0.25f, 1f)
        val duration = (240f * fraction).roundToLong().coerceIn(140L, 240L)
        animator = ValueAnimator.ofFloat(startY, targetY).apply {
            this.duration = duration
            this.interpolator = this@PlayerSheetLayout.interpolator
            addUpdateListener { translationY = it.animatedValue as Float }
            addListener(object : AnimatorListenerAdapter() {
                private var wasCancelled = false
                override fun onAnimationCancel(animation: Animator) {
                    wasCancelled = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    if (wasCancelled) return
                    animator = null
                    setHardwareLayer(false)
                    translationY = targetY
                    isVisible = targetState == State.EXPANDED
                    settled = true
                    onStateChanged?.invoke(targetState)
                }
            })
            start()
        }
    }

    private fun setHardwareLayer(enabled: Boolean) {
        if (hardwareLayerActive == enabled) return
        hardwareLayerActive = enabled
        setLayerType(if (enabled) LAYER_TYPE_HARDWARE else LAYER_TYPE_NONE, null)
    }

    private fun rawXForIndex(ev: MotionEvent, index: Int): Float =
        ev.getX(index) + (ev.rawX - ev.x)

    private fun rawYForIndex(ev: MotionEvent, index: Int): Float =
        ev.getY(index) + (ev.rawY - ev.y)

    private fun initVelocityTracker(ev: MotionEvent) {
        velocityTracker?.clear() ?: run { velocityTracker = VelocityTracker.obtain() }
        addVelocityMovement(ev)
    }

    private fun addVelocityMovement(ev: MotionEvent) {
        val tracker = velocityTracker ?: return
        val copy = MotionEvent.obtain(ev)
        copy.offsetLocation(ev.rawX - ev.x, ev.rawY - ev.y)
        tracker.addMovement(copy)
        copy.recycle()
    }

    private fun recycleVelocityTracker() {
        velocityTracker?.recycle()
        velocityTracker = null
    }
}
