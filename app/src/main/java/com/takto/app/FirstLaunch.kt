package com.takto.app

import android.animation.ValueAnimator
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.provider.Settings
import android.text.SpannableString
import android.text.TextPaint
import android.text.method.LinkMovementMethod
import android.text.style.ClickableSpan
import android.text.style.ForegroundColorSpan
import android.util.TypedValue
import android.view.accessibility.AccessibilityNodeInfo
import kotlin.math.cos
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputFilter
import android.view.Gravity
import android.view.TouchDelegate
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.*
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.core.animation.doOnEnd
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.core.widget.TextViewCompat
import com.takto.app.library.LibraryState
import com.takto.app.library.LibraryScanStage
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
    private var scanStatus: TextView? = null
    private var displayedCount = saved?.getInt("setup.count", -1)?.takeIf { it >= 0 }
    private var savedScanProgress = saved?.getFloat("setup.progress") ?: 0f
    private var scanSettled = false
    private var exit: TextView? = null
    private val finishScan = Runnable { complete() }
    private var finishingScan = false
    private var indicator: ScanVisual? = null
    private var wave: ScanVisual? = null
    private val gold = 0xffb5a484.toInt()
    private val ivory = 0xffe5dfd0.toInt()
    private val carbon = 0xff111111.toInt()
    private val wide = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    private val metrics = resources.displayMetrics
    private val designWidth = resources.configuration.run {
        if (wide) minOf(screenWidthDp.toFloat(), screenHeightDp / .39f, 1010f)
        else minOf(screenWidthDp, 500).toFloat()
    } * metrics.density
    private fun px(percent: Float) = (designWidth * percent / 100).roundToInt()
    private fun measure(percent: Float) = designWidth * percent / 100
    private fun animationsEnabled() = if (Build.VERSION.SDK_INT >= 26) {
        ValueAnimator.areAnimatorsEnabled()
    } else {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) != 0f
    }
    private fun shape(tint: Int, radius: Float, stroke: Int? = null) = GradientDrawable().apply {
        setColor(tint)
        cornerRadius = measure(radius)
        stroke?.let { setStroke(metrics.density.roundToInt().coerceAtLeast(1), it) }
    }
    private fun column() = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private fun row() = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
    private fun label(size: Float, tint: Int, weight: Boolean = false, lines: Float = 1f) =
        TextView(context).apply {
            // Prototype sizes scale from the design width. Retain the user's font scale.
            setTextSize(TypedValue.COMPLEX_UNIT_SP, measure(size) / metrics.density)
            setTextColor(tint)
            typeface = Typeface.create("sans-serif", if (weight) Typeface.BOLD else Typeface.NORMAL)
            includeFontPadding = false
            setLineSpacing(0f, lines)
        }
    private fun LinearLayout.put(child: View, gap: Float = 0f, width: Int = -1, height: Int = -2,
                                 alignment: Int = Gravity.START) {
        addView(child, LinearLayout.LayoutParams(width, height).apply {
            topMargin = px(gap)
            gravity = alignment
        })
    }
    private fun action(id: Int, primary: Boolean = false, click: () -> Unit) =
        Button(context).apply {
            setText(id)
            isAllCaps = false
            val size = if (wide) (if (primary) 1.9f else 1.7f) else (if (primary) 4.1f else 3.7f)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, measure(size) / metrics.density)
            setTextColor(if (primary) carbon else if (wide) 0xffaaa79f.toInt() else 0xffaaa79e.toInt())
            typeface = Typeface.create("sans-serif", if (primary) Typeface.BOLD else Typeface.NORMAL)
            letterSpacing = 0f
            includeFontPadding = false
            stateListAnimator = null
            backgroundTintList = null
            background = RippleDrawable(
                ColorStateList.valueOf(if (primary) 0x22000000 else 0x22b5a484),
                if (primary) shape(gold, 50f) else null,
                shape(ivory, if (primary) 50f else 0f),
            )
            minimumWidth = 0
            minWidth = 0
            minHeight = px(if (wide) (if (primary) 6.4f else 4.5f) else (if (primary) 14f else 11f))
            minimumHeight = minHeight
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 0)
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
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or
                WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            val safeWidth = width - bars.left - bars.right
            val inset = ((safeWidth - designWidth.roundToInt()) / 2).coerceAtLeast(0)
            val top = if (wide) bars.top else maxOf(bars.top, px(12f))
            setPadding(bars.left + inset, top, bars.right + inset, maxOf(bars.bottom, ime.bottom))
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
        displayedCount?.let { out.putInt("setup.count", it) }
        indicator?.let { out.putFloat("setup.progress", it.displayedProgress) }
    }

    fun permissionResult(granted: Boolean) {
        if (step != Step.ACCESS) return
        if (granted) show(Step.SCAN) else complete()
    }

    private fun complete() {
        removeCallbacks(finishScan)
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
        val previous = step
        removeCallbacks(finishScan)
        finishingScan = false
        scanSettled = false
        if (previous != next) {
            displayedCount = null
            savedScanProgress = 0f
        }
        field?.let {
            draft = it.text.toString()
            (context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
                .hideSoftInputFromWindow(it.windowToken, 0)
            it.clearFocus()
        }
        field = null
        count = null
        scanStatus = null
        exit = null
        wave = null
        indicator = null
        removeAllViews()
        step = next

        val page = FrameLayout(context).apply {
            isFocusableInTouchMode = true
            descendantFocusability = FOCUS_BEFORE_DESCENDANTS
        }
        addView(page, LayoutParams(-1, -2))
        val layout = column()
        page.addView(layout, FrameLayout.LayoutParams(-1, -1))
        val left: LinearLayout
        val right: LinearLayout
        val actions: LinearLayout

        if (wide) {
            layout.setPadding(px(6f), px(2.2f), px(6f), px(2.4f))
            val body = row()
            layout.addView(body, LinearLayout.LayoutParams(-1, -2, 1f))
            left = column().apply { gravity = Gravity.CENTER }
            right = column().apply { gravity = Gravity.CENTER_VERTICAL }
            body.addView(left, LinearLayout.LayoutParams(0, -2, 46f))
            body.addView(right, LinearLayout.LayoutParams(0, -2, 48f).apply {
                marginStart = px(5.28f)
            })
            if (next != Step.SCAN) {
                val navigation = FrameLayout(context)
                layout.put(navigation, height = px(1.5f))
                navigation.addView(StepDots(previous, next), FrameLayout.LayoutParams(-2, -2, Gravity.START or Gravity.CENTER_VERTICAL)
                    .apply { leftMargin = px(20.24f) - px(2.8f) })
                if (next != Step.WELCOME) {
                    val backView = backButton()
                    page.addView(backView, FrameLayout.LayoutParams(px(4.6f), px(4.6f)).apply {
                        leftMargin = px(5f)
                        topMargin = px(2.7f)
                    })
                    expandBackTarget(page, backView)
                }
            }
            actions = right
        } else {
            layout.setPadding(px(7.2f), 0, px(7.2f), px(5.5f))
            if (next != Step.SCAN) {
                val top = FrameLayout(context)
                layout.put(top, height = px(12f))
                if (next != Step.WELCOME) {
                    val backView = backButton()
                    top.addView(backView, FrameLayout.LayoutParams(px(10f), px(10f), Gravity.CENTER_VERTICAL))
                    expandBackTarget(page, backView)
                }
                top.addView(StepDots(previous, next), FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
            }
            left = column().apply {
                gravity = when (next) {
                    Step.NAME -> Gravity.TOP
                    Step.SCAN -> Gravity.CENTER
                    else -> Gravity.CENTER_VERTICAL
                }
                setPadding(0, px(if (next == Step.NAME) 30f else 0f), 0, px(if (next == Step.WELCOME) 4f else 0f))
            }
            layout.addView(left, LinearLayout.LayoutParams(-1, -2, 1f))
            right = left
            actions = column()
            layout.put(actions)
        }

        when (next) {
            Step.WELCOME -> {
                val width = if (wide) 27f else 47f
                left.put(image(R.drawable.setup_wordmark), width = px(width), height = px(width * 90 / 280),
                    alignment = if (wide) Gravity.CENTER_HORIZONTAL else Gravity.START)
                title(right, R.string.setup_welcome, R.string.setup_intro, top = if (wide) 0f else 8f)
                actions.put(action(R.string.setup_start, true) { show(Step.NAME) }, if (wide) 3f else 0f)
                actions.put(legal(), if (wide) 1.4f else 4.5f)
            }
            Step.NAME -> {
                if (wide) left.setPadding(px(3f), 0, 0, 0)
                title(left, R.string.setup_name, R.string.setup_personal)
                right.put(nameInput(), if (wide) 0f else 10f)
                val hint = label(if (wide) 1.45f else 3.3f, if (wide) 0xff85827b.toInt() else 0xff88857c.toInt(),
                    lines = if (wide) 1.4f else 1.5f).apply {
                    setText(R.string.setup_hint)
                    val margin = px(if (wide) .6f else 1f)
                    setPadding(margin, 0, margin, if (wide) 0 else px(3f))
                }
                right.put(hint, if (wide) 1.2f else 3f)
                actions.put(action(R.string.setup_next, true) { show(Step.ACCESS) }, if (wide) 3f else 0f)
                actions.put(action(R.string.setup_skip) {
                    field?.text?.clear()
                    show(Step.ACCESS)
                }, if (wide) .6f else 2.5f)
            }
            Step.ACCESS -> {
                val artWidth = if (wide) 34f else 78f
                left.put(image(R.drawable.setup_album), width = px(artWidth),
                    height = px(if (wide) artWidth * 195 / 270 else 58f), alignment = Gravity.CENTER_HORIZONTAL)
                title(right, R.string.setup_music, R.string.setup_reason, top = if (wide) 0f else 7f)
                right.put(privacy(), if (wide) 1.6f else 5f)
                actions.put(action(R.string.setup_allow, true) {
                    if (allowed()) show(Step.SCAN) else request()
                }, if (wide) 2.5f else 0f)
                actions.put(action(R.string.setup_later) { complete() }, if (wide) .6f else 2.5f)
            }
            Step.SCAN -> {
                wave = ScanVisual(true).also {
                    left.put(it, height = px(if (wide) 20f else 34f))
                }
                scanStatus = title(right, if (wide) R.string.setup_finding_wide else R.string.setup_finding,
                    R.string.setup_wait, top = if (wide) 0f else 7f)
                indicator = ScanVisual(false, savedScanProgress).also {
                    right.put(it, if (wide) 3f else 5f, if (wide) -1 else px(66f),
                        px(if (wide) .4f else .8f).coerceAtLeast(1), Gravity.CENTER_HORIZONTAL)
                }
                count = label(if (wide) 1.7f else 3.7f, gold).apply {
                    text = displayedCount?.let { resources.getQuantityString(R.plurals.setup_count, it, it) }
                        ?: context.getString(R.string.setup_searching)
                    if (!wide) gravity = Gravity.CENTER
                    accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
                }.also { right.put(it, if (wide) 1.4f else 8f) }
                exit = action(if (wide) R.string.setup_background_wide else R.string.setup_background) {
                    complete()
                }.apply {
                    if (wide) gravity = Gravity.START or Gravity.CENTER_VERTICAL
                }.also { actions.put(it, if (wide) 1f else 0f) }
                scan()
            }
        }
        page.requestFocus()
        scrollTo(0, 0)
    }

    private fun title(target: LinearLayout, heading: Int, sub: Int, top: Float = 0f): TextView {
        val size = if (wide) (if (step == Step.NAME) 4.3f else 4.1f) else when (step) {
            Step.WELCOME -> 9.1f
            Step.SCAN -> 7.2f
            else -> 8.5f
        }
        val center = !wide && step == Step.SCAN
        val title = label(size, ivory, weight = true).apply {
            val caption = getContext().getString(heading)
            text = SpannableString(caption).apply {
                setSpan(ForegroundColorSpan(gold), length - 1, length, 0)
            }
            letterSpacing = (if (wide) -.18f else -.4f) / size
            textScaleX = .96f
            TextViewCompat.setLineHeight(this, (textSize * if (wide) 1.1f else 1.12f).roundToInt())
            if (center) gravity = Gravity.CENTER
            ViewCompat.setAccessibilityHeading(this, true)
        }
        target.put(title, top)
        val description = label(if (wide) 1.85f else 4f, if (wide) 0xffaaa79f.toInt() else 0xffa6a39a.toInt()).apply {
            setText(sub)
            textScaleX = .93f
            TextViewCompat.setLineHeight(this, (textSize * if (wide) 1.5f else 1.55f).roundToInt())
            if (center) gravity = Gravity.CENTER
            maxWidth = when {
                wide && step == Step.NAME -> px(32f)
                !wide && step == Step.WELCOME -> px(72f)
                !wide && step == Step.SCAN -> px(73f)
                !wide -> px(81f)
                else -> Int.MAX_VALUE
            }
        }
        target.put(description, if (wide) 1.6f else 4f, width = -2,
            alignment = if (center) Gravity.CENTER_HORIZONTAL else Gravity.START)
        return description
    }

    private fun legal() = label(if (wide) 1.4f else 3f, if (wide) 0xff85817a.toInt() else 0xff88867f.toInt()).apply {
        gravity = Gravity.CENTER
        TextViewCompat.setLineHeight(this, (textSize * if (wide) 1.55f else 1.6f).roundToInt())
        val terms = context.getString(R.string.settings_terms)
        val privacy = context.getString(R.string.settings_privacy)
        val caption = context.getString(R.string.setup_legal, terms, privacy)
        text = SpannableString(caption).apply {
            fun link(name: String, title: Int, raw: Int) {
                val start = caption.indexOf(name)
                if (start < 0) return
                setSpan(object : ClickableSpan() {
                    override fun onClick(widget: View) = document(title, raw)
                    override fun updateDrawState(ds: TextPaint) {
                        ds.color = gold
                        ds.isUnderlineText = true
                    }
                }, start, start + name.length, 0)
            }
            link(terms, R.string.settings_terms, R.raw.terms_and_conditions)
            link(privacy, R.string.settings_privacy, R.raw.privacy_policy)
        }
        movementMethod = LinkMovementMethod.getInstance()
    }

    private fun image(res: Int) = ImageView(context).apply {
        setImageResource(res)
        scaleType = ImageView.ScaleType.FIT_CENTER
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private fun backButton() = ImageButton(context).apply {
        val inset = px(if (wide) 1f else 2.5f)
        setPadding(inset, inset, inset, inset)
        setImageResource(R.drawable.setup_back)
        scaleType = ImageView.ScaleType.FIT_CENTER
        background = RippleDrawable(ColorStateList.valueOf(0x22e5dfd0),
            shape(if (wide) 0xff222222.toInt() else 0xff202020.toInt(), 50f), null)
        contentDescription = context.getString(R.string.setup_back)
        setOnClickListener { back.handleOnBackPressed() }
    }

    private fun expandBackTarget(page: FrameLayout, button: ImageButton) {
        button.addOnLayoutChangeListener { view, _, _, _, _, _, _, _, _ ->
            val bounds = Rect(0, 0, view.width, view.height)
            page.offsetDescendantRectToMyCoords(view, bounds)
            val minSize = (48 * metrics.density).roundToInt()
            val extra = (minSize - view.width).coerceAtLeast(0) / 2
            bounds.inset(-extra, -extra)
            page.touchDelegate = TouchDelegate(bounds, view)
        }
    }

    private inner class StepDots(private val previous: Step, private val current: Step) : View(context) {
        private val size = px(if (wide) .8f else 1.6f)
        private val pill = px(if (wide) 2.6f else 5f)
        private val gap = px(if (wide) .7f else 1.5f)
        private val inactive = if (wide) 0xff3c3c3c.toInt() else 0xff393939.toInt()
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var progress = 1f
        private var animation: ValueAnimator? = null

        init {
            contentDescription = context.getString(R.string.setup_step, current.ordinal + 1)
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            setMeasuredDimension(pill + 2 * (size + gap), size)
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            if (previous == current || previous == Step.SCAN || !animationsEnabled()) return
            progress = 0f
            animation = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 260L
                interpolator = android.view.animation.DecelerateInterpolator()
                addUpdateListener {
                    progress = it.animatedFraction
                    invalidate()
                }
                start()
            }
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            var left = 0f
            val radius = size / 2f
            repeat(3) { index ->
                val active = when {
                    index == current.ordinal -> progress
                    index == previous.ordinal -> 1f - progress
                    else -> 0f
                }
                val width = size + (pill - size) * active
                paint.color = ColorUtils.blendARGB(inactive, gold, active)
                canvas.drawRoundRect(left, 0f, left + width, size.toFloat(), radius, radius, paint)
                left += width + gap
            }
        }

        override fun onDetachedFromWindow() {
            animation?.cancel()
            animation = null
            progress = 1f
            super.onDetachedFromWindow()
        }
    }

    private fun nameInput() = column().apply container@{
        val horizontal = px(if (wide) 2.3f else 5f)
        val vertical = px(if (wide) 1.7f else 4f)
        setPadding(horizontal, vertical, horizontal, vertical)
        fun border(focused: Boolean) = shape(0xff1e1e1e.toInt(), if (wide) 2.3f else 5f,
            if (focused) gold else if (wide) 0xff393939.toInt() else 0xff3b3935.toInt())
        background = border(false)
        val input = EditText(context).apply {
            id = View.generateViewId()
            setSingleLine(true)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_WORDS
            filters = arrayOf(InputFilter.LengthFilter(48))
            setHint(R.string.setup_placeholder)
            setHintTextColor(if (wide) 0xff77736c.toInt() else 0xff76736b.toInt())
            setTextColor(ivory)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, measure(if (wide) 2.4f else 5f) / metrics.density)
            includeFontPadding = false
            background = null
            setPadding(0, 0, 0, 0)
            setText(draft)
            setSelection(text.length)
            if (Build.VERSION.SDK_INT >= 29) {
                textCursorDrawable = textCursorDrawable?.mutate()?.apply { setTint(gold) }
            }
            imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            setOnEditorActionListener { _, id, _ ->
                if (id == EditorInfo.IME_ACTION_DONE) show(Step.ACCESS)
                id == EditorInfo.IME_ACTION_DONE
            }
            setOnFocusChangeListener { _, focused -> this@container.background = border(focused) }
        }
        field = input
        put(label(if (wide) 1.5f else 3.2f, gold).apply {
            setText(R.string.setup_input)
            labelFor = input.id
            setOnClickListener {
                input.requestFocus()
                (context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
                    .showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)
            }
        })
        put(input, if (wide) .8f else 2f)
    }

    private fun privacy() = row().apply {
        val size = px(if (wide) 2f else 4.7f)
        addView(image(R.drawable.setup_lock), LinearLayout.LayoutParams(size, size))
        addView(label(if (wide) 1.55f else 3.4f, gold).apply { setText(R.string.setup_local) },
            LinearLayout.LayoutParams(-2, -2).apply { marginStart = px(if (wide) .9f else 2f) })
    }

    fun renderScan(state: LibraryState) {
        if (step != Step.SCAN || !state.hasPermission) return
        if (state.hasError) {
            displayedCount = null
            showScanError()
            return
        }

        val progress = state.scanProgress ?: return
        val stage = progress.stage
        scanSettled = stage == LibraryScanStage.COMPLETE
        if (finishingScan && (!scanSettled || displayedCount != progress.foundTracks)) {
            removeCallbacks(finishScan)
            finishingScan = false
        }
        if (finishingScan) return
        wave?.resume()

        val status = when (stage) {
            LibraryScanStage.DISCOVERY -> R.string.setup_discovering
            LibraryScanStage.METADATA -> R.string.setup_reading_tracks
            LibraryScanStage.PERSISTENCE -> R.string.setup_saving_library
            LibraryScanStage.INDEXING, LibraryScanStage.COMPLETE -> R.string.setup_indexing_library
        }
        val caption = context.getString(status)
        scanStatus?.let { if (it.text != caption) it.text = caption }
        if (stage == LibraryScanStage.DISCOVERY && progress.foundTracks == 0) {
            displayedCount = null
            count?.let {
                val searching = context.getString(R.string.setup_searching)
                if (it.text != searching) it.text = searching
            }
        } else if (displayedCount != progress.foundTracks) {
            exit?.setText(if (wide) R.string.setup_background_wide else R.string.setup_background)
            updateDisplayedCount(progress.foundTracks)
        }
        indicator?.setProgress(progress.fraction)
        finishWhenScanSettles()
    }

    private fun showScanError() {
        removeCallbacks(finishScan)
        finishingScan = false
        scanSettled = false
        wave?.finish()
        indicator?.finish()
        count?.setText(R.string.setup_error)
        exit?.setText(R.string.setup_home)
    }

    private fun updateDisplayedCount(total: Int) {
        if (total == displayedCount) return
        displayedCount = total
        count?.text = resources.getQuantityString(R.plurals.setup_count, total, total)
    }

    private fun finishWhenScanSettles() {
        if (!scanSettled || finishingScan || displayedCount == null ||
            indicator?.displayedProgress != 1f) return
        finishingScan = true
        wave?.finish()
        scanStatus?.setText(R.string.setup_library_ready)
        if (displayedCount == 0) {
            count?.setText(R.string.setup_empty)
            exit?.setText(R.string.setup_home)
        } else {
            postDelayed(finishScan, 550L)
        }
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(finishScan)
        finishingScan = false
        super.onDetachedFromWindow()
    }

    private inner class ScanVisual(private val waveform: Boolean, initialProgress: Float = 0f) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val heights = intArrayOf(6, 12, 20, 11, 24, 15, 30, 23, 12, 26, 18, 10, 17, 9, 5)
        private val pulse = if (wide) 1200L else 1300L
        private var elapsed = 0f
        private var finished = false
        private var animator: ValueAnimator? = null
        private var targetProgress: Float? = null
        private var progressAnimation: ValueAnimator? = null
        var displayedProgress = initialProgress
            private set

        init {
            importantForAccessibility = if (waveform) IMPORTANT_FOR_ACCESSIBILITY_NO else IMPORTANT_FOR_ACCESSIBILITY_YES
        }

        override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(info)
            if (!waveform) {
                info.className = ProgressBar::class.java.name
                info.contentDescription = context.getString(R.string.setup_scan_progress)
                targetProgress?.takeUnless { finished }?.let { progress ->
                    AccessibilityNodeInfoCompat.wrap(info).rangeInfo = AccessibilityNodeInfoCompat.RangeInfoCompat(
                        AccessibilityNodeInfoCompat.RangeInfoCompat.RANGE_TYPE_PERCENT, 0f, 1f, progress,
                    )
                }
            }
        }

        override fun onWindowVisibilityChanged(visibility: Int) {
            super.onWindowVisibilityChanged(visibility)
            updateAnimation()
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            updateAnimation()
        }

        override fun onDetachedFromWindow() {
            animator?.cancel()
            animator = null
            cancelProgressAnimation()
            super.onDetachedFromWindow()
        }

        fun finish() {
            finished = true
            cancelProgressAnimation()
            updateAnimation()
            invalidate()
        }

        fun resume() {
            if (!finished) return
            finished = false
            updateAnimation()
            invalidate()
        }

        fun setProgress(value: Float?) {
            if (!finished && value == targetProgress) return
            finished = false
            cancelProgressAnimation()
            targetProgress = value
            updateAnimation()
            if (value == null || !animationsEnabled() || value == displayedProgress) {
                displayedProgress = value ?: 0f
                invalidate()
                return
            }
            progressAnimation = ValueAnimator.ofFloat(displayedProgress, value).apply {
                duration = if (value == 1f) 620L else 250L
                interpolator = android.view.animation.DecelerateInterpolator()
                addUpdateListener {
                    displayedProgress = it.animatedValue as Float
                    invalidate()
                }
                doOnEnd {
                    progressAnimation = null
                    displayedProgress = value
                    finishWhenScanSettles()
                }
            }
            progressAnimation?.start()
        }

        private fun cancelProgressAnimation() {
            progressAnimation?.removeAllListeners()
            progressAnimation?.cancel()
            progressAnimation = null
        }

        private fun updateAnimation() {
            if (finished || (!waveform && targetProgress != null) || !isAttachedToWindow ||
                windowVisibility != VISIBLE || !animationsEnabled()) {
                animator?.cancel()
                animator = null
            } else if (animator == null) {
                val cycle = if (waveform) pulse * 2 else 1500L
                animator = ValueAnimator.ofFloat(0f, cycle.toFloat()).apply {
                    duration = cycle
                    repeatCount = ValueAnimator.INFINITE
                    interpolator = android.view.animation.LinearInterpolator()
                    addUpdateListener {
                        elapsed = it.animatedValue as Float
                        invalidate()
                    }
                    start()
                }
            }
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (waveform) {
                val bar = measure(if (wide) .72f else 1.5f)
                val gap = measure(if (wide) .85f else 1.6f)
                val start = (width - heights.size * bar - (heights.size - 1) * gap) / 2
                heights.forEachIndexed { index, size ->
                    val phase = (elapsed + index * 230f) / pulse
                    val scale = if (animator == null) 1f else ((1 - cos(Math.PI * phase)) / 2).toFloat()
                    val half = measure(size * if (wide) .57f else 1f) * (.3f + .7f * scale) / 2
                    val left = start + index * (bar + gap)
                    paint.color = gold
                    paint.alpha = (255 * (.45f + .55f * scale)).roundToInt()
                    canvas.drawRoundRect(left, height / 2f - half, left + bar, height / 2f + half,
                        bar / 2, bar / 2, paint)
                }
            } else {
                val radius = height / 2f
                paint.color = if (wide) 0xff323232.toInt() else 0xff2f2f2f.toInt()
                canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), radius, radius, paint)
                if (finished) return
                if (targetProgress != null) {
                    paint.color = gold
                    canvas.drawRoundRect(0f, 0f, width * displayedProgress, height.toFloat(), radius, radius, paint)
                    return
                }
                val length = width * .27f
                val left = if (animator == null) (width - length) / 2
                else (width + length) * elapsed / 1500f - length
                paint.color = gold
                canvas.drawRoundRect(left.coerceAtLeast(0f), 0f, (left + length).coerceAtMost(width.toFloat()),
                    height.toFloat(), radius, radius, paint)
            }
        }
    }
}
