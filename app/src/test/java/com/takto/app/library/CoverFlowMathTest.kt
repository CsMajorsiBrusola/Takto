package com.takto.app.library

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

class CoverFlowMathTest {
    @Test fun landscapeFitsTheSevenProjectedCasesThroughoutASwipe() {
        val p = CoverFlowProjection()
        for ((w, h) in listOf(640 to 192, 850 to 260, 1024 to 632, 1440 to 520)) {
            p.resize(w, h + 8, 1f)
            val step = p.step
            p.resize(w, h, 1f, landscape = true)
            assertEquals(step, p.step, 0f)
            assertEquals(min(h * .88f * .85f, w * .397f), p.size, .001f)
            assertEquals(h / 2f, p.centerY, 0f)
            for (i in -350..350) {
                p.project(i / 100f)
                val m = p.matrix
                for (x in listOf(-519f, 519f)) {
                    val divisor = 1 + x * m[6]
                    assertTrue(abs((x * m[0] + m[2]) / divisor) <= w / 2)
                    assertTrue(p.centerY - 605 * m[4] / divisor >= 0)
                    assertTrue(p.centerY + 605 * m[4] / divisor <= h)
                }
            }
        }
    }

    @Test fun mirroredPerspectiveAndSpacingMatchPrototype() {
        val p = CoverFlowProjection()
        p.resize(390, 400, 1f)
        assertEquals(210.6f, p.size, .001f)
        assertEquals(195.858f, p.step, .001f)
        for (d in listOf(0f, .5f, 1f, 2f, 3f)) {
            p.project(d)
            val right = p.matrix.copyOf()
            p.project(-d)
            assertEquals(-right[2], p.matrix[2], .001f)
            assertEquals(-right[6], p.matrix[6], .000001f)
            val angle = Math.toRadians(min(d, 1f) * 70.0)
            assertEquals(cos(angle), (right[0] / right[4]).toDouble(), .00001)
            assertEquals(-sin(angle), (right[6] * 3.7 * p.size / right[4]), .00001)
        }
        p.project(3f)
        assertEquals(.82f, p.matrix[2] / p.size, .0001f)
    }

    @Test fun flickInterruptReverseAndSnapAtAnyDepth() {
        for (base in listOf(9, 249, 499, 749, 989)) {
            val m = CoverFlowMotion()
            m.reset(base)
            m.down(200f, 0)
            m.drag(100f, 50, 100f, 999)
            m.release(50, 999)
            assertEquals(base + 6, m.target)
            m.tick(300)
            assertEquals(base + 4.75f, m.position, .001f)
            m.down(100f, 300)
            m.tick(400)
            assertFalse(m.moving)
            assertEquals(base + 4.75f, m.position, .001f)
            m.drag(90f, 410, 100f, 999)
            m.drag(110f, 420, 100f, 999)
            m.release(420, 999)
            // Reversal projects 5 albums back from base + 4.65, snapping to base.
            assertEquals(base, m.target)
            m.tick(1100)
            assertFalse(m.moving)
            assertEquals(m.target.toFloat(), m.position, 0f)
        }
    }

    @Test fun reverseFromEdgeWithoutDeadTravelAndReleaseAfterHold() {
        val m = CoverFlowMotion()
        m.down(0f, 0)
        m.drag(200f, 20, 100f, 9)
        m.drag(140f, 40, 100f, 9)
        assertEquals(.6f, m.position, .001f)
        m.release(150, 9)
        assertEquals(1, m.target)
    }
}
