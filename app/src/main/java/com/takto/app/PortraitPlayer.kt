package com.takto.app

import android.content.res.ColorStateList
import android.view.View
import android.widget.ImageButton
import android.widget.SeekBar
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.core.view.isVisible
import androidx.media3.common.Player
import com.takto.app.databinding.ScreenPlayerBinding
import com.takto.app.playback.LocalArtwork
import com.takto.app.playback.PlaybackConnection
import com.takto.app.playback.PlaybackState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.math.roundToLong

internal class PortraitPlayer(
    private val binding: ScreenPlayerBinding,
    private val playback: PlaybackConnection,
    private val artwork: LocalArtwork,
    close: () -> Unit,
) {
    private data class ArtworkRequest(val mediaId: String, val width: Int)
    private data class SeekGesture(val mediaId: String, val durationMs: Long)

    private val context = binding.root.context
    private val artworkRequest = MutableStateFlow<ArtworkRequest?>(null)
    private val rateFormat = NumberFormat.getNumberInstance().apply { maximumFractionDigits = 3 }
    private var state = PlaybackState()
    private var seekGesture: SeekGesture? = null
    private var visible = false

    init {
        with(binding) {
            artworkFrame.clipToOutline = true
            closePlayer.setOnClickListener { close() }
            playPause.setOnClickListener { playback.togglePlayback() }
            previousTrack.setOnClickListener { playback.previous() }
            nextTrack.setOnClickListener { playback.next() }
            shuffle.setOnClickListener { playback.toggleShuffle() }
            repeat.setOnClickListener { playback.cycleRepeat() }
            listOf(playerOptions, favorite, soundSettings, lyrics, cassetteHint, queue).forEach { view ->
                view.setOnClickListener {
                    Toast.makeText(context, R.string.coming_later, Toast.LENGTH_SHORT).show()
                }
            }
            seekBar.setOnSeekBarChangeListener(seekListener)

            val resize = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> resizeArtwork() }
            root.addOnLayoutChangeListener(resize)
            playerContent.addOnLayoutChangeListener(resize)
        }
    }

    fun setVisible(show: Boolean) {
        visible = show
        binding.root.isVisible = show
        if (!show) seekGesture = null
        updateArtworkRequest()
    }

    fun render(update: PlaybackState) = with(binding) {
        val trackChanged = update.mediaId != state.mediaId
        if (trackChanged) {
            albumArtwork.setImageDrawable(null)
            albumArtwork.isVisible = false
            artworkFallback.isVisible = true
        }
        state = update
        updateArtworkRequest()

        val hasTrack = update.mediaId != null
        val title = update.title ?: context.getString(
            if (hasTrack) R.string.unknown_track else R.string.no_track_selected
        )
        val titleChanged = trackTitle.text != title
        if (titleChanged) trackTitle.text = title
        val artist = update.artist ?: context.getString(R.string.unknown_artist)
        val artistChanged = trackArtist.text != artist
        if (artistChanged) trackArtist.text = artist
        if (hasTrack && (trackChanged || titleChanged || artistChanged)) {
            logMetadata {
                "player id=${update.mediaId} displayedTitle=${trackTitle.text} displayedArtist=${trackArtist.text}"
            }
        }
        trackArtist.isVisible = hasTrack
        val details = audioDetails(update)
        if (audioInfo.text != details) audioInfo.text = details
        audioInfo.isVisible = hasTrack
        val error = when {
            update.hasPlaybackError -> R.string.playback_error
            update.connectionFailed -> R.string.playback_connection_error
            else -> null
        }
        playerStatus.isVisible = error != null
        if (error != null) playerStatus.setText(error)

        playPause.setAvailable(hasTrack && update.isConnected)
        playPause.setImageResource(if (update.willPlay) R.drawable.ic_player_pause else R.drawable.ic_player_play)
        playPause.contentDescription = context.getString(if (update.willPlay) R.string.pause else R.string.play)
        previousTrack.setAvailable(update.canSkipPrevious)
        nextTrack.setAvailable(update.canSkipNext)
        shuffle.setAvailable(hasTrack && update.canShuffle)
        shuffle.setActive(update.shuffleEnabled)
        shuffle.contentDescription = context.getString(if (update.shuffleEnabled) R.string.shuffle_on else R.string.shuffle_off)
        repeat.setAvailable(hasTrack && update.canRepeat)
        repeat.setActive(update.repeatMode != Player.REPEAT_MODE_OFF)
        repeat.setImageResource(
            if (update.repeatMode == Player.REPEAT_MODE_ONE) R.drawable.ic_player_repeat_one else R.drawable.ic_player_repeat
        )
        repeat.contentDescription = context.getString(
            when (update.repeatMode) {
                Player.REPEAT_MODE_ONE -> R.string.repeat_one
                Player.REPEAT_MODE_ALL -> R.string.repeat_all
                else -> R.string.repeat_off
            }
        )
        seekBar.isEnabled = update.canSeek && update.durationMs != null
        val duration = update.durationMs?.let(::formatTime) ?: context.getString(R.string.unknown_duration)
        if (totalTime.text != duration) totalTime.text = duration
        renderProgress()
    }

    fun renderProgress() = with(binding) {
        if (!visible || seekGesture?.mediaId?.let { it == state.mediaId } == true) return@with
        val position = playback.positionMs(state.mediaId)
        val duration = state.durationMs
        seekBar.progress = if (duration != null) {
            ((position.coerceAtMost(duration).toDouble() / duration) * seekBar.max).roundToInt()
        } else {
            0
        }
        showElapsed(position)
    }

    suspend fun collectArtwork() {
        artworkRequest.collectLatest { request ->
            if (request == null) return@collectLatest
            val bitmap = artwork.load(request.mediaId.toUri(), request.width)
            if (visible && artworkRequest.value == request && playback.state.value.mediaId == request.mediaId) {
                binding.albumArtwork.setImageBitmap(bitmap)
                binding.albumArtwork.isVisible = bitmap != null
                binding.artworkFallback.isVisible = bitmap == null
            }
        }
    }

    private val seekListener: SeekBar.OnSeekBarChangeListener
        get() = object : SeekBar.OnSeekBarChangeListener {
            override fun onStartTrackingTouch(seekBar: SeekBar) {
                seekGesture = currentSeekTarget()
            }

            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                val gesture = seekGesture
                val target = gesture ?: currentSeekTarget() ?: return
                if (target.mediaId != state.mediaId) return
                val position = target.position(progress, seekBar.max)
                showElapsed(position)
                if (gesture == null) playback.seek(target.mediaId, position)
            }

            override fun onStopTrackingTouch(seekBar: SeekBar) {
                val target = seekGesture
                seekGesture = null
                if (target != null && target.mediaId == state.mediaId) {
                    playback.seek(target.mediaId, target.position(seekBar.progress, seekBar.max))
                }
                renderProgress()
            }
        }

    private fun SeekGesture.position(progress: Int, max: Int): Long =
        (durationMs * (progress.toDouble() / max)).roundToLong()

    private fun currentSeekTarget(): SeekGesture? {
        if (!state.canSeek) return null
        val mediaId = state.mediaId ?: return null
        val duration = state.durationMs ?: return null
        return SeekGesture(mediaId, duration)
    }

    private fun resizeArtwork() = with(binding) {
        if (!visible || root.width <= 0 || root.height <= 0) return@with
        val contentWidth = root.width.coerceAtMost(dp(520))
        val playSize = if (contentWidth >= dp(304)) dp(72) else dp(64)
        val sidePadding = ((contentWidth - playSize - dp(192)) / 2).coerceIn(0, dp(20))
        if (playerContent.paddingStart != sidePadding) {
            playerContent.setPaddingRelative(sidePadding, 0, sidePadding, 0)
        }
        val playParams = playPause.layoutParams
        if (playParams.width != playSize) {
            playParams.width = playSize
            playParams.height = playSize
            playPause.layoutParams = playParams
        }
        val contentParams = playerContent.layoutParams
        if (contentParams.width != contentWidth) {
            contentParams.width = contentWidth
            playerContent.layoutParams = contentParams
        }
        val availableWidth = (contentWidth - playerContent.paddingStart - playerContent.paddingEnd).coerceAtLeast(1)
        val fixedHeight = (playerContent.height - artworkFrame.height).coerceAtLeast(0)
        val minArtwork = dp(128).coerceAtMost(availableWidth)
        val side = (root.height - fixedHeight).coerceIn(minArtwork, availableWidth)
        val artParams = artworkFrame.layoutParams
        if (artParams.width != side || artParams.height != side) {
            artParams.width = side
            artParams.height = side
            artworkFrame.layoutParams = artParams
        }
        updateArtworkRequest()
    }

    private fun updateArtworkRequest() {
        val side = binding.artworkFrame.layoutParams.width
        artworkRequest.value = state.mediaId?.takeIf { visible && side > 0 }
            ?.let { ArtworkRequest(it, side) }
    }

    private fun dp(dp: Int): Int = (dp * context.resources.displayMetrics.density).roundToInt()

    private fun ImageButton.setAvailable(available: Boolean) {
        isEnabled = available
        alpha = if (available) 1f else 0.35f
    }

    private fun ImageButton.setActive(active: Boolean) {
        val color = if (active) R.color.player_champagne else R.color.player_ivory
        imageTintList = ColorStateList.valueOf(ContextCompat.getColor(context, color))
    }

    private fun showElapsed(position: Long) {
        val value = formatTime(position)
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

    private fun audioDetails(state: PlaybackState): String = buildList {
        val codec = when (val mime = state.audioMimeType) {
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
        if (codec != null) add(codec)
        state.bitDepth?.let { add(context.getString(R.string.audio_bit_depth, it)) }
        state.sampleRate?.let {
            add(context.getString(R.string.audio_sample_rate, rateFormat.format(it / 1000.0)))
        }
    }.joinToString(context.getString(R.string.audio_info_separator))
        .ifEmpty { context.getString(R.string.format_unavailable) }
}
