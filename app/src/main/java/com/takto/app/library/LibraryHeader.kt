package com.takto.app.library

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.Configuration
import android.graphics.drawable.LayerDrawable
import android.util.AttributeSet
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.widget.AppCompatImageButton
import com.takto.app.R
import com.takto.app.ui.NavigationPill
import com.takto.app.ui.pillAnimationsEnabled
import kotlin.math.ceil

internal class LibraryHeader(context: Context, attrs: AttributeSet) : FrameLayout(context, attrs) {
    private val landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    private val gutter = resources.getDimensionPixelSize(R.dimen.footer_pill_gap)
    private lateinit var title: LinearLayout
    private lateinit var categories: View
    private lateinit var controls: View

    override fun onFinishInflate() {
        super.onFinishInflate()
        if (!landscape) return
        val group = findViewById<LinearLayout>(R.id.heading_group)
        title = group.findViewById(R.id.heading_context)
        categories = group.findViewById(R.id.category_controls)
        controls = findViewById(R.id.heading_controls)
        group.removeAllViews()
        group.visibility = GONE
        title.layoutParams.width = LayoutParams.WRAP_CONTENT
        addView(title, 0)
        addView(categories, 1)
        setPadding(gutter, paddingTop, gutter, paddingBottom)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        if (!landscape) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            return
        }
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val innerWidth = (width - paddingLeft - paddingRight).coerceAtLeast(0)
        val freeHeight = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        controls.measure(MeasureSpec.makeMeasureSpec(innerWidth / 2, MeasureSpec.AT_MOST), freeHeight)
        // Reserve equal space on both sides, regardless of the width of the heading text.
        val back = findViewById<View>(R.id.singer_back)
        val extra = if (back.visibility == VISIBLE) back.layoutParams.width else 0
        val side = controls.measuredWidth + minOf(extra, ((innerWidth - 3 * controls.measuredWidth) / 2).coerceAtLeast(0))
        val centerWidth = (innerWidth - 2 * side).coerceAtLeast(0)
        val pillHeight = MeasureSpec.makeMeasureSpec(categories.layoutParams.height, MeasureSpec.EXACTLY)
        categories.measure(MeasureSpec.makeMeasureSpec(centerWidth, MeasureSpec.AT_MOST), pillHeight)
        // Matching parity puts the pill center on the same half-pixel axis as the row.
        val pillWidth = categories.measuredWidth + ((innerWidth - categories.measuredWidth) and 1)
        categories.measure(MeasureSpec.makeMeasureSpec(pillWidth, MeasureSpec.EXACTLY), pillHeight)
        title.measure(MeasureSpec.makeMeasureSpec((innerWidth - pillWidth) / 2, MeasureSpec.AT_MOST), freeHeight)

        val naturalHeight = maxOf(title.measuredHeight, categories.measuredHeight, controls.measuredHeight)
        val height = naturalHeight + ((naturalHeight - categories.measuredHeight) and 1)
        title.measure(MeasureSpec.makeMeasureSpec(title.measuredWidth, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY))
        setMeasuredDimension(width, resolveSize(height + paddingTop + paddingBottom, heightMeasureSpec))
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        if (!landscape) {
            super.onLayout(changed, left, top, right, bottom)
            return
        }
        place(title, paddingLeft)
        place(categories, (width - categories.measuredWidth) / 2)
        place(controls, width - paddingRight - controls.measuredWidth)
    }

    private fun place(view: View, left: Int) {
        val top = paddingTop + (height - paddingTop - paddingBottom - view.measuredHeight) / 2
        view.layout(left, top, left + view.measuredWidth, top + view.measuredHeight)
    }
}

/** Keep four equal segments, scrolling only when the labels cannot fit at the current font scale. */
internal class CategoryControls(context: Context, attrs: AttributeSet) : LinearLayout(context, attrs) {
    private val pill by lazy { findViewById<NavigationPill>(R.id.category_pill) }
    private val toggle by lazy { findViewById<View>(R.id.sort_toggle) }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val button = toggle.layoutParams as LayoutParams
        val reserved = button.width + button.marginStart
        val inset = pill.paddingLeft + pill.paddingRight
        val longest = (0 until pill.childCount).maxOf { index ->
            val label = pill.getChildAt(index) as TextView
            ceil(label.paint.measureText(label.text.toString())).toInt()
        }
        val minimum = maxOf(button.width, longest + inset / 2)
        val preferred = maxOf(minimum, longest + inset + button.marginStart)
        val width = resolveSize(reserved + inset + preferred * pill.childCount, widthMeasureSpec)
        pill.layoutParams.width = maxOf(width - reserved, inset + minimum * pill.childCount)
        super.onMeasure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), heightMeasureSpec)
    }
}

internal class AlphabeticalToggle(context: Context, attrs: AttributeSet) : AppCompatImageButton(context, attrs) {
    private val ascending = requireNotNull(context.getDrawable(R.drawable.ic_sort_az)).mutate()
    private val descending = requireNotNull(context.getDrawable(R.drawable.ic_sort_za)).mutate()
    private var reverse: Boolean? = null
    private val fade = ValueAnimator().apply {
        duration = 150L
        addUpdateListener { blend(it.animatedValue as Int) }
    }

    init {
        setImageDrawable(LayerDrawable(arrayOf(ascending, descending)))
        blend(0)
    }

    fun showDirection(value: Boolean) {
        if (reverse == value) return
        val animate = reverse != null && isLaidOut && isShown && pillAnimationsEnabled()
        reverse = value
        contentDescription = context.getString(if (value) R.string.category_descending else R.string.category_ascending)
        fade.cancel()
        val target = if (value) 255 else 0
        if (animate) {
            fade.setIntValues(descending.alpha, target)
            fade.start()
        } else blend(target)
    }

    private fun blend(alpha: Int) {
        ascending.alpha = 255 - alpha
        descending.alpha = alpha
    }

    override fun onDetachedFromWindow() {
        if (fade.isStarted) fade.end()
        super.onDetachedFromWindow()
    }
}
