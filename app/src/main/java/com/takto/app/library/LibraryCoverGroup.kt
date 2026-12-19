package com.takto.app.library

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.widget.LinearLayout

/** Keeps the cassette and its caption together within the space reserved for browsing. */
internal class LibraryCoverGroup(context: Context, attrs: AttributeSet) : LinearLayout(context, attrs) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        val flow = getChildAt(0) as CassetteFlow
        if (!flow.landscape && flow.visibility != View.GONE) flow.measurePortraitContent()
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val flow = getChildAt(0) as CassetteFlow
        val alternate = getChildAt(childCount - 1) as? LibraryBrowseList
        if (flow.landscape || alternate?.visibility == View.VISIBLE) {
            super.onLayout(changed, left, top, right, bottom)
            return
        }
        val caption = getChildAt(1)
        val flowHeight = if (flow.visibility == View.GONE) 0 else flow.measuredHeight
        val captionHeight = if (caption.visibility == View.GONE) 0 else caption.measuredHeight
        val groupTop = (height - flowHeight - captionHeight).coerceAtLeast(0) / 2
        if (flow.visibility != View.GONE) flow.layout(0, groupTop, flow.measuredWidth, groupTop + flowHeight)
        if (caption.visibility != View.GONE) {
            val x = (width - caption.measuredWidth) / 2
            val y = groupTop + flowHeight
            caption.layout(x, y, x + caption.measuredWidth, y + captionHeight)
        }
    }
}
