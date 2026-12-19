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
import androidx.core.view.isVisible
import androidx.core.view.doOnPreDraw
import com.takto.app.R
import com.takto.app.databinding.ScreenLibraryBinding
import com.takto.app.ui.usesWideTrackLayout
import kotlin.math.roundToInt

/** Browse and track selection share a stage for an interruptible transition. */
internal class LibraryTrackStage(context: Context, attrs: AttributeSet) : FrameLayout(context, attrs) {
    private val browse by lazy { findViewById<View>(R.id.browse) }
    private val detail by lazy { findViewById<FrameLayout>(R.id.detail) }
    private val artwork by lazy { findViewById<ImmersiveTrackArtwork>(R.id.track_artwork) }
    private val cassette by lazy { findViewById<View>(R.id.track_cassette) }
    private val caption by lazy { findViewById<View>(R.id.track_caption) }
    private val below by lazy { findViewById<LinearLayout>(R.id.track_below_cassette) }
    private val selection by lazy { findViewById<TrackSelectionLayout>(R.id.track_selection) }
    private val rail by lazy { findViewById<TrackRail>(R.id.track_list) }
    private val flow by lazy { findViewById<CassetteFlow>(R.id.flow) }
    private val searchBar by lazy { findViewById<View>(R.id.search_bar) }
    private val searchFilters by lazy { findViewById<View>(R.id.search_filters) }
    private val searchBounds = Rect()
    private val railBounds = Rect()

    override fun onFinishInflate() {
        super.onFinishInflate()
        rail.onHeroScroll = { artwork.scrollOffsetPx = it }
        rail.surfaceColor = { artwork.surfaceColor }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val height = MeasureSpec.getSize(heightMeasureSpec)
        val fullWidth = MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY)
        val fullHeight = MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY)
        browse.measure(fullWidth, fullHeight)
        if (detail.visibility != GONE) {
            val wide = usesWideTrackLayout(width, resources)
            selection.wide = wide
            artwork.wide = wide
            placeCaption()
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
        if (detail.visibility != GONE) {
            detail.layout(0, 0, width, height)
            railBounds.set(0, 0, rail.width, rail.height)
            detail.offsetDescendantRectToMyCoords(rail, railBounds)
            artwork.heroBottom = if (selection.wide) height else railBounds.top + rail.artworkHeader.layoutParams.height
            artwork.heroRight = if (selection.wide) railBounds.left else width
        }
        if (cassette.visibility != GONE) cassette.layout(0, 0, width, height)
    }

    private fun placeCaption() {
        if (caption.parent === below) return
        (caption.parent as ViewGroup).removeView(caption)
        below.addView(caption, 0, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT,
            LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) })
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
    private var gap = 0
    private var artworkSpace = 0

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val height = MeasureSpec.getSize(heightMeasureSpec)
        val contentWidth = (width - paddingLeft - paddingRight).coerceAtLeast(0)
        val contentHeight = (height - paddingTop - paddingBottom).coerceAtLeast(0)
        val leftWidth = if (wide) (contentWidth * .43f).roundToInt() else contentWidth
        gap = dp(if (wide) 12 else 8).coerceAtMost(if (wide) contentWidth - leftWidth else contentHeight)
        val railWidth = if (wide) contentWidth - leftWidth - gap else contentWidth
        val actionWidth = minOf((leftWidth - dp(20)).coerceAtLeast(0), dp(340))
        val target = if (wide) this else rail.artworkHeader
        if (below.parent !== target) {
            (below.parent as ViewGroup).removeView(below)
            target.addView(below, LayoutParams(actionWidth, LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
        }
        below.layoutParams.width = actionWidth
        below.measure(exact(actionWidth), atMost(contentHeight))
        val room = (contentHeight - below.measuredHeight).coerceAtLeast(0)
        artworkSpace = if (wide) room else minOf(
            dp(232), (room * .52f).roundToInt(), (room - dp(68) - gap).coerceAtLeast(0)
        )
        anchor.measure(exact(leftWidth), exact(artworkSpace))
        rail.setFocusAxis(null)
        rail.setHeroHeight(if (wide) 0 else artworkSpace + below.measuredHeight + gap)
        rail.measure(exact(railWidth), exact(contentHeight))
        if (empty.isVisible) empty.measure(atMost(railWidth), atMost(contentHeight))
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
        if (wide) place(below, x + (anchor.measuredWidth - below.measuredWidth) / 2, anchor.bottom)
        val railX = if (wide) anchor.right + gap else x
        val railY = y
        place(rail, railX, railY)
        if (empty.isVisible) place(empty, railX + (rail.width - empty.measuredWidth) / 2,
            if (wide) railY + (rail.height - empty.measuredHeight).coerceAtLeast(0) / 2
            else (railY + rail.artworkHeader.layoutParams.height + dp(8))
                .coerceAtMost((height - empty.measuredHeight).coerceAtLeast(0)))
        if (options.isVisible) place(options, anchor.right - options.measuredWidth, y)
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
        ui.flow.setTrackTransition(value, overlayDrawing = false)
        ui.coverGroup.alpha = if (ui.flow.isVisible) 1f else 1f - value
        ui.trackArtwork.progress = value
        ui.detail.alpha = value
        ui.trackList.translationX = (1f - value) * 18f * ui.root.resources.displayMetrics.density
        ui.searchBar.alpha = 1f - value
        ui.heading.alpha = 1f - value
        ui.message.alpha = 1f - value
        if (!ui.footer.split) ui.info.alpha = 1f - value
        if (!overlay && !targetOpen) {
            ui.detail.isVisible = false
            ui.trackArtwork.clear()
            ui.flow.setTrackNavigation(false)
            if (ui.flow.isShown && !ui.flow.isInTouchMode) ui.flow.requestFocus()
            onReturned()
        }
    }

    fun dispose() {
        generation++
        animator?.cancel()
        animator = null
    }

    private fun animationsEnabled(): Boolean = if (Build.VERSION.SDK_INT >= 26) {
        ValueAnimator.areAnimatorsEnabled()
    } else {
        Settings.Global.getFloat(ui.root.context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
    }
}
