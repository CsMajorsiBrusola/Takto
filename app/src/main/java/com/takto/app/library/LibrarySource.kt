package com.takto.app.library

import com.takto.app.library.db.TrackEntity

internal data class VolumeSnapshot(val version: String, val generation: Long)

internal data class LibraryDiscovery(
    val tracks: List<TrackEntity>,
    val mountedVolumes: Set<String>,
    val snapshots: Map<String, VolumeSnapshot>,
)

internal interface LibrarySource {
    suspend fun discover(): LibraryDiscovery
    suspend fun resolve(discovered: TrackEntity, cached: TrackEntity?, extract: Boolean): TrackEntity?

    // Validate the discovery even when there are no missing rows.
    suspend fun confirmRemovals(discovery: LibraryDiscovery, missing: List<TrackEntity>): Set<Long>
}
