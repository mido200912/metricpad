package dev.metricpad.app.core.media

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import dev.metricpad.app.core.crypto.ChunkedFileReader
import dev.metricpad.app.core.storage.VaultFileStore
import dev.metricpad.app.core.storage.VaultItem
import dev.metricpad.app.core.storage.VaultNotUnlockedException
import dev.metricpad.app.core.storage.VaultSessionManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException

data class ExportBatchResult(
    val exportedCount: Int,
    val failedCount: Int
)

/**
 * Streams decrypted bytes directly to user-selected SAF output streams without writing
 * plaintext temporary files inside the app directory.
 */
class VaultExporter(
    private val context: Context,
    private val fileStore: VaultFileStore,
    private val sessionManager: VaultSessionManager
) {
    suspend fun exportSingleItem(
        item: VaultItem,
        destinationUri: Uri
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val file = fileStore.finalFile(item.meta.contentFileUuid)
            if (!file.exists()) {
                return@withContext Result.failure(IOException("Encrypted file not found"))
            }

            val exported = sessionManager.withActiveDek { _, dek ->
                val out = context.contentResolver.openOutputStream(destinationUri)
                    ?: throw IOException("Unable to open destination file")
                out.use { stream ->
                    ChunkedFileReader.open(file, dek).use { reader ->
                        reader.decryptAll(stream)
                    }
                    stream.flush()
                }
                true
            } ?: throw VaultNotUnlockedException()

            if (exported) Result.success(Unit) else Result.failure(IOException("Export failed"))
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    suspend fun exportMultipleItems(
        items: List<VaultItem>,
        treeUri: Uri,
        onProgress: (completed: Int, total: Int) -> Unit = { _, _ -> }
    ): ExportBatchResult = withContext(Dispatchers.IO) {
        val rootDir = DocumentFile.fromTreeUri(context, treeUri)
            ?: return@withContext ExportBatchResult(exportedCount = 0, failedCount = items.size)

        val existingNames = rootDir.listFiles()
            .mapNotNull { it.name?.lowercase() }
            .toMutableSet()

        var exported = 0
        var failed = 0
        val total = items.size

        for ((index, item) in items.withIndex()) {
            coroutineContext.ensureActive()
            val uniqueName = resolveUniqueName(item.meta.originalName, existingNames)
            val created = rootDir.createFile(item.meta.mimeType, uniqueName)
            if (created == null) {
                failed++
                onProgress(index + 1, total)
                continue
            }
            val result = exportSingleItem(item, created.uri)
            if (result.isSuccess) {
                existingNames.add(uniqueName.lowercase())
                exported++
            } else {
                runCatching { created.delete() }
                failed++
            }
            onProgress(index + 1, total)
        }

        ExportBatchResult(exportedCount = exported, failedCount = failed)
    }

    private fun resolveUniqueName(desired: String, existingLower: Set<String>): String {
        if (desired.lowercase() !in existingLower) return desired
        val dotIndex = desired.lastIndexOf('.')
        val base = if (dotIndex > 0) desired.substring(0, dotIndex) else desired
        val ext = if (dotIndex > 0) desired.substring(dotIndex) else ""

        var counter = 1
        while (counter < 10_000) {
            val candidate = "$base ($counter)$ext"
            if (candidate.lowercase() !in existingLower) return candidate
            counter++
        }
        return "${base}_${System.currentTimeMillis()}$ext"
    }
}
