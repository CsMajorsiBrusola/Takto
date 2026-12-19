package com.takto.app.library.db

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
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
