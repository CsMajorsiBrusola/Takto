package com.takto.app.library

import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.GridView
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.core.graphics.withSave
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.takto.app.R
import com.takto.app.playback.LocalArtwork
import com.takto.app.ui.BottomScrollFade
import com.takto.app.ui.MetadataTextView
import kotlin.math.roundToInt

internal class LibraryBrowseList(
    context: Context,
    private val grid: Boolean,
    private val artwork: LocalArtwork,
    fastScroll: Boolean,
    onOpen: (Album) -> Unit
) : GridView(context) {
    private val edgeFade = BottomScrollFade(this)
    private fun dp(value: Int) = (resources.displayMetrics.density * value).roundToInt()
    private val cassette = CassetteFrame(context)
    private val gap = resources.getDimensionPixelSize(R.dimen.footer_pill_gap)
    private val landscapeList = !grid &&
        resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    private val tabletList = !grid && resources.configuration.smallestScreenWidthDp >= 600
    private val maxFrameWidth = dp(if (
        resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE &&
        resources.configuration.screenHeightDp < 480
    ) 144 else 210)
    private var albums = emptyList<Album>()
    private var anchor = -1
    private var scrolling = false
    private var previousTopRow: Int? = null
    private var previousTopOffset = 0
    var onHeaderScroll: ((delta: Int, atTop: Boolean) -> Unit)? = null
    val focusedKey: String?
        get() {
            val index = if (childCount == 0 || anchor in firstVisiblePosition..lastVisiblePosition)
                anchor else firstVisiblePosition
            return albums.getOrNull(index)?.key
        }

    private val cells = object : BaseAdapter() {
        override fun getCount() = albums.size
        override fun getItem(position: Int) = albums[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val cell = convertView as? Cell ?: Cell()
            cell.bind(getItem(position))
            return cell
        }
    }

    init {
        isFastScrollEnabled = fastScroll
        isFastScrollAlwaysVisible = fastScroll
        val margin = if (landscapeList) gap else resources.getDimensionPixelSize(R.dimen.footer_portrait_margin)
        setPadding(margin, gap, margin, gap)
        clipToPadding = false
        horizontalSpacing = gap
        verticalSpacing = gap
        columnWidth = dp(if (landscapeList || tabletList) 288 else 176)
        numColumns = when {
            tabletList -> AUTO_FIT
            landscapeList -> 2
            !grid -> 1
            resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT &&
                resources.configuration.smallestScreenWidthDp < 600 -> 2
            else -> AUTO_FIT
        }
        stretchMode = STRETCH_COLUMN_WIDTH
        adapter = cells
        setOnItemClickListener { _, _, position, _ ->
            anchor = position
            onOpen(albums[position])
        }
        setRecyclerListener { (it as Cell).recycle() }
        setOnScrollListener(object : OnScrollListener {
            override fun onScrollStateChanged(view: AbsListView, scrollState: Int) {
                scrolling = scrollState != OnScrollListener.SCROLL_STATE_IDLE
                for (index in 0 until childCount) {
                    (getChildAt(index) as? Cell)?.suspendMarquee(scrolling)
                }
            }

            override fun onScroll(view: AbsListView, first: Int, visible: Int, total: Int) {
                val firstChild = getChildAt(0) ?: run {
                    previousTopRow = null
                    return
                }
                val row = first / numColumns.coerceAtLeast(1)
                val topOffset = firstChild.top - paddingTop
                val atTop = first == 0 && topOffset >= 0
                val previousRow = previousTopRow
                if (atTop) {
                    onHeaderScroll?.invoke(0, true)
                } else if (scrolling && previousRow != null) {
                    val delta = if (row == previousRow) {
                        previousTopOffset - topOffset
                    } else {
                        (row - previousRow) * (firstChild.height + verticalSpacing)
                    }
                    if (delta != 0) onHeaderScroll?.invoke(delta, false)
                }
                previousTopRow = row
                previousTopOffset = topOffset
            }
        })
    }

    fun setFastScrolling(enabled: Boolean) {
        if (isFastScrollEnabled == enabled) return
        isFastScrollEnabled = enabled
        isFastScrollAlwaysVisible = enabled
    }

    fun setHeaderClearance(height: Int) {
        val top = gap + height
        if (paddingTop != top) setPadding(paddingLeft, top, paddingRight, paddingBottom)
    }

    fun setFooterClearance(height: Int) {
        edgeFade.setClearance(height)
        val bottom = gap + height
        if (paddingBottom != bottom) {
            setPadding(paddingLeft, paddingTop, paddingRight, bottom)
        }
    }

    override fun dispatchDraw(canvas: Canvas) {
        edgeFade.draw(canvas) { super.dispatchDraw(canvas) }
    }

    fun submit(items: List<Album>, focusKey: String?) {
        val next = items.indexOfFirst { it.key == focusKey }.coerceAtLeast(0)
        if (items === albums && anchor == next) return
        val changed = items !== albums
        albums = items
        anchor = next
        if (changed) previousTopRow = null
        if (changed) cells.notifyDataSetChanged()
        if (items.isNotEmpty()) {
            // Position the row even in touch mode, where selection alone may only restore focus.
            if (landscapeList || tabletList) setSelectionFromTop(anchor, 0) else setSelection(anchor)
        }
    }

    private inner class Cell : LinearLayout(this@LibraryBrowseList.context) {
        private var liked = false
        private var boundAlbum: Album? = null
        val image = ArtworkImage(context).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
        private val title = label(15f, R.color.takto_portrait_primary)
        private val subtitle = label(13f, R.color.takto_portrait_secondary)

        init {
            orientation = if (grid) VERTICAL else HORIZONTAL
            gravity = Gravity.CENTER
            val cover = object : FrameLayout(context) {
                override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                    val w = MeasureSpec.getSize(widthMeasureSpec)
                    val scale = w.coerceAtMost(maxFrameWidth) / 1038f
                    val size = (940 * scale).roundToInt()
                    val inset = if (liked) size / 5 else 0
                    image.setPadding(inset, inset, inset, inset)
                    image.layoutParams.width = size
                    image.layoutParams.height = size
                    (image.layoutParams as FrameLayout.LayoutParams).topMargin = (47 * scale).roundToInt()
                    super.onMeasure(widthMeasureSpec,
                        MeasureSpec.makeMeasureSpec((1210 * scale).roundToInt(), MeasureSpec.EXACTLY))
                }

                override fun dispatchDraw(canvas: Canvas) {
                    canvas.withSave {
                        val frameWidth = width.coerceAtMost(maxFrameWidth)
                        translate((width - frameWidth) / 2f, 0f)
                        scale(frameWidth / 1038f, frameWidth / 1038f)
                        translate(19f, 17f)
                        cassette.draw(this)
                    }
                    super.dispatchDraw(canvas)
                }
            }
            cover.addView(image, FrameLayout.LayoutParams(0, 0, Gravity.CENTER_HORIZONTAL))
            val coverWidth = when {
                grid -> LayoutParams.MATCH_PARENT
                landscapeList && resources.configuration.screenHeightDp < 480 -> dp(48)
                else -> dp(54)
            }
            addView(cover, LayoutParams(coverWidth, -2))
            addView(LinearLayout(context).apply {
                orientation = VERTICAL
                addView(title)
                addView(subtitle)
            }, LayoutParams(if (grid) -1 else 0, -2, if (grid) 0f else 1f).apply {
                if (grid) topMargin = dp(4) else marginStart = dp(12)
            })
        }

        private fun label(size: Float, color: Int) = MetadataTextView(context).apply {
            textSize = size
            setTextColor(context.getColor(color))
            gravity = if (grid) Gravity.CENTER else Gravity.START
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }

        fun suspendMarquee(suspended: Boolean) {
            title.suspendScroll(suspended)
            subtitle.suspendScroll(suspended)
        }

        fun bind(album: Album) {
            suspendMarquee(scrolling)
            if (boundAlbum == album) return
            boundAlbum = album
            title.text = album.title ?: context.getString(R.string.unknown_album)
            subtitle.text = when {
                album.creation -> ""
                album.isPlaylist -> resources.getQuantityString(
                    R.plurals.library_track_song_count, album.tracks.size, album.tracks.size)
                else -> album.artist ?: context.getString(
                    if (album.compilation) R.string.various_artists else R.string.unknown_artist)
            }
            image.clear()
            liked = album.liked
            when {
                album.creation -> image.setImageResource(R.drawable.ic_create_mixtape)
                album.liked -> image.setImageResource(R.drawable.song_action_liked)
                else -> {
                    val scope = this@LibraryBrowseList.findViewTreeLifecycleOwner()?.lifecycleScope ?: return
                    image.bind(scope, R.drawable.takto_portrait_fallback_icon) load@{ size ->
                        album.playlist?.let { return@load it.lookup(artwork, size) }
                        for (track in album.tracks) {
                            val result = artwork.lookup(track.uri, size)
                            if (result.bitmap != null) return@load result
                        }
                        LocalArtwork.Result.Missing
                    }
                }
            }
        }

        fun recycle() {
            boundAlbum = null
            suspendMarquee(true)
            image.clear()
        }
    }
}
