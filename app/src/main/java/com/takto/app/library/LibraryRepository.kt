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

    suspend fun refresh(force: Boolean) = scanLock.withLock {
        if (force || trackDao.count() == 0 || trackDao.hasOutdatedMetadata(TrackMetadataResolver.VERSION)) {
            synchronize(reextract = false)
        }
    }

    internal suspend fun fullRescan() = scanLock.withLock { synchronize(reextract = true) }

    private suspend fun synchronize(reextract: Boolean) = withContext(Dispatchers.IO) {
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

        for ((identity, entry) in discovered) {
            ensureActive()
            val cached = saved[identity]
            val signatureMatches = cached != null && entry.scanSignature != null &&
                cached.scanSignature == entry.scanSignature && cached.contentUri == entry.contentUri
            if (!reextract && signatureMatches && cached?.resolverVersion == TrackMetadataResolver.VERSION) {
                unchanged++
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
        }
        val missing = saved.filterKeys { it !in discovered }.values.toList()
        val confirmed = scanner.confirmRemovals(discovery, missing.filter { it.volume in discovery.mountedVolumes })
        val removals = missing.mapNotNull { it.id.takeIf(confirmed::contains) }
        unavailable += missing.size - removals.size
        currentCoroutineContext().ensureActive()
        if (inserts.isNotEmpty() || updates.isNotEmpty() || removals.isNotEmpty()) {
            trackDao.applySynchronization(inserts, updates, removals)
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
