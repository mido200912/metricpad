package dev.metricpad.app

import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowManager
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import dev.metricpad.app.core.security.AutoLockTimeout
import dev.metricpad.app.core.security.BiometricKeyInvalidatedException
import dev.metricpad.app.core.security.BiometricKeyManager
import dev.metricpad.app.core.security.PanicSensorMonitor
import dev.metricpad.app.core.security.SecuritySettings
import dev.metricpad.app.core.storage.VaultSessionState
import dev.metricpad.app.feature.disguise.ConverterViewModel
import dev.metricpad.app.feature.disguise.StealthTriggerDetector
import dev.metricpad.app.feature.disguise.TriggerConfig
import dev.metricpad.app.feature.disguise.ui.ConverterScreen
import dev.metricpad.app.feature.settings.SettingsViewModel
import dev.metricpad.app.feature.vault.VaultViewModel
import dev.metricpad.app.feature.vault.notes.NotesViewModel
import dev.metricpad.app.feature.vault.ui.DiscreetCodePromptDialog
import dev.metricpad.app.feature.vault.ui.VaultSetupScreen
import dev.metricpad.app.feature.vault.ui.VaultShellScreen
import dev.metricpad.app.core.crypto.CryptoBytes
import dev.metricpad.app.ui.theme.AppThemeMode
import dev.metricpad.app.ui.theme.MetricPadTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

class MainActivity : AppCompatActivity() {

    private val awaitingExternalPickerResult = AtomicBoolean(false)
    private var navControllerRef: NavHostController? = null
    private var converterVmRef: ConverterViewModel? = null
    private var panicSensorMonitor: PanicSensorMonitor? = null

    @Volatile
    private var latestSecuritySettings: SecuritySettings = SecuritySettings()

    @Volatile
    private var isActivityResumed: Boolean = false

    private val container: AppContainer
        get() = (application as MetricPadApplication).container

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        panicSensorMonitor = PanicSensorMonitor(this) {
            runOnUiThread { lockAndResetToCover() }
        }

        val appContainer = container

        setContent {
            val scope = rememberCoroutineScope()
            val navController = rememberNavController()
            navControllerRef = navController

            val triggerConfig by appContainer.triggerPrefsRepo.triggerConfig
                .collectAsStateWithLifecycle(initialValue = TriggerConfig())
            val securitySettings by appContainer.securityPrefsRepo.settings
                .collectAsStateWithLifecycle(initialValue = SecuritySettings())
            val isSetupComplete by appContainer.sessionManager.isSetupComplete()
                .collectAsStateWithLifecycle(initialValue = false)
            val sessionState by appContainer.sessionManager.sessionState
                .collectAsStateWithLifecycle()

            latestSecuritySettings = securitySettings
            val isUnlocked = sessionState is VaultSessionState.Unlocked

            // Dynamically apply FLAG_SECURE strictly while unlocked & enabled; clear on converter.
            LaunchedEffect(isUnlocked, securitySettings.secureScreenEnabled) {
                applySecureScreenFlag(isUnlocked && securitySettings.secureScreenEnabled)
            }

            // Keep panic accelerometer sensor bound strictly to unlocked + resumed + toggle ON.
            LaunchedEffect(
                isUnlocked,
                isActivityResumed,
                securitySettings.panicShakeEnabled,
                securitySettings.panicFlipEnabled
            ) {
                syncPanicSensor()
            }

            // Foreground inactivity timer for timed auto-lock modes (30s, 1m, 5m).
            LaunchedEffect(isUnlocked, securitySettings.autoLockTimeout) {
                if (!isUnlocked) return@LaunchedEffect
                appContainer.autoLockController.resetOnUnlock()
                val timeout = securitySettings.autoLockTimeout
                if (timeout == AutoLockTimeout.IMMEDIATE_ON_BACKGROUND) return@LaunchedEffect

                while (true) {
                    val remaining = appContainer.autoLockController.remainingUntilLockMs(timeout)
                    if (remaining <= 0L) {
                        lockAndResetToCover()
                        break
                    }
                    delay(remaining.coerceIn(500L, 5_000L))
                }
            }

            var showPassphrasePrompt by remember { mutableStateOf(false) }

            val latestTriggerConfig = remember { mutableStateOf(triggerConfig) }
            latestTriggerConfig.value = triggerConfig
            val latestSetupComplete = remember { mutableStateOf(isSetupComplete) }
            latestSetupComplete.value = isSetupComplete

            val navigateToUnlockedVault: () -> Unit = remember {
                {
                    appContainer.autoLockController.resetOnUnlock()
                    applySecureScreenFlag(latestSecuritySettings.secureScreenEnabled)
                    converterVmRef?.onClear()
                    navController.navigate(ROUTE_VAULT) {
                        popUpTo(ROUTE_CONVERTER) { inclusive = false }
                        launchSingleTop = true
                    }
                }
            }

            val attemptUnlock: (CharArray) -> Unit = remember {
                { candidate ->
                    scope.launch {
                        val unlocked = appContainer.sessionManager.unlock(candidate)
                        if (unlocked) {
                            navigateToUnlockedVault()
                        }
                    }
                }
            }

            val attemptStealthBiometricUnlock: () -> Boolean = remember {
                {
                    val sec = latestSecuritySettings
                    val slotId = sec.biometricSlotId
                    val wrappedBlob = sec.biometricWrappedBlob
                    if (!sec.biometricEnabled || slotId == null || wrappedBlob == null ||
                        !BiometricKeyManager.isStrongBiometricAvailable(this@MainActivity)
                    ) {
                        false
                    } else {
                        val cipher = try {
                            BiometricKeyManager.createDecryptCipher(wrappedBlob)
                        } catch (_: BiometricKeyInvalidatedException) {
                            BiometricKeyManager.deleteKey()
                            scope.launch { appContainer.securityPrefsRepo.clearBiometricEnrollment() }
                            null
                        }

                        if (cipher == null) {
                            false
                        } else {
                            BiometricKeyManager.launchPrompt(
                                activity = this@MainActivity,
                                title = getString(R.string.biometric_prompt_title),
                                negativeButtonText = getString(R.string.action_cancel),
                                cipher = cipher,
                                onAuthenticated = { authedCipher ->
                                    scope.launch {
                                        var dek: ByteArray? = null
                                        try {
                                            dek = try {
                                                BiometricKeyManager.decryptDekWithAuthenticatedCipher(
                                                    authedCipher,
                                                    wrappedBlob
                                                )
                                            } catch (c: CancellationException) {
                                                throw c
                                            } catch (_: Throwable) {
                                                null
                                            }
                                            if (dek != null) {
                                                val ok = appContainer.sessionManager.unlockWithBiometricDek(slotId, dek)
                                                if (ok) {
                                                    navigateToUnlockedVault()
                                                }
                                            }
                                        } finally {
                                            CryptoBytes.wipe(dek)
                                        }
                                    }
                                },
                                onCancelledOrError = {
                                    // Return silently to converter with zero vault hints.
                                }
                            )
                            true
                        }
                    }
                }
            }

            val triggerBridge = remember {
                StealthTriggerDetector(
                    configProvider = { latestTriggerConfig.value },
                    isConfiguredProvider = { latestSetupComplete.value },
                    onAttemptKeypadUnlock = attemptUnlock,
                    onRequestPassphrasePrompt = { showPassphrasePrompt = true },
                    onEmptyInputTrigger = attemptStealthBiometricUnlock
                )
            }

            val converterViewModel: ConverterViewModel = viewModel(
                factory = ConverterViewModel.factory(
                    prefsRepo = appContainer.converterPrefsRepo,
                    triggerBridge = triggerBridge
                )
            )
            converterVmRef = converterViewModel

            val vaultViewModel: VaultViewModel = viewModel(
                factory = VaultViewModel.factory(
                    appContext = applicationContext,
                    sessionManager = appContainer.sessionManager,
                    thumbnailCache = appContainer.thumbnailCache,
                    importEngine = appContainer.importEngine,
                    sourceReader = appContainer.importSourceReader,
                    exporter = appContainer.exporter,
                    triggerPrefsRepo = appContainer.triggerPrefsRepo
                )
            )

            val notesViewModel: NotesViewModel = viewModel(
                factory = NotesViewModel.factory(
                    sessionManager = appContainer.sessionManager,
                    appScope = appContainer.appScope
                )
            )

            val settingsViewModel: SettingsViewModel = viewModel(
                factory = SettingsViewModel.factory(
                    appContext = applicationContext,
                    sessionManager = appContainer.sessionManager,
                    securityPrefsRepo = appContainer.securityPrefsRepo,
                    triggerPrefsRepo = appContainer.triggerPrefsRepo,
                    converterPrefsRepo = appContainer.converterPrefsRepo,
                    backupExporter = appContainer.backupExporter,
                    backupImporter = appContainer.backupImporter
                )
            )

            val converterState by converterViewModel.uiState.collectAsStateWithLifecycle()
            val systemDark = isSystemInDarkTheme()
            val activeTheme = if (isUnlocked) AppThemeMode.DARK else converterState.themeMode
            val useDarkBars = when (activeTheme) {
                AppThemeMode.DARK -> true
                AppThemeMode.LIGHT -> false
                AppThemeMode.SYSTEM -> systemDark
            }

            LaunchedEffect(useDarkBars) {
                val style = if (useDarkBars) {
                    SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                } else {
                    SystemBarStyle.light(
                        android.graphics.Color.TRANSPARENT,
                        android.graphics.Color.TRANSPARENT
                    )
                }
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            }

            MetricPadTheme(themeMode = activeTheme) {
                NavHost(
                    navController = navController,
                    startDestination = ROUTE_CONVERTER
                ) {
                    composable(ROUTE_CONVERTER) {
                        ConverterScreen(
                            viewModel = converterViewModel,
                            onVersionSetupTriggered = {
                                if (!latestSetupComplete.value) {
                                    navController.navigate(ROUTE_SETUP) {
                                        launchSingleTop = true
                                    }
                                }
                            }
                        )
                    }

                    composable(ROUTE_SETUP) {
                        VaultSetupScreen(
                            sessionManager = appContainer.sessionManager,
                            triggerPrefsRepo = appContainer.triggerPrefsRepo,
                            onSetupComplete = {
                                converterVmRef?.onClear()
                                navController.popBackStack(ROUTE_CONVERTER, inclusive = false)
                            },
                            onCancel = {
                                navController.popBackStack(ROUTE_CONVERTER, inclusive = false)
                            }
                        )
                    }

                    composable(ROUTE_VAULT) {
                        VaultShellScreen(
                            vaultViewModel = vaultViewModel,
                            notesViewModel = notesViewModel,
                            settingsViewModel = settingsViewModel,
                            fileStore = appContainer.fileStore,
                            sessionManager = appContainer.sessionManager,
                            imageDecoder = appContainer.imageDecoder,
                            onBeforeExternalPickerLaunch = {
                                awaitingExternalPickerResult.set(true)
                            },
                            onExternalPickerReturned = {
                                awaitingExternalPickerResult.set(false)
                            },
                            onLockedReturnToCover = {
                                lockAndResetToCover()
                            }
                        )
                    }
                }

                if (showPassphrasePrompt) {
                    DiscreetCodePromptDialog(
                        onSubmit = { chars -> attemptUnlock(chars) },
                        onDismiss = { showPassphrasePrompt = false }
                    )
                }
            }
        }
    }

    override fun dispatchTouchEvent(ev: MotionEvent?): Boolean {
        if (container.sessionManager.sessionState.value is VaultSessionState.Unlocked) {
            container.autoLockController.recordInteraction()
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (container.sessionManager.sessionState.value is VaultSessionState.Unlocked) {
            container.autoLockController.recordInteraction()
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onStart() {
        super.onStart()
        // Synchronous timeout check BEFORE vault content can render on resume.
        enforceTimedExpirationIfNeeded()
    }

    override fun onResume() {
        super.onResume()
        isActivityResumed = true
        awaitingExternalPickerResult.set(false)
        enforceTimedExpirationIfNeeded()
        syncPanicSensor()
    }

    override fun onPause() {
        super.onPause()
        isActivityResumed = false
        panicSensorMonitor?.stopListening()
    }

    override fun onStop() {
        super.onStop()
        panicSensorMonitor?.stopListening()
        val shouldLock = container.autoLockController.shouldLockOnStop(
            timeout = latestSecuritySettings.autoLockTimeout,
            isChangingConfigurations = isChangingConfigurations,
            awaitingExternalPicker = awaitingExternalPickerResult.get()
        )
        if (shouldLock && container.sessionManager.sessionState.value is VaultSessionState.Unlocked) {
            lockAndResetToCover()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        panicSensorMonitor?.stopListening()
        panicSensorMonitor = null
    }

    private fun enforceTimedExpirationIfNeeded() {
        val unlocked = container.sessionManager.sessionState.value is VaultSessionState.Unlocked
        if (unlocked && container.autoLockController.isExpired(latestSecuritySettings.autoLockTimeout)) {
            lockAndResetToCover()
        }
    }

    private fun lockAndResetToCover() {
        panicSensorMonitor?.stopListening()
        if (container.sessionManager.sessionState.value is VaultSessionState.Unlocked) {
            container.sessionManager.lock()
        }
        applySecureScreenFlag(false)
        converterVmRef?.onClear()
        lifecycleScope.launch {
            navControllerRef?.popBackStack(ROUTE_CONVERTER, inclusive = false)
        }
    }

    private fun syncPanicSensor() {
        val isUnlocked = container.sessionManager.sessionState.value is VaultSessionState.Unlocked
        panicSensorMonitor?.updateState(
            isUnlocked = isUnlocked,
            isResumed = isActivityResumed,
            shakeEnabled = latestSecuritySettings.panicShakeEnabled,
            flipEnabled = latestSecuritySettings.panicFlipEnabled
        )
    }

    private fun applySecureScreenFlag(secure: Boolean) {
        if (secure) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    companion object {
        const val ROUTE_CONVERTER = "converter"
        const val ROUTE_SETUP = "local_setup"
        const val ROUTE_VAULT = "local_space"
    }
}
