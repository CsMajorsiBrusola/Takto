package com.takto.app.playback

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackRestoreGateTest {
    @Test fun onlyOneRestoreCanRunAndApply() {
        val gate = PlaybackRestoreGate()

        assertTrue(gate.begin())
        assertFalse(gate.begin())
        assertTrue(gate.finish())
        assertFalse(gate.finish())
        assertFalse(gate.begin())
    }

    @Test fun explicitSelectionTakesPrecedenceOverInFlightRestore() {
        val gate = PlaybackRestoreGate()
        assertTrue(gate.begin())

        gate.abandon()

        assertFalse(gate.finish())
        gate.retryLater()
        assertFalse(gate.begin())
    }

    @Test fun failedLookupDoesNotPreventRetry() {
        val gate = PlaybackRestoreGate()
        assertTrue(gate.begin())
        gate.retryLater()

        assertTrue(gate.begin())
        assertTrue(gate.finish())
    }
}
