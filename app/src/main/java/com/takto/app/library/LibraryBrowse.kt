package com.takto.app.library

import android.icu.lang.UCharacter
import java.text.Normalizer
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal enum class LibrarySort {
    LIBRARY_ORDER,
    TITLE_ASCENDING,
    TITLE_DESCENDING,
    ARTIST_ASCENDING,
    ARTIST_DESCENDING,
    ALBUM_ASCENDING,
    ALBUM_DESCENDING,
}

internal data class LibraryBrowseOptions(
    val rawQuery: String = "",
    val sort: LibrarySort = LibrarySort.LIBRARY_ORDER,
    val artistKey: String? = null,
    val albumKey: String? = null,
    val ignoreLeadingArticles: Boolean = false,
)

internal data class LibraryFacet(val key: String, val label: String)

internal data class LibraryBrowseState(
    val options: LibraryBrowseOptions = LibraryBrowseOptions(),
    val displayedTracks: List<Track> = emptyList(),
    val artists: List<LibraryFacet> = emptyList(),
    val albums: List<LibraryFacet> = emptyList(),
    val isUpdating: Boolean = false,
)

internal enum class LibraryBrowseStatus {
    PERMISSION_REQUIRED,
    LOADING,
    ERROR,
    EMPTY_LIBRARY,
    NO_RESULTS,
    CONTENT,
}

internal class LibraryBrowseIndex private constructor(
    private val entries: List<Entry>,
    private val artists: List<LibraryFacet>,
    private val albums: List<LibraryFacet>,
) {
    suspend fun browse(options: LibraryBrowseOptions): LibraryBrowseState {
        val context = currentCoroutineContext()
        val terms = options.rawQuery.split(unicodeWhitespace)
            .filter(String::isNotEmpty)
            .map(::searchKey)
        val matches = entries.filter { entry ->
            context.ensureActive()
            (options.artistKey == null || options.artistKey in entry.artistKeys) &&
                (options.albumKey == null || options.albumKey == entry.album) &&
                terms.all { term -> entry.searchFields.any { it.contains(term) } }
        }
        val ordered = when (options.sort) {
            LibrarySort.LIBRARY_ORDER -> matches
            LibrarySort.TITLE_ASCENDING -> matches.sortedWith(by(Entry::title,
                ignoreLeadingArticles = options.ignoreLeadingArticles))
            LibrarySort.TITLE_DESCENDING -> matches.sortedWith(by(Entry::title, descending = true,
                ignoreLeadingArticles = options.ignoreLeadingArticles))
            LibrarySort.ARTIST_ASCENDING -> matches.sortedWith(by(Entry::artist,
                ignoreLeadingArticles = options.ignoreLeadingArticles))
            LibrarySort.ARTIST_DESCENDING -> matches.sortedWith(by(Entry::artist, descending = true,
                ignoreLeadingArticles = options.ignoreLeadingArticles))
            LibrarySort.ALBUM_ASCENDING -> matches.sortedWith(by(Entry::album,
                ignoreLeadingArticles = options.ignoreLeadingArticles))
            LibrarySort.ALBUM_DESCENDING -> matches.sortedWith(by(Entry::album, descending = true,
                ignoreLeadingArticles = options.ignoreLeadingArticles))
        }
        return LibraryBrowseState(options, ordered.map(Entry::track), artists, albums)
    }

    private data class Entry(
        val track: Track,
        val uri: String,
        val title: String?,
        val artist: String?,
        val album: String?,
        val artistKeys: List<String>,
        val searchFields: List<String>,
    )

    companion object {
        private val unicodeWhitespace = Regex("[\\p{Z}\\u0009-\\u000D\\u0085]+")

        suspend fun build(tracks: List<Track>): LibraryBrowseIndex {
            val context = currentCoroutineContext()
            val artists = sortedMapOf<String, String>()
            val albums = sortedMapOf<String, String>()
            val entries = tracks.map { track ->
                context.ensureActive()
                val metadata = track.metadata
                val title = metadata.title.keyOrNull()
                val artist = metadata.artist.keyOrNull()
                val album = metadata.album?.let { registerFacet(albums, it) }
                val credits = metadata.artistCredit?.identities.orEmpty().ifEmpty {
                    listOfNotNull(metadata.artist)
                }
                val artistKeys = credits.mapNotNull { registerFacet(artists, it) }
                Entry(
                    track, track.uri.toString(), title, artist, album, artistKeys,
                    listOfNotNull(title, artist, album, track.albumCredit.keyOrNull()) + artistKeys,
                )
            }
            return LibraryBrowseIndex(
                entries,
                artists.map { (key, label) -> LibraryFacet(key, label) },
                albums.map { (key, label) -> LibraryFacet(key, label) },
            )
        }

        private fun registerFacet(labels: MutableMap<String, String>, label: String): String? {
            val key = label.keyOrNull() ?: return null
            val previous = labels[key]
            if (previous == null || label < previous) labels[key] = label
            return key
        }

        private fun String?.keyOrNull(): String? = this?.takeIf(String::isNotBlank)?.let(::searchKey)

        private fun searchKey(text: String): String {
            val decomposed = Normalizer.normalize(text, Normalizer.Form.NFD)
            val folded = UCharacter.foldCase(decomposed, true)
            return Normalizer.normalize(folded, Normalizer.Form.NFC)
        }

        private fun by(
            key: (Entry) -> String?,
            descending: Boolean = false,
            ignoreLeadingArticles: Boolean = false,
        ): Comparator<Entry> =
            Comparator { first, second ->
                val left = key(first)?.let { if (ignoreLeadingArticles) it.withoutLeadingArticle() else it }
                val right = key(second)?.let { if (ignoreLeadingArticles) it.withoutLeadingArticle() else it }
                val compared = when {
                    left == null -> if (right == null) 0 else 1
                    right == null -> -1
                    descending -> right.compareTo(left)
                    else -> left.compareTo(right)
                }
                compared.takeIf { it != 0 } ?: first.uri.compareTo(second.uri)
            }

        private fun String.withoutLeadingArticle(): String =
            replace(Regex("^(?:the|an?|)\\s+", RegexOption.IGNORE_CASE), "")
    }
}
