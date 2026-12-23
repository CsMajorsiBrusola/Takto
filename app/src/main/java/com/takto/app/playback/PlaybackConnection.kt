package com.takto.app.playback

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.audiofx.AudioEffect
import android.os.Bundle
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaLibraryInfo
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.metadata.id3.TextInformationFrame
import androidx.media3.extractor.metadata.id3.BinaryFrame
import androidx.media3.extractor.metadata.vorbis.VorbisComment
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.takto.app.R
import com.takto.app.library.Track
import com.takto.app.logMetadata
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.CancellationException
import java.util.concurrent.ExecutionException

internal data class PlaybackState(
    val mediaId: String? = null,
    val title: String? = null,
    val artist: String? = null,
    val audioMimeType: String? = null,
    val sampleRate: Int? = null,
    val bitDepth: Int? = null,
    val durationMs: Long? = null,
    val positionMs: Long = 0,
    val willPlay: Boolean = false,
    val isPlaying: Boolean = false,
    val canSeek: Boolean = false,
    val canSkipPrevious: Boolean = false,
    val canSkipNext: Boolean = false,
    val canShuffle: Boolean = false,
    val canRepeat: Boolean = false,
    val shuffleEnabled: Boolean = false,
    val repeatMode: Int = Player.REPEAT_MODE_OFF,
    val isConnected: Boolean = false,
    val connectionFailed: Boolean = false,
    val hasPlaybackError: Boolean = false,
    val albumTitle: String? = null,
    val lyrics: String? = null,
)

internal class PlaybackConnection(private val context: Context) {
    internal data class QueueEntry(val index: Int, val item: MediaItem, val uid: Any)
    internal data class QueueSnapshot(
        val current: QueueEntry?, val upcoming: List<QueueEntry>, val ids: List<String>,
        val source: String? = null, val version: Long = 0L,
    )
    private var connection: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private val mutableState = MutableStateFlow(PlaybackState())
    val state = mutableState.asStateFlow()
    private val timer = MutableStateFlow(0L)
    val sleepDeadline = timer.asStateFlow()
    private val queueChanges = MutableStateFlow(0L)
    val queueRevision = queueChanges.asStateFlow()
    private val positionChanges = MutableStateFlow(0L)
    val positionRevision = positionChanges.asStateFlow()
    val lyricsCache = ActiveLyricsCache()

    fun setSleepTimer(minutes: Int) = requestTimer(Bundle().apply {
        putInt(PlaybackService.SLEEP_MINUTES, minutes)
    })

    private fun requestTimer(args: Bundle = Bundle.EMPTY) {
        val player = controller ?: return
        if (!player.availableSessionCommands.contains(PlaybackService.SLEEP_COMMAND)) return
        val result = player.sendCustomCommand(PlaybackService.SLEEP_COMMAND, args)
        result.addListener({
            if (controller === player) runCatching { result.get() }.getOrNull()?.let {
                if (it.resultCode == SessionResult.RESULT_SUCCESS) {
                    timer.value = it.extras.getLong(PlaybackService.SLEEP_DEADLINE)
                }
            }
        }, ContextCompat.getMainExecutor(context))
    }

    fun queueSnapshot(): QueueSnapshot {
        val player = controller ?: return QueueSnapshot(null, emptyList(), emptyList())
        if (!player.isCommandAvailable(Player.COMMAND_GET_TIMELINE)) {
            return QueueSnapshot(null, emptyList(), emptyList())
        }
        val timeline = player.currentTimeline
        val current = player.currentMediaItemIndex
        val ids = List(player.mediaItemCount) { player.getMediaItemAt(it).mediaId }
        if (current !in ids.indices) return QueueSnapshot(null, emptyList(), ids)
        val window = androidx.media3.common.Timeline.Window()
        fun entry(index: Int) = QueueEntry(index, player.getMediaItemAt(index), timeline.getWindow(index, window).uid)
        val upcoming = buildList {
            val nextMode = if (player.repeatMode == Player.REPEAT_MODE_ALL) Player.REPEAT_MODE_ALL
                else Player.REPEAT_MODE_OFF
            var index = timeline.getNextWindowIndex(current, nextMode, player.shuffleModeEnabled)
            while (index != C.INDEX_UNSET && index != current) {
                add(entry(index))
                index = timeline.getNextWindowIndex(index, nextMode, player.shuffleModeEnabled)
            }
        }
        val extras = player.sessionExtras
        return QueueSnapshot(entry(current), upcoming, ids,
            extras.getString(PlaybackService.SOURCE_KEY), extras.getLong(PlaybackService.QUEUE_VERSION))
    }

    fun removeUpcoming(snapshot: QueueSnapshot, entry: QueueEntry) {
        editUpcoming(snapshot, entry)
    }

    fun moveUpcoming(snapshot: QueueSnapshot, entry: QueueEntry, target: QueueEntry) {
        if (target != entry && target in snapshot.upcoming) editUpcoming(snapshot, entry, target)
    }

    private fun editUpcoming(snapshot: QueueSnapshot, entry: QueueEntry, target: QueueEntry? = null) {
        val player = controller ?: return
        val command = if (target == null) PlaybackService.REMOVE_QUEUE_COMMAND else PlaybackService.MOVE_QUEUE_COMMAND
        if (entry !in snapshot.upcoming || !player.availableSessionCommands.contains(command)) return
        player.sendCustomCommand(command, Bundle().apply {
            putLong(PlaybackService.QUEUE_VERSION, snapshot.version)
            if (target != null) putInt(PlaybackService.QUEUE_TARGET, target.index)
            putInt(PlaybackService.QUEUE_INDEX, entry.index)
            putInt(PlaybackService.QUEUE_CURRENT, snapshot.current?.index ?: C.INDEX_UNSET)
            putStringArrayList(PlaybackService.QUEUE_IDS, ArrayList(snapshot.ids))
        })
    }

    private val playerListener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            if (events.containsAny(Player.EVENT_TIMELINE_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION,
                    Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED, Player.EVENT_REPEAT_MODE_CHANGED)) {
                queueChanges.value++
            }
            publishState(
                player,
                traceMetadata = events.containsAny(
                    Player.EVENT_MEDIA_ITEM_TRANSITION,
                    Player.EVENT_MEDIA_METADATA_CHANGED,
                    Player.EVENT_TIMELINE_CHANGED,
                ),
            )
            if (events.contains(Player.EVENT_POSITION_DISCONTINUITY)) positionChanges.value++
        }
    }

    fun connect() {
        if (connection != null) return
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val pending = MediaController.Builder(context, token)
            .setListener(object : MediaController.Listener {
                override fun onExtrasChanged(controller: MediaController, extras: Bundle) {
                    if (controller === this@PlaybackConnection.controller) queueChanges.value++
                }
                override fun onCustomCommand(
                    controller: MediaController, command: SessionCommand, args: Bundle,
                ): ListenableFuture<SessionResult> {
                    if (controller === this@PlaybackConnection.controller && command == PlaybackService.SLEEP_UPDATE) {
                        timer.value = args.getLong(PlaybackService.SLEEP_DEADLINE)
                        return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                    }
                    return super.onCustomCommand(controller, command, args)
                }
                override fun onDisconnected(controller: MediaController) {
                    if (controller === this@PlaybackConnection.controller) connectionFailed()
                }
            })
            .buildAsync()
        connection = pending
        pending.addListener({
            if (connection === pending) {
                try {
                    val connected = pending.get()
                    controller = connected
                    connected.addListener(playerListener)
                    publishState(connected)
                    requestTimer()
                    retrySessionRestore()
                } catch (_: ExecutionException) {
                    connectionFailed()
                } catch (_: CancellationException) {
                    connectionFailed()
                }
            }
        }, ContextCompat.getMainExecutor(context))
    }

    fun disconnect() {
        controller?.removeListener(playerListener)
        controller = null
        val pending = connection
        connection = null
        pending?.let(MediaController::releaseFuture)
        mutableState.value = PlaybackState()
        timer.value = 0L
    }

    fun retrySessionRestore() {
        val player = controller ?: return
        if (player.availableSessionCommands.contains(PlaybackService.RESTORE_COMMAND)) {
            player.sendCustomCommand(PlaybackService.RESTORE_COMMAND, Bundle.EMPTY)
        }
    }

    fun play(tracks: List<Track>, index: Int, shuffle: Boolean? = null, source: String? = null) {
        val player = controller ?: return
        if (index !in tracks.indices || !player.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS)) return
        val sameQueue = player.isCommandAvailable(Player.COMMAND_GET_TIMELINE) &&
            player.mediaItemCount == tracks.size &&
            tracks.indices.all { player.getMediaItemAt(it).mediaId == tracks[it].uri.toString() }
        val unknownTitle = context.getString(R.string.unknown_track)
        val unknownArtist = context.getString(R.string.unknown_artist)
        if (sameQueue && player.isCommandAvailable(Player.COMMAND_SEEK_TO_MEDIA_ITEM)) {
            tracks.forEachIndexed { queueIndex, track ->
                player.updateQueuedMetadata(queueIndex, player.getMediaItemAt(queueIndex), track, unknownTitle, unknownArtist)
            }
            player.seekToDefaultPosition(index)
        } else {
            val items = tracks.map { it.toMediaItem(unknownTitle, unknownArtist) }
            val selected = items[index]
            logMetadata {
                "mediaItem create id=${selected.mediaId} itemTitle=${selected.mediaMetadata.title} " +
                    "itemArtist=${selected.mediaMetadata.artist}"
            }
            player.setMediaItems(items, index, C.TIME_UNSET)
        }
        if (shuffle != null && player.isCommandAvailable(Player.COMMAND_SET_SHUFFLE_MODE)) {
            setShuffleMode(shuffle)
        }
        if (player.availableSessionCommands.contains(PlaybackService.SOURCE_COMMAND)) {
            player.sendCustomCommand(PlaybackService.SOURCE_COMMAND, Bundle().apply {
                putString(PlaybackService.SOURCE_KEY, source)
            })
        }
        if (player.playbackState == Player.STATE_IDLE) player.prepare()
        player.play()
    }

    @androidx.annotation.OptIn(UnstableApi::class)
    fun enqueue(track: Track, playNext: Boolean): Boolean {
        val player = controller ?: return false
        if (!player.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS) ||
            !player.isCommandAvailable(Player.COMMAND_GET_TIMELINE) ||
            player.currentMediaItemIndex !in 0 until player.mediaItemCount ||
            !player.availableSessionCommands.contains(PlaybackService.QUEUE_COMMAND)
        ) return false
        val item = track.toMediaItem(context.getString(R.string.unknown_track), context.getString(R.string.unknown_artist))
        player.sendCustomCommand(PlaybackService.QUEUE_COMMAND, Bundle().apply {
            putBundle(PlaybackService.QUEUE_ITEM, item.toBundle(MediaLibraryInfo.INTERFACE_VERSION))
            putBoolean(PlaybackService.QUEUE_PLAY_NEXT, playNext)
        })
        return true
    }

    private fun Track.toMediaItem(unknownTitle: String, unknownArtist: String): MediaItem = MediaItem.Builder()
        .setMediaId(uri.toString())
        .setRequestMetadata(MediaItem.RequestMetadata.Builder().setMediaUri(uri).build())
        .setMediaMetadata(displayMetadata(unknownTitle, unknownArtist))
        .build()

    fun refreshQueueMetadata(tracks: List<Track>) {
        val player = controller ?: return
        if (tracks.isEmpty() || !player.isCommandAvailable(Player.COMMAND_GET_TIMELINE) ||
            !player.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS) || player.mediaItemCount == 0
        ) return

        val tracksById = tracks.associateBy { it.uri.toString() }
        val unknownTitle = context.getString(R.string.unknown_track)
        val unknownArtist = context.getString(R.string.unknown_artist)
        for (index in 0 until player.mediaItemCount) {
            val item = player.getMediaItemAt(index)
            val track = tracksById[item.mediaId] ?: continue
            player.updateQueuedMetadata(index, item, track, unknownTitle, unknownArtist)
        }
    }

    private fun MediaController.updateQueuedMetadata(
        index: Int,
        item: MediaItem,
        track: Track,
        unknownTitle: String,
        unknownArtist: String,
    ) {
        val existing = item.mediaMetadata
        val resolved = track.metadata
        if (existing.title == (resolved.title ?: unknownTitle) &&
            existing.artist == (resolved.artist ?: unknownArtist) &&
            existing.albumTitle == resolved.album &&
            existing.trackNumber == resolved.trackNumber
        ) return

        val updated = track.displayMetadata(unknownTitle, unknownArtist, existing)
        logMetadata {
            "mediaItem update id=${item.mediaId} previousTitle=${existing.title} " +
                "itemTitle=${updated.title} itemArtist=${updated.artist}"
        }
        val updatedItem = item.buildUpon()
            .setRequestMetadata(item.requestMetadata.buildUpon().setMediaUri(track.uri).build())
            .setMediaMetadata(updated)
            .build()
        replaceMediaItem(index, updatedItem)
    }

    private fun Track.displayMetadata(
        unknownTitle: String,
        unknownArtist: String,
        existing: MediaMetadata = MediaMetadata.EMPTY,
    ): MediaMetadata = existing.buildUpon()
        .setTitle(metadata.title ?: unknownTitle)
        .setArtist(metadata.artist ?: unknownArtist)
        .setAlbumTitle(metadata.album)
        .setTrackNumber(metadata.trackNumber)
        .build()

    fun previous() = runCommand(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM) { seekToPreviousMediaItem() }
    fun next() = runCommand(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM) { seekToNextMediaItem() }
    fun toggleShuffle() {
        val player = controller ?: return
        if (player.isCommandAvailable(Player.COMMAND_SET_SHUFFLE_MODE)) setShuffleMode(!player.shuffleModeEnabled)
    }

    private fun setShuffleMode(enabled: Boolean) {
        val player = controller ?: return
        if (!player.availableSessionCommands.contains(PlaybackService.SHUFFLE_COMMAND)) return
        player.sendCustomCommand(PlaybackService.SHUFFLE_COMMAND, Bundle().apply {
            putBoolean(PlaybackService.SHUFFLE_ENABLED, enabled)
        })
    }

    fun openEqualizer() {
        val player = controller ?: return showEqualizerUnavailable()
        if (!player.availableSessionCommands.contains(PlaybackService.EQUALIZER_COMMAND)) {
            return showEqualizerUnavailable()
        }
        val result = player.sendCustomCommand(PlaybackService.EQUALIZER_COMMAND, Bundle.EMPTY)
        result.addListener({
            if (controller !== player) return@addListener
            val sessionId = runCatching { result.get() }.getOrNull()
                ?.takeIf { it.resultCode == SessionResult.RESULT_SUCCESS }
                ?.extras?.getInt(PlaybackService.AUDIO_SESSION_ID, 0) ?: 0
            if (sessionId <= 0) return@addListener showEqualizerUnavailable()
            val intent = Intent(AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL).apply {
                putExtra(AudioEffect.EXTRA_AUDIO_SESSION, sessionId)
                putExtra(AudioEffect.EXTRA_PACKAGE_NAME, context.packageName)
                putExtra(AudioEffect.EXTRA_CONTENT_TYPE, AudioEffect.CONTENT_TYPE_MUSIC)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (intent.resolveActivity(context.packageManager) == null) {
                showEqualizerUnavailable()
            } else {
                runCatching { context.startActivity(intent) }
                    .onFailure { showEqualizerUnavailable() }
            }
        }, ContextCompat.getMainExecutor(context))
    }

    private fun showEqualizerUnavailable() {
        Toast.makeText(context, R.string.settings_equalizer_unavailable, Toast.LENGTH_SHORT).show()
    }
    fun cycleRepeat() = runCommand(Player.COMMAND_SET_REPEAT_MODE) {
        repeatMode = when (repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
    }

    fun seek(mediaId: String, positionMs: Long) = runCommand(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM) {
        if (currentMediaItem?.mediaId == mediaId) seekTo(positionMs)
    }

    fun positionMs(mediaId: String?): Long {
        val player = controller ?: return 0L
        return if (mediaId != null && player.currentMediaItem?.mediaId == mediaId) {
            player.currentPosition.coerceAtLeast(0L)
        } else {
            0L
        }
    }

    private inline fun runCommand(command: Int, action: MediaController.() -> Unit) {
        val player = controller ?: return
        if (player.isCommandAvailable(command)) player.action()
    }

    fun togglePlayback() {
        val player = controller ?: return
        when {
            player.playbackState == Player.STATE_ENDED -> player.seekToDefaultPosition()
            player.playbackState == Player.STATE_IDLE -> player.prepare()
            player.playWhenReady -> {
                player.pause()
                return
            }
        }
        player.play()
    }

    private fun connectionFailed() {
        disconnect()
        mutableState.value = PlaybackState(connectionFailed = true)
    }

    @androidx.annotation.OptIn(UnstableApi::class)
    private fun publishState(player: Player, traceMetadata: Boolean = true) {
        val hasError = player.playerError != null
        val item = player.currentMediaItem
        val metadata = player.mediaMetadata
        if (traceMetadata && item != null) {
            logMetadata {
                "controller id=${item.mediaId} itemTitle=${item.mediaMetadata.title} " +
                    "controllerTitle=${metadata.title} controllerArtist=${metadata.artist}"
            }
        }
        val audioFormat = if (player.isCommandAvailable(Player.COMMAND_GET_TRACKS)) {
            player.currentTracks.groups.asSequence()
                .filter { it.type == C.TRACK_TYPE_AUDIO }
                .mapNotNull { group ->
                    (0 until group.length).firstOrNull(group::isTrackSelected)?.let(group::getTrackFormat)
                }
                .firstOrNull()
        } else {
            null
        }
        mutableState.value = PlaybackState(
            mediaId = item?.mediaId,
            title = metadata.title?.toString()?.takeIf(String::isNotBlank),
            artist = metadata.artist?.toString()?.takeIf(String::isNotBlank),
            albumTitle = metadata.albumTitle?.toString(),
            audioMimeType = audioFormat?.sampleMimeType,
            sampleRate = audioFormat?.sampleRate?.takeIf { it > 0 },
            bitDepth = if (audioFormat?.sampleMimeType == "audio/raw") {
                when (audioFormat.pcmEncoding) {
                    C.ENCODING_PCM_8BIT -> 8
                    C.ENCODING_PCM_16BIT -> 16
                    C.ENCODING_PCM_24BIT -> 24
                    C.ENCODING_PCM_32BIT -> 32
                    else -> null
                }
            } else {
                null
            },
            durationMs = player.duration.takeIf { item != null && it > 0 },
            positionMs = if (item == null) 0L else player.currentPosition.coerceAtLeast(0L),
            willPlay = player.playWhenReady && player.playbackState != Player.STATE_ENDED && !hasError,
            isPlaying = player.isPlaying,
            canSeek = player.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM),
            canSkipPrevious = player.isCommandAvailable(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM),
            canSkipNext = player.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM),
            canShuffle = player.isCommandAvailable(Player.COMMAND_SET_SHUFFLE_MODE),
            canRepeat = player.isCommandAvailable(Player.COMMAND_SET_REPEAT_MODE),
            shuffleEnabled = player.shuffleModeEnabled,
            repeatMode = player.repeatMode,
            isConnected = true,
            hasPlaybackError = hasError,
            lyrics = audioFormat?.metadata?.let { tags ->
                (0 until tags.length()).asSequence().mapNotNull { index ->
                    when (val tag = tags[index]) {
                        is VorbisComment -> tag.value.takeIf { tag.key.equals("LYRICS", true) ||
                            tag.key.equals("UNSYNCEDLYRICS", true) }
                        is TextInformationFrame -> tag.description?.takeIf { it.equals("LYRICS", true) ||
                            it.equals("UNSYNCEDLYRICS", true) }?.let { tag.values.joinToString("\n") }
                        is BinaryFrame -> if (tag.id == "USLT") decodeId3Lyrics(tag.data) else null
                        else -> null
                    }?.takeIf(String::isNotBlank)
                }.firstOrNull()
            },
        )
    }
}
