package com.takto.app.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MultiArtistMetadataTest {
    @Test
    fun florida() = assertSources("Taylor Swift - Florida!!!", "Taylor Swift; Florence + The Machine", "Florida!!!")

    @Test
    fun flowers() = assertSources("Faye Webster - Flowers", "Faye Webster; Father", "Flowers")

    @Test
    fun overslept() = assertSources("Faye Webster - Overslept", "Faye Webster; mei ehara", "Overslept")

    @Test
    fun legoRing() = assertSources("Faye Webster - Lego Ring", "Faye Webster; Lil Yachty", "Lego Ring")

    @Test
    fun californiaAndMe() =
        assertSources("Laufey - California and Me", "Laufey; Philharmonia Orchestra", "California and Me")

    @Test
    fun breathe() =
        assertSources("Taylor Swift - Breathe (Taylor’s)", "Taylor Swift; Colbie Caillat", "Breathe (Taylor’s)")

    @Test
    fun fortnight() = assertSources("Taylor Swift - Fortnight", "Taylor Swift; Post Malone", "Fortnight")

    @Test
    fun legitimateTitlesSurviveEverySource() {
        val titles = listOf(
            "Elizabeth Taylor",
            "Forget-Me-Not",
            "BATTITUDE (NAYEON, JEONGYEON, MOMO, MINA)",
            "DAT AHH DAT OOH (SANA, JIHYO, DAHYUN, CHAEYOUNG, TZUYU)",
            "Jonny (Reprise)",
            "Wi\$h Li\$t",
            "Fifteen (Taylor’s)",
            "Father Figure",
            "505",
            "22",
            "1979",
            "7 rings",
        )
        titles.forEach { title -> assertSources(title, "Taylor Swift; Father", title) }
    }

    @Test
    fun artistFormattingTrimsSemicolonEntriesAndPreservesTheirOrder() {
        val examples = mapOf(
            "Laufey" to "Laufey",
            "Taylor Swift; Post Malone" to "Taylor Swift, Post Malone",
            "Taylor Swift; Florence + The Machine" to "Taylor Swift, Florence + The Machine",
            "Faye Webster; Father" to "Faye Webster, Father",
            "Faye Webster; mei ehara" to "Faye Webster, mei ehara",
            "Faye Webster; Lil Yachty" to "Faye Webster, Lil Yachty",
            "Laufey; Philharmonia Orchestra" to "Laufey, Philharmonia Orchestra",
            "Taylor Swift; Colbie Caillat" to "Taylor Swift, Colbie Caillat",
            "  Björk ; ; 宇多田ヒカル;  Rosalía  ; " to "Björk, 宇多田ヒカル, Rosalía",
            " ; Laufey ; " to "Laufey",
            "   " to null,
            "; ;" to null,
        )
        examples.forEach { (raw, display) ->
            val result = TrackMetadataResolver.resolve(IndexedTrackMetadata(artist = raw), null)
            assertEquals(raw, display, result.artist)
            assertEquals(raw, result.indexed.artist)
        }
        assertNull(TrackMetadataResolver.resolve(IndexedTrackMetadata(), null).artist)
    }

    @Test
    fun legitimatePunctuationNeverSeparatesArtists() {
        val artists = listOf("Florence + The Machine", "AC/DC", "Earth, Wind & Fire", "Simon & Garfunkel")
        artists.forEach { name ->
            val solo = TrackMetadataResolver.resolve(IndexedTrackMetadata(artist = name), null)
            assertEquals(listOf(name), solo.artistCredit?.identities)
            assertEquals(name, solo.artist)

            val shared = TrackMetadataResolver.resolve(IndexedTrackMetadata(artist = "$name; Guest"), null)
            assertEquals(listOf(name, "Guest"), shared.artistCredit?.identities)
            assertEquals("$name, Guest", shared.artist)
        }
        assertSources("Earth - Song", "Earth, Wind & Fire; Guest", "Earth - Song")
        assertSources("AC - Song", "AC/DC; Guest", "AC - Song")
        assertSources("Florence - Song", "Florence + The Machine; Guest", "Florence - Song")
        assertSources("Simon - Song", "Simon & Garfunkel; Guest", "Simon - Song")
    }

    @Test
    fun caseInsensitiveMatchingSupportsSuffixesAndWholeCredits() {
        val artists = "Main Artist; Guest Artist"
        assertSources("gUeSt ArTiSt — Song (feat. Someone) [Live]", artists, "Song (feat. Someone) [Live]")
        assertSources("Song – mAIN aRTIST", artists, "Song")
        assertSources("MAIN ARTIST;Guest Artist - Song", artists, "Song")
        assertSources("Song - Main Artist; Guest Artist", artists, "Song")
        assertSources("Main Artist - Guest Artist", artists, "Main Artist - Guest Artist")
        assertSources("Main Artist - Guest Artist - Song", artists, "Main Artist - Guest Artist - Song")
    }

    @Test
    fun multiArtistFilenamePrefixesKeepExistingTrackNumberRules() {
        val indexed = IndexedTrackMetadata(artist = "Artist; Guest", displayName = "7 Artist - 22 (Live).flac")
        assertEquals("22 (Live)", TrackMetadataResolver.resolve(indexed, EmbeddedTags(trackNumber = "7")).title)
        assertEquals(
            "7 Artist - 22 (Live)",
            TrackMetadataResolver.resolve(indexed, EmbeddedTags(trackNumber = "8")).title,
        )
        val numbered = "01 - Artist - 1979.flac"
        assertEquals(
            "1979",
            TrackMetadataResolver.resolve(
                IndexedTrackMetadata(displayName = numbered),
                EmbeddedTags(title = numbered, artist = "Artist; Guest"),
            ).title,
        )
    }

    @Test
    fun normalizationIsRepeatableAndKeepsRawArtistCredits() {
        val raw = "  Artist; ; Guest  "
        val embedded = EmbeddedTags(title = "Artist - Song (Live)", artist = raw)
        val indexed = IndexedTrackMetadata(artist = "Indexed Artist", displayName = "recording.flac")
        val first = TrackMetadataResolver.resolve(indexed, embedded)
        assertEquals(first, TrackMetadataResolver.resolve(indexed, embedded))
        assertEquals(raw, first.embedded?.artist)
        assertEquals(raw, first.artistCredit?.raw)
        assertEquals("Indexed Artist", first.indexed.artist)
        assertEquals(listOf("Artist", "Guest"), first.artistCredit?.identities)
        assertEquals("Artist, Guest", first.artist)
        val normalizedAgain = TrackMetadataResolver.resolve(indexed, EmbeddedTags(first.title, first.artist))
        assertEquals(first.title, normalizedAgain.title)
        assertEquals(first.artist, normalizedAgain.artist)

        val fallback = TrackMetadataResolver.resolve(indexed, EmbeddedTags(artist = " ; ; "))
        assertEquals("Indexed Artist", fallback.artist)
    }

    private fun assertSources(rawTitle: String, rawArtist: String, expectedTitle: String) {
        val cases = listOf(
            "filename" to TrackMetadataResolver.resolve(IndexedTrackMetadata(artist = rawArtist, displayName = "$rawTitle.flac"), null),
            "embedded" to TrackMetadataResolver.resolve(
                IndexedTrackMetadata(displayName = "recording.flac"), EmbeddedTags(title = rawTitle, artist = rawArtist)
            ),
            "MediaStore" to TrackMetadataResolver.resolve(
                IndexedTrackMetadata(title = rawTitle, artist = rawArtist, displayName = "recording.flac"), null
            ),
        )
        cases.forEach { (source, result) ->
            assertEquals(source, expectedTitle, result.title)
            assertEquals(source, rawArtist.replace("; ", ", "), result.artist)
        }
    }
}
