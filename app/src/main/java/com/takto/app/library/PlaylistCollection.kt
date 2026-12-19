package com.takto.app.library

import android.net.Uri
import com.takto.app.library.db.StoredPlaylist
import com.takto.app.playback.LocalArtwork
import java.io.File
import java.text.Normalizer
import java.util.Locale

internal data class PlaylistCassette(val stored: StoredPlaylist, val file: File?) {
    val record get() = stored.playlist

    suspend fun lookup(loader: LocalArtwork, size: Int): LocalArtwork.Result = when (record.artworkKind) {
        "custom" -> file?.let { loader.lookupFile(it, size) } ?: LocalArtwork.Result.Missing
        "album" -> record.artworkRef?.let { loader.lookup(Uri.parse(it), size) } ?: LocalArtwork.Result.Missing
        else -> LocalArtwork.Result.Missing
    }

    fun draft() = PlaylistDraft(record.id, true, record.name,
        stored.songs.sortedBy { it.position }.mapTo(linkedSetOf()) { it.songUri }, record.artworkKind, record.artworkRef)
}

internal fun foldedMetadata(text: String?) = Normalizer.normalize(text.orEmpty().lowercase(Locale.ROOT), Normalizer.Form.NFD)
    .filterNot { Character.getType(it) == Character.NON_SPACING_MARK.toInt() }

internal fun orderedPlaylistTracks(stored: StoredPlaylist, tracks: Map<String, Track>) =
    stored.songs.sortedBy { it.position }.mapNotNull { tracks[it.songUri] }

internal fun playlistCassettes(
    state: LibraryState,
    repository: PlaylistRepository,
    likedTitle: String,
    alwaysIncludeLiked: Boolean = false,
): List<Album> {
    val tracks = if (state.playlists.isEmpty()) emptyMap() else state.tracks.associateBy { it.uri.toString() }
    val options = state.browse.options
    val query = foldedMetadata(options.rawQuery).trim().split(' ').filter { it.isNotEmpty() }
    val eligible = if (options.artistKey != null || options.albumKey != null) state.browse.displayedTracks.toHashSet() else null
    fun isVisible(title: String, ordered: List<Track>): Boolean {
        if (eligible != null && ordered.none(eligible::contains)) return false
        if (query.isEmpty() || query.all(foldedMetadata(title)::contains)) return true
        return ordered.any { track ->
            val meta = track.metadata
            val fields = foldedMetadata(listOf(meta.title, meta.artist, meta.album).joinToString(" "))
            query.all(fields::contains)
        }
    }
    return buildList {
        val liked = if (state.likedSongUris.isEmpty()) emptyList() else
            state.tracks.filter { it.uri.toString() in state.likedSongUris }
        if (alwaysIncludeLiked || isVisible(likedTitle, liked)) {
            add(Album("system:liked", likedTitle, "Mixtape", false, liked, liked = true))
        }
        for (stored in state.playlists) {
            val ordered = orderedPlaylistTracks(stored, tracks)
            val record = stored.playlist
            if (!isVisible(record.name, ordered)) continue
            val file = if (record.artworkKind == "custom") repository.artworkFile(record.artworkRef) else null
            add(Album("playlist:" + record.id, record.name, "Mixtape", false, ordered, PlaylistCassette(stored, file)))
        }
    }
}

internal fun mergeCassettes(albums: List<Album>, playlists: List<Album>, sort: LibrarySort): List<Album> {
    if (playlists.isEmpty()) return albums
    return orderCassettes(albums + playlists, sort)
}

internal fun orderCassettes(combined: List<Album>, sort: LibrarySort, stableKeys: Boolean = false): List<Album> {
    return when (sort) {
        LibrarySort.LIBRARY_ORDER -> combined
        LibrarySort.ARTIST_ASCENDING -> combined.sortedBy { foldedMetadata(it.artist) }
        LibrarySort.ARTIST_DESCENDING -> combined.sortedByDescending { foldedMetadata(it.artist) }
        LibrarySort.TITLE_ASCENDING, LibrarySort.ALBUM_ASCENDING,
        LibrarySort.TITLE_DESCENDING, LibrarySort.ALBUM_DESCENDING -> {
            val descending = sort == LibrarySort.TITLE_DESCENDING || sort == LibrarySort.ALBUM_DESCENDING
            val titles = combined.associate { it.key to foldedMetadata(it.title) }
            val byTitle = compareBy<Album> { titles[it.key] }
            val order = if (descending) byTitle.reversed() else byTitle
            combined.sortedWith(if (stableKeys) order.thenBy { it.key } else order)
        }
    }
}
