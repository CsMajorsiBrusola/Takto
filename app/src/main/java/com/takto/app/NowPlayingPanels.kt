package com.takto.app

import android.app.Dialog
import android.content.Context
import android.content.res.Configuration
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.net.toUri
import androidx.lifecycle.LifecycleCoroutineScope
import com.takto.app.playback.PlaybackConnection
import com.takto.app.playback.LocalArtwork
import com.takto.app.library.ArtworkImage
import kotlin.math.roundToInt

internal data class NowPlayingAction(val label: Int, val icon: Int, val invoke: () -> Unit)

internal class NowPlayingPanels(
    private val context: Context,
    private val playback: PlaybackConnection,
    private val artwork: LocalArtwork,
    private val palettes: com.takto.app.library.ArtworkPaletteCache,
    private val sourceName: (String?, String?) -> String,
    private val scope: () -> LifecycleCoroutineScope?,
) {
    private var dialog: Dialog? = null

    fun dismiss() {
        dialog?.dismiss()
        dialog = null
    }

    fun options(mediaId: String?, title: String?, artist: String?, actions: List<NowPlayingAction>) {
        val body = column()
        if (mediaId != null) {
            val header = LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, 0, 0, dp(8))
            }
            val cover = ArtworkImage(context).apply {
                scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                scope()?.let { owner ->
                    bind(owner, R.drawable.takto_portrait_fallback_icon) { size -> artwork.lookup(mediaId.toUri(), size) }
                }
            }
            header.addView(cover, LinearLayout.LayoutParams(dp(56), dp(56)))
            header.addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), 0, 0, 0)
                addView(text(title ?: context.getString(R.string.unknown_track)).apply {
                    minHeight = 0
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                })
                addView(text(artist ?: context.getString(R.string.unknown_artist)).apply {
                    minHeight = 0
                    textSize = 13f
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                })
            }, LinearLayout.LayoutParams(0, -2, 1f))
            body.addView(header)
        }
        for (action in actions) {
            if (action.label == R.string.song_action_playlist || action.label == R.string.song_action_info) {
                body.addView(View(context).apply { setBackgroundColor(0x24e5dfd0) },
                    LinearLayout.LayoutParams(-1, dp(1)).apply { topMargin = dp(4); bottomMargin = dp(4) })
            }
            body.addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(48)
                val selectable = android.util.TypedValue()
                if (context.theme.resolveAttribute(android.R.attr.selectableItemBackground, selectable, true)) {
                    setBackgroundResource(selectable.resourceId)
                }
                addView(android.widget.ImageView(context).apply {
                    setImageResource(action.icon)
                    imageTintList = android.content.res.ColorStateList.valueOf(context.getColor(R.color.takto_portrait_primary))
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }, LinearLayout.LayoutParams(dp(22), dp(22)))
                addView(text(context.getString(action.label)).apply {
                    setPadding(dp(12), 0, 0, 0)
                }, LinearLayout.LayoutParams(0, -2, 1f))
                setOnClickListener { dismiss(); action.invoke() }
            })
        }
        show(object : ScrollView(context) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val requested = MeasureSpec.getSize(heightMeasureSpec)
                val limit = (context.resources.displayMetrics.heightPixels * .82f).roundToInt()
                val capped = if (requested > 0) minOf(limit, requested) else limit
                super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(capped, MeasureSpec.AT_MOST))
            }
        }.apply {
            addView(body)
            background = GradientDrawable().apply {
                setColor(context.getColor(R.color.player_graphite))
                val radius = dp(20).toFloat()
                if (context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) {
                    cornerRadius = radius
                } else {
                    cornerRadii = floatArrayOf(radius, radius, radius, radius, 0f, 0f, 0f, 0f)
                }
            }
        })
    }

    fun lyrics() {
        val lifecycle = scope() ?: return
        dismiss()
        dialog = NowPlayingLyrics(context, playback, artwork, palettes, lifecycle).show()
    }
    fun sleep() {
        val lifecycle = scope() ?: return
        dismiss()
        dialog = SleepTimerSheet(context, playback, lifecycle).show()
    }

    fun queue() {
        val lifecycle = scope() ?: return
        dismiss()
        dialog = NowPlayingQueue(context, playback, artwork, lifecycle, sourceName, ::sleep).show()
    }
    private fun show(body: View) {
        dismiss()
        val landscape = context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        dialog = NowPlayingModal(context, body, landscape, sideWidth = dp(340), fillSideHeight = false).show()
    }

    private fun column() = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(12), dp(16), dp(12))
    }

    private fun text(value: String = "") = TextView(context).apply {
        text = value
        textSize = 15f
        minHeight = dp(38)
        gravity = Gravity.CENTER_VERTICAL
        setTextColor(context.getColor(R.color.takto_portrait_primary))
    }

    private fun dp(amount: Int) = (amount * context.resources.displayMetrics.density).roundToInt()
}
