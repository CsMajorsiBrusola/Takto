package com.takto.app

import android.animation.ValueAnimator
import android.content.Context
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.BaseAdapter
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.core.graphics.ColorUtils
import androidx.core.view.doOnNextLayout
import androidx.core.view.doOnLayout
import androidx.core.view.isVisible
import com.takto.app.library.ArtworkPaletteCache
import com.takto.app.playback.LocalArtwork
import com.takto.app.playback.LrcLyrics
import com.takto.app.playback.LyricCue
import com.takto.app.playback.PlaybackConnection
import com.takto.app.playback.PlaybackState
import com.takto.app.ui.pillAnimationsEnabled
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.time.Duration.Companion.milliseconds

internal class NowPlayingLyrics(
    private val context: Context,
    private val playback: PlaybackConnection,
    private val artwork: LocalArtwork,
    private val palettes: ArtworkPaletteCache,
    private val scope: CoroutineScope,
) {
    private val sheet = NowPlayingSheet(context)
    private var document = LrcLyrics.parse(null)
    private var loadedMedia: String? = null
    private var loadedSource: String? = null
    private var cue: LyricCue? = null
    private var following = true
    private var touching = false
    private var draggingSheet = false
    private var scrollAnimation: ValueAnimator? = null
    private val easing = AccelerateDecelerateInterpolator()

    private val song = sheet.label(size = 15f).apply {
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        maxLines = 2
        ellipsize = android.text.TextUtils.TruncateAt.END
    }
    private val artist = sheet.label(size = 13f, color = sheet.secondary)
    private val follow = sheet.pill(R.string.now_lyrics_follow) {
        following = true
        followVisibility()
        lines.doOnNextLayout { if (following && !touching) scrollToActive() }
    }
    private val empty = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        addView(ImageView(context).apply {
            alpha = .65f
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            setImageResource(R.drawable.takto_portrait_lyrics)
        }, LinearLayout.LayoutParams(dp(28), dp(32)))
        addView(sheet.label(context.getText(R.string.now_lyrics_empty), 18f))
        addView(sheet.label(context.getText(R.string.now_lyrics_empty_hint), 13f, sheet.secondary).apply {
            gravity = Gravity.CENTER
        })
    }
    private val lines = NowPlayingList(context, dp(14)).apply {
        divider = null
        setPadding(0, dp(8), 0, dp(30))
        clipToPadding = false
        setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    touching = true
                    cancelScroll()
                }
                MotionEvent.ACTION_UP -> {
                    touching = false
                    view.performClick()
                }
                MotionEvent.ACTION_CANCEL -> touching = false
            }
            false
        }
        setOnScrollListener(object : AbsListViewListener() {
            override fun onScrollStateChanged(view: android.widget.AbsListView?, state: Int) {
                if (state == android.widget.AbsListView.OnScrollListener.SCROLL_STATE_TOUCH_SCROLL) {
                    cancelScroll()
                    following = false
                    followVisibility()
                }
            }
        })
    }
    private val adapter: BaseAdapter = object : BaseAdapter() {
        override fun getCount(): Int = document.lines.size
        override fun getItem(position: Int) = document.lines[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun isEnabled(position: Int) = getItem(position).positionMs != null
        override fun areAllItemsEnabled() = false

        override fun getView(position: Int, recycled: View?, parent: ViewGroup): View {
            val row = recycled as? LyricRow ?: LyricRow()
            row.text = getItem(position).text
            row.emphasize(emphasis(position, cue), animate = false)
            return row
        }
    }

    fun show(): android.app.Dialog {
        val body = sheet.body
        val heading = sheet.label(context.getText(R.string.now_lyrics), 20f).apply {
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        body.addView(heading)
        body.addView(song)
        body.addView(artist)
        sheet.addDragTarget(heading)
        sheet.addDragTarget(song)
        sheet.addDragTarget(artist)
        sheet.setScrollTarget(lines)
        sheet.onDragChanged { dragging ->
            draggingSheet = dragging
            if (dragging) cancelScroll()
            else if (following && !touching) lines.doOnLayout {
                if (following && !touching && !draggingSheet && lines.isAttachedToWindow) scrollToActive()
            }
        }
        follow.isVisible = false
        body.addView(follow, LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.END })
        body.addView(lines, LinearLayout.LayoutParams(-1, 0, 1f))
        body.addView(empty, LinearLayout.LayoutParams(-1, 0, 1f))
        lines.adapter = adapter
        lines.setOnItemClickListener { _, _, position, _ ->
            document.lines.getOrNull(position)?.positionMs?.let { target ->
                following = true
                followVisibility()
                seekTo(loadedMedia, target)
            }
        }
        val panel = sheet.show()
        val surfaceJob = scope.launch {
            playback.state.map { it.mediaId }.distinctUntilChanged().collectLatest { updateSurface(it) }
        }
        val lyricsJob = scope.launch {
            playback.state.map { it.mediaId to it.lyrics }.distinctUntilChanged()
                .collectLatest { (mediaId, source) ->
                    cancelScroll()
                    if (loadedMedia != mediaId || loadedSource != source) {
                        lines.isVisible = false
                        follow.isVisible = false
                    }
                    val parsed = playback.lyricsCache.load(mediaId, source)
                    if (loadedMedia != mediaId) following = true
                    loadedMedia = mediaId
                    loadedSource = source
                    cue = null
                    document = parsed
                    lines.isVisible = document.lines.isNotEmpty()
                    empty.isVisible = !lines.isVisible
                    adapter.notifyDataSetChanged()
                    lines.setSelection(0)
                    followVisibility()
                    syncPosition(playback.state.value, reposition = true)
                    if (document.synchronized) {
                        playback.state.map { it.isPlaying }.distinctUntilChanged().collectLatest { playing ->
                            while (playing) {
                                syncPosition(playback.state.value)
                                delay(50.milliseconds)
                            }
                        }
                    }
                }
        }
        val controlsJob = scope.launch {
            playback.state.collect { state ->
                renderTrack(state)
                syncPosition(state)
            }
        }
        val seekJob = scope.launch {
            playback.positionRevision.collect { syncPosition(playback.state.value, reposition = true) }
        }
        panel.setOnDismissListener {
            lyricsJob.cancel()
            controlsJob.cancel()
            seekJob.cancel()
            cancelScroll()
            for (index in 0 until lines.childCount) {
                (lines.getChildAt(index) as? LyricRow)?.endAnimation()
            }
            surfaceJob.cancel()
        }
        return panel
    }

    private suspend fun updateSurface(id: String?) {
        sheet.updateArtworkSurface(id, artwork, palettes)
    }

    private fun seekTo(id: String?, position: Long) {
        val state = playback.state.value
        if (id == null || id != state.mediaId || !state.canSeek) return
        val bounded = position.coerceIn(0L, state.durationMs ?: return)
        playback.seek(id, bounded)
        syncPosition(playback.state.value, reposition = true)
    }

    private fun renderTrack(state: PlaybackState) {
        sheet.postedLabel(song, state.title ?: context.getText(R.string.unknown_track))
        sheet.postedLabel(artist, state.artist.orEmpty())
    }

    private var lastScrolledIndex: Int = -1
    private var lastActiveCue: LyricCue? = null

    private fun syncPosition(state: PlaybackState, reposition: Boolean = false) {
        if (!document.synchronized || loadedMedia != state.mediaId || loadedSource != state.lyrics) return

        val positionMs = playback.positionMs(state.mediaId)
        val rawCue = document.cueAt(positionMs)
        val firstTimestamp = document.lines.firstOrNull()?.positionMs

        // Keep the last active cue across brief null gaps once playback is past the first lyric line,
        // so the highlight doesn't vanish mid-song.
        val next = when {
            rawCue != null -> rawCue
            firstTimestamp != null && positionMs >= firstTimestamp -> lastActiveCue
            else -> null
        }
        if (rawCue != null) {
            lastActiveCue = rawCue
        } else if (firstTimestamp == null || positionMs < firstTimestamp) {
            lastActiveCue = null
        }

        val previous = cue
        if (previous == next && !reposition) return
        cue = next

        val previousIndex = previous?.lineIndex ?: -1
        val nextIndex = next?.lineIndex ?: -1
        val adjacent = previousIndex < 0 || nextIndex == previousIndex + 1
        val animate = !reposition && lines.pillAnimationsEnabled()

        for (child in 0 until lines.childCount) {
            val index = lines.firstVisiblePosition + child
            val target = emphasis(index, next)
            if (target != emphasis(index, previous) || reposition) {
                (lines.getChildAt(child) as? LyricRow)?.emphasize(target, animate)
            }
        }

        if (following && !touching && !draggingSheet) {
            if (nextIndex >= 0) {
                // Avoid re-triggering the same scroll tween on 50ms ticks.
                if (reposition || nextIndex != lastScrolledIndex || scrollAnimation?.isRunning != true) {
                    scrollToActive(animate && adjacent)
                }
            } else {
                cancelScroll()
                lastScrolledIndex = -1
                if (reposition && next == null) lines.setSelection(0)
            }
        }
    }

    private fun scrollToActive(animate: Boolean = lines.pillAnimationsEnabled()) {
        val index = cue?.lineIndex ?: return
        if (index < 0) return

        if (lines.height == 0) {
            lines.doOnNextLayout {
                if (following && !touching && !draggingSheet && lines.isAttachedToWindow &&
                    lines.height > 0 && cue?.lineIndex == index
                ) {
                    scrollToActive(animate = false)
                }
            }
            return
        }

        val inset = (lines.height * .23f).toInt()
        val firstVisible = lines.firstVisiblePosition
        val lastVisibleExclusive = firstVisible + lines.childCount
        val row = if (index in firstVisible until lastVisibleExclusive) {
            lines.getChildAt(index - firstVisible)
        } else {
            null
        }
        val distance = row?.top?.minus(lines.paddingTop + inset)

        // If off-screen, jumping far, or animation is disabled, snap cleanly without stacking tweens.
        if (!animate || row == null || distance == null || abs(distance) > lines.height / 2) {
            cancelScroll()
            lastScrolledIndex = index
            lines.setSelectionFromTop(index, inset)
            return
        }

        if (distance == 0) {
            lastScrolledIndex = index
            return
        }

        // If already animating toward this exact line, let the current animator finish.
        if (lastScrolledIndex == index && scrollAnimation?.isRunning == true) return

        cancelScroll()
        lastScrolledIndex = index
        var moved = 0
        scrollAnimation = ValueAnimator.ofInt(0, distance).apply {
            interpolator = easing
            duration = (300L + abs(distance)).coerceAtMost(400L)
            addUpdateListener { anim ->
                if (!lines.isAttachedToWindow || !following || touching || draggingSheet) {
                    anim.cancel()
                    return@addUpdateListener
                }
                val offset = anim.animatedValue as Int
                lines.scrollListBy(offset - moved)
                moved = offset
            }
            start()
        }
    }

    private fun cancelScroll() {
        scrollAnimation?.cancel()
        scrollAnimation = null
    }

    private fun followVisibility() {
        follow.isVisible = document.synchronized && !following
    }

    private fun emphasis(index: Int, cue: LyricCue?): Float {
        if (!document.synchronized) return 1f
        if (cue == null) return .74f
        if (index == cue.lineIndex) return 1f
        val time = document.lines.getOrNull(index)?.positionMs
        return if (time == null || time <= cue.positionMs) .48f else .74f
    }

    private inner class LyricRow : androidx.appcompat.widget.AppCompatTextView(context) {
        private var animation: ValueAnimator? = null

        init {
            textSize = if (sheet.landscape) 20f else 23f
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), dp(4), dp(10))
            setLineSpacing(dp(3).toFloat(), 1f)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }

        fun emphasize(target: Float, animate: Boolean) {
            endAnimation()
            val targetColor = ColorUtils.blendARGB(sheet.ivory, sheet.secondary, (1f - target) * .35f)
            if (!animate || alpha == target) {
                alpha = target
                setTextColor(targetColor)
                return
            }

            val fromAlpha = alpha
            val fromColor = currentTextColor
            animation = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 210
                interpolator = easing
                addUpdateListener {
                    val fraction = it.animatedValue as Float
                    alpha = fromAlpha + (target - fromAlpha) * fraction
                    setTextColor(ColorUtils.blendARGB(fromColor, targetColor, fraction))
                }
                start()
            }
        }

        fun endAnimation() {
            animation?.cancel()
            animation = null
        }

        override fun onDetachedFromWindow() {
            endAnimation()
            super.onDetachedFromWindow()
        }
    }

    private fun dp(value: Int) = sheet.dp(value)

    private abstract class AbsListViewListener : android.widget.AbsListView.OnScrollListener {
        override fun onScroll(view: android.widget.AbsListView?, first: Int, visible: Int, total: Int) = Unit
    }
}
