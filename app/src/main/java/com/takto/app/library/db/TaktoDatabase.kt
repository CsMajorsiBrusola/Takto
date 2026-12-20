package com.takto.app.library.db

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [TrackEntity::class, PlaylistEntity::class, PlaylistSong::class,
        PlaybackCheckpoint::class, PlaybackQueue::class, ListeningHistoryEntry::class],
    version = 5,
    exportSchema = true,
)
@TypeConverters(ArtistIdentityConverters::class)
internal abstract class TaktoDatabase : RoomDatabase() {
    abstract fun trackDao(): TrackDao

    abstract fun playlistDao(): PlaylistDao
    abstract fun playbackSessionDao(): PlaybackSessionDao
    abstract fun listeningHistoryDao(): ListeningHistoryDao

    companion object {
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS listening_history (collectionKey TEXT NOT NULL PRIMARY KEY, trackUri TEXT NOT NULL, playedAt INTEGER NOT NULL)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_listening_history_playedAt ON listening_history (playedAt)")
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS playback_session (id INTEGER NOT NULL PRIMARY KEY, selectedIndex INTEGER NOT NULL, positionMs INTEGER NOT NULL, shuffle INTEGER NOT NULL, repeatMode INTEGER NOT NULL, source TEXT, speed REAL NOT NULL, updatedAt INTEGER NOT NULL)")
                db.execSQL("CREATE TABLE IF NOT EXISTS playback_session_queue (id INTEGER NOT NULL PRIMARY KEY, items TEXT NOT NULL, shuffleOrder TEXT NOT NULL)")
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS playlists (id TEXT NOT NULL PRIMARY KEY, name TEXT NOT NULL, artworkKind TEXT NOT NULL, artworkRef TEXT, createdAt INTEGER NOT NULL, modifiedAt INTEGER NOT NULL)")
                db.execSQL("CREATE TABLE IF NOT EXISTS playlist_songs (playlistId TEXT NOT NULL, songUri TEXT NOT NULL, position INTEGER NOT NULL, PRIMARY KEY(playlistId, songUri), FOREIGN KEY(playlistId) REFERENCES playlists(id) ON UPDATE NO ACTION ON DELETE CASCADE)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_playlist_songs_playlistId_position ON playlist_songs (playlistId, position)")
            }
        }

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE tracks ADD COLUMN scanSignature TEXT")
                db.execSQL("ALTER TABLE tracks ADD COLUMN resolverVersion INTEGER NOT NULL DEFAULT 0")
            }
        }
    }
}
