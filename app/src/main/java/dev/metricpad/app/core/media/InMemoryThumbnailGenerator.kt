package dev.metricpad.app.core.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import androidx.exifinterface.media.ExifInterface
import dev.metricpad.app.core.storage.MediaKind
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Generates image/video thumbnails and reads media dimensions/duration strictly in memory.
 * Never writes unencrypted thumbnails or temporary files to cacheDir or external storage.
 */
class InMemoryThumbnailGenerator(
    private val context: Context
) {
    fun generate(uri: Uri, mediaKind: MediaKind): GeneratedMediaInfo = when (mediaKind) {
        MediaKind.PHOTO -> generatePhotoInfo(uri)
        MediaKind.VIDEO -> generateVideoInfo(uri)
        MediaKind.AUDIO -> readAudioDuration(uri)
        MediaKind.DOCUMENT -> GeneratedMediaInfo()
    }

    private fun generatePhotoInfo(uri: Uri): GeneratedMediaInfo {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, bounds)
        }
        val rawWidth = bounds.outWidth
        val rawHeight = bounds.outHeight
        if (rawWidth <= 0 || rawHeight <= 0) {
            return GeneratedMediaInfo()
        }

        val orientation = runCatching {
            resolver.openInputStream(uri)?.use { stream ->
                ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            } ?: ExifInterface.ORIENTATION_NORMAL
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

        val swapsDimensions = orientation == ExifInterface.ORIENTATION_ROTATE_90 ||
            orientation == ExifInterface.ORIENTATION_ROTATE_270 ||
            orientation == ExifInterface.ORIENTATION_TRANSPOSE ||
            orientation == ExifInterface.ORIENTATION_TRANSVERSE

        val originalWidth = if (swapsDimensions) rawHeight else rawWidth
        val originalHeight = if (swapsDimensions) rawWidth else rawHeight

        val sampleSize = calculateInSampleSize(rawWidth, rawHeight, TARGET_MAX_EDGE_PX)
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }

        var decoded: Bitmap? = null
        var oriented: Bitmap? = null
        var scaled: Bitmap? = null
        return try {
            decoded = resolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOpts)
            }
            if (decoded == null) {
                return GeneratedMediaInfo(width = originalWidth, height = originalHeight)
            }

            oriented = applyExifOrientation(decoded, orientation)
            scaled = scaleDownIfNeeded(oriented, TARGET_MAX_EDGE_PX)
            val bytes = compressJpeg(scaled, PHOTO_JPEG_QUALITY)
            GeneratedMediaInfo(
                thumbBytes = bytes,
                width = originalWidth,
                height = originalHeight
            )
        } catch (_: Throwable) {
            GeneratedMediaInfo(width = originalWidth, height = originalHeight)
        } finally {
            if (scaled != null && scaled !== oriented && scaled !== decoded) scaled.recycle()
            if (oriented != null && oriented !== decoded) oriented.recycle()
            decoded?.recycle()
        }
    }

    private fun generateVideoInfo(uri: Uri): GeneratedMediaInfo {
        val retriever = MediaMetadataRetriever()
        var frame: Bitmap? = null
        var scaled: Bitmap? = null
        return try {
            retriever.setDataSource(context, uri)
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
            val rawW = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                ?.toIntOrNull()
            val rawH = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                ?.toIntOrNull()
            val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
                ?.toIntOrNull() ?: 0

            val width = if (rotation == 90 || rotation == 270) rawH else rawW
            val height = if (rotation == 90 || rotation == 270) rawW else rawH

            frame = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                retriever.getScaledFrameAtTime(
                    -1L,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                    TARGET_MAX_EDGE_PX,
                    TARGET_MAX_EDGE_PX
                )
            } else {
                retriever.getFrameAtTime(-1L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            }

            val bytes = frame?.let { bmp ->
                scaled = scaleDownIfNeeded(bmp, TARGET_MAX_EDGE_PX)
                compressJpeg(scaled!!, VIDEO_JPEG_QUALITY)
            }
            GeneratedMediaInfo(
                thumbBytes = bytes,
                width = width,
                height = height,
                durationMs = durationMs
            )
        } catch (_: Throwable) {
            GeneratedMediaInfo()
        } finally {
            if (scaled != null && scaled !== frame) scaled?.recycle()
            frame?.recycle()
            runCatching { retriever.release() }
        }
    }

    private fun readAudioDuration(uri: Uri): GeneratedMediaInfo {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
            GeneratedMediaInfo(durationMs = durationMs)
        } catch (_: Throwable) {
            GeneratedMediaInfo()
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun calculateInSampleSize(width: Int, height: Int, targetMaxEdge: Int): Int {
        var sample = 1
        var maxDim = max(width, height)
        while (maxDim / 2 >= targetMaxEdge) {
            sample *= 2
            maxDim /= 2
        }
        return sample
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

    private fun scaleDownIfNeeded(bitmap: Bitmap, maxEdge: Int): Bitmap {
        val maxDim = max(bitmap.width, bitmap.height)
        if (maxDim <= maxEdge) return bitmap
        val ratio = maxEdge.toFloat() / maxDim.toFloat()
        val targetW = (bitmap.width * ratio).roundToInt().coerceAtLeast(1)
        val targetH = (bitmap.height * ratio).roundToInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
    }

    private fun compressJpeg(bitmap: Bitmap, quality: Int): ByteArray {
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
        return out.toByteArray()
    }

    companion object {
        private const val TARGET_MAX_EDGE_PX = 480
        private const val PHOTO_JPEG_QUALITY = 82
        private const val VIDEO_JPEG_QUALITY = 80
    }
}
