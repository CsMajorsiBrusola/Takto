package com.takto.app.ui

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Shader
import android.view.ViewGroup
import androidx.core.graphics.withSave
import kotlin.math.roundToInt

internal class BottomScrollFade(private val host: ViewGroup) {
    private val maxLength = (64 * host.resources.displayMetrics.density).roundToInt()
    private var clearance = 0
    private val mask = Paint().apply {
        shader = LinearGradient(0f, 0f, 0f, 1f, Color.TRANSPARENT, Color.BLACK, Shader.TileMode.CLAMP)
        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
    }

    fun setClearance(pixels: Int) {
        if (clearance == pixels) return
        clearance = pixels
        host.invalidate()
    }

    inline fun draw(canvas: Canvas, drawContent: () -> Unit) {
        val length = minOf(clearance, maxLength, host.height)
        val bottom = host.scrollY + host.height
        val top = bottom - length
        val lastChild = host.getChildAt(host.childCount - 1)
        if (length <= 0 || lastChild == null || lastChild.bottom <= top) {
            drawContent()
            return
        }
        val left = host.scrollX.toFloat()
        val right = left + host.width
        // Only the footer strip needs a layer. The rest draws directly to the parent canvas.
        canvas.withSave {
            if (clipRect(left, host.scrollY.toFloat(), right, top.toFloat())) drawContent()
        }
        canvas.withSave {
            if (!clipRect(left, top.toFloat(), right, bottom.toFloat())) return@withSave
            val layer = saveLayer(left, top.toFloat(), right, bottom.toFloat(), null)
            drawContent()
            translate(left, top.toFloat())
            scale(1f, length.toFloat())
            drawRect(0f, 0f, host.width.toFloat(), 1f, mask)
            restoreToCount(layer)
        }
    }
}
