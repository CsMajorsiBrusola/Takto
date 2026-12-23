package com.takto.app.playback

import android.os.Handler
import android.os.SystemClock
import androidx.media3.exoplayer.ExoPlayer
import kotlin.math.min

internal class PlaybackVolumeFade(
    private val player: ExoPlayer,
    private val handler: Handler,
) {
    enum class Kind { TRANSITION, SLEEP }

    private val baseVolume = player.volume
    private var frame: Runnable? = null
    private var activeKind: Kind? = null
    private var targetVolume = baseVolume
    private var startedAt = 0L
    private var durationMs = 0L
    private var startVolume = baseVolume
    private var onComplete: (() -> Unit)? = null

    fun isActive(kind: Kind) = activeKind == kind
    fun isFadingOut(kind: Kind) = activeKind == kind && targetVolume == 0f && startVolume > 0f
    fun isFadingIn(kind: Kind) = activeKind == kind && targetVolume == baseVolume && startVolume < baseVolume

    fun fadeIn(durationMs: Long, kind: Kind) {
        cancel(restore = false)
        if (durationMs <= 0L || baseVolume <= 0f) {
            player.volume = baseVolume
            return
        }
        player.volume = 0f
        animateTo(baseVolume, durationMs, kind)
    }

    fun fadeOut(durationMs: Long, kind: Kind, onComplete: () -> Unit = {}) {
        if (durationMs <= 0L) {
            cancel(restore = false)
            player.volume = 0f
            onComplete()
            return
        }
        animateTo(0f, durationMs, kind, onComplete)
    }

    fun cancel(kind: Kind, restore: Boolean) {
        if (activeKind != kind) return
        cancel(restore)
    }

    fun restore() {
        cancel(restore = true)
    }

    private fun animateTo(target: Float, duration: Long, kind: Kind, complete: () -> Unit = {}) {
        cancel(restore = false)
        startVolume = player.volume
        targetVolume = target
        activeKind = kind
        startedAt = SystemClock.elapsedRealtime()
        durationMs = duration.coerceAtLeast(1L)
        onComplete = complete
        val task = object : Runnable {
            override fun run() {
                if (activeKind != kind) return
                val fraction = min(1f, (SystemClock.elapsedRealtime() - startedAt).toFloat() / durationMs)
                player.volume = startVolume + (targetVolume - startVolume) * fraction
                if (fraction >= 1f) {
                    frame = null
                    activeKind = null
                    onComplete?.invoke()
                    onComplete = null
                } else {
                    handler.postDelayed(this, 16L)
                }
            }
        }
        frame = task
        handler.post(task)
    }

    private fun cancel(restore: Boolean) {
        frame?.let(handler::removeCallbacks)
        frame = null
        activeKind = null
        onComplete = null
        if (restore) player.volume = baseVolume
    }
}
