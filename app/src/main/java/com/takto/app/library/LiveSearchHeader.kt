package com.takto.app.library

import android.content.Context
import android.content.res.Configuration
import android.util.AttributeSet
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.takto.app.R
import kotlin.math.roundToInt

/** Reserves the same space on both sides of the centered pill. */
internal class LiveSearchHeader(context: Context, attrs: AttributeSet) : FrameLayout(context, attrs) {
    init {
        if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) {
            val margin = resources.getDimensionPixelSize(R.dimen.footer_pill_gap)
            setPadding(margin, paddingTop, margin, paddingBottom)
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = (MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight).coerceAtLeast(0)
        val height = MeasureSpec.getSize(heightMeasureSpec)
        val cancel = findViewById<View>(R.id.cancel)
        val density = resources.displayMetrics.density
        cancel.measure(
            MeasureSpec.makeMeasureSpec((width / 4).coerceAtLeast(0), MeasureSpec.AT_MOST),
            MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY),
        )

        val gap = (8 * density).roundToInt()
        val pill = findViewById<View>(R.id.search_pill)
        val pillWidth = (width - 2 * (cancel.measuredWidth + gap)).coerceIn(0, (420 * density).roundToInt())
        val centeredWidth = (pillWidth - ((width - pillWidth) and 1)).coerceAtLeast(0)
        pill.layoutParams.width = centeredWidth
        val cancelParams = cancel.layoutParams
        cancelParams.width = cancel.measuredWidth
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        cancelParams.width = LayoutParams.WRAP_CONTENT
    }
}

internal class LiveSearchFilters(context: Context, attrs: AttributeSet) : LinearLayout(context, attrs) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val available = MeasureSpec.getSize(widthMeasureSpec)
        val limit = (resources.displayMetrics.density * 360).roundToInt()
        val width = minOf(available, limit)
        val centeredWidth = width - ((available - width) and 1)
        super.onMeasure(MeasureSpec.makeMeasureSpec(centeredWidth, MeasureSpec.EXACTLY), heightMeasureSpec)
    }
}
