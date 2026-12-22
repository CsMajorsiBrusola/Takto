package com.takto.app.library

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.Configuration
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
    private val trackColumn by lazy { detail.getChildAt(1) as TrackEdgeColumn }
    private val cassette by lazy { findViewById<View>(R.id.track_cassette) }
    private val caption by lazy { findViewById<View>(R.id.track_caption) }
    private val below by lazy { findViewById<LinearLayout>(R.id.track_below_cassette) }
    private val selection by lazy { findViewById<TrackSelectionLayout>(R.id.track_selection) }
    private val rail by lazy { findViewById<TrackRail>(R.id.track_list) }
    private val railBounds = Rect()
    private var footerOverlap = 0
    private var extendBrowse = false

    fun setTopEdge(top: Int, color: Int) {
        ((browse as FrameLayout).getChildAt(0) as BrowseEdgeColumn).setTopEdge(top, color)
        trackColumn.setTopEdge(top, artwork.surfaceColor)
    }

    fun setFooterOverlap(pixels: Int, extendBrowse: Boolean) {
        if (footerOverlap == pixels && this.extendBrowse == extendBrowse) return
        footerOverlap = pixels
        this.extendBrowse = extendBrowse
        requestLayout()
    }

    override fun onFinishInflate() {
        super.onFinishInflate()
        artwork.onSurfaceColorChanged = trackColumn::setScrimColor
        rail.onHeroScroll = {
            artwork.scrollOffsetPx = it.coerceAtMost(artwork.heroBottom + artwork.insetTopPx)
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val height = MeasureSpec.getSize(heightMeasureSpec)
        val fullWidth = MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY)
        val fullHeight = MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY)
        val browseHeight = if (extendBrowse) height else (height - footerOverlap).coerceAtLeast(0)
        browse.measure(fullWidth, MeasureSpec.makeMeasureSpec(browseHeight, MeasureSpec.EXACTLY))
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
        browse.layout(0, 0, width, browse.measuredHeight)
        if (detail.visibility != GONE) {
            detail.layout(0, 0, width, height)
            railBounds.set(0, 0, rail.width, rail.height)
            detail.offsetDescendantRectToMyCoords(rail, railBounds)
            artwork.heroBottom = railBounds.top + selection.headerClearance + selection.artworkSpace
            artwork.heroRight = if (selection.wide) railBounds.left else width
            rail.publishHeroOffset()
        }
        if (cassette.visibility != GONE) cassette.layout(0, 0, width, height)
    }

    private fun placeCaption() {
        if (caption.parent === below) return
        (caption.parent as ViewGroup).removeView(caption)
        below.addView(caption, 0, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT,
            LayoutParams.WRAP_CONTENT))
    }

}

internal class TrackPickerHeader(context: Context, attrs: AttributeSet) : FrameLayout(context, attrs) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val caption = findViewById<View>(R.id.track_caption)
        if (caption != null) {
            val gap = (8 * resources.displayMetrics.density).roundToInt()
            val back = findViewById<View>(R.id.track_back)
            val side = back.layoutParams.width + gap
            val margins = caption.layoutParams as LayoutParams
            margins.marginStart = side
            margins.marginEnd = side
            margins.resolveLayoutDirection(layoutDirection)
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }
}

internal class TrackSelectionLayout(context: Context, attrs: AttributeSet) : FrameLayout(context, attrs) {
    init {
        clipChildren = false
        clipToPadding = false
    }

    var wide = false
    var headerClearance = 0
    private val anchor by lazy { findViewById<View>(R.id.track_anchor) }
    private val below by lazy { findViewById<LinearLayout>(R.id.track_below_cassette) }
    private val rail by lazy { findViewById<TrackRail>(R.id.track_list) }
    private val empty by lazy { findViewById<View>(R.id.track_empty) }
    private val options by lazy { findViewById<View>(R.id.track_actions) }
    private val caption by lazy { below.findViewById<View>(R.id.track_caption) }
    private val actions by lazy { below.findViewById<LinearLayout>(R.id.track_primary_actions) }
    private var sideBySideControls: Boolean? = null
    private var gap = 0
    var artworkSpace = 0
        private set

    override fun dispatchDraw(canvas: Canvas) {
        canvas.withSave {
            clipRect(0, 0, width, height)
            super.dispatchDraw(this)
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val height = MeasureSpec.getSize(heightMeasureSpec)
        val contentWidth = (width - paddingLeft - paddingRight).coerceAtLeast(0)
        val contentHeight = (height - paddingTop - paddingBottom).coerceAtLeast(0)
        val visibleHeight = (contentHeight - headerClearance - rail.footerClearance).coerceAtLeast(0)
        val expandedLandscape = wide && resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val leftWidth = when {
            expandedLandscape -> contentWidth / 2
            wide -> (contentWidth * .43f).roundToInt()
            else -> contentWidth
        }
        gap = dp(if (wide) 12 else 8).coerceAtMost(if (wide) contentWidth - leftWidth else visibleHeight)
        val railWidth = if (wide) contentWidth - leftWidth - gap else contentWidth
        val controlThreshold = dp((350 * resources.configuration.fontScale.coerceAtLeast(1f)).roundToInt())
        val sideBySide = expandedLandscape && leftWidth >= controlThreshold
        arrangeControls(sideBySide)
        val actionWidth = (leftWidth - dp(20)).coerceAtLeast(0).coerceAtMost(dp(if (sideBySide) 480 else 340))
        val target = if (wide) this else rail.artworkHeader
        if (below.parent !== target) {
            (below.parent as ViewGroup).removeView(below)
            target.addView(below, LayoutParams(actionWidth, LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
        }
        (below.layoutParams as LayoutParams).apply {
            this.width = actionWidth
            bottomMargin = if (wide) 0 else dp(24)
        }
        below.measure(exact(actionWidth), atMost(visibleHeight))
        val room = (visibleHeight - below.measuredHeight).coerceAtLeast(0)
        artworkSpace = when {
            expandedLandscape -> minOf(room, leftWidth)
            wide -> minOf(room, dp(220))
            else -> minOf(dp(232), (room * .52f).roundToInt(), (room - dp(68) - dp(24)).coerceAtLeast(0))
        }
        anchor.measure(exact(leftWidth), exact(artworkSpace))
        rail.setFocusAxis(null)
        rail.headerClearance = headerClearance
        rail.setHeroHeight(if (wide) 0 else artworkSpace + below.measuredHeight + dp(24))
        rail.measure(exact(railWidth), exact(contentHeight))
        if (empty.isVisible) empty.measure(atMost(railWidth), atMost(visibleHeight))
        if (options.isVisible) {
            val size = dp(48).coerceAtMost(minOf(leftWidth, visibleHeight))
            options.measure(exact(size), exact(size))
        }
        setMeasuredDimension(width, height)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val x = paddingLeft
        val y = paddingTop
        place(anchor, x, y + headerClearance)
        if (wide) place(below, x + (anchor.measuredWidth - below.measuredWidth) / 2, anchor.bottom)
        val railX = if (wide) anchor.right + gap else x
        val railY = y
        place(rail, railX, railY)
        if (empty.isVisible) place(empty, railX + (rail.width - empty.measuredWidth) / 2,
            if (wide) railY + (rail.height - rail.footerClearance - empty.measuredHeight).coerceAtLeast(0) / 2
            else (railY + headerClearance + rail.artworkHeader.layoutParams.height + dp(8))
                .coerceAtMost((height - rail.footerClearance - empty.measuredHeight).coerceAtLeast(0)))
        if (options.isVisible) place(options, anchor.right - options.measuredWidth, y + headerClearance)
    }

    private fun arrangeControls(sideBySide: Boolean) {
        if (sideBySideControls == sideBySide) return
        sideBySideControls = sideBySide
        below.orientation = if (sideBySide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        below.gravity = Gravity.CENTER_VERTICAL
        caption.layoutParams = if (sideBySide) {
            LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        } else {
            LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        }
        actions.orientation = if (sideBySide) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        actions.layoutParams = LinearLayout.LayoutParams(
            if (sideBySide) dp(116) else LayoutParams.MATCH_PARENT,
            if (sideBySide) LayoutParams.WRAP_CONTENT else dp(44),
        ).apply {
            if (sideBySide) marginStart = dp(12) else topMargin = dp(20)
        }
        for (index in 0 until actions.childCount) {
            val button = actions.getChildAt(index)
            button.layoutParams = if (sideBySide) {
                LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(44)).apply {
                    if (index > 0) topMargin = dp(6)
                }
            } else {
                LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply {
                    marginStart = dp(2)
                    marginEnd = dp(2)
                }
            }
        }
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
        // The edge-to-edge track surface is painted behind both siblings.
        ui.browse.alpha = if (value == 1f) 0f else 1f
        ui.detail.alpha = value
        // LibrarySurfaceLayout draws the backdrop using detail.alpha. An alpha change on
        // the child alone can reuse the parent's cached drawing until the next scroll.
        ui.root.invalidate()
        ui.trackList.translationX = (1f - value) * 18f * ui.root.resources.displayMetrics.density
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
