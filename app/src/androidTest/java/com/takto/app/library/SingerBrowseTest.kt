package com.takto.app.library

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SingerBrowseTest {
    private fun song(id: Int, credit: String?, year: Int? = null) = Track(
        Uri.parse("content://media/external/audio/media/$id"),
        TrackMetadataResolver.resolve(IndexedTrackMetadata(title = "Song $id", artist = credit, year = year), null)
    )

    private fun album(key: String, title: String, vararg tracks: Track) =
        Album(key, title, null, false, tracks.toList())

    private suspend fun group(vararg albums: Album) =
        groupSingers(albums.toList(), "Unknown") { a, s -> "$a albums $s songs" }

    @Test fun primaryCreditsAreLocalToSingerBrowsing() = runBlocking {
        val joint = song(1, "Olivia Rodrigo, Chappell Roan")
        val structured = song(2, "Olivia Rodrigo; Chappell Roan")
        val session = album("a", "Session", joint, structured,
            song(3, "Taylor Swift feat. Post Malone"), song(4, "Taylor Swift & Bon Iver"),
            song(5, "Earth, Wind & Fire"), song(6, "Simon & Garfunkel"), song(7, null))
        val singers = group(session).values.associateBy { it.cassette.title }
        assertEquals(setOf("Olivia Rodrigo", "Taylor Swift", "Earth, Wind & Fire", "Simon & Garfunkel", "Unknown"),
            singers.keys)
        assertEquals("1 albums 2 songs", singers["Taylor Swift"]?.cassette?.artist)
        assertEquals("Olivia Rodrigo, Chappell Roan", joint.metadata.artist)
        assertEquals(listOf("Olivia Rodrigo", "Chappell Roan"), structured.metadata.artistCredit?.identities)
        val solo = album("b", "Solo", song(8, "Chappell Roan"))
        val independent = group(session, solo).values.single { it.cassette.title == "Chappell Roan" }
        assertEquals(listOf(solo), independent.albums)
    }

    @Test fun representativeArtworkAndSortedAlbumsKeepOriginalTracks() = runBlocking {
        val older = album("b", "Zulu", song(3, "Singer", 1999))
        val newer = album("z", "alpha", song(2, "Singer", 2023), song(1, "Singer", 2023))
        val other = album("a", "ALPHA", song(4, "Singer"))
        val groups = group(older, newer, other)
        val singer = groups.values.single()
        assertSame(newer.tracks.first(), singer.cassette.tracks.first())
        assertEquals("3 albums 4 songs", singer.cassette.artist)
        val state = LibraryState(albums = listOf(older, newer, other))
        val mix = Album("playlist", "Beta", null, false, emptyList(), liked = true)
        val ascending = LibraryCatalog(state, false, groups, listOf(mix))
        val descending = LibraryCatalog(state, true, groups, listOf(mix))
        assertEquals(listOf(other, newer, mix, older, createCassette), ascending.all)
        assertEquals(listOf(older, mix, other, newer, createCassette), descending.all)
        assertEquals(listOf(older, other, newer), descending.releases[singer.cassette.key])
        assertSame(newer.tracks, descending.albums.last().tracks)
        val fallback = album("d", "Another", song(5, "Singer"))
        assertEquals(group(fallback, other), group(other, fallback))
        assertEquals(singer.cassette.key, group(older).keys.single())
    }
}
