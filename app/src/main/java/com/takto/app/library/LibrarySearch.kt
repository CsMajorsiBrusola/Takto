package com.takto.app.library

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal enum class LibrarySearchFilter {
    ALL, SONGS, ALBUMS, ARTISTS, PLAYLISTS,
}

internal data class LibrarySearchOptions(
    val query: String = "",
    val filter: LibrarySearchFilter = LibrarySearchFilter.ALL,
    val categorized: Boolean = false,
)

internal data class SearchGroups(
    val albums: List<Album>,
    val artists: List<Album>,
    val playlists: List<Album>,
    val songs: List<Track>,
) {
    fun collection(key: String) = sequenceOf(albums, artists, playlists)
        .flatMap { it.asSequence() }.firstOrNull { it.key == key }
}

internal data class LibrarySearchResult(
    val options: LibrarySearchOptions,
    val collections: List<Album>,
    val matchingTracks: Map<String, Set<String>>,
    val songOnlyCollections: Set<String>,
    val sourceCollections: List<Album>,
    val groups: SearchGroups? = null,
)

internal class LibrarySearchIndex private constructor(
    private val entries: List<Entry>,
    private val collections: List<Album>,
    private val artistCollections: Map<String, Album>,
) {
    private data class Entry(
        val collection: Album,
        val title: String,
        val artists: Set<String>,
        val songs: List<Pair<Track, String>>,
    )

    suspend fun search(options: LibrarySearchOptions): LibrarySearchResult {
        val context = currentCoroutineContext()
        val query = foldedMetadata(options.query.trim())
        val grouped = options.categorized
        val albums = mutableListOf<Album>()
        val playlists = mutableListOf<Album>()
        val tracks = mutableListOf<Track>()
        val matches = ArrayList<Album>()
        val matchingTracks = mutableMapOf<String, Set<String>>()
        val songOnlyCollections = mutableSetOf<String>()
        for (entry in entries) {
            context.ensureActive()
            val collection = entry.collection
            val playlist = collection.isPlaylist
            if (playlist && options.filter !in playlistFilters) continue
            if (!playlist && options.filter == LibrarySearchFilter.PLAYLISTS) continue
            if (query.isEmpty()) {
                matches.add(collection)
                continue
            }

            val filter = options.filter
            val titleMatches = filter in titleFilters && entry.title.contains(query)
            if (grouped && titleMatches) {
                if (playlist) playlists.add(collection) else albums.add(collection)
            }
            val artistMatches = !grouped && !playlist && filter in artistFilters &&
                entry.artists.any { it.contains(query) }
            val songs = linkedSetOf<String>()
            if (!playlist && filter in songFilters) {
                for ((track, title) in entry.songs) {
                    context.ensureActive()
                    if (!title.contains(query)) continue
                    if (grouped) tracks.add(track) else songs.add(track.uri.toString())
                }
            }
            if (grouped) continue
            if (titleMatches || artistMatches || songs.isNotEmpty()) {
                matches.add(collection)
                if (songs.isNotEmpty()) {
                    matchingTracks[collection.key] = songs
                    if (!titleMatches && !artistMatches) songOnlyCollections.add(collection.key)
                }
            }
        }
        val groups = if (!grouped) null else SearchGroups(
            albums,
            artistCollections.mapNotNull { (name, album) ->
                context.ensureActive()
                album.takeIf { query.isNotEmpty() && name.contains(query) }
            },
            playlists, tracks,
        )
        return LibrarySearchResult(options, matches, matchingTracks, songOnlyCollections, collections, groups)
    }

    companion object {
        private val playlistFilters = setOf(LibrarySearchFilter.ALL, LibrarySearchFilter.PLAYLISTS)
        private val titleFilters = playlistFilters + LibrarySearchFilter.ALBUMS
        private val artistFilters = setOf(LibrarySearchFilter.ALL, LibrarySearchFilter.ARTISTS)
        private val songFilters = setOf(LibrarySearchFilter.ALL, LibrarySearchFilter.SONGS)

        suspend fun build(collections: List<Album>): LibrarySearchIndex {
            val context = currentCoroutineContext()
            val byArtist = linkedMapOf<String, Pair<String, MutableList<Track>>>()
            val entries = collections.distinctBy { it.key }.map { collection ->
                context.ensureActive()
                val artists = mutableSetOf(foldedMetadata(collection.artist))
                val songs = if (!collection.isPlaylist) collection.tracks.map { track ->
                    context.ensureActive()
                    val metadata = track.metadata
                    artists.add(foldedMetadata(metadata.artist))
                    val identities = metadata.artistCredit?.identities.orEmpty()
                    identities.mapTo(artists, ::foldedMetadata)
                    // Keep each credited artist's complete local track list, excluding playlist duplicates.
                    val names = identities + listOfNotNull(track.albumCredit, collection.artist)
                    for ((key, name) in names.associateBy(::foldedMetadata)) {
                        byArtist.getOrPut(key) { name to mutableListOf() }.second.add(track)
                    }
                    track to foldedMetadata(metadata.title)
                } else emptyList()
                Entry(collection, foldedMetadata(collection.title), artists, songs)
            }
            return LibrarySearchIndex(entries, collections, byArtist.mapValues { (key, artist) ->
                Album("artist:$key", artist.first, null, false, artist.second)
            })
        }
    }
}
