package com.takto.app.library

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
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
    var onMetadataBrightChanged: (Boolean) -> Unit = {}
    var metadataBright = false
        private set(value) {
            if (field == value) return
            field = value
            onMetadataBrightChanged(value)
        }
    var surfaceColor = carbon
        private set(value) {
            if (field == value) return
            field = value
            onSurfaceColorChanged(value)
        }
    private val renderer = ImmersiveArtworkRenderer()
    private val surfaceGradient = Paint()
    private var bitmap: Bitmap? = null
    private var endColor = carbon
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
        metadataBright = false
        surfaceColor = carbon
        endColor = carbon
        surfaceGradient.shader = null
        renderer.configure(null, 0f, 0f)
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

    private fun areaWidth() = if (wide) (insetLeftPx + width.toFloat() + insetRightPx) * .58f
        else insetLeftPx + width.toFloat() + insetRightPx

    private fun areaHeight() = if (wide) insetTopPx + height.toFloat()
        else insetTopPx + heroBottom.toFloat().coerceIn(0f, height.toFloat())

    private fun load() {
        val current = binding ?: return
        if (width <= 0 || height <= 0 || (!wide && heroBottom <= 0)) return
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
            val style = current.appearance.style
            endColor = if (style == LibraryBackgroundStyle.GRADIENT) {
                darkSurface(current.appearance, palette?.secondary, .8f)
            } else carbon
            surfaceColor = darkSurface(current.appearance,
                if (style == LibraryBackgroundStyle.DOMINANT_COLOR) palette?.dominant else palette?.strong)
            updateGeometry()
        }
    }

    private fun darkSurface(appearance: LibraryAppearance, color: Int?, strength: Float = 1f): Int {
        if (appearance.style == LibraryBackgroundStyle.CARBON) return carbon
        val hue = color ?: return carbon
        val maximum = maxOf(1, Color.red(hue), Color.green(hue), Color.blue(hue))
        val cap = minOf(1f, 85f / maximum)
        val subdued = Color.rgb((Color.red(hue) * cap).toInt(), (Color.green(hue) * cap).toInt(),
            (Color.blue(hue) * cap).toInt())
        return ColorUtils.blendARGB(carbon, subdued, appearance.intensity.coerceIn(0, 60) / 100f * strength)
    }

    private fun updateGeometry() {
        val w = areaWidth()
        val h = areaHeight()
        renderer.configure(bitmap, w, h, horizontal = wide)
        metadataBright = wide && isArtworkRegionBright(
            bitmap, w, h,
            leftFraction = 0.08f, topFraction = 0.45f,
            rightFraction = 0.78f, bottomFraction = 0.75f,
        )
        val gradient = binding?.appearance?.style == LibraryBackgroundStyle.GRADIENT
        surfaceGradient.shader = if (gradient && height > 0) {
            LinearGradient(0f, 0f, 0f, (insetTopPx + height).toFloat(), surfaceColor, endColor,
                Shader.TileMode.CLAMP)
        } else null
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
        if (areaHeight() <= scrollOffsetPx && surfaceGradient.shader == null) return
        canvas.withSave {
            translate(-insetLeftPx.toFloat(), -insetTopPx.toFloat())
            if (surfaceGradient.shader != null) drawPaint(surfaceGradient)
            translate(0f, -scrollOffsetPx.toFloat())
            renderer.draw(this)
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
