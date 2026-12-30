package dev.metricpad.app.core.crypto

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile
import kotlin.random.Random

class ChunkedFileCryptoTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun roundTrip_emptySingleBoundaryAndMultiChunkFiles() {
        val dek = CryptoBytes.randomBytes(32)
        val chunkSize = 4 * 1024 // 4 KiB to exercise many chunk boundaries cleanly
        val sizes = listOf(0, 1, 17, chunkSize - 1, chunkSize, chunkSize + 1, chunkSize * 5 + 333)
        val rng = Random(12345L)

        for (size in sizes) {
            val plaintext = rng.nextBytes(size)
            val encryptedFile = tempFolder.newFile("file_$size.bin")

            val result = ChunkedFileEncryptor.encryptBytes(
                plaintext = plaintext,
                outputFile = encryptedFile,
                dek = dek,
                chunkSize = chunkSize
            )

            assertEquals(size.toLong(), result.plaintextSize)
            assertEquals(
                ChunkedFileFormat.expectedEncryptedSize(size.toLong(), chunkSize),
                result.encryptedSize
            )
            assertArrayEquals(CryptoBytes.sha256(plaintext), result.plaintextSha256)

            ChunkedFileReader.open(encryptedFile, dek).use { reader ->
                assertEquals(size.toLong(), reader.plaintextSize)
                assertEquals(chunkSize, reader.chunkSize)

                val out = ByteArrayOutputStream()
                val decryptedSha = reader.decryptAll(out)
                assertArrayEquals(plaintext, out.toByteArray())
                assertArrayEquals(result.plaintextSha256, decryptedSha)
                assertArrayEquals(result.plaintextSha256, reader.verifyIntegrity())
            }
        }
    }

    @Test
    fun roundTrip_handlesShortReadsFromFragmentedStream() {
        val dek = CryptoBytes.randomBytes(32)
        val plaintext = Random(99L).nextBytes(ChunkedFileFormat.DEFAULT_CHUNK_SIZE * 2 + 12345)
        val encryptedFile = tempFolder.newFile("fragmented.bin")

        // Simulate an SAF InputStream that yields at most 19 bytes per read() call.
        val trickleStream = object : InputStream() {
            private val delegate = ByteArrayInputStream(plaintext)
            override fun read(): Int = delegate.read()
            override fun read(b: ByteArray, off: Int, len: Int): Int =
                delegate.read(b, off, minOf(len, 19))
        }

        val encResult = trickleStream.use {
            ChunkedFileEncryptor.encryptStream(input = it, outputFile = encryptedFile, dek = dek)
        }
        assertEquals(3L, encResult.chunkCount)

        ChunkedFileReader.open(encryptedFile, dek).use { reader ->
            val decrypted = reader.decryptToBytes()
            assertArrayEquals(plaintext, decrypted)
        }
    }

    @Test
    fun randomAccessSeek_readsAccuratelyAcrossChunkBoundaries() {
        val dek = CryptoBytes.randomBytes(32)
        val chunkSize = 4 * 1024
        val plaintext = Random(777L).nextBytes(chunkSize * 8 + 1500) // ~34 KiB across 9 chunks
        val encryptedFile = tempFolder.newFile("seekable.bin")

        ChunkedFileEncryptor.encryptBytes(
            plaintext = plaintext,
            outputFile = encryptedFile,
            dek = dek,
            chunkSize = chunkSize
        )

        ChunkedFileReader.open(encryptedFile, dek).use { reader ->
            // Explicit boundary edge cases: exact boundary straddles, tail, EOF, zero length.
            val edgeRanges = listOf(
                0 to 1,
                chunkSize - 1 to 2,              // straddles chunk 0 -> 1
                chunkSize - 50 to chunkSize + 100, // spans chunks 0, 1, 2
                chunkSize * 4 to chunkSize * 2,  // exact 2-chunk window
                plaintext.size - 1 to 1,         // final byte
                plaintext.size - 20 to 100       // request past EOF clamps cleanly
            )

            for ((pos, reqLen) in edgeRanges) {
                val buf = ByteArray(reqLen)
                val read = reader.readAt(pos.toLong(), buf, 0, reqLen)
                val expectedLen = minOf(reqLen, plaintext.size - pos)
                assertEquals("Read length mismatch at pos=$pos", expectedLen, read)
                assertArrayEquals(
                    "Byte mismatch at pos=$pos",
                    plaintext.copyOfRange(pos, pos + expectedLen),
                    buf.copyOfRange(0, read)
                )
            }

            // EOF and zero-length reads
            assertEquals(-1, reader.readAt(plaintext.size.toLong(), ByteArray(16)))
            assertEquals(-1, reader.readAt(plaintext.size.toLong() + 500L, ByteArray(16)))
            assertEquals(0, reader.readAt(100L, ByteArray(16), 0, 0))

            // 150 randomized seeks jumping forwards and backwards across chunks
            val seekRng = Random(2026L)
            repeat(150) {
                val pos = seekRng.nextInt(0, plaintext.size)
                val reqLen = seekRng.nextInt(1, chunkSize * 3)
                val destOffset = seekRng.nextInt(0, 16)
                val buf = ByteArray(destOffset + reqLen + 8)
                val read = reader.readAt(pos.toLong(), buf, destOffset, reqLen)
                val expectedLen = minOf(reqLen, plaintext.size - pos)
                assertEquals(expectedLen, read)
                assertArrayEquals(
                    plaintext.copyOfRange(pos, pos + expectedLen),
                    buf.copyOfRange(destOffset, destOffset + read)
                )
            }
        }
    }

    @Test
    fun open_withWrongKey_failsAuthentication() {
        val dekA = CryptoBytes.randomBytes(32)
        val dekB = CryptoBytes.randomBytes(32)
        val file = tempFolder.newFile("wrong_key.bin")
        ChunkedFileEncryptor.encryptBytes(Random(1).nextBytes(10_000), file, dekA)

        try {
            ChunkedFileReader.open(file, dekB).use { }
            fail("Expected AuthenticationFailedException for wrong DEK")
        } catch (_: AuthenticationFailedException) {
            // Expected
        }
    }

    @Test
    fun tampering_chunkReorder_isDetected() {
        val dek = CryptoBytes.randomBytes(32)
        val chunkSize = 4 * 1024
        val plaintext = Random(42).nextBytes(chunkSize * 3) // 3 full chunks
        val file = tempFolder.newFile("reorder.bin")
        ChunkedFileEncryptor.encryptBytes(plaintext, file, dek, chunkSize = chunkSize)

        // Swap chunk 0 and chunk 1 bytes on disk.
        val storedChunkLen = chunkSize + ChunkedFileFormat.GCM_TAG_SIZE
        val offset0 = ChunkedFileFormat.chunkFileOffset(0L, chunkSize)
        val offset1 = ChunkedFileFormat.chunkFileOffset(1L, chunkSize)
        RandomAccessFile(file, "rw").use { raf ->
            val c0 = ByteArray(storedChunkLen)
            val c1 = ByteArray(storedChunkLen)
            raf.seek(offset0)
            raf.readFully(c0)
            raf.seek(offset1)
            raf.readFully(c1)

            raf.seek(offset0)
            raf.write(c1)
            raf.seek(offset1)
            raf.write(c0)
        }

        ChunkedFileReader.open(file, dek).use { reader ->
            try {
                reader.readAt(0L, ByteArray(16))
                fail("Expected AuthenticationFailedException after chunk swap")
            } catch (_: AuthenticationFailedException) {
                // Expected
            }
        }
    }

    @Test
    fun tampering_crossFileChunkSpliceUnderSameDek_isDetected() {
        val sharedDek = CryptoBytes.randomBytes(32)
        val chunkSize = 4 * 1024
        val fileA = tempFolder.newFile("splice_a.bin")
        val fileB = tempFolder.newFile("splice_b.bin")
        ChunkedFileEncryptor.encryptBytes(Random(1).nextBytes(chunkSize * 2), fileA, sharedDek, chunkSize)
        ChunkedFileEncryptor.encryptBytes(Random(2).nextBytes(chunkSize * 2), fileB, sharedDek, chunkSize)

        // Splice chunk 0 of fileA into chunk 0 of fileB.
        val storedChunkLen = chunkSize + ChunkedFileFormat.GCM_TAG_SIZE
        val offset0 = ChunkedFileFormat.chunkFileOffset(0L, chunkSize)
        val chunk0FromA = ByteArray(storedChunkLen)
        RandomAccessFile(fileA, "r").use { it.seek(offset0); it.readFully(chunk0FromA) }
        RandomAccessFile(fileB, "rw").use { it.seek(offset0); it.write(chunk0FromA) }

        ChunkedFileReader.open(fileB, sharedDek).use { reader ->
            try {
                reader.verifyIntegrity()
                fail("Expected AuthenticationFailedException after cross-file chunk splice")
            } catch (_: AuthenticationFailedException) {
                // Expected
            }
        }
    }

    @Test
    fun tampering_truncationAndAppending_areDetected() {
        val dek = CryptoBytes.randomBytes(32)
        val chunkSize = 4 * 1024
        val plaintext = Random(55).nextBytes(chunkSize * 3 + 500)
        val original = tempFolder.newFile("trunc_orig.bin")
        ChunkedFileEncryptor.encryptBytes(plaintext, original, dek, chunkSize = chunkSize)
        val rawBytes = original.readBytes()

        // Case 1: Chop off the final chunk completely
        val droppedChunk = tempFolder.newFile("trunc_drop_chunk.bin")
        droppedChunk.writeBytes(rawBytes.copyOf(rawBytes.size - (500 + ChunkedFileFormat.GCM_TAG_SIZE)))
        assertThrowsTruncated(droppedChunk, dek)

        // Case 2: Chop off 1 byte from tail
        val droppedByte = tempFolder.newFile("trunc_1_byte.bin")
        droppedByte.writeBytes(rawBytes.copyOf(rawBytes.size - 1))
        assertThrowsTruncated(droppedByte, dek)

        // Case 3: Truncate header itself
        val shortHeader = tempFolder.newFile("trunc_header.bin")
        shortHeader.writeBytes(rawBytes.copyOf(32))
        assertThrowsTruncated(shortHeader, dek)

        // Case 4: Append 1 trailing garbage byte
        val extended = tempFolder.newFile("extended.bin")
        extended.writeBytes(rawBytes + byteArrayOf(0x42))
        assertThrowsTruncated(extended, dek)
    }

    @Test
    fun tampering_finalChunkAadFlag_blocksForcingNonFinalAsFinal() {
        val fileKey = CryptoBytes.randomBytes(32)
        val fileId = CryptoBytes.randomBytes(16)
        val baseNonce = CryptoBytes.randomBytes(12)
        val nonce = ChunkedFileFormat.deriveChunkNonce(baseNonce, chunkIndex = 1L)

        val nonFinalAad = ChunkedFileFormat.buildChunkAad(fileId, chunkIndex = 1L, isFinalChunk = false)
        val finalAad = ChunkedFileFormat.buildChunkAad(fileId, chunkIndex = 1L, isFinalChunk = true)

        val sealed = AeadCipher.seal(
            key = fileKey,
            plaintext = "chunk-payload".toByteArray(),
            aad = nonFinalAad,
            iv = nonce
        )

        try {
            AeadCipher.open(
                key = fileKey,
                iv = nonce,
                ciphertext = sealed.ciphertext,
                authTag = sealed.authTag,
                aad = finalAad
            )
            fail("Expected AuthenticationFailedException when isFinalChunk AAD flag is flipped")
        } catch (_: AuthenticationFailedException) {
            // Expected
        }
    }

    @Test
    fun tampering_headerAndChunkBitFlips_areDetected() {
        val dek = CryptoBytes.randomBytes(32)
        val chunkSize = 4 * 1024
        val file = tempFolder.newFile("bitflip.bin")
        ChunkedFileEncryptor.encryptBytes(Random(8).nextBytes(chunkSize * 2 + 128), file, dek, chunkSize)
        val original = file.readBytes()

        // Flip bit in header baseNonce (covered by header AAD)
        val mutatedHeader = tempFolder.newFile("bitflip_header.bin")
        mutatedHeader.writeBytes(original.copyOf().apply { this[30] = (this[30].toInt() xor 0x01).toByte() })
        try {
            ChunkedFileReader.open(mutatedHeader, dek).use { }
            fail("Expected AuthenticationFailedException on header mutation")
        } catch (_: AuthenticationFailedException) {
            // Expected
        }

        // Flip bit inside chunk 1 ciphertext
        val mutatedChunk = tempFolder.newFile("bitflip_chunk.bin")
        val chunk1Offset = ChunkedFileFormat.chunkFileOffset(1L, chunkSize).toInt()
        mutatedChunk.writeBytes(
            original.copyOf().apply { this[chunk1Offset + 10] = (this[chunk1Offset + 10].toInt() xor 0x04).toByte() }
        )
        ChunkedFileReader.open(mutatedChunk, dek).use { reader ->
            // Chunk 0 still authenticates cleanly, chunk 1 must fail.
            val buf0 = ByteArray(16)
            assertEquals(16, reader.readAt(0L, buf0))
            try {
                reader.readAt(chunkSize.toLong(), ByteArray(16))
                fail("Expected AuthenticationFailedException on mutated chunk 1")
            } catch (_: AuthenticationFailedException) {
                // Expected
            }
        }
    }

    @Test
    fun nonceDerivation_guaranteesZeroReuseAcrossHeaderAndChunks() {
        val baseNonce = CryptoBytes.randomBytes(ChunkedFileFormat.BASE_NONCE_SIZE)
        val seen = HashSet<String>(10_010)

        val headerHex = CryptoBytes.toHex(ChunkedFileFormat.deriveHeaderNonce(baseNonce))
        assertTrue(seen.add(headerHex))

        // Verify 10,000 sequential chunk indices + high-bit edge indices never collide
        for (i in 0L until 10_000L) {
            val hex = CryptoBytes.toHex(ChunkedFileFormat.deriveChunkNonce(baseNonce, i))
            assertTrue("Nonce collision detected at chunkIndex=$i", seen.add(hex))
        }

        val edgeIndices = listOf(
            0x0000_0000_FFFF_FFFFL,
            0x0000_0001_0000_0000L,
            Int.MAX_VALUE.toLong(),
            Long.MAX_VALUE - 1L,
            Long.MAX_VALUE
        )
        for (idx in edgeIndices) {
            val hex = CryptoBytes.toHex(ChunkedFileFormat.deriveChunkNonce(baseNonce, idx))
            assertTrue("Nonce collision detected at edge chunkIndex=$idx", seen.add(hex))
        }
        assertEquals(1 + 10_000 + edgeIndices.size, seen.size)
    }

    @Test
    fun encryptingIdenticalPlaintextTwice_producesDistinctCiphertextsAndKeys() {
        val dek = CryptoBytes.randomBytes(32)
        val plaintext = "same secret content repeated".toByteArray()
        val file1 = tempFolder.newFile("dup1.bin")
        val file2 = tempFolder.newFile("dup2.bin")

        val r1 = ChunkedFileEncryptor.encryptBytes(plaintext, file1, dek)
        val r2 = ChunkedFileEncryptor.encryptBytes(plaintext, file2, dek)

        assertFalse(r1.fileId.contentEquals(r2.fileId))
        assertFalse(file1.readBytes().contentEquals(file2.readBytes()))

        val k1 = ChunkedFileFormat.deriveFileKey(dek, r1.fileId)
        val k2 = ChunkedFileFormat.deriveFileKey(dek, r2.fileId)
        assertFalse(k1.contentEquals(k2))
        CryptoBytes.wipe(k1)
        CryptoBytes.wipe(k2)
    }

    @Test
    fun readerAfterClose_rejectsReads() {
        val dek = CryptoBytes.randomBytes(32)
        val file = tempFolder.newFile("closed.bin")
        ChunkedFileEncryptor.encryptBytes("hello".toByteArray(), file, dek)

        val reader = ChunkedFileReader.open(file, dek)
        reader.close()
        try {
            reader.readAt(0L, ByteArray(4))
            fail("Expected IllegalStateException when reading closed reader")
        } catch (_: IllegalStateException) {
            // Expected
        }
    }

    private fun assertThrowsTruncated(file: File, dek: ByteArray) {
        try {
            ChunkedFileReader.open(file, dek).use { }
            fail("Expected TruncatedDataException for ${file.name}")
        } catch (_: TruncatedDataException) {
            // Expected
        }
    }
}
