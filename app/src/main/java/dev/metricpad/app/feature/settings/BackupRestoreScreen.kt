package dev.metricpad.app.feature.settings

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.metricpad.app.R
import dev.metricpad.app.core.backup.BackupSelection
import dev.metricpad.app.core.backup.DuplicatePolicy
import dev.metricpad.app.core.crypto.AuthenticationFailedException
import dev.metricpad.app.core.crypto.InvalidFormatException
import dev.metricpad.app.core.crypto.TruncatedDataException
import dev.metricpad.app.ui.theme.LocalMetricPadColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun BackupRestoreScreen(
    settingsViewModel: SettingsViewModel,
    onBeforeExternalPickerLaunch: () -> Unit,
    onExternalPickerReturned: () -> Unit,
    onBack: () -> Unit
) {
    val state by settingsViewModel.uiState.collectAsStateWithLifecycle()
    val opState by settingsViewModel.backupOpState.collectAsStateWithLifecycle()
    val colors = LocalMetricPadColors.current

    var activeTab by remember { mutableIntStateOf(0) } // 0 = Export, 1 = Restore

    // Export form state
    var fullScope by remember { mutableStateOf(true) }
    var selectedFolderIds by remember(state.activeFolders) {
        mutableStateOf(state.activeFolders.map { it.id }.toSet())
    }
    var includeUncategorized by remember { mutableStateOf(true) }
    var includeNotes by remember { mutableStateOf(true) }
    var exportPassphrase by remember { mutableStateOf("") }
    var exportConfirm by remember { mutableStateOf("") }
    var exportError by remember { mutableStateOf<String?>(null) }
    var pendingExportSelection by remember { mutableStateOf<BackupSelection?>(null) }

    // Restore form state
    var selectedRestoreUri by remember { mutableStateOf<Uri?>(null) }
    var restorePassphrase by remember { mutableStateOf("") }
    var duplicatePolicy by remember { mutableStateOf(DuplicatePolicy.SKIP_DUPLICATES) }
    var restoreError by remember { mutableStateOf<String?>(null) }

    val errMin6 = stringResource(R.string.backup_err_min_6)
    val errMismatch = stringResource(R.string.setup_err_mismatch)

    DisposableEffect(Unit) {
        onDispose {
            exportPassphrase = ""
            exportConfirm = ""
            restorePassphrase = ""
            settingsViewModel.clearBackupState()
        }
    }

    val isBusy = opState is BackupOperationState.Exporting || opState is BackupOperationState.Restoring

    BackHandler(enabled = !isBusy) { onBack() }

    val createBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        onExternalPickerReturned()
        val sel = pendingExportSelection
        pendingExportSelection = null
        val pass = exportPassphrase
        if (uri != null && sel != null && pass.length >= 6) {
            exportPassphrase = ""
            exportConfirm = ""
            settingsViewModel.startBackupExport(uri, pass.toCharArray(), sel)
        }
    }

    val openBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        onExternalPickerReturned()
        if (uri != null) {
            selectedRestoreUri = uri
            restoreError = null
        }
    }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = colors.textPrimary,
        unfocusedBorderColor = colors.divider,
        focusedTextColor = colors.textPrimary,
        unfocusedTextColor = colors.textPrimary,
        focusedLabelColor = colors.textPrimary,
        unfocusedLabelColor = colors.textSecondary,
        cursorColor = colors.textPrimary
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        // Top bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack, enabled = !isBusy) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = stringResource(R.string.setup_back_cd),
                    tint = colors.textPrimary
                )
            }
            Text(
                text = stringResource(R.string.backup_screen_title),
                style = MaterialTheme.typography.titleMedium,
                color = colors.textPrimary
            )
        }
        HorizontalDivider(color = colors.divider)

        // Export / Restore segmented switcher
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SegmentButton(
                label = stringResource(R.string.backup_tab_export),
                selected = activeTab == 0,
                onClick = { if (!isBusy) activeTab = 0 },
                modifier = Modifier.weight(1f)
            )
            SegmentButton(
                label = stringResource(R.string.backup_tab_restore),
                selected = activeTab == 1,
                onClick = { if (!isBusy) activeTab = 1 },
                modifier = Modifier.weight(1f)
            )
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (activeTab == 0) {
                // Export Scope
                Text(
                    text = stringResource(R.string.backup_scope_section),
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.textSecondary
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SegmentButton(
                        label = stringResource(R.string.backup_scope_full),
                        selected = fullScope,
                        onClick = { fullScope = true },
                        modifier = Modifier.weight(1f)
                    )
                    SegmentButton(
                        label = stringResource(R.string.backup_scope_selected),
                        selected = !fullScope,
                        onClick = { fullScope = false },
                        modifier = Modifier.weight(1f)
                    )
                }

                if (!fullScope) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = colors.surfaceElevated,
                        border = BorderStroke(1.dp, colors.divider),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
                            ScopeCheckRow(
                                label = stringResource(R.string.backup_include_uncategorized),
                                checked = includeUncategorized,
                                onToggle = { includeUncategorized = it }
                            )
                            ScopeCheckRow(
                                label = stringResource(R.string.backup_include_notes),
                                checked = includeNotes,
                                onToggle = { includeNotes = it }
                            )
                            state.activeFolders.forEach { folder ->
                                val isChecked = folder.id in selectedFolderIds
                                ScopeCheckRow(
                                    label = folder.meta.name,
                                    checked = isChecked,
                                    onToggle = { checked ->
                                        selectedFolderIds = if (checked) {
                                            selectedFolderIds + folder.id
                                        } else {
                                            selectedFolderIds - folder.id
                                        }
                                    }
                                )
                            }
                        }
                    }
                }

                // Backup passphrase
                Text(
                    text = stringResource(R.string.backup_passphrase_section),
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.textSecondary
                )
                Text(
                    text = stringResource(R.string.backup_passphrase_note),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary
                )

                OutlinedTextField(
                    value = exportPassphrase,
                    onValueChange = {
                        exportPassphrase = it.take(128)
                        exportError = null
                    },
                    label = { Text(stringResource(R.string.backup_passphrase_label)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth()
                )

                if (exportPassphrase.isNotEmpty()) {
                    val strengthRes = evaluatePassphraseStrengthRes(exportPassphrase)
                    Text(
                        text = stringResource(R.string.backup_strength_label, stringResource(strengthRes)),
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.textSecondary
                    )
                }

                OutlinedTextField(
                    value = exportConfirm,
                    onValueChange = {
                        exportConfirm = it.take(128)
                        exportError = null
                    },
                    label = { Text(stringResource(R.string.backup_passphrase_confirm_label)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth()
                )

                exportError?.let { msg ->
                    Text(text = msg, style = MaterialTheme.typography.bodyMedium, color = colors.destructive)
                }

                Button(
                    enabled = !isBusy,
                    onClick = {
                        when {
                            exportPassphrase.length < 6 -> exportError = errMin6
                            exportPassphrase != exportConfirm -> exportError = errMismatch
                            else -> {
                                exportError = null
                                pendingExportSelection = if (fullScope) {
                                    BackupSelection(
                                        selectedFolderIds = null,
                                        includeUncategorized = true,
                                        includeNotes = true
                                    )
                                } else {
                                    BackupSelection(
                                        selectedFolderIds = selectedFolderIds,
                                        includeUncategorized = includeUncategorized,
                                        includeNotes = includeNotes
                                    )
                                }
                                val stamp = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
                                onBeforeExternalPickerLaunch()
                                createBackupLauncher.launch("metricpad-backup-$stamp.mpbak")
                            }
                        }
                    },
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.textPrimary,
                        contentColor = colors.background
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                ) {
                    Text(stringResource(R.string.backup_export_action))
                }
            } else {
                // Restore section
                Text(
                    text = stringResource(R.string.restore_file_section),
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.textSecondary
                )
                OutlinedButton(
                    enabled = !isBusy,
                    onClick = {
                        onBeforeExternalPickerLaunch()
                        openBackupLauncher.launch(arrayOf("*/*"))
                    },
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, colors.divider),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                ) {
                    Text(
                        text = stringResource(
                            if (selectedRestoreUri == null) R.string.restore_choose_file
                            else R.string.restore_file_selected
                        ),
                        color = colors.textPrimary
                    )
                }

                Text(
                    text = stringResource(R.string.backup_passphrase_section),
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.textSecondary
                )
                OutlinedTextField(
                    value = restorePassphrase,
                    onValueChange = {
                        restorePassphrase = it.take(128)
                        restoreError = null
                    },
                    label = { Text(stringResource(R.string.backup_passphrase_label)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth()
                )

                Text(
                    text = stringResource(R.string.restore_duplicate_section),
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.textSecondary
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SegmentButton(
                        label = stringResource(R.string.restore_policy_skip),
                        selected = duplicatePolicy == DuplicatePolicy.SKIP_DUPLICATES,
                        onClick = { duplicatePolicy = DuplicatePolicy.SKIP_DUPLICATES },
                        modifier = Modifier.weight(1f)
                    )
                    SegmentButton(
                        label = stringResource(R.string.restore_policy_copies),
                        selected = duplicatePolicy == DuplicatePolicy.IMPORT_AS_COPIES,
                        onClick = { duplicatePolicy = DuplicatePolicy.IMPORT_AS_COPIES },
                        modifier = Modifier.weight(1f)
                    )
                }

                restoreError?.let { msg ->
                    Text(text = msg, style = MaterialTheme.typography.bodyMedium, color = colors.destructive)
                }

                Button(
                    enabled = !isBusy && selectedRestoreUri != null,
                    onClick = {
                        val uri = selectedRestoreUri ?: return@Button
                        if (restorePassphrase.isEmpty()) {
                            restoreError = errMin6
                            return@Button
                        }
                        val pass = restorePassphrase
                        restorePassphrase = ""
                        restoreError = null
                        settingsViewModel.startBackupRestore(uri, pass.toCharArray(), duplicatePolicy)
                    },
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.textPrimary,
                        contentColor = colors.background
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                ) {
                    Text(stringResource(R.string.restore_action))
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }

    // Live progress & completion dialogs
    when (val op = opState) {
        is BackupOperationState.Exporting -> {
            val p = op.progress
            AlertDialog(
                onDismissRequest = {},
                containerColor = colors.surfaceElevated,
                titleContentColor = colors.textPrimary,
                textContentColor = colors.textSecondary,
                title = { Text(stringResource(R.string.backup_exporting_title)) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (p.totalItems > 0) {
                            Text(stringResource(R.string.backup_exporting_item, p.currentItemIndex, p.totalItems))
                        }
                        if (p.totalBytes > 0L) {
                            val frac = (p.bytesProcessed.toFloat() / p.totalBytes.toFloat()).coerceIn(0f, 1f)
                            LinearProgressIndicator(
                                progress = { frac },
                                color = colors.textPrimary,
                                trackColor = colors.divider,
                                modifier = Modifier.fillMaxWidth()
                            )
                        } else {
                            LinearProgressIndicator(
                                color = colors.textPrimary,
                                trackColor = colors.divider,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = settingsViewModel::cancelBackupOperation) {
                        Text(stringResource(R.string.action_cancel), color = colors.destructive)
                    }
                }
            )
        }

        is BackupOperationState.Restoring -> {
            val p = op.progress
            AlertDialog(
                onDismissRequest = {},
                containerColor = colors.surfaceElevated,
                titleContentColor = colors.textPrimary,
                textContentColor = colors.textSecondary,
                title = { Text(stringResource(R.string.restore_running_title)) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (p.totalItems > 0) {
                            Text(stringResource(R.string.restore_running_item, p.processedItems, p.totalItems))
                            val frac = (p.processedItems.toFloat() / p.totalItems.toFloat()).coerceIn(0f, 1f)
                            LinearProgressIndicator(
                                progress = { frac },
                                color = colors.textPrimary,
                                trackColor = colors.divider,
                                modifier = Modifier.fillMaxWidth()
                            )
                        } else {
                            LinearProgressIndicator(
                                color = colors.textPrimary,
                                trackColor = colors.divider,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = settingsViewModel::cancelBackupOperation) {
                        Text(stringResource(R.string.action_cancel), color = colors.destructive)
                    }
                }
            )
        }

        is BackupOperationState.ExportDone -> {
            val s = op.summary
            AlertDialog(
                onDismissRequest = settingsViewModel::clearBackupState,
                containerColor = colors.surfaceElevated,
                titleContentColor = colors.textPrimary,
                textContentColor = colors.textSecondary,
                title = { Text(stringResource(R.string.backup_screen_title)) },
                text = {
                    Text(
                        stringResource(
                            R.string.backup_export_success,
                            s.exportedItems,
                            s.exportedFolders,
                            s.exportedNotes
                        )
                    )
                },
                confirmButton = {
                    TextButton(onClick = settingsViewModel::clearBackupState) {
                        Text(stringResource(R.string.action_done), color = colors.textPrimary)
                    }
                }
            )
        }

        is BackupOperationState.RestoreDone -> {
            val s = op.summary
            AlertDialog(
                onDismissRequest = settingsViewModel::clearBackupState,
                containerColor = colors.surfaceElevated,
                titleContentColor = colors.textPrimary,
                textContentColor = colors.textSecondary,
                title = { Text(stringResource(R.string.backup_screen_title)) },
                text = {
                    Text(
                        stringResource(
                            R.string.restore_summary_text,
                            s.restoredItems,
                            s.restoredFolders,
                            s.restoredNotes,
                            s.skippedItems,
                            s.skippedNotes
                        )
                    )
                },
                confirmButton = {
                    TextButton(onClick = settingsViewModel::clearBackupState) {
                        Text(stringResource(R.string.action_done), color = colors.textPrimary)
                    }
                }
            )
        }

        is BackupOperationState.Failed -> {
            val errMsg = when (op.error) {
                is AuthenticationFailedException -> stringResource(R.string.restore_err_wrong_passphrase)
                is InvalidFormatException, is TruncatedDataException -> stringResource(R.string.restore_err_invalid_format)
                else -> stringResource(
                    if (activeTab == 0) R.string.backup_export_failed else R.string.restore_err_generic,
                    op.error.message ?: ""
                )
            }
            AlertDialog(
                onDismissRequest = settingsViewModel::clearBackupState,
                containerColor = colors.surfaceElevated,
                titleContentColor = colors.textPrimary,
                textContentColor = colors.destructive,
                title = { Text(stringResource(R.string.backup_screen_title)) },
                text = { Text(errMsg) },
                confirmButton = {
                    TextButton(onClick = settingsViewModel::clearBackupState) {
                        Text(stringResource(R.string.action_done), color = colors.textPrimary)
                    }
                }
            )
        }

        BackupOperationState.Idle -> Unit
    }
}

@Composable
private fun SegmentButton(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalMetricPadColors.current
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(8.dp),
        color = if (selected) colors.textPrimary else colors.surfaceElevated,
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
                .padding(horizontal = 10.dp, vertical = 10.dp)
        )
    }
}

@Composable
private fun ScopeCheckRow(
    label: String,
    checked: Boolean,
    onToggle: (Boolean) -> Unit
) {
    val colors = LocalMetricPadColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onToggle(!checked) }
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(
            checked = checked,
            onCheckedChange = onToggle,
            colors = CheckboxDefaults.colors(
                checkedColor = colors.textPrimary,
                uncheckedColor = colors.textSecondary,
                checkmarkColor = colors.background
            )
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textPrimary
        )
    }
}

private fun evaluatePassphraseStrengthRes(passphrase: String): Int {
    var score = 0
    if (passphrase.length >= 8) score++
    if (passphrase.length >= 12) score++
    if (passphrase.any { it.isUpperCase() } && passphrase.any { it.isLowerCase() }) score++
    if (passphrase.any { it.isDigit() }) score++
    if (passphrase.any { !it.isLetterOrDigit() }) score++
    return when {
        score >= 4 -> R.string.backup_strength_strong
        score >= 2 -> R.string.backup_strength_fair
        else -> R.string.backup_strength_weak
    }
}
