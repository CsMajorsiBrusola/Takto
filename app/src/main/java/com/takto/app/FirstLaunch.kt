package com.takto.app

import android.animation.ObjectAnimator
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputFilter
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.*
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.takto.app.library.LibraryState
import com.takto.app.ui.personalization.PreferredName
import kotlin.math.roundToInt

internal class FirstLaunch(
    context: Context, saved: Bundle?, private val allowed: () -> Boolean,
    private val request: () -> Unit, private val scan: () -> Unit,
    private val done: () -> Unit,
) : ScrollView(context) {
    private enum class Step { WELCOME, NAME, ACCESS, SCAN }
    private var step = Step.values()[saved?.getInt("setup.step") ?: 0]
    private var draft = saved?.getString("setup.name") ?: PreferredName(context).value.orEmpty()
    private var field: EditText? = null
    private var count: TextView? = null
    private var exit: TextView? = null
    private val waves = mutableListOf<ObjectAnimator>()
    private val gold = 0xffb5a484.toInt()
    private val ivory = 0xffe5dfd0.toInt()
    private val muted = 0xffb5b1a8.toInt()
    private val carbon = 0xff111111.toInt()
    private val wide = resources.configuration.run { screenWidthDp >= 540 && screenWidthDp > screenHeightDp }
    private fun dp(n: Int) = (n * resources.displayMetrics.density).roundToInt()
    private fun box(tint: Int) = GradientDrawable().apply {
        setColor(tint)
        cornerRadius = dp(32).toFloat()
    }
    private fun group(horizontal: Boolean = false) = LinearLayout(context).apply {
        orientation = if (horizontal) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        gravity = Gravity.CENTER
    }
    private fun label(id: Int, size: Int, tint: Int = muted) = TextView(context).apply {
        setText(id)
        textSize = size.toFloat()
        setTextColor(tint)
        setLineSpacing(0f, 1.08f)
        if (size >= 26) setTypeface(typeface, android.graphics.Typeface.BOLD)
    }
    private fun LinearLayout.put(child: View, gap: Int = 0, h: Int = -2) {
        addView(child, LinearLayout.LayoutParams(-1, h).apply { topMargin = dp(gap) })
    }
    private fun action(id: Int, primary: Boolean = false, click: () -> Unit) =
        Button(context).apply {
            setText(id)
            isAllCaps = false
            textSize = if (primary) 16f else 14f
            setTextColor(if (primary) carbon else gold)
            background = if (primary) box(gold) else null
            minHeight = dp(if (primary) 52 else 48)
            minWidth = 0
            setPadding(dp(6), dp(6), dp(6), dp(6))
            setOnClickListener { click() }
        }

    val back = object : OnBackPressedCallback(true) {
        override fun handleOnBackPressed() {
            when (step) {
                Step.WELCOME -> (context as MainActivity).moveTaskToBack(true)
                Step.NAME -> show(Step.WELCOME)
                Step.ACCESS -> show(Step.NAME)
                Step.SCAN -> complete()
            }
        }
    }

    init {
        isFillViewport = true
        isClickable = true
        setBackgroundColor(carbon)
        ViewCompat.setOnApplyWindowInsetsListener(this) { _, insets ->
            val safe = insets.getInsets(WindowInsetsCompat.Type.systemBars() or
                WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime())
            val margin = dp(if (wide) 36 else 26)
            val extra = ((width - safe.left - safe.right - dp(if (wide) 920 else 440)) / 2)
                .coerceAtLeast(margin)
            setPadding(safe.left + extra, safe.top, safe.right + extra, safe.bottom)
            insets
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w != oldw) ViewCompat.requestApplyInsets(this)
    }

    fun start() = show(if (step == Step.SCAN && !allowed()) Step.ACCESS else step)

    fun save(out: Bundle) {
        out.putInt("setup.step", step.ordinal)
        out.putString("setup.name", field?.text?.toString() ?: draft)
    }

    fun permissionResult(granted: Boolean) {
        if (step != Step.ACCESS) return
        if (granted) show(Step.SCAN) else complete()
    }

    private fun complete() {
        PreferredName(context).save(draft, completeOnboarding = true)
        done()
    }

    private fun document(title: Int, raw: Int) {
        val content = resources.openRawResource(raw).bufferedReader().use { it.readText() }
        AlertDialog.Builder(context).setTitle(title)
            .setMessage(content.lineSequence().filterNot { it.startsWith("# ") }
                .joinToString("\n") { it.trimStart('#', ' ').replace("**", "") })
            .setPositiveButton(android.R.string.ok, null).show()
    }

    private fun show(next: Step) {
        field?.let {
            draft = it.text.toString()
            (context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
                .hideSoftInputFromWindow(it.windowToken, 0)
        }
        field = null
        stopWaves()
        removeAllViews()
        step = next
        val page = group()
        page.setPadding(0, dp(8), 0, dp(12))
        addView(page, FrameLayout.LayoutParams(-1, -2))
        if (next != Step.SCAN) {
            val top = FrameLayout(context)
            if (next != Step.WELCOME) {
                val arrow = action(R.string.setup_back) { back.handleOnBackPressed() }
                arrow.text = resources.getString(R.string.setup_arrow)
                arrow.textSize = 27f
                arrow.contentDescription = resources.getString(R.string.setup_back)
                arrow.background = box(0xff222222.toInt())
                top.addView(arrow, FrameLayout.LayoutParams(dp(48), dp(48)))
            }
            val dots = group(true)
            repeat(3) { i ->
                val selected = i == next.ordinal
                dots.addView(View(context).apply {
                    background = box(if (selected) gold else 0xff393939.toInt())
                }, LinearLayout.LayoutParams(dp(if (selected) 20 else 6), dp(6)).apply {
                    marginStart = dp(5)
                })
            }
            top.addView(dots, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
            page.put(top, h = dp(48))
        }
        val body = group(wide)
        page.addView(body, LinearLayout.LayoutParams(-1, -2, 1f))
        val left = group()
        val right = group()
        if (wide) {
            body.addView(left, LinearLayout.LayoutParams(0, -2, 1f))
            body.addView(right, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(32) })
        } else {
            body.put(left)
            body.put(right, 22)
        }
        val actions = if (wide) right else group().also { page.put(it, 20) }
        fun title(target: LinearLayout, heading: Int, sub: Int) {
            target.put(label(heading, if (wide) 28 else 34, ivory))
            target.put(label(sub, 16), 10)
        }
        fun image(res: Int, w: Int, h: Int) {
            left.addView(ImageView(context).apply {
                setImageResource(res)
                scaleType = ImageView.ScaleType.FIT_CENTER
            }, LinearLayout.LayoutParams(dp(w), dp(h)))
        }
        when (next) {
            Step.WELCOME -> {
                image(R.drawable.setup_wordmark, if (wide) 220 else 174, 72)
                title(right, R.string.setup_welcome, R.string.setup_intro)
                actions.put(action(R.string.setup_start, true) { show(Step.NAME) }, 16)
                actions.put(label(R.string.setup_agree, 12).apply { gravity = Gravity.CENTER }, 10)
                val links = group(true)
                links.addView(action(R.string.settings_terms) {
                    document(R.string.settings_terms, R.raw.terms_and_conditions)
                }, LinearLayout.LayoutParams(0, -2, 1f))
                links.addView(action(R.string.settings_privacy) {
                    document(R.string.settings_privacy, R.raw.privacy_policy)
                }, LinearLayout.LayoutParams(0, -2, 1f))
                actions.put(links)
            }
            Step.NAME -> {
                title(left, R.string.setup_name, R.string.setup_personal)
                val input = EditText(context).apply {
                    setSingleLine(true)
                    filters = arrayOf(InputFilter.LengthFilter(48))
                    setHint(R.string.setup_input)
                    setHintTextColor(muted)
                    setTextColor(ivory)
                    setText(draft)
                    setSelection(text.length)
                    background = box(0xff222222.toInt()).apply { cornerRadius = dp(16).toFloat() }
                    setPadding(dp(18), dp(16), dp(18), dp(16))
                    imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
                    setOnEditorActionListener { _, id, _ ->
                        if (id == EditorInfo.IME_ACTION_DONE) show(Step.ACCESS)
                        id == EditorInfo.IME_ACTION_DONE
                    }
                }
                field = input
                right.put(input)
                right.put(label(R.string.setup_hint, 13), 8)
                actions.put(action(R.string.setup_next, true) { show(Step.ACCESS) }, 16)
                actions.put(action(R.string.setup_skip) { input.text.clear(); show(Step.ACCESS) })
            }
            Step.ACCESS -> {
                image(R.drawable.setup_album, 246, if (wide) 166 else 184)
                title(right, R.string.setup_music, R.string.setup_reason)
                right.put(label(R.string.setup_local, 14, gold), 12)
                actions.put(action(R.string.setup_allow, true) {
                    if (allowed()) show(Step.SCAN) else request()
                }, 16)
                actions.put(action(R.string.setup_later) { complete() })
            }
            Step.SCAN -> {
                left.put(waveform(), h = dp(130))
                title(right, R.string.setup_finding, R.string.setup_wait)
                count = label(R.string.setup_wait, 14, gold).also { right.put(it, 16) }
                exit = action(R.string.setup_background) { complete() }.also { actions.put(it, 14) }
                scan()
            }
        }
        scrollTo(0, 0)
        if (isAttachedToWindow) {
            page.alpha = 0f
            page.animate().alpha(1f).setDuration(180).start()
        }
    }

    fun renderScan(state: LibraryState) {
        if (step != Step.SCAN || !state.hasPermission) return
        count?.text = resources.getString(R.string.setup_count, state.tracks.size)
        if (!state.hasError && (state.isLoading || state.browse.isUpdating)) return
        if (!state.hasError && state.tracks.isNotEmpty()) {
            complete()
        } else {
            stopWaves()
            count?.setText(if (state.hasError) R.string.setup_error else R.string.setup_empty)
            exit?.setText(R.string.setup_home)
        }
    }

    private fun waveform() = group(true).apply {
        listOf(18, 44, 78, 36, 90, 52, 112, 74, 48, 94, 64, 36, 58, 30, 16)
            .forEachIndexed { i, height ->
                val bar = View(context).apply { background = box(gold) }
                addView(bar, LinearLayout.LayoutParams(dp(5), dp(height)).apply { marginStart = dp(6) })
                waves.add(ObjectAnimator.ofFloat(bar, "scaleY", 0.3f, 1f).apply {
                    duration = 450L + i % 5 * 80L
                    repeatCount = android.animation.ValueAnimator.INFINITE
                    repeatMode = android.animation.ValueAnimator.REVERSE
                    start()
                })
            }
    }

    private fun stopWaves() {
        waves.forEach { it.cancel() }
        waves.clear()
    }

    override fun onDetachedFromWindow() {
        stopWaves()
        super.onDetachedFromWindow()
    }
}
