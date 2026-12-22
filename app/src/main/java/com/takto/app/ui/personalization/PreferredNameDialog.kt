package com.takto.app.ui.personalization

import android.app.Dialog
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.os.bundleOf
import androidx.fragment.app.DialogFragment
import com.takto.app.R
import kotlin.math.roundToInt

internal class PreferredNameDialog : DialogFragment() {
    private lateinit var input: EditText
    private lateinit var saveButton: TextView

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val onboarding = requireArguments().getBoolean(ONBOARDING)
        val activity = requireActivity()
        val themed = AlertDialog.Builder(activity, R.style.CollectionDialog).context
        val names = PreferredName(activity)
        val content = LinearLayout(themed).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(20), dp(22), dp(20))
            background = rounded(themed.getColor(R.color.settings_card), dp(24))
            isFocusableInTouchMode = true
        }
        content.addView(TextView(themed).apply {
            setText(if (onboarding) R.string.personalization_title else R.string.personalization_name)
            textSize = 20f
            setTextColor(themed.getColor(R.color.takto_portrait_primary))
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            labelFor = R.id.personalization_input
        })
        content.addView(TextView(themed).apply {
            setText(if (onboarding) R.string.personalization_subtitle else R.string.personalization_prompt)
            textSize = 14f
            setTextColor(themed.getColor(R.color.takto_portrait_secondary))
            setPadding(0, dp(5), 0, dp(14))
        })
        input = EditText(themed).apply {
            id = R.id.personalization_input
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS or
                InputType.TYPE_TEXT_VARIATION_PERSON_NAME
            imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI or
                EditorInfo.IME_FLAG_NO_FULLSCREEN
            setSingleLine()
            hint = context.getString(R.string.personalization_input_hint)
            setHintTextColor(context.getColor(R.color.takto_portrait_secondary))
            setTextColor(context.getColor(R.color.takto_portrait_primary))
            textSize = 15f
            filters = arrayOf(InputFilter.LengthFilter(96))
            setPadding(dp(14), 0, dp(14), 0)
            background = inputBackground(false)
            setText(savedInstanceState?.getString(DRAFT) ?: names.value.orEmpty())
            setSelection(length())
            setOnFocusChangeListener { _, focused -> background = inputBackground(focused) }
        }
        content.addView(input, LinearLayout.LayoutParams(-1, dp(50)))

        if (onboarding) {
            content.addView(TextView(themed).apply {
                setText(R.string.personalization_supporting)
                textSize = 12f
                setTextColor(themed.getColor(R.color.takto_portrait_secondary))
                setPadding(0, dp(10), 0, 0)
            })
        }

        val privacy = LinearLayout(themed).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(12), 0, dp(12))
            addView(ImageView(themed).apply {
                setImageResource(R.drawable.setup_lock)
                imageTintList = ColorStateList.valueOf(themed.getColor(R.color.takto_portrait_secondary))
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(dp(16), dp(16)))
            addView(TextView(themed).apply {
                setText(R.string.personalization_privacy)
                textSize = 12f
                setTextColor(themed.getColor(R.color.takto_portrait_secondary))
            }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(7) })
        }
        content.addView(privacy)

        val actions = LinearLayout(themed).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val cancelText = if (onboarding) R.string.personalization_skip else R.string.personalization_cancel
        val saveText = if (onboarding) R.string.personalization_continue else R.string.personalization_save
        val cancelButton = actionButton(themed, cancelText, primary = false)
        saveButton = actionButton(themed, saveText, primary = true)
        actions.addView(cancelButton, LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(6) })
        actions.addView(saveButton, LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginStart = dp(6) })
        content.addView(actions)

        val scroll = ScrollView(themed).apply {
            isFillViewport = true
            clipToPadding = false
            addView(content)
        }
        isCancelable = !onboarding
        val dialog = AlertDialog.Builder(activity, R.style.CollectionDialog)
            .setView(scroll, 0, 0, 0, 0)
            .create()
        cancelButton.setOnClickListener {
            if (onboarding) names.save("", completeOnboarding = true)
            dialog.dismiss()
        }
        saveButton.setOnClickListener {
            names.save(input.text.toString(), completeOnboarding = onboarding)
            dialog.dismiss()
        }
        input.setOnEditorActionListener { _, action, _ ->
            if (action != EditorInfo.IME_ACTION_DONE) return@setOnEditorActionListener false
            saveButton.performClick()
            true
        }
        content.requestFocus()
        val dialogWidth = minOf(
            activity.resources.displayMetrics.widthPixels - dp(32),
            dp(480),
        ).coerceAtLeast(dp(280))
        dialog.setOnShowListener {
            dialog.window?.apply {
                setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                setLayout(dialogWidth, WindowManager.LayoutParams.WRAP_CONTENT)
                setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
                    WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
            }
        }
        return dialog
    }

    override fun onStart() {
        super.onStart()
        dialog?.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
    }

    override fun onDismiss(dialog: android.content.DialogInterface) {
        if (::input.isInitialized) {
            input.context.getSystemService(InputMethodManager::class.java)
                ?.hideSoftInputFromWindow(input.windowToken, 0)
        }
        super.onDismiss(dialog)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        if (::input.isInitialized) outState.putString(DRAFT, input.text.toString())
        super.onSaveInstanceState(outState)
    }

    private fun actionButton(context: android.content.Context, label: Int, primary: Boolean) =
        TextView(context).apply {
            setText(label)
            textSize = 14f
            gravity = Gravity.CENTER
            isFocusable = true
            isClickable = true
            setTextColor(if (primary) Color.rgb(17, 17, 17)
                else context.getColor(R.color.takto_portrait_primary))
            val fill = context.getColor(if (primary) R.color.player_champagne else R.color.player_graphite)
            val normal = rounded(fill, dp(24))
            val mask = rounded(Color.WHITE, dp(24))
            background = RippleDrawable(
                ColorStateList.valueOf(if (primary) Color.argb(45, 17, 17, 17)
                    else Color.argb(55, 181, 164, 132)),
                normal,
                mask,
            )
        }

    private fun inputBackground(focused: Boolean) = roundedOutline(
        requireContext().getColor(R.color.player_background),
        requireContext().getColor(if (focused) R.color.player_champagne else R.color.player_graphite),
        dp(12),
    )

    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply {
        cornerRadius = radius.toFloat()
        setColor(color)
    }

    private fun roundedOutline(fill: Int, stroke: Int, radius: Int) = GradientDrawable().apply {
        cornerRadius = radius.toFloat()
        setColor(fill)
        setStroke(dp(1), stroke)
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()

    companion object {
        private const val TAG = "preferred_name_dialog"
        private const val ONBOARDING = "onboarding"
        private const val DRAFT = "draft"

        fun show(activity: AppCompatActivity, onboarding: Boolean = false) {
            val manager = activity.supportFragmentManager
            if (manager.isStateSaved || manager.findFragmentByTag(TAG) != null) return
            PreferredNameDialog().apply { arguments = bundleOf(ONBOARDING to onboarding) }
                .showNow(manager, TAG)
        }
    }
}
