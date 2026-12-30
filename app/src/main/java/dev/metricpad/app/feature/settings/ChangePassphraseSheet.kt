package dev.metricpad.app.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChangePassphraseSheet(
    isPinMode: Boolean,
    onRotate: suspend (current: CharArray, newPass: CharArray) -> Result<Unit>,
    onSuccess: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LocalMetricPadColors.current
    val scope = rememberCoroutineScope()

    var currentCode by remember { mutableStateOf("") }
    var newCode by remember { mutableStateOf("") }
    var confirmCode by remember { mutableStateOf("") }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var isWorking by remember { mutableStateOf(false) }

    val errShort = stringResource(R.string.setup_err_too_short)
    val errDigits = stringResource(R.string.setup_err_digits_only)
    val errMismatch = stringResource(R.string.setup_err_mismatch)
    val errSame = stringResource(R.string.rotate_err_same_as_current)
    val errWrong = stringResource(R.string.rotate_err_wrong_current)
    val errDuplicate = stringResource(R.string.secondary_err_duplicate)
    val errGeneric = stringResource(R.string.action_generic_failed)

    DisposableEffect(Unit) {
        onDispose {
            currentCode = ""
            newCode = ""
            confirmCode = ""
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
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(R.string.rotate_title),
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

            OutlinedTextField(
                value = currentCode,
                onValueChange = { next ->
                    currentCode = if (isPinMode) dev.metricpad.app.feature.vault.ui.normalizeAsciiDigits(next).take(16) else next.take(64)
                    errorMsg = null
                },
                label = { Text(stringResource(R.string.rotate_current_label)) },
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
                label = { Text(stringResource(R.string.rotate_new_label)) },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = kb,
                colors = fieldColors,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = confirmCode,
                onValueChange = { next ->
                    confirmCode = if (isPinMode) dev.metricpad.app.feature.vault.ui.normalizeAsciiDigits(next).take(16) else next.take(64)
                    errorMsg = null
                },
                label = { Text(stringResource(R.string.rotate_confirm_label)) },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = kb,
                colors = fieldColors,
                modifier = Modifier.fillMaxWidth()
            )

            errorMsg?.let { msg ->
                Text(text = msg, style = MaterialTheme.typography.bodyMedium, color = colors.destructive)
            }

            Button(
                enabled = !isWorking,
                onClick = {
                    val cur = currentCode.trim()
                    val fresh = newCode.trim()
                    val conf = confirmCode.trim()
                    when {
                        cur.length < 4 || fresh.length < 4 -> errorMsg = errShort
                        isPinMode && (!cur.all { it in '0'..'9' } || !fresh.all { it in '0'..'9' }) -> errorMsg = errDigits
                        fresh != conf -> errorMsg = errMismatch
                        cur == fresh -> errorMsg = errSame
                        else -> {
                            isWorking = true
                            errorMsg = null
                            scope.launch {
                                val res = onRotate(cur.toCharArray(), fresh.toCharArray())
                                isWorking = false
                                if (res.isSuccess) {
                                    currentCode = ""
                                    newCode = ""
                                    confirmCode = ""
                                    onSuccess()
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
                if (isWorking) {
                    CircularProgressIndicator(
                        color = colors.background,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.size(10.dp))
                    Text(stringResource(R.string.rotate_working))
                } else {
                    Text(stringResource(R.string.rotate_action))
                }
            }
        }
    }
}
