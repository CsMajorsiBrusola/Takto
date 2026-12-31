package com.takto.app.library

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.util.Log
import android.os.Bundle
import android.text.format.DateUtils
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.core.net.toUri
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import com.takto.app.ui.pillAnimationsEnabled
import com.takto.app.AppearanceSettingsPreferences
import com.takto.app.AppThemeSettings
import com.takto.app.R
import com.takto.app.TaktoApplication
import com.takto.app.databinding.AlbumTrackBinding
import com.takto.app.databinding.ScreenLibraryBinding
import com.takto.app.playback.LocalArtwork
import com.takto.app.playback.PlaybackConnection
import com.takto.app.playback.PlaybackState
import com.takto.app.ui.settings.SettingsPage
import com.takto.app.ui.home.HomePage
import com.takto.app.ui.personalization.PreferredName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Calendar
import java.util.TimeZone
import androidx.core.graphics.drawable.toDrawable
import kotlin.time.Duration.Companion.milliseconds
import androidx.core.content.edit

private const val RECENTLY_ADDED_KEY = "home_recently_added"

internal class CollectionPresenter(
    private val ui: ScreenLibraryBinding,
    private val model: LibraryViewModel,
    private val playback: PlaybackConnection,
    private val artwork: LocalArtwork,
    private val scope: CoroutineScope,
    private val insets: WindowInsetsControllerCompat,
    private val refresh: () -> Unit,
    private val showPlayer: () -> Unit,
    private val onMiniPlayerDrag: ((MotionEvent) -> Unit)? = null,
    pickPhoto: () -> Unit = {},
    private val onBrowseSearchVisibilityChanged: (Boolean) -> Unit,
    saved: Bundle?,
) {
    private val context = ui.root.context
    private val inflater = LayoutInflater.from(context)
    private val adapter = Tracks()
    private val viewPreferences = context.getSharedPreferences("library_view", 0)
    private var viewMode = LibraryViewMode.entries.firstOrNull {
        it.name == viewPreferences.getString("mode", null)
    } ?: LibraryViewMode.FLOW
    private var browseList: LibraryBrowseList? = null
    private var menuOpen = false
    private var viewMenu: LibraryViewMenu
    private var source: List<Album>? = null
    private var focusKey = saved?.getString("collection.focus")
    private var detailKey = saved?.getString("collection.album")
    private var listPosition = saved?.getInt("collection.row") ?: 0
    private var detail: Album? = null
    private var trackAlbum: Album? = null
    private var visibleTracks = emptyList<Track>()
    private var collectionPositions = emptyMap<String, Int>()
    private var restoredTrack = saved?.getString("collection.trackUri")
    private var refreshAnimation: ValueAnimator? = null
    private var mediaId: String? = null
    private enum class Category { ALL, ALBUMS, PLAYLISTS, SINGER }
    private var category = Category.entries.firstOrNull { it.name == saved?.getString("collection.category") }
        ?: Category.ALL

    private enum class Destination { HOME, LIBRARY, SEARCH, SETTINGS }
    private var destination = saved?.getString("collection.destination")?.let(Destination::valueOf)
        ?: Destination.HOME
    private var homeAlbumTrack = saved?.getString("collection.homeAlbumTrack")
    private var lastLibrary: LibraryState? = null
    private var lastPlayer: PlaybackState? = null
    private var active = false
    private val appearance = LibraryAppearanceController(ui, model, scope)
    private val trackMotion = TrackSelectionMotion(ui, ::syncBack)
    private var playlistModal = false
    private var singerKey = saved?.getString("collection.singer")
    private var singerPosition = saved?.getInt("collection.singerPosition") ?: 0
    private val workflows = PlaylistWorkflow(context, model, artwork, scope, pickPhoto, { shown ->
        playlistModal = shown
        syncFlowActive()
    }, {
        lastLibrary?.let { renderLibrary(it, lastPlayer?.connectionFailed == true) }
    })
    private val songActions = LibrarySongActions(context, model, scope, artwork, workflows, playback::enqueue)

    fun nowPlayingSongActions(mediaId: String, closePlayer: () -> Unit): List<com.takto.app.NowPlayingAction> {
        val uri = mediaId.toUri()
        val album = model.state.value.fullAlbumIndex?.albumFor(uri) ?: return emptyList()
        val track = album.tracks.firstOrNull { it.uri == uri } ?: return emptyList()
        val singer = singerFor(track)
        return buildList {
            add(com.takto.app.NowPlayingAction(R.string.now_go_to_album, R.drawable.ic_player_artwork) {
                closePlayer()
                goToSongAlbum(album)
            })
            if (singer != null) {
                add(com.takto.app.NowPlayingAction(R.string.now_go_to_artist, R.drawable.ic_settings_profile) {
                    closePlayer()
                    goToSongArtist(singer)
                })
            }
            add(com.takto.app.NowPlayingAction(R.string.song_action_playlist, R.drawable.song_action_playlist) {
                songActions.showPlaylists(track)
            })
            add(com.takto.app.NowPlayingAction(R.string.song_action_next, R.drawable.ic_player_next) {
                songActions.queue(track, next = true)
            })
            add(com.takto.app.NowPlayingAction(R.string.song_action_queue, R.drawable.song_action_queue) {
                songActions.queue(track, next = false)
            })
            add(com.takto.app.NowPlayingAction(R.string.song_action_info, R.drawable.song_action_info) {
                songActions.showInfo(track)
            })
        }
    }

    private fun showSongMenu(anchor: View, track: Track) {
        val album = model.state.value.fullAlbumIndex?.albumFor(track.uri)
        val singer = singerFor(track)
        songActions.show(
            anchor, track,
            goToAlbum = album?.let { { goToSongAlbum(it, selectAlbums = true) } },
            goToArtist = singer?.let { { goToSongArtist(it, closeTracklist = true) } },
        )
    }

    private fun singerFor(track: Track): Album? = model.catalog.value?.groups?.values?.firstOrNull { group ->
        group.cassette.key != "singer:unknown" && group.cassette.tracks.any { it.uri == track.uri }
    }?.cassette

    private fun goToSongAlbum(album: Album, selectAlbums: Boolean = false) {
        navigate(Destination.LIBRARY)
        if (selectAlbums && category != Category.ALBUMS) selectCategory(Category.ALBUMS)
        openHomeCollection(album)
    }

    private fun goToSongArtist(singer: Album, closeTracklist: Boolean = false) {
        navigate(Destination.LIBRARY)
        if (closeTracklist && detail != null) closeAlbum(animate = false)
        selectCategory(Category.SINGER)
        enterSinger(singer)
    }

    fun onPlaylistPhoto(uri: android.net.Uri?) = workflows.onPhoto(uri)

    fun refreshTrackDurationPreference() = adapter.notifyDataSetChanged()

    private fun syncFlowActive() {
        val enabled = active && ui.browse.isVisible && (!playlistModal || detail != null)
        val deck = destination == Destination.LIBRARY && viewMode == LibraryViewMode.FLOW
        browseList?.setFastScrolling(model.localMusicPreferences.load().fastScroll)
        appearance.show(active, deck && ui.browse.isVisible, destination == Destination.SETTINGS)
        val backdrop = when {
            homeSlot.isVisible -> homeBackdrop
            deck -> appearance.deckBackdrop
            else -> appBackdrop
        }
        if (ui.root.background !== backdrop) ui.root.background = backdrop
        ui.flow.setActive(enabled && browseList == null)
        ui.title.suspendScroll(!enabled || ui.flow.isScrolling)
        ui.artist.suspendScroll(!enabled || ui.flow.isScrolling)
    }
    private var focusIndex = saved?.getInt("collection.focusIndex") ?: 0
    private val ivory = context.getColor(R.color.takto_portrait_primary)
    private val gold = context.getColor(R.color.player_champagne)
    private val appearanceSettings = AppearanceSettingsPreferences(context)
    private val global = GlobalSearchPage(context, artwork, scope, insets, saved,
        model::setGlobalSearch, ::openGlobalCollection, { tracks, index ->
            playTracks(tracks, index, null, "global_search")
        }, ::showSongMenu)
    private val settings = SettingsPage(
        context,
        ui.appearanceSettings.root.also { ui.root.removeView(it) },
        refresh,
        { model.fullRescan(model.state.value.hasPermission) },
        { model.rebuild(model.state.value.hasPermission) },
        model::musicFolders,
        model.localMusicPreferences::load,
        { excluded ->
            model.localMusicPreferences.saveFolders(excluded)
            model.refresh(model.state.value.hasPermission, force = true, userRequested = true)
        },
        { preferences ->
            val current = model.localMusicPreferences.load()
            if (preferences.fastScroll != current.fastScroll) model.localMusicPreferences.saveFastScroll(preferences.fastScroll)
            if (preferences.ignoreLeadingArticles != current.ignoreLeadingArticles) {
                model.localMusicPreferences.saveIgnoreLeadingArticles(preferences.ignoreLeadingArticles)
                model.setIgnoreLeadingArticles(preferences.ignoreLeadingArticles)
            }
            if (preferences.filterNonMusic != current.filterNonMusic) model.localMusicPreferences.saveFilterNonMusic(preferences.filterNonMusic)
            if (preferences.minimumDurationSeconds != current.minimumDurationSeconds) model.localMusicPreferences.saveMinimumDuration(preferences.minimumDurationSeconds)
            model.refresh(model.state.value.hasPermission, force = true, userRequested = true)
        },
        { model.state.value.hasPermission },
        playback,
        saved,
    )
    private val settingsSlot = FrameLayout(context).apply {
        clipChildren = false
        clipToPadding = false
        addView(settings, FrameLayout.LayoutParams(-1, -1))
    }
    private val preferredName = PreferredName(context)
    private val homeBackdrop = LibraryBackdrop(context)
    private val appBackdrop = AppThemeSettings.surfaceColor(context).toDrawable()
        .also { ui.root.background = it }
    private val appSurfaceColor = AppThemeSettings.surfaceColor(context)
    private var statusInset = 0
    private val home = HomePage(
        context, artwork, scope, playback, showPlayer,
        { navigate(Destination.LIBRARY) }, ::openHomeCollection,
        playAdded = { tracks, index -> playTracks(tracks, index, false, RECENTLY_ADDED_KEY) },
        onAddedActions = ::showSongMenu,
        openAdded = { observeRecentlyAdded(open = true) },
        saved = saved,
        onPlaySuggestion = ::playHomeSuggestion,
    ).apply {
        onPlaybackPalette = { id, bitmap ->
            homeCover = FocusedLibraryArtwork(id, bitmap)
            updateHomeBackdrop(playback.state.value)
        }
    }
    private val homeSlot = FrameLayout(context).apply {
        clipChildren = false
        clipToPadding = false
        addView(home, FrameLayout.LayoutParams(-1, -1))
    }
    private var homeJob: Job? = null
    private var addedDetailJob: Job? = null
    private var homeCollections = HomeCollections()
    private var homeSuggestion: Track? = null
    private var homeSuggestionPlayback: Job? = null
    private val homeRepository by lazy { (context.applicationContext as TaktoApplication).libraryRepository }
    private var homeHistoryReady = false
    private var homeHistoryUnavailable = false
    private val homeHistory by lazy {
        (context.applicationContext as TaktoApplication).listeningHistory.observeRecent()
            .map { Result.success(it) }
            .catch { error ->
                Log.w("HomeCollections", "Could not read listening history", error)
                emit(Result.failure(error))
            }
            .shareIn(scope, SharingStarted.Lazily, replay = 1)
    }
    private var homePaletteJob: Job? = null
    private var homePaletteId: String? = null
    private var homePalette: ArtworkPalette? = null
    private var homeCover: FocusedLibraryArtwork? = null
    private var playbackPaletteId: String? = null
    private var playbackPaletteJob: Job? = null

    private fun updatePlaybackPalette(player: PlaybackState) {
        val id = player.mediaId?.takeUnless { player.hasPlaybackError }
        if (id == playbackPaletteId) return
        playbackPaletteId = id
        playbackPaletteJob?.cancel()
        playbackPaletteJob = null
        if (id == null) {
            model.setPlaybackPalette(null)
            return
        }

        val key = "home:$id"
        model.artworkPalettes.cached(key)?.let {
            model.setPlaybackPalette(it.palette)
            return
        }
        playbackPaletteJob = scope.launch {
            try {
                val bitmap = artwork.lookup(id.toUri(), 128).bitmap
                val palette = bitmap?.let { model.artworkPalettes.palette(it, key) }
                if (playbackPaletteId == id &&
                    playback.state.value.mediaId == id &&
                    !playback.state.value.hasPlaybackError
                ) {
                    model.setPlaybackPalette(palette)
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: RuntimeException) {
                Log.w("ArtworkPalette", "Could not derive the playback artwork palette", error)
                if (playbackPaletteId == id && playback.state.value.mediaId == id) {
                    model.setPlaybackPalette(null)
                }
            } finally {
                if (playbackPaletteId == id) playbackPaletteJob = null
            }
        }
    }

    private fun renderHomePlayback(player: PlaybackState) {
        val id = player.mediaId
        val state = lastLibrary
        val track = id?.toUri()?.let { uri ->
            state?.fullAlbumIndex?.albumFor(uri)?.tracks?.firstOrNull { it.uri == uri }
        }
        val waitingForLibrary = state?.let { it.hasPermission && it.isLoading && it.tracks.isEmpty() } == true
        val waitingForHistory = state?.let { it.hasPermission && !it.hasError && !homeHistoryReady } == true
        val firstListen = state?.let { it.hasPermission && it.fullAlbumIndex != null && it.tracks.isNotEmpty() } == true &&
            homeHistoryReady && !homeHistoryUnavailable && !homeCollections.hasListeningHistory
        home.renderPlayback(player, track, loading = id == null && !player.hasPlaybackError &&
            !player.connectionFailed && (!player.isConnected || waitingForLibrary || waitingForHistory),
            firstListen = firstListen)
        updateHomeBackdrop(player)
    }

    private fun openHomeCollection(album: Album) {
        stopRecentlyAdded()
        homeAlbumTrack = album.tracks.firstOrNull()?.uri?.toString()
        openAlbum(album, animate = false)
    }

    private fun openRecentlyAdded(tracks: List<Track>) {
        val current = detail
        if (current?.key == RECENTLY_ADDED_KEY && current.tracks == tracks) return
        if (current != null) listPosition = ui.trackList.focusedPosition
        openAlbum(Album(RECENTLY_ADDED_KEY, context.getString(R.string.home_recently_added),
            null, false, tracks), animate = false)
    }

    private fun observeRecentlyAdded(open: Boolean = false) {
        if (!active || !model.state.value.hasPermission || addedDetailJob?.isActive == true) return
        if (!open && detailKey != RECENTLY_ADDED_KEY) return
        addedDetailJob = scope.launch {
            model.observeRecentlyAddedTracklist()
                .catch { error ->
                    Log.w("HomeCollections", "Could not read recently added tracks", error)
                    emit(emptyList())
                }
                .collect { tracks ->
                    if (destination != Destination.HOME) return@collect
                    if (tracks.isEmpty()) closeAlbum(false) else openRecentlyAdded(tracks)
                }
        }
    }

    private fun stopRecentlyAdded() {
        addedDetailJob?.cancel()
        addedDetailJob = null
    }

    private fun renderHomeSections(state: LibraryState) {
        val preview = model.recentlyAddedPreview.value.takeIf { state.hasPermission }
        val firstScan = state.isLoading && state.tracks.isEmpty() && !state.hasError
        val ready = state.hasPermission && state.fullAlbumIndex != null
        home.musicAccess(state.hasPermission, refresh)
        home.renderCollections(
            homeCollections.recent.takeIf { ready }.orEmpty(),
            homeCollections.rediscover.takeIf { ready },
            preview?.tracks.orEmpty(),
            historyLoading = state.hasPermission && !state.hasError && (!homeHistoryReady || firstScan),
            addedLoading = state.hasPermission && !state.hasError && preview?.unavailable != true &&
                (preview == null || (preview.tracks.isEmpty() && firstScan)),
            hasMoreAdded = preview?.hasMore == true,
            addedUnavailable = !state.hasPermission || preview?.unavailable == true ||
                (state.hasError && preview?.tracks.isNullOrEmpty()),
            historyUnavailable = homeHistoryUnavailable || !state.hasPermission || (state.hasError && !ready),
            suggestedTrack = homeSuggestion?.takeIf { ready && state.containsSuggestion(it) },
        )
    }

    private fun syncHome() {
        val visible = destination == Destination.HOME && detailKey == null
        homeSlot.isVisible = visible
        home.show(visible, active)
        home.setAdaptiveCardPalette(model.playbackPalette.value, model.appearancePreferences.load())
        if (!visible || !active) {
            homeJob?.cancel()
            homeJob = null
            homeSuggestionPlayback?.cancel()
            homeSuggestionPlayback = null
            homePaletteJob?.cancel()
            homePaletteJob = null
            if (homePalette == null) homePaletteId = null
            return
        }
        renderHomePlayback(playback.state.value)
        if (homeJob != null) return
        renderHomeSections(model.state.value)
        homeJob = scope.launch {
            val clock = MutableStateFlow(System.currentTimeMillis())
            launch {
                while (isActive) {
                    val now = System.currentTimeMillis()
                    clock.value = now
                    delay((60_000 - Math.floorMod(now, 60_000L)).milliseconds)
                }
            }
            launch {
                combine(preferredName.changes, clock.map {
                    Calendar.getInstance().apply { timeInMillis = it }.get(Calendar.HOUR_OF_DAY)
                }.distinctUntilChanged(), ::Pair).collect { (_, hour) -> home.setGreeting(preferredName.value.orEmpty(), hour) }
            }
            launch {
                model.recentlyAddedPreview.collect {
                    renderHomeSections(model.state.value)
                }
            }
            val library = model.state.distinctUntilChanged { previous, next ->
                previous.fullAlbumIndex === next.fullAlbumIndex &&
                    previous.tracks === next.tracks && previous.hasPermission == next.hasPermission &&
                    previous.isLoading == next.isLoading && previous.browse.isUpdating == next.browse.isUpdating &&
                    previous.hasError == next.hasError &&
                    previous.playlists == next.playlists && previous.likedSongUris == next.likedSongUris
            }
            val day = clock.map { now ->
                Math.floorDiv(now + TimeZone.getDefault().getOffset(now), 86_400_000L)
            }.distinctUntilChanged()
            val collectionLibrary = library.map { state ->
                withContext(Dispatchers.Default) {
                    state to playlistCassettes(state.copy(browse = LibraryBrowseState()),
                        model.playlists, model.likedPlaylistTitle)
                }
            }
            combine(collectionLibrary, homeHistory, playback.state.map { it.mediaId }.distinctUntilChanged(), day) {
                    (state, playlists), recent, current, epochDay ->
                val collections = withContext(Dispatchers.Default) {
                    model.homeCollectionSelector.select(state, playlists, recent.getOrNull().orEmpty(), current, epochDay)
                }
                val ready = state.hasPermission && state.fullAlbumIndex != null &&
                    !state.isLoading && !state.browse.isUpdating && !state.hasError
                val suggestion = if (ready && collections.rediscover == null && state.tracks.isNotEmpty()) {
                    findHomeSuggestion(state)
                } else null
                Triple(collections to suggestion, ready, recent.isFailure)
            }.distinctUntilChanged().collect { (content, ready, unavailable) ->
                val (sections, suggestion) = content
                val historyReady = ready || unavailable || (homeHistoryReady && model.state.value.hasPermission)
                val playbackCardChanged = homeHistoryReady != historyReady ||
                    homeHistoryUnavailable != unavailable ||
                    homeCollections.hasListeningHistory != sections.hasListeningHistory
                homeCollections = sections
                if (ready) homeSuggestion = suggestion
                homeHistoryReady = historyReady
                homeHistoryUnavailable = unavailable
                if (playbackCardChanged) renderHomePlayback(playback.state.value)
                renderHomeSections(model.state.value)
            }
        }
    }

    private suspend fun findHomeSuggestion(state: LibraryState, unavailable: Track? = null): Track? =
        try {
            homeRepository.sessionSuggestion(context.contentResolver, state.tracks, unavailable)
        } catch (error: kotlinx.coroutines.CancellationException) {
            throw error
        } catch (error: RuntimeException) {
            Log.w("HomeCollections", "Could not choose a local track", error)
            null
        }

    private fun playHomeSuggestion(track: Track) {
        if (homeSuggestionPlayback?.isActive == true) return
        homeSuggestionPlayback = scope.launch {
            if (model.state.value.containsSuggestion(track) &&
                homeRepository.isSuggestionPlayable(context.contentResolver, track) &&
                model.state.value.containsSuggestion(track)) {
                playTracks(listOf(track), 0, false, "home_suggestion")
                return@launch
            }
            val state = model.state.value
            homeSuggestion = findHomeSuggestion(state, unavailable = track)
            renderHomeSections(state)
            Toast.makeText(context, R.string.playback_error, Toast.LENGTH_SHORT).show()
        }
    }

    private fun LibraryState.containsSuggestion(track: Track): Boolean =
        hasPermission && tracks.any { it.uri == track.uri && it.volume == track.volume }

    private fun updateHomeBackdrop(player: PlaybackState) {
        if (!active || !homeSlot.isVisible) return
        val style = model.appearancePreferences.load()
        val id = player.mediaId.takeUnless { player.hasPlaybackError }
        if (id != homePaletteId || style.style == LibraryBackgroundStyle.CARBON) {
            homePaletteId = null
            homePalette = null
            homePaletteJob?.cancel()
            homePaletteJob = null
        }
        homeBackdrop.show(style, homePalette)
        home.setTopOverlay(statusInset, homeBackdrop.topTint)
        val cover = homeCover?.takeIf { it.key == id } ?: return
        if (style.style == LibraryBackgroundStyle.CARBON || homePaletteJob != null || id == homePaletteId) return
        val key = "home:$id"
        homePaletteId = id
        homePaletteJob = scope.launch {
            try {
                homePalette = model.artworkPalettes.palette(cover.bitmap, key)
                homeBackdrop.show(style, homePalette)
                home.setTopOverlay(statusInset, homeBackdrop.topTint)
            } finally {
                homePaletteJob = null
            }
        }
    }

    private fun openGlobalCollection(album: Album) {
        source = null
        ui.flow.submit(listOf(album), album.key, artwork)
        openAlbum(album, animate = false)
    }

    val back = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            if (viewMenu.close()) return
            if (ViewCompat.getRootWindowInsets(ui.root)?.isVisible(WindowInsetsCompat.Type.ime()) == true) {
                insets.hide(WindowInsetsCompat.Type.ime())
                return
            }
            when {
                destination == Destination.SETTINGS && settings.back() -> Unit
                destination == Destination.SEARCH && detail != null -> closeAlbum(false)
                destination == Destination.HOME && detailKey != null -> closeAlbum(false)
                destination != Destination.LIBRARY -> navigate(Destination.LIBRARY)
                detail != null -> closeAlbum()
                ui.detail.isVisible -> Unit
                singerKey != null -> leaveSinger()
            }
        }
    }

    init {
        ui.trackList.adapter = adapter
        ui.trackAlbumTitle.marqueeAfterLastLine = true
        ui.trackArtwork.onMetadataBrightChanged = { _ ->
            ui.trackAlbumTitle.setTextColor(ivory)
            ui.trackAlbumArtist.setTextColor(ivory)
            ui.trackAlbumStatistics.setTextColor(ivory)
        }
        ui.trackList.setOnItemClickListener { _, _, position, _ ->
            visibleTracks.getOrNull(ui.trackList.trackPosition(position))
                ?.let { track -> collectionPositions[track.uri.toString()]?.let { play(it, openPlayer = false) } }
        }
        ui.trackList.isTrackLiked = { position ->
            visibleTracks.getOrNull(position)?.uri?.toString() in model.state.value.likedSongUris
        }
        ui.trackList.onSwipeQueue = { position ->
            visibleTracks.getOrNull(position)?.let { track ->
                if (songActions.queue(track, next = false)) {
                    Toast.makeText(context, R.string.song_swipe_queued, Toast.LENGTH_SHORT).show()
                }
            }
        }
        ui.trackList.onSwipeLike = { position ->
            visibleTracks.getOrNull(position)?.uri?.toString()?.let { uri ->
                model.setSongLiked(uri, uri !in model.state.value.likedSongUris)
            }
        }
        ui.trackAnchor.setOnClickListener { closeAlbum() }
        ui.trackBack.setOnClickListener { closeAlbum() }
        ui.trackPlay.setOnClickListener { play(0, shuffle = false) }
        ui.trackShuffle.setOnClickListener {
            detail?.tracks?.indices?.takeUnless { it.isEmpty() }?.let { play(it.random(), shuffle = true) }
        }
        ui.trackActions.setOnClickListener { detail?.playlist?.let(workflows::options) }
        ui.flow.onScrolling = { scrolling ->
            ui.title.suspendScroll(scrolling)
            ui.artist.suspendScroll(scrolling)
        }
        ui.categoryAll.setOnClickListener { selectCategory(Category.ALL) }
        ui.categoryAlbums.setOnClickListener { selectCategory(Category.ALBUMS) }
        ui.categoryPlaylists.setOnClickListener { selectCategory(Category.PLAYLISTS) }
        ui.categorySinger.setOnClickListener { selectCategory(Category.SINGER) }
        ui.singerBack.setOnClickListener { leaveSinger() }
        ui.sortToggle.setOnClickListener { sortCollections(!model.collectionDescending) }
        syncCategorySelection()
        ui.flow.onFocus = focus@ { album ->
            if (destination != Destination.SEARCH) {
                if (browseList != null) return@focus
                focusKey = album.key
                focusIndex = ui.flow.selectedIndex
                showCaption(album)
            }
        }
        ui.flow.onArtworkFocusChanged = appearance::focusChanged
        ui.flow.onFocusedArtwork = appearance::focused
        ui.flow.onNearbyArtwork = appearance::nearbyArtwork
        ui.flow.onOpen = ::openBrowseItem
        ui.filter.setOnClickListener {
            browseList?.focusedKey?.let { focusKey = it }
            refresh()
        }
        viewMenu = LibraryViewMenu(ui.headingControls, ui.libraryViewMode, viewMode,
            onSelect = ::switchView, onOpenChanged = { open ->
                menuOpen = open
                syncBack()
            })
        ui.openPlayer.setOnClickListener { showPlayer() }
        attachMiniSwipeUp()
        ui.miniCover.clipToOutline = true
        ui.toggle.setOnClickListener { playback.togglePlayback() }
        ui.miniNext.setOnClickListener { playback.next() }
        ui.root.addView(global, ui.root.indexOfChild(ui.footer), LinearLayout.LayoutParams(-1, 0, 1f))
        ui.root.addView(settingsSlot, ui.root.indexOfChild(ui.footer), LinearLayout.LayoutParams(-1, 0, 1f))
        ui.root.addView(homeSlot, ui.root.indexOfChild(ui.footer), LinearLayout.LayoutParams(-1, 0, 1f))
        ui.navSearch.setOnClickListener { navigate(Destination.SEARCH) }
        ui.navHome.setOnClickListener { navigate(Destination.HOME) }
        ui.navLibrary.setOnClickListener { navigate(Destination.LIBRARY) }
        ui.navSettings.setOnClickListener { navigate(Destination.SETTINGS) }
        ui.footer.attachCaption(ui.info)
        ui.footer.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (bottom - top != oldBottom - oldTop) {
                onImeInsets(imeOverlap)
                // Extend the Settings viewport inside its slot while the footer keeps its normal layout.
                settings.updateLayoutParams<FrameLayout.LayoutParams> { bottomMargin = -ui.footer.height }
                settings.setFooterClearance(ui.footer.height)
                home.setFooterClearance(ui.footer.height)
                ui.trackList.setBottomClearance(ui.footer.height)
                browseList?.setFooterClearance(ui.footer.height)
                syncScrollingStage()
            }
        }
        if (destination == Destination.SEARCH) global.activate(true)
        syncDestination()
        scope.launch {
            model.catalog.collect { catalog ->
                if (catalog != null) {
                    renderLibrary(model.state.value, lastPlayer?.connectionFailed == true)
                }
            }
        }
        scope.launch {
            model.manualRefreshResult.collect { showRefreshResult() }
        }
        scope.launch {
            model.globalSearch.collect { result ->
                if (destination == Destination.SEARCH) {
                    if (result == null || result.options != global.request()) return@collect
                    val groups = result.groups ?: return@collect
                    global.display(groups)
                    val key = detailKey ?: return@collect
                    val album = groups.collection(key)
                    if (album != null && album != detail) openGlobalCollection(album)
                    else if (album == null && !model.state.value.isLoading) closeAlbum(false)
                }
            }
        }
        scope.launch {
            model.playbackPalette.collect { palette ->
                home.setAdaptiveCardPalette(palette, model.appearancePreferences.load())
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachMiniSwipeUp() {
        val miniTouchSlop = ViewConfiguration.get(context).scaledTouchSlop
        var miniDownX = 0f
        var miniDownY = 0f
        var miniSwipedUp = false
        ui.openPlayer.setOnTouchListener { view, event ->
            val drag = onMiniPlayerDrag
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    miniDownX = event.rawX
                    miniDownY = event.rawY
                    miniSwipedUp = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - miniDownX
                    val dy = event.rawY - miniDownY
                    if (!miniSwipedUp && dy < -miniTouchSlop && kotlin.math.abs(dy) > kotlin.math.abs(dx)) {
                        miniSwipedUp = true
                        view.isPressed = false
                        view.parent?.requestDisallowInterceptTouchEvent(true)
                        if (drag != null) drag(event) else showPlayer()
                        return@setOnTouchListener true
                    }
                    if (miniSwipedUp && drag != null) {
                        drag(event)
                        return@setOnTouchListener true
                    }
                }
                MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_POINTER_UP -> {
                    if (miniSwipedUp && drag != null) {
                        drag(event)
                        return@setOnTouchListener true
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (miniSwipedUp) {
                        miniSwipedUp = false
                        drag?.invoke(event)
                        return@setOnTouchListener true
                    }
                }
            }
            false
        }
    }

    private fun openBrowseItem(item: Album) {
        if (browseList != null) focusKey = item.key
        viewMenu.close()
        when {
            item.creation -> workflows.start()
            category == Category.SINGER && singerKey == null -> enterSinger(item)
            else -> openAlbum(item)
        }
    }

    private fun switchView(next: LibraryViewMode) {
        if (next == viewMode) return
        browseList?.focusedKey?.let { focusKey = it }
        viewMode = next
        viewPreferences.edit {putString("mode", next.name)}
        removeBrowseList()
        source?.let { submitBrowseItems(it, focusKey) }
        val content = browseList ?: ui.flow
        val visible = ui.coverGroup.isVisible
        ui.flow.isVisible = visible && browseList == null
        if (!ui.footer.split) ui.info.isVisible = visible && browseList == null
        syncScrollingStage()
        syncBrowseCaption()
        syncFlowActive()
        content.alpha = if (visible && content.pillAnimationsEnabled()) 0f else 1f
        if (content.alpha == 0f) content.animate().alpha(1f).setDuration(170).start()
    }

    private fun submitBrowseItems(items: List<Album>, key: String?) {
        if (viewMode == LibraryViewMode.FLOW) {
            ui.flow.submit(items, key, artwork, focusIndex)
            return
        }
        val list = browseList ?: LibraryBrowseList(
            context, viewMode == LibraryViewMode.GRID, artwork,
            model.localMusicPreferences.load().fastScroll, ::openBrowseItem
        ).also {
            browseList = it
            it.setFooterClearance(ui.footer.height)
            ui.coverGroup.addView(it, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        list.submit(items, key)
    }

    private fun removeBrowseList() {
        ui.flow.animate().cancel()
        ui.flow.alpha = 1f
        browseList?.let {
            it.animate().cancel()
            ui.coverGroup.removeView(it)
        }
        browseList = null
    }

    private fun navigate(next: Destination) {
        if (destination == next) return
        if (destination == Destination.HOME) stopRecentlyAdded()
        viewMenu.close()
        songActions.dismiss()
        val leavingSearch = destination == Destination.SEARCH
        if (leavingSearch || next == Destination.SEARCH || destination == Destination.HOME ||
            next == Destination.HOME) {
            if (detailKey != null) closeAlbum(false)
            if (leavingSearch) global.activate(false)
        }
        destination = next
        if (next == Destination.SEARCH) global.activate(true)
        if (leavingSearch) {
            model.setGlobalSearch(null)
            lastLibrary?.let { renderLibrary(it, lastPlayer?.connectionFailed == true) }
        }
        syncDestination()
        if (next == Destination.LIBRARY) {
            lastLibrary?.let { renderLibrary(it, lastPlayer?.connectionFailed == true) }
        }
    }

    private var imeOverlap = 0

    fun onStatusInset(top: Int) {
        if (statusInset == top) return
        statusInset = top
        home.setTopOverlay(top, homeBackdrop.topTint)
        settings.setTopInset(top)
        global.setTopEdge(top, appSurfaceColor)
        ui.libraryStage.setTopEdge(top, appSurfaceColor)
    }

    fun onImeInsets(overlap: Int) {
        imeOverlap = overlap
        global.setBottomClearance(ui.footer.height, overlap)
        settings.setKeyboardOverlap(if (destination == Destination.SETTINGS) overlap else 0)
    }

    private fun syncScrollingStage() {
        val extendBrowse = destination == Destination.LIBRARY && browseList != null && ui.coverGroup.isVisible
        val tracklist = ui.libraryStage.isVisible && ui.detail.isVisible
        val stageOverlap = if (extendBrowse || tracklist) ui.footer.height else 0
        ui.libraryStage.setFooterOverlap(stageOverlap, extendBrowse)
        val overlap = if (global.isVisible || homeSlot.isVisible) ui.footer.height else stageOverlap
        val params = ui.footer.layoutParams as LinearLayout.LayoutParams
        // Cancel the footer's layout footprint so the full scrolling surface is touchable below it.
        if (params.topMargin != -overlap) {
            ui.footer.updateLayoutParams<LinearLayout.LayoutParams> { topMargin = -overlap }
        }
    }

    private fun syncDestination(animateTracks: Boolean = false) {
        val library = destination == Destination.LIBRARY
        ui.footer.isVisible = true
        val page = destination == Destination.SEARCH
        global.show(page && detail == null)
        val showSettings = destination == Destination.SETTINGS
        settings.show(showSettings)
        settingsSlot.isVisible = showSettings
        ui.navigation.select(when (destination) {
            Destination.HOME -> ui.navHome
            Destination.LIBRARY -> ui.navLibrary
            Destination.SEARCH -> ui.navSearch
            Destination.SETTINGS -> ui.navSettings
        })
        syncHome()
        ui.libraryStage.isVisible = library || ((page || destination == Destination.HOME) && detail != null)
        ui.browse.isVisible = ui.libraryStage.isVisible
        if (ui.libraryStage.isVisible) detail?.let { album ->
            ui.trackArtwork.bind(album, artwork, scope, model.artworkPalettes, model.appearancePreferences.load())
        }
        trackMotion.show(ui.libraryStage.isVisible && detail != null, animateTracks && active && library)
        syncBrowseCaption()
        syncFlowActive()
        syncBack()
    }

    private fun syncBack() {
        ui.root.clipChildren = destination != Destination.SETTINGS &&
                destination != Destination.LIBRARY &&
                !homeSlot.isVisible && !ui.detail.isVisible
        syncScrollingStage()
        syncRefreshButton(model.state.value.isLoading)
        onBrowseSearchVisibilityChanged(
            (detail == null && destination == Destination.SEARCH) ||
                destination == Destination.SETTINGS
        )
        back.isEnabled = menuOpen || destination != Destination.LIBRARY || singerKey != null || detail != null || ui.detail.isVisible
        syncBrowseCaption()
    }

    private fun syncBrowseCaption() {
        val useWideMiniPlayer = when (destination) {
            Destination.HOME, Destination.SEARCH -> ui.footer.split || detail != null
            Destination.SETTINGS -> ui.footer.split
            Destination.LIBRARY -> detail != null || ui.detail.isVisible
        }
        ui.footer.setTrackSelection(useWideMiniPlayer)
        if (ui.footer.split) {
            ui.info.visibility = if (destination == Destination.LIBRARY && detail == null &&
                !ui.detail.isVisible && ui.flow.isVisible) View.VISIBLE else View.INVISIBLE
        }
    }

    private fun title(album: Album) = album.title ?: context.getString(R.string.unknown_album)
    private fun artist(album: Album) = album.artist ?: context.getString(
        if (album.compilation) R.string.various_artists else R.string.unknown_artist
    )

    private fun showCaption(album: Album) {
        ui.title.text = title(album)
        ui.artist.text = if (album.liked) null else artist(album)
    }

    private fun reset() {
        model.setBrowseOptions(LibraryBrowseOptions())
    }

    private fun play(index: Int, shuffle: Boolean? = null, openPlayer: Boolean = true) {
        val album = detail ?: return
        val source = when {
            album.key == RECENTLY_ADDED_KEY -> RECENTLY_ADDED_KEY
            album.liked -> album.key
            album.isPlaylist -> album.key
            else -> "album:${album.key}"
        }
        playTracks(album.tracks, index, shuffle, source, openPlayer)
    }

    private fun playTracks(
        tracks: List<Track>,
        index: Int,
        shuffle: Boolean?,
        source: String,
        openPlayer: Boolean = true,
    ) {
        if (index !in tracks.indices) return
        if (!playback.state.value.isConnected) {
            Toast.makeText(context, R.string.playback_connection_error, Toast.LENGTH_SHORT).show()
            return
        }
        playback.play(tracks, index, shuffle, source)
        if (openPlayer) showPlayer()
    }

    private fun openAlbum(album: Album, animate: Boolean = true) {
        val entering = detail == null
        val keepingHeader = !entering && ui.trackList.atHeaderStart
        val focus = if (entering) restoredTrack else if (keepingHeader) null else focusedTrackUri()
        restoredTrack = null
        insets.hide(WindowInsetsCompat.Type.ime())
        detail = album
        detailKey = album.key
        trackAlbum = album
        collectionPositions = album.tracks.mapIndexed { index, track -> track.uri.toString() to index }.toMap()
        ui.trackAlbumTitle.text = title(album)
        ui.trackAlbumArtist.isVisible = !album.isPlaylist && (album.artist != null || album.compilation)
        ui.trackAlbumArtist.text = if (ui.trackAlbumArtist.isVisible) artist(album) else null
        val statistics = collectionStatistics(album)
        val year = if (album.isPlaylist || album.key == RECENTLY_ADDED_KEY) null else
            album.tracks.mapNotNull { releaseYear(it.metadata) }.distinct().singleOrNull()
        ui.trackAlbumStatistics.text = if (year == null) statistics
            else context.getString(R.string.library_track_year_statistics, year, statistics)
        ui.trackArtwork.bind(album, artwork, scope, model.artworkPalettes, model.appearancePreferences.load())
        ui.trackActions.isVisible = album.playlist != null
        applyTrackResults(album.tracks, focus, if (keepingHeader) 0 else listPosition)
        syncTrackPlaybackActions()
        if (entering) syncDestination(animateTracks = animate)
    }

    private fun closeAlbum(animate: Boolean = true) {
        songActions.dismiss()
        stopRecentlyAdded()
        restoredTrack = null
        homeAlbumTrack = null
        detailKey = null
        detail = null
        listPosition = 0
        syncDestination(animateTracks = animate)
    }

    private fun focusedTrackUri(): String? = visibleTracks.getOrNull(ui.trackList.focusedPosition)?.uri?.toString()

    private fun applyTrackResults(tracks: List<Track>, focus: String?, fallback: Int) {
        visibleTracks = tracks
        adapter.notifyDataSetChanged()
        ui.trackEmpty.setText(if (detail?.liked == true && detail?.tracks.isNullOrEmpty())
            R.string.playlist_liked_empty else R.string.library_track_search_empty)
        ui.trackEmpty.isVisible = tracks.isEmpty()
        val position = if (focus == null) -1 else tracks.indexOfFirst { it.uri.toString() == focus }
        ui.trackList.restoreFocus(if (position >= 0) position else fallback)
    }

    private fun collectionStatistics(album: Album): String {
        val type = context.getString(when {
            album.key.startsWith("artist:") -> R.string.song_info_artist
            album.isPlaylist -> R.string.library_track_playlist
            else -> R.string.library_track_album
        })
        val count = album.tracks.size
        val songs = context.resources.getQuantityString(R.plurals.library_track_song_count, count, count)
        if (album.key == RECENTLY_ADDED_KEY) return songs
        val total = if (count > 0 && album.tracks.all { (it.durationMs ?: 0L) > 0L })
            album.tracks.sumOf { it.durationMs ?: 0L } / 1000 else 0
        val duration = when {
            total >= 3600 -> context.getString(R.string.library_track_duration_hours_minutes, total / 3600, total / 60 % 60)
            total >= 60 -> context.getString(R.string.library_track_duration_minutes, total / 60)
            total > 0 -> context.getString(R.string.library_track_duration_seconds, total)
            else -> return context.getString(R.string.library_track_statistics, type, songs)
        }
        return context.getString(R.string.library_track_statistics_with_duration, type, songs, duration)
    }

    fun render(state: LibraryState, player: PlaybackState) {
        updatePlaybackPalette(player)
        val previous = lastPlayer
        val homeIndexChanged = state.fullAlbumIndex !== lastLibrary?.fullAlbumIndex
        val homeReadinessChanged = homeIndexChanged || state.hasPermission != lastLibrary?.hasPermission ||
            state.isLoading != lastLibrary?.isLoading || state.hasError != lastLibrary?.hasError
        if (state !== lastLibrary || player.connectionFailed != previous?.connectionFailed) {
            renderLibrary(state, player.connectionFailed)
            if (state.hasPermission != lastLibrary?.hasPermission) settings.refreshPermission()
            lastLibrary = state
        }
        if (player != previous) {
            renderMini(player, previous)
            settings.renderPlayback(player)
            lastPlayer = player
        }
        if (homeSlot.isVisible && active) {
            if (player != previous || homeReadinessChanged) renderHomePlayback(player)
            if (homeReadinessChanged) renderHomeSections(state)
        }
    }

    private fun syncCategorySelection() {
        val selected = when (category) {
            Category.ALL -> ui.categoryAll
            Category.ALBUMS -> ui.categoryAlbums
            Category.PLAYLISTS -> ui.categoryPlaylists
            Category.SINGER -> ui.categorySinger
        }
        ui.categoryPill.select(selected)
        if (ui.categoryPill.width > ui.categoryWindow.width) {
            ui.categoryWindow.smoothScrollTo((selected.left + selected.right - ui.categoryWindow.width) / 2, 0)
        }
        ui.sortToggle.showDirection(model.collectionDescending)
    }

    private fun sortCollections(descending: Boolean) {
        browseList?.focusedKey?.let { focusKey = it }
        model.sortCollections(descending)
        syncCategorySelection()
    }

    private fun enterSinger(item: Album) {
        singerKey = item.key
        singerPosition = ui.flow.selectedIndex
        focusKey = null
        focusIndex = 0
        renderLibrary(model.state.value, lastPlayer?.connectionFailed == true)
    }

    private fun leaveSinger() {
        focusKey = singerKey ?: return
        focusIndex = singerPosition
        singerKey = null
        renderLibrary(model.state.value, lastPlayer?.connectionFailed == true)
    }

    private fun selectCategory(next: Category) {
        if (category == next) {
            if (singerKey != null) leaveSinger()
            return
        }
        if (detail != null) closeAlbum(animate = false)
        singerKey = null
        category = next
        syncCategorySelection()
        lastLibrary?.let { renderLibrary(it, lastPlayer?.connectionFailed == true) }
    }

    private fun renderLibrary(state: LibraryState, connectionFailed: Boolean) {
        if (destination == Destination.SEARCH) return
        if (destination == Destination.HOME) {
            val key = detailKey ?: return
            if (key == RECENTLY_ADDED_KEY) {
                if (!state.hasPermission) closeAlbum(false) else observeRecentlyAdded()
                return
            }
            val catalog = model.catalog.value ?: return
            if (!catalog.snapshot.sameCatalogSource(state) || state.isLoading || state.browse.isUpdating) return
            val updated = if (key.startsWith("playlist:") || key == "system:liked") {
                catalog.mixtapes.firstOrNull { it.key == key }
                    ?: playlistCassettes(state.copy(browse = LibraryBrowseState()), model.playlists,
                        model.likedPlaylistTitle).firstOrNull { it.key == key }
            } else {
                homeAlbumTrack?.toUri()?.let { state.fullAlbumIndex?.albumFor(it) }
                    ?: catalog.albums.firstOrNull { it.key == key }
            }
            if (updated == null && (state.fullAlbumIndex != null || !state.hasPermission)) closeAlbum(false)
            else if (updated != null && updated != detail) {
                if (detail != null) listPosition = ui.trackList.focusedPosition
                openHomeCollection(updated)
            }
            return
        }
        syncRefreshButton(state.isLoading)
        val ready = state.hasPermission && !state.browse.isUpdating && !state.isLoading
        val catalog = model.catalog.value ?: return
        // Wait for the matching off-thread snapshot before resolving restored keys or a removed album.
        if (!catalog.snapshot.sameCatalogSource(state)) return
        val singer = singerKey?.let(catalog.groups::get)
        if (singerKey != null && singer == null) {
            if (!ready && state.hasPermission) return
            singerKey = null
            focusKey = null
            focusIndex = singerPosition
        }
        ui.singerBack.isVisible = singer != null
        ui.headingTitle.text = singer?.cassette?.title ?: context.getString(R.string.collection)
        syncBack()
        val items = when (category) {
            Category.ALL -> catalog.all
            Category.ALBUMS -> catalog.albums
            Category.PLAYLISTS -> catalog.mixtapes
            Category.SINGER -> catalog.releases[singerKey] ?: catalog.singers
        }
        val pending = model.savedPlaylistKey?.takeIf { key -> items.any { it.key == key } }
        val canShowItems = ready || category == Category.ALL || category == Category.PLAYLISTS || !state.hasPermission
        val itemsChanged = canShowItems && source != items
        if (canShowItems || pending != null) source = items
        if (itemsChanged || pending != null) {
            if (pending != null) {
                model.savedPlaylistKey = null
                if (detail == null) focusKey = pending
            }
            submitBrowseItems(items, focusKey)
        }
        if (detailKey != null && (ready || detail?.isPlaylist == true)) {
            val updated = items.firstOrNull { it.key == detailKey }
            if (updated == null) closeAlbum() else if (updated != detail) {
                if (detail != null) listPosition = ui.trackList.focusedPosition
                openAlbum(updated, animate = false)
            }
        }
        if (!state.hasPermission && detail?.isPlaylist == false) closeAlbum()
        val status = when {
            !state.hasPermission && category != Category.PLAYLISTS -> R.string.audio_access_required
            category != Category.ALBUMS && items.isNotEmpty() -> null
            state.hasError -> R.string.library_error
            connectionFailed -> R.string.playback_connection_error
            !ready && items.isEmpty() -> R.string.loading_library
            state.tracks.isEmpty() -> R.string.empty_library
            items.isEmpty() -> R.string.library_browse_no_results
            else -> null
        }
        val accessAlongsideCassettes = status == R.string.audio_access_required &&
            category == Category.ALL && items.isNotEmpty()
        val showCassettes = status == null || accessAlongsideCassettes
        val messageParams = ui.message.layoutParams as LinearLayout.LayoutParams
        val weight = if (accessAlongsideCassettes) 0f else 1f
        if (messageParams.weight != weight) {
            messageParams.weight = weight
            messageParams.height = if (accessAlongsideCassettes) ViewGroup.LayoutParams.WRAP_CONTENT else 0
            ui.message.layoutParams = messageParams
        }
        ui.message.isVisible = status != null
        ui.status.isVisible = !accessAlongsideCassettes
        ui.flow.isVisible = showCassettes && browseList == null
        ui.coverGroup.isVisible = showCassettes
        syncScrollingStage()
        if (ui.footer.split) syncBrowseCaption() else ui.info.isVisible = showCassettes && browseList == null
        ui.flow.setActive(active && ui.browse.isVisible && (!playlistModal || detail != null) && browseList == null)
        if (status != null) {
            ui.status.setText(status)
            ui.libraryAction.isVisible = status != R.string.loading_library
            ui.libraryAction.setText(when (status) {
                R.string.audio_access_required -> R.string.grant_audio_access
                R.string.library_browse_no_results -> R.string.collection_reset
                else -> R.string.refresh_library
            })
            ui.libraryAction.setOnClickListener {
                if (status == R.string.library_browse_no_results) reset() else refresh()
            }
        }
    }

    private fun syncRefreshButton(scanning: Boolean) {
        ui.filter.isEnabled = !scanning
        ui.filter.contentDescription = context.getString(
            if (scanning) R.string.loading_library else R.string.refresh_library
        )
        val icon = ui.filter.drawable
        if (scanning && active && destination == Destination.LIBRARY && detail == null) {
            if (refreshAnimation != null) return
            refreshAnimation = ValueAnimator.ofInt(0, 10000).apply {
                duration = 900L
                repeatCount = ValueAnimator.INFINITE
                interpolator = LinearInterpolator()
                addUpdateListener { icon.level = it.animatedValue as Int }
                start()
            }
        } else {
            refreshAnimation?.cancel()
            refreshAnimation = null
            icon.level = 0
        }
    }

    private fun showRefreshResult() {
        if (!active) return
        val succeeded = model.manualRefreshResult.value ?: return
        model.consumeManualRefreshResult()
        Toast.makeText(context,
            if (succeeded) R.string.library_refresh_complete else R.string.library_refresh_failed,
            Toast.LENGTH_SHORT).show()
    }

    private fun renderMini(player: PlaybackState, previous: PlaybackState?) {
        if (player.canSkipNext != previous?.canSkipNext) {
            ui.miniNext.isEnabled = player.canSkipNext
            ui.miniNext.alpha = if (player.canSkipNext) 1f else .35f
        }
        if (player.isConnected != previous?.isConnected) {
            ui.toggle.isEnabled = player.isConnected
            syncTrackPlaybackActions()
        }
        val changed = mediaId != player.mediaId
        if (changed || player.title != previous?.title) {
            ui.miniTitle.text = player.title ?: context.getString(R.string.unknown_track)
        }
        if (changed || player.artist != previous?.artist) {
            ui.miniArtist.text = player.artist ?: context.getString(R.string.unknown_artist)
        }
        if (player.willPlay != previous?.willPlay) {
            ui.toggle.setImageResource(if (player.willPlay) R.drawable.takto_portrait_pause_icon else R.drawable.takto_portrait_play_icon)
            ui.toggle.contentDescription = context.getString(if (player.willPlay) R.string.pause else R.string.play)
        }
        if (changed) {
            ui.footer.showTrack(player.mediaId != null)
            mediaId = player.mediaId
            val id = player.mediaId
            if (id == null) ui.miniCover.clear()
            else ui.miniCover.bind(scope, R.drawable.ic_player_cassette) { size ->
                artwork.lookup(id.toUri(), size)
            }
        }
        if (changed || player.isPlaying != previous?.isPlaying) adapter.updatePlayingRows(player)
        if (changed || player.shuffleEnabled != previous?.shuffleEnabled) syncTrackPlaybackActions()
    }

    private fun syncTrackPlaybackActions() {
        val playable = playback.state.value.isConnected && detail?.tracks?.isNotEmpty() == true
        ui.trackPlay.isEnabled = playable
        ui.trackShuffle.isEnabled = playable
        val player = playback.state.value
        val shuffled = player.shuffleEnabled && detail?.tracks?.any { it.uri.toString() == player.mediaId } == true
        val tint = android.content.res.ColorStateList.valueOf(if (shuffled) gold else ivory)
        ui.trackShuffle.iconTint = tint
        ui.trackShuffle.setTextColor(tint)
    }

    fun setActive(value: Boolean) {
        active = value
        if (value) observeRecentlyAdded() else stopRecentlyAdded()
        syncHome()
        ui.miniCover.setActive(value)
        global.setArtworkActive(value)
        syncRefreshButton(model.state.value.isLoading)
        if (value) showRefreshResult()
        if (!value) {
            viewMenu.close()
            songActions.dismiss()
        }
        syncFlowActive()
        if (value && !playlistModal && model.playlistDraft != null) workflows.resume()
    }

    fun save(out: Bundle) {
        global.save(out)
        settings.save(out)
        home.save(out)
        out.putString("collection.homeAlbumTrack", homeAlbumTrack)
        out.putString("collection.category", category.name)
        out.putString("collection.singer", singerKey)
        out.putInt("collection.singerPosition", singerPosition)
        out.putString("collection.destination", destination.name)
        out.putString("collection.focus", if (detail == null) browseList?.focusedKey ?: focusKey else focusKey)
        out.putInt("collection.focusIndex", focusIndex)
        out.putString("collection.album", detailKey)
        val headerAtTop = detail != null && ui.trackList.atHeaderStart
        out.putInt("collection.row", when {
            headerAtTop -> 0
            detail != null -> ui.trackList.focusedPosition
            else -> listPosition
        })
        out.putString("collection.trackUri", when {
            headerAtTop -> null
            detail != null -> focusedTrackUri()
            else -> restoredTrack
        })
    }

    fun dispose() {
        setActive(false)
        playbackPaletteJob?.cancel()
        playbackPaletteJob = null
        removeBrowseList()
        appearance.dispose()
        homeBackdrop.finishTransition()
        workflows.dispose()
        ui.miniCover.clear()
        ui.trackArtwork.clear()
        trackMotion.dispose()
        ui.browse.animate().cancel()
        back.remove()
    }

    private inner class Tracks : BaseAdapter() {
        override fun getCount() = visibleTracks.size
        override fun getItem(position: Int) = visibleTracks[position]
        override fun hasStableIds() = true
        override fun getItemId(position: Int) = getItem(position).uri.toString().fold(1125899906842597L) { hash, ch ->
            31 * hash + ch.code
        }
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row = convertView?.tag as? AlbumTrackBinding ?: AlbumTrackBinding.inflate(inflater, parent, false)
            row.root.tag = row
            val track = getItem(position)
            val title = track.metadata.title ?: context.getString(R.string.unknown_track)
            row.title.text = title
            row.artist.isVisible = true
            row.artist.text = track.metadata.artist ?: context.getString(R.string.unknown_artist)
            val ordinal = (collectionPositions[track.uri.toString()] ?: position) + 1
            row.number.text = (track.metadata.trackNumber?.takeIf { trackAlbum?.isPlaylist != true && it > 0 }
                ?: ordinal).toString()
            bindPlaying(row, track, playback.state.value)
            val showDuration = appearanceSettings.showTrackDuration
            row.duration.isVisible = showDuration
            row.duration.updateLayoutParams<LinearLayout.LayoutParams> {
                width = if (showDuration) context.resources.getDimensionPixelSize(R.dimen.library_track_duration_width) else 0
            }
            row.duration.text = if (showDuration) track.durationMs?.takeIf { it > 0 }
                ?.let { DateUtils.formatElapsedTime(it / 1000) }.orEmpty() else ""
            row.root.isFocusable = false
            row.root.setOnClickListener {
                val displayedPosition = if (visibleTracks.getOrNull(position)?.uri == track.uri) position
                    else visibleTracks.indexOfFirst { it.uri == track.uri }
                if (displayedPosition >= 0) {
                    ui.trackList.performTrackClick(row.root, displayedPosition, getItemId(displayedPosition))
                }
            }
            row.trackRowOptions.contentDescription = context.getString(R.string.library_track_options_title, title)
            row.trackRowOptions.setOnClickListener {
                showSongMenu(it, track)
            }
            return row.root
        }

        fun updatePlayingRows(player: PlaybackState) {
            for (index in 0 until ui.trackList.childCount) {
                val row = ui.trackList.getChildAt(index).tag as? AlbumTrackBinding ?: continue
                val position = ui.trackList.trackPosition(ui.trackList.firstVisiblePosition + index)
                val track = visibleTracks.getOrNull(position) ?: continue
                bindPlaying(row, track, player)
            }
        }

        private fun bindPlaying(row: AlbumTrackBinding, track: Track, player: PlaybackState) {
            val selected = track.uri.toString() == player.mediaId
            val moving = selected && player.isPlaying
            row.root.setBackgroundResource(if (selected) R.drawable.bg_track_playing else 0)
            row.title.setTextColor(if (selected) gold else ivory)
            row.title.contentDescription = context.getString(
                if (selected) R.string.library_track_playing_title else R.string.library_track_play_title,
                row.title.text,
            )
            row.number.setTextColor(if (selected) gold else context.getColor(R.color.takto_portrait_secondary))
            row.number.visibility = if (moving) View.INVISIBLE else View.VISIBLE
            row.playingIndicator.isVisible = moving
        }
    }
}
