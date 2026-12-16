package com.takto.app

import android.animation.ValueAnimator
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Build
import android.text.SpannableString
import android.text.Spanned
import android.text.style.TypefaceSpan
import android.util.LruCache
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.net.toUri
import androidx.core.view.isVisible
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.Player
import com.takto.app.databinding.ScreenPlayerBinding
import com.takto.app.playback.LocalArtwork
import com.takto.app.playback.PlaybackConnection
import com.takto.app.playback.PlaybackState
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

internal class PortraitPlayer(
    private val binding: ScreenPlayerBinding,
    private val playback: PlaybackConnection,
    private val artwork: LocalArtwork,
    close: () -> Unit,
) : PlayerPresenter {
    private data class ArtworkRequest(val mediaId: String, val width: Int)
    private data class SeekGesture(val mediaId: String, val durationMs: Long)

    private val context = binding.root.context
    private val artworkRequest = MutableStateFlow<ArtworkRequest?>(null)
    private val rateFormat = NumberFormat.getNumberInstance().apply { maximumFractionDigits = 3 }
    private val primary = ContextCompat.getColor(context, R.color.takto_portrait_primary)
    private val secondary = ContextCompat.getColor(context, R.color.takto_portrait_secondary)
    private val graphite = ContextCompat.getColor(context, R.color.player_graphite)
    private val champagne = ContextCompat.getColor(context, R.color.player_champagne)
    private val carbon = ContextCompat.getColor(context, R.color.takto_portrait_surface)
    private val artworkColors = LruCache<String, Int>(64)
    private val gradient = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(carbon, carbon))
    private var gradientColor = carbon
    private var gradientTarget = carbon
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
            cassetteHint.setOnClickListener { unavailable(R.string.takto_portrait_cassette_unavailable) }
            listOf(lyrics, queue).forEach { view ->
                view.setOnClickListener {
                    Toast.makeText(context, view.contentDescription, Toast.LENGTH_SHORT).show()
                }
            }
            seekBar.setOnSeekBarChangeListener(seekListener)
            seekBar.onSeekTouchReset = {
                seekGesture = null
                touchSeeking = false
            }

            root.addOnLayoutChangeListener(resize)
            playerContent.addOnLayoutChangeListener(resize)
        }
    }

    override fun setVisible(show: Boolean) {
        if (disposed) return
        visible = show
        binding.root.isVisible = show
        if (show) resizeArtwork() else clearTransientState()
        updateArtworkRequest()
    }

    override fun setActive(active: Boolean) {
        if (disposed) return
        this.active = active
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
            albumArtwork.setImageDrawable(null)
            albumArtwork.isVisible = false
            artworkFallback.isVisible = true
            val cachedColor = update.mediaId?.let(artworkColors::get)
            if (cachedColor != null || update.mediaId == null) animateBackground(cachedColor ?: carbon)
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
        if (trackChanged || update.audioMimeType != previous.audioMimeType ||
            update.sampleRate != previous.sampleRate || audioInfo.text.isEmpty()) {
            renderAudioSummary()
        }
        val error = when {
            update.hasPlaybackError -> R.string.playback_error
            update.connectionFailed -> R.string.playback_connection_error
            else -> null
        }
        playerStatus.isVisible = error != null
        if (error != null) playerStatus.setText(error)

        playPause.isEnabled = hasTrack && update.isConnected
        playPause.setImageResource(
            if (update.willPlay) R.drawable.takto_portrait_pause_icon else R.drawable.takto_portrait_play_icon
        )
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
            val color = bitmap?.let {
                artworkColors.get(request.mediaId) ?: withContext(Dispatchers.Default) {
                    runCatching { artworkColor(it) }.getOrDefault(carbon)
                }.also { extracted -> artworkColors.put(request.mediaId, extracted) }
            } ?: carbon
            val mime = withContext(Dispatchers.IO) {
                runCatching { context.contentResolver.getType(uri) }.getOrNull()
            }
            if (visible && active && !disposed && artworkRequest.value == request &&
                state.mediaId == request.mediaId && playback.state.value.mediaId == request.mediaId
            ) {
                binding.albumArtwork.setImageBitmap(bitmap)
                binding.albumArtwork.isVisible = bitmap != null
                binding.artworkFallback.isVisible = bitmap == null
                animateBackground(color)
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
                playerOptions, cassetteHint, audioInfo, lyrics, queue).forEach { it.setOnClickListener(null) }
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
        val contentWidth = (root.width - root.paddingLeft - root.paddingRight).coerceAtLeast(1)
        val contentHeight = root.height - root.paddingTop - root.paddingBottom
        val contentParams = playerContent.layoutParams
        if (contentParams.width != contentWidth) {
            contentParams.width = contentWidth
            playerContent.layoutParams = contentParams
        }
        val availableWidth = (contentWidth - dp(48)).coerceAtLeast(1)
        val statusHeight = if (playerStatus.isVisible) playerStatus.measuredHeight else 0
        val fixedHeight = taktoPortraitHeader.measuredHeight + taktoPortraitTrack.measuredHeight +
            statusHeight + maxOf(elapsedTime.measuredHeight, totalTime.measuredHeight) +
            taktoPortraitTransport.measuredHeight + taktoPortraitFooter.measuredHeight + dp(18)
        // Reserve the visible seek line and minimum gaps before sizing the square cover.
        val budget = contentHeight - fixedHeight
        val minimumTransportSpace = dp(32)
        val minimumGaps = dp(12) + dp(16) + dp(3) + dp(35) + minimumTransportSpace
        val side = (budget - minimumGaps).coerceIn(minOf(dp(72), availableWidth), availableWidth)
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
        if (artParams.width != side || artParams.height != side) {
            artParams.width = side
            artParams.height = side
            artworkFrame.layoutParams = artParams
        }
        updateArtworkRequest()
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
        val side = binding.artworkFrame.layoutParams.width
        artworkRequest.value = state.mediaId?.takeIf { visible && active && !disposed && side > 0 }
            ?.let { ArtworkRequest(it, side) }
    }

    private fun dp(dp: Int): Int = (dp * context.resources.displayMetrics.density).roundToInt()

    private fun ImageButton.setControlState(available: Boolean, selected: Boolean = false) {
        isEnabled = available
        imageTintList = ColorStateList.valueOf(when {
            !available -> secondary
            selected -> champagne
            else -> primary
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
        val rate = state.sampleRate?.let(::sampleRateText)
        val text = listOfNotNull(format, rate).joinToString("  ")
        binding.audioInfo.text = SpannableString(text).apply {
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
        if (text.isEmpty() && state.mediaId != null) binding.audioInfo.setText(R.string.format_unavailable)
    }

    private fun artworkColor(bitmap: Bitmap): Int {
        // Sample a small grid from the decoded artwork once per media URI.
        var red = 0
        var green = 0
        var blue = 0
        var count = 0
        for (row in 0 until 12) {
            for (column in 0 until 12) {
                val pixel = bitmap.getPixel(
                    (2 * column + 1) * bitmap.width / 24,
                    (2 * row + 1) * bitmap.height / 24,
                )
                if (Color.alpha(pixel) < 128) continue
                red += Color.red(pixel)
                green += Color.green(pixel)
                blue += Color.blue(pixel)
                count++
            }
        }
        if (count == 0) return carbon
        val muted = Color.rgb(
            (red / count).coerceAtMost(188),
            (green / count).coerceAtMost(188),
            (blue / count).coerceAtMost(188),
        )
        return ColorUtils.blendARGB(carbon, muted, 0.30f)
    }

    private fun animateBackground(color: Int) {
        if (gradientTarget == color) return
        gradientTarget = color
        gradientAnimation?.cancel()
        gradientAnimation = ValueAnimator.ofArgb(gradientColor, color).apply {
            duration = 300
            addUpdateListener {
                gradientColor = it.animatedValue as Int
                gradient.colors = intArrayOf(gradientColor, carbon)
            }
            start()
        }
    }

    private fun clearTransientState() {
        seekGesture = null
        touchSeeking = false
        popup?.dismiss()
        gradientAnimation?.cancel()
        gradientColor = gradientTarget
        gradient.colors = intArrayOf(gradientColor, carbon)
    }

    private fun unavailable(message: Int) {
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }

    private fun showOptions() {
        val content = popupContent()
        fun action(label: Int, icon: Int, placeholder: Int) {
            content.addView(popupText(context.getString(label)).apply {
                minHeight = dp(48)
                gravity = Gravity.CENTER_VERTICAL
                background = ContextCompat.getDrawable(context, R.drawable.takto_portrait_popup_ripple)
                setCompoundDrawablesRelativeWithIntrinsicBounds(icon, 0, 0, 0)
                compoundDrawableTintList = ColorStateList.valueOf(primary)
                compoundDrawablePadding = dp(12)
                setOnClickListener {
                    popup?.dismiss()
                    unavailable(placeholder)
                }
            })
        }
        action(R.string.takto_portrait_add_favorite, R.drawable.ic_player_favorite, R.string.takto_portrait_favorite_unavailable)
        action(R.string.takto_portrait_sound_settings, R.drawable.ic_player_sound, R.string.takto_portrait_sound_unavailable)
        showPopup(binding.playerOptions, content, Gravity.END, 224)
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
