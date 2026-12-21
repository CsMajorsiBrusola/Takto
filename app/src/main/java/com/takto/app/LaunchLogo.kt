package com.takto.app

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.os.Build
import android.view.View
import android.view.animation.LinearInterpolator
import androidx.core.graphics.PathParser
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin

/** Original 280 x 90 Takto wordmark. Keep the first frame aligned with takto_launch. */
internal class LaunchLogo(context: Context) : View(context) {
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG)
    private val initial = path("M23 8L7 27H16V63Q16 77 29 77Q39 77 45 66Q35 73 29 67Q26 64 26 56V36H45V33H26Z")
    private val letters = listOf(
        path("M84 48V43Q84 32 73 32Q63 32 58 42L55 40Q62 29 76 29Q94 29 94 46V65Q94 74 101 69L102 71Q87 83 84 69Q75 78 65 77Q51 77 51 64Q51 50 84 48ZM84 51Q62 53 62 64Q62 77 75 71L84 65Z"),
        path("M122 1L108 17H114V71H106V74H134V71H124V55L130 49L147 71H140V74H166V71H159L137 42L150 32H159V29H137V32H145L124 51V1Z"),
        path("M181 8L165 27H174V63Q174 77 187 77Q197 77 203 66Q193 73 187 67Q184 64 184 56V36H203V33H184Z"),
        path("M229 29C260 29 260 77 229 77C198 77 198 29 229 29ZM229 32C212 32 212 74 229 74C246 74 246 32 229 32Z"),
    )
    private var time = 0f
    private var animator: ValueAnimator? = null

    init {
        setBackgroundColor(0xff111111.toInt())
        isClickable = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private fun path(data: String) = requireNotNull(PathParser.createPathFromPathData(data)).apply {
        fillType = Path.FillType.EVEN_ODD
    }

    fun play(finished: () -> Unit) {
        if (Build.VERSION.SDK_INT >= 26 && !ValueAnimator.areAnimatorsEnabled()) {
            finished()
            return
        }
        animator = ValueAnimator.ofFloat(0f, 1200f).apply {
            duration = 1200L
            interpolator = LinearInterpolator()
            addUpdateListener {
                time = it.animatedValue as Float
                alpha = 1f - segment(1080f, 120f)
                invalidate()
                if (it.animatedFraction >= 1f) finished()
            }
        }
        animator?.start()
    }

    override fun onDetachedFromWindow() {
        animator?.removeAllUpdateListeners()
        animator?.cancel()
        animator = null
        super.onDetachedFromWindow()
    }

    private fun segment(start: Float, length: Float) = ((time - start) / length).coerceIn(0f, 1f)

    override fun onDraw(canvas: Canvas) {
        val u = segment(280f, 570f)
        val open = u * u * (3f - 2f * u)
        val rest = 1f - open
        val beat = segment(810f, 230f)
        val bounce = sin(PI * beat).toFloat() * (1f - beat)
        val scale = min(resources.displayMetrics.density * 288f / 448f, min(width, height) / 320f)
        val start = canvas.save()
        canvas.translate(width / 2f, height / 2f)
        canvas.scale(scale, scale)
        canvas.translate(-140f, -45f)
        val word = canvas.save()
        canvas.translate(114f * rest, 0f)
        ink.color = 0xffe5dfd0.toInt()
        if (Build.VERSION.SDK_INT < 31) ink.alpha = (255 * segment(0f, 220f)).toInt()
        canvas.drawPath(initial, ink)
        canvas.clipRect(47f, -8f, 47f + 210f * open, 97f)
        letters.forEach { canvas.drawPath(it, ink) }
        canvas.restoreToCount(word)
        ink.color = 0xffb5a484.toInt()
        if (Build.VERSION.SDK_INT < 31) ink.alpha = (255 * segment(100f, 170f)).toInt()
        canvas.drawCircle(
            265f - 106f * rest,
            71f + 8f * rest - 12f * sin(PI * open).toFloat() - 8f * bounce,
            4f + open + 1.2f * bounce,
            ink,
        )
        canvas.restoreToCount(start)
    }
}
