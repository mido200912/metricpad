package dev.metricpad.app.core.media

import android.net.Uri
import androidx.annotation.OptIn
import androidx.annotation.VisibleForTesting
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import dev.metricpad.app.core.crypto.ChunkedFileFormat
import dev.metricpad.app.core.crypto.ChunkedFileReader
import dev.metricpad.app.core.crypto.CryptoBytes
import dev.metricpad.app.core.storage.VaultFileStore
import dev.metricpad.app.core.storage.VaultSessionManager
import dev.metricpad.app.core.storage.VaultSessionState
import java.io.IOException
import java.util.Arrays

object VaultMediaUri {
    const val SCHEME = "metricpad"
    const val HOST = "vault-item"

    fun buildUri(itemId: String): Uri =
        Uri.Builder()
            .scheme(SCHEME)
            .authority(HOST)
            .appendPath(itemId)
            .build()

    fun parseItemId(uri: Uri): String? {
        if (uri.scheme != SCHEME || uri.host != HOST) return null
        val segments = uri.pathSegments
        if (segments.size != 1) return null
        return segments[0].takeIf { it.isNotBlank() }
    }
}

/**
 * Offline-only Media3 DataSource streaming random-access decrypted bytes directly from
 * `filesDir/store/<contentUuid>.bin` without writing temporary decrypted media files to disk.
 *
 * Seeking math:
 * - Each `currentPosition` maps directly to `(chunkIndex = currentPosition / chunkSize,
 *   offsetInChunk = currentPosition % chunkSize)`.
 * - Only a single 64 KiB decrypted chunk buffer is retained in memory at a time and is
 *   zero-filled via `Arrays.fill` when [close] executes.
 */
@OptIn(UnstableApi::class)
class EncryptedChunkDataSource(
    private val fileStore: VaultFileStore,
    private val sessionManager: VaultSessionManager
) : BaseDataSource(/* isNetwork = */ false) {

    private var currentUri: Uri? = null
    private var reader: ChunkedFileReader? = null
    private var openedSlotId: String? = null
    private var chunkSize: Int = ChunkedFileFormat.DEFAULT_CHUNK_SIZE
    private var currentPosition: Long = 0L
    private var bytesRemaining: Long = 0L
    private var opened: Boolean = false

    // Single active decrypted chunk buffer; always zeroed in close().
    private var activeChunkIndex: Long = -1L
    private var activeChunkLength: Int = 0
    private var activeChunkBuffer: ByteArray? = null

    override fun open(dataSpec: DataSpec): Long {
        transferInitializing(dataSpec)
        val uri = dataSpec.uri
        currentUri = uri

        val itemId = VaultMediaUri.parseItemId(uri)
            ?: throw IOException("Unsupported media URI scheme")

        val unlocked = sessionManager.sessionState.value as? VaultSessionState.Unlocked
            ?: throw IOException("Vault is locked")

        val item = unlocked.items.firstOrNull { it.id == itemId }
            ?: throw IOException("Item does not belong to active session")

        val encryptedFile = fileStore.finalFile(item.meta.contentFileUuid)
        if (!encryptedFile.exists()) {
            throw IOException("Encrypted content blob missing")
        }

        val openedReader = try {
            sessionManager.withActiveDek { slotId, dek ->
                if (slotId != unlocked.slotId) {
                    throw IOException("Session slot changed")
                }
                ChunkedFileReader.open(encryptedFile, dek)
            } ?: throw IOException("Vault is locked")
        } catch (io: IOException) {
            throw io
        } catch (t: Throwable) {
            throw IOException("Failed to open encrypted media", t)
        }

        val totalLength = openedReader.plaintextSize
        if (dataSpec.position > totalLength) {
            openedReader.close()
            throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
        }

        reader = openedReader
        openedSlotId = unlocked.slotId
        chunkSize = openedReader.chunkSize
        currentPosition = dataSpec.position
        val availableFromPosition = totalLength - currentPosition
        bytesRemaining = if (dataSpec.length != C.LENGTH_UNSET.toLong()) {
            minOf(dataSpec.length, availableFromPosition)
        } else {
            availableFromPosition
        }
        activeChunkIndex = -1L
        activeChunkLength = 0
        activeChunkBuffer = ByteArray(chunkSize)
        opened = true

        transferStarted(dataSpec)
        return bytesRemaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (bytesRemaining == 0L) return C.RESULT_END_OF_INPUT

        val currentReader = reader ?: throw IOException("DataSource is closed")
        val unlocked = sessionManager.sessionState.value as? VaultSessionState.Unlocked
        if (unlocked == null || unlocked.slotId != openedSlotId) {
            throw IOException("Vault locked during playback")
        }

        val chunkBuf = activeChunkBuffer ?: throw IOException("Chunk buffer cleared")
        val toRead = minOf(length.toLong(), bytesRemaining).toInt()
        var totalCopied = 0

        try {
            while (totalCopied < toRead) {
                val targetChunkIndex = currentPosition / chunkSize.toLong()
                val offsetInChunk = (currentPosition % chunkSize.toLong()).toInt()

                if (targetChunkIndex != activeChunkIndex) {
                    val expectedChunkLen = ChunkedFileFormat.plaintextLengthForChunk(
                        plaintextSize = currentReader.plaintextSize,
                        chunkSize = chunkSize,
                        chunkIndex = targetChunkIndex
                    )
                    val chunkStartPos = targetChunkIndex * chunkSize.toLong()
                    val readCount = currentReader.readAt(chunkStartPos, chunkBuf, 0, expectedChunkLen)
                    if (readCount != expectedChunkLen) {
                        throw IOException("Short read while decrypting chunk $targetChunkIndex")
                    }
                    activeChunkIndex = targetChunkIndex
                    activeChunkLength = readCount
                }

                val availableInChunk = activeChunkLength - offsetInChunk
                val copyNow = minOf(toRead - totalCopied, availableInChunk)
                System.arraycopy(chunkBuf, offsetInChunk, buffer, offset + totalCopied, copyNow)
                totalCopied += copyNow
                currentPosition += copyNow.toLong()
                bytesRemaining -= copyNow.toLong()
            }
        } catch (io: IOException) {
            throw io
        } catch (t: Throwable) {
            throw IOException("Failed decrypting media stream", t)
        }

        bytesTransferred(totalCopied)
        return totalCopied
    }

    override fun getUri(): Uri? = currentUri

    override fun close() {
        currentUri = null
        openedSlotId = null
        activeChunkIndex = -1L
        activeChunkLength = 0
        activeChunkBuffer?.let { buf ->
            Arrays.fill(buf, 0.toByte())
            CryptoBytes.wipe(buf)
        }
        activeChunkBuffer = null
        try {
            reader?.close()
        } finally {
            reader = null
            if (opened) {
                opened = false
                transferEnded()
            }
        }
    }

    @VisibleForTesting
    internal fun isChunkBufferCleared(): Boolean = activeChunkBuffer == null && activeChunkIndex == -1L
}

@OptIn(UnstableApi::class)
class EncryptedChunkDataSourceFactory(
    private val fileStore: VaultFileStore,
    private val sessionManager: VaultSessionManager
) : DataSource.Factory {
    override fun createDataSource(): DataSource =
        EncryptedChunkDataSource(fileStore = fileStore, sessionManager = sessionManager)
}

/**
 * Offline no-op BandwidthMeter preventing ExoPlayer from touching ConnectivityManager
 * after stripping Media3's transitive ACCESS_NETWORK_STATE permission.
 */
@OptIn(UnstableApi::class)
object OfflineBandwidthMeter : androidx.media3.exoplayer.upstream.BandwidthMeter {
    override fun getBitrateEstimate(): Long = 0L
    override fun getTransferListener(): androidx.media3.datasource.TransferListener? = null
    override fun addEventListener(
        eventHandler: android.os.Handler,
        eventListener: androidx.media3.exoplayer.upstream.BandwidthMeter.EventListener
    ) = Unit
    override fun removeEventListener(
        eventListener: androidx.media3.exoplayer.upstream.BandwidthMeter.EventListener
    ) = Unit
}
