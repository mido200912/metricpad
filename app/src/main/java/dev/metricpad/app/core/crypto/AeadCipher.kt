package dev.metricpad.app.core.crypto

import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Standard AES-256-GCM authenticated encryption for bounded payloads
 * (DEK wrapping, Room encrypted metadata blobs, and encrypted notes).
 */
object AeadCipher {
    const val TRANSFORMATION = "AES/GCM/NoPadding"
    const val KEY_BYTES = 32
    const val IV_BYTES = 12
    const val TAG_BYTES = 16
    const val TAG_BITS = TAG_BYTES * 8

    data class SealedBox(
        val iv: ByteArray,
        val ciphertext: ByteArray,
        val authTag: ByteArray
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is SealedBox) return false
            return iv.contentEquals(other.iv) &&
                ciphertext.contentEquals(other.ciphertext) &&
                authTag.contentEquals(other.authTag)
        }

        override fun hashCode(): Int {
            var result = iv.contentHashCode()
            result = 31 * result + ciphertext.contentHashCode()
            result = 31 * result + authTag.contentHashCode()
            return result
        }

        override fun toString(): String = "SealedBox(ciphertextBytes=${ciphertext.size})"
    }

    fun seal(
        key: ByteArray,
        plaintext: ByteArray,
        aad: ByteArray = ByteArray(0),
        iv: ByteArray = CryptoBytes.randomBytes(IV_BYTES)
    ): SealedBox {
        require(key.size == KEY_BYTES) { "AES-256 key must be $KEY_BYTES bytes" }
        require(iv.size == IV_BYTES) { "GCM IV must be $IV_BYTES bytes" }

        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, iv))
        if (aad.isNotEmpty()) {
            cipher.updateAAD(aad)
        }
        val combined = cipher.doFinal(plaintext)
        val ciphertextLen = combined.size - TAG_BYTES
        val ciphertext = combined.copyOfRange(0, ciphertextLen)
        val authTag = combined.copyOfRange(ciphertextLen, combined.size)
        return SealedBox(iv = iv.copyOf(), ciphertext = ciphertext, authTag = authTag)
    }

    fun open(
        key: ByteArray,
        iv: ByteArray,
        ciphertext: ByteArray,
        authTag: ByteArray,
        aad: ByteArray = ByteArray(0)
    ): ByteArray {
        require(key.size == KEY_BYTES) { "AES-256 key must be $KEY_BYTES bytes" }
        require(iv.size == IV_BYTES) { "GCM IV must be $IV_BYTES bytes" }
        require(authTag.size == TAG_BYTES) { "GCM auth tag must be $TAG_BYTES bytes" }

        val combined = ByteArray(ciphertext.size + TAG_BYTES)
        System.arraycopy(ciphertext, 0, combined, 0, ciphertext.size)
        System.arraycopy(authTag, 0, combined, ciphertext.size, TAG_BYTES)

        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, iv))
        if (aad.isNotEmpty()) {
            cipher.updateAAD(aad)
        }
        return try {
            cipher.doFinal(combined)
        } catch (e: AEADBadTagException) {
            throw AuthenticationFailedException("AEAD authentication failed", e)
        }
    }

    /**
     * Convenience blob encoder: `iv (12B) || ciphertext || authTag (16B)`.
     */
    fun encryptBlob(
        key: ByteArray,
        plaintext: ByteArray,
        aad: ByteArray = ByteArray(0)
    ): ByteArray {
        val sealed = seal(key = key, plaintext = plaintext, aad = aad)
        val out = ByteArray(IV_BYTES + sealed.ciphertext.size + TAG_BYTES)
        System.arraycopy(sealed.iv, 0, out, 0, IV_BYTES)
        System.arraycopy(sealed.ciphertext, 0, out, IV_BYTES, sealed.ciphertext.size)
        System.arraycopy(sealed.authTag, 0, out, IV_BYTES + sealed.ciphertext.size, TAG_BYTES)
        return out
    }

    fun decryptBlob(
        key: ByteArray,
        blob: ByteArray,
        aad: ByteArray = ByteArray(0)
    ): ByteArray {
        if (blob.size < IV_BYTES + TAG_BYTES) {
            throw InvalidFormatException("Encrypted blob is shorter than IV + auth tag")
        }
        val iv = blob.copyOfRange(0, IV_BYTES)
        val ciphertextEnd = blob.size - TAG_BYTES
        val ciphertext = blob.copyOfRange(IV_BYTES, ciphertextEnd)
        val authTag = blob.copyOfRange(ciphertextEnd, blob.size)
        return open(key = key, iv = iv, ciphertext = ciphertext, authTag = authTag, aad = aad)
    }
}
