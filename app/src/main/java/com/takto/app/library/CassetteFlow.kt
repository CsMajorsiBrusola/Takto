package com.takto.app.library

import android.content.Context
import android.content.res.Configuration
import android.graphics.*
import android.os.SystemClock
import android.util.AttributeSet
import android.view.*
import androidx.core.content.ContextCompat
import androidx.core.graphics.withSave
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.takto.app.R
import com.takto.app.playback.LocalArtwork
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.*

internal class CassetteFlow(context: Context, attrs: AttributeSet?) : View(context, attrs) {
    private val carbon = ContextCompat.getColor(context, R.color.takto_portrait_surface)
    private val graphite = ContextCompat.getColor(context, R.color.player_graphite)
    private val ivory = ContextCompat.getColor(context, R.color.takto_portrait_primary)
    private val gold = ContextCompat.getColor(context, R.color.player_champagne)
    private val caseFrame = CassetteFrame(context)
    private val creationMark = checkNotNull(ContextCompat.getDrawable(context, R.drawable.ic_create_mixtape)).apply {
        setBounds(30, 30, 970, 970)
    }
    private val likedMark = checkNotNull(ContextCompat.getDrawable(context, R.drawable.song_action_liked)).apply {
        setBounds(230, 230, 770, 770)
    }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val reflectionBitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val reflectionMaskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
        shader = LinearGradient(
            0f, 0f, 0f, 820f,
            intArrayOf(
                Color.argb(175, 255, 255, 255),
                Color.argb(72, 255, 255, 255),
                Color.TRANSPARENT,
            ),
            floatArrayOf(0f, 0.52f, 1f),
            Shader.TileMode.CLAMP,
        )
    }
    private val landscapeReflectionMaskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
        shader = LinearGradient(
            0f, 0f, 0f, 240f,
            intArrayOf(
                Color.argb(180, 255, 255, 255),
                Color.argb(55, 255, 255, 255),
                Color.TRANSPARENT,
            ),
            floatArrayOf(0f, 0.45f, 1f),
            Shader.TileMode.CLAMP,
        )
    }
    private val reflectionLayerRect = RectF(0f, 0f, 1000f, 860f)
    private val landscapeReflectionLayerRect = RectF(0f, 0f, 1000f, 260f)
    private val rect = RectF()
    private val motion = CoverFlowMotion()
    private val animation = Runnable {
        motion.tick(SystemClock.uptimeMillis())
        update()
    }
    private val projection = CoverFlowProjection()
    private var portraitWidth: Float? = null
    val landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    private val transform = Matrix()
    private val density = resources.displayMetrics.density
    private val bounds = Array(7) { RectF() }
    private val order = IntArray(7)
    private val window = ArtworkWindow()

    private class Slot {
        var index = -1
        var nextTrack = 0
        var failed = false
        var artworkKey: String? = null
        val reveal = ArtworkReveal()
        val result get() = reveal.result
        var job: Job? = null

        fun bind(value: Int) {
            index = value
            nextTrack = 0
            failed = false
            artworkKey = null
            job?.cancel()
            job = null
            reveal.reset()
        }
    }

    private val slots = Array(window.order.size) { Slot() }
    private var scheduling = false
    private val unknownAlbum = context.getString(R.string.unknown_album)
    private val unknownArtist = context.getString(R.string.unknown_artist)
    private val variousArtists = context.getString(R.string.various_artists)
    private var drawn = 0
    private var touching = false
    private var tapped = -1
    private var albums = emptyList<Album>()
    private var artwork: LocalArtwork? = null
    private var active = false
    private var focused = -1
    private var trackNavigation = false
    private var trackProgress = 0f
    private var overlayDrawing = false
    private var browseAccessibility = IMPORTANT_FOR_ACCESSIBILITY_AUTO
    var onScrolling: (Boolean) -> Unit = {}
    private var scrolling = false
    val isScrolling get() = scrolling
    private fun reportScrolling() {
        val moving = touching || motion.moving
        if (scrolling == moving) return
        scrolling = moving
        onScrolling(moving)
    }

    var onFocus: (Album) -> Unit = {}
    var onArtworkFocusChanged: (String?) -> Unit = {}
    var onFocusedArtwork: (String?, Bitmap?) -> Unit = { _, _ -> }
    var onNearbyArtwork: (List<FocusedLibraryArtwork>) -> Unit = {}
    private var artworkFocusKey: String? = null
    private var publishedArtworkKey: String? = null
    private var hasPublishedArtwork = false
    var onOpen: (Album) -> Unit = {}
    var onCaseChanged: () -> Unit = {}
    val selected get() = albums.getOrNull(focused)
    val selectedIndex get() = focused
    private var filterChangedAt = 0L
    private var retainedVisibleKeys = emptySet<String>()

    fun focusedCaseBounds(): RectF? {
        if (selected == null || projection.size <= 0f) return null
        val halfWidth = projection.size / 2f
        val halfHeight = projection.size * .588f
        val centerX = width / 2f
        val centerY = projection.centerY
        return RectF(centerX - halfWidth, centerY - halfHeight, centerX + halfWidth, centerY + halfHeight)
    }

    fun drawFocusedCase(canvas: Canvas) {
        if (selected == null) return
        canvas.withSave {
            translate(-500f, -588f)
            drawCase(this, focused)
        }
    }

    fun setTrackTransition(progress: Float, overlayDrawing: Boolean = true) {
        val bounded = progress.coerceIn(0f, 1f)
        if (trackProgress == bounded && this.overlayDrawing == overlayDrawing) return
        trackProgress = bounded
        this.overlayDrawing = overlayDrawing
        invalidate()
    }

    fun setTrackNavigation(open: Boolean) {
        if (trackNavigation == open) return
        trackNavigation = open
        if (open) {
            browseAccessibility = importantForAccessibility
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            removeCallbacks(animation)
            motion.reset(max(0, focused))
            touching = false
            tapped = -1
            reportScrolling()
            publishFocusedArtwork()
            invalidate()
        } else {
            importantForAccessibility = browseAccessibility
        }
    }

    fun submit(
        items: List<Album>,
        key: String?,
        loader: LocalArtwork,
        fallback: Int = 0,
        animateChanges: Boolean = false,
    ) {
        if (items === albums && selected?.key == key) return
        val retainedArtwork = if (artwork === loader) slots.mapNotNull { slot ->
            val album = albums.getOrNull(slot.index) ?: return@mapNotNull null
            if (slot.result == null) return@mapNotNull null
            album.key to (album to slot)
        }.toMap() else emptyMap()
        val index = items.indexOfFirst { it.key == key }.takeIf { it >= 0 }
            ?: fallback.coerceIn(0, items.lastIndex.coerceAtLeast(0))
        retainedVisibleKeys = if (animateChanges && focused >= 0 && active && !trackNavigation) {
            (focused - 3..focused + 3).mapNotNull { albums.getOrNull(it)?.key }.toSet()
        } else emptySet()
        filterChangedAt = if (retainedVisibleKeys.isEmpty()) 0L else SystemClock.uptimeMillis()
        ArtworkPulse.stop(this)
        for (slot in slots) slot.job?.cancel()
        removeCallbacks(animation)
        touching = false
        tapped = -1
        albums = items
        artwork = loader
        focused = -1
        drawn = 0
        contentDescription = null
        motion.reset(index)
        window.reset(motion.position)
        val nextSlots = Array(slots.size) { Slot() }
        for (i in (index - 5)..(index + 5)) {
            val album = items.getOrNull(i) ?: continue
            val previous = retainedArtwork[album.key]?.takeIf { it.first == album }?.second ?: continue
            previous.index = i
            nextSlots[i % slots.size] = previous
        }
        nextSlots.copyInto(slots)
        update()
        onCaseChanged()
    }

    fun setActive(value: Boolean) {
        if (active == value) return
        active = value
        if (active) {
            publishFocusedArtwork()
            loadNearby()
            invalidate()
        } else stop()
    }

    private fun stop() {
        removeCallbacks(animation)
        motion.reset(max(0, focused))
        touching = false
        reportScrolling()
        drawn = 0
        clearArtwork()
    }

    private fun clearArtwork() {
        ArtworkPulse.stop(this)
        for (slot in slots) slot.bind(-1)
        window.reset(motion.position)
        onNearbyArtwork(emptyList())
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        loadNearby()
    }

    override fun onDetachedFromWindow() {
        stop()
        super.onDetachedFromWindow()
    }

    fun measurePortraitContent() {
        val availableHeight = measuredHeight
        val width = measuredWidth
        val caseWidth = portraitCaseWidth(width, availableHeight, density)
        portraitWidth = caseWidth
        val caseHeight = ceil(caseWidth * 1.48f).toInt().coerceAtMost(availableHeight)
        measure(
            MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(caseHeight, MeasureSpec.EXACTLY),
        )
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        if (!landscape && portraitWidth != null && portraitWidth != projection.size) resizeProjection(width, height)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = resizeProjection(w, h)

    private fun resizeProjection(w: Int, h: Int) {
        val oldBucket = artwork?.bucket(pixels)
        projection.resize(w, h, density, landscape, portraitWidth)
        if (oldBucket != artwork?.bucket(pixels)) clearArtwork()
        loadNearby()
        onCaseChanged()
    }

    private fun update() {
        reportScrolling()
        val index = motion.position.roundToInt()
        if (index != focused && index in albums.indices) {
            focused = index
            val album = albums[index]
            contentDescription = album.title ?: unknownAlbum
            onFocus(album)
            onCaseChanged()
        }
        publishFocusedArtwork()
        loadNearby()
        if (motion.moving) postOnAnimation(animation)
        invalidate()
    }

    private val pixels get() = projection.size.roundToInt().coerceAtMost(768)

    private fun loadNearby() {
        val loader = artwork ?: return
        if (!active || focused !in albums.indices || !isAttachedToWindow || pixels < 1) return
        if (!window.update(motion.position, focused, SystemClock.uptimeMillis())) return
        for (slot in slots) {
            if (slot.index >= 0 && slot.index !in window.order) slot.bind(-1)
        }
        for (i in window.order) {
            if (i !in albums.indices) continue
            val slot = slots[i % slots.size]
            if (slot.index != i) slot.bind(i)
            val album = albums[i]
            if (slot.result == null && slot.job == null && !album.creation && !album.liked) {
                val uri = when (album.playlist?.record?.artworkKind) {
                    "custom" -> album.playlist.file?.let(android.net.Uri::fromFile)
                    "album" -> album.playlist.record.artworkRef?.let(android.net.Uri::parse)
                    null -> album.tracks.getOrNull(slot.nextTrack)?.uri
                    else -> null
                }
                val hit = uri?.let { loader.cached(it, pixels) }
                if (hit is LocalArtwork.Result.Loaded) {
                    slot.artworkKey = album.playlist?.file?.let { "playlist:${it.name}" } ?: uri.toString()
                    slot.reveal.finish(hit, cached = true)
                    if (i == focused) {
                        publishFocusedArtwork()
                        onCaseChanged()
                    }
                }
            }
        }
        publishNearbyArtwork()
        val center = slots[focused % slots.size]
        if (!albums[focused].creation && !albums[focused].liked && center.result == null &&
            center.job == null && slots.count { it.job != null } == 2) {
            val distant = slots.filter { it.job != null }.maxBy { abs(it.index - focused) }
            distant.job?.cancel()
            distant.job = null
        }
        schedule(loader)
    }

    private fun schedule(loader: LocalArtwork) {
        if (scheduling || !active) return
        val scope = findViewTreeLifecycleOwner()?.lifecycleScope ?: return
        scheduling = true
        try {
            while (slots.count { it.job != null } < 2) {
                val slot = nextPending() ?: break
                val i = slot.index
                val album = albums[i]
                val task = scope.launch(start = CoroutineStart.LAZY) {
                    while (true) {
                        val track = album.tracks.getOrNull(slot.nextTrack)
                        val result = when {
                            album.playlist != null -> album.playlist.lookup(loader, pixels)
                            track != null -> loader.lookup(track.uri, pixels)
                            else -> LocalArtwork.Result.Missing
                        }
                        if (slot.index != i || albums.getOrNull(i) !== album) return@launch
                        slot.nextTrack++
                        if (result === LocalArtwork.Result.Failed) slot.failed = true
                        if (result !is LocalArtwork.Result.Loaded && album.playlist == null &&
                            slot.nextTrack < album.tracks.size) continue
                        slot.reveal.finish(if (result.bitmap == null && slot.failed) LocalArtwork.Result.Failed else result)
                        if (result.bitmap != null) {
                            val playlist = album.playlist
                            slot.artworkKey = if (playlist == null) track?.uri?.toString() else when (playlist.record.artworkKind) {
                                "custom" -> playlist.file?.name?.let { "playlist:$it" }
                                "album" -> playlist.record.artworkRef
                                else -> null
                            }
                        }
                        break
                    }
                    slot.job = null
                    if (i == focused) {
                        publishFocusedArtwork()
                        onCaseChanged()
                    }
                    if (slot.result?.bitmap != null) publishNearbyArtwork()
                    if (abs(i - focused) <= 3) postInvalidateOnAnimation()
                    schedule(loader)
                }
                slot.job = task
                task.start()
            }
        } finally {
            scheduling = false
        }
    }

    private fun publishFocusedArtwork() {
        if (!active || artwork == null) return
        val album = selected
        if (artworkFocusKey != album?.key) {
            artworkFocusKey = album?.key
            hasPublishedArtwork = false
            onArtworkFocusChanged(artworkFocusKey)
        }
        val slot = if (album == null) null else slots[focused % slots.size].takeIf { it.index == focused }
        if (album != null && !album.creation && !album.liked && slot?.result == null) return
        val key = slot?.artworkKey
        if (hasPublishedArtwork && key == publishedArtworkKey) return
        hasPublishedArtwork = true
        publishedArtworkKey = key
        onFocusedArtwork(key, slot?.result?.bitmap)
    }

    private fun publishNearbyArtwork() {
        val nearby = buildList {
            for (index in window.order) {
                if (index !in albums.indices || index == focused || abs(index - focused) > 3) continue
                val slot = slots[index % slots.size]
                if (slot.index != index) continue
                val key = slot.artworkKey ?: continue
                val bitmap = slot.result?.bitmap ?: continue
                add(FocusedLibraryArtwork(key, bitmap))
            }
        }
        onNearbyArtwork(nearby)
    }

    private fun nextPending(): Slot? {
        for (i in window.order) {
            if (i !in albums.indices || albums[i].creation || albums[i].liked) continue
            val slot = slots[i % slots.size]
            if (slot.index == i && slot.job == null && slot.result == null) return slot
        }
        return null
    }

    override fun onDraw(canvas: Canvas) {
        drawn = 0
        if (projection.size <= 0 || focused !in albums.indices) return
        if (overlayDrawing && active) onCaseChanged()
        val centerY = projection.centerY
        val position = motion.position
        val fade = if (touching || motion.moving || filterChangedAt == 0L) 1f else
            ((SystemClock.uptimeMillis() - filterChangedAt) / 110f).coerceIn(0f, 1f)
        if (fade < 1f) postInvalidateOnAnimation()
        var left = max(0, focused - 3)
        var right = min(albums.lastIndex, focused + 3)
        while (left <= right) {
            val index = if (position - left >= right - position) left++ else right--
            val delta = index - position
            if (overlayDrawing && index == focused) continue
            val exposure = if (index == focused || albums[index].key in retainedVisibleKeys) 1f else fade
            val opacity = min(1f, 7 - 2 * abs(delta)) * (1f - trackProgress) * exposure
            if (opacity <= 0f) continue
            projection.project(delta)
            transform.setValues(projection.matrix)
            val hit = bounds[drawn]
            hit.set(-500f, -588f, 500f, 588f)
            transform.mapRect(hit)
            hit.offset(width / 2f, centerY)
            order[drawn++] = index
            canvas.withSave {
                translate(width / 2f, centerY)
                concat(transform)
                translate(-500f, -588f)
                canvas.withSave {
                    if (opacity < 1f) {
                        saveLayerAlpha(-20f, -20f, 1020f, 1190f, (opacity * 255).roundToInt())
                    }
                    drawCase(this, index)
                }
                if (!overlayDrawing) {
                    val distanceFade = (1f - abs(delta) * 0.14f).coerceIn(0.25f, 1f)
                    drawCaseReflection(this, index, opacity * distanceFade)
                }
            }
        }
        if (slots.none { it.index >= 0 && abs(it.index - focused) <= 3 &&
                    (trackProgress < 1f || it.index == focused) && it.reveal.animating }) ArtworkPulse.stop(this)
    }

    private fun drawCaseReflection(canvas: Canvas, index: Int, alphaScale: Float) {
        if (alphaScale <= 0.02f) return
        val album = albums.getOrNull(index) ?: return
        if (album.creation || album.liked) return
        val slot = slots[index % slots.size]
        if (slot.index != index || !active) return
        val cover = slot.result?.bitmap ?: return

        val revealAlpha = slot.reveal.opacity(this@CassetteFlow) / 255f
        val effectiveAlpha = (revealAlpha * alphaScale * 0.42f).coerceIn(0f, 0.45f)
        if (effectiveAlpha <= 0.01f) return

        val scaleY = if (landscape) -0.58f else -0.68f
        val layerBottom = if (landscape) 1860f else 2032f
        val maskRect = if (landscape) landscapeReflectionLayerRect else reflectionLayerRect
        val maskPaint = if (landscape) landscapeReflectionMaskPaint else reflectionMaskPaint

        val layerId = canvas.saveLayer(0f, 1172f, 1000f, layerBottom, null)
        try {
            canvas.withSave {
                translate(0f, 1172f)
                scale(1f, scaleY)
                translate(0f, -1176f)
                clipRect(30f, 30f, 970f, 1176f)

                val fit = 940f / max(cover.width, cover.height)
                val halfW = cover.width * fit / 2f
                val halfH = cover.height * fit / 2f
                rect.set(500f - halfW, 500f - halfH, 500f + halfW, 500f + halfH)
                reflectionBitmapPaint.alpha = (effectiveAlpha * 255f).roundToInt().coerceIn(0, 255)
                canvas.drawBitmap(cover, null, rect, reflectionBitmapPaint)
            }
            canvas.withSave {
                translate(0f, 1172f)
                canvas.drawRect(maskRect, maskPaint)
            }
        } finally {
            canvas.restoreToCount(layerId)
        }
    }

    private fun drawCase(canvas: Canvas, index: Int) = with(canvas) {
        caseFrame.draw(canvas)
        val album = albums[index]
        if (album.creation) {
            creationMark.draw(canvas)
            return@with
        }
        if (album.liked) {
            likedMark.draw(canvas)
            return@with
        }
        val slot = slots[index % slots.size]
        if (slot.index != index || !active) return@with
        val result = slot.result
        val opacity = slot.reveal.opacity(this@CassetteFlow)
        val skeleton = slot.reveal.skeletonAlpha(opacity)
        if (skeleton > 0) {
            paint.color = carbon
            paint.alpha = 255 - opacity
            drawRect(30f, 30f, 970f, 970f, paint)
            paint.color = graphite
            paint.alpha = skeleton
            drawRect(30f, 30f, 970f, 970f, paint)
        }
        val cover = result?.bitmap
        if (cover != null) {
            val fit = 940f / max(cover.width, cover.height)
            val halfW = cover.width * fit / 2
            val halfH = cover.height * fit / 2
            rect.set(500 - halfW, 500 - halfH, 500 + halfW, 500 + halfH)
            paint.color = ivory
            paint.alpha = opacity
            drawBitmap(cover, null, rect, paint)
        } else if (result != null) {
            label(canvas, album.title ?: unknownAlbum, 480f, 83f, ivory)
            label(canvas, album.artist ?: if (album.compilation) variousArtists else unknownArtist, 580f, 48f, gold)
        }
    }

    private fun label(canvas: Canvas, text: String, y: Float, font: Float, color: Int) {
        paint.textAlign = Paint.Align.CENTER
        paint.color = color
        paint.textSize = font
        paint.textSize = max(32f, font * min(1f, 855f / paint.measureText(text)))
        canvas.withSave {
            clipRect(45f, 300f, 955f, 700f)
            drawText(text, 500f, y, paint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!active || trackNavigation || albums.isEmpty()) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                removeCallbacks(animation)
                touching = true
                reportScrolling()
                tapped = -1
                if (!motion.moving) {
                    for (i in drawn - 1 downTo 0) if (bounds[i].contains(event.x, event.y)) {
                        tapped = order[i]
                        break
                    }
                }
                motion.down(event.x, event.eventTime)
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                if (!touching) return true
                motion.drag(event.x, event.eventTime, projection.step, albums.lastIndex)
                if (event.actionMasked == MotionEvent.ACTION_UP) {
                    touching = false
                    val nearest = motion.position.roundToInt()
                    when {
                        motion.travel >= 4 * density -> motion.release(event.eventTime, albums.lastIndex)
                        tapped == nearest && abs(motion.position - nearest) < .03f -> {
                            motion.reset(nearest)
                            update()
                            performClick()
                            return true
                        }
                        else -> motion.settle(if (tapped >= 0) tapped else nearest, event.eventTime)
                    }
                }
                update()
            }
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> if (touching) {
                touching = false
                motion.settle(focused, event.eventTime)
                update()
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        if (trackNavigation) return false
        super.performClick()
        selected?.let(onOpen)
        return true
    }
}