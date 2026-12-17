package com.takto.app.library

import android.app.Application
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.takto.app.TaktoApplication
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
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
    val artworkPalettes = ArtworkPaletteCache()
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
    suspend fun cachedMetadata(track: Track) = library.cachedMetadata(track)
    private val browsePreferences = application.getSharedPreferences("library_browse", 0)
    private val mutableState = MutableStateFlow(LibraryState(browse = LibraryBrowseState(readBrowseOptions())))
    val state = mutableState.asStateFlow()
    init {
        viewModelScope.launch {
            playlists.playlists.catch { mutableState.update { it.copy(hasError = true) } }
                .collect { records -> mutableState.update { it.copy(playlists = records) } }
        }
    }

    private var observation: Job? = null
    private var refreshJob: Job? = null
    private var browseJob: Job? = null
    private var hasTrackSnapshot = false
    private var indexedTracks: List<Track>? = null
    private var albumIndex: AlbumIndex? = null
    private var browseIndex: LibraryBrowseIndex? = null

    fun setBrowseOptions(options: LibraryBrowseOptions) {
        val current = mutableState.value
        if (current.browse.options == options) return
        browsePreferences.edit {
            putString("query", options.rawQuery)
            putString("sort", options.sort.name)
            putString("artist", options.artistKey)
            putString("album", options.albumKey)
        }
        if (current.hasPermission && hasTrackSnapshot) {
            updateBrowse(current.tracks, options)
        } else {
            mutableState.update { it.copy(browse = it.browse.copy(options = options)) }
        }
    }

    fun refresh(hasPermission: Boolean, force: Boolean = true) {
        if (!hasPermission) {
            observation?.cancel()
            refreshJob?.cancel()
            browseJob?.cancel()
            observation = null
            refreshJob = null
            hasTrackSnapshot = false
            indexedTracks = null
            albumIndex = null
            browseIndex = null
            mutableState.update { LibraryState(playlists = it.playlists, browse = LibraryBrowseState(it.browse.options)) }
            return
        }
        if (refreshJob?.isActive == true) return

        mutableState.update {
            it.copy(
                hasPermission = true,
                isLoading = true,
                hasError = false,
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
                library.refresh(force)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: RuntimeException) {
                mutableState.update { it.copy(hasError = true) }
            } finally {
                if (isActive) mutableState.update { it.copy(isLoading = false) }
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
            mutableState.update { it.copy(browse = result.first, albums = result.second) }
        }
    }

    private fun readBrowseOptions(): LibraryBrowseOptions {
        val sortName = browsePreferences.getString("sort", null)
        return LibraryBrowseOptions(
            rawQuery = browsePreferences.getString("query", null).orEmpty(),
            sort = LibrarySort.entries.firstOrNull { it.name == sortName } ?: LibrarySort.LIBRARY_ORDER,
            artistKey = browsePreferences.getString("artist", null),
            albumKey = browsePreferences.getString("album", null),
        )
    }
}
