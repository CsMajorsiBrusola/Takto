package com.takto.app.library.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert

@Entity(tableName = "playback_session")
internal data class PlaybackCheckpoint(
    @PrimaryKey val id: Int = 1,
    val selectedIndex: Int,
    val positionMs: Long,
    val shuffle: Boolean,
    val repeatMode: Int,
    val source: String?,
    val speed: Float,
    val updatedAt: Long,
)

@Entity(tableName = "playback_session_queue")
internal data class PlaybackQueue(
    @PrimaryKey val id: Int = 1,
    val items: String,
    val shuffleOrder: String,
)

@Dao
internal interface PlaybackSessionDao {
    @Query("SELECT * FROM playback_session WHERE id = 1")
    suspend fun checkpoint(): PlaybackCheckpoint?

    @Query("SELECT * FROM playback_session_queue WHERE id = 1")
    suspend fun queue(): PlaybackQueue?

    @Upsert
    suspend fun saveCheckpoint(checkpoint: PlaybackCheckpoint)

    @Upsert
    suspend fun saveQueue(queue: PlaybackQueue)

    @Query("DELETE FROM playback_session WHERE id = 1")
    suspend fun clearCheckpoint()

    @Query("DELETE FROM playback_session_queue WHERE id = 1")
    suspend fun clearQueue()
}
