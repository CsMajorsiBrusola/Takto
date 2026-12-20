package com.takto.app.library.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

internal const val LISTENING_HISTORY_LIMIT = 256

@Entity(tableName = "listening_history", indices = [Index("playedAt")])
internal data class ListeningHistoryEntry(
    @PrimaryKey val collectionKey: String,
    val trackUri: String,
    val playedAt: Long,
)

@Dao
internal abstract class ListeningHistoryDao {
    @Query("SELECT * FROM listening_history ORDER BY playedAt DESC, collectionKey")
    abstract fun observeRecent(): Flow<List<ListeningHistoryEntry>>

    @Query("SELECT playedAt FROM listening_history WHERE collectionKey = :key")
    protected abstract suspend fun lastPlayedAt(key: String): Long?

    @Upsert
    protected abstract suspend fun upsert(entry: ListeningHistoryEntry)

    @Query("DELETE FROM listening_history WHERE collectionKey IN (SELECT collectionKey FROM listening_history ORDER BY playedAt DESC, collectionKey LIMIT -1 OFFSET :limit)")
    protected abstract suspend fun prune(limit: Int)

    @Transaction
    open suspend fun record(trackUri: String, collectionKey: String?, playedAt: Long) {
        val key = collectionKey?.takeIf {
            it.startsWith("album:") || it.startsWith("playlist:") || it == "system:liked"
        } ?: "track:$trackUri"
        val updated = putIfNewer(key, trackUri, playedAt)
        // A playlist may cross several albums. Keep album recency even after its latest track changes.
        val albumVisit = (key.startsWith("playlist:") || key == "system:liked") &&
            putIfNewer("visit:$trackUri", trackUri, playedAt)
        if (updated || albumVisit) prune(LISTENING_HISTORY_LIMIT)
    }

    private suspend fun putIfNewer(key: String, trackUri: String, playedAt: Long): Boolean {
        if (playedAt <= (lastPlayedAt(key) ?: Long.MIN_VALUE)) return false
        upsert(ListeningHistoryEntry(key, trackUri, playedAt))
        return true
    }
}
