package dev.metricpad.app.core.media

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
import dev.metricpad.app.core.crypto.ChunkedFileReader
import dev.metricpad.app.core.crypto.CryptoBytes
import dev.metricpad.app.core.storage.VaultFileStore
import dev.metricpad.app.core.storage.VaultSessionManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import kotlin.math.max

/**
 * Decodes encrypted photos strictly in memory with `inSampleSize` subsampling (~2048px max edge)
 * and EXIF rotation handling to prevent OOM on high-megapixel camera photos.
 */
class InMemoryImageDecoder(
    private val fileStore: VaultFileStore,
    private val sessionManager: VaultSessionManager
) {
    // Small pager cache (current + adjacent pages) bounded to 32 MiB; auto-cleared on lock.
    private val pagerCache = BoundedMemoryCache<Bitmap>(
        maxBytes = MAX_VIEWER_CACHE_BYTES,
        sizeOf = { bmp -> bmp.allocationByteCount.coerceAtLeast(1) }
    )

    init {
        sessionManager.addOnLockListener { evictAll() }
    }

    fun getCached(contentFileUuid: String): Bitmap? = pagerCache.get(contentFileUuid)

    suspend fun decodePhoto(
        contentFileUuid: String,
        maxEdgePx: Int = DEFAULT_MAX_EDGE_PX
    ): Bitmap? {
        pagerCache.get(contentFileUuid)?.let { return it }

        return withContext(Dispatchers.IO) {
            val file = fileStore.finalFile(contentFileUuid)
            if (!file.exists()) return@withContext null

            val bitmap = try {
                sessionManager.withActiveDek { _, dek ->
                    ChunkedFileReader.open(file, dek).use { reader ->
                        val bytes = reader.decryptToBytes(maxBytes = MAX_IMAGE_BYTES)
                        try {
                            decodeSubsampledWithExif(bytes, maxEdgePx)
                        } finally {
                            CryptoBytes.wipe(bytes)
                        }
                    }
                }
            } catch (c: CancellationException) {
                throw c
            } catch (_: Throwable) {
                null
            }

            if (bitmap != null) {
                val stillUnlocked = sessionManager.withActiveDek { _, _ -> true } == true
                if (stillUnlocked) {
                    pagerCache.put(contentFileUuid, bitmap)
                } else {
                    return@withContext null
                }
            }
            bitmap
        }
    }

    fun evictAll() {
        pagerCache.evictAll()
    }

    private fun decodeSubsampledWithExif(bytes: ByteArray, maxEdgePx: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        val orientation = runCatching {
            ExifInterface(ByteArrayInputStream(bytes)).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

        var sampleSize = 1
        var maxDim = max(bounds.outWidth, bounds.outHeight)
        while (maxDim / 2 >= maxEdgePx) {
            sampleSize *= 2
            maxDim /= 2
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts) ?: return null
        val oriented = applyExifOrientation(decoded, orientation)
        if (oriented !== decoded) {
            decoded.recycle()
        }
        return oriented
    }

    private fun applyExifOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> {
                matrix.setRotate(180f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.setRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.setRotate(-90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(270f)
            else -> return bitmap
        }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

    companion object {
        private const val DEFAULT_MAX_EDGE_PX = 2048
        private const val MAX_IMAGE_BYTES = 64L * 1024L * 1024L
        private const val MAX_VIEWER_CACHE_BYTES = 32 * 1024 * 1024
    }
}
