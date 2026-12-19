package com.takto.app.playback

import android.net.Uri
import androidx.room.withTransaction
import com.takto.app.library.Track
import com.takto.app.library.db.PlaybackCheckpoint
import com.takto.app.library.db.PlaybackQueue
import com.takto.app.library.db.TaktoDatabase
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal data class PlaybackSessionSnapshot(
    val queue: List<String>,
    val shuffleOrder: List<Int>,
    val index: Int,
    val positionMs: Long,
    val shuffle: Boolean,
    val repeatMode: Int,
    val source: String?,
    val speed: Float,
    val updatedAt: Long,
) {
    fun remap(availableDurations: Map<String, Long?>): PlaybackSessionSnapshot? {
        val remaining = queue.indices.filter { queue[it] in availableDurations }
        if (remaining.isEmpty()) return null
        val remapped = IntArray(queue.size) { -1 }
        remaining.forEachIndexed { newIndex, oldIndex -> remapped[oldIndex] = newIndex }
        val original = queue.indices.toList()
        val order = shuffleOrder.takeIf {
            it.size == queue.size && it.all { entry -> entry in queue.indices } && it.toSet().size == queue.size
        } ?: original
        val traversal = if (shuffle) order else original
        val start = traversal.indexOf(index)
        val selected = if (index in queue.indices && remapped[index] >= 0) index else {
            (1..queue.size).asSequence()
                .map { traversal[(start + it) % queue.size] }
                .first { remapped[it] >= 0 }
        }
        val duration = availableDurations[queue[selected]]?.takeIf { it > 0 }
        val position = if (selected == index) positionMs.coerceIn(0, duration ?: Long.MAX_VALUE) else 0
        return copy(
            queue = remaining.map(queue::get),
            shuffleOrder = order.mapNotNull { remapped[it].takeIf { entry -> entry >= 0 } },
            index = remapped[selected],
            positionMs = position,
            repeatMode = repeatMode.takeIf { it in 0..2 } ?: 0,
            speed = speed.takeIf { it.isFinite() && it > 0 } ?: 1f,
        )
    }
}

internal object PlaybackSessionCodec {
    fun encodeQueue(ids: List<String>) = ids.joinToString("\n")

    fun decodeQueue(encoded: String): List<String>? = if (encoded.isEmpty()) emptyList() else
        encoded.split('\n').takeIf { ids -> ids.all { it.startsWith("content://media/") && it.length > 16 } }

    fun encodeOrder(order: List<Int>) = order.joinToString(",")

    fun decodeOrder(encoded: String): List<Int>? {
        if (encoded.isEmpty()) return emptyList()
        return encoded.split(',').map { it.toIntOrNull() ?: return null }
    }
}

internal class PlaybackSessionStore(private val database: TaktoDatabase) {
    private val dao = database.playbackSessionDao()
    private val lock = Mutex()
    private var lastQueue: Pair<List<String>, List<Int>>? = null

    suspend fun load(): PlaybackSessionSnapshot? = lock.withLock {
        database.withTransaction {
            val checkpoint = dao.checkpoint()
            val queue = dao.queue()
            val items = queue?.items?.let(PlaybackSessionCodec::decodeQueue)
            val order = queue?.shuffleOrder?.let(PlaybackSessionCodec::decodeOrder)
            if (checkpoint == null || items.isNullOrEmpty() || order == null) {
                if (checkpoint != null) dao.clearCheckpoint()
                if (queue != null) dao.clearQueue()
                lastQueue = null
                return@withTransaction null
            }
            lastQueue = items to order
            PlaybackSessionSnapshot(items, order, checkpoint.selectedIndex, checkpoint.positionMs,
                checkpoint.shuffle, checkpoint.repeatMode, checkpoint.source, checkpoint.speed, checkpoint.updatedAt)
        }
    }

    suspend fun save(snapshot: PlaybackSessionSnapshot) = lock.withLock {
        val queue = snapshot.queue to snapshot.shuffleOrder
        database.withTransaction {
            if (lastQueue != queue) {
                dao.saveQueue(PlaybackQueue(
                    items = PlaybackSessionCodec.encodeQueue(queue.first),
                    shuffleOrder = PlaybackSessionCodec.encodeOrder(queue.second),
                ))
            }
            dao.saveCheckpoint(PlaybackCheckpoint(
                selectedIndex = snapshot.index,
                positionMs = snapshot.positionMs,
                shuffle = snapshot.shuffle,
                repeatMode = snapshot.repeatMode,
                source = snapshot.source,
                speed = snapshot.speed,
                updatedAt = snapshot.updatedAt,
            ))
        }
        lastQueue = queue
    }

    suspend fun clear() = lock.withLock {
        database.withTransaction {
            dao.clearCheckpoint()
            dao.clearQueue()
        }
        lastQueue = null
    }

    suspend fun tracks(ids: List<String>): List<Track> {
        val locations = ids.toHashSet().mapNotNull { id ->
            val uri = Uri.parse(id)
            val volume = uri.pathSegments.firstOrNull() ?: return@mapNotNull null
            val mediaId = uri.lastPathSegment?.toLongOrNull() ?: return@mapNotNull null
            volume to mediaId
        }.groupBy({ it.first }, { it.second })
        // MediaStore's external URI is an aggregate alias. The index stores the
        // physical volume, even when the track's canonical URI uses that alias.
        val byVolume = locations.mapValues { (_, values) -> values.toMutableSet() }.toMutableMap()
        val aggregate = locations["external"].orEmpty()
        if (aggregate.isNotEmpty()) {
            for (volume in database.trackDao().indexedVolumes()) {
                byVolume.getOrPut(volume) { mutableSetOf() }.addAll(aggregate)
            }
        }
        val requested = ids.toHashSet()
        return byVolume.flatMap { (volume, mediaIds) ->
            mediaIds.chunked(400).flatMap { batch -> database.trackDao().getMediaTracks(volume, batch) }
        }.filter { it.contentUri in requested }.map { it.toTrack() }
    }
}
