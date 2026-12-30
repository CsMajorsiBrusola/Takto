package com.takto.app

import android.Manifest
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Color
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.takto.app.databinding.ActivityMainBinding
import com.takto.app.databinding.ScreenPlayerBinding
import com.takto.app.library.CollectionPresenter
import com.takto.app.library.LibraryViewModel
import com.takto.app.playback.PlaybackConnection
import com.takto.app.playback.PlayerViewModel
import com.takto.app.ui.personalization.PreferredName
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.milliseconds

class MainActivity : AppCompatActivity() {
    companion object {
        private var hasOpened = false

        internal const val EXTRA_SHOW_PLAYER = "com.takto.app.SHOW_PLAYER"
        private const val STATE_SHOW_PLAYER = "show_player"
    }

    private lateinit var binding: ActivityMainBinding
    private lateinit var library: LibraryViewModel
    private lateinit var playback: PlaybackConnection
    private lateinit var player: PlayerPresenter
    private lateinit var collection: CollectionPresenter
    private val appearancePreferences by lazy { AppearanceSettingsPreferences(this) }
    private var appliedTheme = AppTheme.DARK
    private val appearancePreferenceListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        when (key) {
            AppearanceSettingsPreferences.THEME -> {
                val next = appearancePreferences.theme
                val nightModeUnchanged = (appliedTheme == AppTheme.LIGHT) == (next == AppTheme.LIGHT)
                appliedTheme = next
                AppThemeSettings.apply(this)
                if (nightModeUnchanged) recreate()
            }
            AppearanceSettingsPreferences.KEEP_SCREEN_ON -> syncKeepScreenOn()
            AppearanceSettingsPreferences.TRACK_DURATION -> {
                if (::collection.isInitialized) collection.refreshTrackDurationPreference()
            }
        }
    }
    private var overlaySearchKeyboard = false
    private var browseSearchVisible = false
    private var defaultSoftInputMode = 0
    private val showingPlayer = MutableStateFlow(false)
    private val closePlayerOnBack = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = showPlayer(false)
    }

    private val audioPermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        Manifest.permission.READ_MEDIA_AUDIO
    } else {
        Manifest.permission.READ_EXTERNAL_STORAGE
    }
    private val permissionRequest = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        library.refresh(granted, userRequested = setup == null)
        setup?.permissionResult(granted)
        if (granted) playback.retrySessionRestore()
    }

    private val playlistPhoto = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        collection.onPlaylistPhoto(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        AppThemeSettings.apply(this)
        appliedTheme = appearancePreferences.theme
        setTheme(if (appliedTheme == AppTheme.OLED) R.style.Theme_Takto_Oled else R.style.Theme_Takto)
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        defaultSoftInputMode = window.attributes.softInputMode
        binding = ActivityMainBinding.inflate(layoutInflater)
        binding.root.setBackgroundColor(AppThemeSettings.surfaceColor(this))
        setContentView(binding.root)
        library = ViewModelProvider(this)[LibraryViewModel::class.java]
        val playerModel = ViewModelProvider(this)[PlayerViewModel::class.java]
        playback = playerModel.playback
        val screen = ScreenPlayerBinding.inflate(layoutInflater, binding.root, false)
        player = PortraitPlayer(screen, playback, playerModel.artwork,
            liked = { it in library.state.value.likedSongUris },
            toggleLike = { library.setSongLiked(it, it !in library.state.value.likedSongUris) },
            songActions = { id -> collection.nowPlayingSongActions(id) { showPlayer(false) } },
            paletteCache = library.artworkPalettes,
            indexedTrack = { id ->
                val uri = android.net.Uri.parse(id)
                library.state.value.fullAlbumIndex?.albumFor(uri)?.tracks?.firstOrNull { it.uri == uri }
            },
            queueSourceName = { source, album ->
                when {
                    source?.startsWith("album:") == true ->
                        library.state.value.fullAlbumIndex?.byKey?.get(source.removePrefix("album:"))?.title
                            ?: album
                    source?.startsWith("playlist:") == true ->
                        library.state.value.playlists.firstOrNull {
                            it.playlist.id.toString() == source.removePrefix("playlist:")
                        }?.playlist?.name
                    source == "system:liked" -> library.likedPlaylistTitle
                    source == "home_recently_added" -> getString(R.string.now_queue_recently_added)
                    source == "global_search" -> getString(R.string.now_queue_search)
                    else -> null
                }?.takeIf { it.isNotBlank() } ?: getString(R.string.takto_portrait_songs)
            },
        ) { showPlayer(false) }
        val playerRoot = screen.root
        binding.playerSheet.addView(playerRoot)
        binding.playerSheet.canDragDown = { screen.root.scrollY == 0 }
        binding.playerSheet.onDragStarted = {
            binding.libraryScreen.root.visibility = android.view.View.VISIBLE
        }
        binding.playerSheet.onStateChanged = { state ->
            val expanded = state == PlayerSheetLayout.State.EXPANDED
            applyPlayerVisibilityState(expanded)
            if (expanded) {
                binding.libraryScreen.root.visibility = android.view.View.INVISIBLE
            } else {
                binding.libraryScreen.root.visibility = android.view.View.VISIBLE
                player.setVisible(false)
            }
        }
        collection = CollectionPresenter(
            binding.libraryScreen, library, playback, playerModel.artwork, lifecycleScope,
            WindowCompat.getInsetsController(window, binding.root),
            refresh = {
                if (hasAudioPermission()) {
                    library.refresh(true, userRequested = true)
                    playback.connect()
                } else permissionRequest.launch(audioPermission)
            },
            showPlayer = { showPlayer(true) },
            onMiniPlayerDrag = ::handleMiniPlayerDrag,
            pickPhoto = { playlistPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
            onBrowseSearchVisibilityChanged = { visible ->
                browseSearchVisible = visible
                syncSearchKeyboardMode()
            },
            saved = savedInstanceState,
        )
        onBackPressedDispatcher.addCallback(this, collection.back)
        onBackPressedDispatcher.addCallback(this, closePlayerOnBack)

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val barTypes = WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            val bars = insets.getInsets(barTypes)
            // Keep browse geometry independent of both the IME and transient bar visibility.
            val libraryBars = if (overlaySearchKeyboard) insets.getInsetsIgnoringVisibility(barTypes) else bars
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            val bottom = if (overlaySearchKeyboard) libraryBars.bottom else maxOf(libraryBars.bottom, ime.bottom)
            binding.libraryScreen.root.setPadding(libraryBars.left, 0, libraryBars.right, bottom)
            collection.onStatusInset(libraryBars.top)
            collection.onImeInsets((ime.bottom - bottom).coerceAtLeast(0))
            playerRoot.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            (player as? PortraitPlayer)?.onInsetsChanged()
            insets
        }

        showPlayer(
            savedInstanceState?.getBoolean(STATE_SHOW_PLAYER) ?: intent.getBooleanExtra(EXTRA_SHOW_PLAYER, false),
            animate = false,
        )

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    val catalog = library.state.map { state ->
                        if (state.scanProgress == null) state else state.copy(scanProgress = null)
                    }.distinctUntilChanged()
                    combine(catalog, playback.state, ::Pair).collect { (libraryState, playbackState) ->
                        collection.render(libraryState, playbackState)
                        syncKeepScreenOn(playbackState)
                        if (showingPlayer.value) player.render(playbackState)
                    }
                }
                launch { library.state.collect { setup?.renderScan(it) } }
                launch { player.collectArtwork() }
                launch {
                    combine(
                        library.state.map { it.tracks }.distinctUntilChanged(),
                        playback.state.map { it.isConnected }.distinctUntilChanged(),
                    ) { tracks, connected -> if (connected) tracks else emptyList() }
                        .collect(playback::refreshQueueMetadata)
                }
                launch {
                    combine(showingPlayer, playback.state) { visible, state -> visible && state.isPlaying }
                        .distinctUntilChanged()
                        .collectLatest { running ->
                            if (!running) return@collectLatest
                            while (isActive) {
                                player.renderProgress()
                                delay(125.milliseconds)
                            }
                        }
                }
            }
        }
        if (BuildConfig.BUILD_TYPE != "instrumentation") {
            if (!showingPlayer.value && !PreferredName(this).completed) {
                val intro = FirstLaunch(this, savedInstanceState, ::hasAudioPermission,
                    request = { permissionRequest.launch(audioPermission) },
                    scan = { setup?.renderScan(library.state.value) },
                    done = ::closeSetup)
                setup = intro
                binding.root.importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                addContentView(intro, android.view.ViewGroup.LayoutParams(-1, -1))
                onBackPressedDispatcher.addCallback(this, intro.back)
                intro.start()
            }
            val firstLaunch = !hasOpened && savedInstanceState == null &&
                intent.action == Intent.ACTION_MAIN && intent.hasCategory(Intent.CATEGORY_LAUNCHER)
            hasOpened = true
            if (firstLaunch && !showingPlayer.value) {
                val logo = LaunchLogo(this)
                launchLogo = logo
                addContentView(logo, android.view.ViewGroup.LayoutParams(-1, -1))
                if (Build.VERSION.SDK_INT >= 31) {
                    logo.postDelayed({ if (launchLogo === logo) finishLaunch() }, 2200L)
                    splashScreen.setOnExitAnimationListener { splash ->
                        splash.remove()
                        if (launchLogo === logo) logo.play(::finishLaunch)
                    }
                } else {
                    logo.post { if (launchLogo === logo) logo.play(::finishLaunch) }
                }
            }

        }
    }

    private var launchLogo: LaunchLogo? = null
    private var setup: FirstLaunch? = null

    private fun closeSetup() {
        val intro = setup ?: return
        setup = null
        intro.back.remove()
        (intro.parent as? android.view.ViewGroup)?.removeView(intro)
        binding.root.importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        ViewCompat.requestApplyInsets(binding.root)
    }

    private fun finishLaunch() {
        val logo = launchLogo ?: return
        launchLogo = null
        (logo.parent as? android.view.ViewGroup)?.removeView(logo)
    }

    override fun onStart() {
        super.onStart()
        getSharedPreferences(AppearanceSettingsPreferences.PREFERENCES, MODE_PRIVATE)
            .registerOnSharedPreferenceChangeListener(appearancePreferenceListener)
        player.setActive(true)
        collection.setActive(!showingPlayer.value)
        val granted = hasAudioPermission()
        if (granted != library.state.value.hasPermission) {
            library.refresh(granted, force = false)
            if (granted) playback.retrySessionRestore()
        }
        playback.connect()
    }

    override fun onResume() {
        super.onResume()
        syncKeepScreenOn()
    }

    override fun onPause() {
        syncKeepScreenOn(foreground = false)
        super.onPause()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra(EXTRA_SHOW_PLAYER, false)) {
            closeSetup()
            showPlayer(true)
            finishLaunch()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        setup?.save(outState)
        collection.save(outState)
        outState.putBoolean(STATE_SHOW_PLAYER, showingPlayer.value)
        super.onSaveInstanceState(outState)
    }

    @Suppress("DEPRECATION")
    private fun configurePlayerBars() {
        val color = Color.TRANSPARENT
        window.statusBarColor = color
        window.navigationBarColor = color
        if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        WindowCompat.getInsetsController(window, binding.root).apply {
            val light = AppThemeSettings.lightSystemBars(this@MainActivity)
            isAppearanceLightStatusBars = light
            isAppearanceLightNavigationBars = light
        }
    }

    private fun syncKeepScreenOn(
        state: com.takto.app.playback.PlaybackState = playback.state.value,
        foreground: Boolean = lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED),
    ) {
        if (!::binding.isInitialized) return
        if (foreground && appearancePreferences.keepScreenOn && state.isPlaying) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    private fun applyPlayerVisibilityState(show: Boolean) {
        volumeControlStream = if (show) android.media.AudioManager.STREAM_MUSIC
            else android.media.AudioManager.USE_DEFAULT_STREAM_TYPE
        configurePlayerBars()
        showingPlayer.value = show
        syncSearchKeyboardMode()
        closePlayerOnBack.isEnabled = show
        collection.setActive(!show && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
    }

    private fun handleMiniPlayerDrag(event: android.view.MotionEvent) {
        if (!binding.playerSheet.isDragging && event.actionMasked == android.view.MotionEvent.ACTION_MOVE) {
            player.setVisible(true)
            player.render(playback.state.value)
        }
        binding.playerSheet.onExternalDragEvent(event)
    }

    private fun showPlayer(show: Boolean, animate: Boolean = true) {
        applyPlayerVisibilityState(show)
        if (show) {
            player.setVisible(true)
            player.render(playback.state.value)
            binding.playerSheet.expand(animate = animate)
        } else {
            binding.libraryScreen.root.visibility = android.view.View.VISIBLE
            binding.playerSheet.collapse(animate = animate)
            if (!animate) player.setVisible(false)
        }
    }

    private fun syncSearchKeyboardMode() {
        val overlay = browseSearchVisible && !showingPlayer.value
        if (overlaySearchKeyboard == overlay) return
        overlaySearchKeyboard = overlay
        window.setSoftInputMode(if (overlay) {
            (defaultSoftInputMode and LayoutParams.SOFT_INPUT_MASK_ADJUST.inv()) or
                LayoutParams.SOFT_INPUT_ADJUST_NOTHING
        } else defaultSoftInputMode)
        ViewCompat.requestApplyInsets(binding.root)
    }

    private fun hasAudioPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, audioPermission) == PackageManager.PERMISSION_GRANTED

    override fun onStop() {
        getSharedPreferences(AppearanceSettingsPreferences.PREFERENCES, MODE_PRIVATE)
            .unregisterOnSharedPreferenceChangeListener(appearancePreferenceListener)
        syncKeepScreenOn(foreground = false)
        finishLaunch()
        collection.setActive(false)
        player.setActive(false)
        super.onStop()
    }

    override fun onDestroy() {
        collection.dispose()
        player.dispose()
        super.onDestroy()
    }
}
