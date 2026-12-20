package com.takto.app.playback

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ShuffleOrder
import com.takto.app.R
import com.takto.app.library.Track
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.FileNotFoundException

/** Main-thread ownership of the one cold restore attempt. Temporary failures can be retried explicitly. */
internal class PlaybackRestoreGate {
    private enum class State { READY, READING, DONE }
    private var state = State.READY
    private var retryRequested = false

    fun begin(): Boolean {
        if (state == State.READING) retryRequested = true
        if (state != State.READY) return false
        retryRequested = false
        state = State.READING
        return true
    }

    fun finish(): Boolean {
        if (state != State.READING) return false
        state = State.DONE
        return true
    }

    fun retryLater(): Boolean {
        if (state != State.READING) return false
        state = State.READY
        return retryRequested
    }

    fun abandon() {
        state = State.DONE
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
internal class PlaybackSessionCoordinator(
    private val context: Context,
    private val player: ExoPlayer,
    private val store: PlaybackSessionStore,
) : Player.Listener {
    private val gate = PlaybackRestoreGate()
    private val playbackScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val writes = Channel<PlaybackSessionSnapshot?>(Channel.CONFLATED)
    private var source: String? = null
    val queueSource get() = source
    private var hasQueue = false
    private var previousQueue = emptyList<String>()
    private var previousOrder = emptyList<Int>()
    private val previousWriter = lastWriter
    private val storageReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_MEDIA_MOUNTED) restore()
        }
    }

    init {
        // Drain the last checkpoint even if the service's main-thread scope has shut down.
        lastWriter = CoroutineScope(Dispatchers.IO).launch {
            previousWriter?.join()
            for (snapshot in writes) {
                try {
                    if (snapshot == null) store.clear() else store.save(snapshot)
                } catch (exception: Exception) {
                    if (exception is CancellationException) throw exception
                    Log.w(TAG, "Could not save playback session", exception)
                }
            }
        }
        player.addListener(this)
        ContextCompat.registerReceiver(context, storageReceiver, IntentFilter(Intent.ACTION_MEDIA_MOUNTED).apply {
            addDataScheme("file")
        }, ContextCompat.RECEIVER_NOT_EXPORTED)
        playbackScope.launch {
            while (isActive) {
                delay(15_000)
                if (player.isPlaying) checkpoint()
            }
        }
        restore()
    }

    fun restore() {
        if (player.mediaItemCount != 0 || player.playWhenReady || !gate.begin()) return
        playbackScope.launch {
            val result = try {
                withContext(Dispatchers.IO) {
                    previousWriter?.join()
                    readSession()
                }
            } catch (exception: Exception) {
                if (exception is CancellationException) throw exception
                Log.w(TAG, "Could not read playback session", exception)
                Restore.Temporary
            }
            if (result == Restore.Temporary) {
                Log.d(TAG, "Saved session is temporarily unavailable")
                if (gate.retryLater()) restore()
                return@launch
            }
            if (!gate.finish() || player.mediaItemCount != 0 || player.playWhenReady) return@launch
            when (result) {
                is Restore.Valid -> {
                    val saved = result.snapshot
                    source = saved.source
                    player.playWhenReady = false
                    player.setMediaItems(result.items, saved.index, saved.positionMs)
                    player.setShuffleOrder(ShuffleOrder.DefaultShuffleOrder(saved.shuffleOrder.toIntArray(), System.nanoTime()))
                    player.shuffleModeEnabled = saved.shuffle
                    player.repeatMode = saved.repeatMode
                    player.setPlaybackSpeed(saved.speed)
                    player.prepare()
                }
                Restore.Invalid -> writes.trySend(null)
                else -> Unit
            }
        }
    }

    fun userCommand(command: Int) {
        if (command == Player.COMMAND_CHANGE_MEDIA_ITEMS ||
            command == Player.COMMAND_SET_MEDIA_ITEM ||
            command == Player.COMMAND_PLAY_PAUSE || command == Player.COMMAND_STOP
        ) {
            gate.abandon()
        }
    }

    fun setSource(value: String?) {
        gate.abandon()
        source = value
        checkpoint()
    }

    override fun onEvents(player: Player, events: Player.Events) {
        if (events.containsAny(Player.EVENT_TIMELINE_CHANGED, Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED)) {
            previousQueue = emptyList()
            previousOrder = emptyList()
        }
        if (events.containsAny(
                Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_TIMELINE_CHANGED,
                Player.EVENT_PLAY_WHEN_READY_CHANGED, Player.EVENT_POSITION_DISCONTINUITY,
                Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED, Player.EVENT_REPEAT_MODE_CHANGED,
                Player.EVENT_PLAYBACK_PARAMETERS_CHANGED, Player.EVENT_PLAYBACK_STATE_CHANGED,
            )) checkpoint()
    }

    fun close() {
        checkpoint()
        player.removeListener(this)
        context.unregisterReceiver(storageReceiver)
        playbackScope.cancel()
        writes.close()
    }

    private fun checkpoint() {
        if (player.mediaItemCount == 0) {
            if (hasQueue) {
                writes.trySend(null)
                hasQueue = false
                source = null
            }
            return
        }
        if (player.currentMediaItemIndex !in 0 until player.mediaItemCount) return
        gate.abandon()
        if (previousQueue.size != player.mediaItemCount) {
            previousQueue = List(player.mediaItemCount) { player.getMediaItemAt(it).mediaId }
            val timeline = player.currentTimeline
            previousOrder = buildList {
                var next = timeline.getFirstWindowIndex(true)
                while (next != C.INDEX_UNSET && size < player.mediaItemCount) {
                    add(next)
                    next = timeline.getNextWindowIndex(next, Player.REPEAT_MODE_OFF, true)
                }
            }.takeIf { it.size == player.mediaItemCount } ?: previousQueue.indices.toList()
        }
        hasQueue = true
        writes.trySend(PlaybackSessionSnapshot(
            queue = previousQueue, shuffleOrder = previousOrder, index = player.currentMediaItemIndex,
            positionMs = player.currentPosition.coerceAtLeast(0), shuffle = player.shuffleModeEnabled,
            repeatMode = player.repeatMode, source = source, updatedAt = System.currentTimeMillis(),
            speed = player.playbackParameters.speed,
        ))
    }

    private suspend fun readSession(): Restore {
        val saved = store.load() ?: return Restore.None
        val permission = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO
            else Manifest.permission.READ_EXTERNAL_STORAGE
        if (ContextCompat.checkSelfPermission(context, permission) != PackageManager.PERMISSION_GRANTED)
            return Restore.Temporary

        val tracks = store.tracks(saved.queue).associateBy { it.uri.toString() }
        Log.d(TAG, "Resolved ${tracks.size} tracks for ${saved.queue.size} saved queue entries")
        val available = mutableMapOf<String, Track>()
        val volumes = if (Build.VERSION.SDK_INT >= 29) MediaStore.getExternalVolumeNames(context) else emptySet()
        for (id in saved.queue.distinct()) {
            val uri = Uri.parse(id)
            if (uri.scheme != "content" || uri.authority != MediaStore.AUTHORITY) continue
            val track = tracks[id]
            val volume = track?.volume?.takeIf { it.isNotBlank() } ?: uri.pathSegments.firstOrNull() ?: continue
            if (Build.VERSION.SDK_INT >= 29 && volume != MediaStore.VOLUME_EXTERNAL &&
                volume != "internal" && volume !in volumes) return Restore.Temporary
            if (track == null) continue
            try {
                context.contentResolver.openFileDescriptor(uri, "r")?.use { available[id] = track }
                    ?: return Restore.Temporary
            } catch (_: FileNotFoundException) {
                // A missing item on a mounted volume is skipped. A vanished volume is retried.
                if (Build.VERSION.SDK_INT >= 29 && volume in volumes &&
                    volume !in MediaStore.getExternalVolumeNames(context)) return Restore.Temporary
            } catch (_: SecurityException) {
                return Restore.Temporary
            }
        }
        val remapped = saved.remap(available.mapValues { it.value.durationMs }) ?: return Restore.Invalid
        return Restore.Valid(remapped, remapped.queue.map { mediaItem(available.getValue(it)) })
    }

    private fun mediaItem(track: Track): MediaItem = MediaItem.Builder()
        .setMediaId(track.uri.toString())
        .setUri(track.uri)
        .setRequestMetadata(MediaItem.RequestMetadata.Builder().setMediaUri(track.uri).build())
        .setMediaMetadata(MediaMetadata.Builder()
            .setTitle(track.metadata.title ?: context.getString(R.string.unknown_track))
            .setArtist(track.metadata.artist ?: context.getString(R.string.unknown_artist))
            .setAlbumTitle(track.metadata.album)
            .setTrackNumber(track.metadata.trackNumber)
            .build())
        .build()

    private sealed interface Restore {
        data object None : Restore
        data object Invalid : Restore
        data object Temporary : Restore
        data class Valid(val snapshot: PlaybackSessionSnapshot, val items: List<MediaItem>) : Restore
    }

    private companion object {
        const val TAG = "PlaybackPersistence"
        // Service lifetimes can overlap only while their asynchronous final writes drain.
        // Coordinators are constructed on the application's main looper.
        var lastWriter: Job? = null
    }
}
