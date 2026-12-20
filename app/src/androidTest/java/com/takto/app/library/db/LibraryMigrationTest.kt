package com.takto.app.library.db

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class LibraryMigrationTest {
    @Test
    fun migrationFromVersionFourPreservesSessionAndCreatesEmptyHistory() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "history-migration-${UUID.randomUUID()}.db"
        val schemaPath = "com.takto.app.library.db.TaktoDatabase/4.json"
        val schema = InstrumentationRegistry.getInstrumentation().context.assets.open(schemaPath)
            .bufferedReader().use { JSONObject(it.readText()).getJSONObject("database") }
        val checkpoint = PlaybackCheckpoint(selectedIndex = 1, positionMs = 4321, shuffle = true,
            repeatMode = 0, source = "playlist:mix", speed = 1f, updatedAt = 80)
        try {
            context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { legacy ->
                val entities = schema.getJSONArray("entities")
                for (index in 0 until entities.length()) {
                    val table = entities.getJSONObject(index)
                    val name = table.getString("tableName")
                    legacy.execSQL(table.getString("createSql").replace("\${TABLE_NAME}", name))
                    val indices = table.optJSONArray("indices") ?: continue
                    for (i in 0 until indices.length()) {
                        legacy.execSQL(indices.getJSONObject(i).getString("createSql").replace("\${TABLE_NAME}", name))
                    }
                }
                val setup = schema.getJSONArray("setupQueries")
                for (index in 0 until setup.length()) legacy.execSQL(setup.getString(index))
                legacy.execSQL("INSERT INTO playback_session VALUES (1, 1, 4321, 1, 0, 'playlist:mix', 1.0, 80)")
                legacy.version = 4
            }
            val migrated = Room.databaseBuilder(context, TaktoDatabase::class.java, name)
                .addMigrations(TaktoDatabase.MIGRATION_4_5).build()
            try {
                assertEquals(checkpoint, migrated.playbackSessionDao().checkpoint())
                assertEquals(emptyList<ListeningHistoryEntry>(), migrated.listeningHistoryDao().observeRecent().first())
            } finally {
                migrated.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test
    fun migrationFromVersionOnePreservesStoredTracksAndMarksMetadataOutdated() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "migration-${UUID.randomUUID()}.db"
        val schemaPath = "com.takto.app.library.db.TaktoDatabase/1.json"
        val schema = InstrumentationRegistry.getInstrumentation().context.assets.open(schemaPath)
            .bufferedReader().use { JSONObject(it.readText()).getJSONObject("database") }
        val uri = "content://media/external/audio/media/7"
        try {
            context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { legacy ->
                val table = schema.getJSONArray("entities").getJSONObject(0)
                legacy.execSQL(table.getString("createSql").replace("\${TABLE_NAME}", "tracks"))
                val indices = table.getJSONArray("indices")
                for (index in 0 until indices.length()) {
                    legacy.execSQL(indices.getJSONObject(index).getString("createSql").replace("\${TABLE_NAME}", "tracks"))
                }
                val setup = schema.getJSONArray("setupQueries")
                for (index in 0 until setup.length()) legacy.execSQL(setup.getString(index))
                legacy.execSQL(
                    "INSERT INTO tracks (id, volume, mediaStoreId, contentUri, title, embedded_title) VALUES (?, ?, ?, ?, ?, ?)",
                    arrayOf<Any>(42L, "external_primary", 7L, uri, "Cached title", "Raw tag"),
                )
                legacy.version = 1
            }
            val migrated = Room.databaseBuilder(context, TaktoDatabase::class.java, name)
                .addMigrations(
                    TaktoDatabase.MIGRATION_1_2,
                    TaktoDatabase.MIGRATION_2_3,
                    TaktoDatabase.MIGRATION_3_4,
                    TaktoDatabase.MIGRATION_4_5,
                )
                .build()
            try {
                val track = checkNotNull(migrated.trackDao().getTrack(42))
                assertEquals(uri, track.contentUri)
                assertEquals("Cached title", track.title)
                assertEquals("Raw tag", track.embedded?.title)
                assertEquals(0, track.resolverVersion)
                assertNull(track.scanSignature)
                assertEquals(1, migrated.trackDao().count())
                val playlists = migrated.playlistDao()
                playlists.save(PlaylistEntity("id", "Mix", "default", null, 0, 0), listOf(uri, uri))
                assertEquals("Mix", playlists.find("id")?.name)
            } finally {
                migrated.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
    }
}
