package com.takto.app.library

import android.animation.ValueAnimator
import android.os.Bundle
import android.text.format.DateUtils
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import android.view.inputmethod.EditorInfo
import android.widget.BaseAdapter
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.core.net.toUri
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import com.takto.app.ui.pillAnimationsEnabled
import com.takto.app.R
import com.takto.app.databinding.AlbumTrackBinding
import com.takto.app.databinding.LibraryBrowseControlsBinding
import com.takto.app.databinding.ScreenLibraryBinding
import com.takto.app.playback.LocalArtwork
import com.takto.app.playback.PlaybackConnection
import com.takto.app.playback.PlaybackState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal class CollectionPresenter(
    private val ui: ScreenLibraryBinding,
    private val model: LibraryViewModel,
    private val playback: PlaybackConnection,
    private val artwork: LocalArtwork,
    private val scope: CoroutineScope,
    private val insets: WindowInsetsControllerCompat,
    private val refresh: () -> Unit,
    private val showPlayer: () -> Unit,
    pickPhoto: () -> Unit = {},
    private val onBrowseSearchVisibilityChanged: (Boolean) -> Unit,
    saved: Bundle?,
    private val onTrackSurfaceVisibilityChanged: (Boolean) -> Unit = {},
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
    private lateinit var viewMenu: LibraryViewMenu
    private var source: List<Album>? = null
    private var focusKey = saved?.getString("collection.focus")
    private var searchOrigin = saved?.getString("collection.origin")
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
        ?: Destination.LIBRARY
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

    fun onPlaylistPhoto(uri: android.net.Uri?) = workflows.onPhoto(uri)

    private fun syncFlowActive() {
        val enabled = active && ui.browse.isVisible && (!playlistModal || detail != null)
        syncTrackSurface()
        appearance.show(active, ui.browse.isVisible, destination == Destination.SETTINGS,
            if (detail != null) ui.trackAnchor else null)
        ui.flow.setActive(enabled && browseList == null)
        ui.title.suspendScroll(!enabled || ui.flow.isScrolling)
        ui.artist.suspendScroll(!enabled || ui.flow.isScrolling)
    }
    private var searching = false
    private var originIndex = saved?.getInt("collection.originIndex") ?: 0
    private var focusIndex = saved?.getInt("collection.focusIndex") ?: 0
    private var searchOptions = LibrarySearchOptions(
        saved?.getString("collection.query").orEmpty(),
        LibrarySearchFilter.entries.firstOrNull { it.name == saved?.getString("collection.searchFilter") }
            ?: LibrarySearchFilter.ALL,
    )
    private var displayedSearch: LibrarySearchResult? = null
    private var showingMatchedTracks = saved?.getBoolean("collection.showingMatchedTracks", saved.getBoolean("collection.seedTrackSearch")) == true
    private val searchFilters = listOf(ui.searchAll, ui.searchSongs, ui.searchAlbums, ui.searchArtists, ui.searchPlaylists)
    private val ivory = context.getColor(R.color.takto_portrait_primary)
    private val gold = context.getColor(R.color.player_champagne)
    private val filters = LibraryBrowseControlsBinding.inflate(inflater)
    private val controls = LibraryBrowseControls(filters, model::setBrowseOptions)
    private val dialog = AlertDialog.Builder(context, R.style.CollectionDialog)
        .setTitle(R.string.collection_filters)
        .setView(filters.root)
        .setPositiveButton(android.R.string.ok, null)
        .setNegativeButton(R.string.collection_reset) { _, _ -> reset() }
        .create()

    private val global = GlobalSearchPage(context, artwork, scope, insets, saved,
        model::setGlobalSearch, ::openGlobalCollection, { tracks, index ->
            playTracks(tracks, index, null, "global_search")
        }, { anchor, track -> songActions.show(anchor, track) })

    private fun openGlobalCollection(album: Album) {
        source = null
        ui.flow.submit(listOf(album), album.key, artwork)
        showingMatchedTracks = false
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
                destination == Destination.SEARCH && detail != null -> closeAlbum(false)
                destination != Destination.LIBRARY -> navigate(Destination.LIBRARY)
                detail != null -> closeAlbum()
                ui.detail.isVisible -> Unit
                searching -> cancelSearch()
                singerKey != null -> leaveSinger()
            }
        }
    }

    init {
        filters.libraryQuery.isVisible = false
        (filters.librarySort.parent as LinearLayout).orientation = LinearLayout.VERTICAL
        for (button in listOf(filters.librarySort, filters.libraryArtistFilter, filters.libraryAlbumFilter)) {
            button.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            button.setTextColor(ivory)
        }
        ui.trackList.adapter = adapter
        ui.trackList.setOnItemClickListener { _, _, position, _ ->
            visibleTracks.getOrNull(ui.trackList.trackPosition(position))
                ?.let { track -> collectionPositions[track.uri.toString()]?.let { play(it) } }
        }
        ui.trackAnchor.setOnClickListener { closeAlbum() }
        ui.trackBack.setOnClickListener { closeAlbum() }
        ui.trackShowAll.setOnClickListener {
            showingMatchedTracks = false
            updateTrackResults(focusedTrackUri(), ui.trackList.focusedPosition)
        }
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
        ui.appearanceSettings.libraryBrowsing.setOnClickListener { dialog.show() }
        viewMenu = LibraryViewMenu(ui.headingControls, ui.find, viewMode,
            onSelect = ::switchView, onOpenChanged = { open ->
                menuOpen = open
                syncBack()
            })
        ui.searchPill.query.setText(searchOptions.query)
        ui.searchPill.query.setSelection(ui.searchPill.query.length())
        ui.searchPill.query.doAfterTextChanged {
            if (searching) updateSearch(searchOptions.copy(query = it?.toString().orEmpty()))
        }
        ui.searchPill.query.setOnEditorActionListener { _, action, _ ->
            if (action != EditorInfo.IME_ACTION_DONE) false else {
                ui.searchPill.query.clearFocus()
                insets.hide(WindowInsetsCompat.Type.ime())
                true
            }
        }
        ui.searchPill.clear.setOnClickListener { ui.searchPill.query.text.clear() }
        ui.cancel.setOnClickListener { cancelSearch() }
        searchFilters.zip(LibrarySearchFilter.entries).forEach { (view, filter) ->
            view.setOnClickListener { updateSearch(searchOptions.copy(filter = filter)) }
        }
        ui.openPlayer.setOnClickListener { showPlayer() }
        ui.miniCover.clipToOutline = true
        ui.toggle.setOnClickListener { playback.togglePlayback() }
        ui.miniNext.setOnClickListener { playback.next() }
        ui.root.addView(global, ui.root.indexOfChild(ui.footer), LinearLayout.LayoutParams(-1, 0, 1f))
        ui.navSearch.setOnClickListener { navigate(Destination.SEARCH) }
        ui.navHome.setOnClickListener { navigate(Destination.HOME) }
        ui.navLibrary.setOnClickListener { navigate(Destination.LIBRARY) }
        ui.navSettings.setOnClickListener { navigate(Destination.SETTINGS) }
        ui.footer.attachCaption(ui.info)
        ui.footer.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (bottom - top != oldBottom - oldTop) onImeInsets(imeOverlap)
        }
        search(saved?.getBoolean("collection.search") == true)
        if (destination == Destination.SEARCH) global.activate(true)
        else model.setGlobalSearch(searchOptions.takeIf { searching })
        syncDestination()
        scope.launch {
            model.catalog.collect { catalog ->
                if (catalog != null && !searching) {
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
                } else if (searching && result?.options == searchOptions) {
                    if (detail == null) showSearchResults(result)
                    else {
                        val previousMatches = displayedSearch?.matchingTracks?.get(detailKey)
                        val updated = result.sourceCollections.firstOrNull { it.key == detailKey }
                        displayedSearch = result
                        if (updated == null) closeAlbum()
                        else if (updated != detail) {
                            listPosition = ui.trackList.focusedPosition
                            openAlbum(updated, animate = false)
                        } else if (showingMatchedTracks && previousMatches != result.matchingTracks[detailKey]) {
                            updateTrackResults(focusedTrackUri(), ui.trackList.focusedPosition)
                        }
                    }
                }
            }
        }
    }

    private fun openBrowseItem(item: Album) {
        if (browseList != null) focusKey = item.key
        viewMenu.close()
        when {
            item.creation -> workflows.start()
            !searching && category == Category.SINGER && singerKey == null -> enterSinger(item)
            else -> openAlbum(item)
        }
    }

    private fun switchView(next: LibraryViewMode) {
        if (next == viewMode) return
        browseList?.focusedKey?.let { focusKey = it }
        viewMode = next
        viewPreferences.edit().putString("mode", next.name).apply()
        removeBrowseList()
        source?.let { submitBrowseItems(it, focusKey) }
        val content = browseList ?: ui.flow
        val visible = ui.coverGroup.isVisible
        ui.flow.isVisible = visible && browseList == null
        if (!ui.footer.split) ui.info.isVisible = visible && browseList == null
        syncBrowseCaption()
        syncFlowActive()
        content.alpha = if (visible && content.pillAnimationsEnabled()) 0f else 1f
        if (content.alpha == 0f) content.animate().alpha(1f).setDuration(170).start()
    }

    private fun submitBrowseItems(items: List<Album>, key: String?) {
        if (viewMode == LibraryViewMode.FLOW || searching) {
            ui.flow.submit(items, key, artwork, focusIndex)
            return
        }
        val list = browseList ?: LibraryBrowseList(
            context, viewMode == LibraryViewMode.GRID, artwork, ::openBrowseItem
        ).also {
            browseList = it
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

    private fun openLibrarySearch() {
        if (detail != null) closeAlbum(animate = false)
        searchOrigin = focusKey
        originIndex = focusIndex
        search(true)
        model.setGlobalSearch(searchOptions)
        ui.searchPill.query.requestFocus()
        ui.searchPill.query.post {
            if (searching && ui.searchPill.query.hasFocus()) insets.show(WindowInsetsCompat.Type.ime())
        }
    }

    private fun navigate(next: Destination) {
        if (destination == next) return
        viewMenu.close()
        songActions.dismiss()
        if (searching && next != Destination.LIBRARY) {
            ui.searchPill.query.clearFocus()
            insets.hide(WindowInsetsCompat.Type.ime())
        }
        val leavingSearch = destination == Destination.SEARCH
        if (leavingSearch || next == Destination.SEARCH) {
            if (detailKey != null) closeAlbum(false)
            if (leavingSearch) global.activate(false)
        }
        destination = next
        if (next == Destination.SEARCH) global.activate(true)
        if (leavingSearch) {
            model.setGlobalSearch(searchOptions.takeIf { searching })
            if (searching) displayedSearch?.let(::showSearchResults)
            else lastLibrary?.let { renderLibrary(it, lastPlayer?.connectionFailed == true) }
        }
        syncDestination()
    }

    private var imeOverlap = 0

    fun onImeInsets(overlap: Int) {
        imeOverlap = overlap
        // Only shorten the result lists. The keyboard covers the footer first.
        val covered = (overlap - ui.footer.height).coerceAtLeast(0)
        if (global.paddingBottom != covered) global.setPadding(0, 0, 0, covered)
    }

    private fun syncDestination(animateTracks: Boolean = false) {
        val library = destination == Destination.LIBRARY
        ui.footer.isVisible = true
        val page = destination == Destination.SEARCH
        global.show(page && detail == null)
        ui.navigation.select(when (destination) {
            Destination.HOME -> ui.navHome
            Destination.LIBRARY -> ui.navLibrary
            Destination.SEARCH -> ui.navSearch
            Destination.SETTINGS -> ui.navSettings
        })
        ui.placeholder.isVisible = destination == Destination.HOME
        if (ui.placeholder.isVisible) ui.placeholder.setText(R.string.nav_home)
        ui.libraryStage.isVisible = library || (page && detail != null)
        ui.browse.isVisible = ui.libraryStage.isVisible
        trackMotion.show(ui.libraryStage.isVisible && detail != null, animateTracks && active && library)
        syncBrowseCaption()
        syncFlowActive()
        syncBack()
    }

    private fun syncBack() {
        syncTrackSurface()
        syncRefreshButton(model.state.value.isLoading)
        onBrowseSearchVisibilityChanged(detail == null && (
            destination == Destination.SEARCH || (destination == Destination.LIBRARY && searching)
        ))
        back.isEnabled = menuOpen || destination != Destination.LIBRARY || searching || singerKey != null || detail != null || ui.detail.isVisible
        syncBrowseCaption()
    }

    private fun syncTrackSurface() {
        onTrackSurfaceVisibilityChanged(active && ui.libraryStage.isVisible && ui.detail.isVisible)
    }

    private fun syncBrowseCaption() {
        ui.footer.setTrackSelection(
            (destination == Destination.SEARCH && (ui.footer.split || detail != null)) ||
                (destination == Destination.LIBRARY && (detail != null || ui.detail.isVisible))
        )
        if (ui.footer.split) {
            ui.info.visibility = if (destination == Destination.LIBRARY && detail == null &&
                !ui.detail.isVisible && ui.flow.isVisible) View.VISIBLE else View.INVISIBLE
        }
    }

    private fun title(album: Album) = album.title ?: context.getString(R.string.unknown_album)
    private fun artist(album: Album) = album.artist ?: context.getString(
        if (album.compilation) R.string.various_artists else R.string.unknown_artist
    )
    private fun search(value: Boolean) {
        if (value) removeBrowseList()
        searching = value
        ui.heading.visibility = if (value) View.INVISIBLE else View.VISIBLE
        ui.searchBar.isVisible = value
        syncSearchFilters()
        syncBack()
    }

    private fun syncSearchFilters() {
        ui.searchPill.clear.isVisible = searchOptions.query.isNotEmpty()
        searchFilters.forEachIndexed { index, view ->
            view.isSelected = LibrarySearchFilter.entries[index] == searchOptions.filter
        }
    }

    private fun updateSearch(options: LibrarySearchOptions) {
        searchOptions = options
        syncSearchFilters()
        model.setGlobalSearch(options)
    }

    private fun cancelSearch() {
        ui.searchPill.query.clearFocus()
        insets.hide(WindowInsetsCompat.Type.ime())
        ui.footer.isVisible = true
        focusKey = searchOrigin
        focusIndex = originIndex
        searchOrigin = null
        displayedSearch = null
        searchOptions = LibrarySearchOptions()
        search(false)
        ui.searchPill.query.text.clear()
        model.setGlobalSearch(null)
        source = null
        lastLibrary?.let { renderLibrary(it, lastPlayer?.connectionFailed == true) }
    }

    private fun showCaption(album: Album) {
        ui.title.text = title(album)
        val matches = displayedSearch?.matchingTracks?.get(album.key)?.size ?: 0
        ui.artist.text = if (album.liked) null else if (matches == 0) artist(album) else {
            val count = context.resources.getQuantityString(R.plurals.library_search_matching_songs, matches, matches)
            context.getString(R.string.library_search_caption, artist(album), count)
        }
    }

    private fun showSearchResults(result: LibrarySearchResult) {
        displayedSearch = result
        val matches = result.collections
        val items = when (result.options.filter) {
            LibrarySearchFilter.ALL, LibrarySearchFilter.PLAYLISTS -> matches + createCassette
            else -> matches
        }
        if (source != items) {
            source = items
            // Prefer a real match when typing brings results back after an empty search.
            val key = focusKey.takeUnless { it == createCassette.key && matches.isNotEmpty() }
            val fallback = focusIndex.coerceAtMost(matches.lastIndex.coerceAtLeast(0))
            ui.flow.submit(items, key, artwork, fallback, animateChanges = true)
        }
        val hasResults = items.isNotEmpty()
        ui.flow.selected?.let(::showCaption)
        if (!hasResults) {
            ui.title.text = null
            ui.artist.text = null
        }
        val params = ui.message.layoutParams as LinearLayout.LayoutParams
        if (params.weight != 1f) {
            params.weight = 1f
            params.height = 0
            ui.message.layoutParams = params
        }
        ui.message.isVisible = !hasResults
        ui.status.isVisible = !hasResults
        ui.status.setText(R.string.library_search_no_results)
        ui.libraryAction.isVisible = false
        ui.flow.isVisible = hasResults
        ui.coverGroup.isVisible = hasResults
        if (ui.footer.split) syncBrowseCaption() else ui.info.isVisible = hasResults
        restoreSearchDetail(result, model.state.value)
    }

    private fun restoreSearchDetail(result: LibrarySearchResult, state: LibraryState) {
        val restoring = detailKey ?: return
        if (detail != null) return
        val album = result.sourceCollections.firstOrNull { it.key == restoring }
        if (album != null) openAlbum(album, animate = false, restoring = true)
        else if (state.hasPermission && !state.isLoading && !state.browse.isUpdating &&
            result.sourceCollections.any { !it.isPlaylist } == state.tracks.isNotEmpty()
        ) closeAlbum(animate = false)
    }

    private fun reset() {
        model.setBrowseOptions(LibraryBrowseOptions())
    }

    private fun play(index: Int, shuffle: Boolean? = null) {
        val album = detail ?: return
        val source = when {
            album.liked -> album.key
            album.isPlaylist -> album.key
            else -> "album:${album.key}"
        }
        playTracks(album.tracks, index, shuffle, source)
    }

    private fun playTracks(tracks: List<Track>, index: Int, shuffle: Boolean?, source: String) {
        if (index !in tracks.indices) return
        if (!playback.state.value.isConnected) {
            Toast.makeText(context, R.string.playback_connection_error, Toast.LENGTH_SHORT).show()
            return
        }
        playback.play(tracks, index, shuffle, source)
        showPlayer()
    }

    private fun openAlbum(album: Album, animate: Boolean = true, restoring: Boolean = false) {
        val entering = detail == null
        val focus = if (entering) restoredTrack else focusedTrackUri()
        restoredTrack = null
        ui.searchPill.query.clearFocus()
        insets.hide(WindowInsetsCompat.Type.ime())
        if (destination == Destination.LIBRARY && entering && !restoring && album.key in displayedSearch?.songOnlyCollections.orEmpty()) {
            showingMatchedTracks = true
        }
        detail = album
        detailKey = album.key
        trackAlbum = album
        collectionPositions = album.tracks.mapIndexed { index, track -> track.uri.toString() to index }.toMap()
        ui.trackAlbumTitle.text = title(album)
        ui.trackAlbumArtist.isVisible = !album.isPlaylist && (album.artist != null || album.compilation)
        ui.trackAlbumArtist.text = if (ui.trackAlbumArtist.isVisible) artist(album) else null
        val statistics = collectionStatistics(album)
        val year = if (album.isPlaylist) null else
            album.tracks.mapNotNull { releaseYear(it.metadata) }.distinct().singleOrNull()
        ui.trackAlbumStatistics.text = if (year == null) statistics
            else context.getString(R.string.library_track_year_statistics, year, statistics)
        ui.trackArtwork.bind(album, artwork, scope, model.artworkPalettes, model.appearancePreferences.load())
        ui.trackActions.isVisible = album.playlist != null
        updateTrackResults(focus, listPosition)
        syncTrackPlaybackActions()
        if (entering) syncDestination(animateTracks = animate)
    }

    private fun closeAlbum(animate: Boolean = true) {
        songActions.dismiss()
        showingMatchedTracks = false
        restoredTrack = null
        detailKey = null
        detail = null
        listPosition = 0
        syncDestination(animateTracks = animate)
        if (destination == Destination.LIBRARY && searching) model.globalSearch.value?.takeIf { it.options == searchOptions }?.let(::showSearchResults)
    }

    private fun focusedTrackUri(): String? = visibleTracks.getOrNull(ui.trackList.focusedPosition)?.uri?.toString()

    private fun updateTrackResults(focus: String?, fallback: Int) {
        val album = detail ?: return
        val matches = displayedSearch?.matchingTracks?.get(album.key).takeIf { showingMatchedTracks }
        val tracks = if (matches != null) album.tracks.filter { it.uri.toString() in matches } else album.tracks
        ui.trackShowAll.isVisible = matches != null && tracks.size < album.tracks.size
        applyTrackResults(tracks, focus, fallback)
    }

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
        val previous = lastPlayer
        if (state !== lastLibrary || player.connectionFailed != previous?.connectionFailed) {
            renderLibrary(state, player.connectionFailed)
            lastLibrary = state
        }
        if (player != previous) {
            renderMini(player, previous)
            lastPlayer = player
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
        controls.render(state)
        syncRefreshButton(state.isLoading)
        if (searching) {
            displayedSearch?.let { restoreSearchDetail(it, state) }
            return
        }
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
        if (scanning && active && destination == Destination.LIBRARY && !searching && detail == null) {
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
        out.putString("collection.category", category.name)
        out.putString("collection.singer", singerKey)
        out.putInt("collection.singerPosition", singerPosition)
        out.putString("collection.destination", destination.name)
        out.putString("collection.focus", if (detail == null) browseList?.focusedKey ?: focusKey else focusKey)
        out.putString("collection.origin", searchOrigin)
        out.putInt("collection.originIndex", originIndex)
        out.putInt("collection.focusIndex", focusIndex)
        out.putString("collection.query", searchOptions.query)
        out.putString("collection.searchFilter", searchOptions.filter.name)
        out.putBoolean("collection.showingMatchedTracks", showingMatchedTracks)
        out.putBoolean("collection.search", searching)
        out.putString("collection.album", detailKey)
        out.putInt("collection.row", if (detail != null) ui.trackList.focusedPosition else listPosition)
        out.putString("collection.trackUri", if (detail != null) focusedTrackUri() else restoredTrack)
    }

    fun dispose() {
        setActive(false)
        removeBrowseList()
        appearance.dispose()
        workflows.dispose()
        ui.miniCover.clear()
        ui.trackArtwork.clear()
        trackMotion.dispose()
        dialog.dismiss()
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
            val album = trackAlbum
            val showArtist = album?.isPlaylist == true || album?.compilation == true ||
                (track.metadata.artist != null && track.metadata.artist != album?.artist)
            row.artist.isVisible = showArtist
            row.artist.text = if (showArtist) track.metadata.artist ?: context.getString(R.string.unknown_artist) else ""
            val ordinal = (collectionPositions[track.uri.toString()] ?: position) + 1
            row.number.text = (track.metadata.trackNumber?.takeIf { trackAlbum?.isPlaylist != true && it > 0 }
                ?: ordinal).toString()
            bindPlaying(row, track, playback.state.value)
            row.duration.text = track.durationMs?.takeIf { it > 0 }?.let { DateUtils.formatElapsedTime(it / 1000) }.orEmpty()
            row.title.setOnClickListener {
                val displayedPosition = if (visibleTracks.getOrNull(position)?.uri == track.uri) position
                    else visibleTracks.indexOfFirst { it.uri == track.uri }
                if (displayedPosition >= 0) {
                    ui.trackList.performTrackClick(row.root, displayedPosition, getItemId(displayedPosition))
                }
            }
            row.trackRowOptions.contentDescription = context.getString(R.string.library_track_options_title, title)
            row.trackRowOptions.setOnClickListener {
                songActions.show(it, track)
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
