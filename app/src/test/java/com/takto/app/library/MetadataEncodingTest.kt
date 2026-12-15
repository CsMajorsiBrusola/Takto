package com.takto.app.library

import org.junit.Assert.assertEquals
import org.junit.Test

class MetadataEncodingTest {
    private val artist = "Taylor Swift"
    private val expectedTitle = "The Other Side Of The Door (Taylor’s)"
    private val numberedTitle = "19. Taylor Swift - $expectedTitle"
    private val reportedTitle = "19. Taylor Swift - The Other Side Of The Door (Taylorâ€™s)"

    @Test
    fun repairsTheReportedTitleBeforeFilenameComparison() {
        for ((tag, filename) in listOf(reportedTitle to numberedTitle, numberedTitle to reportedTitle)) {
            val indexed = IndexedTrackMetadata(artist = artist, trackNumber = 1019, displayName = "$filename.flac")
            val embedded = EmbeddedTags(title = tag, artist = artist, trackNumber = "19/26")
            val result = TrackMetadataResolver.resolve(indexed, embedded)
            assertEquals(expectedTitle, result.title)
            assertEquals(embedded, result.embedded)
            assertEquals(indexed, result.indexed)
        }
    }

    @Test
    fun handlesNumberedArtistPrefixesEvenWhenTagsDifferFromFilename() {
        val indexed = IndexedTrackMetadata(
            title = reportedTitle, artist = artist, trackNumber = 19, displayName = "recording.flac"
        )
        assertEquals(expectedTitle, TrackMetadataResolver.resolve(indexed, null).title)
        assertEquals(
            expectedTitle,
            TrackMetadataResolver.resolve(indexed, EmbeddedTags(title = numberedTitle, trackNumber = "19")).title,
        )
        assertEquals(
            numberedTitle,
            TrackMetadataResolver.resolve(indexed.copy(trackNumber = 18), null).title,
        )
    }

    @Test
    fun repairsCurlyQuotesAndAccentsAlongsideAlreadyValidUnicode() {
        val tags = EmbeddedTags(
            title = "â€œDÃ©jÃ  Vuâ€\u009D — 夜に駆ける (Taylorâ€™s)",
            artist = "Björk; RosalÃ\u00ADa; 宇多田ヒカル",
        )
        val indexed = IndexedTrackMetadata(displayName = "audio.flac")
        val result = TrackMetadataResolver.resolve(indexed, tags)
        assertEquals("“Déjà Vu” — 夜に駆ける (Taylor’s)", result.title)
        assertEquals("Björk, Rosalía, 宇多田ヒカル", result.artist)
        assertEquals(listOf("Björk", "Rosalía", "宇多田ヒカル"), result.artistCredit?.identities)
        assertEquals(tags.artist, result.artistCredit?.raw)
        assertEquals(result, TrackMetadataResolver.resolve(indexed, tags))
        assertEquals(
            result.title,
            TrackMetadataResolver.resolve(indexed, tags.copy(title = result.title)).title,
        )
    }

    @Test
    fun preservesValidUnicodeNumericTitlesAndAmbiguousNumberedTags() {
        val indexed = IndexedTrackMetadata(artist = artist, trackNumber = 19, displayName = "audio.flac")
        for (title in listOf("505", "22", "1979", "7 rings", "19. Au revoir", "São Paulo — ‘夜’")) {
            assertEquals(title, TrackMetadataResolver.resolve(indexed, EmbeddedTags(title = title)).title)
        }
        assertEquals(
            "Song (Live)",
            TrackMetadataResolver.resolve(indexed.copy(displayName = "19. Song (Live).flac"), null).title,
        )
    }
}
