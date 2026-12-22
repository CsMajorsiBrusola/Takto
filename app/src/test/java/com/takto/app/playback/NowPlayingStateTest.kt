package com.takto.app.playback

import org.junit.Assert.*
import org.junit.Test

class NowPlayingStateTest {
    @Test fun reordersOnlyUpcomingSlotsInEffectiveOrder() {
        val shuffled = listOf(4, 1, 3, 0, 2)
        assertEquals(listOf(4, 1, 2, 3, 0), reorderQueueOccurrences(shuffled, listOf(3, 0, 2), 2, 3))
        assertEquals(listOf(2, 1, 4, 3, 0), reorderQueueOccurrences(shuffled, listOf(3, 0, 2, 4), 4, 3))
        assertNull(reorderQueueOccurrences(shuffled, listOf(3, 0, 2), 1, 0))
        assertNull(reorderQueueOccurrences(emptyList(), emptyList(), 0, 1))
    }
    @Test fun sleepTimerUsesMonotonicDeadlineAndCanBeAdjustedOrCancelled() {
        var clock = 1000L
        val timer = SleepTimerDeadline { clock }
        assertFalse(timer.hasExpired())
        assertTrue(timer.set(60))
        assertFalse(timer.set(61))
        assertEquals(3_601_000L, timer.deadline)
        clock = 5_000
        assertTrue(timer.set(5))
        assertEquals(305_000L, timer.deadline)
        clock = 304_999
        assertFalse(timer.hasExpired())
        clock++
        assertTrue(timer.hasExpired())
        timer.set(0)
        assertFalse(timer.hasExpired())
    }

    @Test fun removalTargetsOneUpcomingOccurrenceAndRejectsStaleOrCurrentEntries() {
        val ids = listOf("repeat", "current", "repeat", "another")
        val order = listOf(0, 1, 3, 2)
        fun allowed(index: Int, expectedCurrent: Int = 1, expected: List<String> = ids) =
            canRemoveQueueEntry(index, 1, expectedCurrent, expected, ids.size, ids::get) { item ->
                order.getOrNull(order.indexOf(item) + 1) ?: -1
            }
        assertTrue(allowed(2))
        assertFalse(allowed(0))
        assertFalse(allowed(1))
        assertFalse(allowed(2, expectedCurrent = 3))
        assertFalse(allowed(2, expected = listOf("repeat", "current", "another", "repeat")))
    }

    @Test fun readsUnsynchronisedLocalId3LyricsAndRejectsMalformedFrames() {
        val header = byteArrayOf(3, 101, 110, 103, 0)
        assertEquals("one\ntwo", decodeId3Lyrics(header + "one\ntwo".toByteArray()))
        assertNull(decodeId3Lyrics(byteArrayOf(1, 101, 110, 103, 4)))
    }
}
