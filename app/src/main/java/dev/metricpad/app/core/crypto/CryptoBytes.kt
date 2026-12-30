package dev.metricpad.app.core.crypto

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Arrays
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Low-level cryptographic byte utilities using standard JCA primitives.
 * Pure JVM (no Android framework dependencies) so it can be audited and unit-tested directly.
 */
object CryptoBytes {
    private val secureRandom = SecureRandom()

    fun randomBytes(length: Int): ByteArray {
        require(length > 0) { "Random byte length must be positive" }
        return ByteArray(length).also { secureRandom.nextBytes(it) }
    }

    fun wipe(bytes: ByteArray?) {
        if (bytes != null) {
            Arrays.fill(bytes, 0.toByte())
        }
    }

    fun wipe(chars: CharArray?) {
        if (chars != null) {
            Arrays.fill(chars, '\u0000')
        }
    }

    fun constantTimeEquals(a: ByteArray, b: ByteArray): Boolean = MessageDigest.isEqual(a, b)

    fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)

    fun toHex(bytes: ByteArray): String {
        val hexChars = CharArray(bytes.size * 2)
        val digits = "0123456789abcdef"
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            hexChars[i * 2] = digits[v ushr 4]
            hexChars[i * 2 + 1] = digits[v and 0x0F]
        }
        return String(hexChars)
    }

    /**
     * RFC 5869 HKDF-Expand using HMAC-SHA256.
     * Used to derive independent per-file 256-bit AES keys from the vault's 256-bit DEK
     * so each stored file operates under a distinct key and avoids cross-file GCM nonce bounds.
     */
    fun hkdfExpandSha256(
        prk: ByteArray,
        info: ByteArray,
        outputLength: Int = 32
    ): ByteArray {
        require(prk.isNotEmpty()) { "PRK must not be empty" }
        require(outputLength in 1..(255 * 32)) { "Invalid HKDF output length: $outputLength" }

        val hashLen = 32
        val blocks = (outputLength + hashLen - 1) / hashLen
        val result = ByteArray(outputLength)
        val mac = Mac.getInstance("HmacSHA256")
        val keySpec = SecretKeySpec(prk, "HmacSHA256")
        mac.init(keySpec)

        var previous = ByteArray(0)
        var offset = 0
        try {
            for (counter in 1..blocks) {
                mac.reset()
                if (previous.isNotEmpty()) {
                    mac.update(previous)
                }
                mac.update(info)
                mac.update(counter.toByte())
                val block = mac.doFinal()
                val copyLen = minOf(hashLen, outputLength - offset)
                System.arraycopy(block, 0, result, offset, copyLen)
                offset += copyLen
                wipe(previous)
                previous = block
            }
        } finally {
            wipe(previous)
        }
        return result
    }
}

sealed class CryptoException(message: String, cause: Throwable? = null) : Exception(message, cause)

class InvalidFormatException(message: String, cause: Throwable? = null) :
    CryptoException(message, cause)

class AuthenticationFailedException(message: String, cause: Throwable? = null) :
    CryptoException(message, cause)

class TruncatedDataException(message: String, cause: Throwable? = null) :
    CryptoException(message, cause)
