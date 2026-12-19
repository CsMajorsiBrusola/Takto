package com.takto.app.library

import android.widget.Button
import android.widget.PopupMenu
import androidx.core.widget.doAfterTextChanged
import com.takto.app.R
import com.takto.app.databinding.LibraryBrowseControlsBinding

internal class LibraryBrowseControls(
    private val binding: LibraryBrowseControlsBinding,
    private val onOptionsChanged: (LibraryBrowseOptions) -> Unit,
) {
    private var options = LibraryBrowseOptions()
    private var rendering = false
    private var artists = emptyList<LibraryFacet>()
    private var albums = emptyList<LibraryFacet>()
    private var lastBrowse: LibraryBrowseState? = null
    private var lastPermission = false

    init {
        binding.libraryQuery.doAfterTextChanged { text ->
            if (!rendering) changeOptions(options.copy(rawQuery = text?.toString().orEmpty()))
        }
        binding.librarySort.setOnClickListener {
            val button = binding.librarySort
            showChoices(button, LibrarySort.entries, options.sort, { button.context.getString(it.label) }) {
                changeOptions(options.copy(sort = it))
            }
        }
        binding.libraryArtistFilter.setOnClickListener {
            val button = binding.libraryArtistFilter
            val all = button.context.getString(R.string.library_browse_all_artists)
            val selected = artists.firstOrNull { it.key == options.artistKey }
            showChoices(button, listOf(null) + artists, selected, { it?.label ?: all }) {
                changeOptions(options.copy(artistKey = it?.key))
            }
        }
        binding.libraryAlbumFilter.setOnClickListener {
            val button = binding.libraryAlbumFilter
            val all = button.context.getString(R.string.library_browse_all_albums)
            val selected = albums.firstOrNull { it.key == options.albumKey }
            showChoices(button, listOf(null) + albums, selected, { it?.label ?: all }) {
                changeOptions(options.copy(albumKey = it?.key))
            }
        }
    }

    fun render(state: LibraryState) {
        val browse = state.browse
        if (lastBrowse === browse && lastPermission == state.hasPermission) return
        lastBrowse = browse
        lastPermission = state.hasPermission
        val context = binding.root.context
        options = browse.options
        artists = browse.artists
        albums = browse.albums
        if (binding.libraryQuery.text.toString() != options.rawQuery) {
            rendering = true
            binding.libraryQuery.setText(options.rawQuery)
            binding.libraryQuery.setSelection(options.rawQuery.length)
            rendering = false
        }
        binding.libraryQuery.isEnabled = state.hasPermission
        binding.librarySort.isEnabled = state.hasPermission
        binding.libraryArtistFilter.isEnabled = state.hasPermission
        binding.libraryAlbumFilter.isEnabled = state.hasPermission

        val sortLabel = context.getString(options.sort.label)
        binding.librarySort.text = context.getString(R.string.library_browse_sort_label, sortLabel)
        val artist = artists.firstOrNull { it.key == options.artistKey }?.label
            ?: if (options.artistKey == null) context.getString(R.string.library_browse_all_artists)
            else context.getString(R.string.library_browse_unavailable)
        binding.libraryArtistFilter.text = context.getString(R.string.library_browse_artist_label, artist)
        val album = albums.firstOrNull { it.key == options.albumKey }?.label
            ?: if (options.albumKey == null) context.getString(R.string.library_browse_all_albums)
            else context.getString(R.string.library_browse_unavailable)
        binding.libraryAlbumFilter.text = context.getString(R.string.library_browse_album_label, album)
    }

    private fun changeOptions(updated: LibraryBrowseOptions) {
        options = updated
        onOptionsChanged(updated)
    }

    private fun <T> showChoices(
        anchor: Button,
        choices: List<T>,
        selected: T,
        label: (T) -> String,
        onChoose: (T) -> Unit,
    ) {
        val popup = PopupMenu(anchor.context, anchor)
        choices.forEachIndexed { index, choice ->
            popup.menu.add(0, index + 1, index, label(choice)).isChecked = choice == selected
        }
        popup.menu.setGroupCheckable(0, true, true)
        popup.setOnMenuItemClickListener {
            if (anchor.isEnabled) onChoose(choices[it.itemId - 1])
            true
        }
        popup.show()
    }

    private val LibrarySort.label: Int
        get() = when (this) {
            LibrarySort.LIBRARY_ORDER -> R.string.library_browse_sort_default
            LibrarySort.TITLE_ASCENDING -> R.string.library_browse_sort_title_ascending
            LibrarySort.TITLE_DESCENDING -> R.string.library_browse_sort_title_descending
            LibrarySort.ARTIST_ASCENDING -> R.string.library_browse_sort_artist_ascending
            LibrarySort.ARTIST_DESCENDING -> R.string.library_browse_sort_artist_descending
            LibrarySort.ALBUM_ASCENDING -> R.string.library_browse_sort_album_ascending
            LibrarySort.ALBUM_DESCENDING -> R.string.library_browse_sort_album_descending
        }
}
