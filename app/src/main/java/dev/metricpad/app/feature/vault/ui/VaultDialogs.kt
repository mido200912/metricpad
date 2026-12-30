package dev.metricpad.app.feature.vault.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.metricpad.app.R
import dev.metricpad.app.core.media.ImportBatchSummary
import dev.metricpad.app.core.media.ImportPhase
import dev.metricpad.app.core.media.ImportProgress
import dev.metricpad.app.core.storage.VaultFolder
import dev.metricpad.app.feature.disguise.TriggerConfig
import dev.metricpad.app.feature.disguise.TriggerGesture
import dev.metricpad.app.feature.disguise.TriggerInputMode
import dev.metricpad.app.feature.disguise.domain.UnitCatalog
import dev.metricpad.app.feature.disguise.domain.UnitCategory
import dev.metricpad.app.feature.disguise.ui.UnitPickerSheet
import dev.metricpad.app.feature.disguise.ui.labelRes
import dev.metricpad.app.ui.theme.LocalMetricPadColors

/**
 * Strictly neutral minimal code input dialog shown only when Passphrase Prompt trigger mode is active.
 */
@Composable
fun DiscreetCodePromptDialog(
    onSubmit: (CharArray) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LocalMetricPadColors.current
    var text by remember { mutableStateOf("") }

    DisposableEffect(Unit) {
        onDispose { text = "" }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surfaceElevated,
        titleContentColor = colors.textPrimary,
        textContentColor = colors.textPrimary,
        title = { Text(stringResource(R.string.code_prompt_title)) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it.take(64) },
                placeholder = { Text(stringResource(R.string.code_prompt_placeholder)) },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = colors.textPrimary,
                    unfocusedBorderColor = colors.divider,
                    focusedTextColor = colors.textPrimary,
                    unfocusedTextColor = colors.textPrimary,
                    cursorColor = colors.textPrimary
                ),
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val chars = text.trim().toCharArray()
                    text = ""
                    onDismiss()
                    if (chars.isNotEmpty()) {
                        onSubmit(chars)
                    }
                }
            ) {
                Text(stringResource(R.string.code_prompt_confirm), color = colors.textPrimary)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel), color = colors.textSecondary)
            }
        }
    )
}

@Composable
fun FolderNameDialog(
    title: String,
    initialName: String = "",
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LocalMetricPadColors.current
    var name by remember(initialName) { mutableStateOf(initialName) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surfaceElevated,
        titleContentColor = colors.textPrimary,
        textContentColor = colors.textPrimary,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(64) },
                placeholder = { Text(stringResource(R.string.folder_name_placeholder)) },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = colors.textPrimary,
                    unfocusedBorderColor = colors.divider,
                    focusedTextColor = colors.textPrimary,
                    unfocusedTextColor = colors.textPrimary,
                    cursorColor = colors.textPrimary
                ),
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            TextButton(
                enabled = name.trim().isNotEmpty(),
                onClick = {
                    onConfirm(name.trim())
                    onDismiss()
                }
            ) {
                Text(stringResource(R.string.action_save), color = colors.textPrimary)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel), color = colors.textSecondary)
            }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ManageFoldersSheet(
    folders: List<VaultFolder>,
    onRename: (VaultFolder) -> Unit,
    onDelete: (VaultFolder) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LocalMetricPadColors.current
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = colors.surfaceElevated,
        contentColor = colors.textPrimary,
        dragHandle = null
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(top = 16.dp, bottom = 16.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(R.string.folder_manage_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.textPrimary
                )
                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.prefs_close_cd),
                        tint = colors.textSecondary
                    )
                }
            }
            HorizontalDivider(color = colors.divider)

            if (folders.isEmpty()) {
                Text(
                    text = stringResource(R.string.folder_manage_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                    modifier = Modifier.padding(20.dp)
                )
            } else {
                LazyColumn(modifier = Modifier.fillMaxWidth()) {
                    items(folders, key = { it.id }) { folder ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.FolderOpen,
                                contentDescription = null,
                                tint = colors.textSecondary,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = folder.meta.name,
                                style = MaterialTheme.typography.bodyLarge,
                                color = colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(horizontal = 12.dp)
                            )
                            IconButton(onClick = { onRename(folder) }) {
                                Icon(
                                    imageVector = Icons.Rounded.Edit,
                                    contentDescription = stringResource(R.string.folder_rename_title),
                                    tint = colors.textSecondary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            IconButton(onClick = { onDelete(folder) }) {
                                Icon(
                                    imageVector = Icons.Rounded.DeleteOutline,
                                    contentDescription = stringResource(R.string.action_delete),
                                    tint = colors.destructive,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                        HorizontalDivider(color = colors.divider, thickness = 0.5.dp)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MoveToFolderSheet(
    folders: List<VaultFolder>,
    onSelectFolder: (String?) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LocalMetricPadColors.current
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = colors.surfaceElevated,
        contentColor = colors.textPrimary,
        dragHandle = null
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(top = 16.dp, bottom = 16.dp)
        ) {
            Text(
                text = stringResource(R.string.folder_move_title),
                style = MaterialTheme.typography.titleMedium,
                color = colors.textPrimary,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
            )
            HorizontalDivider(color = colors.divider)
            LazyColumn(modifier = Modifier.fillMaxWidth()) {
                item(key = "uncategorized") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                onSelectFolder(null)
                                onDismiss()
                            }
                            .padding(horizontal = 20.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.folder_uncategorized),
                            style = MaterialTheme.typography.bodyLarge,
                            color = colors.textPrimary
                        )
                    }
                    HorizontalDivider(color = colors.divider, thickness = 0.5.dp)
                }
                items(folders, key = { it.id }) { folder ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                onSelectFolder(folder.id)
                                onDismiss()
                            }
                            .padding(horizontal = 20.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.FolderOpen,
                            contentDescription = null,
                            tint = colors.textSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = folder.meta.name,
                            style = MaterialTheme.typography.bodyLarge,
                            color = colors.textPrimary,
                            modifier = Modifier.padding(start = 12.dp)
                        )
                    }
                    HorizontalDivider(color = colors.divider, thickness = 0.5.dp)
                }
            }
        }
    }
}

@Composable
fun ConfirmPermanentDeleteDialog(
    count: Int,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LocalMetricPadColors.current
    val body = if (count == 1) {
        stringResource(R.string.delete_confirm_message_single)
    } else {
        stringResource(R.string.delete_confirm_message_plural, count)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surfaceElevated,
        titleContentColor = colors.textPrimary,
        textContentColor = colors.textSecondary,
        title = { Text(stringResource(R.string.delete_confirm_title)) },
        text = { Text(body) },
        confirmButton = {
            TextButton(
                onClick = {
                    onConfirm()
                    onDismiss()
                }
            ) {
                Text(stringResource(R.string.action_delete), color = colors.destructive)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel), color = colors.textSecondary)
            }
        }
    )
}

@Composable
fun ImportProgressCard(
    progress: ImportProgress,
    onCancel: () -> Unit
) {
    val colors = LocalMetricPadColors.current
    val phaseLabel = when (progress.phase) {
        ImportPhase.ENCRYPTING -> stringResource(R.string.import_phase_encrypting)
        ImportPhase.VERIFYING -> stringResource(R.string.import_phase_verifying)
        ImportPhase.SAVING -> stringResource(R.string.import_phase_saving)
    }

    AlertDialog(
        onDismissRequest = {},
        containerColor = colors.surfaceElevated,
        titleContentColor = colors.textPrimary,
        textContentColor = colors.textSecondary,
        title = {
            Text(
                stringResource(
                    R.string.import_progress_title,
                    progress.currentIndex,
                    progress.totalCount
                )
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = progress.displayName,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = phaseLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.textSecondary
                )
                val total = progress.totalBytes
                if (total != null && total > 0L) {
                    val fraction = (progress.bytesProcessed.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                    LinearProgressIndicator(
                        progress = { fraction },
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
            TextButton(onClick = onCancel) {
                Text(stringResource(R.string.action_cancel), color = colors.destructive)
            }
        }
    )
}

@Composable
fun ImportSummaryDialog(
    summary: ImportBatchSummary,
    onKeepOriginals: () -> Unit,
    onDeleteOriginals: () -> Unit
) {
    val colors = LocalMetricPadColors.current
    var showErrors by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onKeepOriginals,
        containerColor = colors.surfaceElevated,
        titleContentColor = colors.textPrimary,
        textContentColor = colors.textSecondary,
        title = {
            Text(
                stringResource(
                    if (summary.cancelled) R.string.import_summary_cancelled_title
                    else R.string.import_summary_title
                )
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = stringResource(
                        R.string.import_summary_counts,
                        summary.succeeded.size,
                        summary.failed.size
                    ),
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.textPrimary
                )

                if (summary.failed.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showErrors = !showErrors }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = stringResource(R.string.import_summary_errors_toggle),
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.destructive
                        )
                        Icon(
                            imageVector = if (showErrors) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            contentDescription = null,
                            tint = colors.destructive,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    if (showErrors) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            summary.failed.take(6).forEach { fail ->
                                Text(
                                    text = "${fail.displayName}: ${fail.reason}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = colors.textSecondary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }

                if (summary.succeeded.isNotEmpty() && !summary.cancelled) {
                    HorizontalDivider(color = colors.divider)
                    Text(
                        text = stringResource(R.string.import_delete_originals_prompt),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textSecondary
                    )
                }
            }
        },
        confirmButton = {
            // Safe default action: Keep originals
            Button(
                onClick = onKeepOriginals,
                shape = RoundedCornerShape(8.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.textPrimary,
                    contentColor = colors.background
                )
            ) {
                Text(
                    stringResource(
                        if (summary.succeeded.isNotEmpty() && !summary.cancelled) {
                            R.string.import_keep_originals
                        } else {
                            R.string.action_done
                        }
                    )
                )
            }
        },
        dismissButton = {
            if (summary.succeeded.isNotEmpty() && !summary.cancelled) {
                OutlinedButton(
                    onClick = onDeleteOriginals,
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, colors.destructive)
                ) {
                    Text(
                        stringResource(R.string.import_delete_originals),
                        color = colors.destructive
                    )
                }
            }
        }
    )
}

@Composable
fun SecondarySpaceSetupDialog(
    alreadyConfigured: Boolean,
    isPinMode: Boolean,
    onSubmit: (CharArray, (String?) -> Unit) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LocalMetricPadColors.current
    var code by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var isWorking by remember { mutableStateOf(false) }

    val errShort = stringResource(R.string.setup_err_too_short)
    val errDigits = stringResource(R.string.setup_err_digits_only)
    val errMismatch = stringResource(R.string.setup_err_mismatch)

    DisposableEffect(Unit) {
        onDispose {
            code = ""
            confirm = ""
        }
    }

    AlertDialog(
        onDismissRequest = { if (!isWorking) onDismiss() },
        containerColor = colors.surfaceElevated,
        titleContentColor = colors.textPrimary,
        textContentColor = colors.textSecondary,
        title = { Text(stringResource(R.string.secondary_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = stringResource(
                        if (alreadyConfigured) R.string.secondary_already_configured
                        else R.string.secondary_description
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary
                )
                if (!alreadyConfigured) {
                    val fieldColors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = colors.textPrimary,
                        unfocusedBorderColor = colors.divider,
                        focusedTextColor = colors.textPrimary,
                        unfocusedTextColor = colors.textPrimary,
                        cursorColor = colors.textPrimary
                    )
                    OutlinedTextField(
                        value = code,
                        onValueChange = { next ->
                            code = if (isPinMode) next.filter { it.isDigit() }.take(16) else next.take(64)
                            error = null
                        },
                        label = {
                            Text(
                                stringResource(
                                    if (isPinMode) R.string.setup_pin_label else R.string.setup_passphrase_label
                                )
                            )
                        },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = if (isPinMode) KeyboardType.NumberPassword else KeyboardType.Password
                        ),
                        colors = fieldColors,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = confirm,
                        onValueChange = { next ->
                            confirm = if (isPinMode) next.filter { it.isDigit() }.take(16) else next.take(64)
                            error = null
                        },
                        label = {
                            Text(
                                stringResource(
                                    if (isPinMode) R.string.setup_pin_confirm_label else R.string.setup_passphrase_confirm_label
                                )
                            )
                        },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = if (isPinMode) KeyboardType.NumberPassword else KeyboardType.Password
                        ),
                        colors = fieldColors,
                        modifier = Modifier.fillMaxWidth()
                    )
                    error?.let {
                        Text(text = it, style = MaterialTheme.typography.bodyMedium, color = colors.destructive)
                    }
                }
            }
        },
        confirmButton = {
            if (alreadyConfigured) {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.action_done), color = colors.textPrimary)
                }
            } else {
                TextButton(
                    enabled = !isWorking,
                    onClick = {
                        val trimmed = code.trim()
                        when {
                            trimmed.length < 4 -> error = errShort
                            isPinMode && !trimmed.all { it.isDigit() } -> error = errDigits
                            trimmed != confirm.trim() -> error = errMismatch
                            else -> {
                                isWorking = true
                                error = null
                                onSubmit(trimmed.toCharArray()) { errMsg ->
                                    isWorking = false
                                    if (errMsg == null) {
                                        code = ""
                                        confirm = ""
                                        onDismiss()
                                    } else {
                                        error = errMsg
                                    }
                                }
                            }
                        }
                    }
                ) {
                    if (isWorking) {
                        CircularProgressIndicator(
                            color = colors.textPrimary,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(16.dp)
                        )
                    } else {
                        Text(stringResource(R.string.action_save), color = colors.textPrimary)
                    }
                }
            }
        },
        dismissButton = {
            if (!alreadyConfigured && !isWorking) {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.action_cancel), color = colors.textSecondary)
                }
            }
        }
    )
}

@Composable
fun TriggerRuleDialog(
    initial: TriggerConfig,
    onSave: (TriggerConfig) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LocalMetricPadColors.current
    var category by remember(initial) { mutableStateOf(initial.category) }
    var fromUnit by remember(initial) {
        mutableStateOf(
            UnitCatalog.unitById(initial.fromUnitId)
                ?.takeIf { it.category == initial.category }
                ?: UnitCatalog.defaultPairFor(initial.category).first
        )
    }
    var toUnit by remember(initial) {
        mutableStateOf(
            UnitCatalog.unitById(initial.toUnitId)
                ?.takeIf { it.category == initial.category }
                ?: UnitCatalog.defaultPairFor(initial.category).second
        )
    }
    var gesture by remember(initial) { mutableStateOf(initial.gesture) }
    var inputMode by remember(initial) { mutableStateOf(initial.inputMode) }
    var pickerForFrom by remember { mutableStateOf<Boolean?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val errSame = stringResource(R.string.setup_err_same_units)

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surfaceElevated,
        titleContentColor = colors.textPrimary,
        textContentColor = colors.textSecondary,
        title = { Text(stringResource(R.string.trigger_settings_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(UnitCategory.entries, key = { it.name }) { cat ->
                        val selected = cat == category
                        Surface(
                            onClick = {
                                category = cat
                                val pair = UnitCatalog.defaultPairFor(cat)
                                fromUnit = pair.first
                                toUnit = pair.second
                                error = null
                            },
                            shape = RoundedCornerShape(8.dp),
                            color = if (selected) colors.textPrimary else colors.surface,
                            border = BorderStroke(1.dp, if (selected) colors.textPrimary else colors.divider)
                        ) {
                            Text(
                                text = stringResource(cat.labelRes()),
                                style = MaterialTheme.typography.labelMedium,
                                color = if (selected) colors.background else colors.textSecondary,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        onClick = { pickerForFrom = true },
                        shape = RoundedCornerShape(8.dp),
                        color = colors.surface,
                        border = BorderStroke(1.dp, colors.divider),
                        modifier = Modifier.weight(1f)
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(fromUnit.symbol, color = colors.textPrimary, style = MaterialTheme.typography.labelLarge)
                            Icon(Icons.Rounded.KeyboardArrowDown, null, tint = colors.textSecondary, modifier = Modifier.size(16.dp))
                        }
                    }
                    Surface(
                        onClick = { pickerForFrom = false },
                        shape = RoundedCornerShape(8.dp),
                        color = colors.surface,
                        border = BorderStroke(1.dp, colors.divider),
                        modifier = Modifier.weight(1f)
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(toUnit.symbol, color = colors.textPrimary, style = MaterialTheme.typography.labelLarge)
                            Icon(Icons.Rounded.KeyboardArrowDown, null, tint = colors.textSecondary, modifier = Modifier.size(16.dp))
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val gestures = listOf(
                        TriggerGesture.LONG_PRESS_RESULT to R.string.setup_gesture_long_press,
                        TriggerGesture.TRIPLE_TAP_SWAP to R.string.setup_gesture_triple_swap
                    )
                    gestures.forEach { (g, res) ->
                        val selected = gesture == g
                        Surface(
                            onClick = { gesture = g },
                            shape = RoundedCornerShape(8.dp),
                            color = if (selected) colors.textPrimary else colors.surface,
                            border = BorderStroke(1.dp, if (selected) colors.textPrimary else colors.divider),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                text = stringResource(res),
                                style = MaterialTheme.typography.labelMedium,
                                color = if (selected) colors.background else colors.textPrimary,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(8.dp)
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val modes = listOf(
                        TriggerInputMode.KEYPAD_PIN to R.string.setup_mode_keypad_pin,
                        TriggerInputMode.PASSPHRASE_PROMPT to R.string.setup_mode_passphrase
                    )
                    modes.forEach { (m, res) ->
                        val selected = inputMode == m
                        Surface(
                            onClick = { inputMode = m },
                            shape = RoundedCornerShape(8.dp),
                            color = if (selected) colors.textPrimary else colors.surface,
                            border = BorderStroke(1.dp, if (selected) colors.textPrimary else colors.divider),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                text = stringResource(res),
                                style = MaterialTheme.typography.labelMedium,
                                color = if (selected) colors.background else colors.textPrimary,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(8.dp)
                            )
                        }
                    }
                }

                error?.let {
                    Text(it, color = colors.destructive, style = MaterialTheme.typography.bodyMedium)
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (fromUnit.id == toUnit.id) {
                        error = errSame
                    } else {
                        onSave(
                            TriggerConfig(
                                category = category,
                                fromUnitId = fromUnit.id,
                                toUnitId = toUnit.id,
                                gesture = gesture,
                                inputMode = inputMode
                            )
                        )
                        onDismiss()
                    }
                }
            ) {
                Text(stringResource(R.string.action_save), color = colors.textPrimary)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel), color = colors.textSecondary)
            }
        }
    )

    pickerForFrom?.let { forFrom ->
        UnitPickerSheet(
            units = UnitCatalog.unitsFor(category),
            selectedUnitId = if (forFrom) fromUnit.id else toUnit.id,
            onSelect = { unit ->
                if (forFrom) fromUnit = unit else toUnit = unit
                error = null
            },
            onDismiss = { pickerForFrom = null }
        )
    }
}
