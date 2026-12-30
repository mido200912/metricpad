package dev.metricpad.app.core.security

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.securityPrefsStore: DataStore<Preferences> by preferencesDataStore(
    name = "metricpad_display_prefs"
)

enum class AppLanguage(val localeTag: String?) {
    SYSTEM(null),
    ENGLISH("en"),
    ARABIC("ar")
}

data class SecuritySettings(
    val secureScreenEnabled: Boolean = true,
    val autoLockTimeout: AutoLockTimeout = AutoLockTimeout.IMMEDIATE_ON_BACKGROUND,
    val panicShakeEnabled: Boolean = false,
    val panicFlipEnabled: Boolean = false,
    val biometricEnabled: Boolean = false,
    val biometricSlotId: String? = null,
    val biometricWrappedBlob: String? = null,
    val appLanguage: AppLanguage = AppLanguage.SYSTEM
)

/**
 * Stores security UX preferences and the Android Keystore-wrapped biometric blob (never plaintext keys).
 */
class SecurityPreferencesRepository(context: Context) {
    private val store = context.applicationContext.securityPrefsStore

    val settings: Flow<SecuritySettings> = store.data.map { prefs ->
        val timeout = prefs[KEY_AUTO_LOCK]?.let {
            runCatching { AutoLockTimeout.valueOf(it) }.getOrNull()
        } ?: AutoLockTimeout.IMMEDIATE_ON_BACKGROUND

        val lang = prefs[KEY_LANGUAGE]?.let {
            runCatching { AppLanguage.valueOf(it) }.getOrNull()
        } ?: AppLanguage.SYSTEM

        SecuritySettings(
            secureScreenEnabled = prefs[KEY_SECURE_SCREEN] ?: true,
            autoLockTimeout = timeout,
            panicShakeEnabled = prefs[KEY_PANIC_SHAKE] ?: false,
            panicFlipEnabled = prefs[KEY_PANIC_FLIP] ?: false,
            biometricEnabled = prefs[KEY_BIO_ENABLED] ?: false,
            biometricSlotId = prefs[KEY_BIO_SLOT],
            biometricWrappedBlob = prefs[KEY_BIO_BLOB],
            appLanguage = lang
        )
    }

    suspend fun setSecureScreenEnabled(enabled: Boolean) {
        store.edit { it[KEY_SECURE_SCREEN] = enabled }
    }

    suspend fun setAutoLockTimeout(timeout: AutoLockTimeout) {
        store.edit { it[KEY_AUTO_LOCK] = timeout.name }
    }

    suspend fun setPanicShakeEnabled(enabled: Boolean) {
        store.edit { it[KEY_PANIC_SHAKE] = enabled }
    }

    suspend fun setPanicFlipEnabled(enabled: Boolean) {
        store.edit { it[KEY_PANIC_FLIP] = enabled }
    }

    suspend fun saveBiometricEnrollment(slotId: String, wrappedBlobBase64: String) {
        store.edit {
            it[KEY_BIO_ENABLED] = true
            it[KEY_BIO_SLOT] = slotId
            it[KEY_BIO_BLOB] = wrappedBlobBase64
        }
    }

    suspend fun clearBiometricEnrollment() {
        store.edit {
            it[KEY_BIO_ENABLED] = false
            it.remove(KEY_BIO_SLOT)
            it.remove(KEY_BIO_BLOB)
        }
    }

    suspend fun setAppLanguage(language: AppLanguage) {
        store.edit { it[KEY_LANGUAGE] = language.name }
    }

    companion object {
        private val KEY_SECURE_SCREEN = booleanPreferencesKey("s_flag")
        private val KEY_AUTO_LOCK = stringPreferencesKey("s_timeout")
        private val KEY_PANIC_SHAKE = booleanPreferencesKey("s_p1")
        private val KEY_PANIC_FLIP = booleanPreferencesKey("s_p2")
        private val KEY_BIO_ENABLED = booleanPreferencesKey("s_b0")
        private val KEY_BIO_SLOT = stringPreferencesKey("s_b1")
        private val KEY_BIO_BLOB = stringPreferencesKey("s_b2")
        private val KEY_LANGUAGE = stringPreferencesKey("s_lang")
    }
}
