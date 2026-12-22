package com.takto.app.playback

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class LrcLyricsTest {
    @Test fun sortsOutOfOrderCuesAndGroupsDuplicateTimestamps() {
        val lyrics = LrcLyrics.parse(
            "[00:04]Last\n[00:02.00]First\n[00:02.000]First\n[00:02]\n[00:02]Harmony\n[00:03]\nUntimed",
        )
        assertEquals(listOf("First\nHarmony", "Last"), lyrics.lines.map { it.text })
        assertEquals(-1, lyrics.activeLine(1999))
        assertEquals(0, lyrics.activeLine(2000))
        assertEquals(-1, lyrics.activeLine(3000))
        assertEquals(1, lyrics.activeLine(4000))
    }

    @Test fun resolvesForwardAndBackwardSeeksWithoutRetainingThePreviousCue() {
        val lyrics = LrcLyrics.parse("[00:01.005]First\n[00:02]\n[00:03.25]Last\n[offset:-100]")
        assertEquals(1, lyrics.activeLine(3150))
        assertEquals(-1, lyrics.activeLine(3149))
        assertEquals(0, lyrics.activeLine(905))
        assertEquals(-1, lyrics.activeLine(904))
        assertEquals(0, lyrics.activeLine(1899))
        assertEquals(-1, lyrics.activeLine(1900))
    }

    @Test fun negativeOffsetsKeepTheLatestCueAtPlaybackStart() {
        val lyrics = LrcLyrics.parse("[00:00.100]Earlier\n[00:00.200]Later\n[offset:-300]")
        assertEquals("Later", lyrics.lines[lyrics.activeLine(0)].text)
    }

    @Test fun invalidatesTheActiveCacheWhenTrackOrSourceChanges() = runBlocking {
        val cache = ActiveLyricsCache()
        val first = cache.load("first", "[00:01]One")
        assertSame(first, cache.load("first", "[00:01]One"))
        val second = cache.load("second", "[00:01]One")
        assertNotSame(first, second)
        val changed = cache.load("second", "[00:02]Two")
        assertEquals(-1, changed.activeLine(1000))
        assertEquals("Two", changed.lines[changed.activeLine(2000)].text)
        assertFalse(cache.load("third", null).synchronized)
    }

    @Test fun parsesFractionsRepeatedTagsBoundariesAndOffset() {
        val lyrics = LrcLyrics.parse("[ar:名前]\n[00:01.2][00:03.025]你好 [echo]\n[00:02.05]\n[offset:+200]")
        assertTrue(lyrics.synchronized)
        assertEquals(listOf(1400L, 3225L), lyrics.lines.map { it.positionMs })
        assertEquals("你好 [echo]", lyrics.lines.first().text)
        assertEquals(-1, lyrics.activeLine(1399))
        assertEquals(0, lyrics.activeLine(1400))
        assertEquals(-1, lyrics.activeLine(2250))
        assertEquals(1, lyrics.activeLine(3225))
    }

    @Test fun preservesOrdinaryLinesAndPartiallyValidTimedText() {
        val plain = LrcLyrics.parse("[Verse 1]\n本当\n\nAnother line")
        assertFalse(plain.synchronized)
        assertEquals(listOf("[Verse 1]", "本当", "", "Another line"), plain.lines.map { it.text })
        val partial = LrcLyrics.parse("[00:72]Recovered\n[01:01:5]Valid\n[offset:-100]")
        assertEquals(listOf("Recovered", "Valid"), partial.lines.map { it.text })
        assertEquals(61400L, partial.lines.last().positionMs)
        assertTrue(LrcLyrics.parse(null).lines.isEmpty())
        assertTrue(LrcLyrics.parse("[00:02.0]\n[ti:Song]").lines.isEmpty())
    }
}
