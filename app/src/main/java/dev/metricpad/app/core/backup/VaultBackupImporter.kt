package dev.metricpad.app.core.backup

import android.content.Context
import android.net.Uri
import dev.metricpad.app.core.crypto.AuthenticationFailedException
import dev.metricpad.app.core.crypto.ChunkedFileEncryptor
import dev.metricpad.app.core.crypto.CryptoBytes
import dev.metricpad.app.core.crypto.InvalidFormatException
import dev.metricpad.app.core.crypto.KeyDerivation
import dev.metricpad.app.core.storage.NoteMeta
import dev.metricpad.app.core.storage.VaultFileStore
import dev.metricpad.app.core.storage.VaultFolder
import dev.metricpad.app.core.storage.VaultItem
import dev.metricpad.app.core.storage.VaultNotUnlockedException
import dev.metricpad.app.core.storage.VaultNote
import dev.metricpad.app.core.storage.VaultSessionManager
import dev.metricpad.app.core.storage.VaultSessionState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.IOException
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.util.UUID
import kotlin.coroutines.coroutineContext

enum class DuplicatePolicy {
    SKIP_DUPLICATES,
    IMPORT_AS_COPIES
}

data class RestoreProgress(
    val processedItems: Int,
    val totalItems: Int,
    val currentLabel: String
)

data class RestoreSummary(
    val restoredFolders: Int,
    val restoredItems: Int,
    val restoredNotes: Int,
    val skippedItems: Int,
    val skippedNotes: Int,
    val failedItems: Int
)

/**
 * Restores an encrypted `.mpbak` archive into the **currently unlocked** vault slot,
 * streaming chunks directly from the Backup Key into newly generated `.bin` UUIDs encrypted
 * under the active slot's DEK.
 *
 * Atomicity guarantees:
 * - Authenticates preamble + manifest BEFORE staging any files or DB rows (fast fail on wrong key).
 * - Verifies every restored item's SHA-256 against the manifest and confirms logical `RECORD_EOF`
 *   plus final authenticated GCM chunk BEFORE committing `.part` -> `.bin` and inserting Room rows.
 * - Rolls back and deletes all `.part` (and any unindexed `.bin`) files on any failure or cancellation.
 */
class VaultBackupImporter(
    private val fileStore: VaultFileStore,
    private val sessionManager: VaultSessionManager,
    private val cryptoDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun importFromUri(
        context: Context,
        sourceUri: Uri,
        backupPassphrase: CharArray,
        duplicatePolicy: DuplicatePolicy = DuplicatePolicy.SKIP_DUPLICATES,
        onProgress: (RestoreProgress) -> Unit = {}
    ): RestoreSummary {
        return withContext(ioDispatcher) {
            val input = context.contentResolver.openInputStream(sourceUri)
                ?: throw IOException("Unable to open backup file")
            input.use { stream ->
                importFromStream(
                    input = stream,
                    backupPassphrase = backupPassphrase,
                    duplicatePolicy = duplicatePolicy,
                    onProgress = onProgress
                )
            }
        }
    }

    suspend fun importFromStream(
        input: InputStream,
        backupPassphrase: CharArray,
        duplicatePolicy: DuplicatePolicy = DuplicatePolicy.SKIP_DUPLICATES,
        onProgress: (RestoreProgress) -> Unit = {}
    ): RestoreSummary {
        val secretCopy = backupPassphrase.copyOf()
        CryptoBytes.wipe(backupPassphrase)

        var backupKey: ByteArray? = null
        var activeDek: ByteArray? = null
        val stagedPartUuids = mutableListOf<String>()
        val committedBinUuids = mutableListOf<String>()

        try {
            require(secretCopy.isNotEmpty()) { "Backup passphrase must not be empty" }

            val unlocked = sessionManager.sessionState.value as? VaultSessionState.Unlocked
                ?: throw VaultNotUnlockedException()

            activeDek = sessionManager.withActiveDek { slotId, dek ->
                if (slotId != unlocked.slotId) throw VaultNotUnlockedException()
                dek.copyOf()
            } ?: throw VaultNotUnlockedException()

            val preambleBytes = ByteArray(BackupFormat.PREAMBLE_SIZE)
            withContext(ioDispatcher) {
                BackupFormat.readExact(input, preambleBytes)
            }
            val preamble = BackupFormat.decodePreamble(preambleBytes)

            backupKey = withContext(cryptoDispatcher) {
                KeyDerivation.deriveKek(secretCopy, preamble.salt, preamble.iterations)
            }
            CryptoBytes.wipe(secretCopy)

            val derivedBackupKey = backupKey
            val vaultDek = activeDek

            return withContext(ioDispatcher) {
                val chunkIn = BackupChunkInputStream(
                    rawIn = input,
                    preambleBytes = preambleBytes,
                    backupKey = derivedBackupKey,
                    baseNonce = preamble.baseNonce,
                    chunkSize = preamble.chunkSize
                )

                chunkIn.use { decIn ->
                    // 1. Read & authenticate RECORD_MANIFEST first (fast fail on wrong key).
                    val firstType = decIn.read()
                    if (firstType == -1 || firstType.toByte() != BackupFormat.RECORD_MANIFEST) {
                        throw InvalidFormatException("Missing backup manifest record")
                    }
                    val manifestLen = BackupFormat.readIntBe(decIn)
                    if (manifestLen !in 1..BackupFormat.MAX_MANIFEST_BYTES) {
                        throw InvalidFormatException("Invalid backup manifest length: $manifestLen")
                    }
                    val manifestBytes = ByteArray(manifestLen)
                    val manifest = try {
                        BackupFormat.readExact(decIn, manifestBytes)
                        json.decodeFromString<BackupManifest>(
                            manifestBytes.toString(StandardCharsets.UTF_8)
                        )
                    } finally {
                        CryptoBytes.wipe(manifestBytes)
                    }

                    // 2. Plan folder deduplication & mapping (new IDs so sibling/existing slots never collide).
                    val existingFoldersByName = unlocked.folders.associateBy { it.meta.name.lowercase() }
                    val folderIdMap = HashMap<String, String>()
                    val newFolders = mutableListOf<VaultFolder>()

                    for (entry in manifest.folders) {
                        val existing = if (duplicatePolicy == DuplicatePolicy.SKIP_DUPLICATES) {
                            existingFoldersByName[entry.meta.name.lowercase()]
                        } else {
                            null
                        }
                        if (existing != null) {
                            folderIdMap[entry.id] = existing.id
                        } else {
                            val freshFolderId = UUID.randomUUID().toString()
                            folderIdMap[entry.id] = freshFolderId
                            newFolders.add(
                                VaultFolder(
                                    id = freshFolderId,
                                    slotId = unlocked.slotId,
                                    meta = entry.meta
                                )
                            )
                        }
                    }

                    // 3. Determine item duplicate skips before streaming blobs.
                    val existingItemKeys = unlocked.items
                        .map { it.meta.sha256Hex.lowercase() to it.meta.originalName }
                        .toSet()

                    val itemsByContentUuid = manifest.items.associateBy { it.meta.contentFileUuid }
                    val itemsByThumbUuid = manifest.items
                        .mapNotNull { entry -> entry.meta.thumbFileUuid?.let { it to entry } }
                        .toMap()

                    val skippedContentUuids = mutableSetOf<String>()
                    val skippedThumbUuids = mutableSetOf<String>()
                    if (duplicatePolicy == DuplicatePolicy.SKIP_DUPLICATES) {
                        for (entry in manifest.items) {
                            val key = entry.meta.sha256Hex.lowercase() to entry.meta.originalName
                            if (key in existingItemKeys) {
                                skippedContentUuids.add(entry.meta.contentFileUuid)
                                entry.meta.thumbFileUuid?.let { skippedThumbUuids.add(it) }
                            }
                        }
                    }

                    // 4. Stream file & thumbnail blobs directly into fresh `<newUuid>.bin.part` blobs.
                    val restoredContentUuidMap = HashMap<String, String>()
                    val restoredThumbUuidMap = HashMap<String, String>()
                    var processedItemCount = 0
                    val totalItems = manifest.items.size

                    var seenEofRecord = false
                    while (!seenEofRecord) {
                        coroutineContext.ensureActive()
                        val recTypeByte = decIn.read()
                        if (recTypeByte == -1) {
                            throw InvalidFormatException("Backup archive missing EOF record")
                        }
                        when (recTypeByte.toByte()) {
                            BackupFormat.RECORD_FILE_BLOB -> {
                                val uuidBytes = ByteArray(16)
                                BackupFormat.readExact(decIn, uuidBytes)
                                val sourceContentUuid = BackupFormat.bytesToUuid(uuidBytes)
                                val plainLen = BackupFormat.readLongBe(decIn)
                                if (plainLen < 0L) {
                                    throw InvalidFormatException("Negative file length in backup")
                                }

                                val manifestEntry = itemsByContentUuid[sourceContentUuid]
                                processedItemCount++
                                onProgress(
                                    RestoreProgress(
                                        processedItems = processedItemCount,
                                        totalItems = totalItems,
                                        currentLabel = manifestEntry?.meta?.originalName ?: ""
                                    )
                                )

                                val bounded = BoundedRecordInputStream(decIn, plainLen)
                                if (manifestEntry == null || sourceContentUuid in skippedContentUuids) {
                                    bounded.drainRemaining()
                                } else {
                                    val newUuid = UUID.randomUUID().toString()
                                    stagedPartUuids.add(newUuid)
                                    val partFile = fileStore.partFile(newUuid)
                                    val encResult = ChunkedFileEncryptor.encryptStream(
                                        input = bounded,
                                        outputFile = partFile,
                                        dek = vaultDek,
                                        onProgress = { coroutineContext.ensureActive() }
                                    )
                                    val computedHex = CryptoBytes.toHex(encResult.plaintextSha256)
                                    if (!computedHex.equals(manifestEntry.meta.sha256Hex, ignoreCase = true)) {
                                        throw AuthenticationFailedException("Restored item checksum mismatch")
                                    }
                                    restoredContentUuidMap[sourceContentUuid] = newUuid
                                }
                            }

                            BackupFormat.RECORD_THUMB_BLOB -> {
                                val uuidBytes = ByteArray(16)
                                BackupFormat.readExact(decIn, uuidBytes)
                                val sourceThumbUuid = BackupFormat.bytesToUuid(uuidBytes)
                                val thumbLen = BackupFormat.readLongBe(decIn)
                                if (thumbLen < 0L) {
                                    throw InvalidFormatException("Negative thumbnail length in backup")
                                }
                                val bounded = BoundedRecordInputStream(decIn, thumbLen)
                                val owningItem = itemsByThumbUuid[sourceThumbUuid]
                                if (owningItem == null || sourceThumbUuid in skippedThumbUuids) {
                                    bounded.drainRemaining()
                                } else {
                                    val newThumbUuid = UUID.randomUUID().toString()
                                    stagedPartUuids.add(newThumbUuid)
                                    ChunkedFileEncryptor.encryptStream(
                                        input = bounded,
                                        outputFile = fileStore.partFile(newThumbUuid),
                                        dek = vaultDek,
                                        onProgress = { coroutineContext.ensureActive() }
                                    )
                                    restoredThumbUuidMap[sourceThumbUuid] = newThumbUuid
                                }
                            }

                            BackupFormat.RECORD_EOF -> {
                                seenEofRecord = true
                            }

                            else -> throw InvalidFormatException("Unknown backup record type: $recTypeByte")
                        }
                    }

                    // 5. Authenticate the final GCM chunk and verify zero trailing garbage BEFORE committing!
                    decIn.verifyCleanEof()

                    // 6. Build restored VaultItem & VaultNote lists.
                    val newItems = mutableListOf<VaultItem>()
                    var failedItems = 0
                    for (entry in manifest.items) {
                        if (entry.meta.contentFileUuid in skippedContentUuids) continue
                        val freshContentUuid = restoredContentUuidMap[entry.meta.contentFileUuid]
                        if (freshContentUuid == null) {
                            failedItems++
                            continue
                        }
                        val freshThumbUuid = entry.meta.thumbFileUuid?.let { restoredThumbUuidMap[it] }
                        val mappedFolderId = entry.meta.folderId?.let { folderIdMap[it] }
                        newItems.add(
                            VaultItem(
                                id = UUID.randomUUID().toString(),
                                slotId = unlocked.slotId,
                                meta = entry.meta.copy(
                                    folderId = mappedFolderId,
                                    contentFileUuid = freshContentUuid,
                                    thumbFileUuid = freshThumbUuid
                                )
                            )
                        )
                    }

                    val existingNoteIds = unlocked.notes.map { it.id }.toSet()
                    val existingNoteFingerprints = unlocked.notes.map { noteFingerprint(it.meta) }.toSet()
                    val newNotes = mutableListOf<VaultNote>()
                    var skippedNotes = 0

                    for (entry in manifest.notes) {
                        val isDup = duplicatePolicy == DuplicatePolicy.SKIP_DUPLICATES &&
                            (entry.id in existingNoteIds || noteFingerprint(entry.meta) in existingNoteFingerprints)
                        if (isDup) {
                            skippedNotes++
                        } else {
                            val resolvedNoteId = if (entry.id in existingNoteIds) {
                                UUID.randomUUID().toString()
                            } else {
                                entry.id
                            }
                            newNotes.add(
                                VaultNote(
                                    id = resolvedNoteId,
                                    slotId = unlocked.slotId,
                                    meta = entry.meta
                                )
                            )
                        }
                    }

                    // 7. Atomically commit all staged `.part` files to `.bin` and persist Room rows.
                    val toCommit = stagedPartUuids.toList()
                    for (uuid in toCommit) {
                        fileStore.commitPartAtomically(uuid)
                        committedBinUuids.add(uuid)
                    }
                    stagedPartUuids.clear()

                    sessionManager.commitRestoredBatch(
                        newFolders = newFolders,
                        newItems = newItems,
                        newNotes = newNotes
                    )
                    committedBinUuids.clear()

                    RestoreSummary(
                        restoredFolders = newFolders.size,
                        restoredItems = newItems.size,
                        restoredNotes = newNotes.size,
                        skippedItems = skippedContentUuids.size,
                        skippedNotes = skippedNotes,
                        failedItems = failedItems
                    )
                }
            }
        } catch (t: Throwable) {
            // Clean every staged `.part` file and any uncommitted `.bin` file cleanly on error/cancel.
            stagedPartUuids.forEach { fileStore.deletePart(it) }
            committedBinUuids.forEach { fileStore.secureDeleteBlob(it) }
            if (t is CancellationException) throw t
            throw t
        } finally {
            CryptoBytes.wipe(secretCopy)
            CryptoBytes.wipe(backupKey)
            CryptoBytes.wipe(activeDek)
        }
    }

    private fun noteFingerprint(meta: NoteMeta): String {
        val raw = buildString {
            append(meta.title).append('|')
            append(meta.noteType.name).append('|')
            append(meta.body).append('|')
            meta.checklistItems.sortedBy { it.order }.forEach {
                append(it.text).append(':').append(it.checked).append(';')
            }
        }
        return CryptoBytes.toHex(CryptoBytes.sha256(raw.toByteArray(StandardCharsets.UTF_8)))
    }
}
