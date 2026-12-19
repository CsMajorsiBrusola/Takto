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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.atomic.AtomicInteger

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
        override fun sizeOf(key: Key, value: Result): Int = maxOf(4096, value.bitmap?.allocationByteCount ?: 0)
    }
    private class Request(val work: Deferred<Result>, var owners: Int = 0)
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val permits = Semaphore(2)
    private val requests = mutableMapOf<Key, Request>()
    private val extractions = AtomicInteger()
    internal val extractionCount get() = extractions.get()
    internal val cachedBytes get() = cache.size()
    internal val cacheLimit get() = budget

    fun bucket(targetPx: Int): Int {
        val size = targetPx.coerceIn(64, 1536)
        val step = if (size <= 256) 32 else 128
        return ((size + step - 1) / step) * step
    }

    private fun key(uri: Uri, targetPx: Int) = Key(uri, bucket(targetPx))

    fun cached(uri: Uri, targetPx: Int): Result? = cache.get(key(uri, targetPx))

    suspend fun load(uri: Uri, targetPx: Int): Bitmap? = lookup(uri, targetPx).bitmap

    suspend fun lookup(uri: Uri, targetPx: Int): Result = lookup(uri, targetPx, null)

    suspend fun lookupFile(file: java.io.File, targetPx: Int): Result = lookup(Uri.fromFile(file), targetPx, file)

    private suspend fun lookup(uri: Uri, targetPx: Int, file: java.io.File?): Result {
        currentCoroutineContext().ensureActive()
        val key = key(uri, targetPx)
        // A warm bind completes inline, including negative hits. No dispatch or placeholder frame.
        cache.get(key)?.let { return it }
        val request = synchronized(requests) {
            cache.get(key)?.let { return it }
            requests.getOrPut(key) {
                Request(io.async(start = CoroutineStart.LAZY) {
                    permits.withPermit {
                        val result = read(key, file)
                        ensureActive()
                        if (result !== Result.Failed) cache.put(key, result)
                        result
                    }
                })
            }.also { it.owners++ }
        }
        return try {
            request.work.await()
        } finally {
            synchronized(requests) {
                if (--request.owners == 0) {
                    requests.remove(key)
                    request.work.cancel()
                }
            }
        }
    }

    private suspend fun read(key: Key, file: java.io.File?): Result {
        try {
            // A cached large cover can supply a thumbnail. Never use a thumbnail for a larger display.
            if (key.size <= 256) {
                var size = key.size
                while (size < 1536) {
                    size += if (size < 256) 32 else 128
                    val larger = cache.get(Key(key.uri, size)) ?: continue
                    val image = larger.bitmap ?: return larger
                    val scale = key.size.toFloat() / maxOf(image.width, image.height)
                    if (scale >= 1f) return larger
                    return Result.Loaded(Bitmap.createScaledBitmap(image,
                        (image.width * scale).toInt().coerceAtLeast(1),
                        (image.height * scale).toInt().coerceAtLeast(1), true))
                }
            }
            extractions.incrementAndGet()
            val bytes = if (file == null) readEmbeddedPicture(key.uri) else file.readBytes()
            currentCoroutineContext().ensureActive()
            if (bytes == null) return Result.Missing
            val bitmap = decode(bytes, key.size) ?: return Result.Failed
            bitmap.prepareToDraw()
            return Result.Loaded(bitmap)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: RuntimeException) {
            return Result.Failed
        } catch (_: java.io.IOException) {
            return Result.Failed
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
