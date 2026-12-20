package com.takto.app.ui.personalization

import android.app.Dialog
import android.os.Bundle
import android.text.InputFilter
import android.text.InputType
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.os.bundleOf
import androidx.fragment.app.DialogFragment
import com.takto.app.R

internal class PreferredNameDialog : DialogFragment() {
    private lateinit var input: EditText

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val onboarding = requireArguments().getBoolean(ONBOARDING)
        val activity = requireActivity()
        val layout = AlertDialog.Builder(activity, R.style.CollectionDialog)
        val themed = layout.context
        val names = PreferredName(activity)
        val spacing = (12 * resources.displayMetrics.density).toInt()
        isCancelable = !onboarding
        val content = LinearLayout(themed).apply {
            orientation = LinearLayout.VERTICAL
            setPaddingRelative(spacing * 2, spacing, spacing * 2, spacing)
            isFocusableInTouchMode = true
        }
        fun line(res: Int): TextView = TextView(themed).apply {
            setText(res)
            setTextColor(themed.getColor(R.color.takto_portrait_primary))
            content.addView(this)
        }
        if (onboarding) line(R.string.personalization_subtitle)
        line(R.string.personalization_name).labelFor = R.id.personalization_input
        input = EditText(themed).apply {
            id = R.id.personalization_input
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS or
                InputType.TYPE_TEXT_VARIATION_PERSON_NAME
            imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN
            setSingleLine()
            filters = arrayOf(InputFilter.LengthFilter(96))
            setText(savedInstanceState?.getString(DRAFT) ?: names.value.orEmpty())
            setSelection(length())
        }
        content.addView(input)
        if (onboarding) line(R.string.personalization_supporting)
        line(R.string.personalization_privacy).apply {
            setPaddingRelative(0, spacing, 0, 0)
            setTextColor(themed.getColor(R.color.player_champagne))
        }
        val dialog = layout
            .setTitle(if (onboarding) R.string.personalization_title else R.string.personalization_name)
            .setView(ScrollView(themed).apply { addView(content) })
            .setPositiveButton(if (onboarding) R.string.personalization_continue else R.string.personalization_save) { _, _ ->
                names.save(input.text.toString(), onboarding)
            }
            .apply {
                if (onboarding) {
                    setNegativeButton(R.string.personalization_skip) { _, _ -> names.save("", true) }
                } else {
                    setNegativeButton(android.R.string.cancel, null)
                    if (names.value != null) setNeutralButton(R.string.personalization_remove) { _, _ -> names.save("") }
                }
            }
            .create()
        content.requestFocus()
        input.setOnEditorActionListener { _, action, _ ->
            if (action != EditorInfo.IME_ACTION_DONE) return@setOnEditorActionListener false
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            true
        }
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
            WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
        return dialog
    }

    override fun onSaveInstanceState(outState: Bundle) {
        if (::input.isInitialized) outState.putString(DRAFT, input.text.toString())
        super.onSaveInstanceState(outState)
    }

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
