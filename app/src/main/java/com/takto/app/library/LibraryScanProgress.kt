package com.takto.app.library

internal enum class LibraryScanStage { DISCOVERY, METADATA, PERSISTENCE, INDEXING, COMPLETE }

/** Fraction spans the full pipeline and is absent while discovery has no work estimate. */
internal data class LibraryScanProgress(
    val stage: LibraryScanStage,
    val foundTracks: Int,
    val fraction: Float?,
)
