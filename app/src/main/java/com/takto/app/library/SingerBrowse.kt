package com.takto.app.library

import java.util.Calendar
import java.util.Locale
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

private val feature = Regex("""\s+(?:feat(?:uring)?|ft)\.?\s+""", RegexOption.IGNORE_CASE)
private val collaboration = Regex(""",\s+|\s+&\s+""")
private val intactNames = setOf(
    "earth, wind & fire", "simon & garfunkel", "tyler, the creator", "crosby, stills & nash",
    "crosby, stills, nash & young", "hall & oates", "daryl hall & john oates", "brooks & dunn",
    "mumford & sons", "florence & the machine", "belle & sebastian",
)

// Only browsing needs a lead credit. Keep the resolver's display and identities intact.
internal fun primarySinger(credit: ArtistCredit?, albumArtist: String?, known: Set<String>): String? {
    val first = credit?.identities?.firstOrNull() ?: return null
    val name = feature.split(first, limit = 2).first().trim()
    if (credit.identities.size > 1 || name.lowercase(Locale.ROOT) in intactNames) return name
    val split = collaboration.find(name) ?: return name
    val lead = name.take(split.range.first).trim()
    val guest = name.drop(split.range.last + 1).trim()
    if (lead.isBlank() || guest.isBlank()) return name
    // Album credits and independent appearances disambiguate e.g. single-word collaborators.
    if (albumArtist.equals(lead, true) || foldedMetadata(lead) in known || foldedMetadata(guest) in known) return lead
    // Preserve ambiguous band names, suffixes and punctuation in otherwise unstructured tags.
    return if (' ' in lead && ' ' in guest && !guest.startsWith("The ", true)) lead else name
}

private val yearPattern = Regex("""^(\d{4})(?:[-/].*)?$""")
private val lastYear = Calendar.getInstance().get(Calendar.YEAR) + 1

internal fun releaseYear(metadata: TrackMetadata): Int? {
    val embedded = metadata.embedded?.year?.trim()?.let { yearPattern.matchEntire(it) }
        ?.groupValues?.get(1)?.toIntOrNull()
    return embedded?.takeIf { it in 1000..lastYear } ?: metadata.indexed.year?.takeIf { it in 1000..lastYear }
}

internal data class Singer(val cassette: Album, val albums: List<Album>)

internal suspend fun groupSingers(
    albums: List<Album>,
    unknown: String,
    counts: (Int, Int) -> String,
): Map<String, Singer> {
    val context = currentCoroutineContext()
    val known = albums.asSequence().flatMap { it.tracks.asSequence() }
        .onEach { context.ensureActive() }
        .mapNotNull { it.metadata.artistCredit?.identities?.firstOrNull() }
        .mapTo(hashSetOf(), ::foldedMetadata)
    class Group(val name: String) {
        val albums = linkedMapOf<String, Album>()
        val songs = mutableMapOf<String, MutableList<Track>>()
    }
    val groups = linkedMapOf<String, Group>()
    val years = mutableMapOf<String, Int>()
    for (album in albums.sortedBy { it.key }) {
        context.ensureActive()
        val dates = album.tracks.mapNotNull { releaseYear(it.metadata) }.distinct()
        years[album.key] = dates.singleOrNull() ?: 0
        for (track in album.tracks) {
            context.ensureActive()
            val name = primarySinger(track.metadata.artistCredit, track.albumCredit, known)
            val key = if (name == null) "singer:unknown" else "singer:name:" + name.lowercase(Locale.ROOT)
            val group = groups.getOrPut(key) { Group(name ?: unknown) }
            group.albums[album.key] = album
            group.songs.getOrPut(album.key) { mutableListOf() }.add(track)
        }
    }
    return groups.mapValues { (key, group) ->
        context.ensureActive()
        val releases = group.albums.values.sortedWith(compareByDescending<Album> { years[it.key] }.thenBy { it.key })
        // The flow tries these URIs in order until it finds artwork. Playback uses the original albums.
        val songs = releases.flatMap { group.songs.getValue(it.key) }
        Singer(Album(key, group.name, counts(releases.size, songs.size), false, songs), releases)
    }
}

internal fun LibraryState.sameCatalogSource(other: LibraryState) =
    albums === other.albums && tracks === other.tracks && playlists === other.playlists &&
        browse === other.browse && likedSongUris == other.likedSongUris

internal class LibraryCatalog(
    val snapshot: LibraryState,
    val descending: Boolean,
    val groups: Map<String, Singer>,
    playlists: List<Album>,
) {
    private val sort = if (descending) LibrarySort.TITLE_DESCENDING else LibrarySort.TITLE_ASCENDING
    private fun ordered(items: List<Album>) = orderCassettes(items, sort, stableKeys = true)
    val all = buildList {
        add(createCassette)
        // Keep the localized Liked Songs cassette and its current tracks.
        val items = snapshot.albums + playlists
        items.firstOrNull { it.liked }?.let { add(it) }
        addAll(ordered(items.filterNot { it.creation || it.liked }))
    }
    val albums = all.filterNot { it.isPlaylist || it.creation }
    val mixtapes = all.filter { it.isPlaylist || it.creation }
    val singers = ordered(groups.values.map { it.cassette })
    val releases = groups.mapValues { ordered(it.value.albums) }
}

internal val createCassette = Album("create:playlist", "Create Playlist", "Make your own mixtape", false,
    emptyList(), creation = true)
