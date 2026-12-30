package dev.metricpad.app.core.security

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class BiometricKeyInvalidatedException(cause: Throwable? = null) :
    Exception("Biometric key permanently invalidated", cause)

/**
 * Manages an Android Keystore AES-256-GCM key bound to strong biometric authentication
 * (`BIOMETRIC_STRONG`). Used strictly to wrap/unwrap the primary vault DEK — never stores raw keys
 * and never triggers automatically without the user executing the stealth trigger gesture.
 */
object BiometricKeyManager {
    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val KEY_ALIAS = "metricpad_bio_dek_v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val IV_BYTES = 12
    private const val GCM_TAG_BITS = 128

    fun isStrongBiometricAvailable(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
        val manager = BiometricManager.from(context)
        return manager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) ==
            BiometricManager.BIOMETRIC_SUCCESS
    }

    fun createEncryptCipher(): Cipher {
        val secretKey = generateFreshKey()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey)
        return cipher
    }

    fun createDecryptCipher(storedBlobBase64: String): Cipher {
        val raw = Base64.decode(storedBlobBase64, Base64.NO_WRAP)
        val iv = if (raw.size > IV_BYTES + 16) raw.copyOfRange(0, IV_BYTES) else null
        try {
            if (iv == null) {
                throw BiometricKeyInvalidatedException()
            }
            val secretKey = loadExistingKey() ?: throw BiometricKeyInvalidatedException()
            val cipher = Cipher.getInstance(TRANSFORMATION)
            return try {
                cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_BITS, iv))
                cipher
            } catch (e: KeyPermanentlyInvalidatedException) {
                throw BiometricKeyInvalidatedException(e)
            } catch (t: Throwable) {
                throw BiometricKeyInvalidatedException(t)
            }
        } finally {
            dev.metricpad.app.core.crypto.CryptoBytes.wipe(raw)
            dev.metricpad.app.core.crypto.CryptoBytes.wipe(iv)
        }
    }

    fun encryptDekWithAuthenticatedCipher(cipher: Cipher, dek: ByteArray): String {
        val iv = cipher.iv
        var ciphertextWithTag: ByteArray? = null
        var combined: ByteArray? = null
        try {
            ciphertextWithTag = cipher.doFinal(dek)
            combined = ByteArray(iv.size + ciphertextWithTag.size)
            System.arraycopy(iv, 0, combined, 0, iv.size)
            System.arraycopy(ciphertextWithTag, 0, combined, iv.size, ciphertextWithTag.size)
            return Base64.encodeToString(combined, Base64.NO_WRAP)
        } finally {
            dev.metricpad.app.core.crypto.CryptoBytes.wipe(ciphertextWithTag)
            dev.metricpad.app.core.crypto.CryptoBytes.wipe(combined)
        }
    }

    fun decryptDekWithAuthenticatedCipher(cipher: Cipher, storedBlobBase64: String): ByteArray {
        val raw = Base64.decode(storedBlobBase64, Base64.NO_WRAP)
        var ciphertextWithTag: ByteArray? = null
        try {
            if (raw.size <= IV_BYTES + 16) {
                throw BiometricKeyInvalidatedException()
            }
            ciphertextWithTag = raw.copyOfRange(IV_BYTES, raw.size)
            return cipher.doFinal(ciphertextWithTag)
        } finally {
            dev.metricpad.app.core.crypto.CryptoBytes.wipe(raw)
            dev.metricpad.app.core.crypto.CryptoBytes.wipe(ciphertextWithTag)
        }
    }

    fun deleteKey() {
        runCatching {
            val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
            if (ks.containsAlias(KEY_ALIAS)) {
                ks.deleteEntry(KEY_ALIAS)
            }
        }
    }

    fun launchPrompt(
        activity: FragmentActivity,
        title: String,
        negativeButtonText: String,
        cipher: Cipher,
        onAuthenticated: (Cipher) -> Unit,
        onCancelledOrError: () -> Unit
    ) {
        val executor = ContextCompat.getMainExecutor(activity)
        val prompt = BiometricPrompt(
            activity,
            executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    val authedCipher = result.cryptoObject?.cipher
                    if (authedCipher != null) {
                        onAuthenticated(authedCipher)
                    } else {
                        onCancelledOrError()
                    }
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    onCancelledOrError()
                }
            }
        )

        val promptInfo = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setNegativeButtonText(negativeButtonText)
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
            .build()

        prompt.authenticate(promptInfo, BiometricPrompt.CryptoObject(cipher))
    }

    private fun generateFreshKey(): SecretKey {
        deleteKey()
        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val builder = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setUserAuthenticationRequired(true)
            .setInvalidatedByBiometricEnrollment(true)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            builder.setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
        } else {
            @Suppress("DEPRECATION")
            builder.setUserAuthenticationValidityDurationSeconds(-1)
        }

        keyGenerator.init(builder.build())
        return keyGenerator.generateKey()
    }

    private fun loadExistingKey(): SecretKey? {
        return runCatching {
            val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
            ks.getKey(KEY_ALIAS, null) as? SecretKey
        }.getOrNull()
    }
}
