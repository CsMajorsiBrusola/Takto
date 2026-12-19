package com.takto.app.library

import kotlin.math.*

internal fun portraitCaseWidth(width: Int, height: Int, density: Float) =
    minOf(width * .54f, height * .77f, 400f * density)

/** V2.1 geometry in pixels. Local coordinates are relative to the case center. */
internal class CoverFlowProjection {
    val matrix = FloatArray(9).apply { this[8] = 1f }
    var size = 0f
        private set
    var step = 1f
        private set
    private var spacing = 0f
    private var offset = .16f
    var centerY = 0f
        private set

    fun resize(width: Int, height: Int, density: Float, landscape: Boolean = false, portraitWidth: Float? = null) {
        // Preserve the previous case width and swipe distance after the
        // landscape header grew from 40dp to 48dp.
        size = portraitWidth ?: if (landscape) minOf(width * .54f, (height + 8f * density) * .77f, 400f * density)
            else portraitCaseWidth(width, height, density)
        step = max(1f, size * .93f)
        if (landscape && size > 0f) {
            val caseHeight = height * .88f
            size = min(caseHeight * .85f, width * .397f)
            val extent = .45f * width / size
            offset = min(.23f, extent - .96f)
            spacing = min(.36f, (extent - offset - .57f) / 2.5f)
            centerY = height / 2f
        } else {
            offset = .16f
            spacing = ((width / max(1f, size) - 1.8f) * .32f).coerceIn(.105f, .145f)
            centerY = height / 2f
        }
    }

    fun project(delta: Float) {
        val d = abs(delta)
        val t = min(1f, d)
        val turn = t * t * (3 - 2 * t)
        val depth = max(0f, d - 1)
        val angle = -sign(delta) * turn * 70 * (PI / 180)
        val scale = (1 - .19f * turn - .045f * depth) / 1000f
        // CSS perspective after translateX and rotateY: divide by 1 - z / (3.7 * size).
        matrix[0] = size * scale * cos(angle).toFloat()
        matrix[2] = size * sign(delta) * (offset * t + .45f * sin(t * PI / 2).toFloat() + spacing * depth)
        matrix[4] = size * scale
        matrix[6] = scale * sin(angle).toFloat() / 3.7f
    }
}

internal class CoverFlowMotion {
    var position = 0f
        private set
    var moving = false
        private set
    var target = 0
        private set
    var travel = 0f
        private set
    private var x = 0f
    private var time = 0L
    private var velocity = 0f
    private var start = 0f
    private var duration = 0f

    fun reset(index: Int) {
        moving = false
        target = index
        position = index.toFloat()
    }

    fun down(px: Float, now: Long) {
        moving = false
        x = px
        time = now
        velocity = 0f
        travel = 0f
    }

    fun drag(px: Float, now: Long, step: Float, last: Int) {
        val dx = x - px
        if (dx == 0f) return
        val dt = max(4L, now - time)
        val v = dx * 1000 / (step * dt)
        val weight = if (velocity * v <= 0) 1f else 1 - exp(-dt / 32f)
        velocity += (v - velocity) * weight
        time = now
        x = px
        travel += abs(dx)
        position = (position + dx / step).coerceIn(0f, last.toFloat())
    }

    fun release(now: Long, last: Int) {
        val speed = velocity.coerceIn(-24f, 24f) * max(0f, 1 - (now - time) / 80f)
        val projected = position + speed * min(.25f, abs(speed) / 60)
        settle(projected.roundToInt().coerceIn(0, last), now, speed)
    }

    fun settle(index: Int, now: Long, speed: Float = 0f) {
        val distance = abs(index - position)
        if (distance < .002f) return reset(index)
        start = position
        target = index
        time = now
        duration = (if (abs(speed) > 2) 2000 * distance / abs(speed) else 130 + 85 * distance)
            .coerceIn(90f, 640f)
        moving = true
    }

    fun tick(now: Long) {
        if (!moving) return
        val remaining = (1 - (now - time) / duration).coerceIn(0f, 1f)
        position = target + (start - target) * remaining * remaining
        moving = remaining > 0
    }
}
