package com.takto.app.library

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.provider.Settings
import android.util.AttributeSet
import android.view.KeyEvent
import android.view.View
import android.widget.AbsListView
import android.widget.ListView
import com.takto.app.R
import com.takto.app.databinding.AlbumTrackBinding
import kotlin.math.abs
import kotlin.math.roundToInt

internal class TrackRail(context: Context, attrs: AttributeSet) : ListView(context, attrs) {
    private val rowHeight = resources.getDimensionPixelSize(R.dimen.library_track_row_height)
    private val snap = Runnable { centerNearestTrack() }
    private var scrollState = OnScrollListener.SCROLL_STATE_IDLE
    private var keyboardPress = false
    private var focusAxis: Float? = null
    private var portraitTarget: Int? = null
    var focusedPosition: Int = 0
        private set

    init {
        divider = null
        dividerHeight = 0
        cacheColorHint = Color.TRANSPARENT
        selector = ColorDrawable(Color.TRANSPARENT)
        clipToPadding = false
        isVerticalScrollBarEnabled = false
        setOnScrollListener(object : OnScrollListener {
            override fun onScroll(
                view: AbsListView, firstVisibleItem: Int, visibleItemCount: Int, totalItemCount: Int,
            ) {
                updateRows()
            }

            override fun onScrollStateChanged(view: AbsListView, state: Int) {
                scrollState = state
                removeCallbacks(snap)
                if (state == OnScrollListener.SCROLL_STATE_TOUCH_SCROLL) portraitTarget = null
                if (state == OnScrollListener.SCROLL_STATE_IDLE) post(snap)
            }
        })
    }

    fun restoreFocus(position: Int) {
        moveFocus(position, animate = false)
    }

    private fun moveFocus(position: Int, animate: Boolean) {
        removeCallbacks(snap)
        focusedPosition = position.coerceIn(0, (count - 1).coerceAtLeast(0))
        portraitTarget = focusedPosition.takeIf { focusAxis == null }
        if (count == 0) return
        val viewport = measuredHeight
        val top = if (focusAxis == null) {
            focusedPosition * rowHeight - portraitOffset(focusedPosition, viewport)
        } else 0
        if (focusAxis == null) updateRows()
        if (animate && isShown && animationsEnabled()) {
            smoothScrollToPositionFromTop(focusedPosition, top, 170)
        } else {
            setSelectionFromTop(focusedPosition, top)
            updateRows()
        }
    }

    fun setFocusAxis(center: Float?) {
        if (focusAxis == center) return
        focusAxis = center
        portraitTarget = focusedPosition.takeIf { center == null }
        requestLayout()
    }

    private fun centerFor(height: Int): Float = focusAxis?.coerceIn(0f, height.toFloat()) ?: height / 2f

    private fun scrollLimit(viewport: Int) = (count * rowHeight - viewport).coerceAtLeast(0)

    private fun portraitOffset(position: Int, viewport: Int): Int =
        (position * rowHeight + (rowHeight - viewport) / 2).coerceIn(0, scrollLimit(viewport))

    private fun currentOffset() = firstVisiblePosition * rowHeight - (getChildAt(0)?.top ?: 0)

    private fun portraitCenter(): Float {
        val limit = scrollLimit(height)
        if (limit == 0) return rowHeight / 2f
        val offset = currentOffset().coerceIn(0, limit)
        val ideal = height / 2f
        val edge = rowHeight / 2f
        // Let focus reach the actual first and last row without inserting blank rows.
        val ramp = (ideal - edge).coerceIn(0f, limit / 2f)
        if (ramp == 0f) return ideal
        val towardStart = (1 - offset / ramp).coerceAtLeast(0f)
        val towardEnd = (1 - (limit - offset) / ramp).coerceAtLeast(0f)
        return ideal + (towardEnd - towardStart) * (ideal - edge)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val available = MeasureSpec.getSize(heightMeasureSpec)
        val center = centerFor(available)
        val portrait = focusAxis == null
        val top = if (portrait) 0 else (center - rowHeight / 2f).roundToInt().coerceAtLeast(0)
        val bottom = if (portrait) 0 else (available - center - rowHeight / 2f).roundToInt().coerceAtLeast(0)
        val changed = paddingTop != top || paddingBottom != bottom
        val position = focusedPosition
        val previousHeight = measuredHeight
        if (changed) setPadding(paddingLeft, top, paddingRight, bottom)
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        // ListView recalculates its internal padding during measurement. Position the
        // requested row using the new center rather than the previous viewport's inset.
        if (changed || portrait && previousHeight != measuredHeight) restoreFocus(position)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        updateRows()
    }

    private fun updateRows() {
        if (childCount == 0 || height == 0) return
        val center = if (focusAxis == null) portraitCenter() else centerFor(height)
        val closest = portraitTarget?.coerceIn(0, (count - 1).coerceAtLeast(0))?.minus(firstVisiblePosition)
            ?: (0 until childCount).minBy { index ->
                val child = getChildAt(index)
                abs((child.top + child.bottom) / 2f - center)
            }
        focusedPosition = firstVisiblePosition + closest
        for (index in 0 until childCount) {
            val child = getChildAt(index)
            val distance = if (portraitTarget != null) abs(index - closest).toFloat()
                else abs((child.top + child.bottom) / 2f - center) / rowHeight
            val focused = index == closest
            child.alpha = if (focused) 1f else (0.92f - distance * .12f).coerceIn(.54f, .92f)
            val row = child.tag as? AlbumTrackBinding ?: continue
            val typeface = if (focused) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            if (row.title.typeface != typeface) row.title.typeface = typeface
        }
    }

    private fun centerNearestTrack() {
        if (scrollState != OnScrollListener.SCROLL_STATE_IDLE) return
        if (focusAxis == null) {
            val distance = portraitOffset(focusedPosition, height) - currentOffset()
            portraitTarget = focusedPosition
            if (distance != 0) {
                if (animationsEnabled()) smoothScrollBy(distance, 170)
                else restoreFocus(focusedPosition)
            }
            return
        }
        val child = getChildAt(focusedPosition - firstVisiblePosition) ?: return
        val distance = ((child.top + child.bottom) / 2f - centerFor(height)).toInt()
        if (distance != 0) {
            if (animationsEnabled()) smoothScrollBy(distance, 170)
            else restoreFocus(focusedPosition)
        }
    }

    override fun performItemClick(view: View?, position: Int, id: Long): Boolean {
        val handled = super.performItemClick(view, position, id)
        if (handled) moveFocus(position, animate = true)
        return handled
    }

    private fun animationsEnabled() = if (Build.VERSION.SDK_INT >= 26) {
        ValueAnimator.areAnimatorsEnabled()
    } else {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (count == 0) return super.onKeyDown(keyCode, event)
        return when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> {
                moveFocus(focusedPosition - 1, animate = focusAxis == null)
                true
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> {
                moveFocus(focusedPosition + 1, animate = focusAxis == null)
                true
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                keyboardPress = true
                true
            }
            else -> super.onKeyDown(keyCode, event)
        }
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (keyboardPress && (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)) {
            keyboardPress = false
            if (!event.isCanceled && count > 0) {
                val child = getChildAt(focusedPosition - firstVisiblePosition)
                if (child != null) performItemClick(child, focusedPosition, adapter.getItemId(focusedPosition))
            }
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(snap)
        super.onDetachedFromWindow()
    }
}
