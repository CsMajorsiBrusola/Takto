package com.takto.app.library.db

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

internal data class RecentlyAddedRow(@Embedded val track: TrackEntity, val hasMore: Boolean)

@Dao
internal abstract class TrackDao {
    @Insert
    abstract suspend fun insert(track: TrackEntity): Long

    @Update
    abstract suspend fun update(track: TrackEntity): Int

    @Insert
    protected abstract suspend fun insertBatch(tracks: List<TrackEntity>)

    @Update
    protected abstract suspend fun updateBatch(tracks: List<TrackEntity>)

    @Query("SELECT * FROM tracks ORDER BY indexed_title COLLATE NOCASE, mediaStoreId, volume")
    abstract suspend fun getAll(): List<TrackEntity>

    @Query("""
        SELECT * FROM tracks
        WHERE id IN (
            SELECT id FROM tracks
            WHERE (contentUri LIKE 'content://%' OR contentUri LIKE 'file://%')
                AND (:excludedUri IS NULL OR contentUri != :excludedUri)
            ORDER BY RANDOM()
            LIMIT :limit
        )
    """)
    abstract suspend fun randomLocalCandidates(excludedUri: String?, limit: Int): List<TrackEntity>

    @Query("""
        SELECT * FROM tracks
        WHERE id > :afterId
            AND (contentUri LIKE 'content://%' OR contentUri LIKE 'file://%')
            AND (:excludedUri IS NULL OR contentUri != :excludedUri)
        ORDER BY id
        LIMIT :limit
    """)
    abstract suspend fun localCandidatePage(
        excludedUri: String?,
        afterId: Long,
        limit: Int,
    ): List<TrackEntity>

    @Query("SELECT * FROM tracks ORDER BY indexed_title COLLATE NOCASE, mediaStoreId, volume")
    abstract fun observeAll(): Flow<List<TrackEntity>>

    @Query("""
        SELECT tracks.*, EXISTS(
            SELECT 1 FROM tracks WHERE dateAddedSeconds > 0 LIMIT 1 OFFSET 5
        ) AS hasMore
        FROM tracks WHERE dateAddedSeconds > 0
        ORDER BY dateAddedSeconds DESC, contentUri, id LIMIT 5
    """)
    abstract fun observeRecentlyAddedPreview(): Flow<List<RecentlyAddedRow>>

    @Query("""
        SELECT * FROM tracks WHERE dateAddedSeconds > 0
        ORDER BY dateAddedSeconds DESC, contentUri, id LIMIT 50
    """)
    abstract fun observeRecentlyAddedTracklist(): Flow<List<TrackEntity>>

    @Query("SELECT * FROM tracks WHERE id = :id")
    abstract suspend fun getTrack(id: Long): TrackEntity?

    @Query("SELECT * FROM tracks WHERE volume = :volume AND mediaStoreId = :mediaStoreId LIMIT 1")
    abstract suspend fun getMediaTrack(volume: String, mediaStoreId: Long): TrackEntity?

    @Query("SELECT * FROM tracks WHERE volume = :volume AND mediaStoreId IN (:ids)")
    abstract suspend fun getMediaTracks(volume: String, ids: List<Long>): List<TrackEntity>

    @Query("SELECT DISTINCT volume FROM tracks")
    abstract suspend fun indexedVolumes(): List<String>

    @Query("SELECT * FROM tracks WHERE volume = :volume AND albumId = :albumId ORDER BY discNumber, trackNumber, title COLLATE NOCASE, id")
    abstract fun observeAlbum(volume: String, albumId: Long): Flow<List<TrackEntity>>

    @Query("SELECT COUNT(*) FROM tracks")
    abstract suspend fun count(): Int

    @Query("DELETE FROM tracks")
    abstract suspend fun deleteAllTracks()

    @Query("SELECT EXISTS(SELECT 1 FROM tracks WHERE resolverVersion != :version)")
    abstract suspend fun hasOutdatedMetadata(version: Int): Boolean

    @Query("DELETE FROM tracks WHERE id = :id")
    abstract suspend fun delete(id: Long): Int

    @Query("DELETE FROM tracks WHERE id IN (:ids)")
    protected abstract suspend fun deleteBatch(ids: List<Long>)

    @Transaction
    open suspend fun applySynchronization(
        inserts: List<TrackEntity>,
        updates: List<TrackEntity>,
        removals: List<Long>,
        onBatchWritten: ((Int) -> Unit)? = null,
    ) {
        if (onBatchWritten == null) {
            writeBatch(inserts, updates)
            removals.chunked(400).forEach { deleteBatch(it) }
            return
        }
        var written = 0
        inserts.chunked(100).forEach {
            insertBatch(it)
            written += it.size
            onBatchWritten(written)
        }
        updates.chunked(100).forEach {
            updateBatch(it)
            written += it.size
            onBatchWritten(written)
        }
        removals.chunked(100).forEach {
            deleteBatch(it)
            written += it.size
            onBatchWritten(written)
        }
    }

    @Transaction
    open suspend fun upsertBatch(tracks: List<TrackEntity>) {
        if (tracks.isEmpty()) return
        val savedTracks = getAll().associateBy { it.volume to it.mediaStoreId }
        val inserts = mutableListOf<TrackEntity>()
        val updates = mutableListOf<TrackEntity>()
        tracks.associateBy { it.volume to it.mediaStoreId }.forEach { (source, incoming) ->
            val saved = savedTracks[source]
            if (saved == null) {
                inserts.add(incoming.copy(id = 0))
            } else {
                val updated = incoming.copy(id = saved.id)
                if (updated != saved) updates.add(updated)
            }
        }
        writeBatch(inserts, updates)
    }

    private suspend fun writeBatch(inserts: List<TrackEntity>, updates: List<TrackEntity>) {
        if (inserts.isNotEmpty()) insertBatch(inserts)
        if (updates.isNotEmpty()) updateBatch(updates)
    }
}
