package com.takto.app.library.db

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class ListeningHistoryTest {
    private inline fun <T> TaktoDatabase.withDatabase(block: (TaktoDatabase) -> T): T =
        try {
            block(this)
        } finally {
            close()
        }

    @Test
    fun keepsNewestEventPerCollectionAcrossReopen() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "history-${UUID.randomUUID()}.db"
        fun open() = Room.databaseBuilder(context, TaktoDatabase::class.java, name).build()
        try {
            open().withDatabase { database ->
                val history = database.listeningHistoryDao()
                history.record("first", "album:a", 10)
                history.record("second", "album:a", 30)
                history.record("stale", "album:a", 20)
                history.record("first", "playlist:p", 25)
            }
            open().withDatabase { database ->
                assertEquals(
                    listOf(
                        ListeningHistoryEntry("album:a", "second", 30),
                        ListeningHistoryEntry("playlist:p", "first", 25),
                        ListeningHistoryEntry("visit:first", "first", 25),
                    ),
                    database.listeningHistoryDao().observeRecent().first(),
                )
            }
        } finally {
            context.deleteDatabase(name)
        }
        Unit
    }

    @Test
    fun prunesLeastRecentCollectionsEvenWhenOldEventArrivesLate() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        Room.inMemoryDatabaseBuilder(context, TaktoDatabase::class.java).build().withDatabase { database ->
            val history = database.listeningHistoryDao()
            for (index in 1..LISTENING_HISTORY_LIMIT + 1) {
                history.record("track$index", null, index.toLong())
            }
            history.record("old", null, 0)
            val entries = history.observeRecent().first()
            assertEquals(LISTENING_HISTORY_LIMIT, entries.size)
            assertEquals(LISTENING_HISTORY_LIMIT.toLong() + 1, entries.first().playedAt)
            assertEquals(2L, entries.last().playedAt)
        }
    }
}
