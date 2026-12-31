package com.takto.app

import android.app.Dialog
import android.content.Context
import android.graphics.Canvas
import android.widget.ListView
import com.takto.app.ui.BottomScrollFade
import android.content.res.Configuration
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.core.net.toUri
import com.takto.app.library.ArtworkPaletteCache
import com.takto.app.library.LibraryAppearancePreferences
import com.takto.app.library.LibraryBackgroundStyle
import com.takto.app.playback.LocalArtwork
import kotlin.math.roundToInt

internal class NowPlayingSheet(
    private val context: Context,
    sideWidthDp: Int = 300,
    private val canExpand: Boolean = true,
) {
    val landscape = context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    val carbon = AppThemeSettings.surfaceColor(context)
    val ivory = context.getColor(R.color.takto_portrait_primary)
    val champagne = context.getColor(R.color.player_champagne)
    val secondary = ColorUtils.blendARGB(carbon, ivory, .68f)
    val body = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(20), dp(8), dp(20), dp(12))
        clipToPadding = false
    }
    private val handle = FrameLayout(context).apply {
        addView(View(context).apply {
            background = rounded(ColorUtils.setAlphaComponent(ivory, 90), 3)
        }, FrameLayout.LayoutParams(dp(34), dp(4), Gravity.CENTER))
        if (canExpand) {
            contentDescription = context.getString(R.string.now_expand_sheet)
            isFocusable = true
        }
    }
    private var compact = false
    private val modal = NowPlayingModal(
        context, body, landscape,
        sideWidth = dp(sideWidthDp),
        fillSideHeight = true,
        openingSize = ::openingSize,
        expandedSize = ::expandedSize,
    )

    init {
        setSurface(carbon)
        body.addView(handle, LinearLayout.LayoutParams(dp(96), dp(36)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
        })
        modal.addDragTarget(handle)
        if (canExpand) handle.setOnClickListener { modal.toggleExpanded() }
    }

    private fun openingSize(available: Int) =
        if (landscape) (available * .53f).roundToInt().coerceIn(dp(300), dp(540))
        else (available * .67f).roundToInt().let { if (compact) minOf(dp(390), it) else it }

    private fun expandedSize(available: Int) =
        if (!canExpand) openingSize(available)
        else if (landscape) (available * .76f).roundToInt().coerceAtMost(dp(760))
        else (available * .94f).roundToInt()

    fun addDragTarget(view: View) = modal.addDragTarget(view)
    fun setScrollTarget(view: View) = modal.setScrollTarget(view)
    fun onDragChanged(listener: (Boolean) -> Unit) {
        modal.onDragChanged = listener
    }

    var surfaceColor: Int = carbon
        private set

    fun setSurface(color: Int) {
        surfaceColor = ColorUtils.blendARGB(color, carbon, .21f)
        val surface = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(color, ColorUtils.blendARGB(color, carbon, .42f)))
        val radius = dp(28).toFloat()
        surface.cornerRadii = if (landscape) floatArrayOf(0f, 0f, radius, radius, radius, radius, 0f, 0f)
            else floatArrayOf(radius, radius, radius, radius, 0f, 0f, 0f, 0f)
        body.background = surface
    }

    suspend fun updateArtworkSurface(id: String?, artwork: LocalArtwork, palettes: ArtworkPaletteCache) {
        val appearance = LibraryAppearancePreferences(context).load()
        if (id == null || appearance.style == LibraryBackgroundStyle.CARBON) {
            setSurface(carbon)
            return
        }
        val key = "home:$id"
        val palette = palettes.cached(key)?.palette ?: artwork.lookup(id.toUri(), dp(128)).bitmap
            ?.let { palettes.palette(it, key) }
        val hue = if (appearance.style == LibraryBackgroundStyle.DOMINANT_COLOR) palette?.dominant else palette?.muted
        setSurface(if (hue == null) carbon else ColorUtils.blendARGB(carbon, hue,
            appearance.intensity.coerceIn(10, 45) / 150f))
    }

    fun show(): Dialog = modal.show()

    fun setCompact(value: Boolean) {
        if (compact != value) {
            compact = value
            modal.refreshOpeningSize()
        }
    }

    fun label(value: CharSequence = "", size: Float = 14f, color: Int = ivory) = TextView(context).apply {
        text = value
        textSize = size
        setTextColor(color)
        gravity = Gravity.CENTER_VERTICAL
    }

    fun pill(label: Int, action: () -> Unit) = label(context.getString(label), 13f).apply {
        gravity = Gravity.CENTER
        setPadding(dp(13), dp(6), dp(13), dp(6))
        minHeight = dp(40)
        background = pressed(0xff282828.toInt(), 20)
        setOnClickListener { action() }
    }

    fun icon(drawable: Int, label: Int, action: () -> Unit) = ImageButton(context).apply {
        setImageResource(drawable)
        contentDescription = context.getString(label)
        imageTintList = ColorStateList.valueOf(ivory)
        background = pressed(Color.TRANSPARENT, 20)
        scaleType = android.widget.ImageView.ScaleType.CENTER_INSIDE
        setPadding(dp(9), dp(9), dp(9), dp(9))
        setOnClickListener { action() }
    }

    fun postedLabel(label: TextView, text: CharSequence) {
        if (label.text != text) label.text = text
    }

    fun rounded(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }

    fun pressed(color: Int, radius: Int) = RippleDrawable(ColorStateList.valueOf(0x35e5dfd0),
        rounded(color, radius), rounded(Color.WHITE, radius))

    fun dp(value: Int) = (value * context.resources.displayMetrics.density).roundToInt()
}

internal class NowPlayingList(context: Context, private val fadeHeight: Int) : ListView(context) {
    private val fade = BottomScrollFade(this)
    var rowGestureInProgress = false
        private set

    fun lockRowGesture() {
        rowGestureInProgress = true
        requestDisallowInterceptTouchEvent(true)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) rowGestureInProgress = false
        val handled = super.dispatchTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            rowGestureInProgress = false
        }
        return handled
    }

    override fun dispatchDraw(canvas: Canvas) {
        fade.setClearance(if (canScrollVertically(1)) fadeHeight else 0)
        fade.draw(canvas) { super.dispatchDraw(canvas) }
    }
}
