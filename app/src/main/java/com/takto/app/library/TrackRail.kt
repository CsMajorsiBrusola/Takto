package com.takto.app.library

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color.TRANSPARENT
import android.graphics.Paint
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ViewConfiguration
import androidx.core.content.ContextCompat
import android.view.View
import android.widget.AbsListView
import android.widget.ListView
import android.widget.FrameLayout
import com.takto.app.R
import com.takto.app.nonessentialAnimationsEnabled
import com.takto.app.databinding.AlbumTrackBinding
import com.takto.app.ui.BottomScrollFade
import kotlin.math.abs
import kotlin.math.roundToInt
import androidx.core.graphics.drawable.toDrawable
import androidx.core.view.isEmpty
import androidx.core.graphics.withClip

internal class TrackRail(context: Context, attrs: AttributeSet) : ListView(context, attrs) {
    private val edgeFade = BottomScrollFade(this)
    private val rowHeight = resources.getDimensionPixelSize(R.dimen.library_track_row_height)
    private val snap = Runnable { centerNearestTrack() }
    val artworkHeader = FrameLayout(context).apply { layoutParams = LayoutParams(-1, 0) }
    var onHeroScroll: (Int) -> Unit = {}
    var footerClearance = 0
        private set
    var headerClearance = 0
    private var heroSizeChanged = false
    private var scrollState = OnScrollListener.SCROLL_STATE_IDLE
    private var keyboardPress = false
    private var focusAxis: Float? = null
    private var portraitTarget: Int? = null
    var focusedPosition: Int = 0
        private set

    init {
        addHeaderView(artworkHeader, null, false)
        divider = null
        dividerHeight = 0
        cacheColorHint = TRANSPARENT
        selector = TRANSPARENT.toDrawable()
        clipToPadding = false
        isVerticalScrollBarEnabled = false
        setOnScrollListener(object : OnScrollListener {
            override fun onScroll(
                view: AbsListView, firstVisibleItem: Int, visibleItemCount: Int, totalItemCount: Int,
            ) {
                updateRows()
                publishHeroOffset()
            }

            override fun onScrollStateChanged(view: AbsListView, state: Int) {
                scrollState = state
                removeCallbacks(snap)
                if (state == OnScrollListener.SCROLL_STATE_TOUCH_SCROLL) portraitTarget = null
                if (state == OnScrollListener.SCROLL_STATE_IDLE && !hasHero) post(snap)
            }
        })
    }

    private val hasHero get() = artworkHeader.layoutParams.height > 0
    private val rowCount get() = (count - headerViewsCount).coerceAtLeast(0)
    val atHeaderStart: Boolean
        get() = if (!hasHero) currentOffset() <= 0
        else firstVisiblePosition == 0 && (getChildAt(0)?.top ?: headerClearance) >= headerClearance

    fun trackPosition(adapterPosition: Int) = adapterPosition - headerViewsCount

    fun adapterPosition(trackPosition: Int) = trackPosition + headerViewsCount

    fun performTrackClick(view: View?, trackPosition: Int, id: Long) =
        performItemClick(view, adapterPosition(trackPosition), id)

    fun setHeroHeight(height: Int) {
        if (artworkHeader.layoutParams.height == height) return
        artworkHeader.layoutParams.height = height
        artworkHeader.requestLayout()
        heroSizeChanged = true
    }

    fun setBottomClearance(pixels: Int) {
        if (footerClearance == pixels) return
        footerClearance = pixels
        edgeFade.setClearance(pixels)
        requestLayout()
    }

    override fun dispatchDraw(canvas: Canvas) {
        edgeFade.draw(canvas) {
            drawSwipeAction(canvas)
            super.dispatchDraw(canvas)
        }
    }

    /** Swiping right queues the track; swiping left likes or unlikes it. */
    var onSwipeQueue: (Int) -> Unit = {}
    var onSwipeLike: (Int) -> Unit = {}
    var isTrackLiked: (Int) -> Boolean = { false }
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val density = resources.displayMetrics.density
    private val swipePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private fun icon(id: Int) = checkNotNull(ContextCompat.getDrawable(context, id)).mutate().apply {
        setTint(ContextCompat.getColor(context, R.color.takto_portrait_primary))
    }
    private val queueIcon = icon(R.drawable.song_action_queue)
    private val likeIcon = icon(R.drawable.now_like_outline)
    private val likedIcon = icon(R.drawable.song_action_liked)
    private var swipeRow: View? = null
    private var swipePosition = INVALID_POSITION
    private var swiping = false
    private var armed = false
    private var downX = 0f
    private var downY = 0f

    private fun threshold(row: View) = maxOf(72 * density, row.width * .3f)

    private fun drawSwipeAction(canvas: Canvas) {
        val row = swipeRow ?: return
        val distance = row.translationX
        if (distance == 0f) return
        val right = distance > 0
        val ready = abs(distance) >= threshold(row)
        val start = if (right) row.left.toFloat() else row.right + distance
        val end = if (right) row.left + distance else row.right.toFloat()
        val color = if (distance > 0) 0xFF4E7D5B.toInt()   // right: queue (green)
            else 0xFF9A4652.toInt()                        // left: like (rose)
        swipePaint.color = color
        swipePaint.alpha = if (ready) 220 else 110
        if (row.background == null) {
            canvas.drawRect(start, row.top.toFloat(), end, row.bottom.toFloat(), swipePaint)
        } else {
            // Fill everything in the row's slot except the rounded shape of the moved row.
            val radius = 10 * density
            val top = row.top.toFloat()
            val bottom = row.bottom.toFloat()
            val path = android.graphics.Path().apply {
                fillType = android.graphics.Path.FillType.EVEN_ODD
                addRect(row.left.toFloat(), top, row.right.toFloat(), bottom, android.graphics.Path.Direction.CW)
                addRoundRect(row.left + distance, top, row.right + distance, bottom,
                    radius, radius, android.graphics.Path.Direction.CW)
            }
            canvas.withClip(row.left.toFloat(), top, row.right.toFloat(), bottom) {
                drawPath(path, swipePaint)
            }
        }
        val drawable = when {
            right -> queueIcon
            isTrackLiked(trackPosition(swipePosition)) -> likedIcon
            else -> likeIcon
        }
        val size = (24 * density).roundToInt()
        val x = if (right) row.left + (20 * density).roundToInt() else row.right - (20 * density).roundToInt() - size
        val y = (row.top + row.bottom - size) / 2
        canvas.withClip(start, row.top.toFloat(), end, row.bottom.toFloat()) {
            drawable.setBounds(x, y, x + size, y + size)
            drawable.draw(this)
        }
    }

    private fun beginSwipe(event: MotionEvent) {
        settleSwipe(animate = false)
        downX = event.x
        downY = event.y
        if (scrollState == OnScrollListener.SCROLL_STATE_FLING) return
        val position = pointToPosition(event.x.toInt(), event.y.toInt())
        if (position < headerViewsCount) return
        swipePosition = position
        swipeRow = getChildAt(position - firstVisiblePosition)
    }

    private fun startSwipe(event: MotionEvent): Boolean {
        if (swipeRow == null) return false
        val dx = abs(event.x - downX)
        if (dx <= slop || dx <= 1.5f * abs(event.y - downY)) return false
        swiping = true
        parent?.requestDisallowInterceptTouchEvent(true)
        // Cancel the pending row press so a swipe never also plays the track.
        val cancel = MotionEvent.obtain(event).apply { action = MotionEvent.ACTION_CANCEL }
        super.onTouchEvent(cancel)
        cancel.recycle()
        return true
    }

    private fun moveSwipe(event: MotionEvent) {
        val row = swipeRow ?: return
        row.translationX = (event.x - downX).coerceIn(-row.width.toFloat(), row.width.toFloat())
        val ready = abs(row.translationX) >= threshold(row)
        if (ready && !armed) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        armed = ready
        invalidate()
    }

    private fun finishSwipe(commit: Boolean) {
        val row = swipeRow
        if (commit && armed && row != null && row.parent === this && getPositionForView(row) == swipePosition) {
            val position = trackPosition(swipePosition)
            if (row.translationX > 0) onSwipeQueue(position) else onSwipeLike(position)
        }
        swiping = false
        settleSwipe(animate = animationsEnabled())
    }

    private fun settleSwipe(animate: Boolean) {
        val row = swipeRow ?: return
        armed = false
        swiping = false
        row.animate().setUpdateListener(null).cancel()
        if (animate && row.translationX != 0f) {
            row.animate().translationX(0f).setDuration(140).setUpdateListener { invalidate() }
                .withEndAction { invalidate() }.start()
        } else {
            row.translationX = 0f
            swipeRow = null
            invalidate()
        }
    }

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) beginSwipe(event)
        else if (event.actionMasked == MotionEvent.ACTION_MOVE && startSwipe(event)) return true
        return super.onInterceptTouchEvent(event)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> beginSwipe(event)
            MotionEvent.ACTION_MOVE -> if (swiping || startSwipe(event)) {
                moveSwipe(event)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> if (swiping) {
                finishSwipe(commit = event.actionMasked == MotionEvent.ACTION_UP)
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    fun publishHeroOffset() {
        val childTop = getChildAt(0)?.top ?: 0
        val offset = when {
            !hasHero -> 0
            firstVisiblePosition == 0 -> (headerClearance - childTop).coerceAtLeast(0)
            else -> artworkHeader.layoutParams.height
        }
        onHeroScroll(offset)
    }

    fun restoreFocus(position: Int) {
        moveFocus(position, animate = false)
    }

    private fun moveFocus(position: Int, animate: Boolean) {
        removeCallbacks(snap)
        focusedPosition = position.coerceIn(0, (rowCount - 1).coerceAtLeast(0))
        portraitTarget = focusedPosition.takeIf { focusAxis == null }
        if (rowCount == 0) return
        if (hasHero) {
            val target = if (focusedPosition == 0) 0 else adapterPosition(focusedPosition)
            if (animate && isShown && animationsEnabled()) smoothScrollToPositionFromTop(target, 0, 170)
            else setSelectionFromTop(target, 0)
            updateRows()
            return
        }
        val viewport = focusViewport(measuredHeight)
        val top = if (focusAxis == null) {
            focusedPosition * rowHeight - portraitOffset(focusedPosition, viewport)
        } else 0
        if (focusAxis == null) updateRows()
        if (animate && isShown && animationsEnabled()) {
            smoothScrollToPositionFromTop(adapterPosition(focusedPosition), top, 170)
        } else {
            setSelectionFromTop(adapterPosition(focusedPosition), top)
            updateRows()
        }
    }

    fun setFocusAxis(center: Float?) {
        if (focusAxis == center) return
        focusAxis = center
        portraitTarget = focusedPosition.takeIf { center == null }
        requestLayout()
    }

    private fun centerFor(height: Int): Float =
        focusAxis?.coerceIn(0f, height.toFloat()) ?: (height / 2f)

    private fun focusViewport(height: Int) = (height - headerClearance - paddingBottom).coerceAtLeast(0)

    private fun scrollLimit(viewport: Int) = (rowCount * rowHeight - viewport).coerceAtLeast(0)

    private fun portraitOffset(position: Int, viewport: Int): Int =
        (position * rowHeight + (rowHeight - viewport) / 2).coerceIn(0, scrollLimit(viewport))

    private fun currentOffset() =
        trackPosition(firstVisiblePosition).coerceAtLeast(0) * rowHeight - ((getChildAt(0)?.top ?: headerClearance) - headerClearance)

    private fun portraitCenter(): Float {
        val viewport = focusViewport(height)
        val limit = scrollLimit(viewport)
        if (limit == 0) return rowHeight / 2f
        val offset = currentOffset().coerceIn(0, limit)
        val ideal = viewport / 2f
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
        val top = if (portrait) headerClearance else (center - rowHeight / 2f).roundToInt().coerceAtLeast(0)
        val clearance = footerClearance + (12 * resources.displayMetrics.density).roundToInt()
        val bottom = if (portrait) clearance
            else maxOf(clearance, (available - center - rowHeight / 2f).roundToInt().coerceAtLeast(0))
        val topChanged = paddingTop != top
        val position = focusedPosition
        val previousHeight = measuredHeight
        if (topChanged || paddingBottom != bottom) setPadding(paddingLeft, top, paddingRight, bottom)
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        // ListView recalculates its internal padding during measurement. Position the
        // requested row using the new center rather than the previous viewport's inset.
        if (heroSizeChanged || topChanged || (!hasHero && portrait && previousHeight != measuredHeight)) {
            heroSizeChanged = false
            restoreFocus(position)
        }
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        updateRows()
        publishHeroOffset()
    }

    private fun updateRows() {
        if (isEmpty() || height == 0) return
        val center = if (focusAxis == null && !hasHero) portraitCenter() else centerFor(height)
        val focusCenter = if (!hasHero && focusAxis == null) center + headerClearance else center
        val closest = portraitTarget?.coerceIn(0, (rowCount - 1).coerceAtLeast(0))?.let { adapterPosition(it) - firstVisiblePosition }
            ?: (0 until childCount).filter { getChildAt(it).tag is AlbumTrackBinding }.minByOrNull { index ->
                val child = getChildAt(index)
                abs((child.top + child.bottom) / 2f - focusCenter)
            } ?: return
        focusedPosition = trackPosition(firstVisiblePosition + closest).coerceAtLeast(0)
        for (index in 0 until childCount) {
            val child = getChildAt(index)
            val focused = index == closest
            val row = child.tag as? AlbumTrackBinding ?: continue
            val typeface = if (focused && !isInTouchMode) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            if (row.title.typeface != typeface) row.title.typeface = typeface
            row.title.suspendScroll(scrollState != OnScrollListener.SCROLL_STATE_IDLE)
            row.artist.suspendScroll(scrollState != OnScrollListener.SCROLL_STATE_IDLE)
        }
    }

    private fun centerNearestTrack() {
        if (hasHero || scrollState != OnScrollListener.SCROLL_STATE_IDLE) return
        if (focusAxis == null) {
            val distance = portraitOffset(focusedPosition, focusViewport(height)) - currentOffset()
            portraitTarget = focusedPosition
            if (distance != 0) {
                if (animationsEnabled()) smoothScrollBy(distance, 170)
                else restoreFocus(focusedPosition)
            }
            return
        }
        val child = getChildAt(adapterPosition(focusedPosition) - firstVisiblePosition) ?: return
        val distance = ((child.top + child.bottom) / 2f - centerFor(height)).toInt()
        if (distance != 0) {
            if (animationsEnabled()) smoothScrollBy(distance, 170)
            else restoreFocus(focusedPosition)
        }
    }

    override fun performItemClick(view: View?, position: Int, id: Long): Boolean {
        val handled = super.performItemClick(view, position, id)
        if (handled && position >= headerViewsCount) {
            if (hasHero) focusedPosition = trackPosition(position)
            else moveFocus(trackPosition(position), animate = true)
        }
        return handled
    }

    private fun animationsEnabled() = context.nonessentialAnimationsEnabled()

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (rowCount == 0) return super.onKeyDown(keyCode, event)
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
            if (!event.isCanceled && rowCount > 0) {
                val child = getChildAt(adapterPosition(focusedPosition) - firstVisiblePosition)
                if (child != null) performItemClick(child, adapterPosition(focusedPosition), adapter.getItemId(adapterPosition(focusedPosition)))
            }
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(snap)
        settleSwipe(animate = false)
        super.onDetachedFromWindow()
    }
}
