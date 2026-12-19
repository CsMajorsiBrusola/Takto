package com.takto.app.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.graphics.drawable.DrawableWrapper
import android.os.Build
import android.provider.Settings
import android.util.AttributeSet
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.withSave
import com.takto.app.R

/** One position and one animation clock for the selection, icon sizes and label colors. */
class NavigationPill(context: Context, attrs: AttributeSet) : LinearLayout(context, attrs) {
    private val selectedState = intArrayOf(android.R.attr.state_selected)
    private val indicator = requireNotNull(context.getDrawable(R.drawable.navigation_segment)).apply {
        state = selectedState
    }
    private val colors = context.getColorStateList(R.color.navigation_label)
    private val selectedColor = colors.getColorForState(selectedState, colors.defaultColor)
    private lateinit var tabs: Array<TextView>
    private lateinit var icons: Array<TabIcon?>
    private lateinit var emphasis: FloatArray
    private lateinit var startEmphasis: FloatArray
    private var destination = -1
    private var startPosition = 0f
    internal var indicatorPosition = 0f
        private set

    private val slide = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 240L
        interpolator = DecelerateInterpolator()
        addUpdateListener { render(it.animatedFraction) }
    }

    override fun onFinishInflate() {
        super.onFinishInflate()
        tabs = Array(childCount) { getChildAt(it) as TextView }
        emphasis = FloatArray(childCount)
        startEmphasis = FloatArray(childCount)
        icons = Array(childCount) { index ->
            val tab = tabs[index]
            val top = tab.compoundDrawables[1]?.mutate() ?: return@Array null
            // DrawableWrapper resets the wrapped vector's bounds when it takes ownership.
            val icon = TabIcon(top)
            tab.setCompoundDrawablesWithIntrinsicBounds(null, icon, null, null)
            icon
        }
    }

    internal fun select(tab: TextView) {
        val next = indexOfChild(tab)
        require(next >= 0)
        if (next == destination) return
        val animate = destination >= 0 && isLaidOut && isShown && pillAnimationsEnabled()
        slide.cancel()
        startPosition = indicatorPosition
        emphasis.copyInto(startEmphasis)
        destination = next
        tabs.forEachIndexed { i, item -> item.isSelected = i == next }
        if (animate) slide.start() else render(1f)
    }

    private fun render(fraction: Float) {
        indicatorPosition = startPosition + (destination - startPosition) * fraction
        for (i in tabs.indices) {
            val target = if (i == destination) 1f else 0f
            val weight = startEmphasis[i] + (target - startEmphasis[i]) * fraction
            if (weight == emphasis[i] && fraction != 1f) continue
            emphasis[i] = weight
            val color = ColorUtils.blendARGB(colors.defaultColor, selectedColor, weight)
            tabs[i].setTextColor(color)
            icons[i]?.setTint(color)
            icons[i]?.scale = 1f + 0.04f * weight
        }
        invalidate()
    }

    override fun dispatchDraw(canvas: Canvas) {
        if (destination >= 0) {
            // Fractional tab units keep the slide aligned through remeasurement.
            val step = (width - paddingLeft - paddingRight).toFloat() / childCount
            val segment = step.toInt()
            // Keep the inset symmetrical even when label hit areas use the full height.
            val inset = paddingLeft
            indicator.setBounds(0, 0, segment, height - 2 * inset)
            canvas.withSave {
                translate(paddingLeft + step * indicatorPosition + (step - segment) / 2f, inset.toFloat())
                indicator.draw(this)
            }
        }
        super.dispatchDraw(canvas)
    }

    override fun onDetachedFromWindow() {
        if (slide.isStarted) slide.end()
        super.onDetachedFromWindow()
    }

    // Transform only the compound icon, leaving its TextView and label baseline fixed.
    private class TabIcon(drawable: Drawable) : DrawableWrapper(drawable) {
        var scale = 1f
            set(value) {
                field = value
                invalidateSelf()
            }

        override fun draw(canvas: Canvas) {
            canvas.withSave {
                scale(scale, scale, bounds.exactCenterX(), bounds.exactCenterY())
                super.draw(this)
            }
        }
    }
}

internal fun View.pillAnimationsEnabled() = if (Build.VERSION.SDK_INT >= 26) ValueAnimator.areAnimatorsEnabled()
    else Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
