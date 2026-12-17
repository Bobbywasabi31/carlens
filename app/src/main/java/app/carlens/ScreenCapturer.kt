package app.carlens

import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.os.Handler
import android.os.SystemClock
import app.carlens.core.Luma
import app.carlens.core.Signature
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

/** A frame grabbed for scanning: the pixels (for thumbnails), its JPEG (for the API) and its change signature. */
class Snapshot(val bitmap: Bitmap, val jpeg: ByteArray, val signature: Signature)

/**
 * Mirrors the whole screen into an [ImageReader] through MediaProjection. The mirrored display is
 * created at the (already downscaled) size we want, so frames never need resizing on our side.
 *
 * Threading: everything touching [latest] runs on [worker]. [onSignature] is called on [worker] too.
 */
class ScreenCapturer(
    private val projection: MediaProjection,
    width: Int,
    height: Int,
    private val dpi: Int,
    private val worker: Handler,
    private val sigCols: Int,
    private val sigRows: Int,
    private val onSignature: (Signature) -> Unit,
) {
    @Volatile
    var width: Int = width
        private set

    @Volatile
    var height: Int = height
        private set

    private var reader: ImageReader? = null
    private var display: VirtualDisplay? = null

    private var latest: Bitmap? = null // worker thread only; may be wider than [width] (row padding)

    @Volatile
    private var latestAtMs = 0L

    @Volatile
    private var copyEveryFrame = false
    private var lastSigAtMs = 0L // worker thread only

    @Volatile
    private var closed = false

    fun start() {
        val r = newReader(width, height)
        reader = r
        display = projection.createVirtualDisplay(
            "CarLens",
            width,
            height,
            dpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            r.surface,
            null,
            worker,
        )
    }

    /** While true every frame is copied (not just one every few hundred ms). Used while tags are hidden. */
    fun setCopyEveryFrame(on: Boolean) {
        copyEveryFrame = on
    }

    /**
     * Calls [callback] on the worker thread with the newest frame copied at or after [notBeforeMs]
     * (SystemClock.elapsedRealtime), or with null if none arrives within [timeoutMs].
     */
    fun requestSnapshot(notBeforeMs: Long, timeoutMs: Long, callback: (Snapshot?) -> Unit) {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        val attempt = object : Runnable {
            override fun run() {
                val bmp = latest
                if (bmp != null && latestAtMs >= notBeforeMs) {
                    callback(makeSnapshot(bmp))
                    return
                }
                if (closed || SystemClock.elapsedRealtime() >= deadline) {
                    callback(null)
                    return
                }
                worker.postDelayed(this, 40)
            }
        }
        worker.post(attempt)
    }

    /** Switches to a new size after a rotation. Frames from the old size are discarded. */
    fun resize(newWidth: Int, newHeight: Int) {
        width = newWidth
        height = newHeight
        val old = reader
        val fresh = newReader(newWidth, newHeight)
        display?.resize(newWidth, newHeight, dpi)
        display?.surface = fresh.surface
        reader = fresh
        old?.setOnImageAvailableListener(null, null)
        old?.close()
        worker.post {
            latest?.recycle()
            latest = null
        }
    }

    fun stop() {
        closed = true
        display?.release()
        display = null
        reader?.setOnImageAvailableListener(null, null)
        reader?.close()
        reader = null
        worker.post {
            latest?.recycle()
            latest = null
        }
    }

    private fun newReader(w: Int, h: Int): ImageReader {
        val r = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 3)
        r.setOnImageAvailableListener({ rd -> onImage(rd) }, worker)
        return r
    }

    private fun onImage(rd: ImageReader) {
        if (closed) return
        val image: Image = (try {
            rd.acquireLatestImage()
        } catch (e: Exception) {
            null
        }) ?: return
        try {
            val now = SystemClock.elapsedRealtime()
            val wantSignature = now - lastSigAtMs >= SIGNATURE_EVERY_MS
            if (!wantSignature && !copyEveryFrame) return
            val bmp = copyInto(image) ?: return
            latestAtMs = now
            if (wantSignature) {
                lastSigAtMs = now
                onSignature(signatureOf(bmp))
            }
        } finally {
            image.close()
        }
    }

    private fun copyInto(image: Image): Bitmap? {
        val plane = image.planes[0]
        val buf = plane.buffer
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        if (pixelStride != 4) return null
        val h = height
        val bmpW = rowStride / pixelStride

        val existing = latest
        val bmp: Bitmap = if (existing != null && existing.width == bmpW && existing.height == h) {
            existing
        } else {
            existing?.recycle()
            Bitmap.createBitmap(bmpW, h, Bitmap.Config.ARGB_8888).also { latest = it }
        }
        try {
            buf.rewind()
            bmp.copyPixelsFromBuffer(buf)
        } catch (e: RuntimeException) {
            // Some devices hand back a buffer a few bytes shorter than rowStride * height.
            // Copy row by row into a full-size buffer instead.
            val tmp = ByteBuffer.allocateDirect(bmpW * 4 * h)
            val w = width
            for (row in 0 until h) {
                val start = row * rowStride
                val len = minOf(w * 4, buf.limit() - start)
                if (len <= 0) break
                val dup = buf.duplicate()
                dup.position(start)
                dup.limit(start + len)
                tmp.position(row * bmpW * 4)
                tmp.put(dup)
            }
            tmp.rewind()
            bmp.copyPixelsFromBuffer(tmp)
        }
        return bmp
    }

    private fun signatureOf(bmp: Bitmap): Signature {
        val w = width
        val h = height
        val out = IntArray(sigCols * sigRows)
        for (r in 0 until sigRows) {
            val y = ((r + 0.5f) / sigRows * h).toInt().coerceIn(0, h - 1)
            for (c in 0 until sigCols) {
                val x = ((c + 0.5f) / sigCols * w).toInt().coerceIn(0, w - 1)
                val p = bmp.getPixel(x, y)
                out[r * sigCols + c] = Luma.of((p shr 16) and 0xFF, (p shr 8) and 0xFF, p and 0xFF)
            }
        }
        return Signature(sigCols, sigRows, out)
    }

    private fun makeSnapshot(bmp: Bitmap): Snapshot {
        val w = width
        val h = height
        val tight: Bitmap = if (bmp.width == w) {
            bmp.copy(Bitmap.Config.ARGB_8888, false) ?: Bitmap.createBitmap(bmp, 0, 0, w, h)
        } else {
            Bitmap.createBitmap(bmp, 0, 0, w, h)
        }
        val bos = ByteArrayOutputStream(96 * 1024)
        tight.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, bos)
        return Snapshot(tight, bos.toByteArray(), signatureOf(bmp))
    }

    companion object {
        /** How often the change signature is refreshed. */
        const val SIGNATURE_EVERY_MS = 250L
        const val JPEG_QUALITY = 80
    }
}
