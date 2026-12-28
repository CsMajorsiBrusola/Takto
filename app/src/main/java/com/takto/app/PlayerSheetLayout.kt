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
import android.widget.FrameLayout
import androidx.core.view.isVisible
import androidx.interpolator.view.animation.FastOutSlowInInterpolator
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

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val minFlingVelocity = ViewConfiguration.get(context).scaledMinimumFlingVelocity * 3f
    private val maxFlingVelocity = ViewConfiguration.get(context).scaledMaximumFlingVelocity.toFloat()
    private val interpolator = FastOutSlowInInterpolator()

    private var state = State.COLLAPSED
    private var animator: ValueAnimator? = null
    private var velocityTracker: VelocityTracker? = null
    private var activePointerId = MotionEvent.INVALID_POINTER_ID
    private var downX = 0f
    private var downY = 0f
    private var lastY = 0f
    private var dragging = false
    private var settled = true

    var onStateChanged: ((State) -> Unit)? = null
    var onDragStarted: (() -> Unit)? = null
    var canDragDown: (() -> Boolean)? = null

    val currentState: State
        get() = state

    val isExpandedOrDragging: Boolean
        get() = state == State.EXPANDED || dragging || animator?.isRunning == true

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
        if (!animate || height <= 0) {
            animator?.cancel()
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
        if (!animate || height <= 0) {
            animator?.cancel()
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
                downX = ev.x
                downY = ev.y
                lastY = ev.y
                dragging = false
                if (animator?.isRunning == true) {
                    animator?.cancel()
                    settled = false
                    dragging = true
                    initVelocityTracker(ev)
                    onDragStarted?.invoke()
                    return true
                }
                initVelocityTracker(ev)
            }
            MotionEvent.ACTION_MOVE -> {
                val index = ev.findPointerIndex(activePointerId)
                if (index < 0) return false
                val x = ev.getX(index)
                val y = ev.getY(index)
                val dx = x - downX
                val dy = y - downY
                if (abs(dy) > touchSlop && abs(dy) > abs(dx)) {
                    val pullingDown = dy > 0f && (canDragDown?.invoke() != false)
                    val pullingUpWhenPartiallyOpen = dy < 0f && translationY > 0f
                    if (pullingDown || pullingUpWhenPartiallyOpen) {
                        dragging = true
                        settled = false
                        lastY = y
                        parent?.requestDisallowInterceptTouchEvent(true)
                        onDragStarted?.invoke()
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
                downX = ev.x
                downY = ev.y
                lastY = ev.y
                initVelocityTracker(ev)
                return true
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                val actionIndex = ev.actionIndex
                activePointerId = ev.getPointerId(actionIndex)
                lastY = ev.getY(actionIndex)
            }
            MotionEvent.ACTION_MOVE -> {
                val index = ev.findPointerIndex(activePointerId)
                if (index < 0) return true
                val y = ev.getY(index)
                val dy = y - lastY
                lastY = y
                if (!dragging && abs(y - downY) > touchSlop) {
                    dragging = true
                    settled = false
                    onDragStarted?.invoke()
                }
                if (dragging) {
                    translationY = (translationY + dy).coerceIn(0f, height.toFloat())
                }
            }
            MotionEvent.ACTION_POINTER_UP -> {
                val pointerIndex = ev.actionIndex
                if (ev.getPointerId(pointerIndex) == activePointerId) {
                    val newIndex = if (pointerIndex == 0) 1 else 0
                    activePointerId = ev.getPointerId(newIndex)
                    lastY = ev.getY(newIndex)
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

    private fun finishDrag(cancelled: Boolean) {
        val targetState = if (cancelled) {
            state
        } else {
            val tracker = velocityTracker
            tracker?.computeCurrentVelocity(1000, maxFlingVelocity)
            val yVelocity = tracker?.getYVelocity(activePointerId) ?: 0f
            when {
                abs(yVelocity) >= minFlingVelocity -> if (yVelocity > 0f) State.COLLAPSED else State.EXPANDED
                translationY > height * 0.35f -> State.COLLAPSED
                else -> State.EXPANDED
            }
        }
        state = targetState
        val targetY = if (targetState == State.EXPANDED) 0f else height.toFloat()
        animateTo(targetY, targetState)
    }

    private fun animateTo(targetY: Float, targetState: State) {
        animator?.cancel()
        val startY = translationY
        if (abs(startY - targetY) < 0.5f) {
            translationY = targetY
            isVisible = targetState == State.EXPANDED
            settled = true
            onStateChanged?.invoke(targetState)
            return
        }
        val fraction = (abs(targetY - startY) / height.coerceAtLeast(1)).coerceIn(0.2f, 1f)
        val duration = (260f * fraction).roundToLong().coerceIn(140L, 260L)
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
                    translationY = targetY
                    isVisible = targetState == State.EXPANDED
                    settled = true
                    onStateChanged?.invoke(targetState)
                }
            })
            start()
        }
    }

    private fun initVelocityTracker(ev: MotionEvent) {
        velocityTracker?.clear() ?: run { velocityTracker = VelocityTracker.obtain() }
        addVelocityMovement(ev)
    }

    private fun addVelocityMovement(ev: MotionEvent) {
        val tracker = velocityTracker ?: return
        val copy = MotionEvent.obtain(ev)
        copy.offsetLocation(0f, translationY)
        tracker.addMovement(copy)
        copy.recycle()
    }

    private fun recycleVelocityTracker() {
        velocityTracker?.recycle()
        velocityTracker = null
    }
}
