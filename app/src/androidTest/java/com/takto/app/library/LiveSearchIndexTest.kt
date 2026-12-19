package com.takto.app.library

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.takto.app.library.db.PlaylistEntity
import com.takto.app.library.db.StoredPlaylist
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LiveSearchIndexTest {
    @Test fun songResultsGroupByOriginalAlbumAndKeepOriginalTracks() = runBlocking {
        val studioSong = track(1, "Talk that Talk")
        val studioRemix = track(2, "Talk that Talk (Remix)")
        val unrelated = track(3, "Basics")
        val liveSong = track(4, "Talk that Talk (Live)")
        val studio = Album("studio", "Between 1&2", "Main Artist", false, listOf(studioSong, studioRemix, unrelated))
        val live = Album("live", "Talk that Talk Concert", "Main Artist", false, listOf(liveSong, unrelated))
        val index = LibrarySearchIndex.build(listOf(studio, live, studio))

        val songs = index.search(LibrarySearchOptions("   THAT talk ", LibrarySearchFilter.SONGS))
        assertEquals(listOf(studio, live), songs.collections)
        assertSame(studio.tracks, songs.collections.first().tracks)
        assertEquals(setOf(studioSong.uri.toString(), studioRemix.uri.toString()), songs.matchingTracks[studio.key])
        assertEquals(setOf(liveSong.uri.toString()), songs.matchingTracks[live.key])
        assertEquals(setOf(studio.key, live.key), songs.songOnlyCollections)

        val all = index.search(LibrarySearchOptions("that talk"))
        assertEquals(listOf(studio, live), all.collections)
        assertEquals(setOf(studio.key), all.songOnlyCollections)
        assertEquals(songs.matchingTracks, all.matchingTracks)
    }

    @Test fun artistAlbumAndPlaylistFiltersStayIndependent() = runBlocking {
        val song = track(1, "Talk that Talk", "Main Artist", "Café Guest")
        val album = Album("album", "Between 1&2", "Main Artist", false, listOf(song))
        val record = PlaylistEntity("mix", "Guest Favourites", "album", song.uri.toString(), 0, 0)
        val playlist = Album("playlist:mix", record.name, null, false, listOf(song),
            PlaylistCassette(StoredPlaylist(record, emptyList()), null))
        val index = LibrarySearchIndex.build(listOf(album, playlist))

        suspend fun at(query: String, filter: LibrarySearchFilter) =
            index.search(LibrarySearchOptions(query, filter)).collections

        assertEquals(listOf(album), at("CAFE GUE", LibrarySearchFilter.ARTISTS))
        assertEquals(listOf(album), at("tween", LibrarySearchFilter.ALBUMS))
        assertEquals(listOf(playlist), at("favourite", LibrarySearchFilter.PLAYLISTS))
        assertEquals(listOf(album, playlist), at("guest", LibrarySearchFilter.ALL))
        assertTrue(at("talk", LibrarySearchFilter.PLAYLISTS).isEmpty())
        assertTrue(at("not present", LibrarySearchFilter.ALL).isEmpty())
        assertEquals(listOf(playlist), at(" ", LibrarySearchFilter.PLAYLISTS))
        assertEquals(listOf(album), at(" ", LibrarySearchFilter.SONGS))
        assertEquals(listOf(album, playlist), at(" ", LibrarySearchFilter.ALL))
    }

    @Test fun categorizedSearchKeepsCreditsAndQueuesSeparate() = runBlocking {
        val song = track(1, "Guest Song", "Main", "Café Guest")
        val other = track(2, "Other", "Main")
        val album = Album("album", "Guest Sessions", "Main", false, listOf(song, other))
        val playlist = Album("system:liked", "Guest Mix", null, false, listOf(song), liked = true)
        val index = LibrarySearchIndex.build(listOf(playlist, album))
        val groups = checkNotNull(index.search(LibrarySearchOptions(" GuEsT ", categorized = true)).groups)
        assertEquals(listOf(album), groups.albums)
        assertEquals(listOf(playlist), groups.playlists)
        assertEquals(listOf(song), groups.songs)
        assertEquals("Café Guest", groups.artists.single().title)
        assertEquals(listOf(song), groups.artists.single().tracks)
        assertEquals(listOf(song, other), groups.collection("album")?.tracks)
        assertEquals(null, index.search(LibrarySearchOptions("Guest")).groups)
    }

    private fun track(id: Int, title: String, vararg artists: String): Track {
        val credit = artists.takeIf { it.isNotEmpty() }?.let {
            ArtistCredit(it.joinToString(" feat. "), it.toList(), it.joinToString())
        }
        return Track(
            Uri.parse("content://media/external/audio/media/$id"),
            TrackMetadata(title, credit, "Test album", null, null, IndexedTrackMetadata()),
        )
    }
}
