package com.takto.app.library

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.widget.LinearLayout
import androidx.core.view.isGone

/** Keeps the cassette and its caption together within the space reserved for browsing. */
internal class LibraryCoverGroup(context: Context, attrs: AttributeSet) : LinearLayout(context, attrs) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        val flow = (getChildAt(0) as? CassetteFlow) ?: return
        if (flow.isGone) return
        if (!flow.landscape) {
            flow.measurePortraitContent()
        }
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val flow = getChildAt(0) as? CassetteFlow
        val alternate = getChildAt(childCount - 1) as? LibraryBrowseList
        if (flow == null || flow.landscape || alternate?.visibility == VISIBLE) {
            super.onLayout(changed, left, top, right, bottom)
            clipChildren = false
            clipToPadding = false
            flow?.clipToOutline = false
            return
        }

        val caption = getChildAt(1) ?: return
        val flowHeight = if (flow.isGone) 0 else flow.measuredHeight
        val captionHeight = if (caption.isGone) 0 else caption.measuredHeight
        val groupTop = (height - flowHeight - captionHeight).coerceAtLeast(0) / 2
        if (flow.visibility != GONE) flow.layout(0, groupTop, flow.measuredWidth, groupTop + flowHeight)
        if (caption.visibility != GONE) {
            val x = (width - caption.measuredWidth) / 2
            val y = groupTop + flowHeight
            caption.layout(x, y, x + caption.measuredWidth, y + captionHeight)
        }
    }
    private val slop = android.view.ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var tracking = false
    private var dragging = false

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        val flow = getChildAt(0) as CassetteFlow
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            downX = event.x
            downY = event.y
            dragging = false
            tracking = !flow.landscape && flow.isShown && event.y >= flow.bottom
        } else if (event.actionMasked == MotionEvent.ACTION_MOVE) {
            startDrag(event, flow)
        }
        return dragging
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!tracking) return super.onTouchEvent(event)
        val flow = getChildAt(0) as CassetteFlow
        if (event.actionMasked == MotionEvent.ACTION_MOVE) startDrag(event, flow)
        if (dragging && event.actionMasked != MotionEvent.ACTION_DOWN) forward(event, flow)
        return true
    }

    private fun startDrag(event: MotionEvent, flow: CassetteFlow) {
        if (!tracking || dragging) return
        val dx = kotlin.math.abs(event.x - downX)
        if (dx <= slop || dx <= kotlin.math.abs(event.y - downY)) return
        dragging = true
        parent?.requestDisallowInterceptTouchEvent(true)
        val down = MotionEvent.obtain(event.downTime, event.downTime,
            MotionEvent.ACTION_DOWN, downX, downY, 0)
        forward(down, flow)
        down.recycle()
    }

    private fun forward(event: MotionEvent, flow: CassetteFlow) {
        val copy = MotionEvent.obtain(event)
        copy.offsetLocation(-flow.left.toFloat(), -flow.top.toFloat())
        flow.onTouchEvent(copy)
        copy.recycle()
    }
}