package com.takto.app.ui.landscape

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.content.edit
import com.takto.app.R
import kotlin.math.roundToInt

internal class CassetteSettings(context: Context) : LinearLayout(context) {
    private val preferences = CassetteFinishPreferences(context)
    private val preview = preview()
    private val finishes = linkedMapOf(
        R.string.settings_cassette_artwork to null,
        R.string.settings_cassette_graphite to context.getColor(R.color.player_graphite),
        R.string.settings_cassette_champagne to context.getColor(R.color.player_champagne),
        R.string.settings_cassette_ivory to context.getColor(R.color.takto_portrait_primary),
    )
    private val options = RadioGroup(context)
    private val controls = mapOf(
        R.string.settings_cassette_artwork to option(R.string.settings_cassette_artwork, R.id.settings_cassette_artwork_row),
        R.string.settings_cassette_graphite to option(R.string.settings_cassette_graphite, R.id.settings_cassette_graphite_row),
        R.string.settings_cassette_champagne to option(R.string.settings_cassette_champagne, R.id.settings_cassette_champagne_row),
        R.string.settings_cassette_ivory to option(R.string.settings_cassette_ivory, R.id.settings_cassette_ivory_row),
    )
    private val custom = option(R.string.settings_cassette_custom, R.id.settings_cassette_custom_row)

    init {
        orientation = VERTICAL
        addView(preview, LayoutParams(LayoutParams.MATCH_PARENT, dp(184)))
        options.background = GradientDrawable().apply {
            cornerRadius = dp(16).toFloat()
            setColor(context.getColor(R.color.player_graphite))
        }
        addView(options, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(16)
        })
        controls.forEach { (label, button) ->
            options.addView(button)
            button.setOnClickListener { select(finishes.getValue(label)) }
        }
        options.addView(custom)
        custom.setOnClickListener {
            updatePreview()
            pickColor()
        }
        updatePreview()
    }

    private fun option(label: Int, rowId: Int) = RadioButton(context).apply {
        id = rowId
        setText(label)
        textSize = 14f
        minimumHeight = dp(48)
        setPaddingRelative(dp(12), 0, dp(12), 0)
        setTextColor(context.getColor(R.color.player_ivory))
        buttonTintList = ColorStateList.valueOf(context.getColor(R.color.player_champagne))
    }

    private fun preview() = CassetteView(context).apply {
        title.setText(R.string.settings_cassette_preview)
        artist.setText(R.string.settings_cassette_preview_artist)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        listOf(play, previous, next, shuffle, repeat, sound, lyrics, seek).forEach {
            it.isEnabled = false
        }
    }

    private fun select(color: Int?) {
        preferences.save(color)
        updatePreview()
    }

    private fun updatePreview() {
        val color = preferences.load()
        preview.setTint(color ?: DEFAULT_LABEL_COLOR, customFinish = color != null)
        val matched = finishes.entries.firstOrNull { it.value == color }
        options.check(matched?.let { controls.getValue(it.key).id } ?: custom.id)
    }

    private fun pickColor() {
        val start = preferences.load() ?: DEFAULT_LABEL_COLOR
        val channels = intArrayOf(Color.red(start), Color.green(start), Color.blue(start))
        val content = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(16), 0, dp(16), 0)
        }
        val sample = preview().apply { setTint(start, customFinish = true) }
        content.addView(sample, LayoutParams(LayoutParams.MATCH_PARENT, dp(106)))
        val labels = intArrayOf(R.string.settings_cassette_red, R.string.settings_cassette_green,
            R.string.settings_cassette_blue)
        labels.forEachIndexed { index, label ->
            content.addView(TextView(context).apply { setText(label) })
            content.addView(SeekBar(context).apply {
                max = 255
                progress = channels[index]
                minimumHeight = dp(48)
                contentDescription = context.getString(label)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                        channels[index] = progress
                        sample.setTint(Color.rgb(channels[0], channels[1], channels[2]), customFinish = true)
                    }

                    override fun onStartTrackingTouch(seekBar: SeekBar) = Unit
                    override fun onStopTrackingTouch(seekBar: SeekBar) = Unit
                })
            })
        }
        AlertDialog.Builder(context, R.style.CollectionDialog)
            .setTitle(R.string.settings_cassette_custom)
            .setView(android.widget.ScrollView(context).apply { addView(content) })
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                select(Color.rgb(channels[0], channels[1], channels[2]))
            }
            .show()
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()
}

internal class CassetteFinishPreferences(context: Context) {
    private val settings = context.getSharedPreferences("cassette_appearance", Context.MODE_PRIVATE)

    fun load(): Int? = settings.getInt("label_color", Color.TRANSPARENT)
        .takeUnless { it == Color.TRANSPARENT }

    fun save(color: Int?) {
        settings.edit {
            if (color == null) remove("label_color") else putInt("label_color", color)
        }
    }
}
