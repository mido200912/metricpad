package dev.metricpad.app.core.media

import android.content.Context
import android.content.IntentSender
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class OriginalDeletionPlan(
    val deletedViaSafCount: Int,
    val mediaStoreDeleteSender: IntentSender?,
    val mediaStorePendingCount: Int,
    val undeletableCount: Int
)

/**
 * Safely deletes verified-imported originals only when explicitly requested by the user:
 * - SAF documents supporting FLAG_SUPPORTS_DELETE -> DocumentsContract.deleteDocument
 * - MediaStore URIs (Android 11+) -> MediaStore.createDeleteRequest IntentSender
 * - Read-only / unsupported Photo Picker grants -> reported cleanly without crashing
 */
object OriginalDeletionHelper {

    suspend fun prepareAndDeleteSafOriginals(
        context: Context,
        verifiedSourceIds: List<String>
    ): OriginalDeletionPlan = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        var deletedSaf = 0
        var undeletable = 0
        val mediaStoreCandidates = mutableListOf<Uri>()

        for (rawUri in verifiedSourceIds) {
            val uri = runCatching { Uri.parse(rawUri) }.getOrNull()
            if (uri == null) {
                undeletable++
                continue
            }

            if (DocumentsContract.isDocumentUri(context, uri)) {
                val supportsDelete = supportsSafDelete(context, uri)
                if (supportsDelete) {
                    val ok = runCatching {
                        DocumentsContract.deleteDocument(resolver, uri)
                    }.getOrDefault(false)
                    if (ok) deletedSaf++ else undeletable++
                } else {
                    undeletable++
                }
            } else if (isMediaStoreUri(uri)) {
                mediaStoreCandidates.add(uri)
            } else {
                // Photo Picker read-only grant or third-party provider that does not expose deletion.
                undeletable++
            }
        }

        var intentSender: IntentSender? = null
        var pendingMediaCount = 0

        if (mediaStoreCandidates.isNotEmpty() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val pendingIntent = runCatching {
                MediaStore.createDeleteRequest(resolver, mediaStoreCandidates)
            }.getOrNull()
            if (pendingIntent != null) {
                intentSender = pendingIntent.intentSender
                pendingMediaCount = mediaStoreCandidates.size
            } else {
                undeletable += mediaStoreCandidates.size
            }
        } else if (mediaStoreCandidates.isNotEmpty()) {
            undeletable += mediaStoreCandidates.size
        }

        OriginalDeletionPlan(
            deletedViaSafCount = deletedSaf,
            mediaStoreDeleteSender = intentSender,
            mediaStorePendingCount = pendingMediaCount,
            undeletableCount = undeletable
        )
    }

    private fun supportsSafDelete(context: Context, uri: Uri): Boolean {
        return runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(DocumentsContract.Document.COLUMN_FLAGS),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_FLAGS)
                    if (idx >= 0 && !cursor.isNull(idx)) {
                        val flags = cursor.getInt(idx)
                        return@runCatching (flags and DocumentsContract.Document.FLAG_SUPPORTS_DELETE) != 0
                    }
                }
                false
            } ?: false
        }.getOrDefault(false)
    }

    private fun isMediaStoreUri(uri: Uri): Boolean {
        val authority = uri.authority ?: return false
        return authority == MediaStore.AUTHORITY || authority == "media"
    }
}
