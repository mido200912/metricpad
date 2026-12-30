package dev.metricpad.app.core.crypto

import java.nio.charset.StandardCharsets

/**
 * Persisted header for a single vault slot.
 * Contains only KDF parameters and the KEK-wrapped DEK; never holds plaintext keys.
 */
data class VaultHeader(
    val version: Int = FORMAT_VERSION,
    val slotId: String,
    val salt: ByteArray,
    val iterations: Int,
    val iv: ByteArray,
    val wrappedDek: ByteArray,
    val authTag: ByteArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is VaultHeader) return false
        return version == other.version &&
            slotId == other.slotId &&
            iterations == other.iterations &&
            salt.contentEquals(other.salt) &&
            iv.contentEquals(other.iv) &&
            wrappedDek.contentEquals(other.wrappedDek) &&
            authTag.contentEquals(other.authTag)
    }

    override fun hashCode(): Int {
        var result = version
        result = 31 * result + slotId.hashCode()
        result = 31 * result + salt.contentHashCode()
        result = 31 * result + iterations
        result = 31 * result + iv.contentHashCode()
        result = 31 * result + wrappedDek.contentHashCode()
        result = 31 * result + authTag.contentHashCode()
        return result
    }

    // Never leak key-wrapping material through logs or debugger stringification.
    override fun toString(): String =
        "VaultHeader(version=$version, slotId=$slotId, iterations=$iterations)"

    companion object {
        const val FORMAT_VERSION = 1
    }
}

/**
 * Holds a newly initialized slot header along with its active DEK.
 * Always close or wipe [dek] when locking or leaving scope.
 */
class CreatedVaultSlot(
    val header: VaultHeader,
    val dek: ByteArray
) : AutoCloseable {
    override fun close() {
        CryptoBytes.wipe(dek)
    }
}

/**
 * Manages the two-tier key hierarchy (Passphrase -> KEK via PBKDF2 -> wrapped random 256-bit DEK).
 * Re-wrapping allows changing a vault passphrase without re-encrypting stored files.
 */
object VaultKeyManager {
    const val DEK_BYTES = 32

    fun createVaultSlot(
        passphrase: CharArray,
        slotId: String,
        iterations: Int = KeyDerivation.DEFAULT_ITERATIONS
    ): CreatedVaultSlot {
        require(slotId.isNotBlank()) { "slotId must not be blank" }
        val dek = CryptoBytes.randomBytes(DEK_BYTES)
        return try {
            val header = wrapDek(dek = dek, passphrase = passphrase, slotId = slotId, iterations = iterations)
            CreatedVaultSlot(header = header, dek = dek)
        } catch (t: Throwable) {
            CryptoBytes.wipe(dek)
            throw t
        }
    }

    /**
     * Unwraps the 256-bit DEK from [header] using [passphrase].
     * Returns null when the passphrase is incorrect or the header has been tampered with.
     */
    fun unwrapDek(
        passphrase: CharArray,
        header: VaultHeader
    ): ByteArray? {
        if (header.version != VaultHeader.FORMAT_VERSION) return null
        if (header.salt.size != KeyDerivation.SALT_BYTES) return null
        if (header.iv.size != AeadCipher.IV_BYTES) return null
        if (header.authTag.size != AeadCipher.TAG_BYTES) return null
        if (header.wrappedDek.size != DEK_BYTES) return null
        if (header.iterations < KeyDerivation.MIN_ITERATIONS) return null

        val kek = KeyDerivation.deriveKek(passphrase, header.salt, header.iterations)
        return try {
            val aad = buildWrapAad(header.version, header.slotId, header.iterations)
            AeadCipher.open(
                key = kek,
                iv = header.iv,
                ciphertext = header.wrappedDek,
                authTag = header.authTag,
                aad = aad
            )
        } catch (_: AuthenticationFailedException) {
            null
        } finally {
            CryptoBytes.wipe(kek)
        }
    }

    /**
     * Re-wraps an existing DEK under a new passphrase with a fresh salt and fresh GCM IV.
     */
    fun rewrapDek(
        existingDek: ByteArray,
        newPassphrase: CharArray,
        slotId: String,
        iterations: Int = KeyDerivation.DEFAULT_ITERATIONS
    ): VaultHeader {
        require(existingDek.size == DEK_BYTES) { "DEK must be $DEK_BYTES bytes" }
        require(slotId.isNotBlank()) { "slotId must not be blank" }
        return wrapDek(
            dek = existingDek,
            passphrase = newPassphrase,
            slotId = slotId,
            iterations = iterations
        )
    }

    private fun wrapDek(
        dek: ByteArray,
        passphrase: CharArray,
        slotId: String,
        iterations: Int
    ): VaultHeader {
        val salt = KeyDerivation.generateSalt()
        val kek = KeyDerivation.deriveKek(passphrase, salt, iterations)
        return try {
            val aad = buildWrapAad(VaultHeader.FORMAT_VERSION, slotId, iterations)
            val sealed = AeadCipher.seal(key = kek, plaintext = dek, aad = aad)
            VaultHeader(
                version = VaultHeader.FORMAT_VERSION,
                slotId = slotId,
                salt = salt,
                iterations = iterations,
                iv = sealed.iv,
                wrappedDek = sealed.ciphertext,
                authTag = sealed.authTag
            )
        } finally {
            CryptoBytes.wipe(kek)
        }
    }

    private fun buildWrapAad(version: Int, slotId: String, iterations: Int): ByteArray =
        "MPAD_DEK_WRAP_V$version:$slotId:$iterations".toByteArray(StandardCharsets.UTF_8)
}
