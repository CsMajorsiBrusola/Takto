package com.takto.app.playback

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.LruCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal class LocalArtwork(private val context: Context) {
    private data class Key(val uri: Uri, val size: Int)
    sealed class Result(val bitmap: Bitmap?) {
        class Loaded(image: Bitmap) : Result(image)
        object Missing : Result(null)
        object Failed : Result(null)
    }

    // Count decoded bytes, including a small cost for negative entries.
    private val budget = (Runtime.getRuntime().maxMemory() / 12)
        .coerceIn(2L shl 20, 24L shl 20).toInt()

    private val cache = object : LruCache<Key, Result>(budget) {
        override fun sizeOf(key: Key, value: Result): Int = value.bitmap?.allocationByteCount ?: 4096
    }
    private val extractor = Mutex()

    suspend fun load(uri: Uri, targetPx: Int): Bitmap? = lookup(uri, targetPx).bitmap

    suspend fun lookup(uri: Uri, targetPx: Int): Result = lookup(uri, targetPx, null)

    suspend fun lookupFile(file: java.io.File, targetPx: Int): Result = lookup(Uri.fromFile(file), targetPx, file)

    private suspend fun lookup(uri: Uri, targetPx: Int, file: java.io.File?): Result = withContext(Dispatchers.IO) {
        val size = targetPx.coerceIn(128, 1536)
        val key = Key(uri, ((size + 127) / 128) * 128)
        // Hits never queue behind slow media I/O. Recheck under the existing
        // extractor lock so concurrent misses only extract and decode once.
        cache.get(key)?.let { return@withContext it }
        extractor.withLock {
            cache.get(key)?.let { return@withLock it }
            val result = try {
                val bytes = if (file == null) readEmbeddedPicture(uri) else file.readBytes()
                ensureActive()
                if (bytes == null) Result.Missing else {
                    val bitmap = decode(bytes, key.size)
                    if (bitmap == null) Result.Failed else {
                        bitmap.prepareToDraw()
                        Result.Loaded(bitmap)
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: RuntimeException) {
                Result.Failed
            } catch (_: java.io.IOException) {
                Result.Failed
            }
            // Do not poison the cache with a transient read failure.
            if (result !== Result.Failed) cache.put(key, result)
            result
        }
    }

    private fun readEmbeddedPicture(uri: Uri): ByteArray? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            retriever.embeddedPicture
        } finally {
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
