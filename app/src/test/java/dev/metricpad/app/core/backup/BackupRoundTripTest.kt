package dev.metricpad.app.core.backup

import dev.metricpad.app.core.crypto.AuthenticationFailedException
import dev.metricpad.app.core.crypto.ChunkedFileEncryptor
import dev.metricpad.app.core.crypto.ChunkedFileReader
import dev.metricpad.app.core.crypto.CryptoBytes
import dev.metricpad.app.core.crypto.KeyDerivation
import dev.metricpad.app.core.crypto.TruncatedDataException
import dev.metricpad.app.core.storage.InMemoryVaultStoreGateway
import dev.metricpad.app.core.storage.ItemMeta
import dev.metricpad.app.core.storage.MediaKind
import dev.metricpad.app.core.storage.NoteChecklistItem
import dev.metricpad.app.core.storage.NoteMeta
import dev.metricpad.app.core.storage.NoteType
import dev.metricpad.app.core.storage.VaultFileStore
import dev.metricpad.app.core.storage.VaultSessionManager
import dev.metricpad.app.core.storage.VaultSessionState
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.UUID
import kotlin.random.Random

class BackupRoundTripTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun newFixture(): Triple<InMemoryVaultStoreGateway, VaultFileStore, VaultSessionManager> {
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
        return Triple(store, fileStore, session)
    }

    @Test
    fun backupExportAndRestore_fullRoundTripIsolationTamperAndDuplicateHandling() = runTest {
        val (_, srcFileStore, srcSession) = newFixture()
        assertTrue(srcSession.createPrimaryVault("1111".toCharArray()).isSuccess)
        assertTrue(srcSession.unlock("1111".toCharArray()))
        assertTrue(srcSession.createSecondaryVault("2222".toCharArray()).isSuccess)

        // Populate PRIMARY slot with folder, multi-chunk file, thumbnail, and 2 notes (text + checklist)
        val primaryFolder = srcSession.createFolder("Legal Records")
        val filePayload = "UNIQUE_PRIMARY_MARKER_".toByteArray() + Random(42).nextBytes(160_000)
        val thumbPayload = "THUMB_MARKER_".toByteArray() + Random(43).nextBytes(3_000)
        val origContentUuid = UUID.randomUUID().toString()
        val origThumbUuid = UUID.randomUUID().toString()

        val encRes = srcSession.withActiveDek { _, dek ->
            ChunkedFileEncryptor.encryptBytes(thumbPayload, srcFileStore.finalFile(origThumbUuid), dek)
            ChunkedFileEncryptor.encryptBytes(filePayload, srcFileStore.finalFile(origContentUuid), dek)
        }!!

        srcSession.commitImportedItem(
            itemId = UUID.randomUUID().toString(),
            meta = ItemMeta(
                originalName = "passport_scan_2026.jpg",
                mimeType = "image/jpeg",
                mediaKind = MediaKind.PHOTO,
                sizeBytes = encRes.plaintextSize,
                width = 1600,
                height = 1200,
                createdAt = 1000L,
                importedAt = 2000L,
                folderId = primaryFolder.id,
                isFavorite = true,
                sha256Hex = CryptoBytes.toHex(encRes.plaintextSha256),
                contentFileUuid = origContentUuid,
                thumbFileUuid = origThumbUuid
            )
        )

        srcSession.saveNote(
            noteId = null,
            meta = NoteMeta(
                title = "Bank Recovery Phrase",
                noteType = NoteType.TEXT,
                body = "top secret recovery body 9911",
                isPinned = true,
                createdAt = 1000L,
                updatedAt = 2000L
            )
        )
        srcSession.saveNote(
            noteId = null,
            meta = NoteMeta(
                title = "Travel Checklist",
                noteType = NoteType.CHECKLIST,
                checklistItems = listOf(NoteChecklistItem("1", "Pack hardware key", true, 0)),
                createdAt = 1100L,
                updatedAt = 2100L
            )
        )

        // Populate SECONDARY (decoy) slot with decoy data -> MUST NOT appear in primary backup!
        srcSession.lock()
        assertTrue(srcSession.unlock("2222".toCharArray()))
        val decoyUuid = UUID.randomUUID().toString()
        val decoyEnc = srcSession.withActiveDek { _, dek ->
            ChunkedFileEncryptor.encryptBytes("DECOY_ONLY_PAYLOAD".toByteArray(), srcFileStore.finalFile(decoyUuid), dek)
        }!!
        srcSession.commitImportedItem(
            itemId = UUID.randomUUID().toString(),
            meta = ItemMeta(
                originalName = "decoy_recipe.txt",
                mimeType = "text/plain",
                mediaKind = MediaKind.DOCUMENT,
                sizeBytes = decoyEnc.plaintextSize,
                createdAt = 500L,
                importedAt = 600L,
                sha256Hex = CryptoBytes.toHex(decoyEnc.plaintextSha256),
                contentFileUuid = decoyUuid
            )
        )
        srcSession.saveNote(
            noteId = null,
            meta = NoteMeta(
                title = "Decoy Note",
                noteType = NoteType.TEXT,
                body = "decoy body",
                createdAt = 500L,
                updatedAt = 600L
            )
        )

        // Switch back to PRIMARY and export .mpbak
        srcSession.lock()
        assertTrue(srcSession.unlock("1111".toCharArray()))

        val exporter = VaultBackupExporter(
            fileStore = srcFileStore,
            sessionManager = srcSession,
            kdfIterations = KeyDerivation.MIN_ITERATIONS
        )
        val archiveOut = ByteArrayOutputStream()
        val exportSummary = exporter.exportToStream(
            output = archiveOut,
            backupPassphrase = "backup-strong-passphrase".toCharArray()
        )

        assertEquals(1, exportSummary.exportedFolders)
        assertEquals(1, exportSummary.exportedItems)
        assertEquals(2, exportSummary.exportedNotes)

        val archiveBytes = archiveOut.toByteArray()
        val rawArchiveStr = archiveBytes.toString(StandardCharsets.ISO_8859_1)

        // 1. Raw .mpbak bytes must start with MPBAK1 and contain ZERO plaintext secrets
        assertTrue(rawArchiveStr.startsWith("MPBAK1"))
        assertFalse(rawArchiveStr.contains("passport_scan_2026"))
        assertFalse(rawArchiveStr.contains("Legal Records"))
        assertFalse(rawArchiveStr.contains("Bank Recovery Phrase"))
        assertFalse(rawArchiveStr.contains("top secret recovery body"))
        assertFalse(rawArchiveStr.contains("Pack hardware key"))
        assertFalse(rawArchiveStr.contains("UNIQUE_PRIMARY_MARKER_"))
        assertFalse(rawArchiveStr.contains("THUMB_MARKER_"))
        assertFalse(rawArchiveStr.contains("decoy_recipe"))

        // 2. Prepare a fresh destination vault (independent DEK)
        val (dstStore, dstFileStore, dstSession) = newFixture()
        assertTrue(dstSession.createPrimaryVault("7777".toCharArray()).isSuccess)
        assertTrue(dstSession.unlock("7777".toCharArray()))
        val importer = VaultBackupImporter(dstFileStore, dstSession)

        // 3. Wrong backup passphrase fails fast before writing any .bin/.part files or DB rows
        try {
            importer.importFromStream(
                input = ByteArrayInputStream(archiveBytes),
                backupPassphrase = "wrong-backup-pass".toCharArray()
            )
            fail("Expected AuthenticationFailedException on wrong backup passphrase")
        } catch (_: AuthenticationFailedException) {
            // Expected
        }
        assertTrue(dstFileStore.storeDir.listFiles().orEmpty().isEmpty())
        assertTrue(dstStore.rawItemEntities().isEmpty())

        // 4. Bit-flip tampering inside archive ciphertext fails GCM auth and leaves zero .part orphans
        val tampered = archiveBytes.copyOf().apply {
            val idx = size / 2
            this[idx] = (this[idx].toInt() xor 0x40).toByte()
        }
        try {
            importer.importFromStream(
                input = ByteArrayInputStream(tampered),
                backupPassphrase = "backup-strong-passphrase".toCharArray()
            )
            fail("Expected AuthenticationFailedException on tampered archive")
        } catch (_: AuthenticationFailedException) {
            // Expected
        }
        assertTrue("Zero orphan files after tamper rollback", dstFileStore.storeDir.listFiles().orEmpty().isEmpty())
        assertTrue(dstStore.rawItemEntities().isEmpty())

        // 5. Truncated archive fails cleanly and leaves zero .part orphans
        val truncated = archiveBytes.copyOf(archiveBytes.size - 50)
        try {
            importer.importFromStream(
                input = ByteArrayInputStream(truncated),
                backupPassphrase = "backup-strong-passphrase".toCharArray()
            )
            fail("Expected TruncatedDataException on truncated archive")
        } catch (_: TruncatedDataException) {
            // Expected
        }
        assertTrue("Zero orphan files after truncation rollback", dstFileStore.storeDir.listFiles().orEmpty().isEmpty())
        assertTrue(dstStore.rawItemEntities().isEmpty())

        // 6. Clean restore into fresh slot -> folders, multi-chunk file, thumbnail, notes intact & zero decoy rows
        val restore1 = importer.importFromStream(
            input = ByteArrayInputStream(archiveBytes),
            backupPassphrase = "backup-strong-passphrase".toCharArray(),
            duplicatePolicy = DuplicatePolicy.SKIP_DUPLICATES
        )
        assertEquals(1, restore1.restoredFolders)
        assertEquals(1, restore1.restoredItems)
        assertEquals(2, restore1.restoredNotes)
        assertEquals(0, restore1.skippedItems)
        assertEquals(0, restore1.skippedNotes)
        assertEquals(0, restore1.failedItems)

        val dstUnlocked = dstSession.sessionState.value as VaultSessionState.Unlocked
        assertEquals(1, dstUnlocked.folders.size)
        assertEquals("Legal Records", dstUnlocked.folders.first().meta.name)
        assertEquals(1, dstUnlocked.items.size)
        assertEquals(2, dstUnlocked.notes.size)
        assertFalse(dstUnlocked.items.any { it.meta.originalName.contains("decoy") })
        assertFalse(dstUnlocked.notes.any { it.meta.title.contains("Decoy") })

        val restoredItem = dstUnlocked.items.first()
        assertEquals("passport_scan_2026.jpg", restoredItem.meta.originalName)
        assertEquals(dstUnlocked.folders.first().id, restoredItem.meta.folderId)
        assertNotEquals("Restored content UUID must be fresh", origContentUuid, restoredItem.meta.contentFileUuid)
        assertNotNull(restoredItem.meta.thumbFileUuid)
        assertNotEquals("Restored thumb UUID must be fresh", origThumbUuid, restoredItem.meta.thumbFileUuid)

        val restoredFileBytes = dstSession.withActiveDek { _, dek ->
            ChunkedFileReader.open(dstFileStore.finalFile(restoredItem.meta.contentFileUuid), dek).use {
                it.decryptToBytes()
            }
        }
        val restoredThumbBytes = dstSession.withActiveDek { _, dek ->
            ChunkedFileReader.open(dstFileStore.finalFile(restoredItem.meta.thumbFileUuid!!), dek).use {
                it.decryptToBytes()
            }
        }
        assertArrayEquals(filePayload, restoredFileBytes)
        assertArrayEquals(thumbPayload, restoredThumbBytes)

        // 7. Second restore with SKIP_DUPLICATES skips existing items & notes cleanly
        val restore2 = importer.importFromStream(
            input = ByteArrayInputStream(archiveBytes),
            backupPassphrase = "backup-strong-passphrase".toCharArray(),
            duplicatePolicy = DuplicatePolicy.SKIP_DUPLICATES
        )
        assertEquals(0, restore2.restoredFolders)
        assertEquals(0, restore2.restoredItems)
        assertEquals(0, restore2.restoredNotes)
        assertEquals(1, restore2.skippedItems)
        assertEquals(2, restore2.skippedNotes)

        // 8. Third restore with IMPORT_AS_COPIES imports distinct copies
        val restore3 = importer.importFromStream(
            input = ByteArrayInputStream(archiveBytes),
            backupPassphrase = "backup-strong-passphrase".toCharArray(),
            duplicatePolicy = DuplicatePolicy.IMPORT_AS_COPIES
        )
        assertEquals(1, restore3.restoredItems)
        assertEquals(2, restore3.restoredNotes)
        assertEquals(2, (dstSession.sessionState.value as VaultSessionState.Unlocked).items.size)
    }
}
