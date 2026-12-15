package com.takto.app.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TrackMetadataResolverTest {
    @Test
    fun embeddedTagsWinWithoutRewritingTitle() {
        val indexed = IndexedTrackMetadata("01 - Artist - Title", "Indexed Artist", "Indexed Album", 1001, "file.flac")
        val embedded = EmbeddedTags("07 – Artist (2024 Remaster)", "Artist", "Album", "7/12")

        val result = TrackMetadataResolver.resolve(indexed, embedded)

        assertEquals("07 – Artist (2024 Remaster)", result.title)
        assertEquals("Artist", result.artist)
        assertEquals("Album", result.album)
        assertEquals(7, result.trackNumber)
        assertEquals(embedded, result.embedded)
        assertEquals(indexed, result.indexed)
    }

    @Test
    fun missingOrInvalidEmbeddedFieldsFallBackIndependently() {
        val indexed = IndexedTrackMetadata("Known Title", "Known Artist", "Known Album", 2004, "other.flac")
        val embedded = EmbeddedTags(" ", "Tagged Artist", "<unknown>", "0/12")

        val result = TrackMetadataResolver.resolve(indexed, embedded)

        assertEquals("Known Title", result.title)
        assertEquals("Tagged Artist", result.artist)
        assertEquals("Known Album", result.album)
        assertEquals(4, result.trackNumber)
    }

    @Test
    fun filenameAndFilenameDerivedMediaStoreTitlesUseTheSameFallback() {
        val filename = "03 - Artist - My.Title (Live).FLAC"
        for (indexedTitle in listOf(null, filename, "03 - Artist - My.Title (Live)")) {
            val result = resolve(filename, artist = "Artist", indexedTitle = indexedTitle)
            assertEquals("My.Title (Live)", result.title)
        }
    }

    @Test
    fun embeddedFilenameCopiesAreNormalizedWithOrWithoutExtension() {
        val basename = "03 - Artist - Déjà Vu (feat. Guest) [2024 Remaster]"
        val filename = "$basename.FLAC"
        for (copiedTitle in listOf(filename, basename, "$basename.flac")) {
            val embedded = EmbeddedTags(copiedTitle, "Artist", "Album", "3/12")
            val result = resolve(filename, indexedTitle = basename, embedded = embedded)
            assertEquals("Déjà Vu (feat. Guest) [2024 Remaster]", result.title)
            assertEquals("Artist", result.artist)
            assertEquals(3, result.trackNumber)
            assertEquals(embedded, result.embedded)
        }
    }

    @Test
    fun distinctMediaStoreTitleCanReplaceAnEmbeddedFilenameCopy() {
        val filename = "04 - Artist - Alternate Mix.flac"
        val result = resolve(
            filename,
            indexedTitle = "Canonical Title",
            embedded = EmbeddedTags(title = filename, artist = "Artist", trackNumber = "4"),
        )
        assertEquals("Canonical Title", result.title)
    }

    @Test
    fun trackAndArtistTogetherConfirmASpaceSeparatedPrefix() {
        val filename = "7 Artist - 22.flac"
        assertEquals("22", resolve(filename, embedded = EmbeddedTags(filename, "Artist", trackNumber = "7")).title)
        assertEquals(
            "7 Artist - 22",
            resolve(filename, embedded = EmbeddedTags(filename, "Artist", trackNumber = "6")).title,
        )
        assertEquals(
            "7 Artist - 22",
            resolve(filename, embedded = EmbeddedTags(filename, "Artist")).title,
        )
    }

    @Test
    fun copiedEmbeddedTitlesKeepLegitimateNumbers() {
        for (title in listOf("505", "22", "1979", "7 rings")) {
            val filename = "$title.flac"
            assertEquals(title, resolve(filename, embedded = EmbeddedTags(filename, trackNumber = "7")).title)
        }
        val withArtistSuffix = "7 rings - Artist.flac"
        assertEquals(
            "7 rings",
            resolve(withArtistSuffix, embedded = EmbeddedTags(withArtistSuffix, "Artist", trackNumber = "7")).title,
        )
    }

    @Test
    fun explicitTrackNumberPrefixesAreRemovedFromFilenames() {
        val examples = mapOf(
            "1 - Song.flac" to "Song",
            "07. Song.mp3" to "Song",
            "03 Song.m4a" to "Song",
            "02_Song.ogg" to "Song",
            "04–Song.flac" to "Song",
        )
        examples.forEach { (filename, expected) -> assertEquals(filename, expected, resolve(filename).title) }
    }

    @Test
    fun matchingArtistPrefixesAndSuffixesAreRemovedAtNamingSeparators() {
        assertEquals("Song", resolve("aRtIsT – Song.flac", artist = "Artist").title)
        assertEquals("Song (2024 Remaster)", resolve("Song (2024 Remaster) — Artist.flac", artist = "Artist").title)
        assertEquals("Song", resolve("Artist - Duo - Song.flac", artist = "Artist - Duo").title)
        assertEquals("Song", resolve("Artist - 01 - Song.flac", artist = "Artist").title)
        assertEquals("22 - Song", resolve("01 - Artist - 22 - Song.flac", artist = "Artist").title)
        assertEquals("Artist Song", resolve("Artist Song.flac", artist = "Artist").title)
        assertEquals("Other Artist - Song", resolve("Other Artist - Song.flac", artist = "Artist").title)
    }

    @Test
    fun missingMetadataDoesNotCreatePlaceholderTags() {
        val result = TrackMetadataResolver.resolve(
            IndexedTrackMetadata("<unknown>", "<unknown>", "", 0),
            EmbeddedTags(),
        )
        assertNull(result.title)
        assertNull(result.artist)
        assertNull(result.album)
        assertNull(result.trackNumber)
        assertNull(resolve(".flac").title)
    }

    @Test
    fun unicodePunctuationAndCapitalizationArePreserved() {
        assertEquals("夜に駆ける！", resolve("01 – YOASOBI – 夜に駆ける！.flac", artist = "YOASOBI").title)
        assertEquals("Déjà Vu (Édition 2024)", resolve("Déjà Vu (Édition 2024).wav").title)
        assertEquals("第七章", resolve("archivo.flac", embedded = EmbeddedTags(title = "第七章")).title)
    }

    @Test
    fun featuredArtistsRemainInTitlesOrArtistTags() {
        assertEquals(
            "Song (feat. Guest)",
            resolve("Artist - Song (feat. Guest).flac", artist = "Artist").title,
        )
        assertEquals(
            "Artist feat. Guest - Song",
            resolve("Artist feat. Guest - Song.flac", artist = "Artist").title,
        )
        val tagged = resolve("Artist feat. Guest - Song.flac", artist = "Artist feat. Guest")
        assertEquals("Song", tagged.title)
        assertEquals("Artist feat. Guest", tagged.artist)
    }

    @Test
    fun ambiguousFilenamePartsAndDistinctMediaStoreTitlesArePreserved() {
        assertEquals("2001 – A Space Odyssey", resolve("2001 – A Space Odyssey.flac").title)
        assertEquals("007 Theme", resolve("007 Theme.flac").title)
        assertEquals("7-Mile", resolve("7-Mile.flac").title)
        assertEquals("01 - Song", resolve("01 - Song.flac", embedded = EmbeddedTags(trackNumber = "2")).title)
        assertEquals("Episode.v2", resolve("Episode.v2").title)
        assertEquals("Artist - Title", resolve("file.flac", artist = "Artist", indexedTitle = "Artist - Title").title)
    }

    @Test
    fun numericTitlesArePreservedEvenWhenTheyMatchTrackNumbers() {
        for (title in listOf("505", "22", "1979", "7 rings")) {
            assertEquals(title, resolve("$title.flac", embedded = EmbeddedTags(trackNumber = "7")).title)
            assertEquals(title, resolve("07 - $title.flac").title)
        }
    }

    private fun resolve(
        filename: String,
        artist: String? = null,
        indexedTitle: String? = null,
        embedded: EmbeddedTags? = null,
    ): TrackMetadata = TrackMetadataResolver.resolve(
        IndexedTrackMetadata(title = indexedTitle, artist = artist, displayName = filename),
        embedded,
    )
}
