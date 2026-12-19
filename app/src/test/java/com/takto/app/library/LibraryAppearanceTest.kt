package com.takto.app.library

import org.junit.Assert.assertEquals
import org.junit.Test

class LibraryAppearanceTest {
    @Test fun defaultsToCarbonAtThirtyFivePercent() {
        val appearance = LibraryAppearance()
        assertEquals(LibraryBackgroundStyle.CARBON, appearance.style)
        assertEquals(35, appearance.intensity)
    }

    @Test fun intensityClampsAndRoundsToFivePercentSteps() {
        val expected = mapOf(Int.MIN_VALUE to 10, 12 to 10, 13 to 15, 35 to 35,
            57 to 55, 58 to 60, Int.MAX_VALUE to 60)
        for ((input, output) in expected) {
            assertEquals("Intensity $input", output, LibraryAppearance.normalizeIntensity(input))
        }
    }
}
