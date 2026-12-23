package com.takto.app.library

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Rect
import android.util.AttributeSet
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.LinearLayout
import androidx.core.view.isVisible
import com.takto.app.nonessentialAnimationsEnabled
import com.takto.app.R
import com.takto.app.ui.TopScrollScrim
import kotlin.math.abs
import kotlin.math.roundToInt

internal abstract class EdgeColumn(context: Context, attrs: AttributeSet) : LinearLayout(context, attrs) {
    private val scrim = TopScrollScrim(context)
    protected abstract val header: View
    protected abstract val body: View
    protected abstract val floats: Boolean
    protected open fun setBodyTopInset(pixels: Int) {}
    protected abstract fun clearBodyTop(pixels: Int)
    protected open fun headerMeasured(height: Int) {}
    protected open fun headerClearance(height: Int) = paddingTop + height
    protected open fun headerNotFloating() {}
    protected open val drawHeaderScrim = true

    override fun onFinishInflate() {
        super.onFinishInflate()
        clipToPadding = false
        header.translationZ = 2f
        scrim.translationZ = 1f
        if (drawHeaderScrim) addView(scrim, LayoutParams(LayoutParams.MATCH_PARENT, 0))
    }

    fun setScrimColor(color: Int) = scrim.setColor(color)

    fun setTopEdge(top: Int, color: Int) {
        if (paddingTop != top) setPadding(paddingLeft, top, paddingRight, paddingBottom)
        scrim.setColor(color)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        if (!floats) {
            headerNotFloating()
            clearBodyTop(0)
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            return
        }
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val height = MeasureSpec.getSize(heightMeasureSpec)
        val contentWidth = exact((width - paddingLeft - paddingRight).coerceAtLeast(0))
        header.measure(contentWidth, MeasureSpec.makeMeasureSpec(height, MeasureSpec.AT_MOST))
        headerMeasured(header.measuredHeight)
        val clearance = headerClearance(header.measuredHeight)
        setBodyTopInset(paddingTop)
        clearBodyTop(clearance)
        body.measure(contentWidth, exact((height - paddingBottom).coerceAtLeast(0)))
        if (drawHeaderScrim) {
            val fade = (20 * resources.displayMetrics.density).roundToInt()
            scrim.measure(exact(width), exact(clearance + fade))
        }
        setMeasuredDimension(width, height)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        if (!floats) {
            super.onLayout(changed, left, top, right, bottom)
            return
        }
        header.layout(paddingLeft, paddingTop, width - paddingRight, paddingTop + header.measuredHeight)
        body.layout(paddingLeft, 0, width - paddingRight, body.measuredHeight)
        if (drawHeaderScrim) scrim.layout(0, 0, width, scrim.measuredHeight)
    }

    private fun exact(value: Int) = MeasureSpec.makeMeasureSpec(value, MeasureSpec.EXACTLY)
}

internal class BrowseEdgeColumn(context: Context, attrs: AttributeSet) : EdgeColumn(context, attrs) {
    override val header by lazy { findViewById<View>(R.id.heading) }
    override val body by lazy { findViewById<LibraryCoverGroup>(R.id.cover_group) }
    private val results get() = (body.getChildAt(body.childCount - 1) as? LibraryBrowseList)
    private val message by lazy { findViewById<View>(R.id.message) }
    override val floats get() = !message.isVisible && body.isVisible && results?.isVisible == true
    override val drawHeaderScrim = false
    private val scrollThreshold = (12 * resources.displayMetrics.density).roundToInt().coerceAtLeast(1)
    private val headerClip = Rect()
    private var observedResults: LibraryBrowseList? = null
    private var headerHeight = 0
    private var collapseFraction = 0f
    private var targetCollapseFraction = 0f
    private var headerAnimator: ValueAnimator? = null
    private var scrollDirection = 0
    private var scrollDistance = 0

    override fun headerMeasured(height: Int) {
        observeResults()
        headerHeight = height
        applyHeaderPosition()
    }

    override fun headerClearance(height: Int) =
        paddingTop + (height * (1f - collapseFraction)).roundToInt()

    override fun headerNotFloating() {
        observedResults?.onHeaderScroll = null
        observedResults = null
        resetHeader()
    }

    override fun clearBodyTop(pixels: Int) {
        results?.setHeaderClearance(pixels)
    }

    override fun onDetachedFromWindow() {
        headerAnimator?.cancel()
        headerAnimator = null
        super.onDetachedFromWindow()
    }

    private fun observeResults() {
        val current = results
        if (observedResults === current) return
        observedResults?.onHeaderScroll = null
        observedResults = current
        current?.onHeaderScroll = ::onBrowseScroll
        scrollDirection = 0
        scrollDistance = 0
    }

    private fun onBrowseScroll(delta: Int, atTop: Boolean) {
        if (!floats) return
        if (atTop) {
            scrollDirection = 0
            scrollDistance = 0
            animateHeaderTo(0f)
            return
        }
        if (delta == 0) return
        val direction = delta.compareTo(0)
        if (direction != scrollDirection) {
            scrollDirection = direction
            scrollDistance = 0
        }
        scrollDistance = (scrollDistance + abs(delta)).coerceAtMost(scrollThreshold)
        if (scrollDistance < scrollThreshold) return
        scrollDistance = 0
        animateHeaderTo(if (direction > 0) 1f else 0f)
    }

    private fun animateHeaderTo(target: Float) {
        if (targetCollapseFraction == target &&
            (headerAnimator?.isRunning == true || collapseFraction == target)
        ) return
        targetCollapseFraction = target
        headerAnimator?.cancel()
        headerAnimator = null
        val distance = abs(target - collapseFraction)
        if (distance == 0f) return
        if (!context.nonessentialAnimationsEnabled() || headerHeight == 0 || !isLaidOut) {
            setCollapseFraction(target)
            return
        }
        headerAnimator = ValueAnimator.ofFloat(collapseFraction, target).apply {
            duration = (280 * distance).toLong().coerceAtLeast(1L)
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener { setCollapseFraction(it.animatedValue as Float) }
            start()
        }
    }

    private fun setCollapseFraction(value: Float) {
        collapseFraction = value
        applyHeaderPosition()
        clearBodyTop(headerClearance(headerHeight))
    }

    private fun applyHeaderPosition() {
        val offset = (headerHeight * collapseFraction).roundToInt()
        header.translationY = -offset.toFloat()
        if (offset == 0) {
            header.clipBounds = null
        } else {
            headerClip.set(0, offset, header.measuredWidth, headerHeight)
            header.clipBounds = headerClip
        }
    }

    private fun resetHeader() {
        headerAnimator?.cancel()
        headerAnimator = null
        collapseFraction = 0f
        targetCollapseFraction = 0f
        scrollDirection = 0
        scrollDistance = 0
        header.translationY = 0f
        header.clipBounds = null
    }
}

internal class TrackEdgeColumn(context: Context, attrs: AttributeSet) : EdgeColumn(context, attrs) {
    override val header by lazy { findViewById<View>(R.id.track_header) }
    override val body by lazy { findViewById<TrackSelectionLayout>(R.id.track_selection) }
    override val floats get() = true

    override val drawHeaderScrim = false

    override fun setBodyTopInset(pixels: Int) {
        body.topInset = pixels
    }

    override fun clearBodyTop(pixels: Int) {
        body.headerClearance = pixels
    }
}

