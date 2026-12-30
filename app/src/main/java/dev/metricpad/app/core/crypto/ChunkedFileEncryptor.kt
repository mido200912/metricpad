package dev.metricpad.app.core.crypto

import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption
import java.security.MessageDigest

/**
 * Outcome metadata returned after streaming encryption completes.
 */
data class EncryptionResult(
    val fileId: ByteArray,
    val plaintextSize: Long,
    val encryptedSize: Long,
    val chunkCount: Long,
    val plaintextSha256: ByteArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is EncryptionResult) return false
        return plaintextSize == other.plaintextSize &&
            encryptedSize == other.encryptedSize &&
            chunkCount == other.chunkCount &&
            fileId.contentEquals(other.fileId) &&
            plaintextSha256.contentEquals(other.plaintextSha256)
    }

    override fun hashCode(): Int {
        var result = fileId.contentHashCode()
        result = 31 * result + plaintextSize.hashCode()
        result = 31 * result + encryptedSize.hashCode()
        result = 31 * result + chunkCount.hashCode()
        result = 31 * result + plaintextSha256.contentHashCode()
        return result
    }

    override fun toString(): String =
        "EncryptionResult(plaintextSize=$plaintextSize, encryptedSize=$encryptedSize, chunkCount=$chunkCount)"
}

/**
 * Streaming authenticated file encryptor using fixed-size AES-256-GCM chunks.
 * Memory usage stays bounded at O(chunkSize) regardless of input file size (supports multi-GB videos).
 */
object ChunkedFileEncryptor {

    fun encryptStream(
        input: InputStream,
        outputFile: File,
        dek: ByteArray,
        chunkSize: Int = ChunkedFileFormat.DEFAULT_CHUNK_SIZE,
        fileId: ByteArray = CryptoBytes.randomBytes(ChunkedFileFormat.FILE_ID_SIZE),
        onProgress: ((bytesProcessed: Long) -> Unit)? = null
    ): EncryptionResult {
        ChunkedFileFormat.validateChunkSize(chunkSize)
        require(dek.size == VaultKeyManager.DEK_BYTES) { "DEK must be 32 bytes" }
        require(fileId.size == ChunkedFileFormat.FILE_ID_SIZE) { "fileId must be 16 bytes" }

        val baseNonce = CryptoBytes.randomBytes(ChunkedFileFormat.BASE_NONCE_SIZE)
        val fileKey = ChunkedFileFormat.deriveFileKey(dek = dek, fileId = fileId)
        val sha256 = MessageDigest.getInstance("SHA-256")

        // Double-buffering lets us detect the exact final chunk even on streams with unknown length.
        var currentBuf = ByteArray(chunkSize)
        var nextBuf = ByteArray(chunkSize)

        outputFile.parentFile?.mkdirs()
        var succeeded = false
        try {
            FileChannel.open(
                outputFile.toPath(),
                StandardOpenOption.CREATE,
                StandardOpenOption.TRUNCATE_EXISTING,
                StandardOpenOption.WRITE
            ).use { channel ->
                // Reserve space for the 64-byte header; written last once exact plaintextSize is known.
                writeFully(channel, ByteBuffer.allocate(ChunkedFileFormat.HEADER_SIZE))

                var currentLen = readFullyUpTo(input, currentBuf)
                var nextLen = if (currentLen > 0) readFullyUpTo(input, nextBuf) else 0

                var chunkIndex = 0L
                var totalPlaintext = 0L

                while (currentLen > 0) {
                    val isFinal = (nextLen == 0)
                    val plaintextSlice = if (currentLen == currentBuf.size) {
                        currentBuf
                    } else {
                        currentBuf.copyOf(currentLen)
                    }

                    try {
                        sha256.update(plaintextSlice)
                        val chunkNonce = ChunkedFileFormat.deriveChunkNonce(baseNonce, chunkIndex)
                        val chunkAad = ChunkedFileFormat.buildChunkAad(fileId, chunkIndex, isFinal)
                        val sealed = AeadCipher.seal(
                            key = fileKey,
                            plaintext = plaintextSlice,
                            aad = chunkAad,
                            iv = chunkNonce
                        )

                        writeFully(channel, ByteBuffer.wrap(sealed.ciphertext))
                        writeFully(channel, ByteBuffer.wrap(sealed.authTag))

                        totalPlaintext += currentLen.toLong()
                        chunkIndex += 1L
                        onProgress?.invoke(totalPlaintext)
                    } finally {
                        if (plaintextSlice !== currentBuf) {
                            CryptoBytes.wipe(plaintextSlice)
                        }
                    }

                    if (isFinal) {
                        break
                    }

                    val swap = currentBuf
                    currentBuf = nextBuf
                    nextBuf = swap
                    currentLen = nextLen
                    nextLen = readFullyUpTo(input, nextBuf)
                }

                // Construct and authenticate the 64-byte header at offset 0.
                val headerPrefix = ChunkedFileFormat.encodeHeaderPrefix(chunkSize, fileId, baseNonce)
                val encodedPlaintextSize = ChunkedFileFormat.encodeLongBe(totalPlaintext)
                val headerNonce = ChunkedFileFormat.deriveHeaderNonce(baseNonce)
                val sealedHeaderSize = AeadCipher.seal(
                    key = fileKey,
                    plaintext = encodedPlaintextSize,
                    aad = headerPrefix,
                    iv = headerNonce
                )

                val fullHeader = ByteBuffer.allocate(ChunkedFileFormat.HEADER_SIZE)
                    .put(headerPrefix)
                    .put(sealedHeaderSize.ciphertext)
                    .put(sealedHeaderSize.authTag)
                fullHeader.flip()

                channel.position(0L)
                writeFully(channel, fullHeader)
                channel.force(true)

                val encryptedSize = channel.size()
                succeeded = true
                return EncryptionResult(
                    fileId = fileId.copyOf(),
                    plaintextSize = totalPlaintext,
                    encryptedSize = encryptedSize,
                    chunkCount = chunkIndex,
                    plaintextSha256 = sha256.digest()
                )
            }
        } catch (t: Throwable) {
            if (!succeeded) {
                outputFile.delete()
            }
            throw t
        } finally {
            CryptoBytes.wipe(fileKey)
            CryptoBytes.wipe(currentBuf)
            CryptoBytes.wipe(nextBuf)
        }
    }

    fun encryptBytes(
        plaintext: ByteArray,
        outputFile: File,
        dek: ByteArray,
        chunkSize: Int = ChunkedFileFormat.DEFAULT_CHUNK_SIZE,
        fileId: ByteArray = CryptoBytes.randomBytes(ChunkedFileFormat.FILE_ID_SIZE)
    ): EncryptionResult = ByteArrayInputStream(plaintext).use { input ->
        encryptStream(
            input = input,
            outputFile = outputFile,
            dek = dek,
            chunkSize = chunkSize,
            fileId = fileId
        )
    }

    /**
     * Loops InputStream.read until [buffer] is full or EOF is reached.
     * SAF and pipe streams frequently return short reads before EOF.
     */
    private fun readFullyUpTo(input: InputStream, buffer: ByteArray): Int {
        var total = 0
        while (total < buffer.size) {
            val read = input.read(buffer, total, buffer.size - total)
            if (read == -1) break
            total += read
        }
        return total
    }

    private fun writeFully(channel: FileChannel, buffer: ByteBuffer) {
        while (buffer.hasRemaining()) {
            channel.write(buffer)
        }
    }
}
