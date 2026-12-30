package dev.metricpad.app.core.media

import dev.metricpad.app.core.crypto.ChunkedFileEncryptor
import dev.metricpad.app.core.crypto.ChunkedFileReader
import dev.metricpad.app.core.crypto.CryptoBytes
import dev.metricpad.app.core.storage.ItemMeta
import dev.metricpad.app.core.storage.MediaKind
import dev.metricpad.app.core.storage.MediaMetadataUtils
import dev.metricpad.app.core.storage.VaultFileStore
import dev.metricpad.app.core.storage.VaultNotUnlockedException
import dev.metricpad.app.core.storage.VaultSessionManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.coroutineContext

data class SourceDescriptor(
    val sourceId: String,
    val displayName: String,
    val mimeType: String,
    val sizeBytes: Long?
)

data class GeneratedMediaInfo(
    val thumbBytes: ByteArray? = null,
    val width: Int? = null,
    val height: Int? = null,
    val durationMs: Long? = null
)

interface ImportSourceReader {
    suspend fun inspect(sourceId: String): SourceDescriptor
    fun openInputStream(sourceId: String): InputStream
    suspend fun extractThumbnailAndMeta(sourceId: String, mediaKind: MediaKind): GeneratedMediaInfo
}

enum class ImportPhase {
    ENCRYPTING,
    VERIFYING,
    SAVING
}

data class ImportProgress(
    val currentIndex: Int,
    val totalCount: Int,
    val displayName: String,
    val phase: ImportPhase,
    val bytesProcessed: Long,
    val totalBytes: Long?
)

data class ImportedSuccess(
    val itemId: String,
    val displayName: String,
    val sourceId: String
)

data class ImportFailure(
    val displayName: String,
    val reason: String
)

data class ImportBatchSummary(
    val succeeded: List<ImportedSuccess>,
    val failed: List<ImportFailure>,
    val cancelled: Boolean
)

/**
 * Pure streaming import pipeline:
 * 1. Encrypts source stream into `store/<uuid>.bin.part` while hashing plaintext SHA-256.
 * 2. Generates encrypted thumbnail in memory to `store/<thumbUuid>.bin.part` (if photo/video).
 * 3. Re-opens `.bin.part`, authenticates every GCM chunk, and verifies SHA-256 match.
 * 4. Atomically renames `.part` -> `.bin` and commits encrypted Room metadata.
 * 5. Rolls back all staging/unindexed blobs cleanly on error or coroutine cancellation.
 */
class VaultImportEngine(
    private val fileStore: VaultFileStore,
    private val sessionManager: VaultSessionManager,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    private val importRunning = AtomicBoolean(false)

    fun isImportActive(): Boolean = importRunning.get()

    suspend fun importBatch(
        sourceIds: List<String>,
        sourceReader: ImportSourceReader,
        targetFolderId: String? = null,
        onProgress: (ImportProgress) -> Unit = {}
    ): ImportBatchSummary = withContext(ioDispatcher) {
        if (sourceIds.isEmpty()) {
            return@withContext ImportBatchSummary(emptyList(), emptyList(), cancelled = false)
        }

        val succeeded = mutableListOf<ImportedSuccess>()
        val failed = mutableListOf<ImportFailure>()
        importRunning.set(true)
        try {
            val total = sourceIds.size
            for ((idx, sourceId) in sourceIds.withIndex()) {
                coroutineContext.ensureActive()
                val currentNumber = idx + 1
                var fallbackName = "item_$currentNumber"
                try {
                    val descriptor = sourceReader.inspect(sourceId)
                    val safeName = MediaMetadataUtils.sanitizeFileName(
                        raw = descriptor.displayName,
                        fallback = fallbackName
                    )
                    fallbackName = safeName
                    val mediaKind = MediaMetadataUtils.inferMediaKind(descriptor.mimeType, safeName)

                    val itemId = importSingle(
                        sourceId = sourceId,
                        safeName = safeName,
                        mimeType = descriptor.mimeType.ifBlank { "application/octet-stream" },
                        knownSize = descriptor.sizeBytes,
                        mediaKind = mediaKind,
                        targetFolderId = targetFolderId,
                        sourceReader = sourceReader,
                        currentIndex = currentNumber,
                        totalCount = total,
                        onProgress = onProgress
                    )
                    succeeded.add(
                        ImportedSuccess(
                            itemId = itemId,
                            displayName = safeName,
                            sourceId = sourceId
                        )
                    )
                } catch (c: CancellationException) {
                    throw c
                } catch (t: Throwable) {
                    failed.add(
                        ImportFailure(
                            displayName = fallbackName,
                            reason = t.message?.take(160) ?: "Import failed"
                        )
                    )
                }
            }
            ImportBatchSummary(succeeded = succeeded, failed = failed, cancelled = false)
        } finally {
            importRunning.set(false)
        }
    }

    private suspend fun importSingle(
        sourceId: String,
        safeName: String,
        mimeType: String,
        knownSize: Long?,
        mediaKind: MediaKind,
        targetFolderId: String?,
        sourceReader: ImportSourceReader,
        currentIndex: Int,
        totalCount: Int,
        onProgress: (ImportProgress) -> Unit
    ): String {
        val contentUuid = UUID.randomUUID().toString()
        var thumbUuid: String? = null
        var contentCommitted = false
        var thumbCommitted = false
        val itemId = UUID.randomUUID().toString()
        val ctx = coroutineContext

        try {
            // Copy active DEK once for this item's crypto operations and wipe in finally.
            val dek = sessionManager.withActiveDek { _, copy -> copy.copyOf() }
                ?: throw VaultNotUnlockedException()

            try {
                onProgress(
                    ImportProgress(
                        currentIndex = currentIndex,
                        totalCount = totalCount,
                        displayName = safeName,
                        phase = ImportPhase.ENCRYPTING,
                        bytesProcessed = 0L,
                        totalBytes = knownSize
                    )
                )

                val contentPart = fileStore.partFile(contentUuid)
                val encResult = sourceReader.openInputStream(sourceId).use { input ->
                    ChunkedFileEncryptor.encryptStream(
                        input = input,
                        outputFile = contentPart,
                        dek = dek,
                        onProgress = { processed ->
                            ctx.ensureActive()
                            onProgress(
                                ImportProgress(
                                    currentIndex = currentIndex,
                                    totalCount = totalCount,
                                    displayName = safeName,
                                    phase = ImportPhase.ENCRYPTING,
                                    bytesProcessed = processed,
                                    totalBytes = knownSize
                                )
                            )
                        }
                    )
                }

                ctx.ensureActive()

                val mediaInfo = sourceReader.extractThumbnailAndMeta(sourceId, mediaKind)
                val thumbBytes = mediaInfo.thumbBytes
                if (thumbBytes != null && thumbBytes.isNotEmpty()) {
                    val tUuid = UUID.randomUUID().toString()
                    thumbUuid = tUuid
                    try {
                        ChunkedFileEncryptor.encryptBytes(
                            plaintext = thumbBytes,
                            outputFile = fileStore.partFile(tUuid),
                            dek = dek
                        )
                    } finally {
                        CryptoBytes.wipe(thumbBytes)
                    }
                }

                ctx.ensureActive()

                // Verify encrypted content integrity and SHA-256 match before atomic commit.
                onProgress(
                    ImportProgress(
                        currentIndex = currentIndex,
                        totalCount = totalCount,
                        displayName = safeName,
                        phase = ImportPhase.VERIFYING,
                        bytesProcessed = 0L,
                        totalBytes = encResult.plaintextSize
                    )
                )

                val verifiedSha = ChunkedFileReader.open(contentPart, dek).use { reader ->
                    reader.verifyIntegrity { verified ->
                        ctx.ensureActive()
                        onProgress(
                            ImportProgress(
                                currentIndex = currentIndex,
                                totalCount = totalCount,
                                displayName = safeName,
                                phase = ImportPhase.VERIFYING,
                                bytesProcessed = verified,
                                totalBytes = encResult.plaintextSize
                            )
                        )
                    }
                }
                if (!CryptoBytes.constantTimeEquals(verifiedSha, encResult.plaintextSha256)) {
                    throw IllegalStateException("Integrity checksum verification failed")
                }

                thumbUuid?.let { tUuid ->
                    ChunkedFileReader.open(fileStore.partFile(tUuid), dek).use { reader ->
                        reader.verifyIntegrity()
                    }
                }

                ctx.ensureActive()

                onProgress(
                    ImportProgress(
                        currentIndex = currentIndex,
                        totalCount = totalCount,
                        displayName = safeName,
                        phase = ImportPhase.SAVING,
                        bytesProcessed = encResult.plaintextSize,
                        totalBytes = encResult.plaintextSize
                    )
                )

                fileStore.commitPartAtomically(contentUuid)
                contentCommitted = true
                thumbUuid?.let { tUuid ->
                    fileStore.commitPartAtomically(tUuid)
                    thumbCommitted = true
                }

                val now = System.currentTimeMillis()
                val meta = ItemMeta(
                    originalName = safeName,
                    mimeType = mimeType,
                    mediaKind = mediaKind,
                    sizeBytes = encResult.plaintextSize,
                    durationMs = mediaInfo.durationMs,
                    width = mediaInfo.width,
                    height = mediaInfo.height,
                    createdAt = now,
                    importedAt = now,
                    folderId = targetFolderId,
                    isFavorite = false,
                    sha256Hex = CryptoBytes.toHex(verifiedSha),
                    contentFileUuid = contentUuid,
                    thumbFileUuid = thumbUuid
                )

                sessionManager.commitImportedItem(itemId = itemId, meta = meta)
                return itemId
            } finally {
                CryptoBytes.wipe(dek)
            }
        } catch (t: Throwable) {
            // Roll back all staging files and any unindexed committed blobs.
            fileStore.deletePart(contentUuid)
            thumbUuid?.let { fileStore.deletePart(it) }
            if (contentCommitted) {
                fileStore.secureDeleteBlob(contentUuid)
            }
            if (thumbCommitted) {
                thumbUuid?.let { fileStore.secureDeleteBlob(it) }
            }
            throw t
        }
    }
}
