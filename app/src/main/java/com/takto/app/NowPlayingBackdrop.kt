package com.takto.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.drawable.Drawable
import androidx.core.graphics.withSave
import com.takto.app.library.ImmersiveArtworkRenderer

/** Draws the cover behind the inset-safe controls, including under transparent system bars. */
internal class NowPlayingBackdrop(private val surface: Drawable, private val landscape: Boolean) : Drawable() {
    private val artwork = ImmersiveArtworkRenderer()
    private val headerShade = Paint()
    private var image: Bitmap? = null
    private var portraitBottom = 0
    private var headerBottom = 0

    fun setArtwork(bitmap: Bitmap?) {
        if (bitmap === image) return
        image = bitmap
        updateGeometry()
    }

    fun setPortraitArtworkBottom(bottom: Int) {
        if (portraitBottom == bottom || landscape) return
        portraitBottom = bottom
        updateGeometry()
    }

    fun setHeaderBottom(bottom: Int) {
        if (headerBottom == bottom) return
        headerBottom = bottom
        headerShade.shader = if (bottom > 0) LinearGradient(
            0f, 0f, 0f, bottom.toFloat(),
            intArrayOf(0x64000000, 0x58000000, Color.TRANSPARENT),
            floatArrayOf(0f, .44f, 1f), Shader.TileMode.CLAMP,
        ) else null
        invalidateSelf()
    }

    override fun onBoundsChange(bounds: Rect) {
        surface.bounds = bounds
        updateGeometry()
    }

    private fun updateGeometry() {
        val width = bounds.width().toFloat()
        val height = bounds.height().toFloat()
        val artworkRight = if (landscape) width * .58f else width
        val bottom = if (landscape) height else portraitBottom.toFloat().takeIf { it > 0 }
            ?.coerceAtMost(height) ?: height * .55f
        artwork.configure(image, artworkRight, bottom, horizontal = landscape)
        invalidateSelf()
    }

    override fun draw(canvas: Canvas) {
        surface.draw(canvas)
        if (image == null) return
        canvas.withSave {
            translate(bounds.left.toFloat(), bounds.top.toFloat())
            artwork.draw(this)
            if (headerShade.shader != null) {
                drawRect(0f, 0f, bounds.width().toFloat(), headerBottom.toFloat(), headerShade)
            }
        }
    }

    override fun setAlpha(alpha: Int) = Unit
    override fun setColorFilter(colorFilter: ColorFilter?) = Unit
    @Deprecated("Drawable opacity is deprecated")
    override fun getOpacity() = PixelFormat.OPAQUE
}
