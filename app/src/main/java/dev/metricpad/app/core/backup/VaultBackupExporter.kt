package dev.metricpad.app.core.backup

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import dev.metricpad.app.core.crypto.AeadCipher
import dev.metricpad.app.core.crypto.ChunkedFileReader
import dev.metricpad.app.core.crypto.CryptoBytes
import dev.metricpad.app.core.crypto.KeyDerivation
import dev.metricpad.app.core.storage.VaultFileStore
import dev.metricpad.app.core.storage.VaultNotUnlockedException
import dev.metricpad.app.core.storage.VaultSessionManager
import dev.metricpad.app.core.storage.VaultSessionState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.IOException
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import kotlin.coroutines.coroutineContext

/**
 * Scope of an encrypted backup export from the currently unlocked vault slot.
 * When [selectedFolderIds] is null, the full active vault (all folders, all items, and notes) is exported.
 */
data class BackupSelection(
    val selectedFolderIds: Set<String>? = null,
    val includeUncategorized: Boolean = true,
    val includeNotes: Boolean = true
)

data class BackupExportProgress(
    val currentItemIndex: Int,
    val totalItems: Int,
    val bytesProcessed: Long,
    val totalBytes: Long
)

data class BackupExportSummary(
    val exportedFolders: Int,
    val exportedItems: Int,
    val exportedNotes: Int,
    val totalPlaintextBytes: Long
)

/**
 * Streams the currently unlocked vault slot directly into a `.mpbak` archive encrypted under
 * a user-chosen backup passphrase.
 *
 * Security invariants:
 * - Exports strictly the currently unlocked slot (never reads sibling slot files or DB rows).
 * - Transcodes 64 KiB chunks directly from Vault DEK to Backup Key in RAM — zero plaintext disk writes.
 * - Wipes backup passphrase, derived backup key, active DEK copy, and transfer buffers in `finally`.
 */
class VaultBackupExporter(
    private val fileStore: VaultFileStore,
    private val sessionManager: VaultSessionManager,
    private val kdfIterations: Int = KeyDerivation.DEFAULT_ITERATIONS,
    private val cryptoDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    private val json = Json { encodeDefaults = true }

    suspend fun exportToUri(
        context: Context,
        destinationUri: Uri,
        backupPassphrase: CharArray,
        selection: BackupSelection = BackupSelection(),
        onProgress: (BackupExportProgress) -> Unit = {}
    ): BackupExportSummary {
        var succeeded = false
        try {
            return withContext(ioDispatcher) {
                val out = context.contentResolver.openOutputStream(destinationUri)
                    ?: throw IOException("Unable to open backup destination")
                out.use { stream ->
                    val summary = exportToStream(
                        output = stream,
                        backupPassphrase = backupPassphrase,
                        selection = selection,
                        onProgress = onProgress
                    )
                    succeeded = true
                    summary
                }
            }
        } catch (t: Throwable) {
            if (!succeeded) {
                // Best-effort cleanup of incomplete SAF backup document.
                runCatching { DocumentsContract.deleteDocument(context.contentResolver, destinationUri) }
            }
            throw t
        }
    }

    suspend fun exportToStream(
        output: OutputStream,
        backupPassphrase: CharArray,
        selection: BackupSelection = BackupSelection(),
        onProgress: (BackupExportProgress) -> Unit = {}
    ): BackupExportSummary {
        val secretCopy = backupPassphrase.copyOf()
        CryptoBytes.wipe(backupPassphrase)

        var backupKey: ByteArray? = null
        var vaultDek: ByteArray? = null
        val transferBuffer = ByteArray(BackupFormat.DEFAULT_CHUNK_SIZE)

        try {
            require(secretCopy.isNotEmpty()) { "Backup passphrase must not be empty" }

            val unlocked = sessionManager.sessionState.value as? VaultSessionState.Unlocked
                ?: throw VaultNotUnlockedException()

            vaultDek = sessionManager.withActiveDek { slotId, dek ->
                if (slotId != unlocked.slotId) throw VaultNotUnlockedException()
                dek.copyOf()
            } ?: throw VaultNotUnlockedException()

            val selectedFolders = if (selection.selectedFolderIds == null) {
                unlocked.folders
            } else {
                unlocked.folders.filter { it.id in selection.selectedFolderIds }
            }
            val selectedFolderIdSet = selectedFolders.map { it.id }.toSet()

            val selectedItems = if (selection.selectedFolderIds == null) {
                unlocked.items
            } else {
                unlocked.items.filter { item ->
                    val fid = item.meta.folderId
                    (fid != null && fid in selectedFolderIdSet) ||
                        (fid == null && selection.includeUncategorized)
                }
            }
            val selectedNotes = if (selection.includeNotes) unlocked.notes else emptyList()

            val totalPlaintextBytes = selectedItems.sumOf { it.meta.sizeBytes }
            val salt = KeyDerivation.generateSalt()
            val baseNonce = CryptoBytes.randomBytes(AeadCipher.IV_BYTES)
            val preamble = BackupFormat.Preamble(
                iterations = kdfIterations,
                salt = salt,
                baseNonce = baseNonce,
                chunkSize = BackupFormat.DEFAULT_CHUNK_SIZE
            )
            val preambleBytes = preamble.encode()

            backupKey = withContext(cryptoDispatcher) {
                KeyDerivation.deriveKek(secretCopy, salt, kdfIterations)
            }
            CryptoBytes.wipe(secretCopy)

            val derivedBackupKey = backupKey
            val activeDek = vaultDek

            return withContext(ioDispatcher) {
                coroutineContext.ensureActive()

                // 1. Write 62-byte unencrypted preamble (authenticated as AAD on every chunk).
                output.write(preambleBytes)

                val chunkOut = BackupChunkOutputStream(
                    rawOut = output,
                    preambleBytes = preambleBytes,
                    backupKey = derivedBackupKey,
                    baseNonce = baseNonce,
                    chunkSize = preamble.chunkSize
                )

                chunkOut.use { encOut ->
                    // 2. Write RECORD_MANIFEST
                    val manifest = BackupManifest(
                        createdAt = System.currentTimeMillis(),
                        folders = selectedFolders.map { BackupFolderEntry(it.id, it.meta) },
                        items = selectedItems.map { BackupItemEntry(it.id, it.meta) },
                        notes = selectedNotes.map { BackupNoteEntry(it.id, it.meta) }
                    )
                    val manifestBytes = json.encodeToString(manifest).toByteArray(StandardCharsets.UTF_8)
                    try {
                        encOut.write(BackupFormat.RECORD_MANIFEST.toInt())
                        BackupFormat.writeIntBe(encOut, manifestBytes.size)
                        encOut.write(manifestBytes)
                    } finally {
                        CryptoBytes.wipe(manifestBytes)
                    }

                    // 3. Stream-transcode each item's content & thumbnail directly in 64 KiB chunks.
                    var bytesProcessed = 0L
                    val totalItems = selectedItems.size
                    onProgress(BackupExportProgress(0, totalItems, 0L, totalPlaintextBytes))

                    for ((index, item) in selectedItems.withIndex()) {
                        coroutineContext.ensureActive()

                        val contentFile = fileStore.finalFile(item.meta.contentFileUuid)
                        if (!contentFile.exists()) {
                            throw IOException("Missing encrypted file for backup export")
                        }
                        ChunkedFileReader.open(contentFile, activeDek).use { reader ->
                            val plainLen = reader.plaintextSize
                            encOut.write(BackupFormat.RECORD_FILE_BLOB.toInt())
                            encOut.write(BackupFormat.uuidToBytes(item.meta.contentFileUuid))
                            BackupFormat.writeLongBe(encOut, plainLen)

                            var offset = 0L
                            while (offset < plainLen) {
                                coroutineContext.ensureActive()
                                val read = reader.readAt(offset, transferBuffer, 0, transferBuffer.size)
                                if (read <= 0) break
                                encOut.write(transferBuffer, 0, read)
                                offset += read.toLong()
                                bytesProcessed += read.toLong()
                                onProgress(
                                    BackupExportProgress(
                                        currentItemIndex = index + 1,
                                        totalItems = totalItems,
                                        bytesProcessed = bytesProcessed,
                                        totalBytes = totalPlaintextBytes
                                    )
                                )
                            }
                        }

                        // Stream thumbnail blob if present.
                        val thumbUuid = item.meta.thumbFileUuid
                        if (thumbUuid != null) {
                            val thumbFile = fileStore.finalFile(thumbUuid)
                            if (thumbFile.exists()) {
                                ChunkedFileReader.open(thumbFile, activeDek).use { reader ->
                                    val thumbLen = reader.plaintextSize
                                    encOut.write(BackupFormat.RECORD_THUMB_BLOB.toInt())
                                    encOut.write(BackupFormat.uuidToBytes(thumbUuid))
                                    BackupFormat.writeLongBe(encOut, thumbLen)

                                    var tOff = 0L
                                    while (tOff < thumbLen) {
                                        coroutineContext.ensureActive()
                                        val read = reader.readAt(tOff, transferBuffer, 0, transferBuffer.size)
                                        if (read <= 0) break
                                        encOut.write(transferBuffer, 0, read)
                                        tOff += read.toLong()
                                    }
                                }
                            }
                        }
                    }

                    // 4. Write logical EOF sentinel and finalize final authenticated GCM chunk.
                    encOut.write(BackupFormat.RECORD_EOF.toInt())
                    encOut.finish()
                }

                BackupExportSummary(
                    exportedFolders = selectedFolders.size,
                    exportedItems = selectedItems.size,
                    exportedNotes = selectedNotes.size,
                    totalPlaintextBytes = totalPlaintextBytes
                )
            }
        } catch (c: CancellationException) {
            throw c
        } finally {
            CryptoBytes.wipe(secretCopy)
            CryptoBytes.wipe(backupKey)
            CryptoBytes.wipe(vaultDek)
            CryptoBytes.wipe(transferBuffer)
        }
    }
}
