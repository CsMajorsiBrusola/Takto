package com.takto.app.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlaybackSessionSnapshotTest {
    private val a = "content://media/external/audio/media/1"
    private val b = "content://media/external/audio/media/2"
    private val c = "content://media/external/audio/media/3"
    private val d = "content://media/external/audio/media/4"
    private val saved = PlaybackSessionSnapshot(
        queue = listOf(a, b, c, d),
        shuffleOrder = listOf(3, 1, 0, 2),
        index = 1,
        positionMs = 9000L,
        shuffle = true,
        repeatMode = 2,
        source = "Example album",
        speed = 1.25f,
        updatedAt = 2000L,
    )

    @Test fun remapsPermutationAndClampsPositionForSurvivingItem() {
        val restored = saved.remap(mapOf(b to 7000L, c to null, d to 10000L))

        assertEquals(saved.copy(
            queue = listOf(b, c, d),
            shuffleOrder = listOf(2, 0, 1),
            index = 0,
            positionMs = 7000L,
        ), restored)
    }

    @Test fun removedSelectionFollowsShuffleTraversalAndResetsPosition() {
        val restored = saved.remap(mapOf(a to null, c to null, d to null))

        assertEquals(saved.copy(
            queue = listOf(a, c, d),
            shuffleOrder = listOf(2, 0, 1),
            index = 0,
            positionMs = 0L,
        ), restored)
    }

    @Test fun corruptPermutationFallsBackToNaturalOrderAndWraps() {
        val restored = saved.copy(index = 3, shuffleOrder = listOf(0, 1, 1, 3), repeatMode = 99)
            .remap(mapOf(a to null, b to null))

        assertEquals(saved.copy(
            queue = listOf(a, b),
            shuffleOrder = listOf(0, 1),
            index = 0,
            positionMs = 0L,
            repeatMode = 0,
        ), restored)
    }

    @Test fun duplicateUrisRetainSelectedOccurrenceAndTraversal() {
        val duplicate = saved.copy(queue = listOf(a, b, a), shuffleOrder = listOf(2, 1, 0), index = 2)

        assertEquals(duplicate.copy(queue = listOf(a, a), shuffleOrder = listOf(1, 0), index = 1),
            duplicate.remap(mapOf(a to null)))
    }

    @Test fun emptySurvivingQueueDoesNotRestore() {
        assertNull(saved.remap(emptyMap()))
    }

    @Test fun codecsRoundTripDuplicatesAndRejectMalformedValues() {
        val queue = listOf(a, b, a)
        val order = listOf(2, 0, 1)
        assertEquals(queue, PlaybackSessionCodec.decodeQueue(PlaybackSessionCodec.encodeQueue(queue)))
        assertEquals(order, PlaybackSessionCodec.decodeOrder(PlaybackSessionCodec.encodeOrder(order)))
        assertNull(PlaybackSessionCodec.decodeQueue("file:///tmp/example"))
        assertNull(PlaybackSessionCodec.decodeOrder("0,invalid,2"))
    }
}
