package dev.metricpad.app.core.crypto

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets

/**
 * Binary layout and deterministic nonce/AAD derivations for MetricPad chunked encrypted files.
 *
 * File layout:
 * - Fixed 64-byte authenticated header:
 *     [0..3]   Magic "MPV1" (4B)
 *     [4..5]   Format version = 1 (uint16 BE)
 *     [6..7]   Flags = 0 (uint16 BE)
 *     [8..11]  Plaintext chunk size in bytes (int32 BE, default 65536)
 *     [12..27] Random 16-byte file ID (UUID bytes)
 *     [28..39] Random 12-byte base nonce
 *     [40..47] AES-256-GCM encrypted plaintext total length (int64 BE)
 *     [48..63] 16-byte GCM auth tag over [40..47] with AAD = [0..39]
 * - Followed by N sequential chunks (N = ceil(plaintextSize / chunkSize), 0 when plaintextSize == 0):
 *     Each chunk i has plaintext length pLen(i) and stored ciphertext+tag length pLen(i) + 16.
 *     File offset of chunk i = 64 + i * (chunkSize + 16), allowing O(1) random-access seeking.
 */
object ChunkedFileFormat {
    val MAGIC: ByteArray = byteArrayOf(
        'M'.code.toByte(),
        'P'.code.toByte(),
        'V'.code.toByte(),
        '1'.code.toByte()
    )

    const val VERSION: Short = 1
    const val FLAGS_NONE: Short = 0

    const val HEADER_SIZE = 64
    const val HEADER_AAD_SIZE = 40
    const val PLAINTEXT_SIZE_BYTES = 8
    const val FILE_ID_SIZE = 16
    const val BASE_NONCE_SIZE = 12
    const val GCM_TAG_SIZE = AeadCipher.TAG_BYTES

    const val DEFAULT_CHUNK_SIZE = 64 * 1024 // 64 KiB
    const val MIN_CHUNK_SIZE = 4 * 1024      // 4 KiB
    const val MAX_CHUNK_SIZE = 1024 * 1024   // 1 MiB

    private val FILE_KEY_INFO_PREFIX = "MPV1-FILE-KEY:".toByteArray(StandardCharsets.UTF_8)

    fun validateChunkSize(chunkSize: Int) {
        require(chunkSize in MIN_CHUNK_SIZE..MAX_CHUNK_SIZE) {
            "Chunk size $chunkSize out of supported bounds [$MIN_CHUNK_SIZE, $MAX_CHUNK_SIZE]"
        }
    }

    /**
     * Derives an independent 256-bit per-file AES key via HKDF-Expand-SHA256 from (DEK, fileId).
     */
    fun deriveFileKey(dek: ByteArray, fileId: ByteArray): ByteArray {
        require(dek.size == VaultKeyManager.DEK_BYTES) { "DEK must be 32 bytes" }
        require(fileId.size == FILE_ID_SIZE) { "fileId must be $FILE_ID_SIZE bytes" }

        val info = ByteArray(FILE_KEY_INFO_PREFIX.size + FILE_ID_SIZE)
        System.arraycopy(FILE_KEY_INFO_PREFIX, 0, info, 0, FILE_KEY_INFO_PREFIX.size)
        System.arraycopy(fileId, 0, info, FILE_KEY_INFO_PREFIX.size, FILE_ID_SIZE)
        return CryptoBytes.hkdfExpandSha256(prk = dek, info = info, outputLength = AeadCipher.KEY_BYTES)
    }

    /**
     * Domain-separated 12-byte header nonce: flips all bits in bytes [0..3] of [baseNonce].
     * Data chunks never modify bytes [0..3], guaranteeing header and chunk nonces are strictly disjoint.
     */
    fun deriveHeaderNonce(baseNonce: ByteArray): ByteArray {
        require(baseNonce.size == BASE_NONCE_SIZE) { "baseNonce must be $BASE_NONCE_SIZE bytes" }
        val nonce = baseNonce.copyOf()
        for (i in 0 until 4) {
            nonce[i] = (nonce[i].toInt() xor 0xFF).toByte()
        }
        return nonce
    }

    /**
     * Deterministic 12-byte chunk nonce: XORs big-endian 64-bit [chunkIndex] into bytes [4..11]
     * of [baseNonce], preserving bytes [0..3] for domain separation from the header nonce.
     * Because XOR with distinct 64-bit counters is bijective, no two chunks in a file share a nonce.
     */
    fun deriveChunkNonce(baseNonce: ByteArray, chunkIndex: Long): ByteArray {
        require(baseNonce.size == BASE_NONCE_SIZE) { "baseNonce must be $BASE_NONCE_SIZE bytes" }
        require(chunkIndex >= 0L) { "chunkIndex must be non-negative: $chunkIndex" }

        val nonce = baseNonce.copyOf()
        for (i in 0 until 8) {
            val shift = (7 - i) * 8
            val counterByte = ((chunkIndex ushr shift) and 0xFFL).toInt()
            nonce[4 + i] = (nonce[4 + i].toInt() xor counterByte).toByte()
        }
        return nonce
    }

    /**
     * Fixed 31-byte per-chunk AAD binding {magic, version, fileId, chunkIndex, isFinalChunk}.
     * Prevents cross-file chunk splicing, intra-file chunk reordering, and silent tail truncation.
     */
    fun buildChunkAad(fileId: ByteArray, chunkIndex: Long, isFinalChunk: Boolean): ByteArray {
        require(fileId.size == FILE_ID_SIZE) { "fileId must be $FILE_ID_SIZE bytes" }
        require(chunkIndex >= 0L) { "chunkIndex must be non-negative" }

        return ByteBuffer.allocate(4 + 2 + FILE_ID_SIZE + 8 + 1)
            .order(ByteOrder.BIG_ENDIAN)
            .put(MAGIC)
            .putShort(VERSION)
            .put(fileId)
            .putLong(chunkIndex)
            .put(if (isFinalChunk) 1.toByte() else 0.toByte())
            .array()
    }

    fun chunkCountFor(plaintextSize: Long, chunkSize: Int): Long {
        require(plaintextSize >= 0L) { "plaintextSize must be non-negative" }
        validateChunkSize(chunkSize)
        if (plaintextSize == 0L) return 0L
        return (plaintextSize - 1L) / chunkSize.toLong() + 1L
    }

    fun chunkFileOffset(chunkIndex: Long, chunkSize: Int): Long {
        require(chunkIndex >= 0L) { "chunkIndex must be non-negative" }
        validateChunkSize(chunkSize)
        val storedChunkStride = chunkSize.toLong() + GCM_TAG_SIZE.toLong()
        return HEADER_SIZE.toLong() + Math.multiplyExact(chunkIndex, storedChunkStride)
    }

    fun expectedEncryptedSize(plaintextSize: Long, chunkSize: Int): Long {
        val chunks = chunkCountFor(plaintextSize, chunkSize)
        val tagOverhead = Math.multiplyExact(chunks, GCM_TAG_SIZE.toLong())
        return Math.addExact(HEADER_SIZE.toLong(), Math.addExact(plaintextSize, tagOverhead))
    }

    fun plaintextLengthForChunk(plaintextSize: Long, chunkSize: Int, chunkIndex: Long): Int {
        val count = chunkCountFor(plaintextSize, chunkSize)
        require(chunkIndex in 0 until count) { "chunkIndex $chunkIndex out of range 0..<$count" }
        return if (chunkIndex == count - 1L) {
            val remainder = (plaintextSize % chunkSize.toLong()).toInt()
            if (remainder == 0) chunkSize else remainder
        } else {
            chunkSize
        }
    }

    fun encodeHeaderPrefix(chunkSize: Int, fileId: ByteArray, baseNonce: ByteArray): ByteArray {
        validateChunkSize(chunkSize)
        require(fileId.size == FILE_ID_SIZE)
        require(baseNonce.size == BASE_NONCE_SIZE)

        return ByteBuffer.allocate(HEADER_AAD_SIZE)
            .order(ByteOrder.BIG_ENDIAN)
            .put(MAGIC)
            .putShort(VERSION)
            .putShort(FLAGS_NONE)
            .putInt(chunkSize)
            .put(fileId)
            .put(baseNonce)
            .array()
    }

    fun encodeLongBe(value: Long): ByteArray =
        ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).putLong(value).array()

    fun decodeLongBe(bytes: ByteArray): Long {
        require(bytes.size == 8) { "Expected 8 bytes for big-endian Long" }
        return ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN).long
    }
}

data class EncryptedFileHeader(
    val version: Short,
    val flags: Short,
    val chunkSize: Int,
    val fileId: ByteArray,
    val baseNonce: ByteArray,
    val plaintextSize: Long
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is EncryptedFileHeader) return false
        return version == other.version &&
            flags == other.flags &&
            chunkSize == other.chunkSize &&
            plaintextSize == other.plaintextSize &&
            fileId.contentEquals(other.fileId) &&
            baseNonce.contentEquals(other.baseNonce)
    }

    override fun hashCode(): Int {
        var result = version.toInt()
        result = 31 * result + flags.toInt()
        result = 31 * result + chunkSize
        result = 31 * result + fileId.contentHashCode()
        result = 31 * result + baseNonce.contentHashCode()
        result = 31 * result + plaintextSize.hashCode()
        return result
    }

    override fun toString(): String =
        "EncryptedFileHeader(version=$version, chunkSize=$chunkSize, plaintextSize=$plaintextSize)"
}
