package dev.metricpad.app.core.crypto

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.nio.charset.StandardCharsets

class VaultKeyManagerTest {

    @Test
    fun createAndUnwrapSlot_withDefault210kIterations_succeeds() {
        val passphrase = "correct-horse-battery-staple".toCharArray()
        val slot = VaultKeyManager.createVaultSlot(
            passphrase = passphrase,
            slotId = "slot_a",
            iterations = KeyDerivation.DEFAULT_ITERATIONS
        )
        slot.use {
            assertEquals(KeyDerivation.DEFAULT_ITERATIONS, it.header.iterations)
            assertEquals(KeyDerivation.SALT_BYTES, it.header.salt.size)
            assertEquals(AeadCipher.IV_BYTES, it.header.iv.size)
            assertEquals(VaultKeyManager.DEK_BYTES, it.header.wrappedDek.size)
            assertEquals(AeadCipher.TAG_BYTES, it.header.authTag.size)

            val unwrapped = VaultKeyManager.unwrapDek("correct-horse-battery-staple".toCharArray(), it.header)
            assertNotNull(unwrapped)
            assertArrayEquals(it.dek, unwrapped)
            CryptoBytes.wipe(unwrapped)
        }
        // After slot.close(), DEK buffer must be zeroed.
        assertTrue(slot.dek.all { it == 0.toByte() })
    }

    @Test
    fun unwrapDek_withWrongPassphrase_returnsNull() {
        val slot = VaultKeyManager.createVaultSlot(
            passphrase = "1942".toCharArray(),
            slotId = "slot_a",
            iterations = KeyDerivation.MIN_ITERATIONS
        )
        slot.use {
            val result = VaultKeyManager.unwrapDek("1943".toCharArray(), it.header)
            assertNull(result)
        }
    }

    @Test
    fun unwrapDek_rejectsTamperedHeaderFieldsAndAad() {
        val passphrase = "pin-9081".toCharArray()
        val slot = VaultKeyManager.createVaultSlot(
            passphrase = passphrase,
            slotId = "slot_a",
            iterations = KeyDerivation.MIN_ITERATIONS
        )
        slot.use {
            val h = it.header
            val flippedSalt = h.salt.copyOf().apply { this[0] = (this[0].toInt() xor 0x01).toByte() }
            val flippedIv = h.iv.copyOf().apply { this[0] = (this[0].toInt() xor 0x01).toByte() }
            val flippedDek = h.wrappedDek.copyOf().apply { this[0] = (this[0].toInt() xor 0x01).toByte() }
            val flippedTag = h.authTag.copyOf().apply { this[0] = (this[0].toInt() xor 0x01).toByte() }

            assertNull(VaultKeyManager.unwrapDek(passphrase, h.copy(salt = flippedSalt)))
            assertNull(VaultKeyManager.unwrapDek(passphrase, h.copy(iv = flippedIv)))
            assertNull(VaultKeyManager.unwrapDek(passphrase, h.copy(wrappedDek = flippedDek)))
            assertNull(VaultKeyManager.unwrapDek(passphrase, h.copy(authTag = flippedTag)))
            assertNull(VaultKeyManager.unwrapDek(passphrase, h.copy(slotId = "slot_b")))
            assertNull(VaultKeyManager.unwrapDek(passphrase, h.copy(iterations = h.iterations + 1)))
        }
    }

    @Test
    fun dualVaultSlots_haveIndependentDeksAndIsolatedPassphrases() {
        val primary = VaultKeyManager.createVaultSlot(
            passphrase = "primary-secret".toCharArray(),
            slotId = "slot_a",
            iterations = KeyDerivation.MIN_ITERATIONS
        )
        val decoy = VaultKeyManager.createVaultSlot(
            passphrase = "decoy-secret".toCharArray(),
            slotId = "slot_b",
            iterations = KeyDerivation.MIN_ITERATIONS
        )
        primary.use { p ->
            decoy.use { d ->
                assertFalse(p.dek.contentEquals(d.dek))
                assertNull(VaultKeyManager.unwrapDek("decoy-secret".toCharArray(), p.header))
                assertNull(VaultKeyManager.unwrapDek("primary-secret".toCharArray(), d.header))

                val pDek = VaultKeyManager.unwrapDek("primary-secret".toCharArray(), p.header)
                val dDek = VaultKeyManager.unwrapDek("decoy-secret".toCharArray(), d.header)
                assertArrayEquals(p.dek, pDek)
                assertArrayEquals(d.dek, dDek)
                CryptoBytes.wipe(pDek)
                CryptoBytes.wipe(dDek)
            }
        }
    }

    @Test
    fun rewrapDek_rotatesPassphraseWithoutChangingDek() {
        val slot = VaultKeyManager.createVaultSlot(
            passphrase = "old-pass".toCharArray(),
            slotId = "slot_a",
            iterations = KeyDerivation.MIN_ITERATIONS
        )
        slot.use {
            val rotatedHeader = VaultKeyManager.rewrapDek(
                existingDek = it.dek,
                newPassphrase = "new-pass".toCharArray(),
                slotId = "slot_a",
                iterations = KeyDerivation.MIN_ITERATIONS
            )
            assertFalse(it.header.salt.contentEquals(rotatedHeader.salt))
            assertFalse(it.header.iv.contentEquals(rotatedHeader.iv))
            assertNull(VaultKeyManager.unwrapDek("old-pass".toCharArray(), rotatedHeader))

            val unwrapped = VaultKeyManager.unwrapDek("new-pass".toCharArray(), rotatedHeader)
            assertArrayEquals(it.dek, unwrapped)
            CryptoBytes.wipe(unwrapped)
        }
    }

    @Test
    fun aeadBlob_roundTripAndAadTamperRejection() {
        val key = CryptoBytes.randomBytes(32)
        val plaintext = "private-note-body".toByteArray(StandardCharsets.UTF_8)
        val aad = "notes:row-42".toByteArray(StandardCharsets.UTF_8)

        val blob = AeadCipher.encryptBlob(key = key, plaintext = plaintext, aad = aad)
        assertArrayEquals(plaintext, AeadCipher.decryptBlob(key = key, blob = blob, aad = aad))

        try {
            AeadCipher.decryptBlob(key = key, blob = blob, aad = "notes:row-99".toByteArray())
            fail("Expected AuthenticationFailedException on mismatched AAD")
        } catch (_: AuthenticationFailedException) {
            // Expected
        }

        val mutated = blob.copyOf().apply { this[size - 1] = (this[size - 1].toInt() xor 0x80).toByte() }
        try {
            AeadCipher.decryptBlob(key = key, blob = mutated, aad = aad)
            fail("Expected AuthenticationFailedException on mutated tag")
        } catch (_: AuthenticationFailedException) {
            // Expected
        }
    }

    @Test
    fun headerToString_redactsCryptographicMaterial() {
        val slot = VaultKeyManager.createVaultSlot(
            passphrase = "test".toCharArray(),
            slotId = "slot_a",
            iterations = KeyDerivation.MIN_ITERATIONS
        )
        slot.use {
            val repr = it.header.toString()
            assertFalse(repr.contains(CryptoBytes.toHex(it.header.salt)))
            assertFalse(repr.contains(CryptoBytes.toHex(it.header.wrappedDek)))
        }
    }
}
