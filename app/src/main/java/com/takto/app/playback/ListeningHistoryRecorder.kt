package com.takto.app.playback

import android.os.SystemClock
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Accumulates actual playing time for the current queue entry. */
internal class ListeningHistoryRecorder(
    private val player: Player,
    private val scope: CoroutineScope,
    private val record: (String) -> Unit,
) : Player.Listener {
    private var mediaId: String? = null
    private var index = -1
    private var elapsed = 0L
    private var started: Long? = null
    private var recorded = false
    private var repeat = false
    private var timer: Job? = null

    init {
        player.addListener(this)
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        repeat = repeat || reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT
    }

    override fun onEvents(player: Player, events: Player.Events) {
        if (!events.containsAny(
                Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_IS_PLAYING_CHANGED,
                Player.EVENT_TIMELINE_CHANGED,
            )) return
        val current = player.currentMediaItem?.mediaId
        val currentIndex = player.currentMediaItemIndex
        if (current != mediaId || currentIndex != index || repeat) {
            timer?.cancel()
            timer = null
            mediaId = current
            index = currentIndex
            elapsed = 0
            started = null
            recorded = false
            repeat = false
        }
        if (current == null || recorded) return
        val now = SystemClock.elapsedRealtime()
        val threshold = qualifyingTime(player.duration)
        if (!player.isPlaying) {
            timer?.cancel()
            timer = null
            started?.let { elapsed += now - it }
            started = null
            if (elapsed >= threshold) finish(current)
        } else if (started == null) {
            started = now
            timer = scope.launch {
                delay((threshold - elapsed).coerceAtLeast(0))
                if (player.isPlaying) finish(current)
            }
        }
    }

    fun close() {
        timer?.cancel()
        player.removeListener(this)
    }

    private fun finish(id: String) {
        recorded = true
        started = null
        record(id)
    }

    companion object {
        internal fun qualifyingTime(duration: Long) =
            if (duration > 0) (duration / 2).coerceIn(1_000, 10_000) else 10_000L
    }
}
