package dev.metricpad.app.core.media

import dev.metricpad.app.core.crypto.ChunkedFileReader
import dev.metricpad.app.core.crypto.CryptoBytes
import dev.metricpad.app.core.crypto.KeyDerivation
import dev.metricpad.app.core.storage.InMemoryVaultStoreGateway
import dev.metricpad.app.core.storage.MediaKind
import dev.metricpad.app.core.storage.VaultFileStore
import dev.metricpad.app.core.storage.VaultSessionManager
import dev.metricpad.app.core.storage.VaultSessionState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import kotlin.random.Random

class VaultImportEngineTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private suspend fun createUnlockedFixture(): Triple<InMemoryVaultStoreGateway, VaultFileStore, VaultSessionManager> {
        val store = InMemoryVaultStoreGateway()
        val fileStore = VaultFileStore(
            filesDir = tempFolder.newFolder("files_${UUID.randomUUID()}"),
            noBackupFilesDir = tempFolder.newFolder("nobackup_${UUID.randomUUID()}")
        ).apply { ensureDirs() }
        val session = VaultSessionManager(
            store = store,
            fileStore = fileStore,
            kdfIterations = KeyDerivation.MIN_ITERATIONS
        )
        session.createPrimaryVault("2468".toCharArray())
        assertTrue(session.unlock("2468".toCharArray()))
        return Triple(store, fileStore, session)
    }

    @Test
    fun importBatch_encryptsVerifiesSha256AndCommitsContentAndThumbnailAtomically() = runTest {
        val (store, fileStore, session) = createUnlockedFixture()
        val engine = VaultImportEngine(fileStore, session)

        val payload = Random(101).nextBytes(150_000) // Multi-chunk (> 2 x 64 KiB)
        val thumbPayload = Random(202).nextBytes(4_096)
        val expectedSha = CryptoBytes.toHex(CryptoBytes.sha256(payload))

        val reader = object : ImportSourceReader {
            override suspend fun inspect(sourceId: String) = SourceDescriptor(
                sourceId = sourceId,
                displayName = "vacation/photo:01.jpg",
                mimeType = "image/jpeg",
                sizeBytes = payload.size.toLong()
            )

            override fun openInputStream(sourceId: String): InputStream = ByteArrayInputStream(payload)

            override suspend fun extractThumbnailAndMeta(sourceId: String, mediaKind: MediaKind) =
                GeneratedMediaInfo(thumbBytes = thumbPayload.copyOf(), width = 1920, height = 1080)
        }

        val phasesSeen = mutableSetOf<ImportPhase>()
        val summary = engine.importBatch(
            sourceIds = listOf("content://test/1"),
            sourceReader = reader,
            onProgress = { phasesSeen.add(it.phase) }
        )

        assertFalse(summary.cancelled)
        assertEquals(1, summary.succeeded.size)
        assertTrue(summary.failed.isEmpty())
        assertTrue(ImportPhase.ENCRYPTING in phasesSeen)
        assertTrue(ImportPhase.VERIFYING in phasesSeen)
        assertTrue(ImportPhase.SAVING in phasesSeen)

        val state = session.sessionState.value as VaultSessionState.Unlocked
        assertEquals(1, state.items.size)
        val item = state.items.first()
        assertEquals("vacation_photo_01.jpg", item.meta.originalName)
        assertEquals(expectedSha, item.meta.sha256Hex)
        assertEquals(1920, item.meta.width)
        assertEquals(1080, item.meta.height)
        assertNotNull(item.meta.thumbFileUuid)

        // Zero .part staging files left behind; both .bin files exist and decrypt identically
        val storeFiles = fileStore.storeDir.listFiles().orEmpty()
        assertTrue(storeFiles.none { it.name.endsWith(".part") })
        assertEquals(2, storeFiles.count { it.name.endsWith(".bin") })
        assertEquals(1, store.rawItemEntities().size)

        val decrypted = session.withActiveDek { _, dek ->
            ChunkedFileReader.open(fileStore.finalFile(item.meta.contentFileUuid), dek).use {
                it.decryptToBytes()
            }
        }
        assertArrayEquals(payload, decrypted)
    }

    @Test
    fun importBatch_midStreamFailureRollsBackPartFilesAndInsertsZeroRows() = runTest {
        val (store, fileStore, session) = createUnlockedFixture()
        val engine = VaultImportEngine(fileStore, session)

        // Stream fails with IOException after emitting 70 KiB (midway through chunk 2)
        val failingStreamReader = object : ImportSourceReader {
            override suspend fun inspect(sourceId: String) = SourceDescriptor(
                sourceId = sourceId,
                displayName = "broken_video.mp4",
                mimeType = "video/mp4",
                sizeBytes = 200_000L
            )

            override fun openInputStream(sourceId: String): InputStream = object : InputStream() {
                private var remaining = 70_000
                override fun read(): Int {
                    if (remaining <= 0) throw IOException("Simulated read drop")
                    remaining--
                    return 0x2A
                }

                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    if (remaining <= 0) throw IOException("Simulated read drop")
                    val n = minOf(len, remaining, 8192)
                    b.fill(0x2A, off, off + n)
                    remaining -= n
                    return n
                }
            }

            override suspend fun extractThumbnailAndMeta(sourceId: String, mediaKind: MediaKind) =
                GeneratedMediaInfo()
        }

        val summary = engine.importBatch(
            sourceIds = listOf("content://test/broken"),
            sourceReader = failingStreamReader
        )

        assertEquals(0, summary.succeeded.size)
        assertEquals(1, summary.failed.size)
        assertEquals(0, store.rawItemEntities().size)
        assertTrue(fileStore.storeDir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun importBatch_cancellationMidStreamCleansPartFilesAndInsertsZeroRows() = runTest {
        val (store, fileStore, session) = createUnlockedFixture()
        val engine = VaultImportEngine(fileStore, session)
        val payload = Random(303).nextBytes(512 * 1024) // 8 chunks

        val reader = object : ImportSourceReader {
            override suspend fun inspect(sourceId: String) = SourceDescriptor(
                sourceId = sourceId,
                displayName = "large.bin",
                mimeType = "application/octet-stream",
                sizeBytes = payload.size.toLong()
            )

            override fun openInputStream(sourceId: String): InputStream = ByteArrayInputStream(payload)
            override suspend fun extractThumbnailAndMeta(sourceId: String, mediaKind: MediaKind) =
                GeneratedMediaInfo()
        }

        var jobRef: kotlinx.coroutines.Deferred<ImportBatchSummary>? = null
        jobRef = async {
            engine.importBatch(
                sourceIds = listOf("content://test/cancel"),
                sourceReader = reader,
                onProgress = { progress ->
                    if (progress.phase == ImportPhase.ENCRYPTING && progress.bytesProcessed >= 64 * 1024) {
                        jobRef?.cancel()
                    }
                }
            )
        }

        var caughtCancellation = false
        try {
            jobRef.await()
        } catch (_: CancellationException) {
            caughtCancellation = true
        }

        assertTrue("CancellationException must propagate", caughtCancellation)
        assertFalse(engine.isImportActive())
        assertEquals(0, store.rawItemEntities().size)
        assertTrue(
            "All staging .part and .bin files must be cleaned on cancel",
            fileStore.storeDir.listFiles().orEmpty().isEmpty()
        )
    }

    @Test
    fun importBatch_dbInsertFailureRollsBackCommittedBinFiles() = runTest {
        val (store, fileStore, session) = createUnlockedFixture()
        store.failNextItemInsert = true
        val engine = VaultImportEngine(fileStore, session)

        val payload = Random(404).nextBytes(16_384)
        val reader = object : ImportSourceReader {
            override suspend fun inspect(sourceId: String) = SourceDescriptor(
                sourceId = sourceId,
                displayName = "doc.pdf",
                mimeType = "application/pdf",
                sizeBytes = payload.size.toLong()
            )

            override fun openInputStream(sourceId: String): InputStream = ByteArrayInputStream(payload)
            override suspend fun extractThumbnailAndMeta(sourceId: String, mediaKind: MediaKind) =
                GeneratedMediaInfo(thumbBytes = ByteArray(512) { 1 })
        }

        val summary = engine.importBatch(listOf("content://test/dbfail"), reader)
        assertEquals(0, summary.succeeded.size)
        assertEquals(1, summary.failed.size)
        assertEquals(0, store.rawItemEntities().size)
        assertTrue(
            "Committed .bin blobs must be rolled back when DB insert fails",
            fileStore.storeDir.listFiles().orEmpty().isEmpty()
        )
    }
}
