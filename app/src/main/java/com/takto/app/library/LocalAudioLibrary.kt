package com.takto.app.library

import android.content.ContentResolver
import android.content.ContentUris
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.MediaStore.Audio.Media
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal data class Track(val uri: Uri, val title: String?, val artist: String?)

internal class LocalAudioLibrary(private val resolver: ContentResolver) {
    suspend fun load(): List<Track> = withContext(Dispatchers.IO) {
        val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        } else {
            Media.EXTERNAL_CONTENT_URI
        }
        val projection = arrayOf(Media._ID, Media.TITLE, Media.DISPLAY_NAME, Media.ARTIST)
        val order = "${Media.TITLE} COLLATE NOCASE, ${Media._ID}"
        val cursor = checkNotNull(resolver.query(collection, projection, null, null, order))
        cursor.use {
            buildList {
                while (cursor.moveToNext()) {
                    ensureActive()
                    val uri = ContentUris.withAppendedId(collection, cursor.getLong(0))
                    val title = cursor.getString(1)?.takeIf(String::isNotBlank) ?: cursor.getString(2)
                    val artist = cursor.getString(3)?.takeUnless { it.isBlank() || it == MediaStore.UNKNOWN_STRING }
                    add(Track(uri, title?.takeIf(String::isNotBlank), artist))
                }
            }
        }
    }
}
