package com.takto.app.playback

import android.app.PendingIntent
import android.content.ContentResolver
import android.content.Intent
import android.os.Bundle
import android.os.Process
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaLibraryInfo
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ShuffleOrder
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import android.util.Log
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.takto.app.MainActivity
import com.takto.app.TaktoApplication
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class PlaybackService : MediaSessionService() {
    private lateinit var player: ExoPlayer
    private lateinit var session: MediaSession
    private lateinit var persistence: PlaybackSessionCoordinator
    private lateinit var listeningHistory: ListeningHistoryRecorder
    private val listeningScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var queueVersion = 0L
    private val timerHandler = Handler(Looper.getMainLooper())
    private val expireTimer = Runnable { checkSleepTimer() }
    private val sleepTimer = SleepTimerDeadline(SystemClock::elapsedRealtime)

    private fun checkSleepTimer() {
        if (sleepTimer.hasExpired()) {
            setSleepTimer(0)
            player.pause()
        }
    }

    private fun setSleepTimer(minutes: Int) {
        timerHandler.removeCallbacks(expireTimer)
        sleepTimer.set(minutes)
        if (minutes > 0) timerHandler.postDelayed(expireTimer, minutes * 60_000L)
        session.broadcastCustomCommand(SLEEP_UPDATE, sleepResult())
    }

    private fun sleepResult() = Bundle().apply { putLong(SLEEP_DEADLINE, sleepTimer.deadline) }

    override fun onCreate() {
        super.onCreate()
        player = ExoPlayer.Builder(this).build().apply {
            setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                true,
            )
            setHandleAudioBecomingNoisy(true)
        }
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(MainActivity.EXTRA_SHOW_PLAYER, true),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val app = application as TaktoApplication
        persistence = PlaybackSessionCoordinator(this, player, app.playbackSessionStore)
        listeningHistory = ListeningHistoryRecorder(player, listeningScope) { mediaId ->
            val source = persistence.queueSource
            val timestamp = System.currentTimeMillis()
            historyWrites.launch {
                try {
                    app.listeningHistory.record(mediaId, source, timestamp)
                } catch (exception: Exception) {
                    if (exception is CancellationException) throw exception
                    Log.w("ListeningHistory", "Could not store playback history", exception)
                }
            }
        }
        session = MediaSession.Builder(this, player)
            .setSessionActivity(openApp)
            .setCallback(LocalMediaCallback())
            .build()
        player.addListener(object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                checkSleepTimer()
                if (events.containsAny(Player.EVENT_TIMELINE_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION,
                        Player.EVENT_REPEAT_MODE_CHANGED, Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED)) {
                    queueVersion++
                    publishQueueDetails()
                }
            }
        })
    }

    private fun publishQueueDetails() {
        session.setSessionExtras(Bundle().apply {
            putLong(QUEUE_VERSION, queueVersion)
            putString(SOURCE_KEY, persistence.queueSource)
        })
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession = session

    override fun onDestroy() {
        timerHandler.removeCallbacks(expireTimer)
        listeningHistory.close()
        listeningScope.cancel()
        persistence.close()
        session.release()
        player.release()
        super.onDestroy()
    }

    @androidx.annotation.OptIn(UnstableApi::class)
    private inner class LocalMediaCallback : MediaSession.Callback {
        override fun onConnectAsync(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): ListenableFuture<MediaSession.ConnectionResult> {
            val result = MediaSession.ConnectionResult.AcceptedResultBuilder(session, controller)
            if (controller.uid == Process.myUid()) {
                result.setAvailableSessionCommands(MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS
                    .buildUpon().add(QUEUE_COMMAND).add(SOURCE_COMMAND).add(RESTORE_COMMAND)
                    .add(SLEEP_COMMAND).add(SLEEP_UPDATE).add(REMOVE_QUEUE_COMMAND).add(MOVE_QUEUE_COMMAND).build())
            }
            return Futures.immediateFuture(result.build())
        }

        override fun onPlayerCommandRequest(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            playerCommand: Int,
        ): Int {
            persistence.userCommand(playerCommand)
            return super.onPlayerCommandRequest(session, controller, playerCommand)
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> {
            if (controller.uid == Process.myUid()) {
                if (customCommand == SLEEP_COMMAND) {
                    checkSleepTimer()
                    if (args.containsKey(SLEEP_MINUTES)) {
                        val minutes = args.getInt(SLEEP_MINUTES)
                        if (minutes !in 0..60) {
                            return Futures.immediateFuture(SessionResult(SessionError.ERROR_BAD_VALUE))
                        }
                        setSleepTimer(minutes)
                    }
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS, sleepResult()))
                }
                if (customCommand == REMOVE_QUEUE_COMMAND || customCommand == MOVE_QUEUE_COMMAND) {
                    if (args.getLong(QUEUE_VERSION, -1L) != queueVersion) {
                        return Futures.immediateFuture(SessionResult(SessionError.ERROR_BAD_VALUE))
                    }
                    val index = args.getInt(QUEUE_INDEX, C.INDEX_UNSET)
                    val mediaIds = args.getStringArrayList(QUEUE_IDS)
                    val current = player.currentMediaItemIndex
                    val timeline = player.currentTimeline
                    val nextMode = if (player.repeatMode == Player.REPEAT_MODE_ALL) Player.REPEAT_MODE_ALL
                        else Player.REPEAT_MODE_OFF
                    val allowed = canRemoveQueueEntry(index, current, args.getInt(QUEUE_CURRENT, C.INDEX_UNSET),
                        mediaIds, player.mediaItemCount, { player.getMediaItemAt(it).mediaId }) {
                        timeline.getNextWindowIndex(it, nextMode, player.shuffleModeEnabled)
                    }
                    if (!allowed) {
                        return Futures.immediateFuture(SessionResult(SessionError.ERROR_BAD_VALUE))
                    }
                    if (customCommand == MOVE_QUEUE_COMMAND) {
                        val target = args.getInt(QUEUE_TARGET, C.INDEX_UNSET)
                        val shuffled = player.shuffleModeEnabled
                        val order = buildList {
                            var entry = timeline.getFirstWindowIndex(shuffled)
                            while (entry != C.INDEX_UNSET) {
                                add(entry)
                                entry = timeline.getNextWindowIndex(entry, Player.REPEAT_MODE_OFF, shuffled)
                            }
                        }
                        val currentPosition = order.indexOf(current)
                        val upcoming = order.drop(currentPosition + 1) +
                            if (nextMode == Player.REPEAT_MODE_ALL) order.take(currentPosition) else emptyList()
                        val reordered = reorderQueueOccurrences(order, upcoming, index, target)
                            ?: return Futures.immediateFuture(SessionResult(SessionError.ERROR_BAD_VALUE))
                        queueVersion++
                        when {
                            shuffled -> player.setShuffleOrder(
                                ShuffleOrder.DefaultShuffleOrder(reordered.toIntArray(), System.nanoTime()),
                            )
                            index > current && target > current || index < current && target < current ->
                                player.moveMediaItem(index, target)
                            else -> {
                                // Repeat All can span the end of the physical timeline.
                                val liveOrder = order.toMutableList()
                                reordered.forEachIndexed { position, occurrence ->
                                    val from = liveOrder.indexOf(occurrence)
                                    if (from != position) {
                                        player.moveMediaItem(from, position)
                                        liveOrder.add(position, liveOrder.removeAt(from))
                                    }
                                }
                            }
                        }
                    } else {
                        queueVersion++
                        player.removeMediaItem(index)
                    }
                    publishQueueDetails()
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
                when (customCommand) {
                    SOURCE_COMMAND -> {
                        persistence.setSource(args.getString(SOURCE_KEY))
                        publishQueueDetails()
                    }
                    RESTORE_COMMAND -> persistence.restore()
                    else -> Unit
                }
                if (customCommand == SOURCE_COMMAND || customCommand == RESTORE_COMMAND) {
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
            }
            if (customCommand != QUEUE_COMMAND || controller.uid != Process.myUid()) {
                return super.onCustomCommand(session, controller, customCommand, args)
            }
            val player = session.player as ExoPlayer
            val bundledItem = args.getBundle(QUEUE_ITEM)
            val item = bundledItem?.let { MediaItem.fromBundle(it, MediaLibraryInfo.INTERFACE_VERSION) }
                ?.let(::localItem)
            val current = player.currentMediaItemIndex
            val size = player.mediaItemCount
            if (item == null || current !in 0 until size) {
                return Futures.immediateFuture(SessionResult(SessionError.ERROR_BAD_VALUE))
            }

            val next = args.getBoolean(QUEUE_PLAY_NEXT)
            val insertion = if (next) current + 1 else size
            // A timeline index is separate from its shuffled traversal position. Snapshot
            // traversal before insertion so the existing permutation stays intact.
            val shuffleOrder = if (player.shuffleModeEnabled) {
                val timeline = player.currentTimeline
                val order = ArrayList<Int>(size + 1)
                var position = timeline.getFirstWindowIndex(true)
                while (position != C.INDEX_UNSET) {
                    order.add(if (position < insertion) position else position + 1)
                    if (next && position == current) order.add(insertion)
                    position = timeline.getNextWindowIndex(position, Player.REPEAT_MODE_OFF, true)
                }
                if (!next) order.add(insertion)
                ShuffleOrder.DefaultShuffleOrder(order.toIntArray(), System.nanoTime())
            } else null
            player.addMediaItem(insertion, item)
            if (shuffleOrder != null) player.setShuffleOrder(shuffleOrder)
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }

        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: List<MediaItem>,
        ): ListenableFuture<List<MediaItem>> = Futures.immediateFuture(
            mediaItems.mapNotNull(::localItem)
        )

        private fun localItem(item: MediaItem): MediaItem? {
            val uri = item.requestMetadata.mediaUri ?: return null
            if (uri.scheme != ContentResolver.SCHEME_CONTENT || uri.authority != MediaStore.AUTHORITY) return null
            return item.buildUpon().setUri(uri).build()
        }
    }

    companion object {
        private val historyWrites = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        internal val SOURCE_COMMAND = SessionCommand("com.takto.app.PLAYBACK_SOURCE", Bundle.EMPTY)
        internal val RESTORE_COMMAND = SessionCommand("com.takto.app.RESTORE_PLAYBACK", Bundle.EMPTY)
        internal const val SOURCE_KEY = "source"
        internal val QUEUE_COMMAND = SessionCommand("com.takto.app.INSERT_TRACK", Bundle.EMPTY)
        internal const val QUEUE_ITEM = "item"
        internal const val QUEUE_PLAY_NEXT = "play_next"
        internal val REMOVE_QUEUE_COMMAND = SessionCommand("com.takto.app.REMOVE_QUEUED_ENTRY", Bundle.EMPTY)
        internal val MOVE_QUEUE_COMMAND = SessionCommand("com.takto.app.MOVE_QUEUED_ENTRY", Bundle.EMPTY)
        internal const val QUEUE_VERSION = "queue_version"
        internal const val QUEUE_TARGET = "target"
        internal const val QUEUE_INDEX = "index"
        internal const val QUEUE_CURRENT = "current"
        internal const val QUEUE_IDS = "ids"
        internal val SLEEP_COMMAND = SessionCommand("com.takto.app.SLEEP_TIMER", Bundle.EMPTY)
        internal val SLEEP_UPDATE = SessionCommand("com.takto.app.SLEEP_TIMER_UPDATED", Bundle.EMPTY)
        internal const val SLEEP_MINUTES = "minutes"
        internal const val SLEEP_DEADLINE = "deadline"
    }
}
