package com.takto.app.playback

import org.junit.Assert.assertEquals
import org.junit.Test

class ListeningHistoryRecorderTest {
    @Test fun shortTracksQualifyAfterHalfTheTrackWithAOneSecondMinimum() {
        assertEquals(1_000L, ListeningHistoryRecorder.qualifyingTime(1_500))
        assertEquals(4_000L, ListeningHistoryRecorder.qualifyingTime(8_000))
    }

    @Test fun longOrUnknownTracksQualifyAfterTenSeconds() {
        assertEquals(10_000L, ListeningHistoryRecorder.qualifyingTime(180_000))
        assertEquals(10_000L, ListeningHistoryRecorder.qualifyingTime(-1))
    }
}
