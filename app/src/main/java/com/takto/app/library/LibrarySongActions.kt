package com.takto.app.library

import android.content.Context
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.media.MediaMetadataRetriever
import android.os.Build
import android.text.format.DateUtils
import android.text.format.Formatter
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import com.takto.app.R
import com.takto.app.databinding.LibrarySongMenuBinding
import com.takto.app.library.db.StoredPlaylist
import com.takto.app.playback.LocalArtwork
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.NumberFormat
import kotlin.math.roundToInt

internal class LibrarySongActions(
    private val context: Context,
    private val model: LibraryViewModel,
    private val scope: CoroutineScope,
    private val artwork: LocalArtwork,
    private val workflows: PlaylistWorkflow,
    private val onQueue: (Track, Boolean) -> Boolean,
) {
    private var popup: PopupWindow? = null
    private var dialog: AlertDialog? = null
    private var metadataJob: Job? = null

    fun show(anchor: View, track: Track, goToAlbum: (() -> Unit)?, goToArtist: (() -> Unit)?) {
        dismiss()
        if (!anchor.isAttachedToWindow) return
        val menu = LibrarySongMenuBinding.inflate(LayoutInflater.from(context))
        val key = track.uri.toString()
        val liked = key in model.state.value.likedSongUris
        menu.songActionLike.setText(if (liked) R.string.song_action_unlike else R.string.song_action_like)

        val ivory = context.getColor(R.color.takto_portrait_primary)
        val champagne = context.getColor(R.color.player_champagne)
        fun action(view: TextView, icon: Int, tint: Int = ivory, perform: (() -> Unit)?) {
            val drawable = context.getDrawable(icon)?.mutate()?.apply {
                setBounds(0, 0, dp(22), dp(22))
                setTint(tint)
            }
            view.setCompoundDrawablesRelative(drawable, null, null, null)
            view.isEnabled = perform != null
            view.alpha = if (perform == null) .5f else 1f
            if (perform != null) view.setOnClickListener {
                popup?.dismiss()
                perform()
            }
        }
        action(menu.songActionAlbum, R.drawable.ic_player_artwork, perform = goToAlbum)
        action(menu.songActionArtist, R.drawable.ic_settings_profile, perform = goToArtist)
        action(menu.songActionLike, if (liked) R.drawable.song_action_liked else R.drawable.now_like_outline,
            if (liked) champagne else ivory) {
            model.setSongLiked(key, key !in model.state.value.likedSongUris)
        }
        action(menu.songActionPlaylist, R.drawable.song_action_playlist) { showPlaylists(track) }
        action(menu.songActionNext, R.drawable.ic_player_next) { queue(track, next = true) }
        action(menu.songActionQueue, R.drawable.song_action_queue) { queue(track, next = false) }
        action(menu.songActionInfo, R.drawable.song_action_info) { showInfo(track) }

        val visible = Rect().also(anchor::getWindowVisibleDisplayFrame)
        val inset = dp(8)
        if (visible.width() <= inset * 2 || visible.height() <= inset * 2) return
        val widthLimit = visible.width() - inset * 2
        menu.root.measure(View.MeasureSpec.makeMeasureSpec(widthLimit, View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(visible.height() - inset * 2, View.MeasureSpec.AT_MOST))
        val width = menu.root.measuredWidth
        val location = IntArray(2).also(anchor::getLocationOnScreen)
        val x = (location[0] + anchor.width - width)
            .coerceIn(visible.left + inset, visible.right - width - inset)
        val bottom = location[1] + anchor.height
        val above = (location[1] - visible.top - inset).coerceAtLeast(0)
        val below = (visible.bottom - inset - bottom).coerceAtLeast(0)
        val desiredHeight = menu.root.measuredHeight
        val openBelow = desiredHeight <= below || below >= above
        val height = minOf(desiredHeight, if (openBelow) below else above)
        if (height <= 0) return
        val top = (if (openBelow) bottom else location[1] - height)
            .coerceIn(visible.top + inset, visible.bottom - height - inset)

        val window = PopupWindow(menu.root, width, height, true).apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            elevation = dp(12).toFloat()
            isOutsideTouchable = true
            setOnDismissListener { popup = null }
        }
        popup = window
        window.showAsDropDown(anchor, x - location[0], top - bottom, Gravity.LEFT)
    }

    fun dismiss() {
        popup?.dismiss()
        dialog?.dismiss()
        metadataJob?.cancel()
        metadataJob = null
    }

    fun queue(track: Track, next: Boolean): Boolean {
        val queued = onQueue(track, next)
        if (!queued) message(R.string.song_action_queue_error)
        return queued
    }

    fun showPlaylists(track: Track) {
        val playlists = model.state.value.playlists
        val covers = SupervisorJob(scope.coroutineContext[Job])
        val coverScope = CoroutineScope(scope.coroutineContext + covers)
        val adapter = object : BaseAdapter() {
            override fun getCount() = playlists.size + 1
            override fun getItem(position: Int) = playlists.getOrNull(position - 1)
            override fun getItemId(position: Int) = position.toLong()

            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val row = convertView as? PlaylistRow ?: PlaylistRow()
                val playlist = getItem(position)
                row.bind(playlist, coverScope)
                return row
            }
        }
        val selection = AlertDialog.Builder(context, R.style.CollectionDialog)
            .setTitle(R.string.song_action_playlist)
            .setAdapter(adapter) { _, position ->
                val record = playlists.getOrNull(position - 1)
                if (record == null) workflows.start(track) else append(record, track)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        showDialog(selection) { covers.cancel() }
    }

    private inner class PlaylistRow : LinearLayout(this@LibrarySongActions.context) {
        private val cover = ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        private val label = TextView(context).apply { setTextColor(context.getColor(R.color.takto_portrait_primary)) }
        private var lookup: Job? = null

        init {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(56)
            setPaddingRelative(dp(20), dp(4), dp(20), dp(4))
            addView(cover, LayoutParams(dp(36), dp(36)).apply { marginEnd = dp(12) })
            addView(label, LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }

        fun bind(stored: StoredPlaylist?, coverScope: CoroutineScope) {
            lookup?.cancel()
            if (stored == null) {
                label.setText(R.string.song_action_new_playlist)
                cover.setImageResource(R.drawable.song_action_playlist)
                return
            }
            label.text = stored.playlist.name
            cover.setImageResource(R.drawable.ic_player_cassette)
            val cassette = PlaylistCassette(stored, model.playlists.artworkFile(stored.playlist.artworkRef))
            lookup = coverScope.launch {
                cassette.lookup(artwork, dp(36)).bitmap?.let(cover::setImageBitmap)
            }
        }
    }

    private fun append(playlist: StoredPlaylist, track: Track) {
        scope.launch {
            val feedback = try {
                if (model.playlists.appendSong(playlist.playlist.id, track.uri.toString()))
                    R.string.song_action_added else R.string.song_action_duplicate
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                R.string.song_action_error
            }
            message(feedback)
        }
    }

    fun showInfo(track: Track) {
        metadataJob = scope.launch {
            val rows = withContext(Dispatchers.IO) { songInfo(track) }
            val info = AlertDialog.Builder(context, R.style.CollectionDialog)
                .setTitle(R.string.song_action_info)
                .setItems(rows.ifEmpty { listOf(context.getString(R.string.song_info_empty)) }.toTypedArray(), null)
                .setPositiveButton(android.R.string.ok, null)
                .create()
            showDialog(info)
        }
    }

    private suspend fun songInfo(track: Track): List<String> = buildList {
        fun row(label: Int, value: String?) {
            if (!value.isNullOrBlank()) add(context.getString(R.string.song_info_entry, context.getString(label), value))
        }
        val meta = track.metadata
        val cached = model.cachedMetadata(track)
        row(R.string.song_info_title, meta.title)
        row(R.string.song_info_artist, meta.artist)
        row(R.string.song_info_album, meta.album)
        row(R.string.song_info_file, meta.indexed.displayName)
        row(R.string.song_info_genre, cached?.genre ?: meta.embedded?.genre)
        row(R.string.song_info_year, cached?.releaseYear?.toString() ?: meta.embedded?.year ?: meta.indexed.year?.toString())
        row(R.string.song_info_track, meta.embedded?.trackNumber ?: meta.trackNumber?.toString())
        row(R.string.song_info_disc, meta.embedded?.discNumber ?: track.discNumber?.toString())
        val duration = track.durationMs ?: cached?.durationMs
        val format = cached?.audioFormat ?: cached?.mimeType ?: meta.embedded?.mimeType
        val needRetriever = cached?.bitrateBps == null || duration == null || format == null ||
            (Build.VERSION.SDK_INT >= 31 && (cached.sampleRateHz == null || cached.bitDepth == null))
        val retriever = if (needRetriever) MediaMetadataRetriever() else null
        try {
            val readable = retriever?.takeIf { runCatching { it.setDataSource(context, track.uri) }.isSuccess }
            fun tag(key: Int) = runCatching { readable?.extractMetadata(key) }.getOrNull()
            row(R.string.song_info_duration, (duration ?: tag(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull())
                ?.takeIf { it > 0 }?.let { DateUtils.formatElapsedTime(it / 1000) })
            row(R.string.song_info_format, format ?: tag(MediaMetadataRetriever.METADATA_KEY_MIMETYPE))
            row(R.string.song_info_bitrate, (cached?.bitrateBps ?: tag(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toLongOrNull())
                ?.takeIf { it > 0 }?.let { context.getString(R.string.song_info_kbps, it / 1000) })
            val sampleRate = cached?.sampleRateHz ?: if (Build.VERSION.SDK_INT >= 31)
                tag(MediaMetadataRetriever.METADATA_KEY_SAMPLERATE)?.toIntOrNull() else null
            row(R.string.song_info_sample_rate, sampleRate?.takeIf { it > 0 }
                ?.let { context.getString(R.string.song_info_hz, NumberFormat.getInstance().format(it)) })
            val bitDepth = cached?.bitDepth ?: if (Build.VERSION.SDK_INT >= 31)
                tag(MediaMetadataRetriever.METADATA_KEY_BITS_PER_SAMPLE)?.toIntOrNull() else null
            row(R.string.song_info_bit_depth, bitDepth?.takeIf { it > 0 }?.let { context.getString(R.string.song_info_bits, it) })
        } finally {
            runCatching { retriever?.release() }
        }
        val bytes = cached?.fileSizeBytes ?: runCatching {
            context.contentResolver.openAssetFileDescriptor(track.uri, "r")?.use { it.length }
        }.getOrNull()
        row(R.string.song_info_size, bytes?.takeIf { it >= 0 }?.let { Formatter.formatFileSize(context, it) })
    }

    private fun showDialog(surface: AlertDialog, closed: () -> Unit = {}) {
        dialog = surface
        surface.setOnDismissListener {
            if (dialog === surface) dialog = null
            closed()
        }
        surface.show()
        surface.window?.setBackgroundDrawableResource(R.drawable.playlist_floating_surface)
    }

    private fun message(id: Int) = Toast.makeText(context, id, Toast.LENGTH_SHORT).show()

    private fun dp(value: Int) = (value * context.resources.displayMetrics.density).roundToInt()
}
