package com.takto.app.library

import android.app.Activity
import android.content.ContextWrapper
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.takto.app.R
import com.takto.app.ui.pillAnimationsEnabled
import kotlin.math.roundToInt

internal enum class LibraryViewMode(val label: Int, val icon: Int) {
    FLOW(R.string.library_view_mode_flow, R.drawable.ic_library_mode_flow),
    GRID(R.string.library_view_mode_grid, R.drawable.ic_library_mode_grid),
    LIST(R.string.library_view_mode_list, R.drawable.ic_library_mode_list)
}

internal class LibraryViewMenu(
    private val anchor: View,
    private val button: ImageButton,
    initial: LibraryViewMode,
    private val onSelect: (LibraryViewMode) -> Unit,
    private val onOpenChanged: (Boolean) -> Unit = {}
) {
    private val context = button.context
    private var selected = initial
    private var overlay: FrameLayout? = null
    private var panel: ScrollView? = null
    private var closingLayer: FrameLayout? = null
    private val checks = mutableMapOf<LibraryViewMode, ImageView>()
    private val duration = 170L

    init {
        updateButton(false, animate = false)
        button.setOnClickListener { if (!close()) open() }
        anchor.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) = Unit
            override fun onViewDetachedFromWindow(view: View) {
                close()
                removeClosingPanel()
                button.animate().cancel()
                button.alpha = 1f
                updateButton(false, animate = false)
            }
        })
    }

    private fun host(): FrameLayout? {
        var current = context
        while (current is ContextWrapper) {
            if (current is Activity) return current.findViewById(android.R.id.content)
            current = current.baseContext
        }
        return null
    }

    private fun open() {
        val host = host() ?: return
        val hostPosition = IntArray(2).also(host::getLocationInWindow)
        val anchorPosition = IntArray(2).also(anchor::getLocationInWindow)
        val right = anchorPosition[0] + anchor.width - hostPosition[0]
        val top = anchorPosition[1] + anchor.height + dp(10) - hostPosition[1]
        val bottomInset = ViewCompat.getRootWindowInsets(host)?.getInsets(
            WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
        )?.bottom ?: 0
        val availableHeight = host.height - top - bottomInset - dp(8)
        if (right <= 0 || availableHeight < dp(48)) return
        removeClosingPanel()

        val layer = object : FrameLayout(context) {
            override fun dispatchTouchEvent(event: MotionEvent): Boolean =
                closingLayer !== this && super.dispatchTouchEvent(event)
        }.apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            setOnClickListener { close() }
        }
        val menu = ScrollView(context).apply {
            setBackgroundResource(R.drawable.bg_library_view_menu)
            clipToOutline = true
            isVerticalScrollBarEnabled = false
            isClickable = true
            val rows = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(4), 0, dp(4))
            }
            LibraryViewMode.entries.forEach { rows.addView(row(it)) }
            addView(rows)
        }
        val width = minOf(dp(196), right)
        val height = minOf(dp(48) * LibraryViewMode.entries.size + dp(4) * 2, availableHeight)
        host.addView(layer, FrameLayout.LayoutParams(-1, -1))
        layer.addView(menu, FrameLayout.LayoutParams(width, height).apply {
            gravity = Gravity.TOP or Gravity.LEFT
            leftMargin = right - width
            topMargin = top
        })
        overlay = layer
        panel = menu
        if (menu.pillAnimationsEnabled()) {
            menu.alpha = 0f
            menu.translationY = -dp(4).toFloat()
            menu.animate().alpha(1f).translationY(0f).setDuration(duration).start()
        }
        updateButton(true)
        onOpenChanged(true)
    }

    fun close(): Boolean {
        val layer = overlay ?: return false
        val menu = panel
        overlay = null
        panel = null
        checks.clear()
        if (menu != null &&
            anchor.isAttachedToWindow && menu.pillAnimationsEnabled()) {
            menu.animate().cancel()
            layer.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            closingLayer = layer
            menu.animate().alpha(0f).setDuration(duration).withEndAction {
                if (closingLayer === layer) removeClosingPanel()
            }.start()
        } else {
            (layer.parent as? ViewGroup)?.removeView(layer)
        }
        updateButton(false)
        onOpenChanged(false)
        return true
    }

    private fun removeClosingPanel() {
        val old = closingLayer ?: return
        closingLayer = null
        old.getChildAt(0)?.animate()?.cancel()
        (old.parent as? ViewGroup)?.removeView(old)
    }

    private fun row(mode: LibraryViewMode): LinearLayout {
        val check = ImageView(context).apply {
            setImageResource(R.drawable.ic_takto_check)
            alpha = if (mode == selected) 1f else 0f
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        checks[mode] = check
        return LinearLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(-1, dp(48))
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), 0, dp(12), 0)
            isFocusable = true
            isSelected = mode == selected
            val background = TypedValue()
            if (context.theme.resolveAttribute(android.R.attr.selectableItemBackground, background, true)) {
                setBackgroundResource(background.resourceId)
            }
            addView(ImageView(context).apply {
                setImageResource(mode.icon)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(dp(24), dp(24)))
            addView(TextView(context).apply {
                setText(mode.label)
                setTextColor(context.getColor(R.color.takto_portrait_primary))
                textSize = 14f
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(12) })
            addView(check, LinearLayout.LayoutParams(dp(24), dp(24)))
            setOnClickListener {
                if (selected != mode) {
                    selected = mode
                    checks.forEach { (item, indicator) ->
                        val active = item == mode
                        (indicator.parent as View).isSelected = active
                        indicator.animate().cancel()
                        if (indicator.pillAnimationsEnabled()) {
                            indicator.animate().alpha(if (active) 1f else 0f).setDuration(duration).start()
                        } else {
                            indicator.alpha = if (active) 1f else 0f
                        }
                    }
                    onSelect(mode)
                }
            }
        }
    }

    private fun updateButton(open: Boolean, animate: Boolean = true) {
        button.animate().cancel()
        button.setImageResource(if (open) R.drawable.ic_library_mode_close else selected.icon)
        button.contentDescription = if (open) context.getString(R.string.library_view_mode_close)
        else context.getString(R.string.library_view_mode_open, context.getString(selected.label))
        if (animate && button.pillAnimationsEnabled()) {
            button.alpha = 0.55f
            button.animate().alpha(1f).setDuration(duration).start()
        } else {
            button.alpha = 1f
        }
    }

    private fun dp(value: Int) = (value * context.resources.displayMetrics.density).roundToInt()
}
