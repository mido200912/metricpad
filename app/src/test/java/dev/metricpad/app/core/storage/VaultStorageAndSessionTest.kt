package dev.metricpad.app.core.storage

import dev.metricpad.app.core.crypto.AuthenticationFailedException
import dev.metricpad.app.core.crypto.CryptoBytes
import dev.metricpad.app.core.crypto.KeyDerivation
import dev.metricpad.app.core.media.BoundedMemoryCache
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.UUID

class VaultStorageAndSessionTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun newFileStore(): VaultFileStore {
        val filesDir = tempFolder.newFolder("files_${UUID.randomUUID()}")
        val noBackupDir = tempFolder.newFolder("nobackup_${UUID.randomUUID()}")
        val cacheDir = tempFolder.newFolder("cache_${UUID.randomUUID()}")
        return VaultFileStore(filesDir, noBackupDir, cacheDir).apply { ensureDirs() }
    }

    @Test
    fun dualVaultIsolation_separatesPrimaryAndSecondarySlotsAndRejectsDuplicates() = runTest {
        val store = InMemoryVaultStoreGateway()
        val fileStore = newFileStore()
        val session = VaultSessionManager(
            store = store,
            fileStore = fileStore,
            kdfIterations = KeyDerivation.MIN_ITERATIONS
        )

        // 1. Create primary vault
        assertTrue(session.createPrimaryVault("1111".toCharArray()).isSuccess)
        assertEquals(VaultSessionState.Locked, session.sessionState.value)

        // Wrong passphrase stays Locked
        assertFalse(session.unlock("9999".toCharArray()))
        assertEquals(VaultSessionState.Locked, session.sessionState.value)

        // Primary unlocks PRIMARY role
        assertTrue(session.unlock("1111".toCharArray()))
        val unlockedPrimary = session.sessionState.value as VaultSessionState.Unlocked
        assertEquals(VaultSlotRole.PRIMARY, unlockedPrimary.role)
        assertFalse(unlockedPrimary.hasSecondarySlot)

        // Add primary folder + item
        val primaryFolder = session.createFolder("Tax Docs")
        val primaryItem = session.commitImportedItem(
            itemId = UUID.randomUUID().toString(),
            meta = sampleItemMeta("passport.jpg", "image/jpeg", primaryFolder.id)
        )

        // Creating secondary vault with duplicate primary passphrase MUST fail
        val dupResult = session.createSecondaryVault("1111".toCharArray())
        assertTrue(dupResult.isFailure)
        assertTrue(dupResult.exceptionOrNull() is DuplicatePassphraseException)

        // Create secondary vault with distinct passphrase
        assertTrue(session.createSecondaryVault("2222".toCharArray()).isSuccess)
        assertTrue((session.sessionState.value as VaultSessionState.Unlocked).hasSecondarySlot)

        // Lock and unlock secondary vault -> must see ZERO primary items/folders & report SECONDARY role
        session.lock()
        assertEquals(VaultSessionState.Locked, session.sessionState.value)

        assertTrue(session.unlock("2222".toCharArray()))
        val unlockedSecondary = session.sessionState.value as VaultSessionState.Unlocked
        assertEquals(VaultSlotRole.SECONDARY, unlockedSecondary.role)
        assertFalse(unlockedSecondary.hasSecondarySlot) // Decoy UI never exposes sibling vault existence
        assertTrue(unlockedSecondary.folders.isEmpty())
        assertTrue(unlockedSecondary.items.isEmpty())

        // Add decoy folder + item
        val decoyFolder = session.createFolder("Recipes")
        val decoyItem = session.commitImportedItem(
            itemId = UUID.randomUUID().toString(),
            meta = sampleItemMeta("pasta.pdf", "application/pdf", decoyFolder.id)
        )

        // Re-unlock primary -> must see ONLY primary data, never decoy data
        session.lock()
        assertTrue(session.unlock("1111".toCharArray()))
        val primaryAgain = session.sessionState.value as VaultSessionState.Unlocked
        assertEquals(VaultSlotRole.PRIMARY, primaryAgain.role)
        assertEquals(listOf(primaryFolder.id), primaryAgain.folders.map { it.id })
        assertEquals(listOf(primaryItem.id), primaryAgain.items.map { it.id })
        assertFalse(primaryAgain.items.any { it.id == decoyItem.id })

        // Verify raw vault_slots rows contain zero plaintext role strings ("PRIMARY" / "SECONDARY" / "decoy")
        for (slotRow in store.rawSlotEntities()) {
            val rawText = (slotRow.headerBlob + slotRow.verifyBlob).toString(StandardCharsets.ISO_8859_1)
            assertFalse(rawText.contains("PRIMARY", ignoreCase = true))
            assertFalse(rawText.contains("SECONDARY", ignoreCase = true))
            assertFalse(rawText.contains("DECOY", ignoreCase = true))
        }
    }

    @Test
    fun encryptedMetadata_hidesPlaintextAndRejectsCrossRecordAndCrossSlotSwaps() {
        val dekA = CryptoBytes.randomBytes(32)
        val dekB = CryptoBytes.randomBytes(32)
        val slotA = UUID.randomUUID().toString()
        val slotB = UUID.randomUUID().toString()
        val item1 = UUID.randomUUID().toString()
        val item2 = UUID.randomUUID().toString()
        val folderId = UUID.randomUUID().toString()

        val meta = ItemMeta(
            originalName = "confidential_contract_2026.pdf",
            mimeType = "application/pdf",
            mediaKind = MediaKind.DOCUMENT,
            sizeBytes = 98_765L,
            createdAt = 1_700_000_000_000L,
            importedAt = 1_700_000_001_000L,
            folderId = folderId,
            isFavorite = true,
            sha256Hex = "a1b2c3d4e5f60718293a4b5c6d7e8f90a1b2c3d4e5f60718293a4b5c6d7e8f90",
            contentFileUuid = UUID.randomUUID().toString(),
            thumbFileUuid = null
        )

        val encryptedItemBlob = EncryptedMetaCodec.encryptItemMeta(dekA, slotA, item1, meta)
        val rawItemStr = encryptedItemBlob.toString(StandardCharsets.ISO_8859_1)

        // Raw encrypted bytes must contain ZERO plaintext metadata fields
        assertFalse(rawItemStr.contains("confidential_contract_2026"))
        assertFalse(rawItemStr.contains("application/pdf"))
        assertFalse(rawItemStr.contains("DOCUMENT"))
        assertFalse(rawItemStr.contains(meta.sha256Hex))
        assertFalse(rawItemStr.contains(folderId))

        // Valid round-trip
        assertEquals(meta, EncryptedMetaCodec.decryptItemMeta(dekA, slotA, item1, encryptedItemBlob))

        // Swapping encryptedMeta to another itemId in the SAME slot must fail GCM AAD check
        try {
            EncryptedMetaCodec.decryptItemMeta(dekA, slotA, item2, encryptedItemBlob)
            fail("Expected AuthenticationFailedException when transplanting blob to another itemId")
        } catch (_: AuthenticationFailedException) {
            // Expected
        }

        // Swapping encryptedMeta to another slotId must fail GCM auth
        try {
            EncryptedMetaCodec.decryptItemMeta(dekA, slotB, item1, encryptedItemBlob)
            fail("Expected AuthenticationFailedException when transplanting blob to another slotId")
        } catch (_: AuthenticationFailedException) {
            // Expected
        }
        try {
            EncryptedMetaCodec.decryptItemMeta(dekB, slotB, item1, encryptedItemBlob)
            fail("Expected AuthenticationFailedException with wrong slot DEK")
        } catch (_: AuthenticationFailedException) {
            // Expected
        }

        // Folder metadata hides folder name & rejects swapping into item codec
        val folderMeta = FolderMeta(name = "Private Banking", createdAt = 12345L, sortOrder = 0)
        val encryptedFolderBlob = EncryptedMetaCodec.encryptFolderMeta(dekA, slotA, folderId, folderMeta)
        assertFalse(encryptedFolderBlob.toString(StandardCharsets.ISO_8859_1).contains("Private Banking"))
        try {
            EncryptedMetaCodec.decryptItemMeta(dekA, slotA, folderId, encryptedFolderBlob)
            fail("Expected AuthenticationFailedException when decrypting folder blob as item blob")
        } catch (_: AuthenticationFailedException) {
            // Expected
        }
    }

    @Test
    fun orphanSweeper_removesPartAndTempFilesWhilePreservingLockedSecondVaultBins() {
        val fileStore = newFileStore()

        val primaryBinUuid = UUID.randomUUID().toString()
        val lockedSecondaryBinUuid = UUID.randomUUID().toString()
        val orphanPartUuid = UUID.randomUUID().toString()

        val primaryBin = fileStore.finalFile(primaryBinUuid).apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val secondaryBin = fileStore.finalFile(lockedSecondaryBinUuid).apply { writeBytes(byteArrayOf(4, 5, 6)) }
        val orphanPart = fileStore.partFile(orphanPartUuid).apply { writeBytes(byteArrayOf(7, 8, 9)) }
        val tempFile = File(fileStore.tempDir, "stale_pdf.tmp").apply { writeBytes(byteArrayOf(10)) }

        // While import is active, sweeper must NOT touch even .part files
        val skippedReport = fileStore.sweepStartupOrphans(isImportActive = { true })
        assertEquals(0, skippedReport.removedPartFiles)
        assertTrue(orphanPart.exists())
        assertTrue(tempFile.exists())

        // When no import is active, sweeper removes .part and temp files ONLY
        val report = fileStore.sweepStartupOrphans(isImportActive = { false })
        assertEquals(1, report.removedPartFiles)
        assertTrue(report.removedTempEntries >= 1)
        assertFalse(orphanPart.exists())
        assertFalse(tempFile.exists())

        // CRITICAL: both committed .bin files (including locked second vault) MUST survive
        assertTrue(primaryBin.exists())
        assertTrue(secondaryBin.exists())
    }

    @Test
    fun lock_clearsCatalogWipesDekAndEvictsBoundedThumbnailCache() = runTest {
        val store = InMemoryVaultStoreGateway()
        val fileStore = newFileStore()
        val session = VaultSessionManager(
            store = store,
            fileStore = fileStore,
            kdfIterations = KeyDerivation.MIN_ITERATIONS
        )

        // Byte-budgeted thumbnail cache wired to lock listener (mirrors ThumbnailCache wiring)
        val thumbCache = BoundedMemoryCache<ByteArray>(maxBytes = 100, sizeOf = { it.size })
        session.addOnLockListener { thumbCache.evictAll() }

        assertTrue(session.createPrimaryVault("4321".toCharArray()).isSuccess)
        assertTrue(session.unlock("4321".toCharArray()))
        session.commitImportedItem(
            itemId = UUID.randomUUID().toString(),
            meta = sampleItemMeta("photo.jpg", "image/jpeg", null)
        )

        // Populate cache and verify LRU budget enforcement
        thumbCache.put("t1", ByteArray(60))
        thumbCache.put("t2", ByteArray(60)) // Exceeds 100B cap -> evicts t1
        assertNull(thumbCache.get("t1"))
        assertNotNull(thumbCache.get("t2"))
        assertEquals(1, thumbCache.sizeCount())

        // Lock must clear in-memory catalog, revoke DEK access, and evict thumbnail cache
        session.lock()
        assertEquals(VaultSessionState.Locked, session.sessionState.value)
        assertNull(session.withActiveDek { _, _ -> true })
        assertEquals(0, thumbCache.sizeCount())
        assertEquals(0, thumbCache.sizeBytes())
    }

    @Test
    fun deletingFolder_movesItemsToUncategorizedWithoutDeletingFiles() = runTest {
        val store = InMemoryVaultStoreGateway()
        val fileStore = newFileStore()
        val session = VaultSessionManager(
            store = store,
            fileStore = fileStore,
            kdfIterations = KeyDerivation.MIN_ITERATIONS
        )

        assertTrue(session.createPrimaryVault("7777".toCharArray()).isSuccess)
        assertTrue(session.unlock("7777".toCharArray()))

        val folder = session.createFolder("Trips")
        val contentUuid = UUID.randomUUID().toString()
        val blobFile = fileStore.finalFile(contentUuid).apply { writeBytes(ByteArray(128) { 0x5A }) }

        val item = session.commitImportedItem(
            itemId = UUID.randomUUID().toString(),
            meta = sampleItemMeta("beach.jpg", "image/jpeg", folder.id, contentUuid)
        )

        session.deleteFolder(folder.id)

        val state = session.sessionState.value as VaultSessionState.Unlocked
        assertTrue(state.folders.isEmpty())
        assertEquals(1, state.items.size)
        assertEquals(item.id, state.items.first().id)
        assertNull(state.items.first().meta.folderId)
        assertTrue("Blob must stay intact after folder deletion", blobFile.exists())
    }

    private fun sampleItemMeta(
        name: String,
        mime: String,
        folderId: String?,
        contentUuid: String = UUID.randomUUID().toString()
    ): ItemMeta = ItemMeta(
        originalName = name,
        mimeType = mime,
        mediaKind = MediaMetadataUtils.inferMediaKind(mime, name),
        sizeBytes = 4096L,
        createdAt = 1000L,
        importedAt = 2000L,
        folderId = folderId,
        isFavorite = false,
        sha256Hex = "0".repeat(64),
        contentFileUuid = contentUuid,
        thumbFileUuid = null
    )
}
