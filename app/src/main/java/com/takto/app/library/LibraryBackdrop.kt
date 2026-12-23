package com.takto.app.library

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.drawable.Drawable
import androidx.core.graphics.ColorUtils
import com.takto.app.AppThemeSettings
import com.takto.app.nonessentialAnimationsEnabled
import kotlin.math.roundToInt

/** Draws the library surface without a bitmap effect or a per-frame shader allocation. */
internal class LibraryBackdrop(private val context: Context) : Drawable() {
    private data class Surface(val style: LibraryBackgroundStyle, val first: Int, val second: Int)

    private var carbonColor = AppThemeSettings.surfaceColor(context)
    private var carbon = Surface(LibraryBackgroundStyle.CARBON, carbonColor, carbonColor)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var source = carbon
    private var target = carbon
    private var sourceShader: Shader? = null
    private var targetShader: Shader? = null
    private var progress = 1f
    private var animator: ValueAnimator? = null
    private var centerX: Float? = null
    private var centerY: Float? = null

    val topTint: Int
        get() = when (target.style) {
            LibraryBackgroundStyle.GRADIENT -> ColorUtils.blendARGB(target.first, target.second, .35f)
            LibraryBackgroundStyle.AMBIENT_GLOW -> carbonColor
            else -> target.first
        }

    fun show(
        appearance: LibraryAppearance,
        palette: ArtworkPalette?,
        animate: Boolean = true,
        transitionDurationMs: Long = 175L,
    ) {
        refreshThemeSurface()
        val next = surface(appearance, palette)
        if (next == target) {
            if (!animate) finishTransition()
            return
        }
        source = when {
            source.style == target.style || source == carbon || target == carbon -> Surface(
                if (target == carbon) source.style else target.style,
                ColorUtils.blendARGB(source.first, target.first, progress),
                ColorUtils.blendARGB(source.second, target.second, progress))
            progress >= .5f -> target
            else -> source
        }
        target = next
        animator?.cancel()
        if (!animate || !motionEnabled() || bounds.isEmpty || source == target) {
            finishTransition()
            return
        }
        progress = 0f
        updateShaders()
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = transitionDurationMs
            addUpdateListener {
                progress = it.animatedValue as Float
                invalidateSelf()
            }
            start()
        }
    }

    fun anchor(x: Float, y: Float) {
        if (centerX == x && centerY == y) return
        centerX = x
        centerY = y
        if (target.style == LibraryBackgroundStyle.AMBIENT_GLOW ||
            source.style == LibraryBackgroundStyle.AMBIENT_GLOW) updateShaders()
    }

    fun finishTransition() {
        animator?.cancel()
        animator = null
        if (progress == 1f && source == target) return
        source = target
        progress = 1f
        updateShaders()
    }

    override fun onBoundsChange(bounds: Rect) = updateShaders()

    private fun updateShaders() {
        targetShader = shader(target)
        sourceShader = if (source == target || progress == 1f) targetShader else shader(source)
        invalidateSelf()
    }

    private fun shader(surface: Surface): Shader? {
        if (bounds.isEmpty) return null
        val x = bounds.exactCenterX()
        val y = bounds.exactCenterY()
        return when (surface.style) {
            LibraryBackgroundStyle.GRADIENT -> LinearGradient(bounds.left.toFloat(), bounds.top.toFloat(),
                bounds.right.toFloat(), bounds.bottom.toFloat(),
                intArrayOf(surface.first, surface.second, carbonColor), floatArrayOf(0f, .48f, .86f),
                Shader.TileMode.CLAMP)
            LibraryBackgroundStyle.AMBIENT_GLOW -> RadialGradient(centerX ?: x, centerY ?: y,
                minOf(bounds.width(), bounds.height()) * .58f,
                intArrayOf(surface.first, surface.second, carbonColor), floatArrayOf(0f, .48f, 1f),
                Shader.TileMode.CLAMP)
            else -> null
        }
    }

    override fun draw(canvas: Canvas) {
        if (progress < 1f) drawSurface(canvas, source, sourceShader, 255)
        drawSurface(canvas, target, targetShader, (255 * progress).roundToInt())
    }

    private fun drawSurface(canvas: Canvas, surface: Surface, shader: Shader?, alpha: Int) {
        paint.color = if (shader == null) surface.first else Color.WHITE
        paint.shader = shader
        paint.alpha = alpha
        canvas.drawRect(bounds, paint)
    }

    private fun motionEnabled() = context.nonessentialAnimationsEnabled()

    override fun setAlpha(alpha: Int) = Unit
    override fun setColorFilter(colorFilter: ColorFilter?) = Unit
    @Deprecated("Deprecated in Drawable")
    override fun getOpacity() = PixelFormat.OPAQUE

    private fun surface(appearance: LibraryAppearance, palette: ArtworkPalette?): Surface {
        if (appearance.style == LibraryBackgroundStyle.CARBON || palette == null) return carbon
        val intensity = LibraryAppearance.normalizeIntensity(appearance.intensity) / 100f
        return when (appearance.style) {
            LibraryBackgroundStyle.CARBON -> carbon
            LibraryBackgroundStyle.DOMINANT_COLOR -> Surface(appearance.style,
                tint(palette.dominant, intensity), carbonColor)
            LibraryBackgroundStyle.GRADIENT -> Surface(appearance.style,
                tint(palette.strong, intensity), tint(palette.muted, intensity * .72f))
            LibraryBackgroundStyle.AMBIENT_GLOW -> Surface(appearance.style,
                tint(palette.strong, intensity), tint(palette.muted, intensity * .46f))
        }
    }

    private fun refreshThemeSurface() {
        val next = AppThemeSettings.surfaceColor(context)
        if (next == carbonColor) return
        carbonColor = next
        carbon = Surface(LibraryBackgroundStyle.CARBON, next, next)
    }

    private fun tint(color: Int, intensity: Float): Int {
        val red = Color.red(color)
        val green = Color.green(color)
        val blue = Color.blue(color)
        // Cap the artwork contribution so even white art leaves sufficient contrast for metadata.
        val scale = minOf(1f, 110f / maxOf(1, red, green, blue))
        val subdued = Color.rgb((red * scale).roundToInt(), (green * scale).roundToInt(),
            (blue * scale).roundToInt())
        return ColorUtils.blendARGB(carbonColor, subdued, intensity)
    }
}
