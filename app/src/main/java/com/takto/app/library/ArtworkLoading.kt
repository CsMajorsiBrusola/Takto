package com.takto.app.library

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.util.AttributeSet
import android.view.View
import com.takto.app.nonessentialAnimationsEnabled
import androidx.appcompat.widget.AppCompatImageView
import com.takto.app.playback.LocalArtwork
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** One clock for visible rows, cassette textures (including the picker) and the mini-player. */
internal object ArtworkPulse {
    private val targets = mutableSetOf<View>()
    private val clock = ValueAnimator.ofInt(105, 210).apply {
        duration = 600
        repeatCount = ValueAnimator.INFINITE
        repeatMode = ValueAnimator.REVERSE
        addUpdateListener {
            alpha = it.animatedValue as Int
            for (view in targets) view.invalidate()
        }
    }
    var alpha = 160
        private set

    fun durationScale(view: View): Float {
        if (!view.context.nonessentialAnimationsEnabled()) return 0f
        if (Build.VERSION.SDK_INT >= 26 && !ValueAnimator.areAnimatorsEnabled()) return 0f
        return Settings.Global.getFloat(view.context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
    }

    fun watch(view: View) {
        if (!view.context.nonessentialAnimationsEnabled()) return
        if (targets.add(view) && !clock.isStarted) clock.start()
    }

    fun stop(view: View) {
        if (targets.remove(view) && targets.isEmpty()) clock.cancel()
    }

    internal fun watching(view: View) = view in targets && clock.isStarted
}

/** Null is pending. Loaded, Missing and Failed are the loader's terminal states. */
internal class ArtworkReveal {
    var result: LocalArtwork.Result? = null
        private set
    private var shown = false
    private var started = 0L
    private var fade = 0L
    private var scale = 0f

    fun reset() {
        result = null
        shown = false
        started = SystemClock.uptimeMillis()
        fade = 0L
    }

    fun finish(value: LocalArtwork.Result, cached: Boolean = false) {
        result = value
        fade = if (shown && !cached && value is LocalArtwork.Result.Loaded && scale > 0f)
            SystemClock.uptimeMillis() else 0L
    }

    // Called only by artwork actually being drawn. The host stops the clock when no region needs it.
    fun opacity(host: View): Int {
        val now = SystemClock.uptimeMillis()
        if (result == null) {
            if (!shown) {
                val delay = 100L - (now - started)
                if (delay > 0) {
                    host.postInvalidateDelayed(delay)
                    return 0
                }
                shown = true
                scale = ArtworkPulse.durationScale(host)
            }
            if (scale > 0f) ArtworkPulse.watch(host)
            return 0
        }
        if (fade == 0L) return 255
        val value = ((now - fade) * 255f / (150f * scale)).toInt().coerceIn(0, 255)
        if (value < 255) ArtworkPulse.watch(host) else fade = 0L
        return value
    }

    val animating get() = (shown && result == null && scale > 0f) || fade != 0L

    fun skeletonAlpha(opacity: Int) = if (!shown) 0 else ArtworkPulse.alpha * (255 - opacity) / 255
}

/** A fixed-size ImageView retains its existing outline, scale type and fallback resource. */
internal class ArtworkImage @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) :
    AppCompatImageView(context, attrs) {
    private val reveal = ArtworkReveal()
    private var request: (suspend (Int) -> LocalArtwork.Result)? = null
    private var owner: CoroutineScope? = null
    private var fallback = 0
    private var job: Job? = null
    private var visible = false
    private var active = true
    private var generation = 0

    fun bind(scope: CoroutineScope, default: Int, load: suspend (Int) -> LocalArtwork.Result) {
        clear()
        owner = scope
        fallback = default
        request = load
        start()
        invalidate()
    }

    fun clear() {
        stop()
        request = null
        owner = null
        reveal.reset()
        imageAlpha = 255
        setImageDrawable(null)
    }

    fun setActive(value: Boolean) {
        active = value
        if (value) start() else stop()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        visible = isVisible
        if (visible) start() else stop()
    }

    override fun onDetachedFromWindow() {
        visible = false
        stop()
        super.onDetachedFromWindow()
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        start()
    }

    private fun stop() {
        generation++
        job?.cancel()
        job = null
        ArtworkPulse.stop(this)
    }

    private fun start() {
        val load = request ?: return
        if (!visible || !active || job != null || reveal.result != null) return
        val ticket = generation
        // A recycled cell can still have the width from its previous layout.
        val size = measuredWidth.takeIf { it == width } ?: return
        if (size <= 0) return
        reveal.reset()
        job = owner?.launch(start = CoroutineStart.UNDISPATCHED) {
            val value = load(size)
            if (generation != ticket) return@launch
            reveal.finish(value)
            ArtworkPulse.stop(this@ArtworkImage)
            if (value.bitmap != null) setImageBitmap(value.bitmap) else setImageResource(fallback)
            invalidate()
        }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        if (request == null || !active) return super.onDraw(canvas)
        val opacity = reveal.opacity(this)
        if (opacity == 255) ArtworkPulse.stop(this)
        if (opacity < 255) {
            canvas.drawColor(Color.rgb(17, 17, 17))
            canvas.drawARGB(reveal.skeletonAlpha(opacity), 51, 51, 51)
        }
        if (opacity > 0) {
            if (imageAlpha != opacity) imageAlpha = opacity
            super.onDraw(canvas)
        }
    }
}
