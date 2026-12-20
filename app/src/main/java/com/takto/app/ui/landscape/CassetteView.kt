package com.takto.app.ui.landscape

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.provider.Settings
import android.text.TextUtils
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Choreographer
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.takto.app.R
import com.takto.app.ui.MetadataTextView
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

class CassetteView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : ViewGroup(context, attrs) {
    private data class Slot(val view: View, val box: RectF, val textSize: Float = 0f)

    private val slots = mutableListOf<Slot>()
    internal val title = label(MetadataTextView(context), 34f, 38f, 460f, 39f, 32f, Typeface.SERIF)
    internal val artist = label(MetadataTextView(context), 35f, 80f, 454f, 18f, 11f).apply { letterSpacing = .09f }
    private val side = label(TextView(context), 496f, 34f, 37f, 36f, 30f).apply {
        setText(R.string.takto_cassette_side)
        gravity = Gravity.END or Gravity.CENTER_VERTICAL
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val fidelity = label(TextView(context), 35f, 250f, 140f, 14f, 8.5f).apply {
        setText(R.string.takto_cassette_fidelity)
        letterSpacing = .08f
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    internal val format = label(TextView(context), 306f, 250f, 227f, 14f, 8.5f).apply {
        gravity = Gravity.END or Gravity.CENTER_VERTICAL
    }
    private val reelLayer = ReelView(context).apply { slot(this, 44f, 129f, 479f, 119f) }
    internal val seek = CassetteSeekView(context).apply { slot(this, 204f, 157f, 160f, 62f) }
    internal val shuffle = button(CassetteControl.Icon.SHUFFLE, 101f)
    internal val previous = button(CassetteControl.Icon.PREVIOUS, 177f)
    internal val play = button(CassetteControl.Icon.PLAY, 253f)
    internal val next = button(CassetteControl.Icon.NEXT, 329f)
    internal val repeat = button(CassetteControl.Icon.REPEAT, 405f)
    internal val sound = sticker(R.string.takto_cassette_sound, 6f, 3f)
    internal val lyrics = sticker(R.string.takto_cassette_lyrics, 500f, -3f)

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bottom = Path().apply {
        moveTo(99f, 276f)
        lineTo(469f, 276f)
        lineTo(499f, 334f)
        lineTo(69f, 334f)
        close()
    }
    private var scale = 0f
    private var left = 0f
    private var top = 0f
    private var leftRadius = 48f
    private var rightRadius = 27f
    private var leftAngle = 0f
    private var rightAngle = 0f
    private var color = DEFAULT_LABEL_COLOR
    private var lightInk = false
    private var moving = false
    private var lastFrame = 0L
    private var framePending = false
    private val frame = Choreographer.FrameCallback(::advance)

    init {
        setWillNotDraw(false)
    }

    internal fun setTint(tint: Int, customFinish: Boolean = false) {
        val useLightInk = customFinish && androidx.core.graphics.ColorUtils.calculateLuminance(tint) < .23
        if (color == tint && lightInk == useLightInk) return
        color = tint
        lightInk = useLightInk
        val ink = if (lightInk) {
            context.getColor(R.color.player_ivory)
        } else {
            0xFF182023.toInt()
        }
        title.setTextColor(ink)
        artist.setTextColor(ink)
        side.setTextColor(ink)
        fidelity.setTextColor(ink)
        format.setTextColor(ink)
        invalidate()
    }

    internal fun showProgress(progress: Float) {
        val fraction = progress.coerceIn(0f, 1f)
        val left = sqrt(MIN_RADIUS_SQUARED + (1f - fraction) * RADIUS_DIFFERENCE)
        val right = sqrt(MIN_RADIUS_SQUARED + fraction * RADIUS_DIFFERENCE)
        if (left != leftRadius || right != rightRadius) {
            leftRadius = left
            rightRadius = right
            reelLayer.invalidate()
        }
        seek.showProgress(fraction)
    }

    internal fun setMoving(value: Boolean) {
        moving = value
        updateFrame()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        updateFrame()
    }

    override fun onDetachedFromWindow() {
        seek.cancelGesture()
        stopFrame()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (!isVisible) seek.cancelGesture()
        updateFrame()
    }

    private fun canMoveReels() = moving && isAttachedToWindow && isShown &&
        windowVisibility == VISIBLE && motionAllowed()

    private fun motionAllowed(): Boolean = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        ValueAnimator.areAnimatorsEnabled()
    } else {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) != 0f
    }

    private fun updateFrame() {
        if (!canMoveReels()) {
            stopFrame()
        } else if (!framePending) {
            framePending = true
            Choreographer.getInstance().postFrameCallback(frame)
        }
    }

    private fun stopFrame() {
        if (framePending) Choreographer.getInstance().removeFrameCallback(frame)
        framePending = false
        lastFrame = 0L
    }

    private fun advance(time: Long) {
        framePending = false
        if (!canMoveReels()) {
            lastFrame = 0L
            return
        }
        if (lastFrame != 0L) {
            val delta = ((time - lastFrame) / 1_000_000_000f).coerceIn(0f, .1f)
            val degrees = 125f * delta * 180f / Math.PI.toFloat()
            leftAngle = (leftAngle + degrees / leftRadius) % 360f
            rightAngle = (rightAngle + degrees / rightRadius) % 360f
            reelLayer.invalidate()
        }
        lastFrame = time
        updateFrame()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = resolveSize(568, widthMeasureSpec)
        val height = resolveSize(342, heightMeasureSpec)
        val availableWidth = (width - paddingLeft - paddingRight).coerceAtLeast(0)
        val availableHeight = (height - paddingTop - paddingBottom).coerceAtLeast(0)
        val newScale = min(availableWidth / 568f, availableHeight / 342f)
        left = paddingLeft + (availableWidth - 568f * newScale) * .5f
        top = paddingTop + (availableHeight - 342f * newScale) * .5f
        scale = newScale
        val fontScale = resources.configuration.fontScale.coerceAtLeast(1f)
        for (slot in slots) {
            val view = slot.view
            if (view is TextView) {
                val size = min(slot.textSize * fontScale, slot.box.height() * .83f) * scale
                if (view.textSize != size) view.setTextSize(TypedValue.COMPLEX_UNIT_PX, size)
            }
            view.measure(exact(slot.box.width()), exact(slot.box.height()))
        }
        setMeasuredDimension(width, height)
    }

    private fun exact(size: Float) = MeasureSpec.makeMeasureSpec((size * scale).roundToInt(), MeasureSpec.EXACTLY)

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        for ((view, box) in slots) {
            val x = (left + box.left * scale).roundToInt()
            val y = (top + box.top * scale).roundToInt()
            view.layout(x, y, x + view.measuredWidth, y + view.measuredHeight)
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val saved = canvas.save()
        canvas.translate(left, top)
        canvas.scale(scale, scale)
        fill(0xFF303030.toInt())
        canvas.drawRoundRect(1f, 1f, 567f, 341f, 17f, 17f, paint)
        stroke(0xFF737373.toInt(), 2f)
        canvas.drawRoundRect(1f, 1f, 567f, 341f, 17f, 17f, paint)
        fill(color)
        canvas.drawRoundRect(14f, 15f, 554f, 265f, 5f, 5f, paint)
        fill(0xFF414141.toInt())
        canvas.drawPath(bottom, paint)
        stroke(0xFF666666.toInt(), 1f)
        canvas.drawPath(bottom, paint)
        canvas.restoreToCount(saved)
    }

    private inner class ReelView(context: Context) : View(context) {
        private val clip = Path().apply {
            addRoundRect(0f, 0f, 479f, 119f, 11f, 11f, Path.Direction.CW)
        }

        init {
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }

        override fun onDraw(canvas: Canvas) {
            val saved = canvas.save()
            canvas.scale(width / 479f, height / 119f)
            fill(0xFF141414.toInt())
            canvas.drawPath(clip, paint)
            canvas.clipPath(clip)
            drawReel(canvas, 86f, leftRadius, leftAngle)
            drawReel(canvas, 393f, rightRadius, rightAngle)
            canvas.restoreToCount(saved)
        }
    }

    private fun drawReel(canvas: Canvas, center: Float, radius: Float, angle: Float) {
        val saved = canvas.save()
        canvas.translate(center, 60f)
        canvas.rotate(angle)
        fill(0xFF75634B.toInt())
        canvas.drawCircle(0f, 0f, radius, paint)
        fill(0xFFD8D5C8.toInt())
        canvas.drawCircle(0f, 0f, 22f, paint)
        fill(0xFF171717.toInt())
        canvas.drawCircle(0f, 0f, 12f, paint)
        fill(0xFFD8D5C8.toInt())
        repeat(6) {
            canvas.drawRect(-2f, -13f, 2f, -8f, paint)
            canvas.rotate(60f)
        }
        canvas.restoreToCount(saved)
    }

    private fun fill(color: Int) {
        paint.color = color
        paint.style = Paint.Style.FILL
    }

    private fun stroke(color: Int, width: Float) {
        paint.color = color
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = width
    }

    private fun <T : TextView> label(view: T, x: Float, y: Float, w: Float, h: Float, size: Float, face: Typeface = Typeface.DEFAULT): T =
        view.apply {
            setSingleLine()
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
            // Text direction follows the metadata. The cassette's printed slots use fixed coordinates.
            layoutDirection = LAYOUT_DIRECTION_LTR
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            textDirection = TEXT_DIRECTION_FIRST_STRONG
            typeface = face
            setTextColor(0xFF182023.toInt())
            slot(this, x, y, w, h, size)
        }

    private fun button(icon: CassetteControl.Icon, x: Float) = CassetteControl(context, icon).apply {
        slot(this, x - 7f, 296f, 76f, 46f)
    }

    private fun sticker(text: Int, x: Float, angle: Float) = CassetteControl(context, null, text, angle).apply {
        slot(this, x, 281f, 62f, 43f)
    }

    private fun slot(view: View, x: Float, y: Float, w: Float, h: Float, textSize: Float = 0f) {
        slots += Slot(view, RectF(x, y, x + w, y + h), textSize)
        addView(view, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
    }

    private companion object {
        const val MIN_RADIUS_SQUARED = 27f * 27f
        const val RADIUS_DIFFERENCE = 48f * 48f - MIN_RADIUS_SQUARED
    }
}

internal val DEFAULT_LABEL_COLOR = 0xFFA7BDC3.toInt()
