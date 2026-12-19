package com.takto.app.library

import org.junit.Assert.*
import org.junit.Test

class PlaylistCollectionTest {
    @Test fun mergesAndSortsDistinctCollectionIdentities() {
        val album = Album("volume\u0000sample", "Same title", "Artist", false, emptyList())
        val playlist = Album("playlist:test", "Same title", "Mixtape", false, emptyList())
        assertEquals(listOf(album, playlist), mergeCassettes(listOf(album), listOf(playlist), LibrarySort.LIBRARY_ORDER))
        assertNotEquals(album.key, playlist.key)
        assertEquals(listOf(playlist, album), mergeCassettes(listOf(album), listOf(playlist), LibrarySort.ARTIST_DESCENDING))
        assertEquals("cafe", foldedMetadata("CAFÉ"))
    }
}
