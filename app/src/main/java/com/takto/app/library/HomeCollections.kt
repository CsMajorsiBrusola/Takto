package com.takto.app.library

import android.content.SharedPreferences
import androidx.core.content.edit
import androidx.core.net.toUri
import com.takto.app.library.db.ListeningHistoryEntry

internal data class RecentlyAddedPreview(
    val tracks: List<Track> = emptyList(),
    val hasMore: Boolean = false,
    val unavailable: Boolean = false,
)

internal data class HomeCollections(
    val recent: List<Album> = emptyList(),
    val rediscover: Album? = null,
    val hasListeningHistory: Boolean = false,
)

internal class HomeCollectionSelector(private val preferences: SharedPreferences) {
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
        return HomeCollections(recent.values.toList(), rediscover, hasListeningHistory = history.isNotEmpty())
    }

    private fun rediscover(
        index: AlbumIndex,
        lastPlayed: Map<String, Long>,
        recentKeys: Set<String>,
        currentTrackUri: String?,
        day: Long,
    ): Album? {
        val cutoff = (day - REDISCOVER_DAYS) * SECONDS_PER_DAY * 1000L
        val currentKey = currentTrackUri?.toUri()?.let(index::albumFor)?.key
        fun isEligible(album: Album): Boolean {
            val playedAt = lastPlayed[album.key] ?: return false
            return album.key != currentKey && playedAt < cutoff
        }
        if (preferences.getLong(REDISCOVER_DAY, Long.MIN_VALUE) == day) {
            val previous = preferences.getString(REDISCOVER_TRACK, null)?.toUri()?.let(index::albumFor)
            if (previous != null && isEligible(previous)) return previous
        }
        val eligible = lastPlayed.keys.asSequence()
            .mapNotNull(index.byKey::get)
            .filter(::isEligible)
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
