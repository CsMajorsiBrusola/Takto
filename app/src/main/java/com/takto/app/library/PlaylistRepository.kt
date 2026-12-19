package com.takto.app.library

import android.content.Context
import com.takto.app.library.db.PlaylistDao
import com.takto.app.library.db.PlaylistEntity
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal class PlaylistRepository(context: Context, private val dao: PlaylistDao) {
    private val directory = File(context.filesDir, "mixtape-art")
    private val lock = Mutex()
    val playlists = dao.observe()

    private fun owned(name: String?): File? =
        name?.takeIf { it.matches(Regex("[a-f0-9-]{36}\\.webp")) }?.let { File(directory, it) }

    fun artworkFile(name: String?) = owned(name)

    suspend fun appendSong(id: String, uri: String): Boolean = lock.withLock {
        withContext(Dispatchers.IO) { dao.appendSong(id, uri) }
    }

    suspend fun save(draft: PlaylistDraft) = lock.withLock {
        withContext(Dispatchers.IO + NonCancellable) {
            val previous = dao.find(draft.id)
            check(!draft.editing || previous != null)
            val name = draft.name.trim()
            require(name.isNotEmpty())
            val now = System.currentTimeMillis()
            var replacement: File? = null
            try {
                val reference = draft.pendingArt?.let { pending ->
                    check(directory.isDirectory || directory.mkdirs())
                    val target = File(directory, "${UUID.randomUUID()}.webp")
                    replacement = target
                    pending.copyTo(target)
                    target.name
                } ?: draft.artworkRef
                dao.save(PlaylistEntity(draft.id, name, draft.artworkKind, reference,
                    previous?.createdAt ?: now, now), draft.songs.toList())
            } catch (error: Exception) {
                replacement?.delete()
                throw error
            }
            if (previous?.artworkKind == "custom" &&
                (replacement != null || draft.artworkKind != "custom")) owned(previous.artworkRef)?.delete()
            draft.pendingArt?.delete()
        }
    }

    suspend fun delete(id: String) = lock.withLock {
        withContext(Dispatchers.IO + NonCancellable) {
            val previous = dao.find(id)
            dao.delete(id)
            if (previous?.artworkKind == "custom") owned(previous.artworkRef)?.delete()
        }
    }
}

internal class PlaylistDraft(
    val id: String = UUID.randomUUID().toString(),
    val editing: Boolean = false,
    var name: String = "",
    val songs: LinkedHashSet<String> = linkedSetOf(),
    var artworkKind: String = "default",
    var artworkRef: String? = null,
) {
    private val initialName = name.trim()
    private val initialSongs = songs.toList()
    private val initialArtworkKind = artworkKind
    private val initialArtworkRef = artworkRef

    var pendingArt: File? = null
    var page = PlaylistPage.IDENTITY
    var query = ""
    var imageUri: android.net.Uri? = null
    val framing = ArtworkFraming()
    var saving = false

    val hasChanges: Boolean
        get() = name.trim() != initialName || songs.toList() != initialSongs ||
            artworkKind != initialArtworkKind || artworkRef != initialArtworkRef || pendingArt != null
}

internal enum class PlaylistPage { IDENTITY, SONGS, ARTWORK, ALBUM_ART, EDITOR }
