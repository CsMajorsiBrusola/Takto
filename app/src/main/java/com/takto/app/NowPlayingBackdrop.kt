package com.takto.app

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.Matrix
import android.graphics.ComposeShader
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.os.Build
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.withSave
import com.takto.app.library.ImmersiveArtworkRenderer
import kotlin.math.roundToInt
import kotlin.random.Random
import androidx.core.graphics.get
import androidx.core.graphics.scale

/** Draws the cover behind the inset-safe controls, including under transparent system bars. */
internal class NowPlayingBackdrop(private val surface: Drawable, private val landscape: Boolean) : Drawable() {
    private val artwork = ImmersiveArtworkRenderer()
    private val headerShade = Paint()
    private val frost = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
    private val frostShade = Paint()
    private val grain = Paint().apply { shader = grainShader() }
    private val frostBounds = RectF()
    private var frosted: Bitmap? = null
    private var frostSource = Rect()
    private var softened: Bitmap? = null
    private val mirror = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
    private var image: Bitmap? = null
    private var portraitBottom = 0
    private var headerBottom = 0

    fun setArtwork(bitmap: Bitmap?) {
        if (bitmap === image) return
        image = bitmap
        frosted = bitmap?.let { frostedCopy(it, FROST_SIZE, BLUR_RADIUS) }
        // Less blurred than the glass, so the reflected shapes can still be made out.
        softened = bitmap?.let { frostedCopy(it, MIRROR_SIZE, MIRROR_RADIUS) }
        // Richer color keeps the glass from turning grey.
        frost.colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(1.6f) })
        frosted?.let { frostShade.color = Color.argb(shadeAlpha(it), 0, 0, 0) }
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
            ?.coerceAtMost(height) ?: (height * .55f)
        artwork.configure(image, artworkRight, bottom, horizontal = landscape, lateFade = !landscape)
        frostBounds.set(0f, 0f, width, height)
        frosted?.let { frostSource = centerCrop(it, width, height) }
        configureMirror(width, bottom)
        invalidateSelf()
    }

    override fun draw(canvas: Canvas) {
        surface.draw(canvas)
        if (image == null) return
        canvas.withSave {
            translate(bounds.left.toFloat(), bounds.top.toFloat())
            // Bottom to top: blurred cover, smoked-glass tint, sharp cover fading out, grain.
            frosted?.let {
                drawBitmap(it, frostSource, frostBounds, frost)
                drawRect(frostBounds, frostShade)
            }
            artwork.draw(this)
            if (mirror.shader != null) drawRect(frostBounds, mirror)
            drawRect(frostBounds, grain)
            if (headerShade.shader != null) {
                drawRect(0f, 0f, bounds.width().toFloat(), headerBottom.toFloat(), headerShade)
            }
        }
    }

    override fun setAlpha(alpha: Int) = Unit
    override fun setColorFilter(colorFilter: ColorFilter?) = Unit
    @Deprecated("Drawable opacity is deprecated")
    override fun getOpacity() = PixelFormat.OPAQUE

    /** Flips the cover about a line near its lower edge and lets the reflection melt downward. */
    private fun configureMirror(width: Float, artworkBottom: Float) {
        val cover = softened
        if (landscape || cover == null || width <= 0f || artworkBottom <= 0f) {
            mirror.shader = null
            return
        }
        val scale = maxOf(width / cover.width, artworkBottom / cover.height)
        // Mirror at the true lower edge: the cover's dark foot stays near it and the color lands lower.
        val seam = minOf(cover.height * scale, artworkBottom)
        val reflection = BitmapShader(cover, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        reflection.setLocalMatrix(Matrix().apply {
            setScale(scale, -scale)
            postTranslate((width - cover.width * scale) / 2, seam * 2)
        })
        val fade = LinearGradient(
            0f, seam - artworkBottom * .05f, 0f, seam + artworkBottom * 1.2f,
            intArrayOf(Color.TRANSPARENT, 0xd9ffffff.toInt(), 0x80ffffff.toInt(), Color.TRANSPARENT),
            floatArrayOf(0f, .3f, .6f, 1f), Shader.TileMode.CLAMP,
        )
        mirror.shader = ComposeShader(reflection, fade, PorterDuff.Mode.DST_IN)
    }

    private fun centerCrop(bitmap: Bitmap, width: Float, height: Float): Rect {
        if (width <= 0f || height <= 0f) return Rect(0, 0, bitmap.width, bitmap.height)
        val scale = maxOf(width / bitmap.width, height / bitmap.height)
        val cropWidth = (width / scale).roundToInt().coerceIn(1, bitmap.width)
        val cropHeight = (height / scale).roundToInt().coerceIn(1, bitmap.height)
        val left = (bitmap.width - cropWidth) / 2
        val top = (bitmap.height - cropHeight) / 2
        return Rect(left, top, left + cropWidth, top + cropHeight)
    }

    /** A tiny blurred copy; bilinear upscaling finishes the diffusion on every API level. */
    private fun frostedCopy(source: Bitmap, size: Int, radius: Int): Bitmap {
        var small = if (Build.VERSION.SDK_INT >= 26 && source.config == Bitmap.Config.HARDWARE) {
            source.copy(Bitmap.Config.ARGB_8888, false)
        } else source
        // Halve repeatedly so fine illustration detail averages out instead of aliasing.
        while (small.width >= size * 2 && small.height >= size * 2) {
            small = Bitmap.createScaledBitmap(small, small.width / 2, small.height / 2, true)
        }
        small = Bitmap.createScaledBitmap(small, size, size, true)
        var pixels = IntArray(size * size)
        small.getPixels(pixels, 0, size, 0, 0, size, size)
        // Three horizontal/vertical box passes approximate a Gaussian. Each pass transposes.
        repeat(6) { pixels = blurAndTranspose(pixels, size, radius) }
        return enlarge(Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888))
    }

    /** Doubles the size and re-blurs each time, so no pixel grid shows once it fills the screen. */
    private fun enlarge(source: Bitmap): Bitmap {
        var result = source
        while (result.width < SMOOTH_SIZE) {
            val size = result.width * 2
            val scaled = result.scale(size, size)
            var pixels = IntArray(size * size)
            scaled.getPixels(pixels, 0, size, 0, 0, size, size)
            repeat(2) { pixels = blurAndTranspose(pixels, size, 2) }
            result = Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
        }
        return result
    }

    private fun blurAndTranspose(input: IntArray, size: Int, radius: Int): IntArray {
        val output = IntArray(input.size)
        val count = radius * 2 + 1
        for (y in 0 until size) {
            for (x in 0 until size) {
                var red = 0
                var green = 0
                var blue = 0
                for (offset in -radius..radius) {
                    val color = input[y * size + (x + offset).coerceIn(0, size - 1)]
                    red += Color.red(color)
                    green += Color.green(color)
                    blue += Color.blue(color)
                }
                output[x * size + y] = Color.rgb(red / count, green / count, blue / count)
            }
        }
        return output
    }

    /** Brighter covers get a darker tint so the white controls stay readable. */
    private fun shadeAlpha(bitmap: Bitmap): Int {
        var total = 0.0
        for (y in 0 until bitmap.height) {
            for (x in 0 until bitmap.width) total += ColorUtils.calculateLuminance(bitmap[x, y])
        }
        val luminance = total / (bitmap.width * bitmap.height)
        return (100 + luminance * 130).roundToInt().coerceIn(100, 190)
    }

    private fun grainShader(): Shader {
        val random = Random(7)
        val pixels = IntArray(GRAIN_SIZE * GRAIN_SIZE) {
            val tone = if (random.nextBoolean()) 255 else 0
            Color.argb(random.nextInt(11), tone, tone, tone)
        }
        val tile = Bitmap.createBitmap(pixels, GRAIN_SIZE, GRAIN_SIZE, Bitmap.Config.ARGB_8888)
        return BitmapShader(tile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
    }

    private companion object {
        const val FROST_SIZE = 48
        const val BLUR_RADIUS = 5
        const val MIRROR_SIZE = 64
        const val MIRROR_RADIUS = 3
        const val SMOOTH_SIZE = 192
        const val GRAIN_SIZE = 128
    }
}
