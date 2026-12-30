package dev.metricpad.app.feature.settings

import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.metricpad.app.R
import dev.metricpad.app.core.security.AppLanguage
import dev.metricpad.app.core.security.AutoLockTimeout
import dev.metricpad.app.core.security.BiometricKeyManager
import dev.metricpad.app.feature.disguise.TriggerInputMode
import dev.metricpad.app.feature.disguise.ui.labelRes
import dev.metricpad.app.feature.vault.VaultFormatters
import dev.metricpad.app.ui.theme.AppThemeMode
import dev.metricpad.app.ui.theme.LocalMetricPadColors
import kotlinx.coroutines.launch

/**
 * Full monochrome Vault Settings screen.
 * Deniability invariant: Secondary (decoy) space management and Biometric Unlock are strictly
 * hidden whenever the unlocked session role is `SECONDARY`.
 */
@Composable
fun VaultSettingsScreen(
    settingsViewModel: SettingsViewModel,
    onBeforeExternalPickerLaunch: () -> Unit,
    onExternalPickerReturned: () -> Unit,
    onOpenBackupRestore: () -> Unit,
    onBack: () -> Unit
) {
    val state by settingsViewModel.uiState.collectAsStateWithLifecycle()
    val colors = LocalMetricPadColors.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var showChangePassphrase by remember { mutableStateOf(false) }
    var showTriggerSheet by remember { mutableStateOf(false) }
    var showIconSheet by remember { mutableStateOf(false) }
    var showDecoySheet by remember { mutableStateOf(false) }

    val rotateSuccessToast = stringResource(R.string.rotate_success_toast)
    val triggerSavedToast = stringResource(R.string.trigger_settings_saved)
    val iconDoneToast = stringResource(R.string.icon_switcher_done)
    val bioEnabledToast = stringResource(R.string.settings_biometric_enabled_toast)
    val bioDisabledToast = stringResource(R.string.settings_biometric_disabled_toast)
    val bioFailedToast = stringResource(R.string.settings_biometric_failed_toast)
    val bioPromptTitle = stringResource(R.string.biometric_prompt_title)
    val cancelLabel = stringResource(R.string.action_cancel)

    LaunchedEffect(Unit) {
        settingsViewModel.refreshStorageSummary()
    }

    BackHandler(onBack = onBack)

    val showToast: (String) -> Unit = { msg ->
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(msg)
        }
    }

    Scaffold(
        containerColor = colors.background,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.background)
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(bottom = innerPadding.calculateBottomPadding())
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = stringResource(R.string.setup_back_cd),
                        tint = colors.textPrimary
                    )
                }
                Text(
                    text = stringResource(R.string.settings_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.textPrimary
                )
            }
            HorizontalDivider(color = colors.divider)

            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // 1. Security section
                SettingsGroup(title = stringResource(R.string.settings_section_security)) {
                    SettingsNavRow(
                        title = stringResource(R.string.settings_change_passphrase),
                        subtitle = stringResource(R.string.settings_change_passphrase_desc),
                        onClick = { showChangePassphrase = true }
                    )
                    HorizontalDivider(color = colors.divider, thickness = 0.5.dp)

                    Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                        Text(
                            text = stringResource(R.string.settings_auto_lock_title),
                            style = MaterialTheme.typography.bodyLarge,
                            color = colors.textPrimary
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        val timeoutOptions = listOf(
                            AutoLockTimeout.IMMEDIATE_ON_BACKGROUND to R.string.settings_timeout_immediate,
                            AutoLockTimeout.SECONDS_30 to R.string.settings_timeout_30s,
                            AutoLockTimeout.MINUTE_1 to R.string.settings_timeout_1m,
                            AutoLockTimeout.MINUTES_5 to R.string.settings_timeout_5m
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            timeoutOptions.chunked(2).forEach { pair ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    pair.forEach { (option, labelRes) ->
                                        SettingsChoiceChip(
                                            label = stringResource(labelRes),
                                            selected = state.security.autoLockTimeout == option,
                                            onClick = { settingsViewModel.setAutoLockTimeout(option) },
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                }
                            }
                        }
                    }
                    HorizontalDivider(color = colors.divider, thickness = 0.5.dp)

                    SettingsSwitchRow(
                        title = stringResource(R.string.settings_secure_screen_title),
                        subtitle = stringResource(R.string.settings_secure_screen_desc),
                        checked = state.security.secureScreenEnabled,
                        onCheckedChange = settingsViewModel::setSecureScreenEnabled
                    )
                    HorizontalDivider(color = colors.divider, thickness = 0.5.dp)

                    SettingsSwitchRow(
                        title = stringResource(R.string.settings_panic_shake_title),
                        subtitle = stringResource(R.string.settings_panic_shake_desc),
                        checked = state.security.panicShakeEnabled,
                        onCheckedChange = settingsViewModel::setPanicShakeEnabled
                    )
                    HorizontalDivider(color = colors.divider, thickness = 0.5.dp)

                    SettingsSwitchRow(
                        title = stringResource(R.string.settings_panic_flip_title),
                        subtitle = stringResource(R.string.settings_panic_flip_desc),
                        checked = state.security.panicFlipEnabled,
                        onCheckedChange = settingsViewModel::setPanicFlipEnabled
                    )

                    // Biometric unlock visible ONLY in PRIMARY space when strong biometrics exist
                    if (state.isPrimary && state.isStrongBiometricAvailable) {
                        HorizontalDivider(color = colors.divider, thickness = 0.5.dp)
                        SettingsSwitchRow(
                            title = stringResource(R.string.settings_biometric_title),
                            subtitle = stringResource(R.string.settings_biometric_desc),
                            checked = state.security.biometricEnabled,
                            onCheckedChange = { enable ->
                                if (!enable) {
                                    settingsViewModel.disableBiometricUnlock()
                                    showToast(bioDisabledToast)
                                } else {
                                    val activity = context.findFragmentActivity()
                                    if (activity == null) {
                                        showToast(bioFailedToast)
                                        return@SettingsSwitchRow
                                    }
                                    val cipher = runCatching { BiometricKeyManager.createEncryptCipher() }.getOrNull()
                                    if (cipher == null) {
                                        showToast(bioFailedToast)
                                        return@SettingsSwitchRow
                                    }
                                    onBeforeExternalPickerLaunch()
                                    BiometricKeyManager.launchPrompt(
                                        activity = activity,
                                        title = bioPromptTitle,
                                        negativeButtonText = cancelLabel,
                                        cipher = cipher,
                                        onAuthenticated = { authedCipher ->
                                            onExternalPickerReturned()
                                            settingsViewModel.completeBiometricEnrollment(authedCipher) { ok ->
                                                showToast(if (ok) bioEnabledToast else bioFailedToast)
                                            }
                                        },
                                        onCancelledOrError = {
                                            onExternalPickerReturned()
                                            BiometricKeyManager.deleteKey()
                                            showToast(bioFailedToast)
                                        }
                                    )
                                }
                            }
                        )
                    }
                }

                // 2. Disguise & Stealth section
                SettingsGroup(title = stringResource(R.string.settings_section_disguise)) {
                    SettingsNavRow(
                        title = stringResource(R.string.settings_trigger_title),
                        subtitle = stringResource(state.triggerConfig.category.labelRes()),
                        onClick = { showTriggerSheet = true }
                    )
                    HorizontalDivider(color = colors.divider, thickness = 0.5.dp)

                    SettingsNavRow(
                        title = stringResource(R.string.settings_icon_title),
                        subtitle = stringResource(state.activeIconAlias.labelRes),
                        onClick = { showIconSheet = true }
                    )

                    // Secondary (decoy) space management strictly hidden when unlocked as SECONDARY
                    if (state.isPrimary) {
                        HorizontalDivider(color = colors.divider, thickness = 0.5.dp)
                        SettingsNavRow(
                            title = stringResource(R.string.settings_secondary_title),
                            subtitle = stringResource(
                                if (state.hasSecondarySlot) R.string.settings_secondary_desc_configured
                                else R.string.settings_secondary_desc_unconfigured
                            ),
                            onClick = { showDecoySheet = true }
                        )
                    }
                }

                // 3. Backup & Storage section
                SettingsGroup(title = stringResource(R.string.settings_section_backup)) {
                    SettingsNavRow(
                        title = stringResource(R.string.settings_backup_restore_title),
                        subtitle = stringResource(R.string.settings_backup_restore_desc),
                        onClick = onOpenBackupRestore
                    )
                    HorizontalDivider(color = colors.divider, thickness = 0.5.dp)
                    Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                        Text(
                            text = stringResource(R.string.settings_storage_summary_title),
                            style = MaterialTheme.typography.bodyLarge,
                            color = colors.textPrimary
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = stringResource(
                                R.string.settings_storage_summary_value,
                                state.activeItemCount,
                                state.activeNoteCount,
                                VaultFormatters.formatByteSize(state.activeDiskBytes)
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textSecondary
                        )
                    }
                }

                // 4. Preferences section (Converter theme & App language)
                SettingsGroup(title = stringResource(R.string.settings_section_preferences)) {
                    Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                        Text(
                            text = stringResource(R.string.settings_converter_theme_title),
                            style = MaterialTheme.typography.bodyLarge,
                            color = colors.textPrimary
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            val themes = listOf(
                                AppThemeMode.DARK to R.string.prefs_theme_dark,
                                AppThemeMode.LIGHT to R.string.prefs_theme_light,
                                AppThemeMode.SYSTEM to R.string.prefs_theme_system
                            )
                            themes.forEach { (mode, labelRes) ->
                                SettingsChoiceChip(
                                    label = stringResource(labelRes),
                                    selected = state.converterTheme == mode,
                                    onClick = { settingsViewModel.setConverterTheme(mode) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                    HorizontalDivider(color = colors.divider, thickness = 0.5.dp)

                    Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                        Text(
                            text = stringResource(R.string.settings_language_title),
                            style = MaterialTheme.typography.bodyLarge,
                            color = colors.textPrimary
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            val langs = listOf(
                                AppLanguage.SYSTEM to R.string.settings_language_system,
                                AppLanguage.ENGLISH to R.string.settings_language_english,
                                AppLanguage.ARABIC to R.string.settings_language_arabic
                            )
                            langs.forEach { (lang, labelRes) ->
                                SettingsChoiceChip(
                                    label = stringResource(labelRes),
                                    selected = state.security.appLanguage == lang,
                                    onClick = { settingsViewModel.setAppLanguage(lang) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
            }
        }
    }

    if (showChangePassphrase) {
        ChangePassphraseSheet(
            isPinMode = state.triggerConfig.inputMode == TriggerInputMode.KEYPAD_PIN,
            onRotate = settingsViewModel::rotateActivePassphrase,
            onSuccess = { showToast(rotateSuccessToast) },
            onDismiss = { showChangePassphrase = false }
        )
    }

    if (showTriggerSheet) {
        TriggerConfigSheet(
            initial = state.triggerConfig,
            onSave = { updated ->
                settingsViewModel.updateTriggerConfig(updated)
                showToast(triggerSavedToast)
            },
            onDismiss = { showTriggerSheet = false }
        )
    }

    if (showIconSheet) {
        IconSwitcherSheet(
            activeAlias = state.activeIconAlias,
            onConfirmSwitch = { target ->
                if (settingsViewModel.switchLauncherIcon(target)) {
                    showToast(iconDoneToast)
                }
            },
            onDismiss = { showIconSheet = false }
        )
    }

    if (showDecoySheet && state.isPrimary) {
        DecoyManagementSheet(
            hasSecondarySlot = state.hasSecondarySlot,
            isPinMode = state.triggerConfig.inputMode == TriggerInputMode.KEYPAD_PIN,
            onCreateSecondary = settingsViewModel::createSecondarySpace,
            onRotateSecondary = settingsViewModel::rotateSecondaryPassphrase,
            onWipeSecondary = settingsViewModel::wipeSecondarySpace,
            onStatusMessage = showToast,
            onDismiss = { showDecoySheet = false }
        )
    }
}

@Composable
private fun SettingsGroup(
    title: String,
    content: @Composable () -> Unit
) {
    val colors = LocalMetricPadColors.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelMedium,
            color = colors.textSecondary,
            modifier = Modifier.padding(horizontal = 4.dp)
        )
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = colors.surfaceElevated,
            border = BorderStroke(1.dp, colors.divider),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                content()
            }
        }
    }
}

@Composable
private fun SettingsNavRow(
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    val colors = LocalMetricPadColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge, color = colors.textPrimary)
            Spacer(modifier = Modifier.height(2.dp))
            Text(text = subtitle, style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
        }
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = colors.textSecondary
        )
    }
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val colors = LocalMetricPadColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp)
        ) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge, color = colors.textPrimary)
            Spacer(modifier = Modifier.height(2.dp))
            Text(text = subtitle, style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = colors.background,
                checkedTrackColor = colors.textPrimary,
                uncheckedThumbColor = colors.textSecondary,
                uncheckedTrackColor = colors.surface,
                uncheckedBorderColor = colors.divider
            )
        )
    }
}

@Composable
private fun SettingsChoiceChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalMetricPadColors.current
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(8.dp),
        color = if (selected) colors.textPrimary else colors.surface,
        border = BorderStroke(1.dp, if (selected) colors.textPrimary else colors.divider),
        modifier = modifier
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) colors.background else colors.textPrimary,
            textAlign = TextAlign.Center,
            maxLines = 1,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 9.dp)
        )
    }
}

private tailrec fun Context.findFragmentActivity(): FragmentActivity? = when (this) {
    is FragmentActivity -> this
    is ContextWrapper -> baseContext.findFragmentActivity()
    else -> null
}
