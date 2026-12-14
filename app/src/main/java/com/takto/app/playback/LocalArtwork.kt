package com.takto.app.playback

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal class LocalArtwork(private val context: Context) {
    private data class Key(val uri: Uri, val size: Int)
    private data class Result(val bitmap: Bitmap?)

    private val cache = object : LruCache<Key, Result>(12 * 1024 * 1024) {
        override fun sizeOf(key: Key, value: Result): Int = value.bitmap?.allocationByteCount ?: 4096
    }
    private val extractor = Mutex()

    suspend fun load(uri: Uri, targetPx: Int): Bitmap? = withContext(Dispatchers.IO) {
        val size = targetPx.coerceIn(128, 1536)
        val key = Key(uri, ((size + 127) / 128) * 128)
        extractor.withLock {
            cache.get(key)?.let { return@withLock it.bitmap }
            val image = readEmbeddedPicture(uri)?.let { bytes ->
                ensureActive()
                decode(bytes, key.size)
            }
            ensureActive()
            cache.put(key, Result(image))
            image
        }
    }

    private fun readEmbeddedPicture(uri: Uri): ByteArray? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            retriever.embeddedPicture
        } catch (_: RuntimeException) {
            null
        } finally {
            // Some platform extractors throw while releasing an unreadable source.
            runCatching { retriever.release() }
        }
    }

    private fun decode(bytes: ByteArray, size: Int): Bitmap? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        if (options.outWidth <= 0 || options.outHeight <= 0) return null

        val longestSide = maxOf(options.outWidth, options.outHeight)
        var sample = 1
        while (longestSide / sample > size) sample *= 2
        options.inJustDecodeBounds = false
        options.inSampleSize = sample
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    }
}
