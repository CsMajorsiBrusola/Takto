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
        assertFalse(gate.begin())

        gate.abandon()

        assertFalse(gate.finish())
        assertFalse(gate.retryLater())
        assertFalse(gate.begin())
    }

    @Test fun failedLookupDoesNotPreventRetry() {
        val gate = PlaybackRestoreGate()
        assertTrue(gate.begin())
        assertFalse(gate.retryLater())

        assertTrue(gate.begin())
        assertTrue(gate.finish())
    }

    @Test fun requestsDuringLookupCoalesceIntoOneRetryAfterTemporaryFailure() {
        val gate = PlaybackRestoreGate()
        assertTrue(gate.begin())
        repeat(3) { assertFalse(gate.begin()) }

        assertTrue(gate.retryLater())
        assertTrue(gate.begin())
        assertFalse(gate.retryLater())
    }
}
