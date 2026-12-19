package com.takto.app.library

import android.content.Context
import android.graphics.*
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import java.io.File
import java.io.IOException
import kotlin.math.*

internal class ArtworkFraming {
    var zoom = 1f
    var x = 0f
    var y = 0f
    var turns = 0
    var fill = true

    fun snapshot() = ArtworkFraming().also {
        it.zoom = zoom
        it.x = x
        it.y = y
        it.turns = turns
        it.fill = fill
    }

    fun reset() {
        zoom = 1f
        x = 0f
        y = 0f
        turns = 0
        fill = true
    }

    fun matrix(bitmap: Bitmap, matrix: Matrix) {
        val rotated = turns % 2 != 0
        val w = (if (rotated) bitmap.height else bitmap.width).toFloat()
        val h = (if (rotated) bitmap.width else bitmap.height).toFloat()
        val scale = zoom / (if (fill) min(w, h) else max(w, h))
        // Keep at least a small reachable portion inside the crop.
        val limitX = .42f + w * scale / 2
        val limitY = .42f + h * scale / 2
        x = x.coerceIn(-limitX, limitX)
        y = y.coerceIn(-limitY, limitY)
        matrix.setTranslate(-bitmap.width / 2f, -bitmap.height / 2f)
        matrix.postRotate(turns * 90f)
        matrix.postScale(scale, scale)
        matrix.postTranslate(.5f + x, .5f + y)
    }
}

internal object PlaylistArtwork {
    fun decode(context: Context, uri: Uri): Bitmap {
        val resolver = context.contentResolver
        if (Build.VERSION.SDK_INT >= 28) {
            return ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
                val largest = max(info.size.width, info.size.height)
                require(largest in 1..100_000)
                decoder.setTargetSampleSize(max(1, (largest + 1535) / 1536))
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        require(max(bounds.outWidth, bounds.outHeight) in 1..100_000)
        val options = BitmapFactory.Options()
        while (max(bounds.outWidth, bounds.outHeight) / options.inSampleSize.coerceAtLeast(1) > 1536) {
            options.inSampleSize = options.inSampleSize.coerceAtLeast(1) * 2
        }
        val bitmap = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
            ?: throw IOException("Artwork is unreadable")
        val orientation = runCatching {
            resolver.openInputStream(uri)?.use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1) }
        }.getOrNull() ?: 1
        val transform = Matrix()
        when (orientation) {
            2 -> transform.setScale(-1f, 1f)
            3 -> transform.setRotate(180f)
            4 -> transform.setScale(1f, -1f)
            5 -> { transform.setRotate(90f); transform.postScale(-1f, 1f) }
            6 -> transform.setRotate(90f)
            7 -> { transform.setRotate(270f); transform.postScale(-1f, 1f) }
            8 -> transform.setRotate(270f)
        }
        return if (transform.isIdentity) bitmap else Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, transform, true)
    }

    @Suppress("DEPRECATION")
    fun compose(directory: File, bitmap: Bitmap, framing: ArtworkFraming): File {
        val image = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888)
        val file = File.createTempFile("mixtape-", ".webp", directory)
        try {
            Canvas(image).apply {
                drawColor(0xff111111.toInt())
                scale(512f, 512f)
                val matrix = Matrix()
                framing.matrix(bitmap, matrix)
                drawBitmap(bitmap, matrix, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
            }
            file.outputStream().use {
                val format = if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP
                check(image.compress(format, 85, it))
            }
            return file
        } catch (error: Exception) {
            file.delete()
            throw error
        } finally {
            image.recycle()
        }
    }
}

internal class ArtworkPreview(
    context: Context,
    private val framing: ArtworkFraming? = null,
) : View(context) {
    private val frame = CassetteFrame(context)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val matrix = Matrix()
    private val crop = RectF(30f, 30f, 970f, 970f)
    private var viewport = 1f
    private var lastX = 0f
    private var lastY = 0f
    var bitmap: Bitmap? = null
        set(value) { field = value; invalidate() }
    var onZoom: (Float) -> Unit = {}
    private val pinch = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            framing?.let {
                it.zoom = (it.zoom * detector.scaleFactor).coerceIn(.25f, 4f)
                onZoom(it.zoom)
                invalidate()
            }
            return true
        }
    })

    override fun onDraw(canvas: Canvas) {
        val scale = min(width / 1040f, height / 1210f)
        viewport = (940 * scale).coerceAtLeast(1f)
        val saved = canvas.save()
        canvas.translate((width - 1000 * scale) / 2, (height - 1176 * scale) / 2)
        canvas.scale(scale, scale)
        frame.draw(canvas)
        val image = bitmap
        if (image == null) {
            paint.color = 0xffb5a484.toInt()
            canvas.drawRect(405f, 490f, 595f, 510f, paint)
            canvas.drawRect(490f, 405f, 510f, 595f, paint)
        } else if (framing == null) {
            val fit = 940f / max(image.width, image.height)
            val halfW = image.width * fit / 2
            val halfH = image.height * fit / 2
            crop.set(500 - halfW, 500 - halfH, 500 + halfW, 500 + halfH)
            paint.color = -1
            canvas.drawBitmap(image, null, crop, paint)
        } else {
            val clipped = canvas.save()
            canvas.clipRect(30f, 30f, 970f, 970f)
            canvas.drawColor(0xff111111.toInt())
            canvas.translate(30f, 30f)
            canvas.scale(940f, 940f)
            framing.matrix(image, matrix)
            paint.color = -1
            canvas.drawBitmap(image, matrix, paint)
            paint.color = 0x55e5dfd0
            paint.strokeWidth = .002f
            for (i in 1..2) {
                val guide = i / 3f
                canvas.drawLine(guide, 0f, guide, 1f, paint)
                canvas.drawLine(0f, guide, 1f, guide, paint)
            }
            canvas.restoreToCount(clipped)
        }
        canvas.restoreToCount(saved)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled) return false
        val composition = framing ?: return super.onTouchEvent(event)
        pinch.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> parent.requestDisallowInterceptTouchEvent(true)
            MotionEvent.ACTION_MOVE -> if (!pinch.isInProgress && event.pointerCount == 1) {
                composition.x += (event.x - lastX) / viewport
                composition.y += (event.y - lastY) / viewport
                invalidate()
            }
            MotionEvent.ACTION_POINTER_UP -> {
                val remaining = if (event.actionIndex == 0) 1 else 0
                lastX = event.getX(remaining)
                lastY = event.getY(remaining)
                return true
            }
        }
        lastX = event.x
        lastY = event.y
        return true
    }
}
