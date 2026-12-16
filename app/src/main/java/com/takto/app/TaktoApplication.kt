package com.takto.app

import android.app.Application
import androidx.room.Room
import com.takto.app.library.PlaylistRepository
import com.takto.app.library.LibraryRepository
import com.takto.app.library.LocalAudioLibrary
import com.takto.app.library.db.TaktoDatabase

class TaktoApplication : Application() {
    private val database by lazy {
        Room.databaseBuilder(this, TaktoDatabase::class.java, "takto-library.db")
            .addMigrations(TaktoDatabase.MIGRATION_1_2, TaktoDatabase.MIGRATION_2_3)
            .build()
    }

    internal val playlistRepository by lazy { PlaylistRepository(this, database.playlistDao()) }

    internal val libraryRepository by lazy {
        LibraryRepository(database.trackDao(), LocalAudioLibrary(this))
    }
}
