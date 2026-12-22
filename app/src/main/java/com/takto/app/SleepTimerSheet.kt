package com.takto.app

import android.animation.ValueAnimator
import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.core.view.isVisible
import com.takto.app.playback.PlaybackConnection
import com.takto.app.ui.pillAnimationsEnabled
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.text.NumberFormat
import kotlin.math.roundToInt

internal class SleepTimerSheet(
    private val context: Context,
    private val playback: PlaybackConnection,
    private val scope: CoroutineScope,
) {
    private val config = context.resources.configuration
    private val landscape = config.orientation == Configuration.ORIENTATION_LANDSCAPE
    private val compact = if (landscape) config.screenHeightDp < 430 else config.screenHeightDp < 540
    private val carbon = context.getColor(R.color.takto_portrait_surface)
    private val graphite = context.getColor(R.color.player_graphite)
    private val champagne = context.getColor(R.color.player_champagne)
    private val ivory = context.getColor(R.color.takto_portrait_primary)
    private val secondary = ColorUtils.blendARGB(graphite, ivory, .63f)
    private val semibold = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private val numberFormat = NumberFormat.getIntegerInstance()
    private val gap = dp(if (compact) 8 else 16)
    private val number = label(48f, ivory).apply {
        typeface = semibold
        fontFeatureSettings = "tnum"
    }
    private val running = label(14f, champagne)
    private val ruler = SleepTimerRuler(context, champagne, graphite, secondary) { minutes ->
        number.text = numberFormat.format(minutes)
    }
    private val start = action(R.string.now_sleep_start, ivory, carbon) {
        playback.setSleepTimer(ruler.minutes)
    }
    private val cancel = action(R.string.now_sleep_cancel, carbon, champagne) {
        playback.setSleepTimer(0)
    }

    fun show(): Dialog {
        number.text = numberFormat.format(ruler.minutes)
        val handle = handle()
        val heading = label(20f, ivory).apply {
            setText(R.string.now_sleep)
            typeface = semibold
            ViewCompat.setAccessibilityHeading(this, true)
        }
        val header = LinearLayout(context).apply {
            gravity = Gravity.CENTER
            addView(ImageView(context).apply {
                setImageResource(R.drawable.now_timer)
                imageTintList = ColorStateList.valueOf(champagne)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(dp(22), dp(22)))
            addView(heading, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
        }
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            addView(handle, LinearLayout.LayoutParams(-1, dp(if (compact) 24 else 32)))
            addView(header)
            addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER
                addView(number)
                addView(label(20f, champagne).apply { setText(R.string.now_sleep_unit) },
                    LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(7) })
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = gap })
            addView(label(14f, secondary).apply { setText(R.string.now_sleep_explanation) })
            addView(running, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
            addView(ruler, LinearLayout.LayoutParams(-1, -2).apply {
                ruler.minimumHeight = dp(if (compact) 64 else 72)
                topMargin = gap
            })
            addView(start, LinearLayout.LayoutParams(-1, -2).apply { topMargin = gap })
            addView(cancel, LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = if (compact) 0 else dp(4)
            })
        }
        val scroll = ScrollView(context).apply {
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            addView(content, FrameLayout.LayoutParams(-1, -2))
            background = rounded(carbon, 28).apply {
                val r = dp(28).toFloat()
                cornerRadii = if (landscape) floatArrayOf(0f, 0f, r, r, r, r, 0f, 0f)
                    else floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            }
        }
        scroll.setPadding(dp(24), 0, dp(24), dp(if (compact) 8 else 16))
        val modal = NowPlayingModal(
            context, scroll, landscape,
            sideWidth = (dp(config.screenWidthDp) * .49f).roundToInt().coerceIn(dp(260), dp(560))
                .coerceAtMost(dp(config.screenWidthDp)),
            fillSideHeight = true,
            expandedSize = { available ->
                if (landscape) (available * .76f).roundToInt().coerceAtMost(dp(760))
                else (available * .94f).roundToInt()
            },
            transitionMs = 275L,
            animateOpening = true,
        )
        modal.addDragTarget(handle)
        modal.addDragTarget(header)
        modal.setScrollTarget(scroll)
        modal.excludeDragTarget(ruler)
        handle.setOnClickListener { modal.toggleExpanded() }
        renderDeadline(playback.sleepDeadline.value)
        val sheet = modal.show()
        val job = scope.launch {
            playback.sleepDeadline.collectLatest { deadline ->
                if (renderDeadline(deadline)) modal.refreshContentHeight()
                while (deadline > SystemClock.elapsedRealtime()) {
                    val remainingMs = deadline - SystemClock.elapsedRealtime()
                    delay(remainingMs % 1000L + 1L)
                    if (renderDeadline(deadline)) modal.refreshContentHeight()
                }
            }
        }
        sheet.setOnDismissListener { job.cancel() }
        return sheet
    }

    private fun renderDeadline(deadline: Long): Boolean {
        val seconds = ((deadline - SystemClock.elapsedRealtime() + 999L) / 1000L).coerceAtLeast(0)
        val active = seconds > 0L
        val changed = running.isVisible != active
        running.isVisible = active
        cancel.isVisible = active
        val title = if (active) R.string.now_sleep_update else R.string.now_sleep_start
        if (start.tag != title) {
            start.tag = title
            start.setText(title)
        }
        if (active) {
            val remaining = context.getString(R.string.now_sleep_remaining, seconds / 60, seconds % 60)
            running.text = context.getString(R.string.now_sleep_running, remaining)
        }
        return changed
    }

    private fun handle() = FrameLayout(context).apply {
        addView(View(context).apply { background = rounded(secondary, 2) },
            FrameLayout.LayoutParams(dp(36), dp(4), Gravity.CENTER))
        contentDescription = context.getString(R.string.now_expand_sheet)
        isFocusable = true
    }

    private fun label(size: Float, color: Int) = TextView(context).apply {
        textSize = size
        setTextColor(color)
        includeFontPadding = false
        gravity = Gravity.CENTER
    }

    private fun action(title: Int, fill: Int, ink: Int, click: () -> Unit) =
        android.widget.Button(context, null, 0).apply {
            setText(title)
            setTextColor(ink)
            typeface = semibold
            textSize = 15f
            isAllCaps = false
            gravity = Gravity.CENTER
            minHeight = dp(if (title == R.string.now_sleep_cancel) 48 else 52)
            setPadding(dp(12), dp(6), dp(12), dp(6))
            background = RippleDrawable(ColorStateList.valueOf(ColorUtils.setAlphaComponent(ink, 43)),
                rounded(fill, 26), null)
            setOnClickListener { click() }
        }

    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }

    private fun dp(value: Int) = (value * context.resources.displayMetrics.density).roundToInt()
}

private class SleepTimerRuler(
    context: Context,
    private val champagne: Int,
    graphite: Int,
    private val labelColor: Int,
    private val onSelection: (Int) -> Unit,
) : View(context) {
    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val labelIndices = intArrayOf(0, 2, 5, 8, 11)
    private val formatter = NumberFormat.getIntegerInstance()
    private val labels = labelIndices.map { formatter.format((it + 1) * 5) }
    private val labelSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 12f, resources.displayMetrics)
    private val edge = maxOf(dp(12), labels.maxOf {
        paint.textSize = labelSize
        paint.measureText(it) / 2 + dp(2)
    })
    private val earlier = ColorUtils.blendARGB(graphite, champagne, .58f)
    private val later = ColorUtils.blendARGB(graphite, labelColor, .27f)
    private var selected = 5
    private val heights = FloatArray(12) { markerHeight(it) }
    private val widths = FloatArray(12) { markerWidth(it) }
    private val colors = IntArray(12) { markerColor(it) }
    private val fromHeights = FloatArray(12)
    private val fromWidths = FloatArray(12)
    private val fromColors = IntArray(12)
    private var animation: ValueAnimator? = null
    val minutes get() = (selected + 1) * 5

    init {
        isFocusable = true
        isClickable = true
        contentDescription = context.getString(R.string.now_sleep_duration)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec),
            resolveSize(maxOf(suggestedMinimumHeight, (dp(48) + labelSize).roundToInt()), heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        val baseline = height - labelSize - dp(10)
        for (index in heights.indices) {
            val center = checkpointX(index)
            val halfWidth = widths[index] / 2f
            paint.color = colors[index]
            canvas.drawRoundRect(center - halfWidth, baseline - heights[index], center + halfWidth,
                baseline, halfWidth, halfWidth, paint)
        }
        paint.textSize = labelSize
        paint.textAlign = Paint.Align.CENTER
        for ((label, index) in labelIndices.withIndex()) {
            paint.color = if (index == selected) champagne else labelColor
            canvas.drawText(labels[label], checkpointX(index), baseline + paint.textSize + dp(3), paint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent.requestDisallowInterceptTouchEvent(true)
                select(indexAt(event.x))
            }
            MotionEvent.ACTION_MOVE -> select(indexAt(event.x))
            MotionEvent.ACTION_UP -> {
                select(indexAt(event.x))
                parent.requestDisallowInterceptTouchEvent(false)
                performClick()
            }
            MotionEvent.ACTION_CANCEL -> parent.requestDisallowInterceptTouchEvent(false)
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean = when (keyCode) {
        KeyEvent.KEYCODE_DPAD_LEFT -> { select(selected - 1); true }
        KeyEvent.KEYCODE_DPAD_RIGHT -> { select(selected + 1); true }
        else -> super.onKeyDown(keyCode, event)
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = "android.widget.SeekBar"
        AccessibilityNodeInfoCompat.wrap(info).rangeInfo = AccessibilityNodeInfoCompat.RangeInfoCompat(
            AccessibilityNodeInfoCompat.RangeInfoCompat.RANGE_TYPE_INT, 5f, 60f, minutes.toFloat(),
        )
        info.text = context.getString(R.string.now_sleep_minutes, minutes)
        info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS)
        if (selected > 0) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD)
        if (selected < 11) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD)
    }

    override fun performAccessibilityAction(action: Int, arguments: Bundle?): Boolean {
        return when (action) {
            AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.id -> {
                val key = AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE
                if (arguments?.containsKey(key) != true) return false
                val value = arguments.getFloat(key)
                if (!value.isFinite()) return false
                select((value / 5f).roundToInt() - 1)
                true
            }
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> { select(selected + 1); true }
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> { select(selected - 1); true }
            else -> super.performAccessibilityAction(action, arguments)
        }
    }

    override fun onDetachedFromWindow() {
        animation?.cancel()
        super.onDetachedFromWindow()
    }

    private fun select(index: Int) {
        val next = index.coerceIn(0, 11)
        if (next == selected) return
        selected = next
        onSelection(minutes)
        performHapticFeedback(if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.SEGMENT_FREQUENT_TICK
            else HapticFeedbackConstants.CLOCK_TICK)
        sendAccessibilityEvent(AccessibilityEvent.TYPE_VIEW_SELECTED)
        animation?.cancel()
        if (!pillAnimationsEnabled()) {
            renderMarkers(1f)
            return
        }
        heights.copyInto(fromHeights)
        widths.copyInto(fromWidths)
        colors.copyInto(fromColors)
        animation = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 150L
            interpolator = DecelerateInterpolator()
            addUpdateListener { renderMarkers(it.animatedValue as Float) }
            start()
        }
    }

    private fun renderMarkers(fraction: Float) {
        for (index in heights.indices) {
            heights[index] = fromHeights[index] + (markerHeight(index) - fromHeights[index]) * fraction
            widths[index] = fromWidths[index] + (markerWidth(index) - fromWidths[index]) * fraction
            colors[index] = ColorUtils.blendARGB(fromColors[index], markerColor(index), fraction)
        }
        invalidate()
    }

    private fun markerHeight(index: Int) = dp(if (index == selected) 36 else if ((index + 1) % 3 == 0) 24 else 14)
    private fun markerWidth(index: Int) = dp(if (index == selected) 4 else 2)
    private fun markerColor(index: Int) = if (index == selected) champagne else if (index < selected) earlier else later
    private fun checkpointX(index: Int) = edge + index * checkpointSpacing()
    private fun indexAt(x: Float) = ((x - edge) / checkpointSpacing()).roundToInt()
    private fun checkpointSpacing() = (width - edge * 2f).coerceAtLeast(1f) / 11f
    private fun dp(value: Int) = value * density
}
