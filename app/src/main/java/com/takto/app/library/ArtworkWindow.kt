package com.takto.app.library

import kotlin.math.abs

/** Seven visible positions plus four lookahead slots. Positive velocity moves toward larger indices. */
internal class ArtworkWindow {
    val order = IntArray(11)
    private var previous = 0f
    private var time = 0L
    private var bias = 0
    private var center = -1

    fun reset(position: Float) {
        previous = position
        time = 0
        center = -1
        bias = 0
    }

    fun update(position: Float, focused: Int, now: Long): Boolean {
        val delta = position - previous
        val oldBias = bias
        if (delta != 0f) {
            val speed = abs(delta) * 1000 / (now - time).coerceAtLeast(4L)
            val direction = if (delta > 0) 1 else -1
            // Retain lookahead during deceleration. Reverse on the first opposite move.
            bias = direction * when {
                speed >= 8f -> 2
                speed >= 2f || direction * bias > 0 -> 1
                else -> 0
            }
            previous = position
            time = now
        }
        if (time == 0L) time = now
        if (center == focused && oldBias == bias) return false
        center = focused
        var count = 0
        order[count++] = focused
        val forward = if (bias < 0) -1 else 1
        for (distance in 1..(5 + abs(bias))) {
            order[count++] = focused + forward * distance
            if (distance <= 5 - abs(bias)) order[count++] = focused - forward * distance
        }
        return true
    }
}
