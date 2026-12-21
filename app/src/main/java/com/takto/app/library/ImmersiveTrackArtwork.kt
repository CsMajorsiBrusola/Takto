package com.takto.app.library

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.os.Build
import android.util.AttributeSet
import android.view.View
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.withSave
import com.takto.app.R
import com.takto.app.playback.LocalArtwork
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Composites the scrolling header artwork over the track picker's solid surface. */
internal class ImmersiveTrackArtwork(context: Context, attrs: AttributeSet) : View(context, attrs) {
    private val carbon = context.getColor(R.color.takto_portrait_surface)
    var onSurfaceColorChanged: (Int) -> Unit = {}
    var surfaceColor = carbon
        private set(value) {
            if (field == value) return
            field = value
            onSurfaceColorChanged(value)
        }
    private val imagePaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val shade = Paint()
    private val destination = RectF()
    private var vertical: Shader? = null
    private var horizontal: Shader? = null
    private var bitmap: Bitmap? = null
    private var brightness = 0f
    private var binding: Binding? = null
    private var job: Job? = null
    private var requestedSize = 0
    var drawInParent = false
    var invalidateBackdrop: (() -> Unit)? = null
    var insetLeftPx = 0
        set(value) {
            if (field == value) return
            field = value
            updateGeometry()
            load()
        }
    var insetTopPx = 0
        set(value) {
            if (field == value) return
            field = value
            updateGeometry()
            load()
        }
    var insetRightPx = 0
        set(value) {
            if (field == value) return
            field = value
            updateGeometry()
            load()
        }
    var scrollOffsetPx = 0
        set(value) {
            if (field == value) return
            field = value
            redraw()
        }

    var wide = false
        set(value) {
            if (field == value) return
            field = value
            updateGeometry()
            load()
        }

    var progress = 1f
        set(value) {
            field = value.coerceIn(0f, 1f)
            redraw()
        }

    var heroBottom = 0
        set(value) {
            if (field == value) return
            field = value
            updateGeometry()
            load()
        }

    var heroRight = 0
        set(value) {
            if (field == value) return
            field = value
            updateGeometry()
            load()
        }

    fun bind(
        album: Album,
        artwork: LocalArtwork,
        scope: CoroutineScope,
        paletteCache: ArtworkPaletteCache,
        appearance: LibraryAppearance,
    ) {
        if (binding?.album == album && binding?.appearance == appearance) return
        clear()
        binding = Binding(album, artwork, scope, paletteCache, appearance)
        load()
    }

    fun clear() {
        job?.cancel()
        job = null
        binding = null
        requestedSize = 0
        bitmap = null
        brightness = 0f
        surfaceColor = carbon
        scrollOffsetPx = 0
        redraw()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        updateGeometry()
        load()
    }

    override fun onDetachedFromWindow() {
        clear()
        super.onDetachedFromWindow()
    }

    private fun areaWidth() = insetLeftPx + if (wide) heroRight.coerceIn(0, width).toFloat()
        else width.toFloat() + insetRightPx

    private fun areaHeight() = insetTopPx + heroBottom.toFloat().coerceIn(0f, height.toFloat())

    private fun load() {
        val current = binding ?: return
        if (width <= 0 || height <= 0 || heroBottom <= 0 || (wide && heroRight <= 0)) return
        val size = current.loader.bucket(maxOf(areaWidth(), areaHeight()).toInt().coerceAtMost(1152))
        if (requestedSize == size) return
        requestedSize = size
        job?.cancel()
        job = current.scope.launch {
            val album = current.album
            val playlist = album.playlist
            val cover = if (playlist != null) {
                val key = when (playlist.record.artworkKind) {
                    "custom" -> playlist.file?.let { "playlist:${it.name}" }
                    "album" -> playlist.record.artworkRef
                    else -> null
                } ?: album.key
                playlist.lookup(current.loader, size).bitmap?.let { it to key }
            } else {
                album.tracks.firstNotNullOfOrNull { track ->
                    current.loader.lookup(track.uri, size).bitmap?.let { it to track.uri.toString() }
                }
            }
            val palette = cover?.let { (image, key) ->
                current.paletteCache.palette(image, key)
            }
            if (binding !== current || requestedSize != size) return@launch
            bitmap = cover?.first
            brightness = cover?.first?.let(::sampleBrightness) ?: 0f
            surfaceColor = darkSurface(current.appearance, palette)
            updateGeometry()
        }
    }

    private fun darkSurface(appearance: LibraryAppearance, palette: ArtworkPalette?): Int {
        val hue = when (appearance.style) {
            LibraryBackgroundStyle.CARBON -> palette?.muted
            LibraryBackgroundStyle.DOMINANT_COLOR -> palette?.dominant
            LibraryBackgroundStyle.GRADIENT, LibraryBackgroundStyle.AMBIENT_GLOW -> palette?.muted
        } ?: return carbon
        val maximum = maxOf(1, Color.red(hue), Color.green(hue), Color.blue(hue))
        val cap = minOf(1f, 85f / maximum)
        val subdued = Color.rgb((Color.red(hue) * cap).toInt(), (Color.green(hue) * cap).toInt(),
            (Color.blue(hue) * cap).toInt())
        return ColorUtils.blendARGB(carbon, subdued, appearance.intensity.coerceIn(0, 60) / 100f)
    }

    private fun sampleBrightness(image: Bitmap): Float {
        if (Build.VERSION.SDK_INT >= 26 && image.config == Bitmap.Config.HARDWARE) return .6f
        var total = 0.0
        for (row in 1..5) for (column in 1..5) {
            total += ColorUtils.calculateLuminance(image.getPixel(
                (image.width - 1) * column / 6, (image.height - 1) * row / 6,
            ))
        }
        return (total / 25).toFloat()
    }

    private fun updateGeometry() {
        val w = areaWidth()
        val h = areaHeight()
        val image = bitmap
        if (image != null && w > 0 && h > 0) {
            val landscape = wide && resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
            val left = if (landscape) insetLeftPx.toFloat() else 0f
            val top = if (landscape) insetTopPx.toFloat() else 0f
            val widthScale = (w - left) / image.width
            val heightScale = (h - top) / image.height
            val scale = if (wide) minOf(widthScale, heightScale) else maxOf(widthScale, heightScale)
            val imageWidth = image.width * scale
            val imageHeight = image.height * scale
            val x = left + (w - left - imageWidth) / 2
            val y = top + (h - top - imageHeight) / 2
            destination.set(x, y, x + imageWidth, y + imageHeight)
            val shadeAlpha = (24 + brightness * 115).toInt()
            // Keep the last part of the image exactly the same color as the track surface.
            val transparentSurface = ColorUtils.setAlphaComponent(surfaceColor, 0)
            vertical = if (wide) LinearGradient(0f, destination.top, 0f, destination.bottom, intArrayOf(
                surfaceColor, transparentSurface, transparentSurface, surfaceColor,
            ), floatArrayOf(0f, .05f, .90f, 1f), Shader.TileMode.CLAMP)
            else LinearGradient(0f, 0f, 0f, h, intArrayOf(
                ColorUtils.setAlphaComponent(surfaceColor, shadeAlpha + 32),
                ColorUtils.setAlphaComponent(surfaceColor, shadeAlpha),
                ColorUtils.setAlphaComponent(surfaceColor, shadeAlpha),
                surfaceColor,
            ), floatArrayOf(0f, .22f, .53f, .94f), Shader.TileMode.CLAMP)
            horizontal = if (wide) LinearGradient(destination.left, 0f, destination.right, 0f,
                intArrayOf(surfaceColor, transparentSurface, transparentSurface, surfaceColor),
                floatArrayOf(0f, .05f, .95f, 1f), Shader.TileMode.CLAMP) else null
        }
        redraw()
    }

    private fun redraw() {
        invalidate()
        invalidateBackdrop?.invoke()
    }

    override fun onDraw(canvas: Canvas) {
        if (!drawInParent) drawBackground(canvas)
    }

    fun drawBackground(canvas: Canvas) {
        canvas.drawColor(surfaceColor)
        val image = bitmap ?: return
        val w = areaWidth()
        val h = areaHeight()
        if (w <= 0 || h <= scrollOffsetPx) return
        canvas.withSave {
            translate(-insetLeftPx.toFloat(), -insetTopPx.toFloat())
            translate(0f, -scrollOffsetPx.toFloat())
            withSave {
                clipRect(0f, 0f, w, h)
                val scale = .91f + .09f * progress
                scale(scale, scale, w / 2, h / 2)
                imagePaint.alpha = (progress * 255).toInt()
                drawBitmap(image, null, destination, imagePaint)
            }
            shade.shader = vertical
            drawRect(0f, 0f, w, h, shade)
            horizontal?.let {
                shade.shader = it
                drawRect(0f, 0f, w, h, shade)
            }
        }
    }

    private data class Binding(
        val album: Album,
        val loader: LocalArtwork,
        val scope: CoroutineScope,
        val paletteCache: ArtworkPaletteCache,
        val appearance: LibraryAppearance,
    )
}
