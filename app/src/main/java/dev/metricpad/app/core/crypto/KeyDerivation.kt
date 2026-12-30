package dev.metricpad.app.core.crypto

import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * Derives 256-bit Key Encryption Keys (KEK) from user passphrases via PBKDF2-HMAC-SHA256.
 * Always call from Dispatchers.Default — never on the main thread.
 */
object KeyDerivation {
    const val ALGORITHM = "PBKDF2WithHmacSHA256"
    const val DEFAULT_ITERATIONS = 210_000
    const val MIN_ITERATIONS = 10_000
    const val SALT_BYTES = 32
    const val KEY_BYTES = 32
    const val KEY_BITS = KEY_BYTES * 8

    fun generateSalt(): ByteArray = CryptoBytes.randomBytes(SALT_BYTES)

    /**
     * Derives a 256-bit KEK from [passphrase] and [salt].
     * Caller owns the returned array and must wipe it with [CryptoBytes.wipe] after use.
     */
    fun deriveKek(
        passphrase: CharArray,
        salt: ByteArray,
        iterations: Int = DEFAULT_ITERATIONS
    ): ByteArray {
        require(passphrase.isNotEmpty()) { "Passphrase must not be empty" }
        require(salt.size == SALT_BYTES) { "Salt must be $SALT_BYTES bytes" }
        require(iterations >= MIN_ITERATIONS) { "Iterations must be at least $MIN_ITERATIONS" }

        val spec = PBEKeySpec(passphrase, salt, iterations, KEY_BITS)
        return try {
            val factory = SecretKeyFactory.getInstance(ALGORITHM)
            factory.generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }
}
