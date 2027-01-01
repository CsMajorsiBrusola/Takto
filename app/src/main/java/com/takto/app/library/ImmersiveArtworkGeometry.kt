package com.takto.app.library

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ComposeShader
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.RectF
import android.graphics.Shader
import androidx.core.graphics.ColorUtils
import kotlin.math.roundToInt
import androidx.core.graphics.get

/** Reveals the actual surface beneath the cover, including any gradient or animated color. */
internal class ImmersiveArtworkRenderer {
    private val region = RectF()
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val imageMatrix = Matrix()

    fun configure(
        image: Bitmap?,
        width: Float,
        height: Float,
        horizontal: Boolean = false,
        trailingEdge: Boolean = false,
        lateFade: Boolean = false,
    ) {
        region.set(0f, 0f, width, height)
        if (image == null || region.isEmpty) {
            paint.shader = null
            return
        }

        val scale = maxOf(width / image.width, height / image.height)
        val cover = BitmapShader(image, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        imageMatrix.setScale(scale, scale)
        // Preserve the top of a cover in portrait and center it in the full-height landscape region.
        imageMatrix.postTranslate((width - image.width * scale) / 2,
            if (horizontal) (height - image.height * scale) / 2 else 0f)
        cover.setLocalMatrix(imageMatrix)

        val fade = when {
            horizontal -> mask(0f, width, true)
            // Keep most of the cover clear and dissolve only its lower part.
            lateFade -> mask(height * .45f, height, false)
            else -> mask(0f, height, false)
        }
        val coverOpacity = if (trailingEdge) {
            ComposeShader(fade, mask(width * .65f, width, true), PorterDuff.Mode.DST_IN)
        } else {
            fade
        }
        paint.shader = ComposeShader(cover, coverOpacity, PorterDuff.Mode.DST_IN)
    }

    fun draw(canvas: Canvas) {
        if (paint.shader == null) return
        canvas.drawRect(region, paint)
    }

    private fun mask(start: Float, end: Float, horizontal: Boolean): Shader = LinearGradient(
        if (horizontal) start else 0f, if (horizontal) 0f else start,
        if (horizontal) end else 0f, if (horizontal) 0f else end,
        coverColors, stops, Shader.TileMode.CLAMP,
    )

    private companion object {
        val stops = floatArrayOf(0f, .35f, .50f, .65f, .80f, .92f, 1f)
        val coverColors = floatArrayOf(1f, 1f, .92f, .72f, .35f, .06f, 0f)
            .map { Color.argb((it * 255).roundToInt(), 255, 255, 255) }.toIntArray()
    }
}

/** Samples the horizontal-mode artwork region to decide whether dark (#111111) text is needed. */
internal fun isArtworkRegionBright(
    image: Bitmap?,
    areaWidth: Float,
    areaHeight: Float,
    leftFraction: Float,
    topFraction: Float,
    rightFraction: Float,
    bottomFraction: Float,
): Boolean {
    if (image == null || areaWidth <= 0f || areaHeight <= 0f || image.width <= 0 || image.height <= 0) {
        return false
    }
    val scale = maxOf(areaWidth / image.width, areaHeight / image.height)
    val dx = (areaWidth - image.width * scale) / 2f
    val dy = (areaHeight - image.height * scale) / 2f
    val cols = 5
    val rows = 3
    var luminanceSum = 0.0
    var samples = 0
    for (r in 0 until rows) {
        val yf = topFraction + (bottomFraction - topFraction) * (r + 0.5f) / rows
        val by = ((areaHeight * yf - dy) / scale).toInt().coerceIn(0, image.height - 1)
        for (c in 0 until cols) {
            val xf = leftFraction + (rightFraction - leftFraction) * (c + 0.5f) / cols
            val bx = ((areaWidth * xf - dx) / scale).toInt().coerceIn(0, image.width - 1)
            luminanceSum += ColorUtils.calculateLuminance(image[bx, by])
            samples++
        }
    }
    return samples > 0 && (luminanceSum / samples) > 0.34
}
