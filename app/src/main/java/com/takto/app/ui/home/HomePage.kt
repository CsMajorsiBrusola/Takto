package com.takto.app.ui.home

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.Configuration
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.text.TextUtils
import android.text.format.DateUtils
import android.view.Gravity
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.doOnLayout
import androidx.core.view.doOnNextLayout
import androidx.core.view.isVisible
import com.takto.app.R
import com.takto.app.TaktoPortraitSeekBar
import com.takto.app.library.Album
import com.takto.app.library.ArtworkPalette
import com.takto.app.library.ArtworkImage
import com.takto.app.library.LibraryAppearance
import com.takto.app.library.LibraryBackgroundStyle
import com.takto.app.library.Track
import com.takto.app.playback.LocalArtwork
import com.takto.app.playback.PlaybackConnection
import com.takto.app.playback.PlaybackState
import com.takto.app.ui.BottomScrollFade
import com.takto.app.ui.MetadataTextView
import com.takto.app.ui.TopScrollScrim
import com.takto.app.ui.pillAnimationsEnabled
import java.text.NumberFormat
import java.util.WeakHashMap
import kotlinx.coroutines.CoroutineScope
import kotlin.math.roundToInt

internal class HomePage(
    context: Context,
    private val artwork: LocalArtwork,
    private val scope: CoroutineScope,
    private val playback: PlaybackConnection,
    showPlayer: () -> Unit,
    openLibrary: () -> Unit,
    private val openCollection: (Album) -> Unit,
    private val playAdded: (List<Track>, Int) -> Unit,
    private val onAddedActions: (View, Track) -> Unit,
    private val openAdded: (List<Track>) -> Unit,
    saved: Bundle?,
    private val onManageLibrary: () -> Unit = openLibrary,
    private val onPlaySuggestion: (Track) -> Unit = {},
) : FrameLayout(context) {
    private val landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    private val compact = landscape && resources.configuration.screenHeightDp < 390
    private val gold = context.getColor(R.color.player_champagne)
    private val ivory = context.getColor(R.color.takto_portrait_primary)
    private val graphite = context.getColor(R.color.player_graphite)
    private val carbon = context.getColor(R.color.takto_portrait_surface)
    private data class AdaptiveCardSurface(
        var color: Int,
        var animator: ValueAnimator? = null,
    )
    private val adaptiveCardSurfaces = WeakHashMap<View, AdaptiveCardSurface>()
    private var adaptiveCardColor = graphite
    private val side = dp(if (compact) 12 else 18)
    private val left = column()
    private val sections = column()
    private val topScrim = TopScrollScrim(context)
    private var topInset = 0
    private var footerClearance = 0
    private var pageActive = true
    private val addedRowBounds = Rect()
    private val addedArtworkPrefetch = dp(58)
    private val scroll = object : ScrollView(context) {
        val edgeFade = BottomScrollFade(this)

        init {
            clipToPadding = false
            isVerticalScrollBarEnabled = false
        }

        override fun dispatchDraw(canvas: Canvas) {
            edgeFade.draw(canvas) { super.dispatchDraw(canvas) }
        }

        override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
            super.onLayout(changed, left, top, right, bottom)
            updateAddedArtworkViewport()
        }

        override fun onScrollChanged(left: Int, top: Int, oldLeft: Int, oldTop: Int) {
            super.onScrollChanged(left, top, oldLeft, oldTop)
            updateAddedArtworkViewport()
        }
    }
    private val greeting = label(if (compact) 20f else 25f, gold, bold = true).apply {
        ViewCompat.setAccessibilityHeading(this, true)
    }
    var onPlaybackPalette: (String, Bitmap) -> Unit = { _, _ -> }
    private val playbackImage = image(25)
    private val card = object : FrameLayout(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val width = MeasureSpec.getSize(widthMeasureSpec)
            val height = if (landscape) MeasureSpec.getSize(heightMeasureSpec)
                else (width / 1.8f).roundToInt().coerceIn(dp(172), dp(320))
            super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY))
        }
    }.apply {
        background = rounded(graphite, 25)
        clipToOutline = true
    }
    private val controls = column()
    private val status = label(9f, gold, true).apply { letterSpacing = .11f }
    private val title = MetadataTextView(context).apply {
        textSize = if (compact) 15f else 17f
        setSingleLine()
        setTextColor(ivory)
        setTypeface(typeface, Typeface.BOLD)
    }
    private val artist = label(12f)
    private val quality = label(10f, gold)
    private val play = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        isClickable = true
        isFocusable = true
        setPadding(dp(6), dp(8), dp(2), dp(8))
        minimumHeight = dp(48)
        background = RippleDrawable(ColorStateList.valueOf(ColorUtils.setAlphaComponent(gold, 0x33)), null, null)
        contentDescription = context.getString(R.string.home_resume)
        addView(ImageView(context).apply {
            setImageResource(R.drawable.ic_player_play)
            imageTintList = ColorStateList.valueOf(gold)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(dp(14), dp(14)))
        addView(TextView(context).apply {
            setText(R.string.home_resume)
            textSize = 13f
            setTextColor(gold)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            includeFontPadding = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(5) })
        setOnClickListener {
            playback.togglePlayback()
        }
    }
    private val seek = TaktoPortraitSeekBar(context, null).apply {
        max = 1000
        contentDescription = context.getString(R.string.home_seek)
        progressDrawable = (AppCompatResources.getDrawable(context, R.drawable.bg_player_seek_track)
            ?.mutate() as? LayerDrawable)?.apply {
            for (index in 0 until numberOfLayers) {
                setLayerHeight(index, dp(3))
                setLayerGravity(index, Gravity.CENTER_VERTICAL or Gravity.FILL_HORIZONTAL)
            }
        }
        thumb = AppCompatResources.getDrawable(context, R.drawable.bg_player_seek_thumb)
        setPadding(dp(4), 0, dp(4), 0)
    }
    private val elapsed = label(10f)
    private val total = label(10f)
    private var seekExpansion = 0f
    private val seekTray = object : FrameLayout(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            setMeasuredDimension(measuredWidth, (measuredHeight * seekExpansion).roundToInt())
        }
    }.apply { isVisible = false }
    private var seekShown = false
    private var seekAnimation: ValueAnimator? = null
    private var seekTickAt = 0L
    private val seekTick = Runnable {
        seekTickAt = 0L
        syncSeekWindow()
    }
    private var seekPlaybackId = saved?.getString("home.seek.media")
    private var seekPlaying = saved?.getBoolean("home.seek.playing") ?: false
    private var seekDeadline = saved?.getLong("home.seek.deadline") ?: 0L
    private val welcome = column().apply {
        gravity = Gravity.CENTER
        addView(label(18f, bold = true).apply { setText(R.string.home_welcome) })
        addView(Button(context).apply {
            setText(R.string.home_open_library)
            isAllCaps = false
            setTextColor(ivory)
            background = rounded(carbon, 20)
            setPadding(dp(18), 0, dp(18), 0)
            setOnClickListener { openLibrary() }
        }, LinearLayout.LayoutParams(-2, dp(48)).apply { topMargin = dp(12) })
    }
    private val firstListenCard = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(12), 0, dp(12), dp(if (compact) 5 else 10))
        addView(column().apply {
            addView(ImageView(context).apply {
                setImageResource(R.drawable.ic_home_headphones)
                alpha = .65f
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(dp(20), dp(20)).apply { bottomMargin = dp(4) })
            addView(label(if (compact) 15f else 17f, ivory, bold = true).apply {
                setText(R.string.home_first_listen)
                setSingleLine(false)
            })
            addView(label(12f, ivory).apply {
                setText(R.string.home_first_listen_subtitle)
                setSingleLine(false)
            })
        }, LinearLayout.LayoutParams(0, -2, 1f))
        addView(ImageButton(context).apply {
            background = AppCompatResources.getDrawable(context, R.drawable.bg_player_play)?.mutate()
            backgroundTintList = ColorStateList.valueOf(gold)
            imageTintList = ColorStateList.valueOf(carbon)
            setImageResource(R.drawable.ic_player_play)
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = context.getString(R.string.home_open_library)
            setOnClickListener { openLibrary() }
        }, LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginStart = dp(6) })
    }
    private val pendingHero = column().apply {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        setPadding(dp(12), 0, dp(12), dp(14))
        addView(placeholder(88, 8, 4))
        addView(placeholder(160, 14, 5), LinearLayout.LayoutParams(dp(160), dp(14)).apply { topMargin = dp(8) })
        addView(placeholder(100, 9, 4), LinearLayout.LayoutParams(dp(100), dp(9)).apply { topMargin = dp(6) })
    }
    private var state = PlaybackState()
    private var track: Track? = null
    private var artId: String? = null
    private var seekMediaId: String? = null
    private var dragging = false
    private var recent: List<Album>? = null
    private var added: List<Track> = emptyList()
    private var rediscover: Album? = null
    private var suggestion: Track? = null
    private var historyLoading: Boolean? = null
    private var historyUnavailable = false
    private var addedLoading: Boolean? = null
    private var addedUnavailable = false
    private var seeAllAdded: Button? = null
    private var addedRows: LinearLayout? = null
    private var addedRowViews = emptyMap<Track, View>()
    private val recentSlot = column()
    private val addedSlot = column()
    private val rediscoverSlot = column()
    private var restoreScroll = saved?.getInt("home.scroll") ?: 0
    private var restoreRecent = saved?.getInt("home.recent.scroll") ?: 0
    private var recentScroll: HorizontalScrollView? = null
    private var pendingRecent: View? = null
    private var pendingRediscover: View? = null
    private var pendingAdded: View? = null
    private var skeletonPulse: ValueAnimator? = null

    init {
        clipChildren = false
        left.addView(greeting, LinearLayout.LayoutParams(-1, -2))
        left.addView(label(12f, ivory).apply { setText(R.string.home_subtitle) })
        left.addView(card, LinearLayout.LayoutParams(-1, if (landscape) 0 else -2, if (landscape) 1f else 0f).apply {
            topMargin = dp(if (compact) 6 else 14)
        })
        installCard(showPlayer)
        sections.addView(recentSlot)
        sections.addView(rediscoverSlot)
        sections.addView(addedSlot)
        if (landscape) {
            val columns = LinearLayout(context)
            columns.addView(left, LinearLayout.LayoutParams(0, -1, 0.46f))
            columns.addView(scroll, LinearLayout.LayoutParams(0, -1, 0.54f))
            scroll.addView(sections)
            addView(columns, LayoutParams(-1, -1))
        } else {
            val body = column()
            body.addView(left)
            body.addView(sections)
            scroll.addView(body)
            addView(scroll, LayoutParams(-1, -1))
        }
        addView(topScrim, LayoutParams(-1, 0, Gravity.TOP))
        setFooterClearance(0)
        setGreeting("", -1)
        renderPlayback(state, loading = true)
    }

    private fun installCard(showPlayer: () -> Unit) {
        card.addView(playbackImage, LayoutParams(-1, -1))
        card.addView(View(context).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0x15000000, 0x58000000, 0xe9000000.toInt()))
        }, LayoutParams(-1, -1))
        card.addView(welcome, LayoutParams(-1, -1))
        card.addView(firstListenCard, LayoutParams(-1, -2, Gravity.BOTTOM))
        card.addView(pendingHero, LayoutParams(-1, -2, Gravity.BOTTOM))
        card.addView(controls, LayoutParams(-1, -2, Gravity.BOTTOM))
        controls.setPadding(dp(12), 0, dp(12), dp(if (compact) 5 else 10))
        val info = column().apply {
            addView(status)
            addView(title)
            addView(artist)
            addView(quality)
            setOnClickListener { showPlayer() }
        }
        controls.addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(info, LinearLayout.LayoutParams(0, -2, 1f))
            addView(play, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(10) })
        })
        seekTray.addView(column().apply {
            addView(seek, LinearLayout.LayoutParams(-1, dp(if (compact) 32 else 40)))
            addView(LinearLayout(context).apply {
                addView(elapsed, LinearLayout.LayoutParams(0, -2, 1f))
                addView(total)
            })
        }, LayoutParams(-1, -2))
        controls.addView(seekTray, LinearLayout.LayoutParams(-1, -2))
        seek.onSeekTouchReset = { seekMediaId = null }
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onStartTrackingTouch(bar: SeekBar) {
                dragging = true
                seekMediaId = state.mediaId
                revealSeek()
            }

            override fun onStopTrackingTouch(bar: SeekBar) {
                seekMediaId?.let { seekTo(it, bar.progress) }
                dragging = false
                seekMediaId = null
                revealSeek()
            }

            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                if (dragging) {
                    if (seekMediaId == state.mediaId) elapsed.text = time(position(progress))
                } else {
                    state.mediaId?.let { seekTo(it, progress) }
                    revealSeek()
                }
            }
        })
    }

    private fun seekTo(id: String, progress: Int) {
        if (id == state.mediaId && state.canSeek) playback.seek(id, position(progress))
    }

    private fun position(progress: Int) = ((duration() ?: 0L) * progress.toDouble() / seek.max).toLong()

    private fun duration() = state.durationMs?.takeIf { it > 0 } ?: track?.durationMs?.takeIf { it > 0 }

    fun show(visible: Boolean, active: Boolean = visible) {
        if (isVisible == visible && pageActive == active) return
        isVisible = visible
        pageActive = active
        if (!visible || !active) resetSeek()
        syncSkeletonPulse()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (isVisible && state.isPlaying) syncSeekWindow()
        syncSkeletonPulse()
    }

    override fun onDetachedFromWindow() {
        resetSeek()
        stopSkeletonPulse()
        adaptiveCardSurfaces.values.forEach { surface ->
            surface.animator?.end()
            surface.animator = null
        }
        super.onDetachedFromWindow()
    }

    fun setAdaptiveCardPalette(palette: ArtworkPalette?, appearance: LibraryAppearance) {
        val next = adaptiveCardColor(palette, appearance)
        if (next == adaptiveCardColor) return
        adaptiveCardColor = next
        val animate = isShown && isAttachedToWindow && isLaidOut && pillAnimationsEnabled()
        for ((view, surface) in adaptiveCardSurfaces) {
            val background = view.background as? GradientDrawable ?: continue
            surface.animator?.cancel()
            surface.animator = null
            if (!animate || surface.color == next) {
                surface.color = next
                background.setColor(next)
                continue
            }
            val start = surface.color
            surface.animator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 300L
                addUpdateListener {
                    surface.color = ColorUtils.blendARGB(start, next, it.animatedValue as Float)
                    background.setColor(surface.color)
                }
                start()
            }
        }
    }

    private fun adaptiveCardColor(palette: ArtworkPalette?, appearance: LibraryAppearance): Int {
        if (palette == null || appearance.style == LibraryBackgroundStyle.CARBON) return graphite
        val source = when (appearance.style) {
            LibraryBackgroundStyle.CARBON -> return graphite
            LibraryBackgroundStyle.DOMINANT_COLOR -> palette.dominant
            LibraryBackgroundStyle.GRADIENT, LibraryBackgroundStyle.AMBIENT_GLOW -> palette.muted
        }
        val scale = minOf(1f, 110f / maxOf(1, Color.red(source), Color.green(source), Color.blue(source)))
        val pigment = Color.rgb(
            (Color.red(source) * scale).roundToInt(),
            (Color.green(source) * scale).roundToInt(),
            (Color.blue(source) * scale).roundToInt(),
        )
        val strength = LibraryAppearance.normalizeIntensity(appearance.intensity) / 100f * .65f
        return ColorUtils.blendARGB(carbon, pigment, strength)
    }

    private fun setAdaptiveCardBackground(view: View, radius: Int) {
        view.background = rounded(adaptiveCardColor, radius)
        adaptiveCardSurfaces[view] = AdaptiveCardSurface(adaptiveCardColor)
    }

    private fun revealSeek(animate: Boolean = true) {
        if (!isVisible || artId == null || !state.isPlaying) return
        seekDeadline = SystemClock.elapsedRealtime() + SEEK_VISIBLE_MS
        syncSeekWindow(animate)
    }

    fun updateSeekPlayback(update: PlaybackState) {
        val id = update.mediaId?.takeUnless { update.hasPlaybackError }
        val playing = id != null && update.isPlaying
        if (playing && (!seekPlaying || id != seekPlaybackId)) {
            seekDeadline = SystemClock.elapsedRealtime() + SEEK_VISIBLE_MS
        } else if (!playing && (id != null || update.isConnected || update.connectionFailed || update.hasPlaybackError)) {
            seekDeadline = 0L
        } else if (!playing && !update.isConnected) {
            // Controller reconnects during recreation. Keep the restored deadline until it reports state.
            return
        }
        seekPlaybackId = id
        seekPlaying = playing
    }

    private fun syncSeekWindow(animate: Boolean = true) {
        if (!isVisible || !pageActive) return
        val remaining = seekDeadline - SystemClock.elapsedRealtime()
        val shouldShow = state.isPlaying && artId != null && (dragging || remaining > 0L)
        setSeekShown(shouldShow, animate)
        if (shouldShow) renderProgress()
        if (shouldShow && !dragging && isAttachedToWindow) {
            val delay = remaining.coerceAtMost(PROGRESS_INTERVAL_MS)
            val tickAt = SystemClock.elapsedRealtime() + delay
            if (seekTickAt == 0L || tickAt < seekTickAt) {
                removeCallbacks(seekTick)
                seekTickAt = tickAt
                postDelayed(seekTick, delay)
            }
        } else stopSeekTick()
    }

    private fun resetSeek() {
        stopSeekTick()
        seekMediaId = null
        dragging = false
        setSeekShown(false, animate = false)
    }

    private fun stopSeekTick() {
        if (seekTickAt == 0L) return
        removeCallbacks(seekTick)
        seekTickAt = 0L
    }

    private fun setSeekShown(shown: Boolean, animate: Boolean = true) {
        if (shown == seekShown && animate) return
        seekShown = shown
        seekAnimation?.cancel()
        seekAnimation = null
        seek.isEnabled = shown && state.canSeek && duration() != null
        seekTray.importantForAccessibility = if (shown) IMPORTANT_FOR_ACCESSIBILITY_AUTO
            else IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        val target = if (shown) 1f else 0f
        if (!animate || !isAttachedToWindow || !card.isLaidOut) {
            applySeekExpansion(target)
            return
        }
        seekAnimation = ValueAnimator.ofFloat(seekExpansion, target).apply {
            duration = 275L
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener { applySeekExpansion(it.animatedValue as Float) }
            start()
        }
    }

    private fun applySeekExpansion(expansion: Float) {
        if (seekExpansion == expansion) return
        seekExpansion = expansion
        seekTray.alpha = expansion
        seekTray.isVisible = expansion > 0f
        seekTray.requestLayout()
    }

    fun setFooterClearance(px: Int) {
        footerClearance = px
        scroll.edgeFade.setClearance(px)
        left.setPadding(side, side + if (landscape) topInset else 0, side, if (landscape) px + dp(8) else 0)
        sections.setPadding(if (landscape) 0 else side, if (landscape) side else 0, side, px + dp(18))
    }

    fun setTopOverlay(inset: Int, color: Int) {
        topScrim.setColor(color)
        if (topInset == inset) return
        topInset = inset
        topScrim.layoutParams = LayoutParams(-1, if (inset > 0) inset + dp(8) else 0, Gravity.TOP)
        scroll.setPadding(0, inset, 0, 0)
        if (landscape) left.setPadding(side, side + inset, side, left.paddingBottom)
    }

    private var access: Boolean? = null
    private val browseLibrary = openLibrary

    fun musicAccess(allowed: Boolean, request: () -> Unit) {
        if (access == allowed) return
        access = allowed
        (welcome.getChildAt(1) as Button).apply {
            setText(if (allowed) R.string.home_open_library else R.string.setup_allow)
            setOnClickListener { if (allowed) browseLibrary() else request() }
        }
        addedSlot.isVisible = allowed
    }

    fun setGreeting(name: String, hour: Int) {
        val format = when (hour) {
            in 5..11 -> R.string.home_morning
            in 12..17 -> R.string.home_afternoon
            in 18..21 -> R.string.home_evening
            in 0..4, in 22..23 -> R.string.home_late
            else -> R.string.home_hello
        }
        val greetingText = if (name.isNotBlank()) context.getString(format, name) else {
            context.getString(when (hour) {
                in 5..11 -> R.string.setup_generic_morning
                in 12..17 -> R.string.setup_generic_afternoon
                in 18..23, in 0..4 -> R.string.setup_generic_evening
                else -> R.string.setup_generic_hello
            })
        }
        updateText(greeting, greetingText)
    }

    fun renderPlayback(
        update: PlaybackState,
        currentTrack: Track? = null,
        loading: Boolean = false,
        firstListen: Boolean = false,
    ) {
        updateSeekPlayback(update)
        state = update
        track = currentTrack
        val id = update.mediaId?.takeUnless { update.hasPlaybackError }
        val available = id != null
        val tappable = available && update.isPlaying
        if (card.isClickable != tappable) {
            card.setOnClickListener(if (tappable) View.OnClickListener { revealSeek() } else null)
            card.isClickable = tappable
            card.isFocusable = tappable
        }
        controls.isVisible = available
        pendingHero.isVisible = !available && loading
        welcome.isVisible = !available && !loading && !firstListen
        firstListenCard.isVisible = !available && !loading && firstListen
        syncSkeletonPulse()
        val previousId = artId
        val songChanged = previousId != id
        if (songChanged) {
            artId = id
            seekMediaId = null
            dragging = false
            if (id == null) {
                playbackImage.clear()
                resetSeek()
            } else playbackImage.bind(scope, 0) { size ->
                artwork.lookup(Uri.parse(id), size).also { result ->
                    if (artId == id) result.bitmap?.let { onPlaybackPalette(id, it) }
                }
            }
        }
        if (!available) return
        updateText(status, context.getString(if (update.isPlaying) R.string.home_now_playing else R.string.home_continue))
        updateText(title, update.title ?: context.getString(R.string.unknown_track))
        updateText(artist, update.artist ?: context.getString(R.string.unknown_artist))
        updateText(quality, audioQuality())
        play.isVisible = !update.willPlay
        play.isEnabled = update.isConnected
        play.alpha = if (update.isConnected) 1f else 0.45f
        seek.isEnabled = seekShown && update.canSeek && duration() != null
        updateText(total, duration()?.let(::time) ?: context.getString(R.string.unknown_duration))
        if (!update.isPlaying) {
            seekMediaId = null
            dragging = false
        }
        syncSeekWindow()
    }

    fun renderProgress() {
        if (dragging || !isVisible || !seekShown || artId == null) return
        val position = (if (state.isPlaying) playback.positionMs(state.mediaId) else state.positionMs)
            .coerceAtLeast(0)
        val duration = duration()
        seek.progress = if (duration == null) 0
            else (position.coerceAtMost(duration).toDouble() / duration * seek.max).roundToInt()
        updateText(elapsed, time(position))
    }

    fun renderCollections(
        recent: List<Album>,
        rediscover: Album?,
        added: List<Track>,
        historyLoading: Boolean = false,
        addedLoading: Boolean = false,
        hasMoreAdded: Boolean = false,
        addedUnavailable: Boolean = false,
        historyUnavailable: Boolean = false,
        suggestedTrack: Track? = null,
    ) {
        val suggestion = suggestedTrack.takeIf { rediscover == null }
        recentSlot.isVisible = recent.isNotEmpty()
        rediscoverSlot.isVisible = rediscover != null || suggestion != null || historyLoading
        val loadingChanged = this.historyLoading != historyLoading
        val historyChanged = loadingChanged || this.historyUnavailable != historyUnavailable
        this.historyLoading = historyLoading
        this.historyUnavailable = historyUnavailable
        if (this.recent != recent || (historyChanged && recent.isEmpty())) {
            this.recent = recent
            pendingRecent = null
            val offset = recentScroll?.scrollX ?: restoreRecent
            recentScroll = if (recent.isNotEmpty()) {
                shelf(recentSlot, R.string.home_recent, 0, recent, offset)
            } else {
                recentSlot.removeAllViews()
                heading(recentSlot, R.string.home_recent, 0)
                if (historyLoading) pendingRecent = pendingShelf() else emptyMessage(recentSlot,
                    if (historyUnavailable) R.string.home_recent_unavailable else R.string.home_recent_empty)
                null
            }
            restoreRecent = if (recentScroll != null) 0 else offset
        }
        if (this.rediscover != rediscover || this.suggestion != suggestion ||
            (loadingChanged && rediscover == null && suggestion == null)) {
            this.rediscover = rediscover
            this.suggestion = suggestion
            pendingRediscover = null
            rediscoverSlot.removeAllViews()
            if (rediscover != null) {
                heading(rediscoverSlot, R.string.home_rediscover, R.string.home_rediscover_subtitle)
                rediscoverSlot.addView(featured(rediscover))
            } else if (suggestion != null) {
                heading(rediscoverSlot, R.string.home_something_to_listen_to, 0)
                rediscoverSlot.addView(featuredSuggestion(suggestion))
            } else if (historyLoading) {
                heading(rediscoverSlot, R.string.home_something_to_listen_to, 0)
                pendingRediscover = pendingRow(rediscoverSlot, 54, 70)
            }
        }
        val addedChanged = this.added != added || (added.isEmpty() &&
            (this.addedLoading != addedLoading || this.addedUnavailable != addedUnavailable))
        if (addedChanged) {
            this.addedLoading = addedLoading
            this.addedUnavailable = addedUnavailable
            this.added = added
            renderAdded()
        }
        seeAllAdded?.isVisible = hasMoreAdded
        syncSkeletonPulse()
        if (restoreScroll > 0 && (recent.isNotEmpty() || rediscover != null || suggestion != null || added.isNotEmpty())) {
            scroll.doOnNextLayout {
                scroll.scrollTo(0, restoreScroll)
                restoreScroll = 0
            }
        }
    }

    fun save(out: Bundle) {
        out.putInt("home.scroll", restoreScroll.takeIf { it > 0 } ?: scroll.scrollY)
        out.putInt("home.recent.scroll", recentScroll?.scrollX ?: restoreRecent)
        out.putString("home.seek.media", seekPlaybackId)
        out.putBoolean("home.seek.playing", seekPlaying)
        out.putLong("home.seek.deadline", seekDeadline)
    }

    private fun heading(host: LinearLayout, title: Int, subtitle: Int) {
        host.addView(label(16f, bold = true).apply {
            setText(title)
            setSingleLine(false)
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })
        if (subtitle != 0) host.addView(label(12f).apply {
            setText(subtitle)
            setSingleLine(false)
        })
    }

    private fun shelf(host: LinearLayout, title: Int, subtitle: Int, albums: List<Album>, offset: Int): HorizontalScrollView? {
        host.removeAllViews()
        if (albums.isEmpty()) return null
        heading(host, title, subtitle)
        val row = LinearLayout(context)
        val size = dp(92)
        val covers = ArrayList<ArtworkImage>(albums.size)
        albums.forEach { album ->
            val cell = column().apply {
                setOnClickListener { openCollection(album) }
                val cover = albumImage(album).apply { setActive(false) }
                covers.add(cover)
                addView(cover, LinearLayout.LayoutParams(size, size))
                addView(label(12f, bold = true).apply { text = albumTitle(album) },
                    LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
                addView(label(11f).apply { text = albumArtist(album) })
            }
            row.addView(cell, LinearLayout.LayoutParams(size, -2).apply { marginEnd = dp(10) })
        }
        return HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            addView(row)
            host.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
            val active = BooleanArray(covers.size)
            fun updateCovers() {
                for (index in covers.indices) {
                    val cell = row.getChildAt(index)
                    val nearViewport = cell.right > scrollX - size && cell.left < scrollX + width + size
                    if (active[index] == nearViewport) continue
                    active[index] = nearViewport
                    covers[index].setActive(nearViewport)
                }
            }
            setOnScrollChangeListener { _, _, _, _, _ -> updateCovers() }
            addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> updateCovers() }
            doOnLayout {
                scrollTo(offset, 0)
                updateCovers()
            }
        }
    }

    private fun renderAdded() {
        if (added.isEmpty()) {
            addedSlot.removeAllViews()
            pendingAdded = null
            seeAllAdded = null
            addedRows = null
            addedRowViews = emptyMap()
            if (addedLoading == true) {
                addedSlot.addView(addedHeading(), LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(6) })
                pendingAdded = column().apply {
                    repeat(MAX_ADDED_ROWS) { pendingRow(this, 42, 58) }
                    addedSlot.addView(this)
                }
            } else {
                heading(addedSlot, R.string.home_recently_added, 0)
                emptyMessage(addedSlot, if (addedUnavailable) R.string.home_added_unavailable else R.string.home_added_empty)
                addedSlot.addView(sectionAction(R.string.home_open_library, onManageLibrary),
                    LinearLayout.LayoutParams(-2, dp(48)))
            }
            return
        }
        val rows = addedRows ?: installAddedRows()
        val next = added.take(MAX_ADDED_ROWS).associateWith { track ->
            addedRowViews[track] ?: addedRow(track) {
                val position = added.indexOf(track)
                if (position >= 0) playAdded(added, position)
            }
        }
        for ((track, row) in addedRowViews) {
            if (track !in next) rows.removeView(row)
        }
        next.values.forEachIndexed { index, row ->
            if (rows.getChildAt(index) !== row) {
                if (row.parent === rows) rows.removeView(row)
                rows.addView(row, index)
            }
        }
        addedRowViews = next
    }

    private fun installAddedRows(): LinearLayout {
        addedSlot.removeAllViews()
        pendingAdded = null
        val header = addedHeading().apply {
            val action = sectionAction(R.string.home_see_all) { openAdded(added) }
            seeAllAdded = action
            addView(action, LinearLayout.LayoutParams(-2, dp(48)))
        }
        addedSlot.addView(header, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        return column().also {
            addedRows = it
            addedSlot.addView(it)
        }
    }

    private fun updateAddedArtworkViewport() {
        val rows = addedRows ?: return
        val first = scroll.scrollY + scroll.paddingTop - addedArtworkPrefetch
        val last = scroll.scrollY + scroll.height - footerClearance + addedArtworkPrefetch
        for (index in 0 until rows.childCount) {
            val row = rows.getChildAt(index) as AddedRow
            addedRowBounds.set(0, 0, row.width, row.height)
            scroll.offsetDescendantRectToMyCoords(row, addedRowBounds)
            row.setArtworkVisible(row.height > 0 && addedRowBounds.bottom > first && addedRowBounds.top < last)
        }
    }

    private fun addedHeading() = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(48)
        addView(label(16f, bold = true).apply {
            setText(R.string.home_recently_added)
            setSingleLine(false)
        }, LinearLayout.LayoutParams(0, -2, 1f))
    }

    private fun sectionAction(title: Int, action: () -> Unit) = Button(context).apply {
        setText(title)
        setTextColor(gold)
        textSize = 12f
        isAllCaps = false
        background = null
        setOnClickListener { action() }
    }

    private fun emptyMessage(host: LinearLayout, message: Int) {
        host.addView(label(12f).apply {
            setSingleLine(false)
            setText(message)
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
    }

    private fun pendingShelf() = LinearLayout(context).apply {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        clipChildren = true
        repeat(4) {
            addView(column().apply {
                addView(placeholder(92, 92, 10))
                addView(placeholder(64, 10, 4), LinearLayout.LayoutParams(dp(64), dp(10)).apply { topMargin = dp(5) })
            }, LinearLayout.LayoutParams(dp(92), -2).apply { marginEnd = dp(10) })
        }
        recentSlot.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
    }

    private fun pendingRow(host: LinearLayout, artworkSize: Int, rowHeight: Int) = LinearLayout(context).apply {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        gravity = Gravity.CENTER_VERTICAL
        setAdaptiveCardBackground(this, 12)
        setPadding(dp(8), 0, dp(8), 0)
        addView(placeholder(artworkSize, artworkSize, 7))
        addView(column().apply {
            addView(placeholder(110, 11, 4))
            addView(placeholder(72, 9, 4), LinearLayout.LayoutParams(dp(72), dp(9)).apply { topMargin = dp(5) })
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(9) })
        host.addView(this, LinearLayout.LayoutParams(-1, dp(rowHeight)).apply { topMargin = dp(5) })
    }

    private fun syncSkeletonPulse() {
        if (!isVisible || !pageActive || !isAttachedToWindow || !pillAnimationsEnabled() ||
            (!pendingHero.isVisible && pendingRecent == null && pendingRediscover == null && pendingAdded == null)
        ) {
            stopSkeletonPulse()
            return
        }
        if (skeletonPulse != null) return
        skeletonPulse = ValueAnimator.ofFloat(0.68f, 1f).apply {
            duration = 850L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            addUpdateListener { applySkeletonAlpha(it.animatedValue as Float) }
            start()
        }
    }

    private fun stopSkeletonPulse() {
        if (skeletonPulse == null) return
        skeletonPulse?.cancel()
        skeletonPulse = null
        applySkeletonAlpha(1f)
    }

    private fun applySkeletonAlpha(alpha: Float) {
        pendingHero.alpha = alpha
        pendingRecent?.alpha = alpha
        pendingRediscover?.alpha = alpha
        pendingAdded?.alpha = alpha
    }

    private fun placeholder(width: Int, height: Int, radius: Int) = View(context).apply {
        layoutParams = LinearLayout.LayoutParams(dp(width), dp(height))
        background = rounded((ivory and 0x00FFFFFF) or 0x22_000000, radius)
    }

    private inner class AddedRow : LinearLayout(this@HomePage.context) {
        val thumbnail = image(7).apply { setActive(false) }
        private var artworkVisible = false

        fun setArtworkVisible(visible: Boolean) {
            if (artworkVisible == visible) return
            artworkVisible = visible
            thumbnail.setActive(visible)
        }
    }

    private fun addedRow(track: Track, onPlay: () -> Unit) = AddedRow().apply {
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(58)
        setAdaptiveCardBackground(this, 12)
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(5) }
        setPadding(dp(8), dp(5), dp(2), dp(5))
        setOnClickListener { onPlay() }
        addView(thumbnail.apply {
            bind(scope, R.drawable.ic_player_cassette) { size -> artwork.lookup(track.uri, size) }
        }, LinearLayout.LayoutParams(dp(42), dp(42)))
        addView(column().apply {
            addView(MetadataTextView(context).apply {
                text = track.metadata.title ?: context.getString(R.string.unknown_track)
                setSingleLine()
                textSize = 13f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(ivory)
            })
            addView(label(11f).apply {
                text = track.metadata.artist ?: context.getString(R.string.unknown_artist)
            })
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(9) })
        val format = if (track.audioFormat == "MPEG audio" &&
            track.metadata.indexed.displayName?.endsWith(".mp3", ignoreCase = true) == true
        ) "MP3" else audioFormat(track)
        addView(label(10f, gold, true).apply {
            text = format ?: "–"
            if (format == null) contentDescription = context.getString(R.string.format_unavailable)
            maxWidth = dp(72)
        }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(6) })
        addView(ImageButton(context).apply {
            background = null
            setImageResource(R.drawable.ic_player_more)
            contentDescription = context.getString(R.string.home_track_actions,
                track.metadata.title ?: context.getString(R.string.unknown_track))
            setOnClickListener { onAddedActions(this, track) }
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
    }

    private fun featured(album: Album) = featuredRow(
        albumImage(album), albumTitle(album), albumArtist(album), action = {
            addView(ImageView(context).apply {
                alpha = .8f
                rotation = if (layoutDirection == View.LAYOUT_DIRECTION_RTL) 90f else -90f
                setImageResource(R.drawable.ic_player_chevron)
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(dp(18), dp(18)))
        },
    ) { openCollection(album) }

    private fun featuredSuggestion(track: Track): LinearLayout {
        val cover = image(10).apply {
            bind(scope, R.drawable.ic_player_cassette) { size -> artwork.lookup(track.uri, size) }
        }
        return featuredRow(cover, track.metadata.title ?: context.getString(R.string.unknown_track),
            track.metadata.artist ?: context.getString(R.string.unknown_artist),
            caption = R.string.home_from_collection,
            action = {
                addView(ImageButton(context).apply {
                    background = AppCompatResources.getDrawable(context, R.drawable.bg_player_play)
                    imageTintList = ColorStateList.valueOf(carbon)
                    setImageResource(R.drawable.ic_player_play)
                    contentDescription = context.getString(R.string.home_play)
                    setOnClickListener { onPlaySuggestion(track) }
                }, LinearLayout.LayoutParams(dp(48), dp(48)))
            },
        ) { onPlaySuggestion(track) }
    }

    private fun featuredRow(
        cover: View,
        title: CharSequence,
        artist: CharSequence,
        caption: Int = 0,
        action: LinearLayout.() -> Unit,
        onClick: () -> Unit,
    ) = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        setAdaptiveCardBackground(this, 15)
        setPadding(dp(8), dp(8), dp(12), dp(8))
        setOnClickListener { onClick() }
        addView(cover, LinearLayout.LayoutParams(dp(54), dp(54)))
        addView(column().apply {
            if (caption != 0) addView(label(9f, gold, true).apply {
                setText(caption)
                letterSpacing = .11f
            })
            addView(label(13f, bold = true).apply { text = title })
            addView(label(11f).apply { text = artist })
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(9) })
        action()
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) }
    }

    private fun albumImage(album: Album) = image(10).apply {
        if (album.liked) {
            setImageResource(R.drawable.song_action_liked)
        } else bind(scope, R.drawable.ic_player_cassette) { size ->
            val cover = album.playlist?.lookup(artwork, size)
            if (cover is LocalArtwork.Result.Loaded) return@bind cover
            for (track in album.tracks.take(4)) {
                val result = artwork.lookup(track.uri, size)
                if (result is LocalArtwork.Result.Loaded) return@bind result
            }
            LocalArtwork.Result.Missing
        }
    }

    private fun audioFormat(track: Track?, fallbackMime: String? = null): String? {
        val mime = track?.metadata?.embedded?.mimeType ?: fallbackMime
        val extension = track?.metadata?.indexed?.displayName?.substringAfterLast('.', "")
        return track?.audioFormat ?: when (mime) {
            "audio/flac", "audio/x-flac" -> "FLAC"
            "audio/mpeg" -> "MP3"
            "audio/mp4a-latm", "audio/aac" -> "AAC"
            "audio/wav", "audio/x-wav", "audio/wave", "audio/vnd.wave" -> "WAV"
            "audio/opus" -> "Opus"
            "audio/vorbis" -> "Vorbis"
            "audio/alac" -> "ALAC"
            else -> extension?.takeIf { it.length in 2..5 }?.uppercase()
                ?: mime?.substringAfter("audio/", "")?.takeIf { it.isNotBlank() }
        }
    }

    private fun audioQuality(): String {
        val rate = state.sampleRate ?: track?.sampleRateHz
        val depth = state.bitDepth ?: track?.bitDepth
        return listOfNotNull(
            audioFormat(track, state.audioMimeType),
            depth?.takeIf { it > 0 }?.let { context.getString(R.string.home_bit_depth, it) },
            rate?.takeIf { it > 0 }?.let {
                context.getString(R.string.home_sample_rate, NumberFormat.getNumberInstance().format(it / 1000.0))
            },
        ).joinToString(" · ").ifEmpty { context.getString(R.string.format_unavailable) }
    }

    private fun albumTitle(album: Album) = album.title ?: context.getString(R.string.unknown_album)
    private fun albumArtist(album: Album) = album.artist ?: context.getString(
        if (album.compilation) R.string.various_artists else R.string.unknown_artist
    )
    private fun time(ms: Long) = DateUtils.formatElapsedTime(ms / 1000)
    private fun updateText(view: TextView, text: String) {
        if (view.text != text) view.text = text
    }
    private fun label(size: Float, color: Int = ivory, bold: Boolean = false) = TextView(context).apply {
        textSize = size
        setTextColor(color)
        setSingleLine()
        ellipsize = TextUtils.TruncateAt.END
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }
    private fun image(radius: Int) = ArtworkImage(context).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        background = rounded(carbon, radius)
        clipToOutline = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private fun column() = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }
    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()

    private companion object {
        const val SEEK_VISIBLE_MS = 2_000L
        const val PROGRESS_INTERVAL_MS = 250L
        const val MAX_ADDED_ROWS = 5
    }
}
