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
import kotlin.math.roundToInt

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

        val fade = if (horizontal) mask(0f, width, true) else mask(0f, height, false)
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
