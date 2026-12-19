package com.takto.app.library

import androidx.core.net.toUri
import org.junit.Assert.assertEquals
import org.junit.Test

class AlbumIndexTest {
    private fun track(id: Int, artist: String, albumId: Long, disc: Int, number: Int, credit: String? = null): Track {
        val tags = EmbeddedTags(title = "Track $id", artist = artist, album = "夜行",
            albumArtist = credit, discNumber = "$disc/2", trackNumber = "$number/8")
        return Track("content://media/external/audio/media/$id".toUri(),
            TrackMetadataResolver.resolve(IndexedTrackMetadata(), tags), "external", albumId)
    }

    @Test fun sharedTitlesAndCompilationsUseWholeOrderedAlbums() {
        val first = track(1, "One", 2, 1, 1)
        val second = track(2, "Two", 2, 1, 2)
        val other = track(3, "Three", 3, 1, 1)
        val input = listOf(second, other, first, first)
        val index = AlbumIndex(input)
        assertEquals(2, index.visible(input).size)
        assertEquals(listOf(first, second), index.visible(listOf(second)).single().tracks)
        assertEquals(other, index.visible(listOf(other, first)).first().tracks.single())
    }

    @Test fun sharedAlbumArtistUnitesDiscsAndSeparatesNamesakes() {
        val first = track(11, "One", 1, 1, 6, "Group")
        val second = track(12, "Two", 2, 2, 1, "Group")
        val other = track(13, "Three", 2, 1, 1, "Solo")
        val index = AlbumIndex(listOf(second, other, first))
        assertEquals(listOf(first, second), index.visible(listOf(second)).single().tracks)
        assertEquals(1, index.visible(listOf(other)).single().tracks.size)
    }

    @Test fun largeCollectionPreservesFilteredOrderAndGroupsMissingMetadata() {
        val tracks = List(10000) { track(it, "Artist", it.toLong(), 1, 1) }
        val index = AlbumIndex(tracks)
        assertEquals(10000, index.visible(tracks).size)
        val matches = listOf(tracks.last(), tracks.first())
        assertEquals(matches, index.visible(matches).flatMap { it.tracks })
        assertEquals(emptyList<Album>(), index.visible(emptyList()))
        val unknown = matches.map { it.copy(metadata = it.metadata.copy(album = null)) }
        assertEquals(2, AlbumIndex(unknown).visible(unknown).single().tracks.size)
    }
}
