package com.takto.app.library

import com.takto.app.library.db.PlaylistEntity
import com.takto.app.library.db.StoredPlaylist
import org.junit.Assert.assertEquals
import org.junit.Test

class LibraryCatalogTest {
    private val alpha = cassette("album:alpha", "Alpha")
    private val zulu = cassette("album:zulu", "Zulu")
    private val liked = cassette("system:liked", "Liked").copy(liked = true)
    private val mix = cassette("playlist:mix", "Mixtape").copy(
        playlist = PlaylistCassette(
            StoredPlaylist(PlaylistEntity("mix", "Mixtape", "none", null, 0, 0), emptyList()),
            null,
        ),
    )

    @Test fun specialCassettesStayFirstWhenSortingEitherDirection() {
        val snapshot = LibraryState(albums = listOf(zulu, alpha))
        val singerA = Singer(cassette("singer:a", "Alice"), listOf(zulu, alpha))
        val singerZ = Singer(cassette("singer:z", "Zoe"), listOf(zulu))
        val groups = linkedMapOf(singerZ.cassette.key to singerZ, singerA.cassette.key to singerA)

        val ascending = LibraryCatalog(snapshot, false, groups, listOf(mix, liked))
        assertEquals(listOf(createCassette, liked, alpha, mix, zulu), ascending.all)
        assertEquals(listOf(alpha, zulu), ascending.albums)
        assertEquals(listOf(createCassette, liked, mix), ascending.mixtapes)
        assertEquals(listOf(singerA.cassette, singerZ.cassette), ascending.singers)
        assertEquals(listOf(alpha, zulu), ascending.releases.getValue(singerA.cassette.key))

        val descending = LibraryCatalog(snapshot, true, groups, listOf(mix, liked))
        assertEquals(listOf(createCassette, liked, zulu, mix, alpha), descending.all)
        assertEquals(listOf(zulu, alpha), descending.albums)
        assertEquals(listOf(createCassette, liked, mix), descending.mixtapes)
        assertEquals(listOf(singerZ.cassette, singerA.cassette), descending.singers)
        assertEquals(listOf(zulu, alpha), descending.releases.getValue(singerA.cassette.key))
    }

    @Test fun emptyLikedRemainsVisibleButFilteredLikedIsNotReintroduced() {
        val snapshot = LibraryState()
        val emptyLiked = LibraryCatalog(snapshot, false, emptyMap(), listOf(liked))
        assertEquals(listOf(createCassette, liked), emptyLiked.all)
        assertEquals(listOf(createCassette, liked), emptyLiked.mixtapes)
        assertEquals(emptyList<Album>(), emptyLiked.albums)
        assertEquals(emptyList<Album>(), emptyLiked.singers)

        val hiddenLiked = LibraryCatalog(snapshot, true, emptyMap(), listOf(mix))
        assertEquals(listOf(createCassette, mix), hiddenLiked.all)
        assertEquals(listOf(createCassette, mix), hiddenLiked.mixtapes)
    }

    private fun cassette(key: String, title: String) = Album(key, title, null, false, emptyList())
}
