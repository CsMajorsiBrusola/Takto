package com.takto.app.library

import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.view.Gravity
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.ViewCompat
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.*
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.takto.app.R
import com.takto.app.playback.LocalArtwork
import kotlinx.coroutines.*
import kotlin.math.roundToInt

internal class PlaylistWorkflow(
    private val context: Context,
    private val model: LibraryViewModel,
    private val artwork: LocalArtwork,
    private val scope: CoroutineScope,
    private val pickPhoto: () -> Unit,
    private val obscured: (Boolean) -> Unit,
    private val completed: () -> Unit,
) {
    private val carbon = context.getColor(R.color.takto_portrait_surface)
    private val ivory = context.getColor(R.color.takto_portrait_primary)
    private val champagne = context.getColor(R.color.player_champagne)
    private val muted = context.getColor(R.color.takto_portrait_secondary)
    private val surfaceColor = context.getColor(R.color.playlist_surface)
    private val wide get() = context.resources.configuration.run { screenWidthDp >= 520 && screenWidthDp > screenHeightDp }
    private var surface: Dialog? = null
    private var work: Job? = null

    init {
        scope.launch {
            model.playlistResult.collect { result ->
                if (result != null) {
                    model.acknowledgePlaylistResult()
                    if (result) {
                        close()
                        completed()
                    } else {
                        message("Could not save the playlist")
                        resume()
                    }
                }
            }
        }
    }

    fun start(track: Track? = null) {
        model.playlistDraft = PlaylistDraft(songs = linkedSetOf<String>().apply {
            track?.let { add(it.uri.toString()) }
        })
        resume()
    }

    fun onPhoto(uri: Uri?) {
        val draft = model.playlistDraft ?: return
        if (uri != null) {
            draft.imageUri = uri
            draft.framing.reset()
            draft.page = PlaylistPage.EDITOR
        } else draft.page = PlaylistPage.IDENTITY
        resume()
    }

    fun resume() {
        val draft = model.playlistDraft ?: return
        when (draft.page) {
            PlaylistPage.IDENTITY -> identity(draft)
            PlaylistPage.SONGS -> songs(draft)
            PlaylistPage.ARTWORK -> artworkMenu(draft)
            PlaylistPage.ALBUM_ART -> albums(draft)
            PlaylistPage.EDITOR -> editor(draft)
        }
    }

    private fun dp(value: Int) = (value * context.resources.displayMetrics.density + .5f).toInt()
    private val small = context.resources.getDimensionPixelSize(R.dimen.playlist_space_small)
    private val medium = context.resources.getDimensionPixelSize(R.dimen.playlist_space_medium)
    private val large = context.resources.getDimensionPixelSize(R.dimen.playlist_space_large)
    private val section = context.resources.getDimensionPixelSize(R.dimen.playlist_space_section)

    private fun column() = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private fun row() = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
    private fun text(value: String, size: Float = 16f) = TextView(context).apply {
        text = value
        textSize = size
        setTextColor(ivory)
        gravity = Gravity.CENTER_VERTICAL
    }
    private enum class Action { TEXT, OUTLINE, PRIMARY, DESTRUCTIVE }

    private fun button(label: String, action: () -> Unit) = actionButton(label, Action.TEXT, action)

    private fun actionButton(label: String, style: Action, action: () -> Unit) = Button(context).apply {
        text = label
        isAllCaps = false
        minHeight = dp(48)
        minimumHeight = dp(48)
        minWidth = dp(48)
        minimumWidth = dp(48)
        textSize = 14f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        backgroundTintList = null
        stateListAnimator = null
        elevation = 0f
        background = when (style) {
            Action.PRIMARY -> context.getDrawable(R.drawable.playlist_primary)
            Action.OUTLINE -> context.getDrawable(R.drawable.playlist_secondary)
            else -> android.graphics.drawable.RippleDrawable(
                ColorStateList.valueOf(context.getColor(R.color.takto_portrait_ripple)), null,
                GradientDrawable().apply { cornerRadius = section.toFloat(); setColor(Color.WHITE) })
        }
        setTextColor(ColorStateList(
            arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
            intArrayOf(context.getColor(R.color.takto_portrait_secondary), when (style) {
                Action.PRIMARY -> carbon
                Action.DESTRUCTIVE -> context.getColor(R.color.playlist_destructive)
                Action.OUTLINE -> champagne
                Action.TEXT -> ivory
            })
        ))
        setPadding(medium, small, medium, small)
        setOnClickListener { action() }
    }

    private fun Button.icon(resource: Int) {
        setCompoundDrawablesRelativeWithIntrinsicBounds(resource, 0, 0, 0)
        compoundDrawablePadding = small
    }

    private fun option(label: String, resource: Int, action: () -> Unit) =
        actionButton(label, Action.TEXT, action).apply {
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            icon(resource)
        }

    private fun input(value: String, label: String) = EditText(context).apply {
        hint = label
        setText(value)
        setSingleLine(true)
        textSize = 16f
        minHeight = dp(48)
        backgroundTintList = null
        background = context.getDrawable(R.drawable.playlist_input)
        setPadding(large, small, large, small)
        setTextColor(ivory)
        setHintTextColor(muted)
    }

    private fun panel(title: String, onClose: () -> Unit) = ModalColumn(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(large, medium, large, large)
        if (!wide) {
            val handle = View(context).apply {
                background = GradientDrawable().apply {
                    setColor(0xff535353.toInt())
                    cornerRadius = dp(2).toFloat()
                }
            }
            addView(handle, LinearLayout.LayoutParams(dp(32), dp(4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = small
            })
        }
        addView(row().apply {
            addView(column().apply {
                addView(text(title).apply { setTextAppearance(R.style.PlaylistHeading) })
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(ImageButton(context).apply {
                contentDescription = "Close"
                backgroundTintList = null
                stateListAnimator = null
                background = context.getDrawable(R.drawable.playlist_secondary)
                setImageResource(R.drawable.ic_playlist_close)
                setOnClickListener { onClose() }
            }, LinearLayout.LayoutParams(dp(48), dp(48)))
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = medium })
    }

    private class ModalColumn(context: Context) : LinearLayout(context) {
        var heightLimit = Int.MAX_VALUE
        var fillHeight = false
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val mode = MeasureSpec.getMode(heightMeasureSpec)
            val available = if (mode == MeasureSpec.UNSPECIFIED) heightLimit else MeasureSpec.getSize(heightMeasureSpec)
            val height = minOf(available, heightLimit)
            super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(height,
                if (fillHeight) MeasureSpec.EXACTLY else MeasureSpec.AT_MOST))
        }
    }

    @Suppress("DEPRECATION")
    private fun show(content: View, fraction: Float = .70f, expandable: Boolean = false,
                     fullscreen: Boolean = false, cancel: () -> Unit) {
        closeSurface()
        obscured(true)
        val config = context.resources.configuration
        val height = dp(config.screenHeightDp)
        val width = dp(config.screenWidthDp)
        val sheet = !wide && !fullscreen
        val dialog = if (sheet) BottomSheetDialog(context, R.style.PlaylistSheetDialog) else Dialog(context)
        surface = dialog
        val compact = fraction < .6f && !fullscreen
        val viewport = if (compact) ScrollView(context).apply {
            isFillViewport = true
            addView(content)
        } else content
        val container = if (wide && !fullscreen) android.widget.FrameLayout(context).apply {
            setPadding(0, large, 0, large)
            addView(viewport, android.widget.FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_VERTICAL))
        } else viewport
        if (!fullscreen) {
            viewport.setBackgroundResource(if (sheet) R.drawable.playlist_sheet_surface else R.drawable.playlist_floating_surface)
            viewport.clipToOutline = !sheet
        }
        if (content is ModalColumn && !compact) {
            content.fillHeight = expandable
            content.heightLimit = if (sheet) (height * if (expandable) .94f else fraction).toInt()
                else (height - dp(32)).coerceAtLeast(1)
        }
        if (dialog is BottomSheetDialog) dialog.behavior.maxWidth = dp(560)
        dialog.setContentView(container)
        dialog.setCanceledOnTouchOutside(false)
        dialog.setOnCancelListener { cancel() }
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        dialog.show()
        dialog.window?.apply {
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(.28f)
            decorView.elevation = 0f
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            navigationBarColor = if (sheet) surfaceColor else carbon
            WindowCompat.getInsetsController(this, decorView).isAppearanceLightNavigationBars = false
            if (android.os.Build.VERSION.SDK_INT >= 29) isNavigationBarContrastEnforced = false
            if (!sheet) {
                setGravity(if (fullscreen) Gravity.CENTER else Gravity.RIGHT or Gravity.CENTER_VERTICAL)
                if (!fullscreen) attributes = attributes.apply { x = large }
                setLayout(if (fullscreen) -1 else (width * .53f).toInt().coerceIn(dp(288), dp(560)).coerceAtMost(width - dp(32)),
                    if (fullscreen) -1 else -2)
            }
        }
        if (dialog is BottomSheetDialog) {
            val body = dialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
            body?.background = null
            body?.elevation = 0f
            dialog.behavior.skipCollapsed = !expandable
            if (expandable) dialog.behavior.peekHeight = (height * .65f).toInt()
            dialog.behavior.state = if (expandable) com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_COLLAPSED
                else com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
        }
        if (content is ModalColumn && !compact) {
            ViewCompat.setOnApplyWindowInsetsListener(container) { _, insets ->
                val ime = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
                val bars = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
                val maximum = if (sheet) (height * if (expandable) .94f else fraction).toInt() else height - dp(32)
                val limit = minOf(maximum, height - (ime - bars).coerceAtLeast(0) - if (sheet) 0 else dp(32)).coerceAtLeast(1)
                if (content.heightLimit != limit) {
                    content.heightLimit = limit
                    content.requestLayout()
                }
                insets
            }
            ViewCompat.requestApplyInsets(container)
        }
    }

    private fun closeSurface() {
        work?.cancel()
        work = null
        surface?.setOnCancelListener(null)
        surface?.dismiss()
        surface = null
    }

    fun dispose() = closeSurface()

    private fun close() {
        closeSurface()
        obscured(false)
    }

    private fun confirmDiscard(draft: PlaylistDraft) {
        if (draft.saving) { resume(); return }
        if (!draft.editing && !draft.hasChanges) {
            model.playlistDraft = null
            close()
            return
        }
        show(panel("Discard changes?", onClose = { resume() }).apply {
            addView(button("Keep editing") { resume() })
            addView(actionButton("Discard", Action.DESTRUCTIVE) {
                model.playlistDraft = null
                val temp = draft.pendingArt
                scope.launch(Dispatchers.IO) { temp?.delete() }
                close()
            })
        }, .4f, cancel = ::resume)
    }

    private fun identity(draft: PlaylistDraft) {
        val close = { confirmDiscard(draft) }
        val root = panel(if (draft.editing) "Edit Mixtape" else "New Mixtape", close)
        val body = column()
        root.addView(ScrollView(context).apply { isVerticalScrollBarEnabled = false; addView(body) }, LinearLayout.LayoutParams(-1, -2, 1f))
        val preview = ArtworkPreview(context).apply {
            contentDescription = "Choose playlist artwork"
            setOnClickListener { draft.page = PlaylistPage.ARTWORK; resume() }
        }
        val save = actionButton(if (draft.editing) "Save Playlist" else "Create Playlist", Action.PRIMARY) {
            if (!draft.saving && draft.name.isNotBlank()) {
                model.savePlaylist(draft)
                // Keep the active draft immutable while its transaction runs.
                resume()
            }
        }
        save.isEnabled = draft.name.isNotBlank() && !draft.saving
        body.addView(row().apply {
            addView(column().apply {
                gravity = Gravity.CENTER_HORIZONTAL
                addView(preview, LinearLayout.LayoutParams(dp(78), dp(92)))
                setOnClickListener { preview.performClick() }
            }, LinearLayout.LayoutParams(dp(100), -2))
            addView(column().apply {
                addView(text("PLAYLIST NAME", 11f).apply { setTextColor(muted); letterSpacing = .08f },
                    LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = small })
                addView(input(draft.name, "Playlist name").apply {
                    doAfterTextChanged { draft.name = it.toString(); save.isEnabled = draft.name.isNotBlank() && !draft.saving }
                })
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = medium })
        })
        body.addView(row().apply {
            addView(column().apply {
                addView(text("Songs", 17f).apply { typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL) })
                addView(text("${draft.songs.size} selected", 12f).apply { setTextColor(muted) })
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(actionButton("Add songs", Action.OUTLINE) {
                draft.page = PlaylistPage.SONGS
                resume()
            }.apply { icon(R.drawable.ic_playlist_plus) })
        })
        val tracks = model.state.value.tracks.associateBy { it.uri.toString() }
        val ordered = draft.songs.toList()
        ordered.forEachIndexed { index, uri ->
            body.addView(row().apply {
                val track = tracks[uri]
                addView(text(track?.metadata?.title ?: "Unavailable song", 14f), LinearLayout.LayoutParams(0, dp(48), 1f))
                if (index > 0) addView(button("↑") {
                    val reordered = draft.songs.toMutableList()
                    reordered[index] = reordered[index - 1]
                    reordered[index - 1] = uri
                    draft.songs.clear()
                    draft.songs.addAll(reordered)
                    resume()
                }.apply { contentDescription = "Move song up" })
                addView(button("Remove") { draft.songs.remove(uri); resume() })
            })
        }
        root.addView(save, LinearLayout.LayoutParams(-1, -2).apply { topMargin = medium })
        if (draft.saving) {
            fun disable(view: View) {
                view.isEnabled = false
                if (view is ViewGroup) for (i in 0 until view.childCount) disable(view.getChildAt(i))
            }
            disable(root)
        }
        show(root, fraction = if (draft.songs.isEmpty()) .60f else .70f, cancel = close)
        work = scope.launch {
            preview.bitmap = when (draft.artworkKind) {
                "custom" -> (draft.pendingArt ?: model.playlists.artworkFile(draft.artworkRef))?.let { artwork.lookupFile(it, 256).bitmap }
                "album" -> draft.artworkRef?.let { artwork.load(Uri.parse(it), 256) }
                else -> null
            }
        }
    }

    private fun identityPage(draft: PlaylistDraft) { draft.page = PlaylistPage.IDENTITY; resume() }

    private fun artworkMenu(draft: PlaylistDraft) {
        val back = { identityPage(draft) }
        show(panel("Playlist artwork", onClose = back).apply {
            addView(option("Choose photo", R.drawable.ic_playlist_photo) { closeSurface(); pickPhoto() })
            addView(option("Use album artwork", R.drawable.ic_nav_library) { draft.page = PlaylistPage.ALBUM_ART; resume() })
            addView(option("Use default artwork", R.drawable.ic_player_cassette) { updateArt(draft, "default", null) })
            if (draft.artworkKind == "custom") addView(actionButton("Remove custom artwork", Action.DESTRUCTIVE) { updateArt(draft, "default", null) })
        }, .4f, cancel = back)
    }

    private fun updateArt(draft: PlaylistDraft, kind: String, reference: String?) {
        val old = draft.pendingArt
        draft.pendingArt = null
        scope.launch(Dispatchers.IO) { old?.delete() }
        draft.artworkKind = kind
        draft.artworkRef = reference
        identityPage(draft)
    }

    private fun albums(draft: PlaylistDraft) {
        val close = { draft.page = PlaylistPage.ARTWORK; resume() }
        val tracks = model.state.value.tracks
        val entries = AlbumIndex(tracks).visible(tracks)
        val root = panel("Album artwork", onClose = close)
        val list = ListView(context)
        root.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        list.adapter = ArrayAdapter(context, android.R.layout.simple_list_item_1, entries.map { it.title.orEmpty() })
        list.setOnItemClickListener { _, _, position, _ ->
            list.isEnabled = false
            work = scope.launch {
                val album = entries[position]
                val track = album.tracks.firstOrNull { artwork.load(it.uri, 256) != null }
                if (track == null) {
                    message("This album has no artwork")
                    list.isEnabled = true
                } else updateArt(draft, "album", track.uri.toString())
            }
        }
        show(root, expandable = true, cancel = close)
    }

    private fun songs(draft: PlaylistDraft) {
        val close = { identityPage(draft) }
        val root = panel("Add Songs", onClose = close)
        val tracks = model.state.value.tracks
        val selected = text("${draft.songs.size} selected", 13f).apply { setTextColor(muted) }
        val rows = ListView(context).apply {
            divider = null
            setRecyclerListener { (it as? SongCell)?.art?.clear() }
        }
        val adapter = SongRows(draft)
        rows.adapter = adapter
        rows.setOnItemClickListener { _, _, position, _ ->
            val uri = adapter.items[position].uri.toString()
            if (!draft.songs.add(uri)) draft.songs.remove(uri)
            selected.text = "${draft.songs.size} selected"
            adapter.notifyDataSetChanged()
        }
        fun filter(query: String) {
            work?.cancel()
            work = scope.launch {
                val result = withContext(Dispatchers.Default) {
                    val needles = foldedMetadata(query).trim().split(' ').filter { it.isNotEmpty() }
                    if (needles.isEmpty()) tracks else tracks.filter { track ->
                        ensureActive()
                        val metadata = track.metadata
                        val haystack = foldedMetadata(listOf(metadata.title, metadata.artist, metadata.album).joinToString(" "))
                        needles.all(haystack::contains)
                    }
                }
                adapter.items = result
                adapter.notifyDataSetChanged()
            }
        }
        val search = input(draft.query, "Search songs")
        root.addView(search)
        root.addView(row().apply {
            addView(selected, LinearLayout.LayoutParams(0, -2, 1f))
            addView(actionButton("Done", Action.PRIMARY, close))
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = small })
        root.addView(FrameLayout(context).apply {
            val empty = text("No songs found", 14f).apply {
                setTextColor(muted)
                gravity = Gravity.CENTER
            }
            addView(rows, FrameLayout.LayoutParams(-1, -1))
            addView(empty, FrameLayout.LayoutParams(-1, dp(56), Gravity.TOP))
            rows.emptyView = empty
        }, LinearLayout.LayoutParams(-1, 0, 1f))
        show(root, expandable = true, cancel = close)
        filter(draft.query)
        search.doAfterTextChanged { draft.query = it.toString(); filter(draft.query) }
    }

    private inner class SongRows(private val draft: PlaylistDraft) : BaseAdapter() {
        var items: List<Track> = emptyList()

        override fun getCount() = items.size
        override fun getItem(position: Int) = items[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val cell = convertView as? SongCell ?: SongCell()
            val track = getItem(position)
            cell.art.bind(scope, R.drawable.ic_player_cassette) { size -> artwork.lookup(track.uri, size) }
            cell.title.text = track.metadata.title ?: "Unknown track"
            cell.artist.text = track.metadata.artist ?: "Unknown artist"
            val checked = track.uri.toString() in draft.songs
            cell.indicator.text = if (checked) "✓" else "＋"
            cell.isActivated = checked
            cell.contentDescription = "${cell.title.text}, ${cell.artist.text}, ${if (checked) "selected" else "unselected"}"
            return cell
        }
    }

    private inner class SongCell : LinearLayout(context) {
        val art = ArtworkImage(context)
        val title = text("", 14f)
        val artist = text("", 12f).apply { setTextColor(muted) }
        val indicator = text("", 18f).apply { setTextColor(champagne) }

        init {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(52)
            title.maxLines = 1
            artist.maxLines = 1
            addView(art, LayoutParams(dp(36), dp(36)))
            addView(column().apply { addView(title); addView(artist) },
                LayoutParams(0, -2, 1f).apply { marginStart = small })
            addView(indicator, LayoutParams(dp(32), -2))
        }
    }

    private fun editor(draft: PlaylistDraft) {
        val uri = draft.imageUri ?: return identityPage(draft)
        val cancel = { draft.imageUri = null; identityPage(draft) }
        val root = column().apply {
            setBackgroundColor(carbon)
            setPadding(medium, small, medium, small)
        }
        val preview = ArtworkPreview(context, draft.framing)
        val done = actionButton("Done", Action.OUTLINE) {
            val bitmap = preview.bitmap
            if (bitmap != null) {
                root.findViewWithTag<Button>("done").isEnabled = false
                preview.isEnabled = false
                val framing = draft.framing.snapshot()
                work = scope.launch {
                    var temporary: java.io.File? = null
                    try {
                        val file = withContext(Dispatchers.IO) {
                            PlaylistArtwork.compose(context.cacheDir, bitmap, framing).also { temporary = it }
                        }
                        val old = draft.pendingArt
                        draft.pendingArt = file
                        temporary = null
                        scope.launch(Dispatchers.IO) { old?.delete() }
                        draft.artworkKind = "custom"
                        draft.artworkRef = null
                        draft.imageUri = null
                        identityPage(draft)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        message("Could not save the artwork")
                        resume()
                    } finally {
                        withContext(Dispatchers.IO + NonCancellable) { temporary?.delete() }
                    }
                }
            }
        }
        done.tag = "done"
        done.isEnabled = false
        root.addView(row().apply {
            addView(button("Cancel", cancel))
            addView(text("Adjust Artwork", 20f).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(0, dp(50), 1f))
            addView(done)
        })
        val sliders = column()
        val zoom = SeekBar(context).apply {
            progressTintList = ColorStateList.valueOf(champagne)
            thumbTintList = ColorStateList.valueOf(champagne)
            progressBackgroundTintList = ColorStateList.valueOf(context.getColor(R.color.player_graphite))
            max = 375
            progress = ((draft.framing.zoom - .25f) * 100).roundToInt()
            contentDescription = "Artwork zoom"
        }
        fun refresh() {
            zoom.progress = ((draft.framing.zoom - .25f) * 100).roundToInt()
            preview.invalidate()
        }
        zoom.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, progress: Int, user: Boolean) {
                if (user) { draft.framing.zoom = .25f + progress / 100f; preview.invalidate() }
            }
            override fun onStartTrackingTouch(bar: SeekBar) = Unit
            override fun onStopTrackingTouch(bar: SeekBar) = Unit
        })
        preview.onZoom = { refresh() }
        sliders.addView(text("Zoom", 14f))
        sliders.addView(zoom)
        sliders.addView(actionButton("Rotate 90°", Action.OUTLINE) {
            draft.framing.turns = (draft.framing.turns + 1) % 4; refresh()
        }.apply { icon(R.drawable.ic_playlist_rotate) }, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = small })
        sliders.addView(row().apply {
            fun fit(fill: Boolean) {
                draft.framing.reset()
                draft.framing.fill = fill
                refresh()
            }
            addView(actionButton("Fit", Action.OUTLINE) { fit(false) }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = small })
            addView(actionButton("Fill", Action.OUTLINE) { fit(true) }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = small })
            addView(actionButton("Reset", Action.OUTLINE) { draft.framing.reset(); refresh() })
        })
        val controls = ScrollView(context).apply { addView(sliders) }
        if (wide) root.addView(row().apply {
            addView(preview, LinearLayout.LayoutParams(0, -1, 1f))
            addView(controls, LinearLayout.LayoutParams(dp(250), -2))
        }, LinearLayout.LayoutParams(-1, 0, 1f)) else {
            root.addView(preview, LinearLayout.LayoutParams(-1, 0, 1f))
            root.addView(controls, LinearLayout.LayoutParams(dp(340).coerceAtMost(dp(context.resources.configuration.screenWidthDp) - section), dp(172)).apply { gravity = Gravity.CENTER_HORIZONTAL })
        }
        show(root, fullscreen = true, cancel = cancel)
        work = scope.launch {
            try {
                preview.bitmap = withContext(Dispatchers.IO) { PlaylistArtwork.decode(context, uri) }
                done.isEnabled = true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                message("Could not open this image")
                cancel()
            }
        }
    }

    fun options(cassette: PlaylistCassette) {
        val draft = cassette.draft()
        fun edit(page: PlaylistPage) {
            model.playlistDraft = draft
            draft.page = page
            resume()
        }
        show(panel("Playlist options", onClose = ::close).apply {
            addView(button("Rename playlist") { rename(draft) })
            addView(button("Edit songs and order") { edit(PlaylistPage.IDENTITY) })
            addView(button("Add songs") { edit(PlaylistPage.SONGS) })
            addView(button("Change artwork") { edit(PlaylistPage.ARTWORK) })
            if (draft.artworkKind == "custom") addView(button("Remove custom artwork") {
                model.playlistDraft = draft
                updateArt(draft, "default", null)
            })
            addView(actionButton("Delete playlist", Action.DESTRUCTIVE) { confirmDelete(draft.id) })
        }, .4f, cancel = ::close)
    }

    private fun rename(draft: PlaylistDraft) {
        val root = panel("Rename playlist", onClose = ::close)
        val name = input(draft.name, "Playlist name")
        root.addView(name)
        val save = actionButton("Save", Action.PRIMARY) {
            model.playlistDraft = draft
            draft.name = name.text.toString()
            model.savePlaylist(draft)
        }
        save.isEnabled = draft.name.isNotBlank()
        name.doAfterTextChanged { save.isEnabled = !it.isNullOrBlank() && !draft.saving }
        root.addView(save)
        show(root, .4f, cancel = ::close)
    }

    private fun confirmDelete(id: String) {
        show(panel("Delete playlist?", onClose = ::close).apply {
            addView(text("Your original music files will be kept.", 14f))
            addView(button("Delete playlist") {
                scope.launch {
                    try { model.playlists.delete(id); close() }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { message("Could not delete the playlist") }
                }
            })
            addView(button("Cancel", ::close))
        }, .4f, cancel = ::close)
    }

    private fun message(value: String) = Toast.makeText(context, value, Toast.LENGTH_SHORT).show()
}
