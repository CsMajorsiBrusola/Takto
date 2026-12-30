package com.takto.app.library

import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Bundle
import android.text.TextUtils
import android.view.*
import android.view.inputmethod.EditorInfo
import android.widget.*
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import com.takto.app.R
import com.takto.app.AppThemeSettings
import com.takto.app.databinding.SearchInputBinding
import com.takto.app.playback.LocalArtwork
import com.takto.app.ui.BottomScrollFade
import com.takto.app.ui.TopScrollScrim
import kotlinx.coroutines.CoroutineScope
import kotlin.math.roundToInt

internal class GlobalSearchPage(
    context: Context,
    private val artwork: LocalArtwork,
    private val scope: CoroutineScope,
    private val insets: WindowInsetsControllerCompat,
    saved: Bundle?,
    private val search: (LibrarySearchOptions?) -> Unit,
    private val open: (Album) -> Unit,
    private val play: (List<Track>, Int) -> Unit,
    private val options: (View, Track) -> Unit,
) : FrameLayout(context) {
    private val wide = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    private val champagne = context.getColor(R.color.player_champagne)
    private val ivory = context.getColor(R.color.takto_portrait_primary)
    private val input = SearchInputBinding.inflate(LayoutInflater.from(context), this, false)
    private val left = results(R.id.global_collections)
    private val right = results(R.id.global_songs)
    private val divider = View(context).apply { setBackgroundColor(context.getColor(R.color.player_graphite)) }
    private val empty = label(15f, champagne).apply {
        gravity = Gravity.CENTER
        setText(R.string.library_search_no_results)
    }
    private val positions = mutableMapOf<Int, IntArray>().apply {
        for (list in listOf(left, right)) {
            saved?.getIntArray("global." + list.id)?.let { put(list.id, it) }
        }
    }
    private var displayed: SearchGroups? = null
    private var active = false
    private var artworkActive = false
    private val scrim = TopScrollScrim(context)
    private val header: FrameLayout
    private val headerCollapse: CollapsibleHeader by lazy {
        CollapsibleHeader(header) { offset -> scrim.translationY = -offset.toFloat() }
    }
    private var topInset = 0
    private val skeleton = PendingResults()
    internal val showingPendingRows get() = skeleton.isVisible
    private val showPending = Runnable {
        if (displayed == null && active && artworkActive && isShown && query.isNotBlank()) {
            skeleton.isVisible = true
        }
    }
    private val query get() = input.query.text.toString()
    val headerHeight get() = dp(if (wide) 48 else 96)

    init {
        id = R.id.global_search
        isFocusableInTouchMode = true
        val title = label(23f, ivory).apply {
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, resources.getDimension(R.dimen.library_heading_size))
            setText(R.string.nav_search)
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER_VERTICAL
        }
        input.root.id = NO_ID
        input.query.id = R.id.global_query
        input.clear.id = R.id.global_clear
        header = object : FrameLayout(context) {
            override fun onMeasure(w: Int, h: Int) {
                val available = (MeasureSpec.getSize(w) - paddingLeft - paddingRight).coerceAtLeast(0)
                val edge = if (wide) (title.paint.measureText(title.text.toString()).roundToInt() + dp(8))
                    .coerceAtMost(available / 4) else 0
                title.layoutParams.width = if (wide) edge else available
                input.root.layoutParams.width = minOf(available - 2 * edge, dp(480))
                super.onMeasure(w, h)
            }
        }
        header.setPadding(dp(12), 0, dp(12), 0)
        header.addView(title, FrameLayout.LayoutParams(-2, dp(48), Gravity.START or Gravity.TOP))
        header.addView(input.root, FrameLayout.LayoutParams(-1, dp(48), Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM))
        val columns = LinearLayout(context)
        columns.addView(left, LinearLayout.LayoutParams(0, -1, 1f))
        columns.addView(divider, LinearLayout.LayoutParams(dp(1), -1).apply { setMargins(0, headerHeight + dp(12), 0, dp(12)) })
        columns.addView(right, LinearLayout.LayoutParams(0, -1, 1f))
        addView(FrameLayout(context).apply {
            addView(columns)
            addView(skeleton, FrameLayout.LayoutParams(-1, -1))
            addView(empty, FrameLayout.LayoutParams(-1, -1))
        }, LayoutParams(-1, -1))
        addView(scrim, LayoutParams(-1, headerHeight + dp(20)))
        addView(header, LayoutParams(-1, headerHeight))
        headerCollapse.setHeight(headerHeight)
        observeHeaderScroll(left)
        observeHeaderScroll(right)
        input.query.setText(saved?.getString("global.query").orEmpty())
        input.query.setSelection(input.query.length())
        input.clear.isVisible = query.isNotEmpty()
        input.clear.setOnClickListener { input.query.text.clear() }
        input.query.setOnEditorActionListener { _, action, _ ->
            if (action == EditorInfo.IME_ACTION_DONE) { dismissKeyboard(); true } else false
        }
        input.query.doAfterTextChanged {
            input.clear.isVisible = !it.isNullOrEmpty()
            positions.clear()
            display(null)
            if (active) search(request())
            updatePending()
        }
        setTopEdge(0, AppThemeSettings.surfaceColor(context))
        display(null)
    }

    fun setTopEdge(top: Int, color: Int) {
        scrim.setColor(color)
        if (topInset == top && left.paddingTop != 0) return
        topInset = top
        val clearance = top + headerHeight
        (header.layoutParams as LayoutParams).topMargin = top
        header.requestLayout()
        scrim.layoutParams.height = clearance + dp(20)
        scrim.requestLayout()
        headerCollapse.setHeight(headerHeight)
        for (list in listOf(left, right)) list.setPadding(0, clearance, 0, list.paddingBottom)
        (divider.layoutParams as LinearLayout.LayoutParams).topMargin = clearance + dp(12)
        divider.requestLayout()
        skeleton.setPadding(0, clearance, 0, 0)
        empty.setPadding(0, clearance, 0, empty.paddingBottom)
    }

    fun request() = query.takeIf { it.isNotBlank() }?.let { LibrarySearchOptions(it, categorized = true) }

    fun activate(value: Boolean) {
        active = value
        if (value) search(request()) else dismissKeyboard()
        updatePending()
    }

    private fun updatePending() {
        removeCallbacks(showPending)
        skeleton.isVisible = false
        // Wait beyond the shared search debounce before showing row placeholders.
        if (active && artworkActive && isVisible && displayed == null && query.isNotBlank()) {
            postDelayed(showPending, 350L)
        }
    }

    fun setArtworkActive(value: Boolean) {
        artworkActive = value
        for (list in listOf(left, right)) {
            for (i in 0 until list.childCount) (list.getChildAt(i) as? Row)?.image?.setActive(value)
        }
        updatePending()
    }

    fun dismissKeyboard() {
        input.query.clearFocus()
        insets.hide(WindowInsetsCompat.Type.ime())
    }

    private fun rememberPositions() {
        if (!isVisible) return
        for (list in listOf(left, right)) {
            if (!list.isVisible || list.childCount == 0) continue
            positions[list.id] = intArrayOf(list.firstVisiblePosition, list.getChildAt(0).top - list.paddingTop)
        }
    }

    fun show(visible: Boolean) {
        if (visible == isVisible) return
        if (!visible) rememberPositions()
        isVisible = visible
        updatePending()
        if (visible) {
            for (list in listOf(left, right)) restorePosition(list)
        }
    }

    fun setBottomClearance(footerPx: Int, imeOverlapPx: Int) {
        val overlap = maxOf(footerPx, imeOverlapPx)
        val resultPadding = overlap + dp(12)
        for (list in listOf(left, right)) {
            list.edgeFade.setClearance(footerPx)
            if (list.paddingBottom != resultPadding) list.setPadding(0, list.paddingTop, 0, resultPadding)
        }
        if (empty.paddingBottom != overlap) empty.setPadding(0, empty.paddingTop, 0, overlap)
    }

    private fun restorePosition(list: ListView) {
        val position = positions[list.id] ?: return
        if (list.count > 0) list.setSelectionFromTop(position[0].coerceAtMost(list.count - 1), position[1])
    }

    fun save(out: Bundle) {
        rememberPositions()
        out.putString("global.query", query)
        positions.forEach { (id, anchor) -> out.putIntArray("global." + id, anchor) }
    }

    fun display(groups: SearchGroups?) {
        removeCallbacks(showPending)
        skeleton.isVisible = false
        empty.isVisible = groups != null && groups.songs.isEmpty() && groups.albums.isEmpty() &&
            groups.artists.isEmpty() && groups.playlists.isEmpty()
        if (groups != null && displayed == groups) return
        if (groups != null) rememberPositions()
        displayed = groups
        if (groups == null || empty.isVisible) headerCollapse.reset()
        val collections = buildList {
            groups ?: return@buildList
            if (groups.albums.isNotEmpty()) add(Section(R.string.library_category_albums, groups.albums))
            if (groups.artists.isNotEmpty()) add(Section(R.string.library_search_artists, groups.artists))
            if (groups.playlists.isNotEmpty()) add(Section(R.string.library_category_playlists, groups.playlists))
        }
        val songs = if (groups == null || groups.songs.isEmpty()) emptyList()
            else listOf(Section(R.string.library_search_songs, songs = groups.songs))
        bind(left, if (wide) collections else collections + songs)
        bind(right, if (wide) songs else emptyList())
        divider.isVisible = left.isVisible && right.isVisible
    }

    private fun bind(list: ListView, sections: List<Section>) {
        list.isVisible = sections.isNotEmpty()
        list.adapter = if (sections.isEmpty()) null else Results(sections)
        restorePosition(list)
    }

    private class SearchResults(context: Context) : ListView(context) {
        val edgeFade = BottomScrollFade(this)

        override fun dispatchDraw(canvas: Canvas) {
            edgeFade.draw(canvas) { super.dispatchDraw(canvas) }
        }
    }

    private fun observeHeaderScroll(list: ListView) {
        var scrolling = false
        var previousFirst: Int? = null
        var previousTopOffset = 0
        list.setOnScrollListener(object : AbsListView.OnScrollListener {
            override fun onScrollStateChanged(view: AbsListView, scrollState: Int) {
                scrolling = scrollState != AbsListView.OnScrollListener.SCROLL_STATE_IDLE
            }

            override fun onScroll(view: AbsListView, first: Int, visible: Int, total: Int) {
                val firstChild = view.getChildAt(0) ?: run {
                    previousFirst = null
                    return
                }
                val topOffset = firstChild.top - view.paddingTop
                val atTop = first == 0 && topOffset >= 0
                val previous = previousFirst
                if (atTop) {
                    if (scrolling) headerCollapse.onScroll(0, true)
                } else if (scrolling && previous != null) {
                    val delta = if (first == previous) {
                        previousTopOffset - topOffset
                    } else {
                        (first - previous) * firstChild.height
                    }
                    if (delta != 0) headerCollapse.onScroll(delta, false)
                }
                previousFirst = first
                previousTopOffset = topOffset
            }
        })
    }

    private fun results(viewId: Int) = SearchResults(context).apply {
        id = viewId
        isSaveEnabled = false
        clipToPadding = false
        divider = null
        setRecyclerListener { (it as? Row)?.image?.clear() }
    }

    private data class Section(val title: Int, val albums: List<Album> = emptyList(),
                               val songs: List<Track> = emptyList()) {
        val size = 1 + albums.size + songs.size
    }

    private inner class SectionHeading : androidx.appcompat.widget.AppCompatTextView(this@GlobalSearchPage.context) {
        private val line = Paint().apply { color = context.getColor(R.color.player_graphite) }
        private var separated = false

        init {
            textSize = 17f
            setTextColor(ivory)
            setTypeface(typeface, Typeface.BOLD)
            androidx.core.view.ViewCompat.setAccessibilityHeading(this, true)
        }

        fun bind(title: Int, afterResults: Boolean) {
            setText(title)
            separated = afterResults
            setPadding(dp(12), dp(if (separated) 22 else 14), dp(12), dp(6))
        }

        override fun onDraw(canvas: Canvas) {
            if (separated) {
                canvas.drawRect(paddingLeft.toFloat(), dp(10).toFloat(),
                    (width - paddingRight).toFloat(), dp(11).toFloat(), line)
            }
            super.onDraw(canvas)
        }
    }

    private inner class Results(private val sections: List<Section>) : BaseAdapter() {
        override fun getCount() = sections.sumOf { it.size }
        override fun getItemId(position: Int) = position.toLong()
        override fun getItem(position: Int): Pair<Section, Int> {
            var index = position
            for (section in sections) {
                if (index < section.size) return section to (index - 1)
                index -= section.size
            }
            error("Invalid result position")
        }
        override fun getViewTypeCount() = 2
        override fun getItemViewType(position: Int) = if (getItem(position).second < 0) 0 else 1
        override fun areAllItemsEnabled() = false
        override fun isEnabled(position: Int) = getItemViewType(position) == 1
        override fun getView(position: Int, recycled: View?, parent: ViewGroup): View {
            val (section, index) = getItem(position)
            if (index < 0) return (recycled as? SectionHeading ?: SectionHeading()).apply {
                bind(section.title, afterResults = position > 0)
            }
            return (recycled as? Row ?: Row()).apply { bind(section, index) }
        }
    }

    private inner class Row : LinearLayout(this@GlobalSearchPage.context) {
        val image = ArtworkImage(context).apply {
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(context.getColor(R.color.player_graphite))
                cornerRadius = dp(7).toFloat()
            }
            clipToOutline = true
            scaleType = ImageView.ScaleType.CENTER_CROP
        }
        private val title = label(15f, ivory)
        private val subtitle = label(13f, context.getColor(R.color.takto_portrait_secondary))
        private val format = label(11f, champagne)
        private val menu = ImageButton(context).apply {
            setImageResource(R.drawable.ic_playlist_options)
            setColorFilter(ivory)
            setBackgroundResource(android.R.color.transparent)
        }
        init {
            gravity = Gravity.CENTER_VERTICAL
            title.maxLines = 2
            subtitle.maxLines = 2
            setPadding(dp(12), dp(6), 0, dp(6))
            addView(image, LayoutParams(dp(46), dp(46)))
            addView(LinearLayout(context).apply {
                orientation = VERTICAL
                addView(title)
                addView(subtitle)
            }, LayoutParams(0, -2, 1f).apply { setMargins(dp(10), 0, dp(8), 0) })
            addView(format, LayoutParams(-2, -2))
            format.maxWidth = dp(52)
            addView(menu, LayoutParams(dp(48), dp(48)))
        }

        fun bind(section: Section, index: Int) {
            val album = section.albums.getOrNull(index)
            val track = section.songs.getOrNull(index)
            val meta = track?.metadata
            title.text = album?.title ?: meta?.title ?: context.getString(
                if (album != null) R.string.unknown_album else R.string.unknown_track)
            subtitle.text = if (album == null) meta?.artist ?: context.getString(R.string.unknown_artist)
                else album.artist.takeUnless { album.isPlaylist } ?: resources.getQuantityString(
                    R.plurals.library_track_song_count, album.tracks.size, album.tracks.size)
            val extension = meta?.indexed?.displayName?.substringAfterLast('.', "")
                ?.takeIf { it.length in 2..5 && it.all(Char::isLetterOrDigit) }
            format.text = (extension ?: meta?.embedded?.mimeType?.substringAfterLast('/')?.removePrefix("x-"))?.uppercase()
            format.isVisible = !format.text.isNullOrBlank()
            menu.isVisible = track != null
            if (track != null) {
                menu.contentDescription = context.getString(R.string.library_track_options_title, title.text)
                menu.setOnClickListener { options(it, track) }
            } else menu.setOnClickListener(null)
            setOnClickListener {
                dismissKeyboard()
                if (album != null) open(album) else play(section.songs, index)
            }
            image.setActive(artworkActive)
            image.bind(scope, R.drawable.takto_portrait_fallback_icon) { size ->
                val custom = album?.playlist?.lookup(artwork, size)
                if (custom is LocalArtwork.Result.Loaded) custom
                else (track ?: album?.tracks?.firstOrNull())?.let { artwork.lookup(it.uri, size) }
                    ?: custom ?: LocalArtwork.Result.Missing
            }
        }
    }

    /** One non-interactive canvas, with the same thumbnail size and gutters as real rows. */
    private inner class PendingResults : View(this@GlobalSearchPage.context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = context.getColor(R.color.player_graphite) }
        private var animate = false

        init {
            visibility = GONE
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }

        override fun onVisibilityAggregated(isVisible: Boolean) {
            super.onVisibilityAggregated(isVisible)
            animate = isVisible && ArtworkPulse.durationScale(this) > 0f
            if (animate) ArtworkPulse.watch(this) else ArtworkPulse.stop(this)
        }

        override fun onDetachedFromWindow() {
            ArtworkPulse.stop(this)
            super.onDetachedFromWindow()
        }

        override fun onDraw(canvas: Canvas) {
            paint.alpha = if (animate) ArtworkPulse.alpha else 160
            val count = if (wide) 2 else 1
            val column = width.toFloat() / count
            val radius = dp(7).toFloat()
            for (i in 0 until count) {
                val x = i * column + dp(12)
                val text = x + dp(56)
                var y = paddingTop + dp(48).toFloat()
                while (y < height) {
                    canvas.drawRoundRect(x, y, x + dp(46), y + dp(46), radius, radius, paint)
                    canvas.drawRoundRect(text, y + dp(8), text + (column - dp(80)) * .7f,
                        y + dp(19), radius, radius, paint)
                    canvas.drawRoundRect(text, y + dp(27), text + (column - dp(80)) * .45f,
                        y + dp(36), radius, radius, paint)
                    y += dp(60)
                }
            }
        }
    }

    private fun label(size: Float, color: Int) = TextView(context).apply {
        textSize = size
        setTextColor(color)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()
}
