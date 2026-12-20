package com.takto.app.ui.landscape

import android.graphics.Bitmap
import android.graphics.Color
import android.util.LruCache
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.core.net.toUri
import androidx.media3.common.Player
import com.takto.app.PlayerPresenter
import com.takto.app.R
import com.takto.app.playback.LocalArtwork
import com.takto.app.playback.PlaybackConnection
import com.takto.app.playback.PlaybackState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.WeakHashMap
import kotlin.math.roundToInt
import kotlin.math.roundToLong

internal class LandscapeCassettePresenter(
    private val view: CassetteView,
    private val playback: PlaybackConnection,
    private val artwork: LocalArtwork,
) : PlayerPresenter {
    private data class SeekTarget(val mediaId: String, val durationMs: Long)

    private val context = view.context
    private val finish = CassetteFinishPreferences(context)
    private val artworkRequest = MutableStateFlow<String?>(null)
    private var state = PlaybackState()
    private var visible = false
    private var active = false
    private var disposed = false
    private var seeking: SeekTarget? = null
    private var pendingToast: Toast? = null
    private var announcedError = 0

    init {
        view.visibility = View.GONE
        view.play.setOnClickListener { playback.togglePlayback() }
        view.previous.setOnClickListener { playback.previous() }
        view.next.setOnClickListener { playback.next() }
        view.shuffle.setOnClickListener { playback.toggleShuffle() }
        view.repeat.setOnClickListener { playback.cycleRepeat() }
        view.sound.contentDescription = context.getString(R.string.sound_settings)
        view.sound.setOnClickListener { explain(R.string.takto_cassette_sound_unavailable) }
        view.lyrics.contentDescription = context.getString(R.string.lyrics)
        view.lyrics.setOnClickListener { explain(R.string.takto_cassette_lyrics_unavailable) }
        view.seek.onStart = ::startSeek
        view.seek.onPreview = view::showProgress
        view.seek.onCommit = ::commitSeek
        view.seek.onCancel = ::cancelSeek
        view.seek.onAdjust = { fraction -> seekTarget()?.let { seekTo(it, fraction) } ?: false }
    }

    override fun render(update: PlaybackState) {
        if (disposed) return
        val previousId = state.mediaId
        state = update
        if (seeking != null && seeking != seekTarget()) view.seek.cancelGesture()
        if (previousId != update.mediaId) {
            applyFinish(cachedTint(update.mediaId))
            view.title.restart()
            view.artist.restart()
        }
        refreshArtworkRequest()
        val available = update.isConnected && update.mediaId != null
        val title = update.title ?: context.getString(
            if (update.mediaId == null) R.string.no_track_selected else R.string.unknown_track,
        )
        view.title.setTextIfChanged(title)
        view.artist.setTextIfChanged(
            (update.artist ?: context.getString(R.string.unknown_artist)).uppercase(Locale.getDefault()),
        )
        view.format.setTextIfChanged(formatLabel(update))
        view.play.isEnabled = available
        view.play.icon = if (update.willPlay) CassetteControl.Icon.PAUSE else CassetteControl.Icon.PLAY
        view.play.describe(if (update.willPlay) R.string.pause else R.string.play)
        view.previous.isEnabled = available && update.canSkipPrevious
        view.previous.describe(R.string.previous_track)
        view.next.isEnabled = available && update.canSkipNext
        view.next.describe(R.string.next_track)
        view.shuffle.isEnabled = available && update.canShuffle
        view.shuffle.isSelected = update.shuffleEnabled
        view.shuffle.describe(if (update.shuffleEnabled) R.string.shuffle_on else R.string.shuffle_off)
        view.repeat.isEnabled = available && update.canRepeat
        view.repeat.isSelected = update.repeatMode != Player.REPEAT_MODE_OFF
        view.repeat.icon = if (update.repeatMode == Player.REPEAT_MODE_ONE) {
            CassetteControl.Icon.REPEAT_ONE
        } else {
            CassetteControl.Icon.REPEAT
        }
        view.repeat.describe(when (update.repeatMode) {
            Player.REPEAT_MODE_ONE -> R.string.repeat_one
            Player.REPEAT_MODE_ALL -> R.string.repeat_all
            else -> R.string.repeat_off
        })
        view.seek.isEnabled = seekTarget() != null
        renderProgress()
        updateMotion()
        announceError()
    }

    override fun renderProgress() {
        if (!visible || disposed || seeking != null) return
        val duration = state.durationMs
        val progress = if (duration != null && duration > 0 && state.mediaId != null) {
            (playback.positionMs(state.mediaId).toDouble() / duration).coerceIn(0.0, 1.0).toFloat()
        } else {
            0f
        }
        view.showProgress(progress)
    }

    override fun setVisible(show: Boolean) {
        if (disposed) return
        visible = show
        view.visibility = if (show) View.VISIBLE else View.GONE
        syncPresentation()
    }

    override fun setActive(active: Boolean) {
        if (disposed) return
        this.active = active
        syncPresentation()
    }

    private fun syncPresentation() {
        if (visible && active) applyFinish(cachedTint(state.mediaId))
        if (!active || !visible) {
            view.seek.cancelGesture()
            pendingToast?.cancel()
            pendingToast = null
        }
        refreshArtworkRequest()
        renderProgress()
        updateMotion()
        announceError()
    }

    override suspend fun collectArtwork() {
        artworkRequest.collectLatest { mediaId ->
            if (mediaId == null) return@collectLatest
            val cache = tintCaches.getOrPut(artwork) { LruCache(24) }
            val tint = cache.get(mediaId) ?: run {
                val bitmap = artwork.load(mediaId.toUri(), 128)
                val extracted = withContext(Dispatchers.Default) { palette(bitmap) }
                cache.put(mediaId, extracted)
                extracted
            }
            if (!disposed && artworkRequest.value == mediaId) applyFinish(tint)
        }
    }

    private fun applyFinish(artworkTint: Int) {
        val custom = finish.load()
        view.setTint(custom ?: artworkTint, customFinish = custom != null)
    }

    override fun dispose() {
        if (disposed) return
        disposed = true
        view.setMoving(false)
        view.seek.cancelGesture()
        view.seek.onStart = null
        view.seek.onPreview = null
        view.seek.onCommit = null
        view.seek.onCancel = null
        view.seek.onAdjust = null
        artworkRequest.value = null
        pendingToast?.cancel()
        pendingToast = null
        listOf(view.play, view.previous, view.next, view.shuffle, view.repeat, view.sound, view.lyrics)
            .forEach { it.setOnClickListener(null) }
    }

    private fun explain(message: Int) {
        pendingToast?.cancel()
        pendingToast = Toast.makeText(context, message, Toast.LENGTH_SHORT).also { it.show() }
    }

    private fun announceError() {
        val error = when {
            state.hasPlaybackError -> R.string.playback_error
            state.connectionFailed -> R.string.playback_connection_error
            else -> 0
        }
        if (error == 0) {
            announcedError = 0
        } else if (active && visible && error != announcedError) {
            announcedError = error
            explain(error)
        }
    }

    private fun cachedTint(mediaId: String?): Int =
        mediaId?.let { tintCaches[artwork]?.get(it) } ?: DEFAULT_LABEL_COLOR

    private fun refreshArtworkRequest() {
        artworkRequest.value = state.mediaId.takeIf { visible && active && !disposed }
    }

    private fun updateMotion() {
        view.setMoving(visible && active && !disposed && state.isPlaying && seeking == null)
    }

    private fun seekTarget(): SeekTarget? {
        val mediaId = state.mediaId ?: return null
        val duration = state.durationMs ?: return null
        if (!state.isConnected || !state.canSeek || duration <= 0) return null
        return SeekTarget(mediaId, duration)
    }

    private fun startSeek(fraction: Float): Boolean {
        if (!active || !visible) return false
        seeking = seekTarget() ?: return false
        view.showProgress(fraction)
        updateMotion()
        return true
    }

    private fun commitSeek(fraction: Float) {
        val target = seeking
        seeking = null
        if (target == null || !seekTo(target, fraction)) renderProgress()
        updateMotion()
    }

    private fun cancelSeek() {
        seeking = null
        renderProgress()
        updateMotion()
    }

    private fun seekTo(target: SeekTarget, fraction: Float): Boolean {
        if (!active || !visible || disposed || target != seekTarget()) return false
        val latest = playback.state.value
        if (!latest.canSeek || latest.mediaId != target.mediaId || latest.durationMs != target.durationMs) return false
        view.showProgress(fraction)
        playback.seek(target.mediaId, (target.durationMs * fraction.toDouble()).roundToLong())
        return true
    }

    private fun formatLabel(state: PlaybackState): String {
        val mime = state.audioMimeType
        val codec = when (mime) {
            "audio/flac" -> "FLAC"
            "audio/mpeg" -> "MP3"
            "audio/mpeg-L2" -> "MP2"
            "audio/mp4a-latm" -> "AAC"
            "audio/alac" -> "ALAC"
            "audio/raw" -> "PCM"
            "audio/opus" -> "OPUS"
            "audio/vorbis" -> "VORBIS"
            else -> mime?.takeIf { it.startsWith("audio/") }
                ?.substringAfter('/')?.removePrefix("x-")?.uppercase(Locale.ROOT)
        }
        val bits = state.bitDepth?.let {
            context.getString(R.string.audio_bit_depth, it).uppercase(Locale.getDefault())
        }
        return listOfNotNull(codec, bits).joinToString(context.getString(R.string.audio_info_separator))
    }

    private fun TextView.setTextIfChanged(value: String) {
        if (text != value) text = value
    }

    private fun CassetteControl.describe(label: Int) {
        val value = context.getString(label)
        if (contentDescription != value) contentDescription = value
    }

    private companion object {
        val tintCaches = WeakHashMap<LocalArtwork, LruCache<String, Int>>()

        fun palette(bitmap: Bitmap?): Int {
            if (bitmap == null) return DEFAULT_LABEL_COLOR
            val scale = 24f / maxOf(bitmap.width, bitmap.height)
            val width = (bitmap.width * scale).roundToInt().coerceAtLeast(1)
            val height = (bitmap.height * scale).roundToInt().coerceAtLeast(1)
            val sample = Bitmap.createScaledBitmap(bitmap, width, height, true)
            val pixels = IntArray(width * height)
            try {
                sample.getPixels(pixels, 0, width, 0, 0, width, height)
            } finally {
                if (sample !== bitmap) sample.recycle()
            }
            val counts = mutableMapOf<Int, ColorBin>()
            for (pixel in pixels) {
                if (Color.alpha(pixel) < 128) continue
                val red = Color.red(pixel)
                val green = Color.green(pixel)
                val blue = Color.blue(pixel)
                val key = ((red shr 5) shl 6) or ((green shr 5) shl 3) or (blue shr 5)
                val bin = counts.getOrPut(key) { ColorBin() }
                bin.count++
                bin.red += red
                bin.green += green
                bin.blue += blue
            }
            val best = counts.values.maxByOrNull { it.count } ?: return DEFAULT_LABEL_COLOR
            return muted(best.red.toFloat() / best.count, best.green.toFloat() / best.count, best.blue.toFloat() / best.count)
        }

        fun muted(red: Float, green: Float, blue: Float): Int {
            val r = red / 255f
            val g = green / 255f
            val b = blue / 255f
            val high = maxOf(r, g, b)
            val low = minOf(r, g, b)
            val chroma = high - low
            if (chroma < .05f) {
                val gray = (168f + (high + low) * 15f).roundToInt()
                return Color.rgb(gray, gray, gray)
            }
            val rawHue = when (high) {
                r -> (g - b) / chroma
                g -> 2f + (b - r) / chroma
                else -> 4f + (r - g) / chroma
            }
            val hue = (rawHue * 60f + 360f) % 360f
            val saturation = minOf(.27f, .15f + chroma * .18f)
            val lightness = .68f + (high + low) * .045f
            val hslChroma = (1f - kotlin.math.abs(2f * lightness - 1f)) * saturation
            val value = lightness + hslChroma * .5f
            return Color.HSVToColor(floatArrayOf(hue, hslChroma / value, value))
        }
    }

    private class ColorBin(var count: Int = 0, var red: Int = 0, var green: Int = 0, var blue: Int = 0)
}
