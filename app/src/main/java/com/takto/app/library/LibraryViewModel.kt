package com.takto.app.library

import android.app.Application
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.takto.app.R
import com.takto.app.TaktoApplication
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class LibraryState(
    val playlists: List<com.takto.app.library.db.StoredPlaylist> = emptyList(),
    val albums: List<Album> = emptyList(),
    val tracks: List<Track> = emptyList(),
    val hasPermission: Boolean = false,
    val isLoading: Boolean = false,
    val hasError: Boolean = false,
    val browse: LibraryBrowseState = LibraryBrowseState(),
    val likedSongUris: Set<String> = emptySet(),
    val fullAlbumIndex: AlbumIndex? = null,
    val scanProgress: LibraryScanProgress? = null,
) {
    val browseStatus: LibraryBrowseStatus
        get() = when {
            !hasPermission -> LibraryBrowseStatus.PERMISSION_REQUIRED
            hasError -> LibraryBrowseStatus.ERROR
            browse.isUpdating || (isLoading && tracks.isEmpty()) -> LibraryBrowseStatus.LOADING
            tracks.isEmpty() -> LibraryBrowseStatus.EMPTY_LIBRARY
            browse.displayedTracks.isEmpty() -> LibraryBrowseStatus.NO_RESULTS
            else -> LibraryBrowseStatus.CONTENT
        }
}

internal class LibraryViewModel(application: Application) : AndroidViewModel(application) {
    val appearancePreferences = LibraryAppearancePreferences(application)
    val localMusicPreferences = LocalMusicPreferenceStore(application)
    val artworkPalettes = ArtworkPaletteCache()
    private val mutablePlaybackPalette = MutableStateFlow<ArtworkPalette?>(null)
    val playbackPalette = mutablePlaybackPalette.asStateFlow()

    fun setPlaybackPalette(palette: ArtworkPalette?) {
        mutablePlaybackPalette.value = palette
    }

    var focusedArtwork: FocusedLibraryArtwork? = null
    val playlists = (application as TaktoApplication).playlistRepository
    var playlistDraft: PlaylistDraft? = null
    private val mutablePlaylistResult = MutableStateFlow<Boolean?>(null)
    val playlistResult = mutablePlaylistResult.asStateFlow()

    fun savePlaylist(draft: PlaylistDraft) {
        if (draft.saving) return
        draft.saving = true
        viewModelScope.launch {
            val success = runCatching { playlists.save(draft) }.isSuccess
            draft.saving = false
            if (success) {
                savedPlaylistKey = "playlist:" + draft.id
                playlistDraft = null
            }
            mutablePlaylistResult.value = success
        }
    }

    fun acknowledgePlaylistResult() { mutablePlaylistResult.value = null }

    var savedPlaylistKey: String? = null
    private val library = (application as TaktoApplication).libraryRepository
    fun observeRecentlyAddedTracklist() = library.observeRecentlyAddedTracklist()
    suspend fun cachedMetadata(track: Track) = library.cachedMetadata(track)
    private val browsePreferences = application.getSharedPreferences("library_browse", 0)
    val homeCollectionSelector = HomeCollectionSelector(application.getSharedPreferences("takto_home", 0))
    private val likes = application.getSharedPreferences("library_song_likes", 0)
    private val mutableState = MutableStateFlow(LibraryState(
        browse = LibraryBrowseState(readBrowseOptions()),
        likedSongUris = likes.all.filterValues { it == true }.keys.toSet(),
    ))
    val likedPlaylistTitle = application.getString(R.string.playlist_liked)

    fun setSongLiked(uri: String, liked: Boolean) {
        likes.edit { if (liked) putBoolean(uri, true) else remove(uri) }
        mutableState.update { state ->
            state.copy(likedSongUris = if (liked) state.likedSongUris + uri else state.likedSongUris - uri)
        }
    }

    val state = mutableState.asStateFlow()

    @OptIn(ExperimentalCoroutinesApi::class)
    val recentlyAddedPreview = state.map { it.hasPermission }.distinctUntilChanged()
        .flatMapLatest { granted ->
            if (!granted) flowOf(null)
            else {
                val preview: Flow<RecentlyAddedPreview?> = library.observeRecentlyAddedPreview()
                preview.onStart { emit(null) }
                    .catch { emit(RecentlyAddedPreview(unavailable = true)) }
            }
        }
        .stateIn(viewModelScope, SharingStarted.Lazily, null)
    init {
        viewModelScope.launch {
            playlists.playlists.catch { mutableState.update { it.copy(hasError = true) } }
                .collect { records -> mutableState.update { it.copy(playlists = records) } }
        }
    }

    private var observation: Job? = null
    private var refreshJob: Job? = null
    private val mutableManualRefreshResult = MutableStateFlow<Boolean?>(null)
    val manualRefreshResult = mutableManualRefreshResult.asStateFlow()

    fun consumeManualRefreshResult(): Boolean? = mutableManualRefreshResult.getAndUpdate { null }

    private var browseJob: Job? = null
    private var hasTrackSnapshot = false
    private var indexedTracks: List<Track>? = null
    private var albumIndex: AlbumIndex? = null
    private var browseIndex: LibraryBrowseIndex? = null

    // Cover Flow ordering is independent of track sorting, search and the playback queue.
    private val descending = MutableStateFlow(browsePreferences.getBoolean("collectionDescending", false))
    val collectionDescending get() = descending.value
    private val mutableCatalog = MutableStateFlow<LibraryCatalog?>(null)
    val catalog = mutableCatalog.asStateFlow()

    fun sortCollections(reverse: Boolean) {
        if (descending.value == reverse) return
        browsePreferences.edit { putBoolean("collectionDescending", reverse) }
        descending.value = reverse
    }

    init {
        val resources = application.resources
        viewModelScope.launch {
            combine(state, descending, ::Pair)
                .distinctUntilChanged { (previous, direction), (next, reverse) ->
                    direction == reverse && previous.sameCatalogSource(next)
                }
                .collectLatest { (snapshot, reverse) ->
                    if (snapshot.browse.isUpdating) return@collectLatest
                    val cached = catalog.value?.takeIf { it.snapshot.albums === snapshot.albums }
                    mutableCatalog.value = withContext(Dispatchers.Default) {
                        val groups = cached?.groups ?: groupSingers(snapshot.albums,
                            resources.getString(R.string.unknown_artist)) { albums, songs ->
                            resources.getString(R.string.library_track_statistics,
                                resources.getQuantityString(R.plurals.singer_album_count, albums, albums),
                                resources.getQuantityString(R.plurals.library_track_song_count, songs, songs))
                        }
                        LibraryCatalog(snapshot, reverse, groups,
                            playlistCassettes(snapshot, playlists, likedPlaylistTitle, alwaysIncludeLiked = true))
                    }
                }
        }
    }

    private val mutableSearchOptions = MutableStateFlow<LibrarySearchOptions?>(null)
    private val mutableGlobalSearch = MutableStateFlow<LibrarySearchResult?>(null)
    val globalSearch = mutableGlobalSearch.asStateFlow()

    init {
        viewModelScope.launch {
            var previousSnapshot: LibraryState? = null
            var searchIndex: LibrarySearchIndex? = null
            combine(mutableSearchOptions, state, ::Pair)
                .distinctUntilChanged { (oldOptions, old), (options, current) ->
                    oldOptions == options && sameSearchSource(old, current)
                }
                .collectLatest { (options, snapshot) ->
                    if (options == null) return@collectLatest
                    if (options.query.isNotBlank() &&
                        mutableGlobalSearch.value?.options?.query != options.query
                    ) delay(200)

                    val cachedIndex = searchIndex.takeIf {
                        previousSnapshot?.let { sameSearchSource(it, snapshot) } == true
                    }
                    val indexedBrowse = browseIndex.takeIf { snapshot.tracks === indexedTracks }
                    val indexedAlbums = albumIndex.takeIf { snapshot.tracks === indexedTracks }
                    val (index, results) = withContext(Dispatchers.Default) {
                        val index = cachedIndex ?: run {
                            val sort = snapshot.browse.options.sort
                            val browse = indexedBrowse ?: LibraryBrowseIndex.build(snapshot.tracks)
                            val ordered = browse.browse(LibraryBrowseOptions(sort = sort)).displayedTracks
                            val albums = (indexedAlbums ?: AlbumIndex(snapshot.tracks)).visible(ordered)
                            val playlistCollections = playlistCassettes(
                                snapshot.copy(browse = LibraryBrowseState(LibraryBrowseOptions(sort = sort))),
                                playlists,
                                likedPlaylistTitle,
                            )
                            LibrarySearchIndex.build(mergeCassettes(albums, playlistCollections, sort))
                        }
                        index to index.search(options)
                    }
                    if (mutableSearchOptions.value != options || !sameSearchSource(state.value, snapshot)) {
                        return@collectLatest
                    }
                    searchIndex = index
                    previousSnapshot = snapshot
                    mutableGlobalSearch.value = results
                }
        }
    }

    fun setGlobalSearch(options: LibrarySearchOptions?) {
        if (options == null) mutableGlobalSearch.value = null
        mutableSearchOptions.value = options
    }

    private fun sameSearchSource(first: LibraryState, second: LibraryState) =
        first.tracks === second.tracks && first.playlists === second.playlists &&
            first.likedSongUris == second.likedSongUris &&
            first.browse.options.sort == second.browse.options.sort &&
            first.browse.options.ignoreLeadingArticles == second.browse.options.ignoreLeadingArticles

    fun setBrowseOptions(options: LibraryBrowseOptions) {
        val current = mutableState.value
        if (current.browse.options == options) return
        browsePreferences.edit {
            putString("sort", options.sort.name)
            putString("artist", options.artistKey)
            putString("album", options.albumKey)
            putBoolean("ignoreLeadingArticles", options.ignoreLeadingArticles)
        }
        if (current.hasPermission && hasTrackSnapshot) {
            updateBrowse(current.tracks, options)
        } else {
            mutableState.update { it.copy(browse = it.browse.copy(options = options)) }
        }
    }

    fun setIgnoreLeadingArticles(enabled: Boolean) {
        val options = mutableState.value.browse.options.copy(ignoreLeadingArticles = enabled)
        setBrowseOptions(options)
    }

    fun refresh(hasPermission: Boolean, force: Boolean = true, userRequested: Boolean = false) {
        if (!hasPermission) {
            pendingScanResult = null
            observation?.cancel()
            refreshJob?.cancel()
            browseJob?.cancel()
            observation = null
            refreshJob = null
            hasTrackSnapshot = false
            indexedTracks = null
            albumIndex = null
            browseIndex = null
            mutableState.update {
                LibraryState(playlists = it.playlists, browse = LibraryBrowseState(it.browse.options),
                    likedSongUris = it.likedSongUris)
            }
            if (userRequested) mutableManualRefreshResult.value = false
            return
        }
        if (refreshJob?.isActive == true) return
        pendingScanResult = null
        if (userRequested) mutableManualRefreshResult.value = null

        mutableState.update {
            it.copy(
                hasPermission = true,
                isLoading = true,
                hasError = false,
                scanProgress = LibraryScanProgress(LibraryScanStage.DISCOVERY, 0, null),
                browse = it.browse.copy(isUpdating = it.browse.isUpdating || !hasTrackSnapshot),
            )
        }
        if (observation?.isActive != true) {
            observation = viewModelScope.launch {
                library.tracks
                    .catch { mutableState.update { it.copy(hasError = true) } }
                    .collect { tracks ->
                        hasTrackSnapshot = true
                        updateBrowse(tracks, mutableState.value.browse.options)
                    }
            }
        }
        refreshJob = viewModelScope.launch {
            try {
                val result = library.refresh(force) { progress ->
                    mutableState.update {
                        if (isActive && it.hasPermission) it.copy(scanProgress = progress) else it
                    }
                }
                if (isActive) {
                    pendingScanResult = result
                    mutableState.update {
                        it.copy(
                            isLoading = false,
                            scanProgress = LibraryScanProgress(LibraryScanStage.INDEXING, result.count, .98f),
                        ).completeScanWhenIndexed()
                    }
                    releaseCompletedScanResult()
                }
                if (userRequested) mutableManualRefreshResult.value = true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: RuntimeException) {
                if (isActive) {
                    mutableState.update {
                        it.copy(isLoading = false, scanProgress = null, hasError = !userRequested || it.tracks.isEmpty())
                    }
                    if (userRequested) mutableManualRefreshResult.value = false
                }
            }
        }
    }

    suspend fun musicFolders(): List<String> =
        LocalAudioLibrary.availableFolders(application)

    fun fullRescan(hasPermission: Boolean) {
        if (!hasPermission || refreshJob?.isActive == true) return
        mutableState.update {
            it.copy(isLoading = true, hasError = false,
                scanProgress = LibraryScanProgress(LibraryScanStage.DISCOVERY, 0, null))
        }
        refreshJob = viewModelScope.launch {
            try {
                library.fullRescan()
                if (isActive) {
                    mutableState.update {
                        it.copy(isLoading = false,
                            scanProgress = LibraryScanProgress(LibraryScanStage.COMPLETE, it.tracks.size, 1f))
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: RuntimeException) {
                if (isActive) mutableState.update {
                    it.copy(isLoading = false, scanProgress = null, hasError = true)
                }
            }
        }
    }

    fun rebuild(hasPermission: Boolean) {
        if (!hasPermission || refreshJob?.isActive == true) return
        mutableState.update {
            it.copy(isLoading = true, hasError = false,
                scanProgress = LibraryScanProgress(LibraryScanStage.DISCOVERY, 0, null))
        }
        refreshJob = viewModelScope.launch {
            try {
                library.rebuild { progress ->
                    mutableState.update {
                        if (isActive && it.hasPermission) it.copy(scanProgress = progress) else it
                    }
                }
                if (isActive) {
                    mutableState.update {
                        it.copy(isLoading = false,
                            scanProgress = LibraryScanProgress(LibraryScanStage.COMPLETE, it.tracks.size, 1f))
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: RuntimeException) {
                if (isActive) mutableState.update {
                    it.copy(isLoading = false, scanProgress = null, hasError = true)
                }
            }
        }
    }

    private fun updateBrowse(tracks: List<Track>, options: LibraryBrowseOptions) {
        browseJob?.cancel()
        val currentIndex = browseIndex.takeIf { tracks === indexedTracks }
        val currentAlbums = albumIndex.takeIf { tracks === indexedTracks }
        mutableState.update {
            it.copy(tracks = tracks, browse = it.browse.copy(options = options, isUpdating = true))
        }
        browseJob = viewModelScope.launch {
            val (index, albums, result) = withContext(Dispatchers.Default) {
                val index = currentIndex ?: LibraryBrowseIndex.build(tracks)
                val albums = currentAlbums ?: AlbumIndex(tracks)
                val browse = index.browse(options)
                Triple(index, albums, browse to albums.visible(browse.displayedTracks))
            }
            albumIndex = albums
            indexedTracks = tracks
            browseIndex = index
            mutableState.update {
                it.copy(browse = result.first, albums = result.second, fullAlbumIndex = albums)
                    .completeScanWhenIndexed()
            }
            releaseCompletedScanResult()
        }
    }

    private var pendingScanResult: LibraryRefreshResult? = null

    private fun LibraryState.completeScanWhenIndexed(): LibraryState {
        val scan = scanProgress ?: return this
        if (scan.stage != LibraryScanStage.INDEXING || isLoading || hasError ||
            !hasTrackSnapshot || browse.isUpdating || pendingScanResult?.matches(tracks) != true
        ) return this
        return copy(scanProgress = scan.copy(stage = LibraryScanStage.COMPLETE, fraction = 1f))
    }

    private fun releaseCompletedScanResult() {
        if (mutableState.value.scanProgress?.stage == LibraryScanStage.COMPLETE) pendingScanResult = null
    }

    private fun readBrowseOptions(): LibraryBrowseOptions {
        val sortName = browsePreferences.getString("sort", null)
        return LibraryBrowseOptions(
            sort = LibrarySort.entries.firstOrNull { it.name == sortName } ?: LibrarySort.LIBRARY_ORDER,
            artistKey = browsePreferences.getString("artist", null),
            albumKey = browsePreferences.getString("album", null),
            ignoreLeadingArticles = browsePreferences.getBoolean("ignoreLeadingArticles", false),
        )
    }
}
