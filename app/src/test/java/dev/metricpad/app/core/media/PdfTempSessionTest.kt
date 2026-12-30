package dev.metricpad.app.core.media

import dev.metricpad.app.core.crypto.ChunkedFileEncryptor
import dev.metricpad.app.core.crypto.KeyDerivation
import dev.metricpad.app.core.storage.InMemoryVaultStoreGateway
import dev.metricpad.app.core.storage.VaultFileStore
import dev.metricpad.app.core.storage.VaultSessionManager
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.UUID
import kotlin.random.Random

class PdfTempSessionTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun tempPdfHandle_writesOnlyUnderNoBackupTmp_andDeletesOnCloseAndOnVaultLock() = runBlocking {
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

        assertTrue(session.createPrimaryVault("5555".toCharArray()).isSuccess)
        assertTrue(session.unlock("5555".toCharArray()))

        val pdfBytes = "%PDF-1.4\n".toByteArray() + Random(77).nextBytes(80_000)
        val contentUuid = UUID.randomUUID().toString()
        session.withActiveDek { _, dek ->
            ChunkedFileEncryptor.encryptBytes(pdfBytes, fileStore.finalFile(contentUuid), dek)
        }

        // Case 1: Explicit close() wipes and removes temp file completely
        val handle1 = TempPdfFileHandle.open(contentUuid, fileStore, session)
        val tempFile1 = handle1.tempFile
        assertTrue(tempFile1.exists())
        assertEquals(fileStore.tempDir.canonicalPath, tempFile1.parentFile?.canonicalPath)
        assertTrue("cacheDir must remain untouched", cacheDir.listFiles().orEmpty().isEmpty())
        assertArrayEquals(pdfBytes, tempFile1.readBytes())

        handle1.close()
        assertTrue(handle1.isClosed())
        assertFalse("Temp PDF must be deleted on close()", tempFile1.exists())

        // Case 2: VaultSessionManager.lock() automatically wipes and removes temp file even without explicit close()
        val handle2 = TempPdfFileHandle.open(contentUuid, fileStore, session)
        val tempFile2 = handle2.tempFile
        assertTrue(tempFile2.exists())

        session.lock()
        assertTrue(handle2.isClosed())
        assertFalse("Temp PDF must be deleted immediately when vault locks", tempFile2.exists())
        assertTrue(fileStore.tempDir.listFiles().orEmpty().isEmpty())
    }
}
