package dev.metricpad.app.core.storage

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.metricpad.app.core.crypto.AuthenticationFailedException
import dev.metricpad.app.core.crypto.CryptoBytes
import dev.metricpad.app.core.crypto.KeyDerivation
import dev.metricpad.app.core.crypto.VaultKeyManager
import dev.metricpad.app.core.storage.db.MetricPadDatabase
import dev.metricpad.app.core.storage.db.RoomVaultStoreGateway
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class EncryptedNotesAndMigrationTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun noteMetaCodec_hidesPlaintextAndRejectsCrossNoteAndCrossSlotSwaps() {
        val dekPrimary = CryptoBytes.randomBytes(32)
        val dekDecoy = CryptoBytes.randomBytes(32)
        val slotPrimary = UUID.randomUUID().toString()
        val slotDecoy = UUID.randomUUID().toString()
        val note1 = UUID.randomUUID().toString()
        val note2 = UUID.randomUUID().toString()

        val meta = NoteMeta(
            title = "Recovery Seed Words",
            noteType = NoteType.CHECKLIST,
            body = "never reveal this plaintext body",
            checklistItems = listOf(
                NoteChecklistItem("c1", "Call lawyer on Friday", checked = false, order = 0),
                NoteChecklistItem("c2", "Backup passport scan", checked = true, order = 1)
            ),
            isPinned = true,
            createdAt = 1_700_000_000L,
            updatedAt = 1_700_000_500L
        )

        val blob = NoteMetaCodec.encryptNoteMeta(dekPrimary, slotPrimary, note1, meta)
        val rawStr = blob.toString(StandardCharsets.ISO_8859_1)

        // Raw encrypted bytes must contain zero plaintext note substrings
        assertFalse(rawStr.contains("Recovery Seed Words"))
        assertFalse(rawStr.contains("never reveal"))
        assertFalse(rawStr.contains("Call lawyer"))
        assertFalse(rawStr.contains("Backup passport"))
        assertFalse(rawStr.contains("CHECKLIST"))

        // Round-trip succeeds
        assertEquals(meta, NoteMetaCodec.decryptNoteMeta(dekPrimary, slotPrimary, note1, blob))

        // Transplanting encryptedMeta to another noteId in the SAME slot fails GCM AAD verification
        try {
            NoteMetaCodec.decryptNoteMeta(dekPrimary, slotPrimary, note2, blob)
            fail("Expected AuthenticationFailedException on noteId swap")
        } catch (_: AuthenticationFailedException) {
            // Expected
        }

        // Transplanting encryptedMeta across primary <-> decoy slots fails GCM verification
        try {
            NoteMetaCodec.decryptNoteMeta(dekPrimary, slotDecoy, note1, blob)
            fail("Expected AuthenticationFailedException on slotId swap")
        } catch (_: AuthenticationFailedException) {
            // Expected
        }
        try {
            NoteMetaCodec.decryptNoteMeta(dekDecoy, slotDecoy, note1, blob)
            fail("Expected AuthenticationFailedException on decoy DEK")
        } catch (_: AuthenticationFailedException) {
            // Expected
        }
    }

    @Test
    fun notesDualVaultIsolation_primaryAndDecoyNotesNeverCrossVisibly() = runBlocking {
        val store = InMemoryVaultStoreGateway()
        val fileStore = VaultFileStore(
            filesDir = tempFolder.newFolder("files_${UUID.randomUUID()}"),
            noBackupFilesDir = tempFolder.newFolder("nobackup_${UUID.randomUUID()}")
        )
        val session = VaultSessionManager(
            store = store,
            fileStore = fileStore,
            kdfIterations = KeyDerivation.MIN_ITERATIONS
        )

        assertTrue(session.createPrimaryVault("1111".toCharArray()).isSuccess)
        assertTrue(session.unlock("1111".toCharArray()))
        assertTrue(session.createSecondaryVault("2222".toCharArray()).isSuccess)

        val primaryNote = session.saveNote(
            noteId = null,
            meta = NoteMeta(
                title = "Primary Financial PIN",
                noteType = NoteType.TEXT,
                body = "Bank vault box 409",
                isPinned = true,
                createdAt = 100L,
                updatedAt = 200L
            )
        )

        // Switch to decoy space -> must see zero primary notes
        session.lock()
        assertTrue(session.unlock("2222".toCharArray()))
        val decoyUnlocked = session.sessionState.value as VaultSessionState.Unlocked
        assertTrue(decoyUnlocked.notes.isEmpty())

        val decoyNote = session.saveNote(
            noteId = null,
            meta = NoteMeta(
                title = "Grocery List",
                noteType = NoteType.CHECKLIST,
                checklistItems = listOf(NoteChecklistItem("1", "Milk", false, 0)),
                createdAt = 300L,
                updatedAt = 400L
            )
        )

        // Switch back to primary -> must see ONLY primary note
        session.lock()
        assertTrue(session.unlock("1111".toCharArray()))
        val primaryAgain = session.sessionState.value as VaultSessionState.Unlocked
        assertEquals(listOf(primaryNote.id), primaryAgain.notes.map { it.id })
        assertFalse(primaryAgain.notes.any { it.id == decoyNote.id })
    }

    @Test
    fun roomMigration1To2_preservesStage2TablesAndAddsEncryptedNotesTable() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbFile = File(tempFolder.newFolder("db_${UUID.randomUUID()}"), "metricpad_mig_test.db")

        // 1. Seed a genuine v1 SQLite database matching Stage 2 schema exactly
        val slotId = UUID.randomUUID().toString()
        val folderId = UUID.randomUUID().toString()
        val itemId = UUID.randomUUID().toString()

        val createdSlot = VaultKeyManager.createVaultSlot(
            passphrase = "8888".toCharArray(),
            slotId = slotId,
            iterations = KeyDerivation.MIN_ITERATIONS
        )
        val headerBlob = EncryptedMetaCodec.encodeVaultHeader(createdSlot.header)
        val verifyBlob = EncryptedMetaCodec.encryptSlotDescriptor(
            createdSlot.dek,
            slotId,
            SlotDescriptor(VaultSlotRole.PRIMARY)
        )
        val folderBlob = EncryptedMetaCodec.encryptFolderMeta(
            createdSlot.dek,
            slotId,
            folderId,
            FolderMeta(name = "Archive", createdAt = 1000L, sortOrder = 0)
        )
        val itemBlob = EncryptedMetaCodec.encryptItemMeta(
            createdSlot.dek,
            slotId,
            itemId,
            ItemMeta(
                originalName = "contract.pdf",
                mimeType = "application/pdf",
                mediaKind = MediaKind.DOCUMENT,
                sizeBytes = 512L,
                createdAt = 1000L,
                importedAt = 2000L,
                folderId = folderId,
                isFavorite = true,
                sha256Hex = "a".repeat(64),
                contentFileUuid = UUID.randomUUID().toString()
            )
        )
        createdSlot.close()

        SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { v1Db ->
            v1Db.execSQL(
                "CREATE TABLE IF NOT EXISTS `vault_slots` (`slot_id` TEXT NOT NULL, `header_blob` BLOB NOT NULL, `verify_blob` BLOB NOT NULL, PRIMARY KEY(`slot_id`))"
            )
            v1Db.execSQL(
                "CREATE TABLE IF NOT EXISTS `vault_folders` (`id` TEXT NOT NULL, `slot_id` TEXT NOT NULL, `encrypted_meta` BLOB NOT NULL, PRIMARY KEY(`id`), FOREIGN KEY(`slot_id`) REFERENCES `vault_slots`(`slot_id`) ON UPDATE NO ACTION ON DELETE CASCADE)"
            )
            v1Db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_vault_folders_slot_id` ON `vault_folders` (`slot_id`)"
            )
            v1Db.execSQL(
                "CREATE TABLE IF NOT EXISTS `vault_items` (`id` TEXT NOT NULL, `slot_id` TEXT NOT NULL, `encrypted_meta` BLOB NOT NULL, PRIMARY KEY(`id`), FOREIGN KEY(`slot_id`) REFERENCES `vault_slots`(`slot_id`) ON UPDATE NO ACTION ON DELETE CASCADE)"
            )
            v1Db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_vault_items_slot_id` ON `vault_items` (`slot_id`)"
            )

            v1Db.execSQL(
                "INSERT INTO `vault_slots` (`slot_id`, `header_blob`, `verify_blob`) VALUES (?, ?, ?)",
                arrayOf(slotId, headerBlob, verifyBlob)
            )
            v1Db.execSQL(
                "INSERT INTO `vault_folders` (`id`, `slot_id`, `encrypted_meta`) VALUES (?, ?, ?)",
                arrayOf(folderId, slotId, folderBlob)
            )
            v1Db.execSQL(
                "INSERT INTO `vault_items` (`id`, `slot_id`, `encrypted_meta`) VALUES (?, ?, ?)",
                arrayOf(itemId, slotId, itemBlob)
            )
            v1Db.version = 1
        }

        // 2. Open with Room v2 applying real MIGRATION_1_2 (no destructive fallback)
        val db = Room.databaseBuilder(context, MetricPadDatabase::class.java, dbFile.absolutePath)
            .addMigrations(MetricPadDatabase.MIGRATION_1_2)
            .allowMainThreadQueries()
            .build()

        try {
            val fileStore = VaultFileStore(
                filesDir = tempFolder.newFolder("files_mig"),
                noBackupFilesDir = tempFolder.newFolder("nobackup_mig")
            )
            val session = VaultSessionManager(
                store = RoomVaultStoreGateway(db),
                fileStore = fileStore,
                kdfIterations = KeyDerivation.MIN_ITERATIONS
            )

            // Unlock migrated DB -> Stage 2 folder & item must be intact and readable
            assertTrue(session.unlock("8888".toCharArray()))
            val unlocked = session.sessionState.value as VaultSessionState.Unlocked
            assertEquals(1, unlocked.folders.size)
            assertEquals("Archive", unlocked.folders.first().meta.name)
            assertEquals(1, unlocked.items.size)
            assertEquals("contract.pdf", unlocked.items.first().meta.originalName)
            assertTrue(unlocked.notes.isEmpty())

            // Save an encrypted note into the newly migrated vault_notes table
            session.saveNote(
                noteId = null,
                meta = NoteMeta(
                    title = "Migrated Secret Note",
                    noteType = NoteType.TEXT,
                    body = "Zero plaintext in SQLite file",
                    isPinned = true,
                    createdAt = 5000L,
                    updatedAt = 6000L
                )
            )

            // Lock & unlock to confirm note reads back from SQLite cleanly
            session.lock()
            assertTrue(session.unlock("8888".toCharArray()))
            val reopened = session.sessionState.value as VaultSessionState.Unlocked
            assertEquals(1, reopened.notes.size)
            assertEquals("Migrated Secret Note", reopened.notes.first().meta.title)
            assertEquals("Zero plaintext in SQLite file", reopened.notes.first().meta.body)
        } finally {
            db.close()
        }

        // 3. Raw SQLite bytes on disk must contain ZERO plaintext note title/body or item filename
        val rawDbBytes = dbFile.readBytes().toString(StandardCharsets.ISO_8859_1)
        assertFalse(rawDbBytes.contains("Migrated Secret Note"))
        assertFalse(rawDbBytes.contains("Zero plaintext in SQLite file"))
        assertFalse(rawDbBytes.contains("contract.pdf"))
        assertFalse(rawDbBytes.contains("Archive"))
    }
}
