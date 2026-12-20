package com.takto.app.playback

import android.app.PendingIntent
import android.content.ContentResolver
import android.content.Intent
import android.os.Bundle
import android.os.Process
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
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession = session

    override fun onDestroy() {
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
                    .buildUpon().add(QUEUE_COMMAND).add(SOURCE_COMMAND).add(RESTORE_COMMAND).build())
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
                when (customCommand) {
                    SOURCE_COMMAND -> persistence.setSource(args.getString(SOURCE_KEY))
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
    }
}
