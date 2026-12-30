package dev.metricpad.app.core.storage

import dev.metricpad.app.core.crypto.ChunkedFileEncryptor
import dev.metricpad.app.core.crypto.ChunkedFileReader
import dev.metricpad.app.core.crypto.CryptoBytes
import dev.metricpad.app.core.crypto.KeyDerivation
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.UUID
import kotlin.random.Random

class PassphraseRotationTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun rotatePassphrase_rewrapsDekWithoutTouchingEncryptedBinFilesAndRejectsCollisions() = runTest {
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

        assertTrue(session.createPrimaryVault("1111".toCharArray()).isSuccess)
        assertTrue(session.unlock("1111".toCharArray()))
        assertTrue(session.createSecondaryVault("2222".toCharArray()).isSuccess)

        // Store an encrypted multi-chunk file + note inside Primary slot.
        val payload = Random(909).nextBytes(140_000)
        val contentUuid = UUID.randomUUID().toString()
        val binFile = fileStore.finalFile(contentUuid)
        val encRes = session.withActiveDek { _, dek ->
            ChunkedFileEncryptor.encryptBytes(payload, binFile, dek)
        }!!
        val originalBinBytes = binFile.readBytes()

        session.commitImportedItem(
            itemId = UUID.randomUUID().toString(),
            meta = ItemMeta(
                originalName = "ledger.bin",
                mimeType = "application/octet-stream",
                mediaKind = MediaKind.DOCUMENT,
                sizeBytes = encRes.plaintextSize,
                createdAt = 100L,
                importedAt = 200L,
                sha256Hex = CryptoBytes.toHex(encRes.plaintextSha256),
                contentFileUuid = contentUuid
            )
        )
        session.saveNote(
            noteId = null,
            meta = NoteMeta(
                title = "Rotation Note",
                noteType = NoteType.TEXT,
                body = "Survives rotation intact",
                createdAt = 100L,
                updatedAt = 200L
            )
        )

        // Wrong current passphrase -> rejected
        val wrongCurrent = session.rotatePassphrase("0000".toCharArray(), "3333".toCharArray())
        assertTrue(wrongCurrent.isFailure)
        assertTrue(wrongCurrent.exceptionOrNull() is InvalidPassphraseException)

        // Colliding with decoy passphrase -> rejected
        val collision = session.rotatePassphrase("1111".toCharArray(), "2222".toCharArray())
        assertTrue(collision.isFailure)
        assertTrue(collision.exceptionOrNull() is DuplicatePassphraseException)

        // Valid instant rotation -> succeeds without touching .bin file bytes
        assertTrue(session.rotatePassphrase("1111".toCharArray(), "3333".toCharArray()).isSuccess)
        assertArrayEquals("Encrypted .bin must not be rewritten on passphrase rotation", originalBinBytes, binFile.readBytes())

        // Old passphrase fails, new passphrase unlocks exact same DEK + files + notes
        session.lock()
        assertFalse(session.unlock("1111".toCharArray()))
        assertTrue(session.unlock("3333".toCharArray()))

        val unlocked = session.sessionState.value as VaultSessionState.Unlocked
        assertEquals(VaultSlotRole.PRIMARY, unlocked.role)
        assertEquals(1, unlocked.items.size)
        assertEquals(1, unlocked.notes.size)
        assertEquals("Survives rotation intact", unlocked.notes.first().meta.body)

        val decrypted = session.withActiveDek { _, dek ->
            ChunkedFileReader.open(binFile, dek).use { it.decryptToBytes() }
        }
        assertArrayEquals(payload, decrypted)

        // Rotate secondary passphrase from inside Primary space + wipe secondary cleanly
        assertTrue(session.rotateSecondaryPassphrase("2222".toCharArray(), "4444".toCharArray()).isSuccess)
        session.lock()
        assertFalse(session.unlock("2222".toCharArray()))
        assertTrue(session.unlock("4444".toCharArray()))
        assertEquals(VaultSlotRole.SECONDARY, (session.sessionState.value as VaultSessionState.Unlocked).role)

        // Switch back to primary and wipe secondary space
        session.lock()
        assertTrue(session.unlock("3333".toCharArray()))
        assertTrue(session.wipeSecondarySpace("4444".toCharArray()).isSuccess)
        assertFalse((session.sessionState.value as VaultSessionState.Unlocked).hasSecondarySlot)

        session.lock()
        assertFalse(session.unlock("4444".toCharArray()))
        assertTrue(session.unlock("3333".toCharArray()))
    }
}
