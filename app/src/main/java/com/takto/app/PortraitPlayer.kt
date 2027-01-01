package com.takto.app

import android.animation.ValueAnimator
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Build
import android.text.SpannableString
import android.text.Spanned
import android.text.style.TypefaceSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.net.toUri
import androidx.core.view.isVisible
import androidx.constraintlayout.widget.ConstraintSet
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.Player
import com.takto.app.databinding.ScreenPlayerBinding
import com.takto.app.playback.LocalArtwork
import com.takto.app.playback.PlaybackConnection
import com.takto.app.playback.PlaybackState
import com.takto.app.library.ArtworkPaletteCache
import com.takto.app.library.ArtworkPalette
import com.takto.app.library.isArtworkRegionBright
import com.takto.app.library.Track
import com.takto.app.library.LibraryAppearancePreferences
import com.takto.app.library.LibraryBackgroundStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import androidx.core.graphics.drawable.toDrawable

internal class PortraitPlayer(
    private val binding: ScreenPlayerBinding,
    private val playback: PlaybackConnection,
    private val artwork: LocalArtwork,
    private val liked: (String) -> Boolean = { false },
    private val toggleLike: (String) -> Unit = {},
    private val songActions: (String) -> List<NowPlayingAction> = { emptyList() },
    private val paletteCache: ArtworkPaletteCache = ArtworkPaletteCache(),
    private val indexedTrack: (String) -> Track? = { null },
    private val queueSourceName: (String?, String?) -> String = { _, album -> album.orEmpty() },
    close: () -> Unit,
) : PlayerPresenter {
    private data class ArtworkRequest(val mediaId: String, val width: Int)
    private data class SeekGesture(val mediaId: String, val durationMs: Long)

    private val context = binding.root.context
    private val style = PlayerStyle(context)
    private val appearance = LibraryAppearancePreferences(context)
    private val landscape = context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    private var immersive = false
    private val panels = NowPlayingPanels(context, playback, artwork, paletteCache, queueSourceName) { binding.root.findViewTreeLifecycleOwner()?.lifecycleScope }
    private val audio = NowPlayingAudio(context, binding.audioOutput, binding.outputName, binding.mediaVolume)
    private val artworkRequest = MutableStateFlow<ArtworkRequest?>(null)
    private val rateFormat = NumberFormat.getNumberInstance().apply { maximumFractionDigits = 3 }
    private val primary = ContextCompat.getColor(context, R.color.takto_portrait_primary)
    private val secondary = ContextCompat.getColor(context, R.color.takto_portrait_secondary)
    private val graphite = ContextCompat.getColor(context, R.color.player_graphite)
    private val champagne = ContextCompat.getColor(context, R.color.player_champagne)
    private val carbon = AppThemeSettings.surfaceColor(context)
    private val gradient = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(carbon, carbon))
    private val backdrop = NowPlayingBackdrop(gradient, landscape)
    private val classicConstraints = ConstraintSet()
    private var styleApplied = false
    private var transportAccent = Color.WHITE
    private var landscapeGuide = View.NO_ID
    private var backgroundStyle = LibraryBackgroundStyle.CARBON
    private var gradientColor = carbon
    private var gradientTarget = carbon
    private var gradientEnd = carbon
    private var gradientEndTarget = carbon
    private var gradientAnimation: ValueAnimator? = null
    private var popup: PopupWindow? = null
    private var detailsJob: Job? = null
    private var sourceMime: String? = null
    private var state = PlaybackState()
    private var seekGesture: SeekGesture? = null
    private var touchSeeking = false
    private var visible = false
    private var active = true
    private var disposed = false
    private val resizeAfterLayout = Runnable { resizeArtwork() }
    private val resize = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
        binding.root.removeCallbacks(resizeAfterLayout)
        binding.root.post(resizeAfterLayout)
    }

    init {
        with(binding) {
            root.background = gradient
            artworkFrame.clipToOutline = true
            closePlayer.setOnClickListener { close() }
            playPause.setOnClickListener { playback.togglePlayback() }
            previousTrack.setOnClickListener { playback.previous() }
            nextTrack.setOnClickListener { playback.next() }
            shuffle.setOnClickListener { playback.toggleShuffle() }
            repeat.setOnClickListener { playback.cycleRepeat() }
            playerOptions.setOnClickListener { showOptions() }
            audioInfo.setOnClickListener { showAudioDetails() }
            immersiveQuality.setOnClickListener { showAudioDetails() }
            queue.setOnClickListener { panels.queue() }
            lyrics.setOnClickListener { panels.lyrics() }
            taktoPortraitAlbum.ellipsize = android.text.TextUtils.TruncateAt.MARQUEE
            taktoPortraitAlbum.isSingleLine = true
            taktoPortraitAlbum.isSelected = true
            seekBar.setOnSeekBarChangeListener(seekListener)
            seekBar.onSeekTouchReset = {
                seekGesture = null
                touchSeeking = false
            }

            root.addOnLayoutChangeListener(resize)
            playerContent.addOnLayoutChangeListener(resize)
            if (landscape) configureLandscape()
            classicConstraints.clone(playerContent)
            applyStyle()
        }
    }

    override fun setVisible(show: Boolean) {
        if (disposed) return
        visible = show
        binding.root.isVisible = show
        audio.setActive(show && active)
        if (show) {
            applyStyle()
            animateBackground(state.mediaId?.let { paletteCache.cached("home:$it")?.palette }, force = true)
            resizeArtwork()
        } else clearTransientState()
        updateArtworkRequest()
    }

    override fun setActive(active: Boolean) {
        if (disposed) return
        this.active = active
        audio.setActive(active && visible)
        if (active) renderProgress() else clearTransientState()
        updateArtworkRequest()
    }

    override fun render(update: PlaybackState) = with(binding) {
        if (disposed) return@with
        val previous = state
        val trackChanged = update.mediaId != previous.mediaId
        if (trackChanged) {
            trackTitle.restart()
            trackArtist.restart()
            popup?.dismiss()
            sourceMime = null
            if (update.mediaId == null) {
                backdrop.setArtwork(null)
                albumArtwork.setImageDrawable(null)
                albumArtwork.isVisible = false
                artworkFallback.isVisible = true
                updateHeaderContrast(null)
                transportAccent = Color.WHITE
                tintTransport()
            }
            val cached = update.mediaId?.let { paletteCache.cached("home:$it") }
            if ((!immersive && cached != null) || update.mediaId == null) animateBackground(cached?.palette)
        }
        state = update
        val album = update.albumTitle?.trim()?.takeUnless {
            it.isEmpty() || it.equals("<unknown>", ignoreCase = true) ||
                it.equals("unknown", ignoreCase = true) || it.equals("unknown album", ignoreCase = true)
        } ?: context.getString(R.string.takto_portrait_songs)
        if (taktoPortraitAlbum.text != album) {
            taktoPortraitAlbum.text = album
            taktoPortraitAlbum.contentDescription = album
        }
        if (seekGesture != currentSeekTarget()) seekGesture = null
        updateArtworkRequest()

        val hasTrack = update.mediaId != null
        val title = update.title ?: context.getString(
            if (hasTrack) R.string.unknown_track else R.string.takto_portrait_no_track
        )
        val titleChanged = trackTitle.text != title
        if (titleChanged) trackTitle.text = title
        val artist = update.artist ?: context.getString(
            if (hasTrack) R.string.unknown_artist else R.string.takto_portrait_empty_artist
        )
        val artistChanged = trackArtist.text != artist
        if (artistChanged) trackArtist.text = artist
        if (hasTrack && (trackChanged || titleChanged || artistChanged)) {
            logMetadata {
                "player id=${update.mediaId} displayedTitle=${trackTitle.text} displayedArtist=${trackArtist.text}"
            }
        }
        renderAudioSummary()
        val error = when {
            update.hasPlaybackError -> R.string.playback_error
            update.connectionFailed -> R.string.playback_connection_error
            else -> null
        }
        playerStatus.isVisible = error != null
        if (error != null) playerStatus.setText(error)

        playPause.isEnabled = hasTrack && update.isConnected
        playPause.setImageResource(if (immersive) {
            if (update.willPlay) R.drawable.immersive_pause else R.drawable.immersive_play
        } else if (update.willPlay) R.drawable.takto_portrait_pause_icon else R.drawable.takto_portrait_play_icon)
        playPause.contentDescription = context.getString(if (update.willPlay) R.string.pause else R.string.play)
        previousTrack.setControlState(update.canSkipPrevious)
        nextTrack.setControlState(update.canSkipNext)
        shuffle.setControlState(hasTrack && update.canShuffle, update.shuffleEnabled)
        shuffle.contentDescription = context.getString(if (update.shuffleEnabled) R.string.shuffle_on else R.string.shuffle_off)
        repeat.setControlState(hasTrack && update.canRepeat, update.repeatMode != Player.REPEAT_MODE_OFF)
        repeat.setImageResource(
            if (update.repeatMode == Player.REPEAT_MODE_ONE) {
                R.drawable.takto_portrait_repeat_one
            } else {
                R.drawable.takto_portrait_repeat
            }
        )
        repeat.contentDescription = context.getString(
            when (update.repeatMode) {
                Player.REPEAT_MODE_ONE -> R.string.repeat_one
                Player.REPEAT_MODE_ALL -> R.string.repeat_all
                else -> R.string.repeat_off
            }
        )
        seekBar.isEnabled = update.canSeek && update.durationMs?.let { it > 0L } == true
        val duration = update.durationMs?.takeIf { it > 0 }?.let(::formatTime)
            ?: context.getString(R.string.unknown_duration)
        if (totalTime.text != duration) totalTime.text = duration
        renderProgress()
    }

    override fun renderProgress() = with(binding) {
        if (!visible || !active || disposed || seekGesture != null) return@with
        val position = playback.positionMs(state.mediaId)
        val duration = state.durationMs
        seekBar.progress = if (duration != null && duration > 0) {
            ((position.coerceIn(0, duration).toDouble() / duration) * seekBar.max).roundToInt()
        } else {
            0
        }
        showElapsed(position)
    }

    override suspend fun collectArtwork() {
        artworkRequest.collectLatest { request ->
            if (request == null) return@collectLatest
            val uri = request.mediaId.toUri()
            val bitmap = artwork.load(uri, request.width)
            val palette = bitmap?.let { paletteCache.palette(it, "home:${request.mediaId}") }
            val mime = withContext(Dispatchers.IO) {
                runCatching { context.contentResolver.getType(uri) }.getOrNull()
            }
            if (visible && active && !disposed && artworkRequest.value == request &&
                state.mediaId == request.mediaId && playback.state.value.mediaId == request.mediaId
            ) {
                binding.albumArtwork.setImageBitmap(bitmap)
                backdrop.setArtwork(bitmap)
                binding.albumArtwork.isVisible = bitmap != null
                binding.artworkFallback.isVisible = bitmap == null
                updateHeaderContrast(bitmap)
                animateBackground(palette)
                transportAccent = accentFrom(palette?.strong)
                tintTransport()
                sourceMime = mime
                renderAudioSummary()
            }
        }
    }

    override fun dispose() {
        if (disposed) return
        disposed = true
        clearTransientState()
        artworkRequest.value = null
        with(binding) {
            root.removeOnLayoutChangeListener(resize)
            playerContent.removeOnLayoutChangeListener(resize)
            root.removeCallbacks(resizeAfterLayout)
            seekBar.setOnSeekBarChangeListener(null)
            seekBar.onSeekTouchReset = null
            listOf(closePlayer, playPause, previousTrack, nextTrack, shuffle, repeat,
                playerOptions, audioInfo, immersiveQuality, lyrics, queue).forEach { it.setOnClickListener(null) }
            albumArtwork.setImageDrawable(null)
        }
    }

    private val seekListener: SeekBar.OnSeekBarChangeListener
        get() = object : SeekBar.OnSeekBarChangeListener {
            override fun onStartTrackingTouch(seekBar: SeekBar) {
                touchSeeking = true
                seekGesture = currentSeekTarget()
            }

            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                val gesture = seekGesture
                val target = (if (touchSeeking) gesture else currentSeekTarget()) ?: return
                if (target != currentSeekTarget()) return
                val position = target.position(progress, seekBar.max)
                showElapsed(position)
                if (!touchSeeking) playback.seek(target.mediaId, position)
            }

            override fun onStopTrackingTouch(seekBar: SeekBar) {
                val target = seekGesture
                seekGesture = null
                touchSeeking = false
                if (target != null && target == currentSeekTarget()) {
                    playback.seek(target.mediaId, target.position(seekBar.progress, seekBar.max))
                }
                renderProgress()
            }
        }

    private fun SeekGesture.position(progress: Int, max: Int): Long =
        (durationMs * (progress.toDouble() / max)).roundToLong()

    private fun currentSeekTarget(): SeekGesture? {
        if (!visible || !active || disposed || !state.canSeek) return null
        val mediaId = state.mediaId ?: return null
        val duration = state.durationMs?.takeIf { it > 0 } ?: return null
        return SeekGesture(mediaId, duration)
    }

    fun onInsetsChanged() {
        binding.root.removeCallbacks(resizeAfterLayout)
        binding.root.post(resizeAfterLayout)
    }

    private fun resizeArtwork() = with(binding) {
        if (disposed || !visible || root.width <= 0 || root.height <= 0) return@with
        val safeWidth = (root.width - root.paddingLeft - root.paddingRight).coerceAtLeast(1)
        val contentWidth = if (landscape || immersive) safeWidth else minOf(safeWidth, dp(650))
        val contentHeight = root.height - root.paddingTop - root.paddingBottom
        val contentParams = playerContent.layoutParams
        if (contentParams.width != contentWidth) {
            contentParams.width = contentWidth
            playerContent.layoutParams = contentParams
        }
        if (immersive) {
            backdrop.setHeaderBottom(root.paddingTop + taktoPortraitHeader.measuredHeight + dp(12))
            val availableHeight = contentHeight.coerceAtLeast(1)
            val compact = landscape && availableHeight < dp(350)
            val transportHeight = dp(if (compact) 52 else 64)
            val buttonSize = dp(if (compact) 42 else 48)
            if (playPause.layoutParams.height != transportHeight) {
                playPause.layoutParams = playPause.layoutParams.apply { height = transportHeight }
                previousTrack.layoutParams = previousTrack.layoutParams.apply { height = transportHeight }
                nextTrack.layoutParams = nextTrack.layoutParams.apply { height = transportHeight }
                for (button in listOf(lyrics, audioOutput, queue)) {
                    button.layoutParams = button.layoutParams.apply { height = buttonSize }
                }
            }
            if (landscape) {
                // The metadata and heart begin below the upper-right overflow hit target.
                taktoPortraitTrack.setTopMargin(dp(if (compact) 48 else 52))
                taktoPortraitFooter.setTopMargin(dp(if (compact) 0 else 5))
                trackTitle.textSize = if (compact) 20f else 22f
                setPlayerControlHeight(seekBar, dp(if (compact) 41 else 48))
                setPlayerControlHeight(mediaVolume, dp(if (compact) 34 else 40))
                elapsedTime.setTopMargin(dp(if (compact) 29 else 35))
                if (taktoPortraitFooter.minimumHeight != buttonSize) taktoPortraitFooter.minimumHeight = buttonSize
            } else {
                val status = if (playerStatus.isVisible) playerStatus.measuredHeight else 0
                val controls = taktoPortraitTrack.measuredHeight + status + dp(46) +
                    elapsedTime.measuredHeight + transportHeight + volumeRow.measuredHeight +
                    buttonSize + outputName.measuredHeight + dp(28)
                val free = (availableHeight - controls - taktoPortraitHeader.measuredHeight)
                    .coerceAtLeast(dp(32))
                // Stop the hero just below a square cover and give the leftover height to the controls.
                val hero = minOf(free, (root.width - root.paddingTop -
                    taktoPortraitHeader.measuredHeight + dp(20)).coerceAtLeast(dp(32)))
                val surplus = free - hero
                seekBar.setTopMargin(surplus / 5)
                taktoPortraitTransport.setTopMargin(dp(6) + surplus * 3 / 10)
                volumeRow.setTopMargin(surplus * 3 / 10)
                taktoPortraitFooter.setTopMargin(dp(4) + surplus / 5)
                val params = artworkFrame.layoutParams
                if (params.width != contentWidth || params.height != hero) {
                    params.width = contentWidth
                    params.height = hero
                    artworkFrame.layoutParams = params
                }
                // Never taller than the screen is wide, so a square cover is not cropped at the sides.
                backdrop.setPortraitArtworkBottom(minOf(root.width, root.paddingTop +
                    taktoPortraitHeader.measuredHeight + hero + taktoPortraitTrack.measuredHeight / 2))
            }
            updateArtworkRequest()
            return@with
        }
        if (landscape) {
            val side = minOf((contentWidth * .43f).roundToInt(), (contentHeight - dp(56)).coerceAtLeast(dp(80)))
            val params = artworkFrame.layoutParams
            val width = if (immersive) (contentWidth * .49f).roundToInt() else side
            val height = if (immersive) (contentHeight - dp(48)).coerceAtLeast(side) else side
            if (params.width != width || params.height != height) {
                params.width = width
                params.height = height
                artworkFrame.layoutParams = params
            }
            updateArtworkRequest()
            return@with
        }
        val availableWidth = (contentWidth - dp(48)).coerceAtLeast(1)
        val maxSide = (availableWidth * 0.86f).roundToInt().coerceAtLeast(1)
        val statusHeight = if (playerStatus.isVisible) playerStatus.measuredHeight else 0
        val fixedHeight = taktoPortraitHeader.measuredHeight + taktoPortraitTrack.measuredHeight +
            statusHeight + maxOf(elapsedTime.measuredHeight, totalTime.measuredHeight) +
            taktoPortraitTransport.measuredHeight + taktoPortraitFooter.measuredHeight +
            (if (immersive) mediaVolume.measuredHeight + outputName.measuredHeight else 0) + dp(18)
        // Reserve the visible seek line and minimum gaps before sizing the square cover.
        val budget = contentHeight - fixedHeight
        val minimumTransportSpace = dp(if (immersive) 16 else 32)
        val minimumGaps = dp(12) + dp(16) + dp(3) + dp(35) + minimumTransportSpace
        val side = (budget - minimumGaps).coerceIn(minOf(dp(72), maxSide), maxSide)
        val surplus = (budget - side - minimumGaps).coerceAtLeast(0)
        val remaining = surplus - minOf(dp(6), surplus / 6)
        val headerExtra = remaining / 6
        val trackExtra = remaining / 4
        val seekExtra = remaining / 5
        val timeExtra = minOf(dp(12), remaining / 8)
        artworkFrame.setTopMargin(dp(12) + headerExtra)
        taktoPortraitTrack.setTopMargin(dp(16) + trackExtra)
        seekBar.setTopMargin(dp(3) + seekExtra)
        elapsedTime.setTopMargin(dp(35) + timeExtra)
        val transportSpace = minimumTransportSpace + surplus - headerExtra - trackExtra - seekExtra - timeExtra
        taktoPortraitTransport.setTopMargin(transportSpace / 2)
        taktoPortraitFooter.setTopMargin(transportSpace - transportSpace / 2)
        val transportWidth = (contentWidth - dp(24)).coerceAtLeast(0)
        taktoPortraitTransport.setHorizontalMargins(dp(12), dp(12))
        val gap = ((transportWidth - playPause.layoutParams.width - 4 * shuffle.layoutParams.width) / 4)
            .coerceAtLeast(0)
        previousTrack.setHorizontalMargins(gap, gap)
        nextTrack.setHorizontalMargins(gap, gap)
        val artParams = artworkFrame.layoutParams
        val artWidth = if (immersive) contentWidth else side
        if (artParams.width != artWidth || artParams.height != side) {
            artParams.width = artWidth
            artParams.height = side
            artworkFrame.layoutParams = artParams
        }
        updateArtworkRequest()
    }

    private fun setPlayerControlHeight(view: View, height: Int) {
        val params = view.layoutParams
        if (params.height != height) {
            params.height = height
            view.layoutParams = params
        }
    }

    private fun configureLandscape() = with(binding) {
        val guide = androidx.constraintlayout.widget.Guideline(context).apply {
            id = View.generateViewId()
            layoutParams = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams(0, 0).apply {
                orientation = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.VERTICAL
                guidePercent = .49f
            }
        }
        playerContent.addView(guide)
        landscapeGuide = guide.id
        ConstraintSet().apply {
            clone(playerContent)
            connect(R.id.artwork_frame, ConstraintSet.START, ConstraintSet.PARENT_ID, ConstraintSet.START)
            connect(R.id.artwork_frame, ConstraintSet.END, guide.id, ConstraintSet.START)
            connect(R.id.takto_portrait_track, ConstraintSet.START, guide.id, ConstraintSet.END, dp(12))
            connect(R.id.takto_portrait_track, ConstraintSet.TOP, R.id.takto_portrait_header, ConstraintSet.BOTTOM, dp(6))
            for (id in listOf(R.id.takto_portrait_transport, R.id.takto_portrait_footer)) {
                connect(id, ConstraintSet.START, guide.id, ConstraintSet.END, dp(8))
                connect(id, ConstraintSet.END, ConstraintSet.PARENT_ID, ConstraintSet.END, dp(8))
                setMargin(id, ConstraintSet.TOP, dp(4))
            }
            setMargin(R.id.artwork_frame, ConstraintSet.TOP, dp(2))
            applyTo(playerContent)
        }
    }

    private fun applyStyle() = with(binding) {
        val selected = style.immersive
        if (styleApplied && immersive == selected) return@with
        styleApplied = true
        immersive = selected
        classicConstraints.applyTo(playerContent)
        root.background = if (immersive) backdrop else gradient
        shuffle.isVisible = !immersive
        closePlayer.isVisible = !immersive
        repeat.isVisible = !immersive
        immersiveQuality.isVisible = immersive
        volumeRow.isVisible = immersive
        outputName.isVisible = immersive
        spaceBeforeAudioOutput.isVisible = true
        spaceBeforeQueue.isVisible = true
        taktoPortraitFooter.gravity = Gravity.CENTER_VERTICAL
        artworkFrame.alpha = if (immersive) 0f else 1f
        artworkFrame.clipToOutline = !immersive
        artworkFrame.elevation = if (immersive) 0f else dp(2).toFloat()
        artworkFrame.background = if (immersive) null else
            ContextCompat.getDrawable(context, R.drawable.takto_portrait_artwork)
        artworkFrame.isVisible = !immersive || !landscape
        val textPrimary = if (immersive) Color.WHITE else primary
        val textSecondary = if (immersive) 0xffe5dfd0.toInt() else secondary
        trackTitle.textSize = if (immersive) 22f else 25f
        trackTitle.setTextColor(textPrimary)
        trackArtist.setTextColor(textSecondary)
        elapsedTime.setTextColor(textSecondary)
        totalTime.setTextColor(textSecondary)
        audioInfo.setTextColor(if (immersive) Color.WHITE else champagne)
        playerStatus.setTextColor(textSecondary)
        trackTitle.setTypeface(trackTitle.typeface, if (immersive) android.graphics.Typeface.NORMAL
            else android.graphics.Typeface.BOLD)
        val ripple = android.graphics.drawable.RippleDrawable(
            ColorStateList.valueOf(ColorUtils.setAlphaComponent(textPrimary, 45)), null,
            Color.WHITE.toDrawable(),
        )
        playPause.background = if (immersive) ripple else ContextCompat.getDrawable(context, R.drawable.takto_portrait_play)
        playPause.imageTintList = ColorStateList.valueOf(if (immersive) textPrimary else carbon)
        playPause.scaleType = if (immersive) android.widget.ImageView.ScaleType.CENTER_INSIDE
            else android.widget.ImageView.ScaleType.FIT_CENTER
        playPause.setPadding(dp(if (immersive) 6 else 19), dp(if (immersive) 6 else 19),
            dp(if (immersive) 6 else 19), dp(if (immersive) 6 else 19))
        previousTrack.setImageResource(if (immersive) R.drawable.immersive_previous else R.drawable.takto_portrait_previous)
        nextTrack.setImageResource(if (immersive) R.drawable.immersive_next else R.drawable.takto_portrait_next)
        listOf(closePlayer, playerOptions, lyrics, audioOutput, queue, shuffle, repeat,
            previousTrack, nextTrack).forEach { button ->
            button.imageTintList = ColorStateList.valueOf(textPrimary)
        }
        playerDragHandle.backgroundTintList = ColorStateList.valueOf(if (immersive) textPrimary else secondary)
        if (immersive) {
            for (button in listOf(previousTrack, playPause, nextTrack)) {
                button.layoutParams = LinearLayout.LayoutParams(0, dp(64), 1f)
            }
            taktoPortraitTransport.setHorizontalMargins(dp(24), dp(24))
            artworkFrame.setTopMargin(0)
            taktoPortraitTrack.setTopMargin(dp(4))
            seekBar.setTopMargin(0)
            elapsedTime.setTopMargin(dp(35))
            taktoPortraitTransport.setTopMargin(dp(6))
            taktoPortraitFooter.setTopMargin(dp(4))
            ConstraintSet().apply {
                clone(playerContent)
                connect(R.id.takto_portrait_footer, ConstraintSet.START, R.id.seek_bar, ConstraintSet.START)
                connect(R.id.takto_portrait_footer, ConstraintSet.END, R.id.seek_bar, ConstraintSet.END)
                if (landscape) {
                    clear(R.id.takto_portrait_header, ConstraintSet.TOP)
                    connect(R.id.takto_portrait_header, ConstraintSet.BOTTOM, ConstraintSet.PARENT_ID, ConstraintSet.BOTTOM, dp(16))
                    connect(R.id.takto_portrait_header, ConstraintSet.END, landscapeGuide, ConstraintSet.START, dp(16))
                    connect(R.id.takto_portrait_header, ConstraintSet.START, ConstraintSet.PARENT_ID, ConstraintSet.START, dp(20))
                    connect(R.id.close_player, ConstraintSet.TOP, ConstraintSet.PARENT_ID, ConstraintSet.TOP)
                    clear(R.id.close_player, ConstraintSet.BOTTOM)
                    clear(R.id.player_options, ConstraintSet.BOTTOM)
                    connect(R.id.takto_portrait_track, ConstraintSet.TOP, ConstraintSet.PARENT_ID, ConstraintSet.TOP, dp(40))
                    connect(R.id.takto_portrait_transport, ConstraintSet.START, R.id.seek_bar, ConstraintSet.START)
                    connect(R.id.takto_portrait_transport, ConstraintSet.END, R.id.seek_bar, ConstraintSet.END)
                }
                if (!landscape) {
                    val menu = R.id.player_options
                    val title = R.id.takto_portrait_track
                    clear(menu, ConstraintSet.TOP)
                    connect(menu, ConstraintSet.BOTTOM, title, ConstraintSet.BOTTOM)
                    connect(menu, ConstraintSet.END, ConstraintSet.PARENT_ID, ConstraintSet.END, dp(24))
                    constrainWidth(menu, dp(44))
                    constrainHeight(menu, dp(44))
                }
                applyTo(playerContent)
            }
            taktoPortraitHeader.gravity = if (landscape) Gravity.START or Gravity.CENTER_VERTICAL else Gravity.CENTER
            taktoPortraitHeading.gravity = if (landscape) Gravity.START else Gravity.CENTER
            taktoPortraitAlbum.gravity = if (landscape) Gravity.START else Gravity.CENTER
        } else {
            previousTrack.layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
            nextTrack.layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
            playPause.layoutParams = LinearLayout.LayoutParams(dp(66), dp(66))
            setPlayerControlHeight(seekBar, dp(48))
            setPlayerControlHeight(mediaVolume, dp(40))
            for (button in listOf(lyrics, audioOutput, queue)) setPlayerControlHeight(button, dp(48))
            taktoPortraitFooter.minimumHeight = dp(48)
            taktoPortraitHeader.gravity = Gravity.CENTER
            taktoPortraitHeading.gravity = Gravity.CENTER
            taktoPortraitAlbum.gravity = Gravity.CENTER
        }
        if (!immersive) {
            for (bar in listOf(seekBar, mediaVolume)) {
                bar.progressTintList = null
                bar.thumbTintList = null
                bar.progressBackgroundTintList = null
            }
        }
        val circled = immersive && !landscape
        playerOptions.background = if (circled) GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(0x33ffffff)
            setStroke(dp(1), 0x40ffffff)
        } else android.util.TypedValue().let {
            context.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, it, true)
            ContextCompat.getDrawable(context, it.resourceId)
        }
        // Keep long titles clear of the button without narrowing what is anchored to this block.
        taktoPortraitTrack.setPaddingRelative(0, 0, if (circled) dp(56) else 0, 0)
        val inset = dp(if (circled) 10 else 14)
        playerOptions.setPadding(inset, inset, inset, inset)
        tintTransport()
        updateHeaderContrast(if (immersive && landscape) currentArtworkBitmap() else null)
        renderAudioSummary()
    }

    /** A light tint of the cover's color, so the icons stay readable on the dark glass. */
    private fun accentFrom(color: Int?): Int {
        if (color == null) return Color.WHITE
        val hsl = FloatArray(3)
        ColorUtils.colorToHSL(color, hsl)
        // Grey covers keep neutral icons instead of picking up a random hue.
        if (hsl[1] < .12f) return Color.WHITE
        hsl[1] = hsl[1].coerceIn(.55f, .9f)
        hsl[2] = .78f
        return ColorUtils.HSLToColor(hsl)
    }

    private fun tintTransport() = with(binding) {
        if (!immersive) return@with
        playPause.imageTintList = ColorStateList.valueOf(transportAccent)
        previousTrack.setControlState(state.canSkipPrevious)
        nextTrack.setControlState(state.canSkipNext)
        for (text in listOf(trackTitle, immersiveQuality, elapsedTime, totalTime, audioInfo, outputName)) {
            text.setTextColor(transportAccent)
        }
        trackArtist.setTextColor(ColorUtils.setAlphaComponent(transportAccent, 190))
        val accent = ColorStateList.valueOf(transportAccent)
        val track = ColorStateList.valueOf(ColorUtils.setAlphaComponent(transportAccent, 70))
        for (bar in listOf(seekBar, mediaVolume)) {
            bar.progressTintList = accent
            bar.thumbTintList = accent
            bar.progressBackgroundTintList = track
        }
        for (index in 0 until volumeRow.childCount) {
            (volumeRow.getChildAt(index) as? android.widget.ImageView)?.imageTintList = accent
        }
        for (button in listOf(lyrics, audioOutput, queue)) button.imageTintList = accent
        if (!landscape) playerOptions.imageTintList = accent
    }

    private var lastLoadedArtwork: Bitmap? = null

    private fun currentArtworkBitmap(): Bitmap? = lastLoadedArtwork

    private fun updateHeaderContrast(bitmap: Bitmap?) {
        if (bitmap !== lastLoadedArtwork && (bitmap != null || state.mediaId == null)) {
            lastLoadedArtwork = bitmap
        }
        val bright = landscape && immersive && isArtworkRegionBright(
            bitmap,
            binding.root.width * .58f,
            binding.root.height.toFloat(),
            leftFraction = 0.04f,
            topFraction = 0.78f,
            rightFraction = 0.78f,
            bottomFraction = 0.96f,
        )
        val contrast = if (immersive) {
            if (bright) Color.BLACK else Color.WHITE
        } else {
            null
        }
        binding.taktoPortraitHeading.setTextColor(contrast ?: secondary)
        binding.taktoPortraitAlbum.setTextColor(contrast ?: primary)
    }

    private fun View.setHorizontalMargins(start: Int, end: Int) {
        val params = layoutParams as ViewGroup.MarginLayoutParams
        if (params.marginStart == start && params.marginEnd == end) return
        params.marginStart = start
        params.marginEnd = end
        layoutParams = params
    }

    private fun View.setTopMargin(margin: Int) {
        val params = layoutParams as ViewGroup.MarginLayoutParams
        if (params.topMargin == margin) return
        params.topMargin = margin
        layoutParams = params
    }

    private fun updateArtworkRequest() {
        val side = if (immersive) {
            if (landscape) maxOf(binding.root.height, (binding.root.width * .58f).roundToInt())
            else binding.root.width
        } else binding.artworkFrame.layoutParams.width
        artworkRequest.value = state.mediaId?.takeIf { visible && active && !disposed && side > 0 }
            ?.let { ArtworkRequest(it, side) }
    }

    private fun dp(dp: Int): Int = (dp * context.resources.displayMetrics.density).roundToInt()

    private fun ImageButton.setControlState(available: Boolean, selected: Boolean = false) {
        isEnabled = available
        val transport = immersive && (this === binding.previousTrack || this === binding.nextTrack)
        imageTintList = ColorStateList.valueOf(when {
            transport -> if (available) transportAccent else ColorUtils.setAlphaComponent(transportAccent, 110)
            !available -> if (immersive) 0xffbdbdbd.toInt() else secondary
            selected -> champagne
            else -> if (immersive) Color.WHITE else primary
        })
    }

    private fun showElapsed(position: Long) {
        val value = formatTime(position.coerceAtLeast(0))
        if (binding.elapsedTime.text != value) binding.elapsedTime.text = value
    }

    private fun formatTime(position: Long): String {
        val seconds = position / 1000
        val hours = seconds / 3600
        return if (hours > 0) {
            String.format(Locale.getDefault(), "%d:%02d:%02d", hours, (seconds / 60) % 60, seconds % 60)
        } else {
            String.format(Locale.getDefault(), "%d:%02d", seconds / 60, seconds % 60)
        }
    }

    private fun audioFormat(): String? {
        val mime = state.audioMimeType ?: sourceMime
        state.mediaId?.let(indexedTrack)?.audioFormat?.takeIf { it.isNotBlank() }?.let { return it }
        if (sourceMime in listOf("audio/wav", "audio/x-wav", "audio/wave", "audio/vnd.wave") ||
            mime in listOf("audio/wav", "audio/x-wav", "audio/wave", "audio/vnd.wave")) return "WAV"
        return when (mime) {
            "audio/flac" -> "FLAC"
            "audio/mpeg" -> "MP3"
            "audio/mpeg-L2" -> "MP2"
            "audio/mp4a-latm" -> "AAC"
            "audio/alac" -> "ALAC"
            "audio/raw" -> "PCM"
            "audio/opus" -> "Opus"
            "audio/vorbis" -> "Vorbis"
            else -> mime?.takeIf { it.startsWith("audio/") }
                ?.substringAfter('/')?.removePrefix("x-")?.uppercase(Locale.ROOT)
        }
    }

    private fun sampleRateText(rate: Int): String =
        context.getString(R.string.audio_sample_rate, rateFormat.format(rate / 1000.0))

    private fun renderAudioSummary() {
        val format = audioFormat()
        val indexed = state.mediaId?.let(indexedTrack)
        val rate = (state.sampleRate ?: indexed?.sampleRateHz)?.let(::sampleRateText)
        val depth = (state.bitDepth ?: indexed?.bitDepth)?.let { context.getString(R.string.audio_bit_depth, it) }
        val text = listOfNotNull(format, depth, rate).joinToString(" · ")
        if (binding.immersiveQuality.text.toString() != text) binding.immersiveQuality.text = text
        if (immersive) {
            val lossless = if (format == "FLAC" || format == "ALAC" || format == "WAV" || format == "PCM") {
                context.getString(R.string.now_lossless)
            } else ""
            if (binding.audioInfo.text.toString() != lossless) binding.audioInfo.text = lossless
            return
        }
        val summary = text.ifEmpty { if (state.mediaId != null) context.getString(R.string.format_unavailable) else "" }
        if (binding.audioInfo.text.toString() != summary) binding.audioInfo.text = SpannableString(summary).apply {
            if (format != null) {
                val typeface = if (Build.VERSION.SDK_INT >= 28) {
                    TypefaceSpan(android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, 600, false))
                } else {
                    TypefaceSpan("sans-serif-medium")
                }
                setSpan(typeface, 0, format.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        binding.audioInfo.isEnabled = state.mediaId != null
    }

    private fun animateBackground(palette: ArtworkPalette?, force: Boolean = false) {
        val background = appearance.load()
        backgroundStyle = background.style
        val hue = when (backgroundStyle) {
            LibraryBackgroundStyle.CARBON -> null
            LibraryBackgroundStyle.DOMINANT_COLOR -> palette?.dominant
            else -> palette?.strong
        }
        fun shade(color: Int?, strength: Float): Int {
            if (color == null) return carbon
            val scale = minOf(1f, 110f / maxOf(1, Color.red(color), Color.green(color), Color.blue(color)))
            val subdued = Color.rgb((Color.red(color) * scale).roundToInt(), (Color.green(color) * scale).roundToInt(),
                (Color.blue(color) * scale).roundToInt())
            return ColorUtils.blendARGB(carbon, subdued, strength)
        }
        val intensity = background.intensity / 100f
        val target = shade(hue, intensity)
        val endTarget = when (backgroundStyle) {
            LibraryBackgroundStyle.GRADIENT -> shade(palette?.secondary, intensity * .8f)
            LibraryBackgroundStyle.DOMINANT_COLOR -> target
            LibraryBackgroundStyle.CARBON -> carbon
        }
        if (!force && gradientTarget == target && gradientEndTarget == endTarget) return
        gradientTarget = target
        gradientEndTarget = endTarget
        gradientAnimation?.cancel()
        val startColor = gradientColor
        val startEnd = gradientEnd
        gradientAnimation = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 300
            addUpdateListener {
                val fraction = it.animatedValue as Float
                gradientColor = ColorUtils.blendARGB(startColor, target, fraction)
                gradientEnd = ColorUtils.blendARGB(startEnd, endTarget, fraction)
                drawBackground()
            }
            start()
        }
    }

    private fun drawBackground() {
        gradient.colors = intArrayOf(gradientColor, gradientEnd)
        backdrop.invalidateSelf()
    }

    private fun clearTransientState() {
        seekGesture = null
        touchSeeking = false
        popup?.dismiss()
        panels.dismiss()
        gradientAnimation?.cancel()
        gradientColor = gradientTarget
        gradientEnd = gradientEndTarget
        drawBackground()
    }

    private fun showOptions() {
        val id = state.mediaId
        val actions = id?.let(songActions)?.toMutableList() ?: mutableListOf()
        if (id != null) {
            val index = actions.indexOfFirst { it.label == R.string.song_action_playlist }
            actions.add(if (index >= 0) index else actions.size, NowPlayingAction(
                if (liked(id)) R.string.now_unlike else R.string.now_like,
                if (liked(id)) R.drawable.song_action_liked else R.drawable.now_like_outline,
            ) {
                toggleLike(id)
            })
        }
        if (id != null && actions.none { it.label == R.string.song_action_info }) {
            actions.add(NowPlayingAction(R.string.song_action_info, R.drawable.song_action_info) { showAudioDetails() })
        }
        actions.add(NowPlayingAction(R.string.now_sleep, android.R.drawable.ic_menu_recent_history) { panels.sleep() })
        panels.options(id, state.title, state.artist, actions)
    }
    private fun showAudioDetails() {
        val mediaId = state.mediaId ?: return
        val content = popupContent()
        val body = popupText(sourceDetails()).apply { setPadding(0, dp(8), 0, dp(8)) }
        content.addView(popupText(context.getString(R.string.takto_portrait_source_specs), champagne))
        content.addView(body)
        content.addView(popupText(context.getString(R.string.takto_portrait_device_output), secondary))
        val window = showPopup(binding.audioInfo, content, Gravity.CENTER_HORIZONTAL, 240)
        detailsJob = binding.root.findViewTreeLifecycleOwner()?.lifecycleScope?.launch {
            val (bitrate, channels) = withContext(Dispatchers.IO) { readSourceDetails(mediaId) }
            if (popup === window && state.mediaId == mediaId) body.text = sourceDetails(bitrate, channels)
        }
    }

    private fun sourceDetails(bitrate: Int? = null, channels: Int? = null): String = buildList {
        audioFormat()?.let { add(context.getString(R.string.takto_portrait_format_detail, it)) }
        state.sampleRate?.let { add(sampleRateText(it)) }
        state.bitDepth?.let { add(context.getString(R.string.audio_bit_depth, it)) }
        bitrate?.let { add(context.getString(R.string.takto_portrait_bitrate, rateFormat.format(it / 1000.0))) }
        channels?.let { add(context.getString(R.string.takto_portrait_channels, it)) }
        if (isEmpty()) add(context.getString(R.string.format_unavailable))
    }.joinToString("\n")

    private fun readSourceDetails(mediaId: String): Pair<Int?, Int?> {
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(context, mediaId.toUri(), null)
            val format = (0 until extractor.trackCount).asSequence().map(extractor::getTrackFormat)
                .firstOrNull { it.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
            val bitrate = format?.positiveInteger(MediaFormat.KEY_BIT_RATE)
            val channels = format?.positiveInteger(MediaFormat.KEY_CHANNEL_COUNT)
            bitrate to channels
        } catch (_: Exception) {
            null to null
        } finally {
            extractor.release()
        }
    }

    private fun MediaFormat.positiveInteger(key: String): Int? =
        if (containsKey(key)) getInteger(key).takeIf { it > 0 } else null

    private fun popupContent() = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(14), dp(8), dp(14), dp(8))
    }

    private fun popupText(value: String, color: Int = primary) = TextView(context).apply {
        text = value
        textSize = 14f
        setTextColor(color)
    }

    private fun showPopup(anchor: View, content: View, gravity: Int, width: Int): PopupWindow {
        popup?.dismiss()
        val window = PopupWindow(
            content, dp(width).coerceAtMost(binding.root.width), ViewGroup.LayoutParams.WRAP_CONTENT, true,
        ).apply {
            setBackgroundDrawable(GradientDrawable().apply {
                setColor(graphite)
                cornerRadius = dp(8).toFloat()
            })
            elevation = dp(4).toFloat()
            isOutsideTouchable = true
            setOnDismissListener {
                popup = null
                detailsJob?.cancel()
                detailsJob = null
            }
        }
        popup = window
        // PopupWindow chooses the space above the anchor when the content cannot fit below.
        val x = if (gravity == Gravity.CENTER_HORIZONTAL) (anchor.width - window.width) / 2 else 0
        if (gravity == Gravity.CENTER_HORIZONTAL) {
            val location = IntArray(2)
            anchor.getLocationInWindow(location)
            window.showAtLocation(anchor, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL, 0,
                anchor.rootView.height - location[1] + dp(6))
        } else {
            window.showAsDropDown(anchor, x, 0, gravity)
        }
        return window
    }
}
