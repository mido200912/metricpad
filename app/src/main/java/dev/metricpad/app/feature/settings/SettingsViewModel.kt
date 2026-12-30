package dev.metricpad.app.feature.settings

import android.content.Context
import android.net.Uri
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import dev.metricpad.app.core.backup.BackupExportProgress
import dev.metricpad.app.core.backup.BackupExportSummary
import dev.metricpad.app.core.backup.BackupSelection
import dev.metricpad.app.core.backup.DuplicatePolicy
import dev.metricpad.app.core.backup.RestoreProgress
import dev.metricpad.app.core.backup.RestoreSummary
import dev.metricpad.app.core.backup.VaultBackupExporter
import dev.metricpad.app.core.backup.VaultBackupImporter
import dev.metricpad.app.core.security.AppLanguage
import dev.metricpad.app.core.security.AutoLockTimeout
import dev.metricpad.app.core.security.BiometricKeyManager
import dev.metricpad.app.core.security.IconAliasManager
import dev.metricpad.app.core.security.LauncherIconAlias
import dev.metricpad.app.core.security.SecurityPreferencesRepository
import dev.metricpad.app.core.security.SecuritySettings
import dev.metricpad.app.core.storage.VaultFolder
import dev.metricpad.app.core.storage.VaultSessionManager
import dev.metricpad.app.core.storage.VaultSessionState
import dev.metricpad.app.core.storage.VaultSlotRole
import dev.metricpad.app.feature.disguise.TriggerConfig
import dev.metricpad.app.feature.disguise.data.ConverterPreferencesRepository
import dev.metricpad.app.feature.disguise.data.TriggerPreferencesRepository
import dev.metricpad.app.ui.theme.AppThemeMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.crypto.Cipher

data class SettingsUiState(
    val isUnlocked: Boolean = false,
    val isPrimary: Boolean = false,
    val hasSecondarySlot: Boolean = false,
    val activeSlotId: String? = null,
    val activeFolders: List<VaultFolder> = emptyList(),
    val activeItemCount: Int = 0,
    val activeNoteCount: Int = 0,
    val activeDiskBytes: Long = 0L,
    val security: SecuritySettings = SecuritySettings(),
    val triggerConfig: TriggerConfig = TriggerConfig(),
    val converterTheme: AppThemeMode = AppThemeMode.DARK,
    val activeIconAlias: LauncherIconAlias = LauncherIconAlias.METRIC_PAD,
    val isStrongBiometricAvailable: Boolean = false
)

sealed interface BackupOperationState {
    data object Idle : BackupOperationState
    data class Exporting(val progress: BackupExportProgress) : BackupOperationState
    data class ExportDone(val summary: BackupExportSummary) : BackupOperationState
    data class Restoring(val progress: RestoreProgress) : BackupOperationState
    data class RestoreDone(val summary: RestoreSummary) : BackupOperationState
    data class Failed(val error: Throwable) : BackupOperationState
}

class SettingsViewModel(
    private val appContext: Context,
    private val sessionManager: VaultSessionManager,
    private val securityPrefsRepo: SecurityPreferencesRepository,
    private val triggerPrefsRepo: TriggerPreferencesRepository,
    private val converterPrefsRepo: ConverterPreferencesRepository,
    private val backupExporter: VaultBackupExporter,
    private val backupImporter: VaultBackupImporter
) : ViewModel() {

    private val activeDiskBytesFlow = MutableStateFlow(0L)
    private val activeAliasFlow = MutableStateFlow(IconAliasManager.getActiveAlias(appContext))

    private val _backupOpState = MutableStateFlow<BackupOperationState>(BackupOperationState.Idle)
    val backupOpState: StateFlow<BackupOperationState> = _backupOpState.asStateFlow()

    private var activeBackupJob: Job? = null

    val uiState: StateFlow<SettingsUiState> = combine(
        sessionManager.sessionState,
        securityPrefsRepo.settings,
        triggerPrefsRepo.triggerConfig,
        converterPrefsRepo.preferences,
        activeDiskBytesFlow,
        activeAliasFlow
    ) { values ->
        val session = values[0] as VaultSessionState
        val security = values[1] as SecuritySettings
        val trigger = values[2] as TriggerConfig
        val converterPrefs = values[3] as dev.metricpad.app.feature.disguise.data.ConverterPreferences
        val diskBytes = values[4] as Long
        val alias = values[5] as LauncherIconAlias

        val unlocked = session as? VaultSessionState.Unlocked
        SettingsUiState(
            isUnlocked = unlocked != null,
            isPrimary = unlocked?.role == VaultSlotRole.PRIMARY,
            hasSecondarySlot = unlocked?.hasSecondarySlot == true,
            activeSlotId = unlocked?.slotId,
            activeFolders = unlocked?.folders ?: emptyList(),
            activeItemCount = unlocked?.items?.size ?: 0,
            activeNoteCount = unlocked?.notes?.size ?: 0,
            activeDiskBytes = diskBytes,
            security = security,
            triggerConfig = trigger,
            converterTheme = converterPrefs.themeMode,
            activeIconAlias = alias,
            isStrongBiometricAvailable = BiometricKeyManager.isStrongBiometricAvailable(appContext)
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SettingsUiState())

    init {
        viewModelScope.launch {
            sessionManager.sessionState.collect { state ->
                if (state is VaultSessionState.Unlocked) {
                    activeDiskBytesFlow.value = sessionManager.computeActiveSlotDiskUsageBytes()
                } else {
                    activeBackupJob?.cancel()
                    activeBackupJob = null
                    _backupOpState.value = BackupOperationState.Idle
                    activeDiskBytesFlow.value = 0L
                }
            }
        }
    }

    fun refreshStorageSummary() {
        viewModelScope.launch {
            activeDiskBytesFlow.value = sessionManager.computeActiveSlotDiskUsageBytes()
            activeAliasFlow.value = IconAliasManager.getActiveAlias(appContext)
        }
    }

    fun setSecureScreenEnabled(enabled: Boolean) {
        viewModelScope.launch { securityPrefsRepo.setSecureScreenEnabled(enabled) }
    }

    fun setAutoLockTimeout(timeout: AutoLockTimeout) {
        viewModelScope.launch { securityPrefsRepo.setAutoLockTimeout(timeout) }
    }

    fun setPanicShakeEnabled(enabled: Boolean) {
        viewModelScope.launch { securityPrefsRepo.setPanicShakeEnabled(enabled) }
    }

    fun setPanicFlipEnabled(enabled: Boolean) {
        viewModelScope.launch { securityPrefsRepo.setPanicFlipEnabled(enabled) }
    }

    fun setConverterTheme(mode: AppThemeMode) {
        viewModelScope.launch { converterPrefsRepo.setThemeMode(mode) }
    }

    fun updateTriggerConfig(config: TriggerConfig) {
        viewModelScope.launch { triggerPrefsRepo.saveConfig(config) }
    }

    fun setAppLanguage(language: AppLanguage) {
        viewModelScope.launch {
            securityPrefsRepo.setAppLanguage(language)
            val locales = if (language.localeTag == null) {
                LocaleListCompat.getEmptyLocaleList()
            } else {
                LocaleListCompat.forLanguageTags(language.localeTag)
            }
            AppCompatDelegate.setApplicationLocales(locales)
        }
    }

    fun switchLauncherIcon(target: LauncherIconAlias): Boolean {
        val ok = IconAliasManager.switchAlias(appContext, target)
        if (ok) {
            activeAliasFlow.value = target
        }
        return ok
    }

    fun completeBiometricEnrollment(authenticatedCipher: Cipher, onDone: (Boolean) -> Unit) {
        viewModelScope.launch {
            val wrapped = try {
                sessionManager.withActiveDek { slotId, dek ->
                    slotId to BiometricKeyManager.encryptDekWithAuthenticatedCipher(authenticatedCipher, dek)
                }
            } catch (c: CancellationException) {
                BiometricKeyManager.deleteKey()
                throw c
            } catch (_: Throwable) {
                null
            }

            if (wrapped != null) {
                securityPrefsRepo.saveBiometricEnrollment(wrapped.first, wrapped.second)
                onDone(true)
            } else {
                BiometricKeyManager.deleteKey()
                onDone(false)
            }
        }
    }

    fun disableBiometricUnlock() {
        viewModelScope.launch {
            BiometricKeyManager.deleteKey()
            securityPrefsRepo.clearBiometricEnrollment()
        }
    }

    suspend fun rotateActivePassphrase(
        current: CharArray,
        newPass: CharArray
    ): Result<Unit> = sessionManager.rotatePassphrase(current, newPass)

    suspend fun createSecondarySpace(passphrase: CharArray): Result<Unit> =
        sessionManager.createSecondaryVault(passphrase)

    suspend fun rotateSecondaryPassphrase(
        current: CharArray,
        newPass: CharArray
    ): Result<Unit> = sessionManager.rotateSecondaryPassphrase(current, newPass)

    suspend fun wipeSecondarySpace(optionalCode: CharArray?): Result<Unit> =
        sessionManager.wipeSecondarySpace(optionalCode)

    fun startBackupExport(
        destinationUri: Uri,
        backupPassphrase: CharArray,
        selection: BackupSelection
    ) {
        if (activeBackupJob?.isActive == true) return
        activeBackupJob = viewModelScope.launch {
            _backupOpState.value = BackupOperationState.Exporting(
                BackupExportProgress(0, 0, 0L, 0L)
            )
            try {
                val summary = backupExporter.exportToUri(
                    context = appContext,
                    destinationUri = destinationUri,
                    backupPassphrase = backupPassphrase,
                    selection = selection,
                    onProgress = { progress ->
                        _backupOpState.value = BackupOperationState.Exporting(progress)
                    }
                )
                _backupOpState.value = BackupOperationState.ExportDone(summary)
            } catch (c: CancellationException) {
                _backupOpState.value = BackupOperationState.Idle
                throw c
            } catch (t: Throwable) {
                _backupOpState.value = BackupOperationState.Failed(t)
            }
        }
    }

    fun startBackupRestore(
        sourceUri: Uri,
        backupPassphrase: CharArray,
        policy: DuplicatePolicy
    ) {
        if (activeBackupJob?.isActive == true) return
        activeBackupJob = viewModelScope.launch {
            _backupOpState.value = BackupOperationState.Restoring(RestoreProgress(0, 0, ""))
            try {
                val summary = backupImporter.importFromUri(
                    context = appContext,
                    sourceUri = sourceUri,
                    backupPassphrase = backupPassphrase,
                    duplicatePolicy = policy,
                    onProgress = { progress ->
                        _backupOpState.value = BackupOperationState.Restoring(progress)
                    }
                )
                activeDiskBytesFlow.value = sessionManager.computeActiveSlotDiskUsageBytes()
                _backupOpState.value = BackupOperationState.RestoreDone(summary)
            } catch (c: CancellationException) {
                _backupOpState.value = BackupOperationState.Idle
                throw c
            } catch (t: Throwable) {
                _backupOpState.value = BackupOperationState.Failed(t)
            }
        }
    }

    fun cancelBackupOperation() {
        activeBackupJob?.cancel()
        activeBackupJob = null
        _backupOpState.value = BackupOperationState.Idle
    }

    fun clearBackupState() {
        _backupOpState.value = BackupOperationState.Idle
    }

    companion object {
        fun factory(
            appContext: Context,
            sessionManager: VaultSessionManager,
            securityPrefsRepo: SecurityPreferencesRepository,
            triggerPrefsRepo: TriggerPreferencesRepository,
            converterPrefsRepo: ConverterPreferencesRepository,
            backupExporter: VaultBackupExporter,
            backupImporter: VaultBackupImporter
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return SettingsViewModel(
                    appContext = appContext,
                    sessionManager = sessionManager,
                    securityPrefsRepo = securityPrefsRepo,
                    triggerPrefsRepo = triggerPrefsRepo,
                    converterPrefsRepo = converterPrefsRepo,
                    backupExporter = backupExporter,
                    backupImporter = backupImporter
                ) as T
            }
        }
    }
}
