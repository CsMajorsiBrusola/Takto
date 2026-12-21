package com.takto.app.library

import android.os.SystemClock
import android.util.Log
import com.takto.app.BuildConfig
import com.takto.app.library.db.TrackDao
import com.takto.app.library.db.TrackEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal data class LibraryRefreshResult(
    val count: Int,
    private val writtenTracks: Set<Track>,
    private val removedTracks: Set<Track>,
) {
    fun matches(tracks: List<Track>): Boolean {
        if (tracks.size != count) return false
        if (writtenTracks.isEmpty() && removedTracks.isEmpty()) return true
        val indexed = tracks.toHashSet()
        return indexed.containsAll(writtenTracks) && removedTracks.none(indexed::contains)
    }
}

internal class LibraryRepository(
    private val trackDao: TrackDao,
    private val scanner: LibrarySource,
) {
    private val scanLock = Mutex()

    suspend fun cachedMetadata(track: Track): TrackEntity? {
        val id = track.uri.lastPathSegment?.toLongOrNull() ?: return null
        return trackDao.getMediaTrack(track.volume, id)
    }

    val tracks = trackDao.observeAll()
        .map { entries -> entries.map(TrackEntity::toTrack) }
        .flowOn(Dispatchers.Default)

    fun observeRecentlyAddedPreview() = trackDao.observeRecentlyAddedPreview()
        .map { rows ->
            RecentlyAddedPreview(rows.map { it.track.toTrack() }, rows.firstOrNull()?.hasMore == true)
        }
        .distinctUntilChanged()
        .flowOn(Dispatchers.Default)

    fun observeRecentlyAddedTracklist() = trackDao.observeRecentlyAddedTracklist()
        .map { entries -> entries.map(TrackEntity::toTrack) }
        .distinctUntilChanged()
        .flowOn(Dispatchers.Default)

    suspend fun refresh(
        force: Boolean,
        onProgress: ((LibraryScanProgress) -> Unit)? = null,
    ): LibraryRefreshResult = scanLock.withLock {
        if (force) return@withLock synchronize(reextract = false, onProgress)
        val count = trackDao.count()
        if (count == 0 || trackDao.hasOutdatedMetadata(TrackMetadataResolver.VERSION)) {
            synchronize(reextract = false, onProgress)
        } else LibraryRefreshResult(count, emptySet(), emptySet())
    }

    internal suspend fun fullRescan() {
        scanLock.withLock { synchronize(reextract = true) }
    }

    private suspend fun synchronize(
        reextract: Boolean,
        onProgress: ((LibraryScanProgress) -> Unit)? = null,
    ) = withContext(Dispatchers.IO) {
        val started = SystemClock.elapsedRealtime()
        val discovery = scanner.discover()
        val discovered = discovery.tracks.associateBy { it.sourceIdentity }
        val saved = trackDao.getAll().associateBy { it.sourceIdentity }
        val inserts = mutableListOf<TrackEntity>()
        val updates = mutableListOf<TrackEntity>()
        var unchanged = 0
        var unavailable = 0
        var extractions = 0
        var reprocessed = 0
        var processed = 0
        var found = 0
        var lastReport = SystemClock.elapsedRealtime()
        onProgress?.invoke(LibraryScanProgress(LibraryScanStage.METADATA, 0, .14f))

        fun reportProcessed(accepted: Boolean) {
            processed++
            if (accepted) found++
            if (onProgress == null) return
            val now = SystemClock.elapsedRealtime()
            if (processed == discovered.size || now - lastReport >= 220L) {
                lastReport = now
                onProgress(LibraryScanProgress(
                    LibraryScanStage.METADATA, found, .14f + .69f * processed / discovered.size,
                ))
            }
        }

        for ((identity, entry) in discovered) {
            ensureActive()
            val cached = saved[identity]
            val signatureMatches = cached != null && entry.scanSignature != null &&
                cached.scanSignature == entry.scanSignature && cached.contentUri == entry.contentUri
            if (!reextract && signatureMatches && cached?.resolverVersion == TrackMetadataResolver.VERSION) {
                unchanged++
                reportProcessed(accepted = true)
                continue
            }
            val extract = reextract || (!signatureMatches && !entry.canReuseLegacyTags(cached))
            if (extract) extractions++ else reprocessed++
            val resolved = scanner.resolve(entry, cached, extract)
            when {
                resolved == null -> unavailable++
                cached == null -> inserts.add(resolved.copy(id = 0))
                else -> {
                    val updated = resolved.copy(id = cached.id)
                    if (updated != cached) updates.add(updated)
                }
            }
            reportProcessed(accepted = resolved != null || cached != null)
        }
        onProgress?.invoke(LibraryScanProgress(LibraryScanStage.PERSISTENCE, found, .86f))
        val missing = saved.filterKeys { it !in discovered }.values.toList()
        val confirmed = scanner.confirmRemovals(discovery, missing.filter { it.volume in discovery.mountedVolumes })
        val removals = missing.mapNotNull { it.id.takeIf(confirmed::contains) }
        unavailable += missing.size - removals.size
        currentCoroutineContext().ensureActive()
        if (inserts.isNotEmpty() || updates.isNotEmpty() || removals.isNotEmpty()) {
            val writeCount = inserts.size + updates.size + removals.size
            val onBatchWritten: ((Int) -> Unit)? = onProgress?.let { report ->
                { written -> report(LibraryScanProgress(
                    LibraryScanStage.PERSISTENCE, found, .90f + .07f * written / writeCount,
                )) }
            }
            onProgress?.invoke(LibraryScanProgress(LibraryScanStage.PERSISTENCE, found, .90f))
            trackDao.applySynchronization(inserts, updates, removals, onBatchWritten)
        }
        if (BuildConfig.DEBUG) {
            Log.d(
                "TaktoSync",
                "discovered=${discovered.size} new=${inserts.size} modified=${updates.size} " +
                    "unchanged=$unchanged deleted=${removals.size} unavailable=$unavailable " +
                    "extractions=$extractions reprocessed=$reprocessed inserted=${inserts.size} " +
                    "updated=${updates.size} removed=${removals.size} durationMs=${SystemClock.elapsedRealtime() - started}",
            )
        }
        val writtenTracks = (inserts.asSequence() + updates.asSequence()).map(TrackEntity::toTrack).toSet()
        val removedTracks = missing.asSequence().filter { it.id in confirmed }.map(TrackEntity::toTrack).toSet()
        LibraryRefreshResult(trackDao.count(), writtenTracks, removedTracks)
    }

    private val TrackEntity.sourceIdentity get() = volume to mediaStoreId

    private fun TrackEntity.canReuseLegacyTags(cached: TrackEntity?): Boolean =
        cached != null && cached.scanSignature == null && cached.embedded != null &&
            contentUri == cached.contentUri && indexed == cached.indexed &&
            fileSizeBytes != null && fileSizeBytes == cached.fileSizeBytes &&
            dateModifiedSeconds != null && dateModifiedSeconds == cached.dateModifiedSeconds &&
            dateAddedSeconds == cached.dateAddedSeconds && albumId == cached.albumId &&
            (mimeType == null || mimeType == cached.mimeType)
}
