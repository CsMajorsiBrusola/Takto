package com.takto.app.ui.settings

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextPaint
import android.text.method.LinkMovementMethod
import android.text.style.ClickableSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.EditText
import android.widget.PopupMenu
import android.widget.SeekBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AlertDialog
import com.takto.app.ui.TaktoSwitch
import androidx.core.graphics.ColorUtils
import androidx.core.view.isVisible
import androidx.core.widget.TextViewCompat
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.Player
import com.takto.app.BuildConfig
import com.takto.app.R
import com.takto.app.TaktoPortraitSeekBar
import com.takto.app.databinding.SearchInputBinding
import com.takto.app.library.CollapsibleHeader
import com.takto.app.library.LocalMusicPreferences
import com.takto.app.playback.BuiltInEqualizerPresets
import com.takto.app.playback.EqualizerPreset
import com.takto.app.playback.PlaybackConnection
import com.takto.app.playback.PlaybackPreferences
import com.takto.app.playback.PlaybackPreferencesStore
import com.takto.app.playback.PlaybackState
import com.takto.app.ui.personalization.PreferredNameDialog
import com.takto.app.ui.pillAnimationsEnabled
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt
import androidx.core.graphics.drawable.toDrawable
import androidx.core.view.isNotEmpty
import androidx.core.net.toUri
import androidx.core.view.isEmpty

internal class SettingsPage(
    context: Context,
    private val appearance: View,
    private val refresh: () -> Unit,
    private val fullRescan: () -> Unit,
    private val rebuildLibrary: () -> Unit,
    private val musicFolders: suspend () -> List<String>,
    private val loadLocalPreferences: () -> LocalMusicPreferences,
    private val saveFolderExclusions: (Set<String>) -> Unit,
    private val saveLocalPreference: (LocalMusicPreferences) -> Unit,
    private val hasPermission: () -> Boolean,
    private val playback: PlaybackConnection,
    saved: Bundle?,
) : FrameLayout(context) {
    private companion object {
        const val PRESET_EDIT = 1
        const val PRESET_RENAME = 2
        const val PRESET_DUPLICATE = 3
        const val PRESET_DELETE = 4
    }

    private enum class Page(val title: Int, val icon: Int) {
        PLAYBACK(R.string.settings_playback, R.drawable.ic_player_next),
        EQUALIZER(R.string.settings_equalizer, R.drawable.ic_player_sound),
        PRESETS(R.string.equalizer_presets, R.drawable.ic_playlist_music),
        LOCAL(R.string.settings_local_music, R.drawable.ic_settings_music),
        APPEARANCE(R.string.settings_appearance, R.drawable.ic_settings_palette),
        ABOUT(R.string.settings_about, R.drawable.ic_settings_info),
        GUIDE(R.string.settings_getting_started, R.drawable.ic_settings_book),
        PRIVACY(R.string.settings_privacy, R.drawable.ic_settings_shield),
        TERMS(R.string.settings_terms, R.drawable.ic_settings_document),
        LICENSES(R.string.settings_licenses, R.drawable.ic_settings_code),
        CREDITS(R.string.settings_credits, R.drawable.ic_settings_info),
    }

    private enum class LicenseDocument(val title: Int, val resource: Int) {
        APACHE_2_0(R.string.settings_apache, R.raw.settings_apache_license),
    }

    private data class Option(val page: Page, val title: Int, val anchor: Int)

    private val groups = listOf(
        R.string.settings_music to listOf(Page.PLAYBACK, Page.LOCAL),
        R.string.settings_personalization to listOf(Page.APPEARANCE),
        R.string.settings_legal to listOf(Page.ABOUT, Page.GUIDE, Page.PRIVACY, Page.TERMS, Page.LICENSES),
    )
    private val options = listOf(
        Option(Page.PLAYBACK, R.string.settings_session, R.id.settings_session_row),
        Option(Page.PLAYBACK, R.string.settings_shuffle, R.id.settings_shuffle_row),
        Option(Page.PLAYBACK, R.string.settings_repeat, R.id.settings_repeat_row),
        Option(Page.PLAYBACK, R.string.settings_equalizer, R.id.settings_equalizer_row),
        Option(Page.PLAYBACK, R.string.settings_skip_silence, R.id.settings_skip_silence_row),
        Option(Page.PLAYBACK, R.string.settings_fade_duration, R.id.settings_fade_duration_row),
        Option(Page.PLAYBACK, R.string.settings_shuffle_reset, R.id.settings_shuffle_reset_row),
        Option(Page.PLAYBACK, R.string.settings_play_next_album, R.id.settings_play_next_album_row),
        Option(Page.PLAYBACK, R.string.settings_fade_out_duration, R.id.settings_fade_out_duration_row),
        Option(Page.LOCAL, R.string.settings_refresh, R.id.settings_refresh_row),
        Option(Page.LOCAL, R.string.settings_music_access, R.id.settings_music_access_row),
        Option(Page.APPEARANCE, R.string.appearance_theme, R.id.appearance_theme_light),
        Option(Page.APPEARANCE, R.string.appearance_player_style, R.id.appearance_player_classic),
        Option(Page.APPEARANCE, R.string.appearance_background, R.id.background_carbon),
        Option(Page.APPEARANCE, R.string.appearance_display, R.id.appearance_keep_screen_on),
        Option(Page.APPEARANCE, R.string.library_appearance_carbon, R.id.background_carbon),
        Option(Page.APPEARANCE, R.string.library_appearance_dominant, R.id.background_dominant),
        Option(Page.APPEARANCE, R.string.library_appearance_gradient, R.id.background_gradient),
        Option(Page.APPEARANCE, R.string.library_appearance_intensity, R.id.background_intensity),
        Option(Page.APPEARANCE, R.string.library_appearance_reset, R.id.restore_appearance),
    )
    private val ivory = context.getColor(R.color.takto_portrait_primary)
    private val champagne = context.getColor(R.color.player_champagne)
    private val secondary = context.getColor(R.color.takto_portrait_secondary)
    private val playbackPreferences = PlaybackPreferencesStore(context)
    private var page = Page.entries.firstOrNull { it.name == saved?.getString("settings.page") }
    private var licenseDocument = LicenseDocument.entries.firstOrNull {
        it.name == saved?.getString("settings.licenseDocument")
    }
    private var query = saved?.getString("settings.query").orEmpty()
    private var rootPosition = saved?.getInt("settings.rootPosition") ?: 0
    private var equalizerScrollPosition = saved?.getInt("settings.equalizerPosition") ?: 0
    private var editingPresetId = saved?.getString("settings.equalizerEditingPreset")
    private var equalizerFooter: View? = null
    private var clearance = 0
    private var keyboardOverlap = 0
    private var topInset = 0
    private var header: LinearLayout? = null
    private var headerCollapse: CollapsibleHeader? = null
    private var scroll: ScrollView? = null
    private val appearanceContentBottomPadding = (appearance as ScrollView).getChildAt(0)?.paddingBottom ?: 0
    private var permissionStatus: TextView? = null
    private var shuffleStatus: TextView? = null
    private var repeatStatus: TextView? = null
    private var shuffleToggle: TaktoSwitch? = null
    private var repeatToggle: TaktoSwitch? = null
    private var renderingPlayback = false
    private var results: LinearLayout? = null
    private var screen: FrameLayout? = null
    private var widthForLayout = 0
    private val landscape get() = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    init {
        isFocusableInTouchMode = true
        rebuild()
        scrollTo(saved?.getInt("settings.position") ?: 0)
    }

    fun show(visible: Boolean) {
        if (!visible && isVisible) hideKeyboard()
        isVisible = visible
        if (visible) refreshPermission()
    }

    fun back(): Boolean {
        if (licenseDocument != null) {
            licenseDocument = null
            rebuild(animate = true)
            return true
        }
        if (page == null && query.isEmpty()) return false
        hideKeyboard()
        if (page == Page.PRESETS) {
            page = Page.EQUALIZER
        } else if (page == null) {
            query = ""
            rootPosition = 0
        } else {
            if (page == Page.EQUALIZER) editingPresetId = null
            page = null
            licenseDocument = null
        }
        rebuild(animate = true)
        scrollTo(if (page == Page.EQUALIZER) equalizerScrollPosition else rootPosition)
        return true
    }

    fun save(out: Bundle) {
        out.putString("settings.page", page?.name)
        out.putString("settings.licenseDocument", licenseDocument?.name)
        out.putString("settings.query", query)
        out.putInt("settings.position", scroll?.scrollY ?: 0)
        out.putInt("settings.rootPosition", rootPosition)
        out.putInt("settings.equalizerPosition", equalizerScrollPosition)
        out.putString("settings.equalizerEditingPreset", editingPresetId)
    }

    fun refreshPermission() {
        permissionStatus?.setText(if (hasPermission()) R.string.settings_music_allowed else R.string.settings_music_denied)
    }

    fun renderPlayback(state: PlaybackState) {
        renderingPlayback = true
        try {
            shuffleStatus?.setText(if (state.shuffleEnabled) R.string.settings_on else R.string.settings_off)
            repeatStatus?.setText(when (state.repeatMode) {
                Player.REPEAT_MODE_ONE -> R.string.settings_repeat_one
                Player.REPEAT_MODE_ALL -> R.string.settings_repeat_all
                else -> R.string.settings_off
            })
            shuffleToggle?.isChecked = state.shuffleEnabled
            repeatToggle?.isChecked = state.repeatMode != Player.REPEAT_MODE_OFF
            updatePlaybackRow(R.id.settings_shuffle_row, state.canShuffle, shuffleToggle)
            updatePlaybackRow(R.id.settings_repeat_row, state.canRepeat, repeatToggle)
        } finally {
            renderingPlayback = false
        }
    }

    private fun updatePlaybackRow(id: Int, enabled: Boolean, toggle: TaktoSwitch? = null) {
        findViewById<View>(id)?.apply {
            isEnabled = enabled
            alpha = if (enabled) 1f else 0.55f
        }
        toggle?.apply {
            isEnabled = enabled
            isClickable = enabled
            isFocusable = enabled
        }
    }

    fun setFooterClearance(pixels: Int) {
        if (clearance == pixels) return
        clearance = pixels
        applyBottomPadding()
    }

    fun setKeyboardOverlap(pixels: Int) {
        if (keyboardOverlap == pixels) return
        keyboardOverlap = pixels
        applyBottomPadding()
    }

    fun setTopInset(inset: Int) {
        if (topInset == inset) return
        topInset = inset
        header?.setPadding(0, inset, 0, 0)
        header?.let { heading ->
            headerCollapse?.setHeight((heading.measuredHeight - inset).coerceAtLeast(0), inset)
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val availableWidth = MeasureSpec.getSize(widthMeasureSpec)
        if (availableWidth != widthForLayout) {
            val wasWide = useSettingsColumns
            widthForLayout = availableWidth
            // Build the responsive rows before their parent measures them.
            if (page == null && wasWide != useSettingsColumns) drawResults()
            else if (page == Page.PLAYBACK && wasWide != useSettingsColumns) {
                val position = scroll?.scrollY ?: 0
                rebuild()
                scrollTo(position)
            }
            applyContentWidth()
        }
        val heading = header
        val frame = screen
        if (heading != null && frame != null) {
            val frameWidth = frame.layoutParams.width.takeIf { it >= 0 } ?: availableWidth
            heading.measure(MeasureSpec.makeMeasureSpec(frameWidth, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            scroll?.let {
                if (it.paddingTop != heading.measuredHeight) {
                    it.setPadding(0, heading.measuredHeight, 0, it.paddingBottom)
                }
            }
            headerCollapse?.setHeight((heading.measuredHeight - topInset).coerceAtLeast(0), topInset)
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    private val useSettingsColumns get() = landscape && widthForLayout >= dp(640)

    private fun open(destination: Page, anchor: Int = 0) {
        if (page == null) rootPosition = scroll?.scrollY ?: 0
        if (page == Page.EQUALIZER) equalizerScrollPosition = scroll?.scrollY ?: 0
        hideKeyboard()
        page = destination
        licenseDocument = null
        rebuild(animate = true)
        if (anchor != 0) {
            scroll?.findViewById<View>(anchor)?.let { target ->
                target.post {
                    target.requestRectangleOnScreen(android.graphics.Rect(0, 0, target.width, target.height), false)
                }
            }
        }
    }

    private fun rebuild(animate: Boolean = false) {
        scroll?.setOnScrollChangeListener(null as OnScrollChangeListener?)
        headerCollapse?.reset()
        (appearance.parent as? ViewGroup)?.removeView(appearance)
        removeAllViews()
        equalizerFooter = null
        permissionStatus = null
        shuffleStatus = null
        repeatStatus = null
        shuffleToggle = null
        repeatToggle = null
        results = null
        val frame = FrameLayout(context)
        screen = frame
        addView(frame, LayoutParams(-1, -1))
        val heading = column().apply {
            setPadding(0, topInset, 0, 0)
        }
        header = heading
        headerCollapse = CollapsibleHeader(heading)
        val selected = page
        val title = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(4), dp(16), dp(4))
        }
        if (selected != null) {
            title.addView(icon(R.drawable.ic_library_track_back).apply {
                setPadding(dp(12), dp(12), dp(12), dp(12))
                contentDescription = context.getString(
                    if (licenseDocument != null) R.string.settings_back_to_licenses else R.string.settings_back,
                )
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
                background = ripple()
                isFocusable = true
                setOnClickListener { back() }
            }, LinearLayout.LayoutParams(dp(48), dp(48)))
        }
        val legalPage = selected == Page.PRIVACY || selected == Page.TERMS
        val titleResource = licenseDocument?.title ?: selected?.title ?: R.string.nav_settings
        title.addView(label(titleResource, if (legalPage) 20f else 28f).apply {
            typeface = if (legalPage) Typeface.create("sans-serif-medium", Typeface.NORMAL)
            else Typeface.create("sans-serif", Typeface.BOLD)
            if (android.os.Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true
        }, LinearLayout.LayoutParams(0, -2, 1f))
        if (selected == Page.PRESETS) {
            title.addView(icon(R.drawable.ic_playlist_plus).apply {
                contentDescription = context.getString(R.string.equalizer_add_preset)
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
                background = ripple()
                isFocusable = true
                setOnClickListener { saveCurrentAsPreset(remainOnPresetPage = true) }
            }, LinearLayout.LayoutParams(dp(48), dp(48)))
        }
        heading.addView(title)

        if (selected == null) heading.addView(searchField(heading), LinearLayout.LayoutParams(-1, dp(48)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            setMargins(dp(16), dp(4), dp(16), dp(12))
        })

        val scroller = if (selected == Page.APPEARANCE) appearance as ScrollView else ScrollView(context)
        scroll = scroller
        scroller.isFillViewport = true
        scroller.isSmoothScrollingEnabled = true
        scroller.isVerticalScrollBarEnabled = false
        scroller.clipToPadding = false
        scroller.setOnScrollChangeListener { _, _, scrollY, _, oldScrollY ->
            val collapse = headerCollapse ?: return@setOnScrollChangeListener
            if (scrollY <= 0) {
                collapse.onScroll(0, true)
            } else {
                collapse.onScroll(scrollY - oldScrollY, false)
            }
        }
        frame.addView(scroller, LayoutParams(-1, -1))
        if (selected != Page.APPEARANCE) {
            frame.addView(appearance, LayoutParams(0, 0))
            appearance.isVisible = false
            val content = column().apply {
                setPadding(
                    if (selected == Page.PRIVACY || selected == Page.TERMS) 0 else dp(16),
                    dp(4),
                    if (selected == Page.PRIVACY || selected == Page.TERMS) 0 else dp(16),
                    0,
                )
            }
            scroller.addView(content,
                LayoutParams(-1, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL)
            )
            if (selected == Page.PRIVACY || selected == Page.TERMS) {
                content.addView(legalDocument(
                    if (selected == Page.PRIVACY) R.raw.privacy_policy else R.raw.terms_and_conditions,
                ))
            } else when (selected) {
                null -> {
                    results = content
                    drawResults()
                }
                else -> fillSubpage(content, selected)
            }
        } else {
            appearance.isVisible = true
        }
        equalizerFooter?.let { footer ->
            frame.addView(footer, LayoutParams(-1, dp(57), Gravity.BOTTOM))
        }
        frame.addView(heading, LayoutParams(-1, -2, Gravity.TOP))
        applyContentWidth()
        applyBottomPadding()
        refreshPermission()
        renderPlayback(playback.state.value)
        if (animate && pillAnimationsEnabled()) {
            frame.alpha = 0f
            frame.translationY = dp(6).toFloat()
            frame.animate().alpha(1f).translationY(0f)
                .setDuration(ViewConfiguration.getTapTimeout().toLong() + 90).start()
        }
    }

    private fun searchField(parent: LinearLayout): View {
        val input = SearchInputBinding.inflate(LayoutInflater.from(context), parent, false)
        input.query.apply {
            setHint(R.string.settings_search_hint)
            imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI or
                    EditorInfo.IME_FLAG_NO_FULLSCREEN
            setText(query)
            setSelection(length())
            doAfterTextChanged {
                query = it.toString()
                input.clear.isVisible = query.isNotEmpty()
                drawResults()
                scroll?.scrollTo(0, 0)
            }
        }
        input.clear.isVisible = query.isNotEmpty()
        input.clear.setOnClickListener { input.query.text.clear() }
        return input.root
    }

    private fun drawResults() {
        val content = results ?: return
        content.removeAllViews()
        val words = query.trim().split(Regex("\\s+")).filter(String::isNotEmpty)
        if (words.isNotEmpty()) {
            fun matches(text: String) = words.all { text.contains(it, ignoreCase = true) }
            val pages = Page.entries.filter {
                it != Page.EQUALIZER && it != Page.PRESETS && matches(context.getString(it.title))
            }
            val matching = options.filter {
                matches(context.getString(it.title)) ||
                        (it.page !in pages && matches("${context.getString(it.page.title)} ${context.getString(it.title)}"))
            }
            val matchesPreferredName = matches(context.getString(R.string.personalization_name)) ||
                    matches(context.getString(R.string.settings_personalization))
            if (pages.isEmpty() && matching.isEmpty() && !matchesPreferredName) {
                content.addView(label(R.string.settings_no_results, 14f))
                return
            }
            content.addView(card().apply {
                pages.forEach { append(row(it.title, it.icon) { open(it) }) }
                if (matchesPreferredName) append(preferredNameRow())
                matching.forEach { option ->
                    append(row(option.title, option.page.icon, subtitle = option.page.title) {
                        open(option.page, option.anchor)
                    })
                }
            })
        } else if (useSettingsColumns) {
            val columns = LinearLayout(context)
            val left = column()
            val right = column()
            columns.addView(left, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(12) })
            columns.addView(right, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(12) })
            groups.forEachIndexed { index, (heading, entries) ->
                group(if (index < 2) left else right, heading, entries)
            }
            content.addView(columns)
        } else {
            groups.forEach { (heading, pages) -> group(content, heading, pages) }
        }
        if (query.isBlank()) content.addView(applicationFooter())
    }

    private fun group(host: LinearLayout, heading: Int, entries: List<Page>) {
        host.addView(label(heading, 12f, champagne).apply {
            setTypeface(typeface, Typeface.BOLD)
            letterSpacing = .08f
            setPadding(dp(4), 0, 0, dp(8))
            if (android.os.Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true
        })
        host.addView(card().apply {
            if (heading == R.string.settings_personalization) {
                append(preferredNameRow())
            }
            entries.forEach { entry ->
                append(row(entry.title, entry.icon) { open(entry) }.apply {
                    if (entry == Page.APPEARANCE) id = R.id.settings_open_appearance
                })
            }
        }, LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = dp(24)
            marginStart = dp(4)
            marginEnd = dp(4)
        })
    }

    private fun preferredNameRow() = row(R.string.personalization_name, R.drawable.ic_settings_profile) {
        val activity = generateSequence(context) { (it as? ContextWrapper)?.baseContext }
            .filterIsInstance<AppCompatActivity>()
            .firstOrNull()
        activity?.let { PreferredNameDialog.show(it) }
    }

    private fun localMusicPreferencesCard(): View {
        var preferences = loadLocalPreferences()
        val host = card()
        host.append(playbackToggle(
            R.string.settings_fast_scroll, 0, R.drawable.ic_library_mode_list,
            preferences.fastScroll, NO_ID,
        ) { enabled ->
            preferences = loadLocalPreferences().copy(fastScroll = enabled)
            saveLocalPreference(preferences)
        })
        host.append(playbackToggle(
            R.string.settings_ignore_articles, 0, R.drawable.ic_player_cassette,
            preferences.ignoreLeadingArticles, NO_ID,
        ) { enabled ->
            preferences = loadLocalPreferences().copy(ignoreLeadingArticles = enabled)
            saveLocalPreference(preferences)
        })
        host.append(playbackToggle(
            R.string.settings_filter_non_music, 0, R.drawable.ic_settings_music,
            preferences.filterNonMusic, NO_ID,
        ) { enabled ->
            preferences = loadLocalPreferences().copy(filterNonMusic = enabled)
            saveLocalPreference(preferences)
        })
        val durationLabels = mapOf(0 to R.string.settings_off, 15 to R.string.library_minimum_15,
            30 to R.string.library_minimum_30, 45 to R.string.library_minimum_45,
            60 to R.string.library_minimum_60)
        host.append(row(R.string.settings_minimum_duration, R.drawable.ic_settings_music,
            subtitle = durationLabels[preferences.minimumDurationSeconds] ?: R.string.settings_off) {
            val options = LocalMusicPreferences.minimumDurationOptions
            val index = options.indexOf(preferences.minimumDurationSeconds).coerceAtLeast(0)
            saveLocalPreference(preferences.copy(
                minimumDurationSeconds = options[(index + 1) % options.size],
            ))
            rebuild()
        })
        return host
    }

    private fun localMusicFoldersDisclosure(): View {
        val preferences = loadLocalPreferences()
        val activity = generateSequence(context) { (it as? ContextWrapper)?.baseContext }
            .filterIsInstance<AppCompatActivity>()
            .firstOrNull()
        val foldersCard = card()
        foldersCard.isVisible = false
        var loaded = false
        var disclosure: View? = null
        disclosure = row(R.string.settings_music_folders, R.drawable.ic_folder_outline,
            subtitle = R.string.settings_folder_manage) {
            val opening = !foldersCard.isVisible
            foldersCard.isVisible = opening
            val arrow = disclosure?.let(::disclosureChildChevron)
            arrow?.animate()?.cancel()
            arrow?.rotation = if (opening) 0f else -90f
            if (opening && !loaded) {
                loaded = true
                activity?.lifecycleScope?.launch {
                    val folders = musicFolders()
                    if (folders.isEmpty()) {
                        foldersCard.append(note(R.string.settings_no_music_folders))
                        return@launch
                    }
                    val excluded = preferences.excludedFolders
                    folders.forEach { folder ->
                        val included = folder !in excluded
                        val displayName = folder.trim('/').substringAfterLast('/', folder.trim('/'))
                        foldersCard.append(folderRow(displayName,
                            if (included) R.string.settings_folder_included else R.string.settings_folder_excluded) {
                            val next = if (included) excluded + folder else excluded - folder
                            saveFolderExclusions(next)
                            rebuild()
                        })
                    }
                }
            }
        }
        val summary = card()
        summary.append(disclosure)
        return column().apply {
            addView(summary)
            addView(foldersCard, LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = dp(4)
            })
        }
    }

    private fun fillSubpage(host: LinearLayout, selected: Page) {
        if (selected == Page.EQUALIZER) {
            equalizerPage(host)
            return
        }
        if (selected == Page.PRESETS) {
            presetsPage(host)
            return
        }
        if (selected == Page.PLAYBACK) {
            playbackPage(host)
            return
        }
        if (selected == Page.CREDITS) {
            host.addView(creditsPage())
            return
        }
        if (selected == Page.LOCAL) {
            addLocalSection(host, R.string.settings_library_maintenance, card().apply {
                append(row(R.string.settings_refresh, R.drawable.ic_library_refresh, action = refresh).apply { id = R.id.settings_refresh_row })
                append(row(R.string.settings_full_rescan, R.drawable.ic_library_refresh, action = fullRescan))
                append(row(R.string.settings_rebuild_library, R.drawable.ic_settings_music) {
                    AlertDialog.Builder(context)
                        .setTitle(R.string.settings_rebuild_confirm_title)
                        .setMessage(R.string.settings_rebuild_confirm)
                        .setNegativeButton(android.R.string.cancel, null)
                        .setPositiveButton(R.string.settings_rebuild_confirm_action) { _, _ -> rebuildLibrary() }
                        .show()
                })
            })
            addLocalSection(host, R.string.settings_library_preferences, localMusicPreferencesCard())
            addLocalSection(host, R.string.settings_music_sources, localMusicFoldersDisclosure())
            addLocalSection(host, R.string.settings_permissions, card().apply {
                append(row(R.string.settings_music_access, R.drawable.ic_nav_library,
                    subtitle = R.string.settings_music_denied, onSubtitle = { permissionStatus = it }) {
                    context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", context.packageName, null)))
                }.apply { id = R.id.settings_music_access_row })
            })
            return
        }

        if (selected == Page.LICENSES) {
            host.addView(licenseDocument?.let(::licenseReader) ?: licensesOverview())
            return
        }

        host.addView(card().apply {
            when (selected) {
                Page.ABOUT -> {
                    append(note(R.string.settings_brand, R.string.settings_tagline))
                    append(label(0, 12f, champagne).apply {
                        text = context.getString(R.string.settings_version, BuildConfig.VERSION_NAME)
                        setPadding(dp(12), dp(10), dp(12), dp(10))
                    })
                }
                Page.GUIDE -> {
                    append(note(R.string.settings_guide_library))
                    append(note(R.string.settings_guide_play))
                    append(note(R.string.settings_guide_search))
                }
                Page.LOCAL, Page.PLAYBACK, Page.EQUALIZER, Page.PRESETS, Page.APPEARANCE,
                Page.CREDITS, Page.PRIVACY, Page.TERMS -> Unit
                Page.LICENSES -> Unit
            }
        })
    }

    private fun licensesOverview() = column().apply {
        addView(label(0, 14f).apply {
            text = context.getString(R.string.settings_licenses_intro)
            setLineSpacing(dp(2).toFloat(), 1f)
            setPadding(dp(4), dp(6), dp(4), dp(14))
        })

        val applicationLicense = label(0, 13f, secondary).apply {
            text = context.getString(R.string.settings_application_license_undeclared)
            setLineSpacing(dp(2).toFloat(), 1f)
            setPadding(dp(4), 0, dp(4), dp(4))
        }
        addLocalSection(this, R.string.settings_application_license, applicationLicense)
        addLocalSection(this, R.string.settings_third_party_licenses, card().apply {
            append(row(
                R.string.settings_apache,
                R.drawable.ic_settings_code,
                subtitle = R.string.settings_apache_dependencies,
            ) {
                licenseDocument = LicenseDocument.APACHE_2_0
                rebuild(animate = true)
            })
        })
    }

    private fun licenseReader(document: LicenseDocument) = column().apply {
        addView(label(R.string.settings_apache_version, 12f, champagne).apply {
            setPadding(dp(4), dp(4), dp(4), dp(14))
        })

        val raw = resources.openRawResource(document.resource).bufferedReader().use { it.readText() }
        val paragraph = ArrayList<Pair<String, Int>>()
        var indentation = 0
        var skippedHeadingLines = 0

        fun renderParagraph() {
            if (paragraph.isEmpty()) return
            val text = paragraph.joinToString(" ") { it.first }
            val isNumberedHeading = text.matches(Regex("""\d+\.\s+[A-Z].*"""))
            val isUppercaseHeading = text.length < 120 && text.any { it.isLetter() } &&
                    text == text.uppercase(Locale.ROOT)
            val isAppendixHeading = text.startsWith("APPENDIX:")
            val isHeading = isNumberedHeading || isUppercaseHeading || isAppendixHeading
            val clause = Regex("""^(?:\([a-z]\)|\([ivx]+\)|\d+\))""", RegexOption.IGNORE_CASE)
                .find(text)?.range?.last?.plus(1)
            val view = TextView(context).apply {
                this.text = text
                textSize = if (isHeading) 14f else 13f
                setTextColor(if (isHeading || clause != null) champagne else ivory)
                if (isHeading) {
                    typeface = Typeface.create(
                        "sans-serif-medium", Typeface.NORMAL,
                    )
                    setPadding(0, dp(12), 0, dp(5))
                    if (android.os.Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true
                } else {
                    if (clause != null) {
                        this.text = android.text.SpannableString(text).apply {
                            setSpan(
                                android.text.style.StyleSpan(Typeface.BOLD),
                                0,
                                clause,
                                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                            )
                        }
                    }
                    TextViewCompat.setLineHeight(this, TypedValue.applyDimension(
                        TypedValue.COMPLEX_UNIT_SP, 21f, resources.displayMetrics,
                    ).roundToInt())
                    setPadding(0, dp(3), 0, dp(9))
                    autoLinkMask = android.text.util.Linkify.WEB_URLS
                    setLinkTextColor(champagne)
                    linksClickable = true
                    setTextIsSelectable(true)
                }
            }
            addView(view, LinearLayout.LayoutParams(-1, -2).apply {
                if (!isHeading && (clause != null || indentation >= 10)) marginStart = dp(12)
            })
            paragraph.clear()
        }

        raw.lineSequence().forEach { line ->
            val value = line.trim()
            if (skippedHeadingLines < 2 && (value == "Apache License" || value == "Version 2.0, January 2004")) {
                skippedHeadingLines++
                return@forEach
            }
            if (value.isEmpty()) {
                renderParagraph()
            } else {
                if (paragraph.isEmpty()) indentation = line.indexOfFirst { !it.isWhitespace() }.coerceAtLeast(0)
                paragraph.add(value to indentation)
            }
        }
        renderParagraph()
    }

    private fun playbackPage(host: LinearLayout) {
        val settings = playbackPreferences.load()
        val audio = card().apply {
            append(row(R.string.settings_equalizer, R.drawable.ic_player_sound,
                action = { open(Page.EQUALIZER) }).apply { id = R.id.settings_equalizer_row })
            append(playbackToggle(
                R.string.settings_skip_silence, R.string.settings_skip_silence_summary,
                R.drawable.ic_settings_music, settings.skipSilence, R.id.settings_skip_silence_row,
            ) { enabled -> updatePlaybackPreferences { it.copy(skipSilence = enabled) } })
            append(playbackSlider(
                R.string.settings_fade_duration, R.drawable.ic_player_next,
                settings.fadeDurationSeconds, 10, 1, R.id.settings_fade_duration_row,
            ) { seconds -> updatePlaybackPreferences { it.copy(fadeDurationSeconds = seconds) } })
        }
        val playbackState = playback.state.value
        val behavior = card().apply {
            append(note(R.string.settings_session, R.string.settings_session_summary)
                .apply { id = R.id.settings_session_row })
            append(playbackToggle(
                R.string.settings_shuffle, R.string.settings_off,
                R.drawable.ic_player_shuffle, playbackState.shuffleEnabled, R.id.settings_shuffle_row,
                onSummary = { shuffleStatus = it },
                onToggle = { shuffleToggle = it },
            ) { enabled ->
                if (!renderingPlayback) playback.setShuffleMode(enabled)
            })
            append(playbackToggle(
                R.string.settings_repeat, R.string.settings_off,
                R.drawable.ic_player_repeat, playbackState.repeatMode != Player.REPEAT_MODE_OFF,
                R.id.settings_repeat_row,
                onSummary = { repeatStatus = it },
                onToggle = { repeatToggle = it },
            ) { enabled ->
                if (!renderingPlayback) {
                    playback.setRepeatMode(if (enabled) Player.REPEAT_MODE_ALL else Player.REPEAT_MODE_OFF)
                }
            })
            append(playbackToggle(
                R.string.settings_shuffle_reset, R.string.settings_shuffle_reset_summary,
                R.drawable.ic_player_shuffle, settings.shuffleReset, R.id.settings_shuffle_reset_row,
            ) { enabled -> updatePlaybackPreferences { it.copy(shuffleReset = enabled) } })
            append(playbackToggle(
                R.string.settings_play_next_album, R.string.settings_play_next_album_summary,
                R.drawable.ic_player_cassette, settings.playNextAlbum, R.id.settings_play_next_album_row,
            ) { enabled -> updatePlaybackPreferences { it.copy(playNextAlbum = enabled) } })
        }
        val sleep = card().apply {
            append(playbackSlider(
                R.string.settings_fade_out_duration, R.drawable.now_timer,
                settings.sleepFadeOutSeconds, 30, 5, R.id.settings_fade_out_duration_row,
            ) { seconds -> updatePlaybackPreferences { it.copy(sleepFadeOutSeconds = seconds) } })
        }

        if (useSettingsColumns) {
            val columns = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            val left = column()
            val right = column()
            addLocalSection(left, R.string.settings_playback_audio, audio)
            addLocalSection(left, R.string.settings_playback_behavior, behavior)
            addLocalSection(right, R.string.settings_sleep_timer, sleep)
            columns.addView(left, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(6) })
            columns.addView(right, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(6) })
            host.addView(columns)
        } else {
            addLocalSection(host, R.string.settings_playback_audio, audio)
            addLocalSection(host, R.string.settings_playback_behavior, behavior)
            addLocalSection(host, R.string.settings_sleep_timer, sleep)
        }
    }

    private fun equalizerPage(host: LinearLayout) {
        val settings = playbackPreferences.load()
        val controls = card().apply {
            append(playbackToggle(
                R.string.equalizer_enable,
                R.string.equalizer_enable_summary,
                R.drawable.ic_player_sound,
                settings.equalizerEnabled,
                NO_ID,
            ) { enabled ->
                updateEqualizerPreferences { it.copy(equalizerEnabled = enabled) }
            })
            append(row(
                R.string.equalizer_presets,
                R.drawable.ic_playlist_music,
                subtitle = R.string.settings_off,
                onSubtitle = {
                    it.text = if (isPresetModified(settings)) {
                        context.getString(R.string.equalizer_modified_preset, selectedPresetName(settings))
                    } else selectedPresetName(settings)
                },
            ) { open(Page.PRESETS) })
        }
        host.addView(controls, LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = dp(18)
        })

        val equalizerFaders = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(gainFader(
                context.getString(R.string.equalizer_preamp),
                settings.equalizerPreampDb,
                accessibilityLabel = context.getString(R.string.equalizer_preamp),
            ) { gain ->
                updateEqualizerPreferences { it.copy(equalizerPreampDb = gain) }
            }, LinearLayout.LayoutParams(dp(64), -2))
            addView(View(context).apply {
                setBackgroundColor(ColorUtils.setAlphaComponent(
                    context.getColor(R.color.player_graphite), 128,
                ))
            }, LinearLayout.LayoutParams(dp(1), dp(212)).apply {
                marginStart = dp(10)
                marginEnd = dp(10)
            })
            val labels = listOf(
                "31", "62", "125", "250", "500", "1k", "2k", "4k", "8k", "16k",
            )
            val accessibilityLabels = listOf(
                "31 Hz", "62 Hz", "125 Hz", "250 Hz", "500 Hz",
                "1 kHz", "2 kHz", "4 kHz", "8 kHz", "16 kHz",
            )
            val bandColumns = LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                labels.forEachIndexed { index, text ->
                    addView(gainFader(
                        text,
                        settings.equalizerGainsDb.getOrElse(index) { 0f },
                        accessibilityLabel = accessibilityLabels[index],
                    ) { gain ->
                        updateEqualizerPreferences { preferences ->
                            val gains = preferences.equalizerGainsDb.toMutableList()
                            while (gains.size < 10) gains.add(0f)
                            gains[index] = gain
                            preferences.copy(equalizerGainsDb = gains)
                        }
                    }, LinearLayout.LayoutParams(dp(64), -2).apply {
                        marginEnd = dp(8)
                    })
                }
            }
            val bandScroll = HorizontalScrollView(context).apply {
                isHorizontalScrollBarEnabled = false
                isSmoothScrollingEnabled = true
                clipToPadding = false
                overScrollMode = OVER_SCROLL_NEVER
                addView(bandColumns, LayoutParams(-2, -2))
            }
            addView(bandScroll, LinearLayout.LayoutParams(0, -2, 1f))
        }
        addEqualizerBandsSection(host, R.string.equalizer_bands, equalizerFaders)

        val actions = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(actionButton(R.string.equalizer_reset, primary = false) {
                resetEqualizer()
            }, LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(4) })
            if (settings.customEqualizerPresets.any { it.id == settings.equalizerPresetId }) {
                addView(actionButton(R.string.equalizer_save_changes, primary = false) {
                    saveEditedPreset()
                }, LinearLayout.LayoutParams(0, dp(48), 1f).apply {
                    marginStart = dp(4)
                })
            }
        }
        host.addView(actions, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(16)
            bottomMargin = dp(16)
        })
        equalizerFooter = equalizerSaveFooter()
    }

    private fun gainFader(
        labelText: String,
        initialGain: Float,
        faderHeight: Int = dp(156),
        accessibilityLabel: String = labelText,
        onChange: (Float) -> Unit,
    ): View = column().apply {
        gravity = Gravity.CENTER_HORIZONTAL
        val value = label(0, 12f, ivory).apply {
            text = gainReadout(initialGain)
            gravity = Gravity.CENTER
            maxLines = 1
            includeFontPadding = false
            typeface = Typeface.MONOSPACE
        }
        addView(value, LinearLayout.LayoutParams(-1, dp(22)))
        addView(EqualizerGainSlider(context, accessibilityLabel, initialGain) { gain ->
            value.text = gainReadout(gain)
            onChange(gain)
        }, LinearLayout.LayoutParams(-1, faderHeight))
        addView(label(0, 10f, ivory).apply {
            text = labelText
            gravity = Gravity.CENTER
            maxLines = 2
            setLineSpacing(0f, .9f)
            includeFontPadding = false
            contentDescription = accessibilityLabel
        }, LinearLayout.LayoutParams(-1, dp(34)))
    }

    private fun gainReadout(value: Float): String {
        val magnitude = kotlin.math.abs(value)
        val tenths = (magnitude * 10f).roundToInt()
        val number = if (tenths % 10 == 0) {
            (tenths / 10).toString()
        } else {
            "${tenths / 10}.${tenths % 10}"
        }
        return when {
            value > 0f -> "+$number"
            value < 0f -> "-$number"
            else -> "0"
        }
    }

    private fun equalizerSaveFooter(): View = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        addView(View(context).apply {
            setBackgroundColor(ColorUtils.setAlphaComponent(
                context.getColor(R.color.player_graphite), 128,
            ))
        }, LinearLayout.LayoutParams(-1, dp(1)))
        addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(56)
            setPadding(dp(16), 0, dp(16), 0)
            background = ripple()
            isFocusable = true
            isClickable = true
            contentDescription = context.getString(R.string.equalizer_save_as_preset)
            addView(icon(R.drawable.ic_equalizer_bookmark_plus).apply {
                imageTintList = ColorStateList.valueOf(ivory)
            }, LinearLayout.LayoutParams(dp(24), dp(24)))
            addView(label(R.string.equalizer_save_as_preset, 14f, ivory),
                LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(12) })
            addView(icon(R.drawable.ic_player_chevron).apply {
                rotation = -90f
                imageTintList = ColorStateList.valueOf(ivory)
            },
                LinearLayout.LayoutParams(dp(16), dp(16)))
            setOnClickListener { saveCurrentAsPreset() }
        }, LinearLayout.LayoutParams(-1, dp(56)))
    }

    private fun presetsPage(host: LinearLayout) {
        val preferences = playbackPreferences.load()
        val builtIns = card()
        BuiltInEqualizerPresets.all.forEach { preset ->
            builtIns.appendPresetRow(presetRow(
                preset.name,
                when {
                    preset.id != preferences.equalizerPresetId -> 0
                    isPresetModified(preferences) -> R.string.equalizer_selected_modified
                    else -> R.string.equalizer_selected
                },
                selected = preset.id == preferences.equalizerPresetId,
                onClick = { selectPreset(preset) },
            ))
        }
        addEqualizerSection(host, R.string.equalizer_builtin_presets, builtIns)

        if (preferences.customEqualizerPresets.isEmpty()) {
            val empty = label(R.string.equalizer_no_custom_presets, 13f, secondary).apply {
                setPadding(dp(4), dp(4), dp(4), dp(4))
            }
            addEqualizerSection(host, R.string.equalizer_my_presets, empty)
        } else {
            val custom = card()
            preferences.customEqualizerPresets.forEach { preset ->
                custom.appendPresetRow(presetRow(
                    preset.name,
                    when {
                        preset.id != preferences.equalizerPresetId -> 0
                        isPresetModified(preferences) -> R.string.equalizer_selected_modified
                        else -> R.string.equalizer_selected
                    },
                    selected = preset.id == preferences.equalizerPresetId,
                    onClick = { selectPreset(preset) },
                    menuPreset = preset,
                ))
            }
            addEqualizerSection(host, R.string.equalizer_my_presets, custom)
        }
    }

    private fun presetRow(
        name: String,
        subtitle: Int,
        selected: Boolean,
        onClick: () -> Unit,
        menuPreset: EqualizerPreset? = null,
    ): View = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(50)
        setPadding(dp(16), dp(4), dp(8), dp(4))
        background = ripple()
        isFocusable = true
        isClickable = true
        setOnClickListener { onClick() }
        addView(column().apply {
            addView(label(0, 14f).apply { text = name })
            if (subtitle != 0) addView(label(subtitle, 11f, if (selected) champagne else secondary))
        }, LinearLayout.LayoutParams(0, -2, 1f))
        if (menuPreset != null) {
            addView(icon(R.drawable.ic_player_more).apply {
                contentDescription = context.getString(R.string.equalizer_preset_actions, name)
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
                background = ripple()
                isFocusable = true
                setOnClickListener { showPresetMenu(menuPreset, this) }
            }, LinearLayout.LayoutParams(dp(40), dp(40)))
        } else if (selected) {
            addView(icon(R.drawable.ic_takto_check), LinearLayout.LayoutParams(dp(20), dp(20)))
        }
    }

    private fun LinearLayout.appendPresetRow(row: View) {
        if (isNotEmpty()) addView(View(context).apply {
            setBackgroundColor(0x33B5A484)
        }, LinearLayout.LayoutParams(-1, dp(1)).apply {
            marginStart = dp(16)
            marginEnd = dp(16)
        })
        addView(row)
    }

    private fun selectPreset(preset: EqualizerPreset) {
        updatePlaybackPreferences {
            it.copy(
                equalizerPresetId = preset.id,
                equalizerGainsDb = preset.gainsDb,
                equalizerPreampDb = preset.preampDb,
            )
        }
        editingPresetId = null
        page = Page.EQUALIZER
        rebuild(animate = true)
        scrollTo(equalizerScrollPosition)
    }

    private fun selectedPresetName(preferences: PlaybackPreferences): String =
        BuiltInEqualizerPresets.find(preferences.equalizerPresetId)?.name
            ?: preferences.customEqualizerPresets.firstOrNull {
                it.id == preferences.equalizerPresetId
            }?.name
            ?: BuiltInEqualizerPresets.all.first().name

    private fun selectedPreset(preferences: PlaybackPreferences): EqualizerPreset =
        BuiltInEqualizerPresets.find(preferences.equalizerPresetId)
            ?: preferences.customEqualizerPresets.firstOrNull { it.id == preferences.equalizerPresetId }
            ?: BuiltInEqualizerPresets.all.first()

    private fun isPresetModified(preferences: PlaybackPreferences): Boolean {
        val original = selectedPreset(preferences)
        return preferences.equalizerGainsDb != original.gainsDb ||
            preferences.equalizerPreampDb != original.preampDb
    }

    private fun resetEqualizer() {
        val preset = selectedPreset(playbackPreferences.load())
        updatePlaybackPreferences {
            it.copy(equalizerGainsDb = preset.gainsDb, equalizerPreampDb = preset.preampDb)
        }
        rebuild()
        scrollTo(equalizerScrollPosition)
    }

    private fun saveCurrentAsPreset(remainOnPresetPage: Boolean = false) {
        showPresetNameDialog(
            title = R.string.equalizer_save_as_preset,
            onName = { name ->
                val latest = playbackPreferences.load()
                val preset = EqualizerPreset(
                    id = UUID.randomUUID().toString(),
                    name = name,
                    gainsDb = latest.equalizerGainsDb,
                    preampDb = latest.equalizerPreampDb,
                )
                playbackPreferences.save(latest.copy(
                    equalizerPresetId = preset.id,
                    customEqualizerPresets = latest.customEqualizerPresets + preset,
                ))
                editingPresetId = null
                page = if (remainOnPresetPage) Page.PRESETS else Page.EQUALIZER
                rebuild()
                if (page == Page.EQUALIZER) scrollTo(equalizerScrollPosition)
            },
        )
    }

    private fun saveEditedPreset() {
        val current = playbackPreferences.load()
        val editId = editingPresetId ?: current.equalizerPresetId
        val index = current.customEqualizerPresets.indexOfFirst { it.id == editId }
        if (index < 0) {
            editingPresetId = null
            rebuild()
            return
        }
        val presets = current.customEqualizerPresets.toMutableList()
        presets[index] = presets[index].copy(
            gainsDb = current.equalizerGainsDb,
            preampDb = current.equalizerPreampDb,
        )
        playbackPreferences.save(current.copy(customEqualizerPresets = presets))
        editingPresetId = null
        rebuild()
        scrollTo(equalizerScrollPosition)
    }

    private fun showPresetMenu(preset: EqualizerPreset, anchor: View) {
        PopupMenu(context, anchor).apply {
            menu.add(0, PRESET_EDIT, 0, R.string.equalizer_edit)
            menu.add(0, PRESET_RENAME, 1, R.string.equalizer_rename)
            menu.add(0, PRESET_DUPLICATE, 2, R.string.equalizer_duplicate)
            menu.add(0, PRESET_DELETE, 3, R.string.equalizer_delete)
            setOnMenuItemClickListener { item ->
                when (item.itemId) {
                    PRESET_EDIT -> editPreset(preset)
                    PRESET_RENAME -> renamePreset(preset)
                    PRESET_DUPLICATE -> duplicatePreset(preset)
                    PRESET_DELETE -> deletePreset(preset)
                }
                true
            }
            show()
        }
    }

    private fun editPreset(preset: EqualizerPreset) {
        updatePlaybackPreferences {
            it.copy(
                equalizerPresetId = preset.id,
                equalizerGainsDb = preset.gainsDb,
                equalizerPreampDb = preset.preampDb,
            )
        }
        editingPresetId = preset.id
        page = Page.EQUALIZER
        rebuild(animate = true)
        scrollTo(equalizerScrollPosition)
    }

    private fun renamePreset(preset: EqualizerPreset) {
        showPresetNameDialog(
            title = R.string.equalizer_rename,
            initialName = preset.name,
            excludeId = preset.id,
        ) { name ->
            val current = playbackPreferences.load()
            playbackPreferences.save(current.copy(
                customEqualizerPresets = current.customEqualizerPresets.map {
                    if (it.id == preset.id) it.copy(name = name) else it
                },
            ))
            rebuild()
        }
    }

    private fun duplicatePreset(preset: EqualizerPreset) {
        showPresetNameDialog(
            title = R.string.equalizer_duplicate,
            initialName = context.getString(R.string.equalizer_copy_name, preset.name),
        ) { name ->
            val current = playbackPreferences.load()
            val copy = preset.copy(id = UUID.randomUUID().toString(), name = name)
            playbackPreferences.save(current.copy(customEqualizerPresets = current.customEqualizerPresets + copy))
            rebuild()
        }
    }

    private fun deletePreset(preset: EqualizerPreset) {
        AlertDialog.Builder(context)
            .setTitle(R.string.equalizer_delete_title)
            .setMessage(context.getString(R.string.equalizer_delete_message, preset.name))
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.equalizer_delete) { _, _ ->
                val current = playbackPreferences.load()
                val active = current.equalizerPresetId == preset.id
                val flat = BuiltInEqualizerPresets.all.first()
                playbackPreferences.save(current.copy(
                    equalizerPresetId = if (active) flat.id else current.equalizerPresetId,
                    equalizerGainsDb = if (active) flat.gainsDb else current.equalizerGainsDb,
                    equalizerPreampDb = if (active) flat.preampDb else current.equalizerPreampDb,
                    customEqualizerPresets = current.customEqualizerPresets.filterNot { it.id == preset.id },
                ))
                if (editingPresetId == preset.id) editingPresetId = null
                rebuild()
            }
            .show()
    }

    private fun showPresetNameDialog(
        title: Int,
        initialName: String = "",
        excludeId: String? = null,
        onName: (String) -> Unit,
    ) {
        val themedContext = AlertDialog.Builder(context, R.style.CollectionDialog).context
        val content = LinearLayout(themedContext).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(20), dp(22), dp(20))
            background = rounded(themedContext.getColor(R.color.settings_card), 24)
            isFocusableInTouchMode = true
        }
        content.addView(TextView(themedContext).apply {
            setText(title)
            textSize = 20f
            setTextColor(themedContext.getColor(R.color.takto_portrait_primary))
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            labelFor = R.id.personalization_input
        })
        content.addView(TextView(themedContext).apply {
            setText(R.string.equalizer_preset_name_prompt)
            textSize = 14f
            setTextColor(themedContext.getColor(R.color.takto_portrait_secondary))
            setPadding(0, dp(5), 0, dp(14))
        })
        val input = EditText(themedContext).apply {
            id = R.id.personalization_input
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI or
                EditorInfo.IME_FLAG_NO_FULLSCREEN
            setText(initialName)
            setSelection(length())
            hint = context.getString(R.string.equalizer_preset_name)
            setHintTextColor(context.getColor(R.color.takto_portrait_secondary))
            setTextColor(context.getColor(R.color.takto_portrait_primary))
            textSize = 15f
            filters = arrayOf(android.text.InputFilter.LengthFilter(96))
            setPadding(dp(14), 0, dp(14), 0)
            background = presetNameInputBackground(false)
            setOnFocusChangeListener { _, focused -> background = presetNameInputBackground(focused) }
        }
        content.addView(input, LinearLayout.LayoutParams(-1, dp(50)))

        val actions = LinearLayout(themedContext).apply {
            gravity = Gravity.CENTER_VERTICAL
        }
        val cancelButton = presetNameActionButton(themedContext, R.string.personalization_cancel, primary = false)
        val saveButton = presetNameActionButton(themedContext, R.string.equalizer_save, primary = true)
        actions.addView(cancelButton, LinearLayout.LayoutParams(0, dp(48), 1f).apply {
            marginEnd = dp(6)
        })
        actions.addView(saveButton, LinearLayout.LayoutParams(0, dp(48), 1f).apply {
            marginStart = dp(6)
        })
        content.addView(actions, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(18)
        })

        val dialogScroll = ScrollView(themedContext).apply {
            isFillViewport = true
            clipToPadding = false
            isVerticalScrollBarEnabled = false
            addView(content)
        }
        val dialog = AlertDialog.Builder(context, R.style.CollectionDialog)
            .create().apply {
                setView(dialogScroll, 0, 0, 0, 0)
            }
        val dialogWidth = minOf(
            context.resources.displayMetrics.widthPixels - dp(32),
            dp(480),
        ).coerceAtLeast(dp(280))
        dialog.setOnShowListener {
            dialog.window?.apply {
                setBackgroundDrawable(Color.TRANSPARENT.toDrawable())
                setLayout(dialogWidth, WindowManager.LayoutParams.WRAP_CONTENT)
                setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
                    WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
            }
        }
        cancelButton.setOnClickListener { dialog.dismiss() }
        saveButton.setOnClickListener {
            val name = input.text.toString().trim()
            when {
                name.isEmpty() -> input.error = context.getString(R.string.equalizer_name_required)
                isPresetNameTaken(name, excludeId) ->
                    input.error = context.getString(R.string.equalizer_duplicate_name)
                else -> {
                    dialog.dismiss()
                    onName(name)
                }
            }
        }
        input.setOnEditorActionListener { _, action, _ ->
            if (action != EditorInfo.IME_ACTION_DONE) return@setOnEditorActionListener false
            saveButton.performClick()
            true
        }
        content.requestFocus()
        dialog.setOnDismissListener {
            input.context.getSystemService(InputMethodManager::class.java)
                ?.hideSoftInputFromWindow(input.windowToken, 0)
        }
        dialog.show()
    }

    private fun presetNameActionButton(
        buttonContext: Context,
        title: Int,
        primary: Boolean,
    ): TextView = TextView(buttonContext).apply {
        setText(title)
        textSize = 14f
        gravity = Gravity.CENTER
        isFocusable = true
        isClickable = true
        setTextColor(if (primary) Color.rgb(17, 17, 17) else ivory)
        val fill = buttonContext.getColor(
            if (primary) R.color.player_champagne else R.color.player_graphite,
        )
        background = RippleDrawable(
            ColorStateList.valueOf(if (primary) Color.argb(45, 17, 17, 17)
                else Color.argb(55, 181, 164, 132)),
            rounded(fill, 24),
            rounded(Color.WHITE, 24),
        )
    }

    private fun presetNameInputBackground(focused: Boolean) = GradientDrawable().apply {
        cornerRadius = dp(12).toFloat()
        setColor(context.getColor(R.color.player_background))
        setStroke(dp(1), context.getColor(
            if (focused) R.color.player_champagne else R.color.player_graphite,
        ))
    }

    private fun isPresetNameTaken(name: String, excludeId: String?): Boolean {
        val normalized = name.trim().lowercase(Locale.ROOT)
        return BuiltInEqualizerPresets.all.any { it.name.lowercase(Locale.ROOT) == normalized } ||
            playbackPreferences.load().customEqualizerPresets.any {
                it.id != excludeId && it.name.trim().lowercase(Locale.ROOT) == normalized
            }
    }

    private fun actionButton(title: Int, primary: Boolean, action: () -> Unit): View =
        TextView(context).apply {
            setText(title)
            textSize = 12f
            setTextColor(if (primary) Color.rgb(17, 17, 17) else ivory)
            gravity = Gravity.CENTER
            background = if (primary) rounded(champagne, 12) else RippleDrawable(
                ColorStateList.valueOf(0x33B5A484),
                rounded(context.getColor(R.color.settings_card), 12),
                rounded(-1, 12),
            )
            isFocusable = true
            isClickable = true
            setOnClickListener { action() }
        }

    private fun updatePlaybackPreferences(update: (PlaybackPreferences) -> PlaybackPreferences) {
        playbackPreferences.save(update(playbackPreferences.load()))
    }

    private fun updateEqualizerPreferences(update: (PlaybackPreferences) -> PlaybackPreferences) {
        playbackPreferences.saveEqualizer(update(playbackPreferences.load()))
    }

    private fun playbackToggle(
        title: Int,
        summary: Int,
        drawable: Int,
        checked: Boolean,
        id: Int,
        onSummary: ((TextView) -> Unit)? = null,
        onToggle: ((TaktoSwitch) -> Unit)? = null,
        onChange: (Boolean) -> Unit,
    ) = LinearLayout(context).apply {
        if (id != NO_ID) this.id = id
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(if (summary != 0) 64 else 56)
        setPadding(dp(12), dp(7), dp(12), dp(7))
        background = ripple()
        isFocusable = true
        isClickable = true
        addView(icon(drawable), LinearLayout.LayoutParams(dp(28), dp(28)))
        addView(column().apply {
            addView(label(title, 13f))
            if (summary != 0) {
                val summaryView = label(summary, 11f, secondary)
                onSummary?.invoke(summaryView)
                addView(summaryView)
            }
        }, LinearLayout.LayoutParams(0, -2, 1f).apply {
            marginStart = dp(12)
            marginEnd = dp(8)
        })
        val toggle = TaktoSwitch(context).apply {
            isChecked = checked
            setOnCheckedChangeListener { _, value -> onChange(value) }
        }
        onToggle?.invoke(toggle)
        addView(toggle)
        setOnClickListener {
            if (isEnabled && toggle.isEnabled) toggle.isChecked = !toggle.isChecked
        }
    }

    private fun playbackSlider(
        title: Int,
        drawable: Int,
        initialSeconds: Int,
        maximumSeconds: Int,
        stepSeconds: Int,
        id: Int,
        onChange: (Int) -> Unit,
    ): View {
        val value = label(0, 12f, champagne)
        fun render(seconds: Int) {
            value.text = when (seconds) {
                0 -> context.getString(R.string.settings_playback_off)
                1 -> context.getString(R.string.settings_playback_second, seconds)
                else -> context.getString(R.string.settings_playback_seconds, seconds)
            }
        }
        render(initialSeconds)
        val container = column().apply {
            this.id = id
            setPadding(dp(12), dp(8), dp(12), dp(6))
        }
        val slider = (LayoutInflater.from(context)
            .inflate(R.layout.settings_playback_seekbar, container, false) as TaktoPortraitSeekBar).apply {
            contentDescription = context.getString(title)
            max = maximumSeconds / stepSeconds
            progress = initialSeconds / stepSeconds
            progressTintList = ColorStateList.valueOf(champagne)
            thumbTintList = ColorStateList.valueOf(champagne)
            progressBackgroundTintList = ColorStateList.valueOf(context.getColor(R.color.player_graphite))
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    val seconds = progress * stepSeconds
                    render(seconds)
                    onChange(seconds)
                }
                override fun onStartTrackingTouch(bar: SeekBar) = Unit
                override fun onStopTrackingTouch(bar: SeekBar) = Unit
            })
        }
        return container.apply {
            addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(icon(drawable), LinearLayout.LayoutParams(dp(28), dp(28)))
                addView(label(title, 13f), LinearLayout.LayoutParams(0, -2, 1f).apply {
                    marginStart = dp(12)
                    marginEnd = dp(8)
                })
                addView(value)
            })
            addView(slider, LinearLayout.LayoutParams(-1, dp(40)).apply { topMargin = dp(2) })
        }
    }

    private fun addLocalSection(host: LinearLayout, title: Int, content: View) {
        host.addView(label(title, 12f, champagne).apply {
            typeface = Typeface.create(
                "sans-serif-medium", Typeface.NORMAL,
            )
            letterSpacing = .04f
            setPadding(dp(4), dp(8), 0, dp(6))
            if (android.os.Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true
        }, LinearLayout.LayoutParams(-1, -2))
        host.addView(content, LinearLayout.LayoutParams(-1, -2).apply {
            marginStart = dp(4)
            marginEnd = dp(4)
            bottomMargin = dp(12)
        })
    }

    private fun addEqualizerSection(host: LinearLayout, title: Int, content: View) {
        host.addView(label(title, 12f, champagne).apply {
            typeface = Typeface.create(
                "sans-serif-medium", Typeface.NORMAL,
            )
            letterSpacing = .04f
            setPadding(dp(4), dp(4), 0, dp(4))
            if (android.os.Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true
        }, LinearLayout.LayoutParams(-1, -2))
        host.addView(content, LinearLayout.LayoutParams(-1, -2).apply {
            marginStart = dp(4)
            marginEnd = dp(4)
            bottomMargin = dp(8)
        })
    }

    private fun addEqualizerBandsSection(host: LinearLayout, title: Int, content: View) {
        host.addView(label(title, 12f, champagne).apply {
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            letterSpacing = .08f
            setPadding(dp(4), dp(12), 0, dp(10))
            if (android.os.Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true
        }, LinearLayout.LayoutParams(-1, -2))
        host.addView(content, LinearLayout.LayoutParams(-1, -2).apply {
            marginStart = dp(4)
            marginEnd = dp(4)
            bottomMargin = dp(16)
        })
    }

    private fun creditsPage() = column().apply {
        val brand = TextView(context).apply {
            setText(R.string.settings_brand)
            textSize = 30f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(ivory)
            gravity = Gravity.CENTER
        }
        addView(brand, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(12)
        })
        addView(TextView(context).apply {
            setText(R.string.settings_tagline)
            textSize = 13f
            setTextColor(context.getColor(R.color.takto_portrait_secondary))
            gravity = Gravity.CENTER
            setPadding(0, dp(2), 0, dp(20))
        }, LinearLayout.LayoutParams(-1, -2))
        addView(creditsDivider())
        addView(creditsSection(R.string.settings_credits_development) {
            addView(creditsLink(R.string.settings_credits_username, 16f) {
                context.startActivity(Intent(
                    Intent.ACTION_VIEW,
                    "https://github.com/${context.getString(R.string.settings_credits_username)}".toUri(),
                ))
            })
            addView(creditsText(R.string.settings_credits_developer_role, secondary = true))
        })
        addView(creditsDivider())
        addView(creditsSection(R.string.settings_credits_inspiration) {
            addView(creditsText(R.string.settings_credits_rechord, strong = true))
            addView(creditsText(R.string.settings_credits_rechord_note, secondary = true))
            addView(creditsText(R.string.settings_credits_physical_media, strong = true),
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
            addView(creditsText(R.string.settings_credits_physical_media_note, secondary = true))
        })
        addView(creditsDivider())
        addView(creditsSection(R.string.settings_credits_built_with) {
            addView(creditsText(R.string.settings_credits_technologies))
            val attribution = SpannableStringBuilder().apply {
                append(context.getString(R.string.settings_credits_attributions_prefix))
                appendFooterLink(this, R.string.settings_credits_open_source_licenses) {
                    open(Page.LICENSES)
                }
                append('.')
            }
            addView(TextView(context).apply {
                text = attribution
                textSize = 12f
                setTextColor(context.getColor(R.color.takto_portrait_secondary))
                movementMethod = LinkMovementMethod.getInstance()
                highlightColor = Color.TRANSPARENT
                setPadding(0, dp(6), 0, 0)
            })
        })
        addView(creditsDivider())
        addView(column().apply {
            gravity = Gravity.CENTER
            setPadding(dp(4), dp(18), dp(4), dp(16))
            addView(ImageView(context).apply {
                setImageResource(R.drawable.song_action_liked)
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(dp(20), dp(20)))
            addView(TextView(context).apply {
                setText(R.string.settings_credits_closing)
                textSize = 14f
                setTextColor(ivory)
                gravity = Gravity.CENTER
                setPadding(0, dp(8), 0, dp(4))
            })
            addView(TextView(context).apply {
                setText(R.string.settings_credits_closing_subtitle)
                textSize = 12f
                setTextColor(context.getColor(R.color.takto_portrait_secondary))
                gravity = Gravity.CENTER
            })
        })
    }

    private fun creditsSection(title: Int, content: LinearLayout.() -> Unit) = column().apply {
        setPadding(dp(4), dp(14), dp(4), dp(14))
        addView(label(title, 11f, champagne).apply {
            setTypeface(typeface, Typeface.BOLD)
            letterSpacing = .08f
            setPadding(0, 0, 0, dp(8))
        })
        content()
    }

    private fun creditsText(
        text: Int,
        secondary: Boolean = false,
        strong: Boolean = false,
    ) = TextView(context).apply {
        setText(text)
        textSize = if (strong) 16f else 13f
        setTextColor(if (secondary) context.getColor(R.color.takto_portrait_secondary) else ivory)
        if (strong) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setLineSpacing(dp(2).toFloat(), 1f)
    }

    private fun creditsLink(text: Int, textSize: Float, click: () -> Unit) = TextView(context).apply {
        this.textSize = textSize
        movementMethod = LinkMovementMethod.getInstance()
        highlightColor = Color.TRANSPARENT
        val link = SpannableStringBuilder()
        appendFooterLink(link, text, click)
        this.text = link
    }

    private fun creditsDivider() = View(context).apply {
        setBackgroundColor(0x33B5A484)
        layoutParams = LinearLayout.LayoutParams(-1, dp(1)).apply {
            marginStart = dp(4)
            marginEnd = dp(4)
        }
    }

    private fun applicationFooter() = column().apply {
        gravity = Gravity.CENTER
        setPadding(dp(12), dp(8), dp(12), dp(12))
        val muted = context.getColor(R.color.takto_portrait_secondary)
        val text = SpannableStringBuilder().apply {
            append(context.getString(R.string.settings_footer_app_version, BuildConfig.VERSION_NAME))
            append("  ·  ")
            appendFooterLink(this, R.string.settings_footer_github) {
                context.startActivity(Intent(Intent.ACTION_VIEW,
                    "https://github.com/CsMajorsiBrusola/Takto".toUri()))
            }
            append("  ·  ")
            appendFooterLink(this, R.string.settings_footer_credits) { open(Page.CREDITS) }
        }
        addView(TextView(context).apply {
            this.text = text
            textSize = 12f
            setTextColor(muted)
            gravity = Gravity.CENTER
            movementMethod = LinkMovementMethod.getInstance()
            highlightColor = Color.TRANSPARENT
        }, LinearLayout.LayoutParams(-1, -2))
    }

    private fun appendFooterLink(
        text: SpannableStringBuilder,
        label: Int,
        click: () -> Unit,
    ) {
        val start = text.length
        text.append(context.getString(label))
        text.setSpan(object : ClickableSpan() {
            override fun onClick(widget: View) = click()

            override fun updateDrawState(ds: TextPaint) {
                ds.color = champagne
                ds.isUnderlineText = true
            }
        }, start, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    private fun row(
        title: Int,
        drawable: Int,
        subtitle: Int = 0,
        onSubtitle: (TextView) -> Unit = {},
        action: () -> Unit,
    ): View = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(48)
        setPadding(dp(12), dp(6), dp(12), dp(6))
        background = ripple()
        isFocusable = true
        setOnClickListener { action() }
        addView(icon(drawable).apply {
            background = rounded(0x18226E63)
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }, LinearLayout.LayoutParams(dp(28), dp(28)))
        addView(column().apply {
            addView(label(title, 14f))
            if (subtitle != 0) addView(label(subtitle, 12f, champagne).also(onSubtitle))
        }, LinearLayout.LayoutParams(0, -2, 1f).apply {
            marginStart = dp(12)
            marginEnd = dp(8)
        })
        addView(icon(R.drawable.ic_player_chevron).apply { rotation = -90f },
            LinearLayout.LayoutParams(dp(16), dp(16)))
    }

    private fun disclosureChildChevron(view: View): View? {
        val group = view as? ViewGroup ?: return null
        if (group.isEmpty()) return null
        return group.getChildAt(group.childCount - 1)
    }

    private fun folderRow(name: String, status: Int, action: () -> Unit): View =
        LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(48)
            setPadding(dp(12), dp(6), dp(12), dp(6))
            background = ripple()
            isFocusable = true
            setOnClickListener { action() }
            addView(icon(R.drawable.ic_settings_music).apply {
                background = rounded(0x18226E63)
                setPadding(dp(4), dp(4), dp(4), dp(4))
            }, LinearLayout.LayoutParams(dp(28), dp(28)))
            addView(column().apply {
                addView(label(0, 14f).apply { text = name })
                addView(label(status, 12f, champagne))
            }, LinearLayout.LayoutParams(0, -2, 1f).apply {
                marginStart = dp(12)
                marginEnd = dp(8)
            })
            addView(icon(R.drawable.ic_player_chevron).apply { rotation = -90f },
                LinearLayout.LayoutParams(dp(16), dp(16)))
        }

    private fun note(title: Int, body: Int = 0) = column().apply {
        setPadding(dp(16), dp(14), dp(16), dp(14))
        addView(label(title, 14f).apply { setTypeface(typeface, Typeface.BOLD) })
        if (body != 0) addView(label(body, 12f, champagne).apply {
            setLineSpacing(dp(3).toFloat(), 1f)
            setPadding(0, dp(4), 0, 0)
        })
    }

    private fun legalDocument(resource: Int) = column().apply {
        setPadding(dp(20), dp(4), dp(20), dp(20))
        val markdown = resources.openRawResource(resource).bufferedReader().use { it.readText() }
        markdown.lineSequence().forEach { line ->
            val text = line.trim()
            if (text.isEmpty() || text == "---" || text == "* * *") return@forEach
            val heading = text.startsWith("##")
            if (text.startsWith("# ")) return@forEach
            val content = text.trimStart('#').trim().removePrefix("- ")
                .replace("**", "").replace("*", "")
            if (heading && isNotEmpty()) {
                addView(View(context).apply {
                    setBackgroundColor(0x44B5A484)
                }, LinearLayout.LayoutParams(-1, dp(1)).apply {
                    topMargin = dp(16)
                })
            }
            addView(TextView(context).apply {
                this.text = content
                textSize = if (heading) 15f else 14f
                setTextColor(if (heading) champagne else ivory)
                if (heading) {
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                    setPadding(0, dp(8), 0, dp(8))
                } else {
                    TextViewCompat.setLineHeight(this, TypedValue.applyDimension(
                        TypedValue.COMPLEX_UNIT_SP, 22f, resources.displayMetrics).roundToInt())
                    setPadding(0, dp(0), 0, dp(12))
                }
            })
        }
    }

    private fun label(title: Int, size: Float, color: Int = ivory) = TextView(context).apply {
        if (title != 0) setText(title)
        textSize = size
        setTextColor(color)
    }

    private fun icon(drawable: Int) = ImageView(context).apply {
        setImageResource(drawable)
        imageTintList = ColorStateList.valueOf(champagne)
        scaleType = ImageView.ScaleType.FIT_CENTER
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private fun card() = column().apply {
        background = rounded(context.getColor(R.color.settings_card))
        clipToOutline = true
    }

    private fun LinearLayout.append(row: View) {
        if (isNotEmpty()) addView(View(context).apply {
            setBackgroundColor(0x33B5A484)
        }, LinearLayout.LayoutParams(-1, dp(1)).apply { marginStart = dp(44) })
        addView(row)
    }

    private fun applyBottomPadding() {
        val hasEqualizerFooter = equalizerFooter != null && page == Page.EQUALIZER
        val bottom = dp(16) + if (hasEqualizerFooter) 0 else {
            maxOf(clearance, if (page == null) keyboardOverlap else 0)
        }
        scroll?.let { scroller ->
            (scroller.layoutParams as? LayoutParams)?.let { params ->
                val footerSpace = if (hasEqualizerFooter) dp(57) + clearance else 0
                if (params.bottomMargin != footerSpace) {
                    params.bottomMargin = footerSpace
                    scroller.layoutParams = params
                }
            }
            // ScrollView's interception checks canScrollVertically(), whose range excludes
            // its bottom padding. Keep footer clearance inside the content so drags that
            // start on clickable rows can intercept even when only that clearance overflows.
            scroller.setPadding(0, scroller.paddingTop, 0, 0)
            scroller.getChildAt(0)?.let { content ->
                val original = if (page == Page.APPEARANCE) appearanceContentBottomPadding else 0
                content.setPadding(content.paddingLeft, content.paddingTop, content.paddingRight, original + bottom)
            }
        }
        equalizerFooter?.let { footer ->
            (footer.layoutParams as? LayoutParams)?.let { params ->
                if (params.bottomMargin != clearance) {
                    params.bottomMargin = clearance
                    footer.layoutParams = params
                }
            }
        }
    }

    private fun applyContentWidth() {
        val maxWidth = dp(if (landscape && (page == null || page == Page.APPEARANCE)) 940 else 580)
        val wanted = widthForLayout.takeIf { it > maxWidth }?.let { maxWidth } ?: -1
        val gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        screen?.let { frame ->
            val params = frame.layoutParams as LayoutParams
            if (params.width != wanted || params.gravity != gravity) {
                frame.layoutParams = LayoutParams(wanted, -1, gravity)
            }
            frame.findViewById<View>(R.id.search_pill)?.let { field ->
                val fieldParams = field.layoutParams as LinearLayout.LayoutParams
                val limit = dp(480)
                val fieldWidth = if (widthForLayout - fieldParams.leftMargin - fieldParams.rightMargin > limit)
                    limit else LayoutParams.MATCH_PARENT
                if (fieldParams.width != fieldWidth) {
                    fieldParams.width = fieldWidth
                    field.layoutParams = fieldParams
                }
            }
        }
    }

    private fun scrollTo(position: Int) {
        scroll?.let { target -> target.post { target.scrollTo(0, position) } }
    }

    private fun hideKeyboard() {
        context.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(windowToken, 0)
        requestFocus()
    }

    private fun rounded(color: Int, radiusDp: Int = 16) = GradientDrawable().apply {
        cornerRadius = dp(radiusDp).toFloat()
        setColor(color)
    }

    private fun ripple() = RippleDrawable(ColorStateList.valueOf(0x33B5A484), null, rounded(-1))

    private fun column() = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()
}
