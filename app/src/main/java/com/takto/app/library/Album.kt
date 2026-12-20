package com.takto.app.library

import android.icu.lang.UCharacter
import java.text.Normalizer

internal data class Album(
    val key: String,
    val title: String?,
    val artist: String?,
    val compilation: Boolean,
    val tracks: List<Track>,
    val playlist: PlaylistCassette? = null,
    val creation: Boolean = false,
    val liked: Boolean = false,
) {
    val isPlaylist get() = playlist != null || liked
}

private fun key(value: String?) = UCharacter.foldCase(
    Normalizer.normalize(value.orEmpty().trim(), Normalizer.Form.NFC), true
)

internal val Track.disc: Int
    get() = metadata.embedded?.discNumber?.substringBefore('/')?.trim()?.toIntOrNull()?.takeIf { it > 0 }
        ?: discNumber ?: metadata.indexed.trackNumber?.div(1000)?.takeIf { it > 0 } ?: 1

internal val Track.albumCredit: String?
    get() = metadata.embedded?.albumArtist?.takeIf { it.isNotBlank() } ?: albumArtist

internal class AlbumIndex(tracks: List<Track>) {
    private val byUri = HashMap<android.net.Uri, Album>()
    val all: List<Album>
    val byKey: Map<String, Album>

    fun albumFor(uri: android.net.Uri): Album? = byUri[uri]

    init {
        val unique = tracks.distinctBy { it.uri }
        val credits = unique.filter { it.albumId != null && it.albumCredit != null }
            .groupBy { it.volume to it.albumId }
            .mapValues { (_, group) -> group.map { key(it.albumCredit) }.distinct().singleOrNull() }
        val grouped = unique.groupBy { track ->
            val title = key(track.metadata.album)
            val credit = track.albumCredit?.let(::key) ?: credits[track.volume to track.albumId]
            val identity = when {
                title.isEmpty() -> "unknown:" + (credit ?: key(track.metadata.artist))
                credit != null -> "artist:$credit"
                track.albumId != null -> "album:${track.albumId}"
                else -> "artist:" + key(track.metadata.artist)
            }
            "${track.volume}\u0000$title\u0000$identity"
        }
        val order = compareBy<Track>({ it.disc }, { it.metadata.trackNumber ?: Int.MAX_VALUE },
            { it.metadata.title.orEmpty() }, { it.uri.toString() })
        all = grouped.map { (id, group) ->
            val artists = group.mapNotNull { it.metadata.artist }.distinctBy(::key)
            val album = Album(id, group.first().metadata.album,
                group.firstNotNullOfOrNull { it.albumCredit } ?: artists.singleOrNull(),
                artists.size > 1, group.sortedWith(order))
            group.forEach { byUri[it.uri] = album }
            album
        }
        byKey = all.associateBy { it.key }
    }

    // A song match exposes its entire album. Preserve the first match's browse order.
    fun visible(matches: List<Track>): List<Album> =
        matches.mapNotNull { byUri[it.uri] }.distinctBy { it.key }
}
