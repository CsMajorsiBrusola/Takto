package com.takto.app.library

import android.content.res.Configuration
import android.graphics.Bitmap
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import androidx.core.view.updateLayoutParams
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
    private val context = binding.root.context
    private val styles = mapOf(
        R.id.background_carbon to LibraryBackgroundStyle.CARBON,
        R.id.background_dominant to LibraryBackgroundStyle.DOMINANT_COLOR,
        R.id.background_gradient to LibraryBackgroundStyle.GRADIENT,
        R.id.background_glow to LibraryBackgroundStyle.AMBIENT_GLOW,
    )
    private val artwork = ArtworkPreview(context)
    private var appearance = LibraryAppearance()
    val previewSurface: View get() = binding.previewSurface

    init {
        val config = context.resources.configuration
        val landscape = config.orientation == Configuration.ORIENTATION_LANDSCAPE
        if (config.screenWidthDp >= 600) {
            binding.appearanceContent.orientation = LinearLayout.HORIZONTAL
            binding.previewGroup.updateLayoutParams<LinearLayout.LayoutParams> {
                width = 0
                weight = 1f
                marginEnd = dp(24)
            }
            binding.controlGroup.updateLayoutParams<LinearLayout.LayoutParams> {
                width = 0
                weight = 1f
            }
        }
        binding.previewSurface.addView(artwork, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT,
        ).apply { setMargins(dp(12), dp(12), dp(12), dp(12)) })
        binding.previewOrientation.adapter = ArrayAdapter(
            context,
            android.R.layout.simple_spinner_item,
            listOf(context.getString(R.string.library_appearance_preview_portrait),
                context.getString(R.string.library_appearance_preview_landscape)),
        ).apply { setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        binding.previewOrientation.setSelection(if (landscape) 1 else 0)
        binding.previewOrientation.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>, view: View?, position: Int, id: Long) {
                setPreviewOrientation(position == 1)
            }

            override fun onNothingSelected(parent: AdapterView<*>) = Unit
        }
        setPreviewOrientation(landscape)
        binding.backgroundIntensity.max = (MAX_INTENSITY - MIN_INTENSITY) / INTENSITY_STEP
        render(appearance, null)
        binding.backgroundStyles.setOnCheckedChangeListener { _, id ->
            styles[id]?.takeIf { it != appearance.style }?.let { onChange(appearance.copy(style = it)) }
        }
        binding.backgroundIntensity.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                if (fromUser) onChange(appearance.copy(intensity = MIN_INTENSITY + progress * INTENSITY_STEP))
            }

            override fun onStartTrackingTouch(seekBar: SeekBar) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar) = Unit
        })
        binding.restoreAppearance.setOnClickListener { onChange(LibraryAppearance()) }
    }

    fun render(appearance: LibraryAppearance, bitmap: Bitmap?) {
        this.appearance = appearance
        binding.backgroundStyles.check(styles.entries.first { it.value == appearance.style }.key)
        binding.backgroundIntensity.progress = (appearance.intensity - MIN_INTENSITY) / INTENSITY_STEP
        binding.backgroundIntensity.isEnabled = appearance.style != LibraryBackgroundStyle.CARBON
        val percent = context.getString(R.string.library_appearance_intensity_value, appearance.intensity)
        binding.intensityValue.text = percent
        if (android.os.Build.VERSION.SDK_INT >= 30) binding.backgroundIntensity.stateDescription = percent
        if (artwork.bitmap !== bitmap) artwork.bitmap = bitmap
    }

    private fun setPreviewOrientation(landscape: Boolean) {
        binding.previewSurface.updateLayoutParams<LinearLayout.LayoutParams> {
            width = if (landscape) ViewGroup.LayoutParams.MATCH_PARENT else dp(144)
            height = dp(if (landscape) 144 else 160)
        }
    }

    private fun dp(value: Int) = (value * context.resources.displayMetrics.density).roundToInt()
}
