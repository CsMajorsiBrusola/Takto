package com.takto.app.library

import org.junit.Assert.*
import org.junit.Test

class ArtworkWindowTest {
    @Test fun velocityShiftsOnlyTheBufferAndReversalReordersImmediately() {
        val window = ArtworkWindow()
        window.reset(500f)
        assertTrue(window.update(500f, 500, 100))
        assertEquals((495..505).toSet(), window.order.toSet())
        assertFalse(window.update(500f, 500, 110))
        assertTrue(window.update(500.1f, 500, 120))
        assertEquals((496..506).toSet(), window.order.toSet())
        assertTrue(window.update(500.4f, 500, 140))
        assertEquals((497..507).toSet(), window.order.toSet())
        assertEquals(501, window.order[1])
        assertTrue(window.update(500.1f, 500, 160))
        assertEquals((493..503).toSet(), window.order.toSet())
        assertEquals(499, window.order[1])
    }

    @Test fun visibleAlbumsAlwaysHaveDistinctSlotsAndPriority() {
        val window = ArtworkWindow()
        for (index in listOf(0, 1, 10, 250, 500, 990, 999, 3)) {
            window.update(index.toFloat(), index, 1000)
            assertEquals(index, window.order[0])
            assertEquals((index - 3..index + 3).toSet(), window.order.take(7).toSet())
            assertEquals(11, window.order.map { Math.floorMod(it, 11) }.distinct().size)
        }
    }
}
