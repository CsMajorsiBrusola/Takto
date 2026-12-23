package com.takto.app.library

import android.graphics.Bitmap
import android.graphics.Rect
import android.view.View
import android.view.ViewTreeObserver
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.graphics.drawable.toBitmap
import com.takto.app.R
import com.takto.app.databinding.ScreenLibraryBinding
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal data class FocusedLibraryArtwork(val key: String, val bitmap: Bitmap)

internal class LibraryAppearanceController(
    private val ui: ScreenLibraryBinding,
    private val model: LibraryViewModel,
    private val scope: CoroutineScope,
    private val onAdaptiveBackdropChanged: () -> Unit,
) {
    val deckBackdrop = LibraryBackdrop(ui.root.context)
    val adaptiveBackdrop = LibraryBackdrop(ui.root.context)
    private val panel = LibraryAppearancePanel(ui.appearanceSettings, ::changeAppearance)
    private val sampleArtwork by lazy {
        checkNotNull(AppCompatResources.getDrawable(ui.root.context, R.drawable.settings_album_sample))
            .toBitmap(128, 128)
    }
    private var appearance = model.appearancePreferences.load()
    private var visible = false
    private var browsing = false
    private var adaptiveSurface = false
    private var playbackPalette = model.playbackPalette.value
    private var trackAnchor: View? = null
    private var settings = false
    private var focusedCollection: String? = null
    private var awaitingArtwork = false
    private var resolvedKey: String? = null
    private var palette: ArtworkPalette? = null
    private var requestKey: String? = null
    private var extraction: Job? = null
    private val warming = mutableMapOf<String, Job>()
    private val flowBounds = Rect()
    private val layout = ViewTreeObserver.OnGlobalLayoutListener {
        val anchor = trackAnchor?.takeIf { it.isShown } ?: ui.flow
        if (browsing && anchor.isShown && anchor.width > 0 && anchor.height > 0) {
            flowBounds.set(0, 0, anchor.width, anchor.height)
            ui.root.offsetDescendantRectToMyCoords(anchor, flowBounds)
            deckBackdrop.anchor(flowBounds.exactCenterX(), flowBounds.exactCenterY())
        }
    }

    init {
        ui.root.viewTreeObserver.addOnGlobalLayoutListener(layout)
    }

    fun show(
        active: Boolean,
        browse: Boolean,
        settings: Boolean,
        adaptive: Boolean,
        trackAnchor: View? = null,
    ) {
        visible = active
        browsing = browse
        adaptiveSurface = adaptive
        this.trackAnchor = trackAnchor
        this.settings = settings
        render()
    }

    fun playbackPaletteChanged(palette: ArtworkPalette?) {
        if (playbackPalette == palette) return
        playbackPalette = palette
        render()
    }

    fun focused(key: String?, bitmap: Bitmap?) {
        val artwork = if (key != null && bitmap != null) FocusedLibraryArtwork(key, bitmap) else null
        if (!awaitingArtwork && model.focusedArtwork == artwork) return
        awaitingArtwork = false
        model.focusedArtwork = artwork
        render()
    }

    fun focusChanged(collectionKey: String?) {
        if (focusedCollection == collectionKey) return
        focusedCollection = collectionKey
        awaitingArtwork = true
        cancelExtraction()
    }

    fun nearbyArtwork(artwork: List<FocusedLibraryArtwork>) {
        val nearby = if (visible && browsing) artwork.associateBy { it.key } else emptyMap()
        (warming.keys - nearby.keys).forEach { key -> warming.remove(key)?.cancel() }
        for ((key, cover) in nearby) {
            if (key == requestKey || key in warming || model.artworkPalettes.cached(key) != null) continue
            val job = scope.launch(start = CoroutineStart.LAZY) {
                try {
                    model.artworkPalettes.palette(cover.bitmap, key)
                } finally {
                    if (warming[key] === coroutineContext[Job]) warming.remove(key)
                }
            }
            warming[key] = job
            job.start()
        }
    }

    private fun changeAppearance(value: LibraryAppearance) {
        if (appearance == value) return
        appearance = value
        model.appearancePreferences.save(value)
        render()
    }

    private fun render() {
        val artwork = model.focusedArtwork
        if (settings) panel.render(appearance, artwork?.bitmap ?: sampleArtwork)
        if (!visible || (!browsing && !settings && !adaptiveSurface)) {
            cancelExtraction()
            nearbyArtwork(emptyList())
            return
        }
        if (!browsing) nearbyArtwork(emptyList())
        if ((!browsing && !settings) || (!awaitingArtwork && artwork == null) ||
            appearance.style == LibraryBackgroundStyle.CARBON
        ) {
            cancelExtraction()
        } else if (!awaitingArtwork && artwork != null && artwork.key != resolvedKey && artwork.key != requestKey) {
            cancelExtraction()
            val cached = model.artworkPalettes.cached(artwork.key)
            if (cached != null) {
                resolvedKey = artwork.key
                palette = cached.palette
            } else {
                requestKey = artwork.key
                // Let the visible request acquire the extraction lock ahead of lookahead.
                nearbyArtwork(emptyList())
                extraction = scope.launch {
                    val result = model.artworkPalettes.palette(artwork.bitmap, artwork.key)
                    if (requestKey == artwork.key && !awaitingArtwork && model.focusedArtwork?.key == artwork.key) {
                        requestKey = null
                        resolvedKey = artwork.key
                        palette = result
                        render()
                    }
                }
            }
        }
        val colors = palette.takeIf { awaitingArtwork || artwork != null }
        if (browsing) deckBackdrop.show(appearance, colors)
        if (adaptiveSurface) {
            adaptiveBackdrop.show(appearance, playbackPalette, transitionDurationMs = 300L)
            onAdaptiveBackdropChanged()
        }
    }

    private fun cancelExtraction() {
        requestKey = null
        extraction?.cancel()
        extraction = null
    }

    fun dispose() {
        cancelExtraction()
        nearbyArtwork(emptyList())
        ui.root.viewTreeObserver.removeOnGlobalLayoutListener(layout)
        deckBackdrop.finishTransition()
        adaptiveBackdrop.finishTransition()
    }
}
