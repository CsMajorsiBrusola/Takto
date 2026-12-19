package com.takto.app.library

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import android.provider.Settings
import android.util.AttributeSet
import android.view.View
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.core.graphics.withSave
import androidx.core.view.doOnPreDraw
import androidx.core.view.isVisible
import com.takto.app.R
import com.takto.app.databinding.ScreenLibraryBinding
import com.takto.app.ui.usesWideTrackLayout
import kotlin.math.roundToInt

/** Browse and tracks share a stage so the selected cassette can move between their anchors. */
internal class LibraryTrackStage(context: Context, attrs: AttributeSet) : FrameLayout(context, attrs) {
    private val browse by lazy { findViewById<View>(R.id.browse) }
    private val detail by lazy { findViewById<View>(R.id.detail) }
    private val cassette by lazy { findViewById<View>(R.id.track_cassette) }
    private val header by lazy { findViewById<FrameLayout>(R.id.track_header) }
    private val caption by lazy { findViewById<View>(R.id.track_caption) }
    private val below by lazy { findViewById<LinearLayout>(R.id.track_below_cassette) }
    private val selection by lazy { findViewById<TrackSelectionLayout>(R.id.track_selection) }
    private val flow by lazy { findViewById<CassetteFlow>(R.id.flow) }
    private val searchBar by lazy { findViewById<View>(R.id.search_bar) }
    private val searchFilters by lazy { findViewById<View>(R.id.search_filters) }
    private val searchBounds = Rect()

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val height = MeasureSpec.getSize(heightMeasureSpec)
        val fullWidth = MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY)
        val fullHeight = MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY)
        browse.measure(fullWidth, fullHeight)
        if (detail.visibility != GONE) {
            val wide = usesWideTrackLayout(width, resources)
            selection.wide = wide
            placeCaption(wide)
            detail.measure(fullWidth, fullHeight)
        }
        if (cassette.visibility != GONE) cassette.measure(fullWidth, fullHeight)
        setMeasuredDimension(width, height)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        browse.layout(0, 0, width, height)
        if (flow.landscape) {
            flow.setSearchArtworkTop(if (searchBar.isVisible) {
                searchBounds.set(0, 0, searchFilters.width, searchFilters.height)
                offsetDescendantRectToMyCoords(searchFilters, searchBounds)
                val clearanceBottom = searchBounds.bottom + dp(10)
                searchBounds.setEmpty()
                offsetDescendantRectToMyCoords(flow, searchBounds)
                (clearanceBottom - searchBounds.top).toFloat()
            } else null)
        }
        if (detail.visibility != GONE) detail.layout(0, 0, width, height)
        if (cassette.visibility != GONE) cassette.layout(0, 0, width, height)
    }

    private fun placeCaption(wide: Boolean) {
        val target = if (wide) header else below
        if (caption.parent === target) return
        (caption.parent as ViewGroup).removeView(caption)
        if (wide) {
            val clearance = dp(64)
            header.addView(caption, 0, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT,
                LayoutParams.WRAP_CONTENT, Gravity.CENTER).apply { setMargins(clearance, 0, clearance, 0) })
        } else {
            below.addView(caption, 0, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }
    }

    private fun dp(value: Int) = (resources.displayMetrics.density * value).roundToInt()
}

internal class TrackPickerHeader(context: Context, attrs: AttributeSet) : FrameLayout(context, attrs) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val caption = findViewById<View>(R.id.track_caption)
        if (caption != null) {
            val action = findViewById<View>(R.id.track_show_all)
            val gap = (8 * resources.displayMetrics.density).roundToInt()
            val back = findViewById<View>(R.id.track_back)
            if (action.isVisible) measureChild(action, widthMeasureSpec, heightMeasureSpec)
            val side = maxOf(back.layoutParams.width, if (action.isVisible) action.measuredWidth else 0) + gap
            val margins = caption.layoutParams as LayoutParams
            margins.marginStart = side
            margins.marginEnd = side
            margins.resolveLayoutDirection(layoutDirection)
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }
}

internal class TrackSelectionLayout(context: Context, attrs: AttributeSet) : FrameLayout(context, attrs) {
    var wide = false
    private val anchor by lazy { findViewById<View>(R.id.track_anchor) }
    private val below by lazy { findViewById<View>(R.id.track_below_cassette) }
    private val rail by lazy { findViewById<TrackRail>(R.id.track_list) }
    private val empty by lazy { findViewById<View>(R.id.track_empty) }
    private val options by lazy { findViewById<View>(R.id.track_actions) }
    private val caption by lazy { (parent as View).findViewById<ViewGroup>(R.id.track_caption) }
    private val artist by lazy { caption.findViewById<View>(R.id.track_album_artist) }
    private val statistics by lazy { caption.findViewById<View>(R.id.track_album_statistics) }
    private val actions by lazy { below.findViewById<ViewGroup>(R.id.track_primary_actions) }
    private var cassetteGap = 0
    private var railGap = 0

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val height = MeasureSpec.getSize(heightMeasureSpec)
        val contentWidth = (width - paddingLeft - paddingRight).coerceAtLeast(0)
        val contentHeight = (height - paddingTop - paddingBottom).coerceAtLeast(0)
        val leftWidth = if (wide) (contentWidth * .43f).roundToInt() else contentWidth
        val gap = if (wide) dp(8).coerceAtMost(contentWidth - leftWidth) else 0
        val railWidth = if (wide) contentWidth - leftWidth - gap else contentWidth
        val actionWidth = minOf(leftWidth, dp(330))
        val anchorHeight = if (wide) {
            cassetteGap = 0
            railGap = 0
            setGroupSpacing(0, 0, dp(4), dp(2))
            below.measure(exact(actionWidth), atMost(contentHeight))
            (contentHeight - below.measuredHeight).coerceAtLeast(0)
        } else {
            measurePortraitGroup(leftWidth, actionWidth, contentHeight)
        }
        anchor.measure(exact(leftWidth), exact(anchorHeight))
        rail.setFocusAxis(if (wide) anchorHeight / 2f else null)
        val railHeight = if (wide) contentHeight else
            (contentHeight - anchorHeight - cassetteGap - below.measuredHeight - railGap).coerceAtLeast(0)
        rail.measure(exact(railWidth), exact(railHeight))
        if (empty.isVisible) empty.measure(atMost(railWidth), atMost(rail.measuredHeight))
        if (options.isVisible) {
            val size = dp(48).coerceAtMost(minOf(leftWidth, contentHeight))
            options.measure(exact(size), exact(size))
        }
        setMeasuredDimension(width, height)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val x = paddingLeft
        val y = paddingTop
        place(anchor, x, y)
        place(below, x + (anchor.measuredWidth - below.measuredWidth) / 2, anchor.bottom + cassetteGap)
        val railX = if (wide) width - paddingRight - rail.measuredWidth else x
        val railY = if (wide) y else below.bottom + railGap
        place(rail, railX, railY)
        if (empty.isVisible) {
            val center = if (wide) anchor.height / 2 else rail.height / 2
            place(empty, railX + (rail.width - empty.measuredWidth) / 2,
                railY + (center - empty.measuredHeight / 2).coerceAtLeast(0))
        }
        if (options.isVisible) place(options, anchor.right - options.measuredWidth, y)
    }

    private fun measurePortraitGroup(width: Int, actionWidth: Int, height: Int): Int {
        caption.measure(exact(actionWidth), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        // Preserve the cassette dimensions from the unspaced layout. Only the new gaps
        // and the track viewport share the room left after measuring the stationary group.
        val textHeight = (0 until caption.childCount).sumOf { index ->
            caption.getChildAt(index).let { if (it.isVisible) it.measuredHeight else 0 }
        }
        val baseButtonGap = dp(4)
        val remaining = (height - textHeight - actions.layoutParams.height - baseButtonGap).coerceAtLeast(0)
        val anchorHeight = minOf(dp(184), (remaining * .48f).roundToInt(), (remaining - dp(52)).coerceAtLeast(0))
        val frameHeight = cassetteWidth(width, anchorHeight, resources.displayMetrics.density) * CASSETTE_ASPECT_HEIGHT
        val frameInset = (anchorHeight - frameHeight) / 2f
        val cassetteSpace = (dp(19) - frameInset).roundToInt().coerceAtLeast(0)
        val artistSpace = if (artist.isVisible) dp(5) else 0
        val statisticsSpace = dp(5)
        val buttonSpace = dp(18) - baseButtonGap
        val railSpace = dp(22)
        val preferred = cassetteSpace + artistSpace + statisticsSpace + buttonSpace + railSpace
        val rowHeight = resources.getDimensionPixelSize(R.dimen.library_track_row_height)
        val budget = (remaining - anchorHeight - rowHeight).coerceAtLeast(0)
        val scale = minOf(1f, budget.toFloat() / preferred.coerceAtLeast(1))
        fun fit(value: Int) = (value * scale).toInt()

        cassetteGap = fit(cassetteSpace)
        railGap = fit(railSpace)
        setGroupSpacing(fit(artistSpace), fit(statisticsSpace), baseButtonGap + fit(buttonSpace), dp(5))
        below.measure(exact(actionWidth), atMost((height - anchorHeight - cassetteGap - railGap).coerceAtLeast(0)))
        return anchorHeight
    }

    private fun setGroupSpacing(artistGap: Int, statisticsGap: Int, buttonGap: Int, middleMargin: Int) {
        fun topMargin(view: View, value: Int): Boolean {
            val params = view.layoutParams as LinearLayout.LayoutParams
            if (params.topMargin == value) return false
            params.topMargin = value
            return true
        }
        val artistChanged = topMargin(artist, artistGap)
        val statisticsChanged = topMargin(statistics, statisticsGap)
        val buttonChanged = topMargin(actions, buttonGap)
        val play = actions.getChildAt(0).layoutParams as LinearLayout.LayoutParams
        val shuffle = actions.getChildAt(1).layoutParams as LinearLayout.LayoutParams
        if (play.marginEnd != middleMargin || shuffle.marginStart != middleMargin) {
            play.marginEnd = middleMargin
            shuffle.marginStart = middleMargin
            play.resolveLayoutDirection(actions.layoutDirection)
            shuffle.resolveLayoutDirection(actions.layoutDirection)
            actions.forceLayout()
            below.forceLayout()
        }
        if (artistChanged || statisticsChanged) {
            caption.forceLayout()
            below.forceLayout()
        }
        if (buttonChanged) below.forceLayout()
    }

    private fun place(view: View, x: Int, y: Int) = view.layout(x, y, x + view.measuredWidth, y + view.measuredHeight)
    private fun exact(value: Int) = MeasureSpec.makeMeasureSpec(value, MeasureSpec.EXACTLY)
    private fun atMost(value: Int) = MeasureSpec.makeMeasureSpec(value, MeasureSpec.AT_MOST)
    private fun dp(value: Int) = (resources.displayMetrics.density * value).roundToInt()
}

private const val CASSETTE_ASPECT_HEIGHT = 1.176f

private fun cassetteWidth(width: Int, height: Int, density: Float) =
    minOf(width * .83f, height * .94f / CASSETTE_ASPECT_HEIGHT, 260f * density)

internal class TrackCassette(context: Context, attrs: AttributeSet) : View(context, attrs) {
    lateinit var flow: CassetteFlow
    lateinit var anchor: View
    private val flowRect = Rect()
    private val anchorRect = Rect()
    private val case = RectF()
    var progress = 0f
        set(value) { field = value; invalidate() }

    override fun onDraw(canvas: Canvas) {
        if (!currentCaseBounds(case)) return
        canvas.withSave {
            translate(case.centerX(), case.centerY())
            scale(case.width() / 1000f, case.width() / 1000f)
            flow.drawFocusedCase(this)
        }
    }

    fun currentCaseBounds(out: RectF): Boolean {
        if (!::flow.isInitialized || !::anchor.isInitialized) return false
        val source = flow.focusedCaseBounds() ?: return false
        val stage = parent as LibraryTrackStage
        if (anchor.width == 0 || anchor.height == 0) return false
        flowRect.set(0, 0, flow.width, flow.height)
        anchorRect.set(0, 0, anchor.width, anchor.height)
        stage.offsetDescendantRectToMyCoords(flow, flowRect)
        stage.offsetDescendantRectToMyCoords(anchor, anchorRect)
        val targetWidth = cassetteWidth(anchor.width, anchor.height, resources.displayMetrics.density)
        val x = interpolate(flowRect.left + source.centerX(), anchorRect.exactCenterX())
        val y = interpolate(flowRect.top + source.centerY(), anchorRect.exactCenterY())
        val halfWidth = interpolate(source.width(), targetWidth) / 2f
        val halfHeight = halfWidth * CASSETTE_ASPECT_HEIGHT
        out.set(x - halfWidth, y - halfHeight, x + halfWidth, y + halfHeight)
        return true
    }

    private fun interpolate(start: Float, end: Float) = start + (end - start) * progress
}

internal class TrackSelectionMotion(private val ui: ScreenLibraryBinding, private val onReturned: () -> Unit) {
    private var animator: ValueAnimator? = null
    private var progress = 0f
    private var targetOpen = false
    private var generation = 0

    init {
        ui.trackCassette.flow = ui.flow
        ui.trackCassette.anchor = ui.trackAnchor
        ui.flow.onCaseChanged = ui.trackCassette::invalidate
    }

    fun show(open: Boolean, animate: Boolean) {
        if (open == targetOpen && (animate || animator == null)) return
        targetOpen = open
        val ticket = ++generation
        animator?.cancel()
        animator = null
        if (open) {
            ui.detail.isVisible = true
            ui.flow.setTrackNavigation(true)
            if (!ui.trackList.isInTouchMode) ui.trackList.requestFocus()
        }
        ui.detail.importantForAccessibility = if (open) View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
            else View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        val browseAccessibility = if (open) View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            else View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        ui.coverGroup.importantForAccessibility = browseAccessibility
        ui.searchBar.importantForAccessibility = browseAccessibility
        ui.message.importantForAccessibility = browseAccessibility
        ui.heading.importantForAccessibility = browseAccessibility
        if (!animate || !ui.libraryStage.isLaidOut || !animationsEnabled()) {
            apply(if (open) 1f else 0f)
        } else if (open && (ui.detail.isLayoutRequested || !ui.trackAnchor.isLaidOut)) {
            ui.detail.alpha = progress
            ui.libraryStage.doOnPreDraw { if (generation == ticket) start(1f) }
        } else {
            start(if (open) 1f else 0f)
        }
    }

    private fun start(end: Float) {
        if (progress == end) {
            apply(end)
            return
        }
        animator = ValueAnimator.ofFloat(progress, end).apply {
            duration = (300 * kotlin.math.abs(end - progress)).toLong().coerceAtLeast(1)
            addUpdateListener {
                apply(it.animatedValue as Float)
                if (progress == end) animator = null
            }
            start()
        }
    }

    private fun apply(value: Float) {
        progress = value
        val overlay = value > 0f
        ui.flow.setTrackTransition(value, overlay)
        ui.trackCassette.progress = value
        ui.trackCassette.isVisible = overlay
        ui.detail.alpha = value
        ui.trackList.translationX = (1f - value) * 18f * ui.root.resources.displayMetrics.density
        ui.searchBar.alpha = 1f - value
        ui.heading.alpha = 1f - value
        ui.message.alpha = 1f - value
        if (!ui.footer.split) ui.info.alpha = 1f - value
        if (!overlay && !targetOpen) {
            ui.detail.isVisible = false
            ui.flow.setTrackNavigation(false)
            if (ui.flow.isShown && !ui.flow.isInTouchMode) ui.flow.requestFocus()
            onReturned()
        }
    }

    fun dispose() {
        generation++
        animator?.cancel()
        animator = null
        ui.flow.onCaseChanged = {}
    }

    private fun animationsEnabled(): Boolean = if (Build.VERSION.SDK_INT >= 26) {
        ValueAnimator.areAnimatorsEnabled()
    } else {
        Settings.Global.getFloat(ui.root.context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
    }
}
