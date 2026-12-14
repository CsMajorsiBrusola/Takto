package com.takto.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.ArrayAdapter
import androidx.activity.OnBackPressedCallback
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
import com.takto.app.library.LibraryState
import com.takto.app.library.LibraryViewModel
import com.takto.app.library.Track
import com.takto.app.playback.PlaybackConnection
import com.takto.app.playback.PlaybackState
import com.takto.app.playback.PlayerViewModel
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
        internal const val EXTRA_SHOW_PLAYER = "com.takto.app.SHOW_PLAYER"
        private const val STATE_SHOW_PLAYER = "show_player"
    }

    private lateinit var binding: ActivityMainBinding
    private lateinit var library: LibraryViewModel
    private lateinit var playback: PlaybackConnection
    private lateinit var portraitPlayer: PortraitPlayer
    private lateinit var trackAdapter: ArrayAdapter<String>
    private var displayedTracks = emptyList<Track>()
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
    ) { granted -> library.refresh(granted, force = false) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        library = ViewModelProvider(this)[LibraryViewModel::class.java]
        val playerModel = ViewModelProvider(this)[PlayerViewModel::class.java]
        playback = playerModel.playback
        portraitPlayer = PortraitPlayer(binding.playerScreen, playback, playerModel.artwork) { showPlayer(false) }
        onBackPressedDispatcher.addCallback(this, closePlayerOnBack)

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        trackAdapter = ArrayAdapter(this, R.layout.library_track)
        binding.trackList.adapter = trackAdapter
        binding.libraryAction.setOnClickListener {
            if (hasAudioPermission()) {
                library.refresh(true)
                playback.connect()
            } else {
                permissionRequest.launch(audioPermission)
            }
        }
        binding.trackList.setOnItemClickListener { _, _, position, _ ->
            if (playback.state.value.isConnected && position in displayedTracks.indices) {
                playback.play(displayedTracks, position)
                showPlayer(true)
            }
        }
        binding.openPlayer.setOnClickListener { showPlayer(true) }
        showPlayer(savedInstanceState?.getBoolean(STATE_SHOW_PLAYER) ?: intent.getBooleanExtra(EXTRA_SHOW_PLAYER, false))

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    combine(library.state, playback.state, ::Pair).collect { (libraryState, playbackState) ->
                        renderLibrary(libraryState, playbackState)
                        if (showingPlayer.value) portraitPlayer.render(playbackState)
                    }
                }
                launch { portraitPlayer.collectArtwork() }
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
                        .collectLatest { updateProgress ->
                            if (!updateProgress) return@collectLatest
                            while (isActive) {
                                portraitPlayer.renderProgress()
                                delay(125.milliseconds)
                            }
                        }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        val granted = hasAudioPermission()
        if (granted != library.state.value.hasPermission) library.refresh(granted, force = false)
        playback.connect()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra(EXTRA_SHOW_PLAYER, false)) showPlayer(true)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(STATE_SHOW_PLAYER, showingPlayer.value)
        super.onSaveInstanceState(outState)
    }

    private fun showPlayer(show: Boolean) {
        showingPlayer.value = show
        closePlayerOnBack.isEnabled = show
        binding.libraryScreen.isVisible = !show
        portraitPlayer.setVisible(show)
        if (show) portraitPlayer.render(playback.state.value)
    }

    private fun hasAudioPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, audioPermission) == PackageManager.PERMISSION_GRANTED

    private fun renderLibrary(libraryState: LibraryState, playbackState: PlaybackState) = with(binding) {
        libraryAction.isEnabled = !libraryState.isLoading
        libraryAction.setText(
            if (libraryState.hasPermission) R.string.refresh_library else R.string.grant_audio_access
        )
        val status = when {
            !libraryState.hasPermission -> R.string.audio_access_required
            libraryState.isLoading -> R.string.loading_library
            libraryState.hasError -> R.string.library_error
            libraryState.tracks.isEmpty() -> R.string.empty_library
            playbackState.connectionFailed -> R.string.playback_connection_error
            playbackState.hasPlaybackError -> R.string.playback_error
            else -> null
        }
        libraryStatus.text = status?.let(::getString).orEmpty()

        if (displayedTracks !== libraryState.tracks) {
            displayedTracks = libraryState.tracks
            trackAdapter.setNotifyOnChange(false)
            trackAdapter.clear()
            val unknownTitle = getString(R.string.unknown_track)
            val unknownArtist = getString(R.string.unknown_artist)
            trackAdapter.addAll(displayedTracks.map { track ->
                getString(
                    R.string.library_track_label,
                    track.metadata.title ?: unknownTitle,
                    track.metadata.artist ?: unknownArtist,
                )
            })
            trackAdapter.notifyDataSetChanged()
        }
        trackList.isEnabled = playbackState.isConnected
        val selected = displayedTracks.indexOfFirst { it.uri.toString() == playbackState.mediaId }
        val previous = trackList.checkedItemPosition
        if (previous != selected) {
            if (previous >= 0) trackList.setItemChecked(previous, false)
            if (selected >= 0) trackList.setItemChecked(selected, true)
        }
        openPlayer.isVisible = playbackState.mediaId != null
    }
}
