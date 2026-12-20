package com.takto.app.library

import android.content.SharedPreferences
import androidx.core.content.edit
import androidx.core.net.toUri
import com.takto.app.library.db.ListeningHistoryEntry

internal data class HomeCollections(
    val recent: List<Album> = emptyList(),
    val rediscover: Album? = null,
    val added: List<Track> = emptyList(),
)

internal class HomeCollectionSelector(private val preferences: SharedPreferences) {
    private var lastIndex: AlbumIndex? = null
    private var addedTracks = emptyList<Track>()

    @Synchronized
    fun recentlyAdded(index: AlbumIndex): List<Track> {
        if (index !== lastIndex) {
            addedTracks = index.all.asSequence()
                .flatMap { it.tracks }
                .filter { (it.dateAddedSeconds ?: 0L) > 0L }
                .sortedWith(compareByDescending<Track> { it.dateAddedSeconds }.thenBy { it.uri.toString() })
                .toList()
            lastIndex = index
        }
        return addedTracks
    }

    @Synchronized
    fun select(
        state: LibraryState,
        playlists: List<Album>,
        history: List<ListeningHistoryEntry>,
        currentTrackUri: String?,
        day: Long,
    ): HomeCollections {
        val index = state.fullAlbumIndex ?: return HomeCollections()
        if (!state.hasPermission) return HomeCollections()
        val playlistsByKey = playlists.associateBy { it.key }
        val lastPlayed = mutableMapOf<String, Long>()
        val recent = linkedMapOf<String, Album>()
        for (entry in history) {
            val uri = entry.trackUri.toUri()
            val album = index.albumFor(uri)
                ?: entry.collectionKey.takeIf { it.startsWith("album:") }
                    ?.removePrefix("album:")?.let(index.byKey::get)
            val playlist = playlistsByKey[entry.collectionKey]?.takeIf { collection ->
                collection.tracks.any { it.uri == uri }
            }
            album?.let { lastPlayed.putIfAbsent(it.key, entry.playedAt) }
            if (entry.collectionKey.startsWith("visit:")) continue
            val collection = playlist ?: album ?: continue
            if (recent.size < COLLECTION_LIMIT) recent.putIfAbsent(collection.key, collection)
        }

        val rediscover = rediscover(index, lastPlayed, recent.keys, currentTrackUri, day)
        return HomeCollections(recent.values.toList(), rediscover, recentlyAdded(index))
    }

    private fun rediscover(
        index: AlbumIndex,
        lastPlayed: Map<String, Long>,
        recentKeys: Set<String>,
        currentTrackUri: String?,
        day: Long,
    ): Album? {
        if (preferences.getLong(REDISCOVER_DAY, Long.MIN_VALUE) == day) {
            val previous = preferences.getString(REDISCOVER_TRACK, null)?.toUri()
            previous?.let(index::albumFor)?.let { return it }
        }
        val cutoff = (day - REDISCOVER_DAYS) * SECONDS_PER_DAY * 1000L
        val currentKey = currentTrackUri?.toUri()?.let(index::albumFor)?.key
        val eligible = index.all.asSequence()
            .filter { it.key != currentKey && (lastPlayed[it.key] ?: Long.MIN_VALUE) < cutoff }
            .sortedBy { it.key }
            .toList()
        val options = eligible.filterNot { it.key in recentKeys }.ifEmpty { eligible }
        if (options.isEmpty()) return null
        val selected = options[Math.floorMod(day, options.size.toLong()).toInt()]
        preferences.edit {
            putLong(REDISCOVER_DAY, day)
            putString(REDISCOVER_TRACK, selected.tracks.first().uri.toString())
        }
        return selected
    }

    private companion object {
        const val COLLECTION_LIMIT = 12
        const val SECONDS_PER_DAY = 86_400L
        const val REDISCOVER_DAYS = 14
        const val REDISCOVER_DAY = "home_rediscover_day"
        const val REDISCOVER_TRACK = "home_rediscover_track"
    }
}
