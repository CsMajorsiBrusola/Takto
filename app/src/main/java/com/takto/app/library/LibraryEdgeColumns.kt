package com.takto.app.library

import android.content.Context
import android.graphics.Rect
import android.util.AttributeSet
import android.view.View
import android.widget.LinearLayout
import androidx.core.view.isVisible
import com.takto.app.R
import com.takto.app.ui.TopScrollScrim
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
        clipChildren = false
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

internal class CollapsibleHeader(
    private val header: View,
    private val onOffsetChanged: ((Int) -> Unit)? = null,
) {
    private val headerClip = Rect()
    private var height = 0
    private var clipTopBase = 0
    private var collapseOffset = 0

    fun setHeight(value: Int, clipTop: Int = 0) {
        height = value.coerceAtLeast(0)
        clipTopBase = clipTop.coerceAtLeast(0)
        collapseOffset = collapseOffset.coerceIn(0, height)
        applyPosition()
    }

    fun onScroll(delta: Int, atTop: Boolean) {
        if (atTop) {
            setCollapseOffset(0)
            return
        }
        if (delta != 0) setCollapseOffset(collapseOffset + delta)
    }

    fun reset() {
        collapseOffset = 0
        header.translationY = 0f
        header.clipBounds = null
        onOffsetChanged?.invoke(0)
    }

    private fun setCollapseOffset(value: Int) {
        val offset = value.coerceIn(0, height)
        if (collapseOffset == offset) return
        collapseOffset = offset
        applyPosition()
    }

    private fun applyPosition() {
        header.translationY = -collapseOffset.toFloat()
        if (collapseOffset == 0) {
            header.clipBounds = null
        } else {
            headerClip.set(0, clipTopBase + collapseOffset, header.measuredWidth, clipTopBase + height)
            header.clipBounds = headerClip
        }
        onOffsetChanged?.invoke(collapseOffset)
    }
}

internal class BrowseEdgeColumn(context: Context, attrs: AttributeSet) : EdgeColumn(context, attrs) {
    override val header by lazy { findViewById<View>(R.id.heading) }
    override val body by lazy { findViewById<LibraryCoverGroup>(R.id.cover_group) }
    private val results get() = (body.getChildAt(body.childCount - 1) as? LibraryBrowseList)
    private val message by lazy { findViewById<View>(R.id.message) }
    override val floats get() = !message.isVisible && body.isVisible && results?.isVisible == true
    override val drawHeaderScrim = false
    private val collapsible by lazy { CollapsibleHeader(header) }
    private var observedResults: LibraryBrowseList? = null

    override fun headerMeasured(height: Int) {
        observeResults()
        collapsible.setHeight(height)
    }

    override fun headerNotFloating() {
        observedResults?.onHeaderScroll = null
        observedResults = null
        collapsible.reset()
    }

    override fun clearBodyTop(pixels: Int) {
        results?.setHeaderClearance(pixels)
    }

    private fun observeResults() {
        val current = results
        if (observedResults === current) return
        observedResults?.onHeaderScroll = null
        observedResults = current
        current?.onHeaderScroll = ::onBrowseScroll
    }

    private fun onBrowseScroll(delta: Int, atTop: Boolean) {
        if (!floats) return
        collapsible.onScroll(delta, atTop)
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

