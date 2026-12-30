package dev.metricpad.app.core.crypto

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption
import java.security.MessageDigest

/**
 * Random-access authenticated reader for MetricPad chunked encrypted files.
 * Decrypts only the chunks needed for a given byte range directly in memory — never writes
 * plaintext temporary files to disk. Designed to back Media3 ExoPlayer and in-memory viewers.
 */
class ChunkedFileReader private constructor(
    private val channel: FileChannel,
    val header: EncryptedFileHeader,
    private val fileKey: ByteArray
) : Closeable {

    val plaintextSize: Long get() = header.plaintextSize
    val chunkSize: Int get() = header.chunkSize
    val chunkCount: Long = ChunkedFileFormat.chunkCountFor(header.plaintextSize, header.chunkSize)

    private var closed = false

    // Single-chunk cache avoids repeatedly re-decrypting the same 64 KiB chunk during small sequential reads.
    private var cachedChunkIndex: Long = -1L
    private var cachedChunkPlaintext: ByteArray? = null

    /**
     * Reads up to [length] decrypted bytes starting at plaintext byte offset [position] into [dest].
     * Supports arbitrary seeks across chunk boundaries. Returns -1 at EOF.
     */
    @Synchronized
    fun readAt(
        position: Long,
        dest: ByteArray,
        destOffset: Int = 0,
        length: Int = dest.size - destOffset
    ): Int {
        checkNotClosed()
        require(position >= 0L) { "Read position must be non-negative: $position" }
        require(destOffset >= 0 && length >= 0 && destOffset + length <= dest.size) {
            "Invalid destination slice: offset=$destOffset, length=$length, capacity=${dest.size}"
        }
        if (length == 0) return 0
        if (position >= plaintextSize) return -1

        val available = plaintextSize - position
        val toRead = minOf(length.toLong(), available).toInt()
        var copied = 0
        var currentPos = position

        while (copied < toRead) {
            val chunkIndex = currentPos / chunkSize.toLong()
            val offsetInChunk = (currentPos % chunkSize.toLong()).toInt()
            val chunkData = getDecryptedChunk(chunkIndex)
            val copyNow = minOf(toRead - copied, chunkData.size - offsetInChunk)
            System.arraycopy(chunkData, offsetInChunk, dest, destOffset + copied, copyNow)
            copied += copyNow
            currentPos += copyNow.toLong()
        }
        return copied
    }

    /**
     * Streams the entire file chunk-by-chunk into [output] and returns the plaintext SHA-256 digest.
     */
    @Synchronized
    fun decryptAll(
        output: OutputStream,
        onProgress: ((bytesDecrypted: Long) -> Unit)? = null
    ): ByteArray {
        checkNotClosed()
        val sha256 = MessageDigest.getInstance("SHA-256")
        var total = 0L
        for (chunkIndex in 0L until chunkCount) {
            val chunk = getDecryptedChunk(chunkIndex)
            output.write(chunk)
            sha256.update(chunk)
            total += chunk.size.toLong()
            onProgress?.invoke(total)
        }
        return sha256.digest()
    }

    /**
     * Decrypts the full file into memory for bounded artifacts (thumbnails, photos, notes).
     * Enforces [maxBytes] to guard against OOM on large media files.
     */
    @Synchronized
    fun decryptToBytes(maxBytes: Long = DEFAULT_IN_MEMORY_LIMIT): ByteArray {
        checkNotClosed()
        require(plaintextSize <= maxBytes) {
            "File size $plaintextSize exceeds in-memory limit $maxBytes"
        }
        val out = ByteArrayOutputStream(plaintextSize.toInt())
        decryptAll(out)
        return out.toByteArray()
    }

    /**
     * Authenticates every chunk in the file and returns the decrypted SHA-256 digest
     * without retaining plaintext in memory.
     */
    @Synchronized
    fun verifyIntegrity(
        onProgress: ((bytesVerified: Long) -> Unit)? = null
    ): ByteArray {
        checkNotClosed()
        val sha256 = MessageDigest.getInstance("SHA-256")
        var verified = 0L
        for (chunkIndex in 0L until chunkCount) {
            val chunk = getDecryptedChunk(chunkIndex)
            sha256.update(chunk)
            verified += chunk.size.toLong()
            onProgress?.invoke(verified)
        }
        return sha256.digest()
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        CryptoBytes.wipe(cachedChunkPlaintext)
        cachedChunkPlaintext = null
        cachedChunkIndex = -1L
        CryptoBytes.wipe(fileKey)
        channel.close()
    }

    private fun getDecryptedChunk(chunkIndex: Long): ByteArray {
        val existing = cachedChunkPlaintext
        if (chunkIndex == cachedChunkIndex && existing != null) {
            return existing
        }

        val expectedPlainLen = ChunkedFileFormat.plaintextLengthForChunk(
            plaintextSize = plaintextSize,
            chunkSize = chunkSize,
            chunkIndex = chunkIndex
        )
        val storedLen = expectedPlainLen + ChunkedFileFormat.GCM_TAG_SIZE
        val fileOffset = ChunkedFileFormat.chunkFileOffset(chunkIndex, chunkSize)

        val storedBytes = ByteArray(storedLen)
        val read = readFullyAt(channel, fileOffset, storedBytes)
        if (read != storedLen) {
            throw TruncatedDataException(
                "Chunk $chunkIndex truncated: expected $storedLen bytes, read $read"
            )
        }

        val ciphertext = storedBytes.copyOfRange(0, expectedPlainLen)
        val authTag = storedBytes.copyOfRange(expectedPlainLen, storedLen)
        val isFinal = (chunkIndex == chunkCount - 1L)
        val nonce = ChunkedFileFormat.deriveChunkNonce(header.baseNonce, chunkIndex)
        val aad = ChunkedFileFormat.buildChunkAad(header.fileId, chunkIndex, isFinal)

        val plaintext = AeadCipher.open(
            key = fileKey,
            iv = nonce,
            ciphertext = ciphertext,
            authTag = authTag,
            aad = aad
        )

        CryptoBytes.wipe(cachedChunkPlaintext)
        cachedChunkPlaintext = plaintext
        cachedChunkIndex = chunkIndex
        return plaintext
    }

    private fun checkNotClosed() {
        check(!closed) { "ChunkedFileReader is closed" }
    }

    companion object {
        const val DEFAULT_IN_MEMORY_LIMIT = 32L * 1024L * 1024L

        fun open(file: File, dek: ByteArray): ChunkedFileReader {
            require(dek.size == VaultKeyManager.DEK_BYTES) { "DEK must be 32 bytes" }
            val channel = FileChannel.open(file.toPath(), StandardOpenOption.READ)
            var fileKey: ByteArray? = null
            try {
                val actualFileSize = channel.size()
                if (actualFileSize < ChunkedFileFormat.HEADER_SIZE) {
                    throw TruncatedDataException(
                        "File too small for header: $actualFileSize bytes"
                    )
                }

                val headerBytes = ByteArray(ChunkedFileFormat.HEADER_SIZE)
                if (readFullyAt(channel, 0L, headerBytes) != ChunkedFileFormat.HEADER_SIZE) {
                    throw TruncatedDataException("Failed to read 64-byte header")
                }

                for (i in ChunkedFileFormat.MAGIC.indices) {
                    if (headerBytes[i] != ChunkedFileFormat.MAGIC[i]) {
                        throw InvalidFormatException("Invalid file magic")
                    }
                }

                val buf = ByteBuffer.wrap(headerBytes).order(ByteOrder.BIG_ENDIAN)
                buf.position(4)
                val version = buf.short
                if (version != ChunkedFileFormat.VERSION) {
                    throw InvalidFormatException("Unsupported format version: $version")
                }
                val flags = buf.short
                if (flags != ChunkedFileFormat.FLAGS_NONE) {
                    throw InvalidFormatException("Unsupported header flags: $flags")
                }
                val chunkSize = buf.int
                if (chunkSize !in ChunkedFileFormat.MIN_CHUNK_SIZE..ChunkedFileFormat.MAX_CHUNK_SIZE) {
                    throw InvalidFormatException("Invalid chunk size in header: $chunkSize")
                }

                val fileId = ByteArray(ChunkedFileFormat.FILE_ID_SIZE)
                buf.get(fileId)
                val baseNonce = ByteArray(ChunkedFileFormat.BASE_NONCE_SIZE)
                buf.get(baseNonce)

                val encryptedSize = ByteArray(ChunkedFileFormat.PLAINTEXT_SIZE_BYTES)
                buf.get(encryptedSize)
                val headerTag = ByteArray(ChunkedFileFormat.GCM_TAG_SIZE)
                buf.get(headerTag)

                val derivedKey = ChunkedFileFormat.deriveFileKey(dek = dek, fileId = fileId)
                fileKey = derivedKey

                val headerAad = headerBytes.copyOfRange(0, ChunkedFileFormat.HEADER_AAD_SIZE)
                val headerNonce = ChunkedFileFormat.deriveHeaderNonce(baseNonce)
                val plaintextSizeBytes = AeadCipher.open(
                    key = derivedKey,
                    iv = headerNonce,
                    ciphertext = encryptedSize,
                    authTag = headerTag,
                    aad = headerAad
                )
                val plaintextSize = ChunkedFileFormat.decodeLongBe(plaintextSizeBytes)
                if (plaintextSize < 0L) {
                    throw InvalidFormatException("Negative plaintext size in header")
                }

                val expectedSize = ChunkedFileFormat.expectedEncryptedSize(plaintextSize, chunkSize)
                if (actualFileSize != expectedSize) {
                    throw TruncatedDataException(
                        "File size mismatch: expected $expectedSize bytes, found $actualFileSize"
                    )
                }

                val header = EncryptedFileHeader(
                    version = version,
                    flags = flags,
                    chunkSize = chunkSize,
                    fileId = fileId,
                    baseNonce = baseNonce,
                    plaintextSize = plaintextSize
                )
                return ChunkedFileReader(channel = channel, header = header, fileKey = derivedKey)
            } catch (t: Throwable) {
                CryptoBytes.wipe(fileKey)
                channel.close()
                throw t
            }
        }

        private fun readFullyAt(channel: FileChannel, fileOffset: Long, dest: ByteArray): Int {
            val buffer = ByteBuffer.wrap(dest)
            var total = 0
            while (buffer.hasRemaining()) {
                val read = channel.read(buffer, fileOffset + total.toLong())
                if (read == -1) break
                total += read
            }
            return total
        }
    }
}
