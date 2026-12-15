package com.takto.app.library.db

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(entities = [TrackEntity::class], version = 2, exportSchema = true)
@TypeConverters(ArtistIdentityConverters::class)
internal abstract class TaktoDatabase : RoomDatabase() {
    abstract fun trackDao(): TrackDao

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE tracks ADD COLUMN scanSignature TEXT")
                db.execSQL("ALTER TABLE tracks ADD COLUMN resolverVersion INTEGER NOT NULL DEFAULT 0")
            }
        }
    }
}
