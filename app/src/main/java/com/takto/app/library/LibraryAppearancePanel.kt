package com.takto.app.library

import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat
import com.takto.app.AppearanceSettingsPreferences
import com.takto.app.AppTheme
import com.takto.app.PlayerStyle
import com.takto.app.R
import com.takto.app.databinding.LibraryAppearanceBinding
import com.takto.app.library.LibraryAppearance.Companion.INTENSITY_STEP
import com.takto.app.library.LibraryAppearance.Companion.MAX_INTENSITY
import com.takto.app.library.LibraryAppearance.Companion.MIN_INTENSITY
import kotlin.math.roundToInt

internal class LibraryAppearancePanel(
    private val binding: LibraryAppearanceBinding,
    private val onChange: (LibraryAppearance) -> Unit,
) {
    private data class Card(
        val root: LinearLayout,
        val title: TextView,
        val preview: View,
        val subtitle: TextView? = null,
        val marker: TextView? = null,
    )

    private val context = binding.root.context
    private val settings = AppearanceSettingsPreferences(context)
    private val playerStyle = PlayerStyle(context)
    private val champagne = context.getColor(R.color.player_champagne)
    private val primary = context.getColor(R.color.takto_portrait_primary)
    private val secondary = context.getColor(R.color.takto_portrait_secondary)
    private val groupColor = context.getColor(R.color.settings_card)
    private val styles = linkedMapOf(
        R.id.background_carbon to LibraryBackgroundStyle.CARBON,
        R.id.background_dominant to LibraryBackgroundStyle.DOMINANT_COLOR,
        R.id.background_gradient to LibraryBackgroundStyle.GRADIENT,
        R.id.background_glow to LibraryBackgroundStyle.AMBIENT_GLOW,
    )
    private val themeCards = linkedMapOf<AppTheme, Card>()
    private val playerCards = linkedMapOf<Boolean, Card>()
    private val backgroundCards = linkedMapOf<LibraryBackgroundStyle, Card>()
    private val content = binding.appearanceContent
    private val themeSection = section(R.string.appearance_theme)
    private val playerSection = section(R.string.appearance_player_style)
    private val backgroundSection = section(R.string.appearance_background)
    private val displaySection = section(R.string.appearance_display)
    private val leftColumn = column()
    private val rightColumn = column()
    private val columns = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
    }
    private var wide = false
    private var appearance = LibraryAppearance()
    private var sampleBitmap: Bitmap? = null
    private val intensity = SeekBar(context).apply {
        id = R.id.background_intensity
        max = (MAX_INTENSITY - MIN_INTENSITY) / INTENSITY_STEP
        progressTintList = ColorStateList.valueOf(champagne)
        thumbTintList = ColorStateList.valueOf(champagne)
    }
    private val intensityValue = label(12f, champagne)

    init {
        buildThemeSection()
        buildPlayerSection()
        buildBackgroundSection()
        buildDisplaySection()
        arrange()
        content.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            val nextWide = context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE &&
                content.width >= dp(560)
            if (wide != nextWide) {
                wide = nextWide
                arrange()
            }
        }
        intensity.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                if (fromUser) onChange(appearance.copy(intensity = MIN_INTENSITY + progress * INTENSITY_STEP))
            }
            override fun onStartTrackingTouch(seekBar: SeekBar) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar) = Unit
        })
        render(appearance, null)
    }

    fun render(appearance: LibraryAppearance, bitmap: Bitmap?) {
        this.appearance = appearance
        sampleBitmap = bitmap
        themeCards.forEach { (theme, card) -> updateCard(card, settings.theme == theme) }
        playerCards.forEach { (immersive, card) -> updateCard(card, playerStyle.immersive == immersive) }
        backgroundCards.forEach { (style, card) ->
            updateCard(card, appearance.style == style)
            (card.preview as? BackgroundPreview)?.setStyle(style, bitmap)
        }
        intensity.progress = (appearance.intensity - MIN_INTENSITY) / INTENSITY_STEP
        intensity.isEnabled = appearance.style != LibraryBackgroundStyle.CARBON
        val percent = context.getString(R.string.library_appearance_intensity_value, appearance.intensity)
        intensityValue.text = percent
        if (android.os.Build.VERSION.SDK_INT >= 30) intensity.stateDescription = percent
    }

    private fun buildThemeSection() {
        val row = horizontalRow()
        listOf(
            AppTheme.LIGHT to R.string.appearance_theme_light,
            AppTheme.DARK to R.string.appearance_theme_dark,
            AppTheme.OLED to R.string.appearance_theme_oled,
        ).forEachIndexed { index, (theme, title) ->
            val card = selectorCard(title, themePreview(theme), id = when (theme) {
                AppTheme.LIGHT -> R.id.appearance_theme_light
                AppTheme.DARK -> R.id.appearance_theme_dark
                AppTheme.OLED -> R.id.appearance_theme_oled
            })
            themeCards[theme] = card
            addWeighted(row, card.root, index, 3)
            card.root.setOnClickListener {
                if (settings.theme != theme) settings.theme = theme
                render(appearance, sampleBitmap)
            }
        }
        themeSection.addView(group(row))
    }

    private fun buildPlayerSection() {
        val row = horizontalRow()
        listOf(
            false to R.string.now_classic,
            true to R.string.now_immersive,
        ).forEachIndexed { index, (immersive, title) ->
            val subtitle = if (immersive) R.string.appearance_immersive_subtitle
                else R.string.appearance_classic_subtitle
            val card = playerCard(immersive, title, subtitle).apply {
                root.id = if (immersive) R.id.appearance_player_immersive else R.id.appearance_player_classic
            }
            playerCards[immersive] = card
            addWeighted(row, card.root, index, 2)
            card.root.setOnClickListener {
                playerStyle.immersive = immersive
                playerCards.forEach { (selected, item) -> updateCard(item, selected == immersive) }
            }
        }
        playerSection.addView(group(row))
    }

    private fun buildBackgroundSection() {
        val row = horizontalRow()
        styles.forEach { (id, style) ->
            val title = when (style) {
                LibraryBackgroundStyle.CARBON -> R.string.library_appearance_carbon
                LibraryBackgroundStyle.DOMINANT_COLOR -> R.string.library_appearance_dominant
                LibraryBackgroundStyle.GRADIENT -> R.string.library_appearance_gradient
                LibraryBackgroundStyle.AMBIENT_GLOW -> R.string.library_appearance_glow
            }
            val card = selectorCard(title, BackgroundPreview(context, style), id)
            backgroundCards[style] = card
            addWeighted(row, card.root, backgroundCards.size - 1, styles.size)
            card.root.setOnClickListener {
                if (appearance.style != style) onChange(appearance.copy(style = style))
            }
        }
        val controls = column().apply {
            addView(row, LinearLayout.LayoutParams(-1, -2))
            val intensityRow = LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(6), dp(12), 0)
                addView(label(R.string.library_appearance_intensity, 13f),
                    LinearLayout.LayoutParams(0, -2, 1f))
                addView(intensityValue)
            }
            addView(intensityRow)
            addView(intensity, LinearLayout.LayoutParams(-1, dp(40)).apply {
                setMargins(dp(10), 0, dp(10), 0)
            })
            addView(TextView(context).apply {
                id = R.id.restore_appearance
                setText(R.string.library_appearance_reset)
                textSize = 12f
                setTextColor(champagne)
                gravity = Gravity.CENTER
                minimumHeight = dp(40)
                background = ripple()
                setOnClickListener { onChange(LibraryAppearance()) }
            }, LinearLayout.LayoutParams(-1, dp(40)).apply {
                setMargins(dp(8), 0, dp(8), dp(4))
            })
        }
        backgroundSection.addView(group(controls))
    }

    private fun buildDisplaySection() {
        val rows = column()
        rows.addView(displayRow(
            R.drawable.ic_settings_info,
            R.string.appearance_keep_screen_on,
            R.string.appearance_keep_screen_on_summary,
            settings.keepScreenOn,
            R.id.appearance_keep_screen_on,
        ) { settings.keepScreenOn = it })
        rows.addView(separator(), LinearLayout.LayoutParams(-1, dp(1)).apply {
            marginStart = dp(52)
            marginEnd = dp(12)
        })
        rows.addView(displayRow(
            R.drawable.ic_player_next,
            R.string.appearance_track_duration,
            R.string.appearance_track_duration_summary,
            settings.showTrackDuration,
            R.id.appearance_track_duration,
        ) { settings.showTrackDuration = it })
        rows.addView(separator(), LinearLayout.LayoutParams(-1, dp(1)).apply {
            marginStart = dp(52)
            marginEnd = dp(12)
        })
        rows.addView(displayRow(
            R.drawable.ic_settings_palette,
            R.string.appearance_visual_effects,
            R.string.appearance_visual_effects_summary,
            settings.visualEffects,
            R.id.appearance_visual_effects,
        ) { settings.visualEffects = it })
        displaySection.addView(group(rows))
    }

    private fun displayRow(
        icon: Int,
        title: Int,
        summary: Int,
        checked: Boolean,
        id: Int,
        onChange: (Boolean) -> Unit,
    ) = LinearLayout(context).apply {
        this.id = id
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(64)
        setPadding(dp(12), dp(7), dp(12), dp(7))
        background = ripple()
        isFocusable = true
        isClickable = true
        val toggle = SwitchCompat(context).apply {
            isChecked = checked
            thumbTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(champagne, secondary),
            )
            trackTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(withAlpha(champagne, 110), withAlpha(secondary, 90)),
            )
            setOnCheckedChangeListener { _, value -> onChange(value) }
        }
        addView(iconView(icon), LinearLayout.LayoutParams(dp(28), dp(28)))
        addView(column().apply {
            addView(label(title, 13f))
            addView(label(summary, 11f, secondary))
        }, LinearLayout.LayoutParams(0, -2, 1f).apply {
            marginStart = dp(12)
            marginEnd = dp(8)
        })
        addView(toggle)
        setOnClickListener { toggle.isChecked = !toggle.isChecked }
    }

    private fun playerCard(immersive: Boolean, title: Int, subtitle: Int): Card {
        val preview = playerPreview(immersive)
        val name = label(title, 12f).apply { setTypeface(typeface, android.graphics.Typeface.BOLD) }
        val marker = label(0, 12f, champagne).apply { text = "✓"; visibility = View.INVISIBLE }
        val nameRow = LinearLayout(context).apply {
            gravity = Gravity.CENTER
            addView(name)
            addView(marker, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(4) })
        }
        val summary = label(subtitle, 10f, secondary).apply {
            gravity = Gravity.CENTER
            maxLines = 2
        }
        val root = column().apply {
            gravity = Gravity.CENTER_HORIZONTAL
            minimumHeight = dp(158)
            setPadding(dp(6), dp(6), dp(6), dp(6))
            background = rounded(groupColor, context.getColor(R.color.player_graphite))
            isFocusable = true
            isClickable = true
            addView(preview, LinearLayout.LayoutParams(-1, dp(88)))
            addView(nameRow, LinearLayout.LayoutParams(-1, dp(24)))
            addView(summary, LinearLayout.LayoutParams(-1, dp(28)))
        }
        return Card(root, name, preview, summary, marker)
    }

    private fun selectorCard(title: Int, preview: View, id: Int = View.NO_ID): Card {
        val text = label(title, 11f).apply {
            gravity = Gravity.CENTER
            maxLines = 2
        }
        val root = column().apply {
            this.id = id
            gravity = Gravity.CENTER
            minimumHeight = dp(76)
            setPadding(dp(4), dp(5), dp(4), dp(5))
            background = rounded(groupColor, context.getColor(R.color.player_graphite))
            isFocusable = true
            isClickable = true
            addView(preview, LinearLayout.LayoutParams(-1, dp(38)))
            addView(text, LinearLayout.LayoutParams(-1, dp(28)))
        }
        return Card(root, text, preview)
    }

    private fun themePreview(theme: AppTheme) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        val (surface, text, accent) = when (theme) {
            AppTheme.LIGHT -> Triple(0xfff7f5f0.toInt(), 0xff111111.toInt(), champagne)
            AppTheme.DARK -> Triple(0xff111111.toInt(), 0xffe5dfd0.toInt(), champagne)
            AppTheme.OLED -> Triple(Color.BLACK, 0xffe5dfd0.toInt(), champagne)
        }
        setPadding(dp(8), dp(4), dp(8), dp(4))
        background = rounded(surface, context.getColor(R.color.player_graphite))
        addView(View(context).apply { setBackgroundColor(accent) },
            LinearLayout.LayoutParams(dp(20), dp(2)))
        addView(View(context).apply { setBackgroundColor(text) },
            LinearLayout.LayoutParams(dp(32), dp(2)).apply { topMargin = dp(4) })
        addView(View(context).apply { setBackgroundColor(text); alpha = .5f },
            LinearLayout.LayoutParams(dp(24), dp(2)).apply { topMargin = dp(3) })
    }

    private fun playerPreview(immersive: Boolean) = FrameLayout(context).apply {
        setBackgroundColor(context.getColor(R.color.takto_portrait_surface))
        val landscape = context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        if (immersive) {
            addView(ImageView(context).apply {
                setImageResource(R.drawable.settings_album_sample)
                scaleType = ImageView.ScaleType.CENTER_CROP
                alpha = .82f
            }, FrameLayout.LayoutParams(-1, -1))
            addView(View(context).apply {
                background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(0x00111111, 0xe6111111.toInt()))
            }, FrameLayout.LayoutParams(-1, -1))
            val controls = LinearLayout(context).apply {
                orientation = if (landscape) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
                gravity = if (landscape) Gravity.END or Gravity.CENTER_VERTICAL
                    else Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                setPadding(dp(8), 0, dp(8), dp(6))
                val metadata = column().apply {
                    gravity = if (landscape) Gravity.CENTER_VERTICAL else Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                    addView(label(R.string.now_playing, 8f, Color.WHITE))
                    addView(label(R.string.appearance_immersive_subtitle, 7f, 0xffe5dfd0.toInt()).apply {
                        maxLines = 1
                    })
                }
                addView(metadata, LinearLayout.LayoutParams(0, -2, 1f))
                addView(label(R.string.appearance_preview_controls, 10f, Color.WHITE).apply {
                    gravity = Gravity.CENTER
                    setPadding(dp(4), dp(2), dp(4), 0)
                })
            }
            addView(controls, FrameLayout.LayoutParams(-1, -1))
        } else if (landscape) {
            val content = LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(8), dp(6), dp(8), dp(6))
                addView(ImageView(context).apply {
                    setImageResource(R.drawable.settings_album_sample)
                    scaleType = ImageView.ScaleType.CENTER_CROP
                }, LinearLayout.LayoutParams(dp(54), dp(54)))
                addView(column().apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(label(R.string.now_playing, 8f, context.getColor(R.color.takto_portrait_primary)))
                    addView(label(R.string.appearance_classic_subtitle, 7f, context.getColor(R.color.takto_portrait_secondary)))
                    addView(label(R.string.appearance_preview_controls, 10f, context.getColor(R.color.player_champagne)))
                }, LinearLayout.LayoutParams(0, -1, 1f).apply { marginStart = dp(8) })
            }
            addView(content, FrameLayout.LayoutParams(-1, -1))
        } else {
            val content = column().apply {
                gravity = Gravity.CENTER
                setPadding(dp(6), dp(3), dp(6), dp(3))
                addView(ImageView(context).apply {
                    setImageResource(R.drawable.settings_album_sample)
                    scaleType = ImageView.ScaleType.CENTER_CROP
                }, LinearLayout.LayoutParams(dp(38), dp(38)))
                addView(label(R.string.now_playing, 8f, context.getColor(R.color.takto_portrait_primary)).apply {
                    gravity = Gravity.CENTER
                    setPadding(0, dp(2), 0, 0)
                })
                addView(label(R.string.appearance_preview_controls, 10f, context.getColor(R.color.player_champagne)).apply {
                    gravity = Gravity.CENTER
                })
            }
            addView(content, FrameLayout.LayoutParams(-1, -1))
        }
    }

    private fun arrange() {
        content.removeAllViews()
        leftColumn.removeAllViews()
        rightColumn.removeAllViews()
        if (wide) {
            leftColumn.addView(themeSection, sectionParams())
            leftColumn.addView(playerSection, sectionParams())
            rightColumn.addView(backgroundSection, sectionParams())
            rightColumn.addView(displaySection, sectionParams())
            columns.removeAllViews()
            columns.addView(leftColumn, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
            columns.addView(rightColumn, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(8) })
            content.addView(columns, LinearLayout.LayoutParams(-1, -2))
        } else {
            content.addView(themeSection, sectionParams())
            content.addView(playerSection, sectionParams())
            content.addView(backgroundSection, sectionParams())
            content.addView(displaySection, sectionParams())
        }
    }

    private fun section(title: Int) = column().apply {
        addView(label(title, 12f, champagne).apply {
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            letterSpacing = .06f
            setPadding(dp(4), 0, 0, dp(7))
            if (android.os.Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true
        })
    }

    private fun group(content: View) = FrameLayout(context).apply {
        background = rounded(groupColor, Color.TRANSPARENT)
        clipToOutline = true
        addView(content, FrameLayout.LayoutParams(-1, -2))
    }

    private fun updateCard(card: Card, selected: Boolean) {
        card.root.background = rounded(
            groupColor,
            if (selected) champagne else context.getColor(R.color.player_graphite),
            if (selected) dp(2) else dp(1),
        )
        card.title.setTextColor(if (selected) champagne else primary)
        card.marker?.visibility = if (selected) View.VISIBLE else View.INVISIBLE
    }

    private fun addWeighted(row: LinearLayout, view: View, index: Int, count: Int) {
        row.addView(view, LinearLayout.LayoutParams(0, -2, 1f).apply {
            if (index > 0) marginStart = dp(4)
            if (index < count - 1) marginEnd = dp(4)
        })
    }

    private fun sectionParams() = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(16) }

    private fun horizontalRow() = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(8), dp(8), dp(8), dp(8))
    }

    private fun separator() = View(context).apply {
        setBackgroundColor(withAlpha(context.getColor(R.color.player_graphite), 100))
    }

    private fun iconView(drawable: Int) = ImageView(context).apply {
        setImageResource(drawable)
        imageTintList = ColorStateList.valueOf(champagne)
        scaleType = ImageView.ScaleType.FIT_CENTER
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private fun label(text: Int, size: Float, color: Int = primary) =
        TextView(context).apply { setText(text); textSize = size; setTextColor(color) }

    private fun label(size: Float, color: Int = primary) =
        TextView(context).apply { textSize = size; setTextColor(color) }

    private fun rounded(fill: Int, stroke: Int, strokeWidth: Int = dp(1)) = GradientDrawable().apply {
        cornerRadius = dp(12).toFloat()
        setColor(fill)
        if (stroke != Color.TRANSPARENT) setStroke(strokeWidth, stroke)
    }

    private fun ripple() = android.graphics.drawable.RippleDrawable(
        ColorStateList.valueOf(withAlpha(champagne, 65)), null, rounded(groupColor, Color.TRANSPARENT),
    )

    private fun withAlpha(color: Int, alpha: Int) = (color and 0x00ffffff) or (alpha shl 24)

    private fun column() = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private fun dp(value: Int) = (value * context.resources.displayMetrics.density).roundToInt()

    private class BackgroundPreview(context: android.content.Context, style: LibraryBackgroundStyle) : FrameLayout(context) {
        private val tint = View(context)
        private val image = ImageView(context).apply {
            setImageResource(R.drawable.settings_album_sample)
            scaleType = ImageView.ScaleType.CENTER_CROP
        }

        init {
            addView(tint, LayoutParams(-1, -1))
            addView(image, LayoutParams(-1, -1))
            setStyle(style, null)
        }

        fun setStyle(style: LibraryBackgroundStyle, bitmap: Bitmap?) {
            if (bitmap != null) image.setImageBitmap(bitmap) else image.setImageResource(R.drawable.settings_album_sample)
            image.visibility = if (style == LibraryBackgroundStyle.CARBON) View.GONE else View.VISIBLE
            image.alpha = .2f
            val carbon = 0xff111111.toInt()
            tint.background = when (style) {
                LibraryBackgroundStyle.CARBON -> GradientDrawable().apply { setColor(carbon) }
                LibraryBackgroundStyle.DOMINANT_COLOR -> GradientDrawable().apply { setColor(0xff344957.toInt()) }
                LibraryBackgroundStyle.GRADIENT -> GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    intArrayOf(0xff41586b.toInt(), 0xffb5a484.toInt(), carbon),
                )
                LibraryBackgroundStyle.AMBIENT_GLOW -> GradientDrawable().apply {
                    gradientType = GradientDrawable.RADIAL_GRADIENT
                    gradientRadius = dp(48).toFloat()
                    colors = intArrayOf(0xffb5a484.toInt(), 0xff41586b.toInt(), carbon)
                    setGradientCenter(.5f, .5f)
                }
            }
        }

        private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()
    }
}
