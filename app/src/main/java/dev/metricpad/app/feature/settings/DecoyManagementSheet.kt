package dev.metricpad.app.feature.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import dev.metricpad.app.R
import dev.metricpad.app.core.storage.DuplicatePassphraseException
import dev.metricpad.app.core.storage.InvalidPassphraseException
import dev.metricpad.app.ui.theme.LocalMetricPadColors
import kotlinx.coroutines.launch

/**
 * Secondary (decoy) space management sheet.
 * Must ONLY be rendered when the active unlocked session role is `PRIMARY`.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DecoyManagementSheet(
    hasSecondarySlot: Boolean,
    isPinMode: Boolean,
    onCreateSecondary: suspend (CharArray) -> Result<Unit>,
    onRotateSecondary: suspend (CharArray, CharArray) -> Result<Unit>,
    onWipeSecondary: suspend (CharArray?) -> Result<Unit>,
    onStatusMessage: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LocalMetricPadColors.current
    val scope = rememberCoroutineScope()

    var createCode by remember { mutableStateOf("") }
    var createConfirm by remember { mutableStateOf("") }
    var curCode by remember { mutableStateOf("") }
    var newCode by remember { mutableStateOf("") }
    var newConfirm by remember { mutableStateOf("") }
    var wipeCode by remember { mutableStateOf("") }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var isWorking by remember { mutableStateOf(false) }
    var showWipeConfirm by remember { mutableStateOf(false) }

    val errShort = stringResource(R.string.setup_err_too_short)
    val errDigits = stringResource(R.string.setup_err_digits_only)
    val errMismatch = stringResource(R.string.setup_err_mismatch)
    val errDuplicate = stringResource(R.string.secondary_err_duplicate)
    val errWrong = stringResource(R.string.rotate_err_wrong_current)
    val errGeneric = stringResource(R.string.action_generic_failed)
    val createdToast = stringResource(R.string.secondary_created_toast)
    val rotatedToast = stringResource(R.string.decoy_rotate_success)
    val wipedToast = stringResource(R.string.decoy_wipe_done)

    DisposableEffect(Unit) {
        onDispose {
            createCode = ""
            createConfirm = ""
            curCode = ""
            newCode = ""
            newConfirm = ""
            wipeCode = ""
        }
    }

    ModalBottomSheet(
        onDismissRequest = { if (!isWorking) onDismiss() },
        containerColor = colors.surfaceElevated,
        contentColor = colors.textPrimary,
        dragHandle = null
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(R.string.decoy_manage_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.textPrimary
                )
                IconButton(onClick = onDismiss, enabled = !isWorking) {
                    Icon(Icons.Rounded.Close, stringResource(R.string.prefs_close_cd), tint = colors.textSecondary)
                }
            }
            HorizontalDivider(color = colors.divider)

            val fieldColors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = colors.textPrimary,
                unfocusedBorderColor = colors.divider,
                focusedTextColor = colors.textPrimary,
                unfocusedTextColor = colors.textPrimary,
                focusedLabelColor = colors.textPrimary,
                unfocusedLabelColor = colors.textSecondary,
                cursorColor = colors.textPrimary
            )
            val kb = KeyboardOptions(
                keyboardType = if (isPinMode) KeyboardType.NumberPassword else KeyboardType.Password
            )

            if (!hasSecondarySlot) {
                Text(
                    text = stringResource(R.string.secondary_description),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary
                )
                OutlinedTextField(
                    value = createCode,
                    onValueChange = { next ->
                        createCode = if (isPinMode) dev.metricpad.app.feature.vault.ui.normalizeAsciiDigits(next).take(16) else next.take(64)
                        errorMsg = null
                    },
                    label = {
                        Text(
                            stringResource(if (isPinMode) R.string.setup_pin_label else R.string.setup_passphrase_label)
                        )
                    },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = kb,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = createConfirm,
                    onValueChange = { next ->
                        createConfirm = if (isPinMode) dev.metricpad.app.feature.vault.ui.normalizeAsciiDigits(next).take(16) else next.take(64)
                        errorMsg = null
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
                    keyboardOptions = kb,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth()
                )
                errorMsg?.let { Text(it, color = colors.destructive, style = MaterialTheme.typography.bodyMedium) }

                Button(
                    enabled = !isWorking,
                    onClick = {
                        val trimmed = createCode.trim()
                        when {
                            trimmed.length < 4 -> errorMsg = errShort
                            isPinMode && !trimmed.all { it.isDigit() } -> errorMsg = errDigits
                            trimmed != createConfirm.trim() -> errorMsg = errMismatch
                            else -> {
                                isWorking = true
                                errorMsg = null
                                scope.launch {
                                    val res = onCreateSecondary(trimmed.toCharArray())
                                    isWorking = false
                                    if (res.isSuccess) {
                                        onStatusMessage(createdToast)
                                        onDismiss()
                                    } else {
                                        errorMsg = if (res.exceptionOrNull() is DuplicatePassphraseException) {
                                            errDuplicate
                                        } else {
                                            errGeneric
                                        }
                                    }
                                }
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
                        .height(48.dp)
                ) {
                    if (isWorking) {
                        CircularProgressIndicator(color = colors.background, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                    } else {
                        Text(stringResource(R.string.action_save))
                    }
                }
            } else {
                // Rotate secondary passphrase
                Text(
                    text = stringResource(R.string.decoy_rotate_section),
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.textPrimary
                )
                OutlinedTextField(
                    value = curCode,
                    onValueChange = { next ->
                        curCode = if (isPinMode) dev.metricpad.app.feature.vault.ui.normalizeAsciiDigits(next).take(16) else next.take(64)
                        errorMsg = null
                    },
                    label = { Text(stringResource(R.string.decoy_current_label)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = kb,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = newCode,
                    onValueChange = { next ->
                        newCode = if (isPinMode) dev.metricpad.app.feature.vault.ui.normalizeAsciiDigits(next).take(16) else next.take(64)
                        errorMsg = null
                    },
                    label = { Text(stringResource(R.string.decoy_new_label)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = kb,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = newConfirm,
                    onValueChange = { next ->
                        newConfirm = if (isPinMode) dev.metricpad.app.feature.vault.ui.normalizeAsciiDigits(next).take(16) else next.take(64)
                        errorMsg = null
                    },
                    label = { Text(stringResource(R.string.decoy_confirm_label)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = kb,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth()
                )

                errorMsg?.let { Text(it, color = colors.destructive, style = MaterialTheme.typography.bodyMedium) }

                Button(
                    enabled = !isWorking,
                    onClick = {
                        val c = curCode.trim()
                        val n = newCode.trim()
                        when {
                            c.length < 4 || n.length < 4 -> errorMsg = errShort
                            isPinMode && (!c.all { it.isDigit() } || !n.all { it.isDigit() }) -> errorMsg = errDigits
                            n != newConfirm.trim() -> errorMsg = errMismatch
                            else -> {
                                isWorking = true
                                errorMsg = null
                                scope.launch {
                                    val res = onRotateSecondary(c.toCharArray(), n.toCharArray())
                                    isWorking = false
                                    if (res.isSuccess) {
                                        onStatusMessage(rotatedToast)
                                        onDismiss()
                                    } else {
                                        errorMsg = when (res.exceptionOrNull()) {
                                            is InvalidPassphraseException -> errWrong
                                            is DuplicatePassphraseException -> errDuplicate
                                            else -> errGeneric
                                        }
                                    }
                                }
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
                        .height(48.dp)
                ) {
                    Text(stringResource(R.string.decoy_rotate_action))
                }

                Spacer(modifier = Modifier.height(6.dp))
                HorizontalDivider(color = colors.divider)
                Spacer(modifier = Modifier.height(4.dp))

                // Wipe secondary space
                Text(
                    text = stringResource(R.string.decoy_wipe_section),
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.destructive
                )
                Text(
                    text = stringResource(R.string.decoy_wipe_desc),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary
                )
                OutlinedTextField(
                    value = wipeCode,
                    onValueChange = { next ->
                        wipeCode = if (isPinMode) dev.metricpad.app.feature.vault.ui.normalizeAsciiDigits(next).take(16) else next.take(64)
                    },
                    label = { Text(stringResource(R.string.decoy_wipe_optional_code)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = kb,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedButton(
                    enabled = !isWorking,
                    onClick = { showWipeConfirm = true },
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, colors.destructive),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(46.dp)
                ) {
                    Text(stringResource(R.string.decoy_wipe_action), color = colors.destructive)
                }
            }
        }
    }

    if (showWipeConfirm) {
        AlertDialog(
            onDismissRequest = { showWipeConfirm = false },
            containerColor = colors.surfaceElevated,
            titleContentColor = colors.textPrimary,
            textContentColor = colors.textSecondary,
            title = { Text(stringResource(R.string.decoy_wipe_confirm_title)) },
            text = { Text(stringResource(R.string.decoy_wipe_confirm_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showWipeConfirm = false
                        isWorking = true
                        val opt = wipeCode.trim().takeIf { it.isNotEmpty() }?.toCharArray()
                        scope.launch {
                            val res = onWipeSecondary(opt)
                            isWorking = false
                            if (res.isSuccess) {
                                onStatusMessage(wipedToast)
                                onDismiss()
                            } else {
                                errorMsg = errGeneric
                            }
                        }
                    }
                ) {
                    Text(stringResource(R.string.action_delete), color = colors.destructive)
                }
            },
            dismissButton = {
                TextButton(onClick = { showWipeConfirm = false }) {
                    Text(stringResource(R.string.action_cancel), color = colors.textSecondary)
                }
            }
        )
    }
}
