package com.takto.app.ui

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import com.takto.app.R
import kotlin.math.roundToInt

internal fun usesWideTrackLayout(width: Int, resources: Resources): Boolean {
    val density = resources.displayMetrics.density
    return width >= (600 * density).roundToInt() || (width >= (450 * density).roundToInt() &&
            resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE)
}

/** Places the pills and album caption within the library's inset-adjusted bounds. */
class PillFooter(context: Context, attrs: AttributeSet) : LinearLayout(context, attrs) {
    val split = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    private val portraitMargin = resources.getDimensionPixelSize(R.dimen.footer_portrait_margin)
    private val pillWidth = resources.getDimensionPixelSize(R.dimen.footer_pill_width)
    private val pillHeight = resources.getDimensionPixelSize(R.dimen.footer_pill_height)
    private val gap = resources.getDimensionPixelSize(R.dimen.footer_pill_gap)
    private val trackGap = resources.getDimensionPixelSize(R.dimen.footer_track_pill_gap)
    private val minimumNavigationWidth = resources.getDimensionPixelSize(R.dimen.footer_navigation_min_width)
    private val preferredCaptionWidth = resources.getDimensionPixelSize(R.dimen.footer_caption_width)
    private var caption: View? = null
    private var trackSelection = false
    private var trackLoaded = false

    init {
        orientation = if (split) HORIZONTAL else VERTICAL
        gravity = if (split) Gravity.CENTER_VERTICAL else Gravity.CENTER_HORIZONTAL
        clipChildren = false
        clipToPadding = false
    }

    fun attachCaption(caption: View) {
        if (!split) return
        (caption.parent as ViewGroup).removeView(caption)
        caption.minimumHeight = pillHeight
        addView(caption, 1, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
            setMargins(gap, 0, gap, 0)
        })
        this.caption = caption
        showTrack(false)
    }

    fun showTrack(loaded: Boolean) {
        trackLoaded = loaded
        updateMiniVisibility(orientation == HORIZONTAL)
    }

    fun setTrackSelection(active: Boolean) {
        if (trackSelection == active) return
        trackSelection = active
        requestLayout()
    }

    private fun updateMiniVisibility(inline: Boolean) {
        getChildAt(0).visibility = if (trackLoaded) VISIBLE else if (inline) INVISIBLE else GONE
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val expanded = trackSelection && usesWideTrackLayout(width, resources)
        val inline = split || expanded
        val arrangement = if (inline) HORIZONTAL else VERTICAL
        if (orientation != arrangement) {
            orientation = arrangement
            gravity = if (inline) Gravity.CENTER_VERTICAL else Gravity.CENTER_HORIZONTAL
            updateMiniVisibility(inline)
        }
        val contentWidth = (width - paddingLeft - paddingRight).coerceAtLeast(0)
        // Keep inline picker and landscape measurements independent of the stacked portrait margins.
        val navigationWidth = if (inline) minOf(pillWidth, landscapePillWidth(contentWidth))
        else (width - 2 * portraitMargin).coerceAtLeast(0)
        val separation = if (expanded) minOf(trackGap, contentWidth - navigationWidth) else 0
        val mini = getChildAt(0)
        val navigation = getChildAt(childCount - 1)
        (mini.layoutParams as LayoutParams).apply {
            this.width = if (expanded) contentWidth - navigationWidth - separation else navigationWidth
            rightMargin = separation
            bottomMargin = if (inline) 0 else gap
        }
        navigation.layoutParams.width = navigationWidth
        // Only the browse state reserves a center column for the album caption.
        (caption?.layoutParams as? LayoutParams)?.apply {
            height = if (expanded) 0 else LayoutParams.WRAP_CONTENT
            weight = if (expanded) 0f else 1f
            val captionGap = if (expanded) 0 else gap
            setMargins(captionGap, 0, captionGap, 0)
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    private fun landscapePillWidth(contentWidth: Int): Int {
        val rowWidth = (contentWidth - 2 * gap).coerceAtLeast(0)
        // Let the caption shrink before the navigation touch targets have to shrink.
        val minimumCaptionWidth = minOf(preferredCaptionWidth, rowWidth / 5)
        val captionWidth = (rowWidth - 2 * minimumNavigationWidth)
            .coerceIn(minimumCaptionWidth, preferredCaptionWidth)
        return (rowWidth - captionWidth) / 2
    }
}