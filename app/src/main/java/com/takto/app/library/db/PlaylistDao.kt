package com.takto.app.library.db

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "playlists")
internal data class PlaylistEntity(
    @PrimaryKey val id: String,
    val name: String,
    val artworkKind: String,
    val artworkRef: String?,
    val createdAt: Long,
    val modifiedAt: Long,
)

@Entity(
    tableName = "playlist_songs",
    primaryKeys = ["playlistId", "songUri"],
    foreignKeys = [ForeignKey(entity = PlaylistEntity::class, parentColumns = ["id"],
        childColumns = ["playlistId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index(value = ["playlistId", "position"], unique = true)],
)
internal data class PlaylistSong(val playlistId: String, val songUri: String, val position: Int)

internal data class StoredPlaylist(
    @Embedded val playlist: PlaylistEntity,
    @Relation(parentColumn = "id", entityColumn = "playlistId") val songs: List<PlaylistSong>,
)

@Dao
internal abstract class PlaylistDao {
    @Transaction
    @Query("SELECT * FROM playlists ORDER BY createdAt, id")
    abstract fun observe(): Flow<List<StoredPlaylist>>

    @Query("SELECT * FROM playlists WHERE id = :id")
    abstract suspend fun find(id: String): PlaylistEntity?

    @Upsert abstract suspend fun put(playlist: PlaylistEntity)
    @Insert abstract suspend fun insertSongs(songs: List<PlaylistSong>)
    @Query("DELETE FROM playlist_songs WHERE playlistId = :id")
    abstract suspend fun clearSongs(id: String)
    @Query("DELETE FROM playlists WHERE id = :id")
    abstract suspend fun delete(id: String)

    @Query("SELECT * FROM playlist_songs WHERE playlistId = :id ORDER BY position")
    abstract suspend fun songs(id: String): List<PlaylistSong>

    @Transaction
    open suspend fun appendSong(id: String, uri: String): Boolean {
        val playlist = checkNotNull(find(id))
        val existing = songs(id)
        if (existing.any { it.songUri == uri }) return false
        insertSongs(listOf(PlaylistSong(id, uri, (existing.lastOrNull()?.position ?: -1) + 1)))
        put(playlist.copy(modifiedAt = System.currentTimeMillis()))
        return true
    }

    @Transaction
    open suspend fun save(playlist: PlaylistEntity, songUris: List<String>) {
        put(playlist)
        clearSongs(playlist.id)
        insertSongs(songUris.distinct().mapIndexed { index, uri -> PlaylistSong(playlist.id, uri, index) })
    }
}
