package com.takto.app.library

import android.content.Context
import android.graphics.Canvas
import android.graphics.Rect
import android.util.AttributeSet
import android.view.View
import android.widget.LinearLayout
import androidx.core.graphics.withSave
import com.takto.app.R

/** Paint the track picker through the insets while its controls stay inside them. */
internal class LibrarySurfaceLayout(context: Context, attrs: AttributeSet) : LinearLayout(context, attrs) {
    private val detail by lazy { findViewById<View>(R.id.detail) }
    private val artwork by lazy {
        findViewById<ImmersiveTrackArtwork>(R.id.track_artwork).apply {
            drawInParent = true
            invalidateBackdrop = { this@LibrarySurfaceLayout.invalidate() }
        }
    }
    private val bounds = Rect()

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        if (detail.visibility == VISIBLE) {
            locateArtwork()
            artwork.insetLeftPx = bounds.left.coerceAtLeast(0)
            artwork.insetTopPx = bounds.top.coerceAtLeast(0)
            artwork.insetRightPx = (width - bounds.right).coerceAtLeast(0)
        }
    }

    override fun dispatchDraw(canvas: Canvas) {
        if (detail.visibility == VISIBLE && detail.alpha > 0f) {
            locateArtwork()
            val layer = if (detail.alpha < 1f) canvas.saveLayerAlpha(
                0f, 0f, width.toFloat(), height.toFloat(), (detail.alpha * 255).toInt()
            ) else -1
            canvas.withSave {
                translate(bounds.left.toFloat(), bounds.top.toFloat())
                artwork.drawBackground(this)
            }
            if (layer != -1) canvas.restoreToCount(layer)
        }
        super.dispatchDraw(canvas)
    }

    private fun locateArtwork() {
        bounds.set(0, 0, artwork.width, artwork.height)
        offsetDescendantRectToMyCoords(artwork, bounds)
    }
}
