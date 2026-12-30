package dev.metricpad.app.core.backup

import dev.metricpad.app.core.crypto.AeadCipher
import dev.metricpad.app.core.crypto.ChunkedFileFormat
import dev.metricpad.app.core.crypto.CryptoBytes
import dev.metricpad.app.core.crypto.InvalidFormatException
import dev.metricpad.app.core.crypto.KeyDerivation
import dev.metricpad.app.core.crypto.TruncatedDataException
import dev.metricpad.app.core.storage.FolderMeta
import dev.metricpad.app.core.storage.ItemMeta
import dev.metricpad.app.core.storage.NoteMeta
import kotlinx.serialization.Serializable
import java.io.Closeable
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

/**
 * Self-contained streaming binary archive format (`.mpbak`) for encrypted offline vault backups.
 *
 * Wire layout:
 * - Fixed 62-byte unencrypted preamble (bound as AAD on every encrypted chunk):
 *     [0..5]   Magic "MPBAK1" (6B)
 *     [6..7]   Format version = 1 (uint16 BE)
 *     [8..9]   KDF algorithm ID = 1 (PBKDF2WithHmacSHA256, uint16 BE)
 *     [10..13] KDF iterations (int32 BE, >= 210,000 in production)
 *     [14..45] Random 32-byte KDF salt
 *     [46..57] Random 12-byte base nonce
 *     [58..61] Chunk plaintext size in bytes (int32 BE, default 65536)
 * - Followed by sequential AES-256-GCM chunks until an authenticated `isFinalFlag == 1` chunk:
 *     [0..3]         Plaintext length `pLen` (int32 BE, 0..chunkSize)
 *     [4]            `isFinalFlag` (0 or 1)
 *     [5..5+pLen-1]  Ciphertext
 *     [last 16B]     GCM auth tag (nonce = baseNonce XOR chunkIndex_BE64;
 *                    AAD = preambleBytes || chunkIndex_BE64 || isFinalFlag || pLen_BE32)
 * - Logical decrypted byte stream contains length-prefixed records:
 *     `RECORD_MANIFEST (0x01)`, `RECORD_FILE_BLOB (0x02)`, `RECORD_THUMB_BLOB (0x03)`, `RECORD_EOF (0xFF)`.
 */
object BackupFormat {
    val MAGIC: ByteArray = "MPBAK1".toByteArray(Charsets.US_ASCII)
    const val FORMAT_VERSION: Int = 1
    const val KDF_ALG_PBKDF2_SHA256: Int = 1
    const val PREAMBLE_SIZE: Int = 6 + 2 + 2 + 4 + KeyDerivation.SALT_BYTES + AeadCipher.IV_BYTES + 4 // 62B
    const val DEFAULT_CHUNK_SIZE: Int = 64 * 1024 // 64 KiB
    const val MIN_CHUNK_SIZE: Int = 4 * 1024
    const val MAX_CHUNK_SIZE: Int = 1024 * 1024

    const val RECORD_MANIFEST: Byte = 0x01
    const val RECORD_FILE_BLOB: Byte = 0x02
    const val RECORD_THUMB_BLOB: Byte = 0x03
    const val RECORD_EOF: Byte = 0xFF.toByte()

    const val MAX_MANIFEST_BYTES: Int = 16 * 1024 * 1024 // 16 MiB guard

    data class Preamble(
        val version: Int = FORMAT_VERSION,
        val kdfAlgId: Int = KDF_ALG_PBKDF2_SHA256,
        val iterations: Int,
        val salt: ByteArray,
        val baseNonce: ByteArray,
        val chunkSize: Int = DEFAULT_CHUNK_SIZE
    ) {
        fun encode(): ByteArray {
            require(salt.size == KeyDerivation.SALT_BYTES)
            require(baseNonce.size == AeadCipher.IV_BYTES)
            require(chunkSize in MIN_CHUNK_SIZE..MAX_CHUNK_SIZE)
            return ByteBuffer.allocate(PREAMBLE_SIZE)
                .order(ByteOrder.BIG_ENDIAN)
                .put(MAGIC)
                .putShort(version.toShort())
                .putShort(kdfAlgId.toShort())
                .putInt(iterations)
                .put(salt)
                .put(baseNonce)
                .putInt(chunkSize)
                .array()
        }

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is Preamble) return false
            return version == other.version &&
                kdfAlgId == other.kdfAlgId &&
                iterations == other.iterations &&
                chunkSize == other.chunkSize &&
                salt.contentEquals(other.salt) &&
                baseNonce.contentEquals(other.baseNonce)
        }

        override fun hashCode(): Int {
            var r = version
            r = 31 * r + kdfAlgId
            r = 31 * r + iterations
            r = 31 * r + salt.contentHashCode()
            r = 31 * r + baseNonce.contentHashCode()
            r = 31 * r + chunkSize
            return r
        }

        override fun toString(): String =
            "BackupPreamble(version=$version, iterations=$iterations, chunkSize=$chunkSize)"
    }

    fun decodePreamble(raw: ByteArray): Preamble {
        if (raw.size != PREAMBLE_SIZE) {
            throw TruncatedDataException("Backup preamble truncated: ${raw.size} bytes")
        }
        for (i in MAGIC.indices) {
            if (raw[i] != MAGIC[i]) {
                throw InvalidFormatException("Invalid backup archive header")
            }
        }
        val buf = ByteBuffer.wrap(raw).order(ByteOrder.BIG_ENDIAN)
        buf.position(MAGIC.size)
        val version = buf.short.toInt() and 0xFFFF
        if (version != FORMAT_VERSION) {
            throw InvalidFormatException("Unsupported backup version: $version")
        }
        val kdfAlgId = buf.short.toInt() and 0xFFFF
        if (kdfAlgId != KDF_ALG_PBKDF2_SHA256) {
            throw InvalidFormatException("Unsupported KDF algorithm: $kdfAlgId")
        }
        val iterations = buf.int
        if (iterations < KeyDerivation.MIN_ITERATIONS) {
            throw InvalidFormatException("Unsupported KDF iteration count: $iterations")
        }
        val salt = ByteArray(KeyDerivation.SALT_BYTES).also { buf.get(it) }
        val baseNonce = ByteArray(AeadCipher.IV_BYTES).also { buf.get(it) }
        val chunkSize = buf.int
        if (chunkSize !in MIN_CHUNK_SIZE..MAX_CHUNK_SIZE) {
            throw InvalidFormatException("Unsupported backup chunk size: $chunkSize")
        }
        return Preamble(
            version = version,
            kdfAlgId = kdfAlgId,
            iterations = iterations,
            salt = salt,
            baseNonce = baseNonce,
            chunkSize = chunkSize
        )
    }

    fun buildChunkAad(
        preambleBytes: ByteArray,
        chunkIndex: Long,
        isFinal: Boolean,
        plaintextLen: Int
    ): ByteArray {
        return ByteBuffer.allocate(preambleBytes.size + 8 + 1 + 4)
            .order(ByteOrder.BIG_ENDIAN)
            .put(preambleBytes)
            .putLong(chunkIndex)
            .put(if (isFinal) 1.toByte() else 0.toByte())
            .putInt(plaintextLen)
            .array()
    }

    fun uuidToBytes(uuidString: String): ByteArray {
        val uuid = UUID.fromString(uuidString)
        return ByteBuffer.allocate(16)
            .order(ByteOrder.BIG_ENDIAN)
            .putLong(uuid.mostSignificantBits)
            .putLong(uuid.leastSignificantBits)
            .array()
    }

    fun bytesToUuid(bytes: ByteArray): String {
        require(bytes.size == 16) { "Expected 16 UUID bytes" }
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        val msb = buf.long
        val lsb = buf.long
        return UUID(msb, lsb).toString()
    }

    fun readExact(input: InputStream, dest: ByteArray, offset: Int = 0, length: Int = dest.size) {
        var readTotal = 0
        while (readTotal < length) {
            val n = input.read(dest, offset + readTotal, length - readTotal)
            if (n == -1) {
                throw TruncatedDataException("Unexpected EOF while reading backup stream")
            }
            readTotal += n
        }
    }

    fun readIntBe(input: InputStream): Int {
        val b = ByteArray(4)
        readExact(input, b)
        return ByteBuffer.wrap(b).order(ByteOrder.BIG_ENDIAN).int
    }

    fun readLongBe(input: InputStream): Long {
        val b = ByteArray(8)
        readExact(input, b)
        return ByteBuffer.wrap(b).order(ByteOrder.BIG_ENDIAN).long
    }

    fun writeIntBe(output: OutputStream, value: Int) {
        output.write(ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(value).array())
    }

    fun writeLongBe(output: OutputStream, value: Long) {
        output.write(ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).putLong(value).array())
    }
}

@Serializable
data class BackupFolderEntry(
    val id: String,
    val meta: FolderMeta
)

@Serializable
data class BackupItemEntry(
    val id: String,
    val meta: ItemMeta
)

@Serializable
data class BackupNoteEntry(
    val id: String,
    val meta: NoteMeta
)

@Serializable
data class BackupManifest(
    val schemaVersion: Int = 1,
    val createdAt: Long,
    val folders: List<BackupFolderEntry>,
    val items: List<BackupItemEntry>,
    val notes: List<BackupNoteEntry>
)

/**
 * Bounded-memory (64 KiB) chunked AES-256-GCM OutputStream for `.mpbak` archive generation.
 * Flushes non-final chunks only when new data overflows the buffer; [finish] writes the final
 * authenticated chunk with `isFinalFlag = 1`.
 */
class BackupChunkOutputStream(
    private val rawOut: OutputStream,
    private val preambleBytes: ByteArray,
    private val backupKey: ByteArray,
    private val baseNonce: ByteArray,
    private val chunkSize: Int = BackupFormat.DEFAULT_CHUNK_SIZE,
    private val onChunkWritten: ((rawBytesDelta: Long) -> Unit)? = null
) : OutputStream() {

    private val buffer = ByteArray(chunkSize)
    private var bufferPos = 0
    private var chunkIndex = 0L
    private var finished = false
    private var closed = false

    override fun write(b: Int) {
        check(!finished && !closed) { "Backup stream already finalized" }
        if (bufferPos == chunkSize) {
            flushChunk(isFinal = false)
        }
        buffer[bufferPos++] = b.toByte()
    }

    override fun write(b: ByteArray, off: Int, len: Int) {
        check(!finished && !closed) { "Backup stream already finalized" }
        require(off >= 0 && len >= 0 && off + len <= b.size)
        var srcOffset = off
        var remaining = len
        while (remaining > 0) {
            if (bufferPos == chunkSize) {
                flushChunk(isFinal = false)
            }
            val copy = minOf(remaining, chunkSize - bufferPos)
            System.arraycopy(b, srcOffset, buffer, bufferPos, copy)
            bufferPos += copy
            srcOffset += copy
            remaining -= copy
        }
    }

    fun finish() {
        if (finished) return
        finished = true
        flushChunk(isFinal = true)
        rawOut.flush()
    }

    override fun close() {
        if (closed) return
        closed = true
        CryptoBytes.wipe(buffer)
    }

    private fun flushChunk(isFinal: Boolean) {
        val plainLen = bufferPos
        val plaintextSlice = if (plainLen == buffer.size) buffer else buffer.copyOf(plainLen)
        try {
            val nonce = ChunkedFileFormat.deriveChunkNonce(baseNonce, chunkIndex)
            val aad = BackupFormat.buildChunkAad(preambleBytes, chunkIndex, isFinal, plainLen)
            val sealed = AeadCipher.seal(
                key = backupKey,
                plaintext = plaintextSlice,
                aad = aad,
                iv = nonce
            )
            val header = ByteBuffer.allocate(5)
                .order(ByteOrder.BIG_ENDIAN)
                .putInt(plainLen)
                .put(if (isFinal) 1.toByte() else 0.toByte())
                .array()
            rawOut.write(header)
            rawOut.write(sealed.ciphertext)
            rawOut.write(sealed.authTag)

            chunkIndex += 1L
            bufferPos = 0
            onChunkWritten?.invoke(plainLen.toLong())
        } finally {
            if (plaintextSlice !== buffer) {
                CryptoBytes.wipe(plaintextSlice)
            }
        }
    }
}

/**
 * Bounded-memory (64 KiB) chunked AES-256-GCM InputStream for `.mpbak` archive restoration.
 * Rejects wrong passphrases, chunk reordering, bit flips, truncation before `isFinalFlag == 1`,
 * and trailing unauthenticated bytes after the final chunk.
 */
class BackupChunkInputStream(
    private val rawIn: InputStream,
    private val preambleBytes: ByteArray,
    private val backupKey: ByteArray,
    private val baseNonce: ByteArray,
    private val chunkSize: Int = BackupFormat.DEFAULT_CHUNK_SIZE
) : InputStream(), Closeable {

    private var currentPlaintext: ByteArray = ByteArray(0)
    private var currentOffset: Int = 0
    private var chunkIndex: Long = 0L
    private var seenFinalChunk: Boolean = false
    private var closed: Boolean = false

    override fun read(): Int {
        val one = ByteArray(1)
        val n = read(one, 0, 1)
        return if (n == -1) -1 else (one[0].toInt() and 0xFF)
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        check(!closed) { "BackupChunkInputStream is closed" }
        require(off >= 0 && len >= 0 && off + len <= b.size)
        if (len == 0) return 0

        while (currentOffset >= currentPlaintext.size) {
            if (seenFinalChunk) return -1
            readNextChunk()
        }

        val available = currentPlaintext.size - currentOffset
        val copy = minOf(len, available)
        System.arraycopy(currentPlaintext, currentOffset, b, off, copy)
        currentOffset += copy
        return copy
    }

    /**
     * Ensures the stream has reached an authenticated `isFinalFlag == 1` chunk and contains zero
     * trailing bytes after it.
     */
    fun verifyCleanEof() {
        check(!closed) { "BackupChunkInputStream is closed" }
        while (!seenFinalChunk) {
            if (currentOffset < currentPlaintext.size) {
                throw InvalidFormatException("Unread plaintext remaining before EOF")
            }
            readNextChunk()
            if (currentPlaintext.isNotEmpty()) {
                throw InvalidFormatException("Unexpected data after archive EOF marker")
            }
        }
        val extra = rawIn.read()
        if (extra != -1) {
            throw InvalidFormatException("Trailing unauthenticated bytes after final backup chunk")
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        CryptoBytes.wipe(currentPlaintext)
        currentPlaintext = ByteArray(0)
        currentOffset = 0
    }

    private fun readNextChunk() {
        val header = ByteArray(5)
        try {
            BackupFormat.readExact(rawIn, header)
        } catch (e: TruncatedDataException) {
            throw TruncatedDataException("Backup stream truncated before final authenticated chunk", e)
        }

        val buf = ByteBuffer.wrap(header).order(ByteOrder.BIG_ENDIAN)
        val plainLen = buf.int
        val finalFlag = buf.get().toInt()
        if (plainLen !in 0..chunkSize) {
            throw InvalidFormatException("Invalid backup chunk length: $plainLen")
        }
        if (finalFlag != 0 && finalFlag != 1) {
            throw InvalidFormatException("Invalid backup chunk final flag: $finalFlag")
        }
        val isFinal = (finalFlag == 1)

        val ciphertext = ByteArray(plainLen)
        val authTag = ByteArray(AeadCipher.TAG_BYTES)
        BackupFormat.readExact(rawIn, ciphertext)
        BackupFormat.readExact(rawIn, authTag)

        val nonce = ChunkedFileFormat.deriveChunkNonce(baseNonce, chunkIndex)
        val aad = BackupFormat.buildChunkAad(preambleBytes, chunkIndex, isFinal, plainLen)
        val decrypted = AeadCipher.open(
            key = backupKey,
            iv = nonce,
            ciphertext = ciphertext,
            authTag = authTag,
            aad = aad
        )

        CryptoBytes.wipe(currentPlaintext)
        currentPlaintext = decrypted
        currentOffset = 0
        chunkIndex += 1L
        if (isFinal) {
            seenFinalChunk = true
        }
    }
}

/**
 * Wraps an [InputStream] to expose exactly [limitBytes] bytes without closing the underlying stream.
 */
internal class BoundedRecordInputStream(
    private val delegate: InputStream,
    limitBytes: Long
) : InputStream() {
    private var remaining = limitBytes

    override fun read(): Int {
        if (remaining <= 0L) return -1
        val v = delegate.read()
        if (v == -1) throw EOFException("Backup record ended prematurely")
        remaining -= 1L
        return v
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (remaining <= 0L) return -1
        val toRead = minOf(len.toLong(), remaining).toInt()
        val n = delegate.read(b, off, toRead)
        if (n == -1) throw EOFException("Backup record ended prematurely")
        remaining -= n.toLong()
        return n
    }

    fun drainRemaining() {
        val scratch = ByteArray(16 * 1024)
        try {
            while (remaining > 0L) {
                val n = read(scratch, 0, minOf(scratch.size.toLong(), remaining).toInt())
                if (n <= 0) break
            }
        } finally {
            CryptoBytes.wipe(scratch)
        }
    }
}
