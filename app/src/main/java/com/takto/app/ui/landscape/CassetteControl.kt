package com.takto.app.ui.landscape

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.view.View
import android.widget.Button

internal class CassetteControl @JvmOverloads constructor(
    context: Context,
    initialIcon: Icon? = null,
    private val label: Int = 0,
    private val angle: Float = 0f,
) : View(context) {
    enum class Icon { SHUFFLE, PREVIOUS, PLAY, PAUSE, NEXT, REPEAT, REPEAT_ONE }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    var icon = initialIcon
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    init {
        isClickable = true
        isFocusable = true
    }

    override fun getAccessibilityClassName(): CharSequence = Button::class.java.name

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val sticker = label != 0
        val save = canvas.save()
        canvas.scale(width / if (sticker) 62f else 76f, height / if (sticker) 43f else 46f)
        if (sticker) drawSticker(canvas) else drawTransport(canvas)
        canvas.restoreToCount(save)
    }

    private fun drawSticker(canvas: Canvas) {
        canvas.rotate(angle, 31f, 21.5f)
        if (isPressed) canvas.translate(0f, 1f)
        fill(if (isPressed) 0xFF30302C.toInt() else 0xFF1C1C1A.toInt())
        canvas.drawRoundRect(6f, 9f, 56f, 34f, 2f, 2f, paint)
        if (isFocused) drawFocus(canvas, 6f, 9f, 56f, 34f, 2f)
        fill(0xFFD8D5C8.toInt())
        paint.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        paint.textSize = 8f
        paint.textAlign = Paint.Align.CENTER
        val baseline = 21.5f - (paint.ascent() + paint.descent()) * .5f
        canvas.drawText(context.getString(label), 31f, baseline, paint)
    }

    private fun drawTransport(canvas: Canvas) {
        if (isPressed) canvas.translate(0f, 1f)
        val outline = if (isSelected) 0xFF665943.toInt() else 0xFF141414.toInt()
        fill(when {
            isPressed -> 0xFF343432.toInt()
            isSelected -> 0xFF1C1C1A.toInt()
            else -> 0xFF272727.toInt()
        })
        canvas.drawRoundRect(7f, 8f, 69f, 42f, 3f, 3f, paint)
        stroke(outline, 1f)
        canvas.drawRoundRect(7f, 8f, 69f, 42f, 3f, 3f, paint)
        if (!isSelected) {
            stroke(0xFF555555.toInt(), 1f)
            canvas.drawLine(10f, 9f, 66f, 9f, paint)
            stroke(0xFF191919.toInt(), 2f)
            canvas.drawLine(10f, 40.5f, 66f, 40.5f, paint)
        }
        if (isFocused) drawFocus(canvas, 7f, 8f, 69f, 42f, 3f)
        canvas.translate(28f, 15f)
        canvas.scale(20f / 24f, 20f / 24f)
        val color = when {
            !isEnabled -> 0x77D8D5C8
            isSelected -> 0xFFDDC9A0.toInt()
            else -> 0xFFD8D5C8.toInt()
        }
        fill(color)
        when (icon) {
            Icon.PLAY -> triangle(canvas, 8f, 19f, 4.5f, 19.5f)
            Icon.PAUSE -> {
                canvas.drawRect(6.5f, 5f, 10.5f, 19f, paint)
                canvas.drawRect(13.5f, 5f, 17.5f, 19f, paint)
            }
            Icon.PREVIOUS -> {
                canvas.drawRect(5f, 5f, 7f, 19f, paint)
                triangle(canvas, 19f, 8f)
            }
            Icon.NEXT -> {
                canvas.drawRect(17f, 5f, 19f, 19f, paint)
                triangle(canvas, 5f, 16f)
            }
            Icon.SHUFFLE -> drawShuffle(canvas, color)
            Icon.REPEAT, Icon.REPEAT_ONE -> drawRepeat(canvas, color)
            null -> Unit
        }
    }

    private fun triangle(canvas: Canvas, base: Float, tip: Float, top: Float = 5f, bottom: Float = 19f) {
        path.rewind()
        path.moveTo(base, top)
        path.lineTo(tip, 12f)
        path.lineTo(base, bottom)
        path.close()
        canvas.drawPath(path, paint)
    }

    private fun drawShuffle(canvas: Canvas, color: Int) {
        stroke(color, 1.7f)
        path.rewind()
        path.moveTo(3f, 6f)
        path.lineTo(6f, 6f)
        path.cubicTo(11f, 6f, 12f, 18f, 18f, 18f)
        path.lineTo(21f, 18f)
        path.moveTo(17f, 14f)
        path.lineTo(21f, 18f)
        path.lineTo(17f, 22f)
        path.moveTo(3f, 18f)
        path.lineTo(6f, 18f)
        path.cubicTo(8f, 18f, 9f, 16f, 10f, 14f)
        path.moveTo(14f, 10f)
        path.cubicTo(15f, 8f, 16f, 6f, 18f, 6f)
        path.lineTo(21f, 6f)
        path.moveTo(17f, 2f)
        path.lineTo(21f, 6f)
        path.lineTo(17f, 10f)
        canvas.drawPath(path, paint)
    }

    private fun drawRepeat(canvas: Canvas, color: Int) {
        stroke(color, 1.7f)
        path.rewind()
        path.moveTo(19f, 7f)
        path.lineTo(7f, 7f)
        path.quadTo(4f, 7f, 4f, 10f)
        path.lineTo(4f, 11f)
        path.moveTo(16f, 4f)
        path.lineTo(19f, 7f)
        path.lineTo(16f, 10f)
        path.moveTo(5f, 17f)
        path.lineTo(17f, 17f)
        path.quadTo(20f, 17f, 20f, 14f)
        path.lineTo(20f, 13f)
        path.moveTo(8f, 14f)
        path.lineTo(5f, 17f)
        path.lineTo(8f, 20f)
        canvas.drawPath(path, paint)
        if (icon == Icon.REPEAT_ONE) {
            stroke(color, 1.25f)
            canvas.drawLine(10.5f, 11f, 12.5f, 10f, paint)
            canvas.drawLine(12.5f, 10f, 12.5f, 14f, paint)
            canvas.drawLine(10.5f, 14f, 14.5f, 14f, paint)
        }
    }

    private fun drawFocus(canvas: Canvas, l: Float, t: Float, r: Float, b: Float, radius: Float) {
        stroke(0xFFDDC9A0.toInt(), 1f)
        canvas.drawRoundRect(l - 2f, t - 2f, r + 2f, b + 2f, radius, radius, paint)
    }

    private fun fill(color: Int) {
        paint.color = color
        paint.style = Paint.Style.FILL
    }

    private fun stroke(color: Int, width: Float) {
        paint.color = color
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = width
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND
    }
}
