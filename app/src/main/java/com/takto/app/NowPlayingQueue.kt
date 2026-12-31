package com.takto.app

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Rect
import android.os.SystemClock
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.media3.common.Player
import com.takto.app.library.ArtworkPaletteCache
import com.takto.app.library.ArtworkImage
import com.takto.app.library.TrackPlayingIndicator
import com.takto.app.playback.LocalArtwork
import com.takto.app.playback.PlaybackConnection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

internal class NowPlayingQueue(
    private val context: Context,
    private val playback: PlaybackConnection,
    private val artwork: LocalArtwork,
    private val palettes: ArtworkPaletteCache,
    private val scope: CoroutineScope,
    private val sourceName: (String?, String?) -> String,
    private val timerAction: () -> Unit,
) {
    private val sheet = NowPlayingSheet(context)
    private var snapshot = playback.queueSnapshot()
    private var editing = false
    private val queueTitle = sheet.label(context.getText(R.string.now_queue), 22f).apply {
        setTypeface(typeface, android.graphics.Typeface.BOLD)
    }
    private val source = sheet.label(size = 13f, color = sheet.secondary).apply {
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }
    private val current = Row(true)
    private val empty = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        addView(ImageView(context).apply {
            alpha = .65f
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            setImageResource(R.drawable.takto_portrait_queue)
        }, LinearLayout.LayoutParams(dp(24), dp(25)))
        addView(sheet.label(context.getText(R.string.now_queue_empty), 16f))
        addView(sheet.label(context.getText(R.string.now_queue_empty_hint), 13f, sheet.secondary).apply {
            gravity = Gravity.CENTER
        })
    }
    private val edit = sheet.pill(R.string.now_edit) {
        editing = !editing
        updateEdit()
        adapter.notifyDataSetChanged()
    }
    private val list = NowPlayingList(context, dp(14)).apply {
        divider = null
        setPadding(0, 0, 0, dp(10))
        clipToPadding = false
    }
    private val adapter: BaseAdapter = object : BaseAdapter() {
        override fun getCount() = snapshot.upcoming.size
        override fun getItem(position: Int) = snapshot.upcoming[position]
        override fun getItemId(position: Int) = getItem(position).index.toLong()
        override fun getView(position: Int, recycled: View?, parent: ViewGroup): View {
            val bound = snapshot
            return ((recycled as? Row) ?: Row(false)).apply { bind(bound.upcoming[position], bound) }
        }
    }
    private val shuffle = Footer(R.string.now_shuffle, R.drawable.takto_portrait_shuffle) { playback.toggleShuffle() }
    private val repeat = Footer(R.string.now_repeat, R.drawable.takto_portrait_repeat) { playback.cycleRepeat() }
    private val timer = Footer(R.string.now_timer, R.drawable.now_timer, timerAction)

    fun show(): android.app.Dialog {
        val body = sheet.body
        val header = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(queueTitle)
                addView(source)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(edit)
        }
        body.addView(header)
        sheet.addDragTarget(header)
        body.addView(current)
        list.adapter = adapter
        sheet.setScrollTarget(list)
        body.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        body.addView(empty, LinearLayout.LayoutParams(-1, 0, 1f))
        body.addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            for (item in listOf(shuffle, repeat, timer)) addView(item.view,
                LinearLayout.LayoutParams(0, dp(56), 1f).apply { marginStart = dp(3); marginEnd = dp(3) })
        })
        val panel = sheet.show()
        renderQueue()
        val queueJob = scope.launch { playback.queueRevision.collect { renderQueue() } }
        val controlsJob = scope.launch {
            playback.state.collect { state ->
                current.renderPlay(state.willPlay, state.isConnected)
                shuffle.render(state.shuffleEnabled, enabled = state.canShuffle)
                repeat.render(state.repeatMode != Player.REPEAT_MODE_OFF, enabled = state.canRepeat,
                    icon = if (state.repeatMode == Player.REPEAT_MODE_ONE) R.drawable.takto_portrait_repeat_one else R.drawable.takto_portrait_repeat,
                    description = when (state.repeatMode) {
                        Player.REPEAT_MODE_ONE -> R.string.repeat_one
                        Player.REPEAT_MODE_ALL -> R.string.repeat_all
                        else -> R.string.repeat_off
                    })
            }
        }
        val surfaceJob = scope.launch {
            playback.state.map { it.mediaId }.distinctUntilChanged().collectLatest { id ->
                sheet.updateArtworkSurface(id, artwork, palettes)
            }
        }
        val timerJob = scope.launch {
            playback.sleepDeadline.collectLatest { deadline ->
                if (deadline <= 0L) {
                    timer.render(false)
                    return@collectLatest
                }
                while (true) {
                    val seconds = ((deadline - SystemClock.elapsedRealtime() + 999) / 1000).coerceAtLeast(0)
                    timer.render(seconds > 0, caption = time(seconds * 1000))
                    if (seconds == 0L) break
                    delay(1000)
                }
            }
        }
        panel.setOnDismissListener { queueJob.cancel(); controlsJob.cancel(); surfaceJob.cancel(); timerJob.cancel() }
        return panel
    }

    private fun renderQueue() {
        val next = playback.queueSnapshot()
        val currentEntry = next.current
        sheet.postedLabel(source, sourceName(next.source, currentEntry?.item?.mediaMetadata?.albumTitle?.toString()))
        current.isVisible = currentEntry != null
        currentEntry?.let { if (it != snapshot.current || current.tag == null) current.bind(it, next) }
        val isEmpty = next.upcoming.isEmpty()
        empty.isVisible = isEmpty
        list.isVisible = !isEmpty
        sheet.setCompact(isEmpty)
        if (isEmpty) editing = false
        val changed = next != snapshot
        snapshot = next
        updateEdit()
        if (changed) adapter.notifyDataSetChanged()
    }

    private fun updateEdit() {
        edit.isEnabled = snapshot.upcoming.isNotEmpty()
        edit.alpha = if (edit.isEnabled) 1f else .45f
        edit.setText(if (editing) R.string.now_done else R.string.now_edit)
    }

    private inner class Footer(private val title: Int, private val defaultIcon: Int, action: () -> Unit) {
        private val icon = ImageView(context).apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
        private val label = sheet.label(size = 11f).apply { gravity = Gravity.CENTER }
        val view = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = sheet.pressed(0xff252525.toInt(), 18)
            addView(icon, LinearLayout.LayoutParams(dp(21), dp(21)))
            addView(label)
            setOnClickListener { action() }
        }
        fun render(active: Boolean, enabled: Boolean = true, icon: Int = defaultIcon,
                   caption: String? = null, description: Int = title) {
            val color = if (active) sheet.champagne else sheet.ivory
            if (this.icon.tag != icon) {
                this.icon.tag = icon
                this.icon.setImageResource(icon)
            }
            this.icon.imageTintList = ColorStateList.valueOf(color)
            label.setTextColor(color)
            sheet.postedLabel(label, caption ?: context.getText(title))
            view.contentDescription = caption?.let { context.getString(R.string.now_timer) + " · " + it }
                ?: context.getText(description)
            view.alpha = if (enabled) 1f else .5f
            view.isEnabled = enabled
        }
    }

    private inner class Row(private val playing: Boolean) : FrameLayout(context) {
        private var boundUri: android.net.Uri? = null
        private val cover = ArtworkImage(context).apply {
            background = sheet.rounded(sheet.carbon, 8)
            clipToOutline = true
            scaleType = ImageView.ScaleType.CENTER_CROP
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        private val name = sheet.label(size = 15f, color = if (playing) sheet.champagne else sheet.ivory)
        private val artist = sheet.label(size = 12f, color = sheet.secondary)
        private val play = sheet.icon(R.drawable.immersive_play, R.string.play, playback::togglePlayback)
        private val bars = TrackPlayingIndicator(context)
        // The bars replace the play arrow; tapping them still plays or pauses.
        private val playSlot = FrameLayout(context).apply {
            if (!playing) return@apply
            addView(play, LayoutParams(-1, -1))
            addView(bars, LayoutParams(dp(18), dp(18), Gravity.CENTER))
        }
        private val handle = sheet.icon(R.drawable.now_queue_handle, R.string.now_reorder) {}
        private val remove = sheet.icon(R.drawable.now_remove_entry, R.string.now_remove) {}
        private val swipeBounds = Rect()
        private val swipeContent = if (playing) null else LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            val foreground = 0xfff5d9d9.toInt()
            addView(ImageView(context).apply {
                setImageResource(R.drawable.now_remove_trash)
                imageTintList = ColorStateList.valueOf(foreground)
            }, LinearLayout.LayoutParams(dp(20), dp(20)))
            addView(sheet.label(context.getText(R.string.now_remove), 12f, foreground).apply {
                gravity = Gravity.CENTER
                maxLines = 1
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(3) })
        }
        private val swipeSurface = swipeContent?.let { content ->
            FrameLayout(context).apply {
                background = sheet.rounded(0xff782f35.toInt(), 12)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                visibility = View.INVISIBLE
                addView(content, LayoutParams(dp(96), -1, Gravity.LEFT))
            }
        }
        private val foregroundRow = LinearLayout(context).apply {
            minimumHeight = dp(62)
            gravity = Gravity.CENTER_VERTICAL
            if (!playing) addView(remove, LinearLayout.LayoutParams(dp(40), dp(48)))
            addView(cover, LinearLayout.LayoutParams(dp(44), dp(44)))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(10), 0, dp(4), 0)
                for (label in listOf(name, artist)) {
                    label.maxLines = 1
                    label.ellipsize = TextUtils.TruncateAt.END
                    addView(label, LinearLayout.LayoutParams(-1, -2))
                }
            }, LinearLayout.LayoutParams(0, -2, 1f))
            if (playing) addView(playSlot, LinearLayout.LayoutParams(dp(48), dp(48)))
            else addView(handle, LinearLayout.LayoutParams(dp(48), dp(48)))
        }
        init {
            swipeSurface?.let { addView(it, LayoutParams(-1, -1)) }
            addView(foregroundRow)
        }

        fun renderPlay(active: Boolean, enabled: Boolean) {
            play.setImageDrawable(null)
            play.isEnabled = enabled
            bars.moving = active
            play.contentDescription = context.getText(if (active) R.string.pause else R.string.play)
        }

        fun bind(entry: PlaybackConnection.QueueEntry, bound: PlaybackConnection.QueueSnapshot) {
            tag = entry.uid
            background = null
            val info = entry.item.mediaMetadata
            name.text = info.title ?: context.getText(R.string.unknown_track)
            artist.text = info.artist ?: context.getText(R.string.unknown_artist)
            val uri = entry.item.requestMetadata.mediaUri
            if (boundUri != uri) {
                boundUri = uri
                cover.clear()
                if (uri != null) cover.bind(scope, R.drawable.takto_portrait_fallback_icon) { artwork.lookup(uri, it) }
            }
            remove.isVisible = editing && !playing
            if (playing) return
            val delete = { playback.removeUpcoming(bound, entry) }
            remove.setOnClickListener { delete() }
            setSwipe(foregroundRow, ::renderSwipe, delete)
            setDrag(handle, this, entry, bound)
        }

        private fun renderSwipe(distance: Float) {
            val surface = swipeSurface ?: return
            val revealed = distance.roundToInt().coerceIn(0, width)
            surface.visibility = if (revealed == 0) View.INVISIBLE else View.VISIBLE
            swipeBounds.set(0, 0, revealed, height)
            surface.clipBounds = swipeBounds
            swipeContent?.translationX = (revealed - dp(96)) / 2f
        }
    }

    private fun setDrag(handle: View, row: View, entry: PlaybackConnection.QueueEntry,
                        bound: PlaybackConnection.QueueSnapshot) {
        var start = 0f
        val where = IntArray(2)
        val origin = bound.upcoming.indexOf(entry)
        fun targetPosition(screenY: Float): Int {
            list.getLocationOnScreen(where)
            val y = (screenY - where[1]).toInt()
            for (index in 0 until list.childCount) {
                val child = list.getChildAt(index)
                if (y in child.top until child.bottom) return list.firstVisiblePosition + index
            }
            return if (y < 0) list.firstVisiblePosition else list.lastVisiblePosition
        }
        handle.setOnClickListener {
            val choices = android.widget.PopupMenu(context, handle)
            if (origin > 0) choices.menu.add(0, origin - 1, 0, R.string.now_queue_move_up)
            if (origin < bound.upcoming.lastIndex) choices.menu.add(0, origin + 1, 0, R.string.now_queue_move_down)
            choices.setOnMenuItemClickListener { item ->
                bound.upcoming.getOrNull(item.itemId)?.let { playback.moveUpcoming(bound, entry, it) }
                true
            }
            if (choices.menu.size() > 0) choices.show()
        }
        handle.setOnTouchListener { button, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    start = event.rawY
                    list.lockRowGesture()
                    handle.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    // Opaque only while lifted, so rows passing underneath don't show through.
                    row.background = sheet.rounded(sheet.surfaceColor, 8)
                    row.translationZ = dp(5).toFloat()
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    row.translationY = event.rawY - start
                    val target = targetPosition(event.rawY)
                    val y = event.rawY - where[1]
                    for (index in 0 until list.childCount) {
                        val child = list.getChildAt(index)
                        val position = list.firstVisiblePosition + index
                        if (child !== row) child.translationY = when {
                            target > origin && position in (origin + 1)..target -> -row.height.toFloat()
                            target < origin && position in target until origin -> row.height.toFloat()
                            else -> 0f
                        }
                    }
                    if (y < dp(25) && list.canScrollVertically(-1)) list.smoothScrollBy(-dp(27), 100)
                    if (y > list.height - dp(25) && list.canScrollVertically(1)) list.smoothScrollBy(dp(27), 100)
                    true
                }
                MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_UP -> {
                    for (index in 0 until list.childCount) {
                        val child = list.getChildAt(index)
                        if (child !== row) child.translationY = 0f
                    }
                    row.animate().translationY(0f).translationZ(0f).setDuration(130)
                        .withEndAction { row.background = null }.start()
                    if (event.actionMasked == MotionEvent.ACTION_UP) {
                        if (abs(event.rawY - start) < ViewConfiguration.get(context).scaledTouchSlop) {
                            button.performClick()
                            return@setOnTouchListener true
                        }
                        val position = targetPosition(event.rawY)
                        bound.upcoming.getOrNull(position)?.takeIf { it != entry }?.let {
                            button.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            playback.moveUpcoming(bound, entry, it)
                        }
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun setSwipe(row: View, reveal: (Float) -> Unit, remove: () -> Unit) {
        var startX = 0f
        var startY = 0f
        var startTranslation = 0f
        var swiping = false
        var removing = false
        val slop = ViewConfiguration.get(context).scaledTouchSlop
        row.animate().setUpdateListener(null).cancel()
        row.translationX = 0f
        reveal(0f)
        row.setOnTouchListener { view, event ->
            if (removing) return@setOnTouchListener true
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    view.animate().cancel()
                    startX = event.rawX
                    startY = event.rawY
                    startTranslation = view.translationX
                    swiping = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val x = event.rawX - startX
                    if (!swiping && x > slop && x > abs(event.rawY - startY)) {
                        swiping = true
                        list.lockRowGesture()
                    }
                    if (swiping) {
                        view.translationX = (startTranslation + x).coerceIn(0f, view.width.toFloat())
                        reveal(view.translationX)
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (event.actionMasked == MotionEvent.ACTION_UP && swiping &&
                        view.translationX >= maxOf(dp(72).toFloat(), view.width * .35f)) {
                        removing = true
                        view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                        view.animate().translationX(view.width.toFloat()).setDuration(130)
                            .setInterpolator(DecelerateInterpolator())
                            .setUpdateListener { reveal(view.translationX) }
                            .withEndAction {
                                removing = false
                                remove()
                                view.translationX = 0f
                                reveal(0f)
                            }.start()
                    } else {
                        view.animate().translationX(0f).setDuration(140)
                            .setInterpolator(DecelerateInterpolator())
                            .setUpdateListener { reveal(view.translationX) }
                            .withEndAction { reveal(0f) }
                            .start()
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun dp(value: Int) = sheet.dp(value)
}

internal fun time(milliseconds: Long): String {
    val seconds = milliseconds.coerceAtLeast(0) / 1000
    return "%d:%02d".format(seconds / 60, seconds % 60)
}
