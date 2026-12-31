package com.takto.app.library

import android.graphics.Bitmap
import android.graphics.Color
import android.os.Build
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

internal data class ArtworkPalette(val dominant: Int, val strong: Int, val muted: Int, val secondary: Int = muted)

/** Stores colors only. The artwork loader remains the sole owner of decoded covers. */
internal class ArtworkPaletteCache {
    data class Entry(val palette: ArtworkPalette?)

    private val cache = LruCache<String, Entry>(128)
    private val extraction = Mutex()

    fun cached(key: String): Entry? = cache.get(key)

    suspend fun palette(bitmap: Bitmap, key: String): ArtworkPalette? {
        currentCoroutineContext().ensureActive()
        cache.get(key)?.let { return it.palette }
        return withContext(Dispatchers.Default) {
            extraction.withLock {
                cache.get(key)?.let { return@withLock it.palette }
                ensureActive()
                val palette = extract(bitmap)
                ensureActive()
                cache.put(key, Entry(palette))
                palette
            }
        }
    }

    private fun extract(bitmap: Bitmap): ArtworkPalette? {
        val scale = minOf(1f, 48f / maxOf(bitmap.width, bitmap.height))
        val width = (bitmap.width * scale).roundToInt().coerceAtLeast(1)
        val height = (bitmap.height * scale).roundToInt().coerceAtLeast(1)
        val sample = Bitmap.createScaledBitmap(bitmap, width, height, true)
        val readable = if (Build.VERSION.SDK_INT >= 26 && sample.config == Bitmap.Config.HARDWARE) {
            sample.copy(Bitmap.Config.ARGB_8888, false)
        } else sample
        val pixels = IntArray(width * height)
        try {
            if (readable == null) return null
            readable.getPixels(pixels, 0, width, 0, 0, width, height)
        } finally {
            if (readable !== sample) readable?.recycle()
            if (sample !== bitmap) sample.recycle()
        }

        val bins = HashMap<Int, Swatch>()
        for (pixel in pixels) {
            if (Color.alpha(pixel) < 192) continue
            val red = Color.red(pixel)
            val green = Color.green(pixel)
            val blue = Color.blue(pixel)
            val key = ((red shr 4) shl 8) or ((green shr 4) shl 4) or (blue shr 4)
            bins.getOrPut(key, ::Swatch).add(red, green, blue)
        }

        val minimum = maxOf(1, pixels.size / 100)
        val candidates = bins.values.filter { it.count >= minimum && it.maximum >= 32 }
        val dominant = candidates.maxByOrNull { it.count } ?: return null
        val strong = candidates.maxBy { it.count * (24 + it.chroma) }
        val muted = candidates.filter { it.chroma in 16..80 }.maxByOrNull { it.count }
        // Gradient end: the most common clearly different, non-dark color; otherwise stay with strong.
        val secondary = candidates.filter { it.maximum >= 64 && distance(it.color, strong.color) >= 64 }
            .maxByOrNull { it.count } ?: strong
        return ArtworkPalette(dominant.color, strong.color, muted?.color ?: strong.mutedColor, secondary.color)
    }

    private fun distance(first: Int, second: Int) = maxOf(
        kotlin.math.abs(Color.red(first) - Color.red(second)),
        kotlin.math.abs(Color.green(first) - Color.green(second)),
        kotlin.math.abs(Color.blue(first) - Color.blue(second)),
    )

    private class Swatch {
        var count = 0
            private set
        private var red = 0
        private var green = 0
        private var blue = 0

        val maximum get() = maxOf(red, green, blue) / count
        val chroma get() = (maxOf(red, green, blue) - minOf(red, green, blue)) / count
        val color get() = Color.rgb(red / count, green / count, blue / count)
        val mutedColor get(): Int {
            val neutral = (red + green + blue) / 3
            return Color.rgb((red + neutral) / (2 * count), (green + neutral) / (2 * count),
                (blue + neutral) / (2 * count))
        }

        fun add(r: Int, g: Int, b: Int) {
            count++
            red += r
            green += g
            blue += b
        }
    }
}
