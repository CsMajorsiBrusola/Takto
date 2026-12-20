package com.takto.app

import android.app.Application
import androidx.room.Room
import com.takto.app.library.PlaylistRepository
import com.takto.app.library.LibraryRepository
import com.takto.app.library.LocalAudioLibrary
import com.takto.app.library.LibraryDiscovery
import com.takto.app.library.LibrarySource
import com.takto.app.library.db.TaktoDatabase
import com.takto.app.library.db.TrackEntity
import com.takto.app.playback.PlaybackSessionStore

class TaktoApplication : Application() {
    private val isInstrumentationBuild = BuildConfig.BUILD_TYPE == "instrumentation"

    @Volatile
    internal var instrumentationAudioItems: List<TrackEntity> = emptyList()

    private val database by lazy {
        if (isInstrumentationBuild) {
            Room.inMemoryDatabaseBuilder(this, TaktoDatabase::class.java).build()
        } else {
            Room.databaseBuilder(this, TaktoDatabase::class.java, "takto-library.db")
            .addMigrations(TaktoDatabase.MIGRATION_1_2, TaktoDatabase.MIGRATION_2_3,
                TaktoDatabase.MIGRATION_3_4, TaktoDatabase.MIGRATION_4_5)
            .build()
        }
    }

    internal val playlistRepository by lazy { PlaylistRepository(this, database.playlistDao()) }
    internal val playbackSessionStore by lazy { PlaybackSessionStore(database) }
    internal val listeningHistory by lazy { database.listeningHistoryDao() }

    internal val libraryRepository by lazy {
        val source = if (isInstrumentationBuild) {
            object : LibrarySource {
                override suspend fun discover() =
                    LibraryDiscovery(instrumentationAudioItems, setOf("takto-test"), emptyMap())

                override suspend fun resolve(discovered: TrackEntity, cached: TrackEntity?, extract: Boolean) =
                    discovered

                override suspend fun confirmRemovals(discovery: LibraryDiscovery, missing: List<TrackEntity>) =
                    missing.mapTo(mutableSetOf()) { it.id }
            }
        } else {
            LocalAudioLibrary(this)
        }
        LibraryRepository(database.trackDao(), source)
    }
}
