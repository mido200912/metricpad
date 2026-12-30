package dev.metricpad.app.core.media

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import dev.metricpad.app.core.storage.MediaKind
import java.io.IOException
import java.io.InputStream

/**
 * Android ContentResolver-backed source reader for Photo Picker and SAF document URIs.
 * Never logs URIs or original filenames.
 */
class AndroidImportSourceReader(
    private val context: Context,
    private val thumbnailGenerator: InMemoryThumbnailGenerator
) : ImportSourceReader {

    override suspend fun inspect(sourceId: String): SourceDescriptor {
        val uri = Uri.parse(sourceId)
        val resolver = context.contentResolver
        var displayName: String? = null
        var sizeBytes: Long? = null

        runCatching {
            resolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                        displayName = cursor.getString(nameIdx)
                    }
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                        val size = cursor.getLong(sizeIdx)
                        if (size >= 0L) sizeBytes = size
                    }
                }
            }
        }

        val mimeType = runCatching { resolver.getType(uri) }.getOrNull() ?: "application/octet-stream"
        val fallbackName = uri.lastPathSegment?.substringAfterLast('/') ?: "file"
        return SourceDescriptor(
            sourceId = sourceId,
            displayName = displayName ?: fallbackName,
            mimeType = mimeType,
            sizeBytes = sizeBytes
        )
    }

    override fun openInputStream(sourceId: String): InputStream {
        val uri = Uri.parse(sourceId)
        return context.contentResolver.openInputStream(uri)
            ?: throw IOException("Unable to open selected source")
    }

    override suspend fun extractThumbnailAndMeta(
        sourceId: String,
        mediaKind: MediaKind
    ): GeneratedMediaInfo {
        return thumbnailGenerator.generate(Uri.parse(sourceId), mediaKind)
    }
}
