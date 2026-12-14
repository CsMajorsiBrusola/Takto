package com.takto.app.library

import android.content.ContentUris
import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.MediaStore.Audio.Media
import com.takto.app.logMetadata
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal data class Track(val uri: Uri, val metadata: TrackMetadata)

internal class LocalAudioLibrary(private val context: Context) {
    suspend fun load(): List<Track> = withContext(Dispatchers.IO) {
        val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        } else {
            Media.EXTERNAL_CONTENT_URI
        }
        val projection = arrayOf(Media._ID, Media.TITLE, Media.ARTIST, Media.ALBUM, Media.TRACK, Media.DISPLAY_NAME)
        val order = "${Media.TITLE} COLLATE NOCASE, ${Media._ID}"
        val cursor = checkNotNull(context.contentResolver.query(collection, projection, null, null, order))
        val entries = cursor.use {
            buildList {
                while (cursor.moveToNext()) {
                    ensureActive()
                    val uri = ContentUris.withAppendedId(collection, cursor.getLong(0))
                    val indexed = IndexedTrackMetadata(
                        title = cursor.getString(1),
                        artist = cursor.getString(2),
                        album = cursor.getString(3),
                        trackNumber = if (cursor.isNull(4)) null else cursor.getInt(4),
                        displayName = cursor.getString(5),
                    )
                    add(uri to indexed)
                }
            }
        }
        entries.map { (uri, indexed) ->
            ensureActive()
            val embedded = readEmbeddedTags(uri)
            val resolved = TrackMetadataResolver.resolve(indexed, embedded)
            logMetadata {
                "scan id=$uri filename=${indexed.displayName} " +
                    "mediaStoreTitle=${indexed.title} mediaStoreArtist=${indexed.artist} " +
                    "embeddedTitle=${embedded?.title} embeddedArtist=${embedded?.artist} " +
                    "embeddedTrackNumber=${embedded?.trackNumber} " +
                    "resolvedTitle=${resolved.title} resolvedArtist=${resolved.artist}"
            }
            Track(uri, resolved)
        }
    }

    private fun readEmbeddedTags(uri: Uri): EmbeddedTags? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            EmbeddedTags(
                title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE),
                artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST),
                album = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM),
                trackNumber = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER),
            )
        } catch (_: RuntimeException) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }
}
