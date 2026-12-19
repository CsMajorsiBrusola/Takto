package com.takto.app.library

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LibraryBrowseTest {
    @Test
    fun queryCombinesUnicodeTermsAcrossResolvedMetadataAndCredits() = runBlocking {
        val match = track(1, "Café 夜", "Straße", "Main Artist", "Guest Artist")
        val noAlbumMatch = track(2, "Café 夜", "Other Album", "Guest Artist")
        val noGuestMatch = track(3, "Café 夜", "Straße", "Main Artist")
        val index = LibraryBrowseIndex.build(listOf(noAlbumMatch, match, noGuestMatch))

        val result = index.browse(LibraryBrowseOptions(rawQuery = "CAFE\u0301\u00A0夜\u3000STRASSE guest"))

        assertEquals(listOf(match), result.displayedTracks)
        assertEquals("Café 夜", result.displayedTracks.single().metadata.title)
        assertTrue(index.browse(LibraryBrowseOptions(rawQuery = "cafe")).displayedTracks.isEmpty())
    }

    @Test
    fun artistAndAlbumFacetsCombineAndKeepTheirOptionsWhenQueryChanges() = runBlocking {
        val match = track(1, "Song", "Café", "Main Artist", "Guest Artist")
        val sameAlbumWithoutGuest = track(2, "Song", "CAFE\u0301", "Main Artist")
        val guestWithoutAlbum = track(3, "Song", null, "Guest Artist")
        val index = LibraryBrowseIndex.build(listOf(match, sameAlbumWithoutGuest, guestWithoutAlbum))
        val all = index.browse(LibraryBrowseOptions())
        val guest = all.artists.single { it.label == "Guest Artist" }
        val cafe = all.albums.single()

        val filters = LibraryBrowseOptions(artistKey = guest.key, albumKey = cafe.key)
        val filtered = index.browse(filters)
        assertEquals(listOf(match), filtered.displayedTracks)

        val noResults = index.browse(filters.copy(rawQuery = "Absent title"))
        assertTrue(noResults.displayedTracks.isEmpty())
        assertEquals(all.artists, noResults.artists)
        assertEquals(all.albums, noResults.albums)
    }

    @Test
    fun sortKeepsMissingValuesLastAndTiesInUriOrderInBothDirections() = runBlocking {
        val alpha = track(1, "Alpha", "Album", "Artist")
        val zuluHighUri = track(3, "Zulu", "Zebra", "Zed")
        val zuluLowUri = track(2, "ZULU", "ZEBRA", "ZED")
        val missing = track(4, null, null)
        val input = listOf(missing, zuluHighUri, alpha, zuluLowUri)
        val index = LibraryBrowseIndex.build(input)

        assertEquals(input, index.browse(LibraryBrowseOptions()).displayedTracks)
        val ascending = listOf(
            LibrarySort.TITLE_ASCENDING, LibrarySort.ARTIST_ASCENDING, LibrarySort.ALBUM_ASCENDING,
        )
        val descending = listOf(
            LibrarySort.TITLE_DESCENDING, LibrarySort.ARTIST_DESCENDING, LibrarySort.ALBUM_DESCENDING,
        )
        ascending.forEach { sort ->
            val result = index.browse(LibraryBrowseOptions(sort = sort))
            assertEquals(listOf(alpha, zuluLowUri, zuluHighUri, missing), result.displayedTracks)
        }
        descending.forEach { sort ->
            val result = index.browse(LibraryBrowseOptions(sort = sort))
            assertEquals(listOf(zuluLowUri, zuluHighUri, alpha, missing), result.displayedTracks)
        }
    }

    private fun track(id: Int, title: String?, album: String?, vararg artists: String): Track {
        val credit = artists.takeIf { it.isNotEmpty() }?.let {
            ArtistCredit(it.joinToString("; "), it.toList(), it.joinToString())
        }
        return Track(
            Uri.parse("content://media/external/audio/media/$id"),
            TrackMetadata(title, credit, album, null, null, IndexedTrackMetadata()),
        )
    }
}
