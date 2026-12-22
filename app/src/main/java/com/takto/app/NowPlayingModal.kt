package com.takto.app

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.Rect
import android.os.Build
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.Window
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.doOnAttach
import androidx.core.view.doOnDetach
import androidx.core.view.doOnLayout
import androidx.core.view.updatePadding
import com.takto.app.ui.pillAnimationsEnabled
import kotlin.math.abs
import kotlin.math.roundToInt

/** Full-screen transparent window with an independently sized, inset-aware bottom or side surface. */
internal class NowPlayingModal(
    context: Context,
    private val surface: View,
    private val landscape: Boolean,
    private val sideWidth: Int,
    private val fillSideHeight: Boolean,
    private val openingSize: ((Int) -> Int)? = null,
    private val expandedSize: ((Int) -> Int)? = null,
    private val transitionMs: Long = 240L,
    private val animateOpening: Boolean = false,
    private val dim: Float = .52f,
) {
    private val scrollTargets = mutableListOf<View>()
    private val dragTargets = mutableListOf<View>()
    private val excludedTargets = mutableListOf<View>()
    var onDragChanged: (Boolean) -> Unit = {}

    private val root = GestureFrame(context)
    private val dialog = object : Dialog(context) {
        override fun cancel() {
            if (canDrag && extent > 0) animateTo(0, dismiss = true) else super.cancel()
        }
    }
    private var resting = 0
    private var extent = 0
    private var collapsed = 0
    private var measuredOpening = 0
    private var expanded = false
    private var animation: ValueAnimator? = null
    private var safeTop = 0
    private var closing = false
    private var dragInteraction = false
    private val canDrag get() = expandedSize != null

    fun addDragTarget(view: View) { dragTargets += view }
    fun setScrollTarget(view: View) { scrollTargets += view }
    fun excludeDragTarget(view: View) { excludedTargets += view }

    fun show(): Dialog {
        val baseLeft = surface.paddingLeft
        val baseTop = surface.paddingTop
        val baseRight = surface.paddingRight
        val baseBottom = surface.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val safe = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            safeTop = safe.top
            // The surface draws through the navigation area. Its padding protects only the controls.
            surface.updatePadding(baseLeft + safe.left, baseTop + if (landscape) safe.top else 0,
                baseRight + safe.right, baseBottom + safe.bottom)
            insets
        }
        root.addView(surface, FrameLayout.LayoutParams(
            if (landscape) sideWidth else -1, if (landscape && fillSideHeight) -1 else -2,
            if (landscape) Gravity.LEFT or Gravity.CENTER_VERTICAL else Gravity.BOTTOM,
        ))
        root.setOnClickListener { dialog.cancel() }
        surface.isClickable = true
        root.doOnLayout {
            measuredOpening = if (landscape) surface.width else surface.height
            collapsed = openingExtent()
            resting = collapsed
            render(if (animateOpening && canDrag && root.pillAnimationsEnabled()) 0 else resting)
            if (extent != resting) animateTo(resting)
        }
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setContentView(root)
        dialog.setCanceledOnTouchOutside(false)
        dialog.window?.apply {
            setBackgroundDrawableResource(android.R.color.transparent)
            setWindowAnimations(0)
            clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN)
            setLayout(-1, -1)
            WindowCompat.setDecorFitsSystemWindows(this, false)
            @Suppress("DEPRECATION")
            navigationBarColor = Color.TRANSPARENT
            @Suppress("DEPRECATION")
            statusBarColor = Color.TRANSPARENT
            if (Build.VERSION.SDK_INT >= 29) {
                isNavigationBarContrastEnforced = false
                @Suppress("DEPRECATION")
                isStatusBarContrastEnforced = false
            }
            if (Build.VERSION.SDK_INT >= 30) {
                attributes = attributes.apply {
                    setFitInsetsTypes(0)
                    layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                }
            } else if (Build.VERSION.SDK_INT >= 28) {
                attributes = attributes.apply {
                    layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }
            WindowCompat.getInsetsController(this, decorView).apply {
                isAppearanceLightNavigationBars = false
                isAppearanceLightStatusBars = false
            }
        }
        root.doOnAttach {
            it.doOnDetach {
                animation?.cancel()
                root.endGesture()
            }
        }
        dialog.show()
        ViewCompat.requestApplyInsets(root)
        return dialog
    }

    fun toggleExpanded() {
        if (collapsed == 0 || closing) return
        setResting(!expanded)
    }

    fun refreshOpeningSize() {
        if (collapsed == 0 || root.dragging || closing) return
        val next = openingExtent()
        if (next == collapsed) return
        collapsed = next
        setResting(expanded)
    }

    fun refreshContentHeight() {
        if (landscape || openingSize != null || collapsed == 0 || closing) return
        surface.measure(
            View.MeasureSpec.makeMeasureSpec(root.width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(maximumSafeExtent().coerceAtLeast(1), View.MeasureSpec.AT_MOST),
        )
        measuredOpening = surface.measuredHeight
        surface.requestLayout()
        refreshOpeningSize()
    }

    private fun openingExtent() = (openingSize?.invoke(axisSize()) ?: measuredOpening)
        .coerceIn(1, maximumSafeExtent().coerceAtLeast(1))

    private fun axisSize() = if (landscape) root.width else root.height
    private fun maximumSafeExtent() = axisSize() - if (landscape) 0 else safeTop
    private fun upperExtent() = (expandedSize?.invoke(axisSize()) ?: collapsed)
        .coerceIn(collapsed, maximumSafeExtent().coerceAtLeast(collapsed))

    private fun setResting(open: Boolean) {
        expanded = open
        resting = if (open) upperExtent() else collapsed
        animateTo(resting)
    }

    private fun render(size: Int) {
        extent = size
        if (canDrag) {
            // Keep controls in their open layout during the final travel off-screen.
            val layoutSize = maxOf(size, collapsed)
            val layout = surface.layoutParams as FrameLayout.LayoutParams
            if (landscape && layout.width != layoutSize) {
                layout.width = layoutSize
                surface.layoutParams = layout
            } else if (!landscape && layout.height != layoutSize) {
                layout.height = layoutSize
                surface.layoutParams = layout
            }
            val offset = (layoutSize - size).toFloat()
            if (landscape) surface.translationX = -offset else surface.translationY = offset
        }
        val visible = if (canDrag && collapsed > 0) (size.toFloat() / collapsed).coerceIn(0f, 1f) else 1f
        root.setBackgroundColor(Color.argb((255f * dim * visible).roundToInt(), 0, 0, 0))
    }

    private fun animateTo(target: Int, dismiss: Boolean = false) {
        if (closing) return
        closing = dismiss
        animation?.cancel()
        if (extent == target || !root.pillAnimationsEnabled()) {
            render(target)
            if (dismiss) dialog.dismiss()
            else finishDragInteraction()
            return
        }
        animation = ValueAnimator.ofInt(extent, target).apply {
            duration = transitionMs
            interpolator = DecelerateInterpolator()
            addUpdateListener { render(it.animatedValue as Int) }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: Animator) { cancelled = true }
                override fun onAnimationEnd(animation: Animator) {
                    if (cancelled) return
                    if (dismiss) dialog.dismiss()
                    else finishDragInteraction()
                }
            })
            start()
        }
    }

    private fun finishDragInteraction() {
        if (!dragInteraction) return
        dragInteraction = false
        onDragChanged(false)
    }

    private inner class GestureFrame(context: Context) : FrameLayout(context) {
        private val configuration = ViewConfiguration.get(context)
        private val slop = configuration.scaledTouchSlop
        private val hitBounds = Rect()
        private var scroll: View? = null
        private var eligible = false
        private var pointer = MotionEvent.INVALID_POINTER_ID
        private var startAxis = 0f
        private var startCross = 0f
        private var previousAxis = 0f
        private var dragOrigin = 0f
        private var dragExtent = 0
        private var tracker: VelocityTracker? = null
        var dragging = false
            private set

        override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
            if (!canDrag || collapsed == 0 || closing) return false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    endGesture()
                    if (excludedTargets.any { hit(it, event.x, event.y) }) return false
                    val fromHeader = dragTargets.any { hit(it, event.x, event.y) }
                    scroll = if (fromHeader || landscape) null else {
                        scrollTargets.firstOrNull { hit(it, event.x, event.y) }
                    }
                    eligible = fromHeader || scroll != null
                    if (eligible) {
                        pointer = event.getPointerId(0)
                        startAxis = axis(event, 0)
                        previousAxis = startAxis
                        startCross = cross(event, 0)
                        tracker = VelocityTracker.obtain().also { it.addMovement(event) }
                    }
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!eligible) return false
                    val index = event.findPointerIndex(pointer)
                    if (index < 0) return false
                    tracker?.addMovement(event)
                    val current = axis(event, index)
                    val travel = current - startAxis
                    val step = current - previousAxis
                    val last = previousAxis
                    previousAxis = current
                    if (abs(cross(event, index) - startCross) > slop &&
                        abs(cross(event, index) - startCross) > abs(travel)) {
                        eligible = false
                        return false
                    }
                    if (abs(travel) <= slop) return false
                    val scrolling = scroll
                    val scrollCanConsume = scrolling != null && if (step >= 0) {
                        scrolling.canScrollVertically(1)
                    } else {
                        scrolling.canScrollVertically(-1)
                    }
                    if (scrollCanConsume) return false
                    animation?.cancel()
                    dragExtent = extent
                    dragOrigin = if (scrolling == null) startAxis + slop * if (travel > 0) 1 else -1 else last
                    dragging = true
                    if (!dragInteraction) {
                        dragInteraction = true
                        onDragChanged(true)
                    }
                    dragTo(current)
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_UP -> {
                    if (event.actionMasked != MotionEvent.ACTION_POINTER_UP ||
                        event.getPointerId(event.actionIndex) == pointer) endGesture()
                }
            }
            return false
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (!dragging) return super.onTouchEvent(event)
            tracker?.addMovement(event)
            val index = event.findPointerIndex(pointer)
            when (event.actionMasked) {
                MotionEvent.ACTION_MOVE -> if (index >= 0) dragTo(axis(event, index))
                MotionEvent.ACTION_UP -> {
                    if (index >= 0) dragTo(axis(event, index))
                    tracker?.computeCurrentVelocity(1000, configuration.scaledMaximumFlingVelocity.toFloat())
                    val velocity = tracker?.let { if (landscape) it.getXVelocity(pointer) else -it.getYVelocity(pointer) } ?: 0f
                    endGesture()
                    val fling = configuration.scaledMinimumFlingVelocity * 5
                    val projected = extent + (velocity * .16f).roundToInt()
                    val dismissDistance = minOf((collapsed * .25f).roundToInt(), (88 * resources.displayMetrics.density).roundToInt())
                    when {
                        projected <= collapsed - dismissDistance && (extent < collapsed || velocity < -fling) ->
                            animateTo(0, dismiss = true)
                        velocity > fling -> setResting(true)
                        velocity < -fling -> setResting(false)
                        else -> setResting(projected > (collapsed + upperExtent()) / 2)
                    }
                }
                MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_UP -> {
                    if (event.actionMasked == MotionEvent.ACTION_CANCEL ||
                        event.getPointerId(event.actionIndex) == pointer) {
                        endGesture()
                        animateTo(resting)
                    }
                }
            }
            return true
        }

        override fun requestDisallowInterceptTouchEvent(disallowIntercept: Boolean) {
            // The scroll view can own vertical movement until it reaches the top. Queue
            // rows claim an explicit lock for reorder and swipe gestures.
            if (disallowIntercept && eligible && scroll != null &&
                (scroll as? NowPlayingList)?.rowGestureInProgress != true) return
            super.requestDisallowInterceptTouchEvent(disallowIntercept)
        }

        private fun dragTo(position: Float) = render((dragExtent + position - dragOrigin)
            .roundToInt().coerceIn(0, upperExtent()))
        private fun axis(event: MotionEvent, index: Int) = if (landscape) event.getX(index) else -event.getY(index)
        private fun cross(event: MotionEvent, index: Int) = if (landscape) event.getY(index) else event.getX(index)

        private fun hit(view: View, x: Float, y: Float): Boolean {
            if (!view.isShown || !view.getGlobalVisibleRect(hitBounds)) return false
            getLocationInWindow(location)
            return hitBounds.contains((x + location[0]).toInt(), (y + location[1]).toInt())
        }

        private val location = IntArray(2)

        fun endGesture() {
            tracker?.recycle()
            tracker = null
            eligible = false
            scroll = null
            pointer = MotionEvent.INVALID_POINTER_ID
            dragging = false
        }
    }
}
