package com.takto.app

import android.app.Application
import androidx.room.Room
import com.takto.app.library.LibraryRepository
import com.takto.app.library.LocalAudioLibrary
import com.takto.app.library.db.TaktoDatabase

class TaktoApplication : Application() {
    private val database by lazy {
        Room.databaseBuilder(this, TaktoDatabase::class.java, "takto-library.db")
            .addMigrations(TaktoDatabase.MIGRATION_1_2)
            .build()
    }

    internal val libraryRepository by lazy {
        LibraryRepository(database.trackDao(), LocalAudioLibrary(this))
    }
}
