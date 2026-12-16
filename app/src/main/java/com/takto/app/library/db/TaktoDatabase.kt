package com.takto.app.library.db

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(entities = [TrackEntity::class, PlaylistEntity::class, PlaylistSong::class], version = 3, exportSchema = true)
@TypeConverters(ArtistIdentityConverters::class)
internal abstract class TaktoDatabase : RoomDatabase() {
    abstract fun trackDao(): TrackDao

    abstract fun playlistDao(): PlaylistDao

    companion object {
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
