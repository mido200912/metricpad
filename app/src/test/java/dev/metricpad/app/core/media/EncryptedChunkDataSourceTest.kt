package dev.metricpad.app.core.media

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import dev.metricpad.app.core.crypto.ChunkedFileEncryptor
import dev.metricpad.app.core.crypto.ChunkedFileFormat
import dev.metricpad.app.core.crypto.CryptoBytes
import dev.metricpad.app.core.crypto.KeyDerivation
import dev.metricpad.app.core.storage.InMemoryVaultStoreGateway
import dev.metricpad.app.core.storage.ItemMeta
import dev.metricpad.app.core.storage.MediaKind
import dev.metricpad.app.core.storage.VaultFileStore
import dev.metricpad.app.core.storage.VaultSessionManager
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.UUID
import kotlin.random.Random

@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class EncryptedChunkDataSourceTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private data class MediaFixture(
        val fileStore: VaultFileStore,
        val session: VaultSessionManager,
        val itemId: String,
        val plaintext: ByteArray
    )

    private fun setupEncryptedMedia(sizeBytes: Int = 350_000): MediaFixture = runBlocking {
        val store = InMemoryVaultStoreGateway()
        val filesDir = tempFolder.newFolder("files_${UUID.randomUUID()}")
        val noBackupDir = tempFolder.newFolder("nobackup_${UUID.randomUUID()}")
        val cacheDir = tempFolder.newFolder("cache_${UUID.randomUUID()}")
        val fileStore = VaultFileStore(filesDir, noBackupDir, cacheDir).apply { ensureDirs() }
        val session = VaultSessionManager(
            store = store,
            fileStore = fileStore,
            kdfIterations = KeyDerivation.MIN_ITERATIONS
        )
        assertTrue(session.createPrimaryVault("1357".toCharArray()).isSuccess)
        assertTrue(session.unlock("1357".toCharArray()))

        val plaintext = Random(202603).nextBytes(sizeBytes)
        val contentUuid = UUID.randomUUID().toString()
        val itemId = UUID.randomUUID().toString()

        val encResult = session.withActiveDek { _, dek ->
            ChunkedFileEncryptor.encryptBytes(
                plaintext = plaintext,
                outputFile = fileStore.finalFile(contentUuid),
                dek = dek
            )
        }!!

        session.commitImportedItem(
            itemId = itemId,
            meta = ItemMeta(
                originalName = "clip.mp4",
                mimeType = "video/mp4",
                mediaKind = MediaKind.VIDEO,
                sizeBytes = encResult.plaintextSize,
                createdAt = 1000L,
                importedAt = 2000L,
                sha256Hex = CryptoBytes.toHex(encResult.plaintextSha256),
                contentFileUuid = contentUuid
            )
        )
        MediaFixture(fileStore, session, itemId, plaintext)
    }

    @Test
    fun fullSequentialRead_matchesPlaintextAcrossMultipleChunksAndLeavesZeroTempFiles() {
        val fixture = setupEncryptedMedia(350_000) // > 5 x 64 KiB chunks
        val dataSource = EncryptedChunkDataSource(fixture.fileStore, fixture.session)
        val uri = VaultMediaUri.buildUri(fixture.itemId)

        val out = ByteArrayOutputStream()
        try {
            val length = dataSource.open(DataSpec(uri))
            assertEquals(fixture.plaintext.size.toLong(), length)

            // Odd buffer size exercises repeated mid-chunk & cross-chunk boundary transitions.
            val buf = ByteArray(4_099)
            while (true) {
                val read = dataSource.read(buf, 0, buf.size)
                if (read == C.RESULT_END_OF_INPUT) break
                assertTrue(read > 0)
                out.write(buf, 0, read)
            }
        } finally {
            dataSource.close()
        }

        assertArrayEquals(fixture.plaintext, out.toByteArray())
        assertTrue("Active chunk buffer must be cleared on close()", dataSource.isChunkBufferCleared())
        assertTrue(
            "Zero temp files may be created during Media3 playback",
            fixture.fileStore.tempDir.listFiles().orEmpty().isEmpty()
        )
    }

    @Test
    fun randomAccessSeeks_andBoundedSlicesAcrossChunkBoundaries_matchByteForByte() {
        val fixture = setupEncryptedMedia(350_000)
        val uri = VaultMediaUri.buildUri(fixture.itemId)
        val chunk = ChunkedFileFormat.DEFAULT_CHUNK_SIZE // 65,536

        val testCases = listOf(
            0L to C.LENGTH_UNSET.toLong(),         // start of stream
            12_345L to 25_000L,                    // mid first chunk
            chunk.toLong() to 10_000L,             // exact chunk boundary 65536
            (chunk - 36).toLong() to 70_000L,      // straddles chunks 0 -> 1 -> 2
            335_000L to C.LENGTH_UNSET.toLong()    // mid final chunk to EOF
        )

        for ((position, reqLen) in testCases) {
            val dataSource = EncryptedChunkDataSource(fixture.fileStore, fixture.session)
            try {
                val spec = DataSpec.Builder()
                    .setUri(uri)
                    .setPosition(position)
                    .setLength(reqLen)
                    .build()

                val expectedCount = if (reqLen == C.LENGTH_UNSET.toLong()) {
                    fixture.plaintext.size - position.toInt()
                } else {
                    minOf(reqLen.toInt(), fixture.plaintext.size - position.toInt())
                }

                val openedLen = dataSource.open(spec)
                assertEquals("Opened length mismatch at pos=$position", expectedCount.toLong(), openedLen)

                val out = ByteArrayOutputStream()
                val buf = ByteArray(16_384)
                while (true) {
                    val read = dataSource.read(buf, 0, buf.size)
                    if (read == C.RESULT_END_OF_INPUT) break
                    out.write(buf, 0, read)
                }

                val expectedSlice = fixture.plaintext.copyOfRange(position.toInt(), position.toInt() + expectedCount)
                assertArrayEquals("Byte mismatch at pos=$position len=$reqLen", expectedSlice, out.toByteArray())
            } finally {
                dataSource.close()
                assertTrue(dataSource.isChunkBufferCleared())
            }
        }
    }

    @Test
    fun open_outOfRangePosition_throwsReadPositionOutOfRangeException() {
        val fixture = setupEncryptedMedia(10_000)
        val dataSource = EncryptedChunkDataSource(fixture.fileStore, fixture.session)
        val spec = DataSpec.Builder()
            .setUri(VaultMediaUri.buildUri(fixture.itemId))
            .setPosition(10_001L)
            .build()

        try {
            dataSource.open(spec)
            fail("Expected DataSourceException for out-of-range seek position")
        } catch (e: DataSourceException) {
            assertEquals(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE, e.reason)
        } finally {
            dataSource.close()
        }
    }

    @Test
    fun open_whenSessionLockedOrCrossSlot_failsImmediatelyWithoutDecrypting() = runBlocking {
        val fixture = setupEncryptedMedia(8_192)
        assertTrue(fixture.session.createSecondaryVault("2468".toCharArray()).isSuccess)

        // Case 1: Vault is locked
        fixture.session.lock()
        val dsLocked = EncryptedChunkDataSource(fixture.fileStore, fixture.session)
        try {
            dsLocked.open(DataSpec(VaultMediaUri.buildUri(fixture.itemId)))
            fail("Expected IOException when vault is locked")
        } catch (_: IOException) {
            // Expected
        } finally {
            dsLocked.close()
        }

        // Case 2: Secondary (decoy) slot is unlocked -> must reject primary slot's itemId
        assertTrue(fixture.session.unlock("2468".toCharArray()))
        val dsDecoy = EncryptedChunkDataSource(fixture.fileStore, fixture.session)
        try {
            dsDecoy.open(DataSpec(VaultMediaUri.buildUri(fixture.itemId)))
            fail("Expected IOException when requesting primary item while decoy slot is unlocked")
        } catch (_: IOException) {
            // Expected
        } finally {
            dsDecoy.close()
        }
    }
}
