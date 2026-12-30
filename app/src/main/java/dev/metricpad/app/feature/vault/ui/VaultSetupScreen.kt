package dev.metricpad.app.feature.vault.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.metricpad.app.R
import dev.metricpad.app.core.storage.VaultSessionManager
import dev.metricpad.app.feature.disguise.TriggerConfig
import dev.metricpad.app.feature.disguise.TriggerGesture
import dev.metricpad.app.feature.disguise.TriggerInputMode
import dev.metricpad.app.feature.disguise.data.TriggerPreferencesRepository
import dev.metricpad.app.feature.disguise.domain.MeasurementUnit
import dev.metricpad.app.feature.disguise.domain.UnitCatalog
import dev.metricpad.app.feature.disguise.domain.UnitCategory
import dev.metricpad.app.feature.disguise.ui.UnitPickerSheet
import dev.metricpad.app.feature.disguise.ui.labelRes
import dev.metricpad.app.ui.theme.LocalMetricPadColors
import kotlinx.coroutines.launch

private enum class SetupUnitTarget {
    FROM,
    TO
}

/**
 * First-time discreet setup screen opened only via the 5-tap version gesture in Preferences.
 * Configures the primary encryption passphrase and the converter trigger recipe.
 */
@Composable
fun VaultSetupScreen(
    sessionManager: VaultSessionManager,
    triggerPrefsRepo: TriggerPreferencesRepository,
    onSetupComplete: () -> Unit,
    onCancel: () -> Unit
) {
    val colors = LocalMetricPadColors.current
    val scope = rememberCoroutineScope()

    var inputMode by remember { mutableStateOf(TriggerInputMode.KEYPAD_PIN) }
    var code by remember { mutableStateOf("") }
    var confirmCode by remember { mutableStateOf("") }
    var category by remember { mutableStateOf(UnitCategory.TEMPERATURE) }
    var fromUnit by remember { mutableStateOf(UnitCatalog.defaultPairFor(UnitCategory.TEMPERATURE).first) }
    var toUnit by remember { mutableStateOf(UnitCatalog.defaultPairFor(UnitCategory.TEMPERATURE).second) }
    var gesture by remember { mutableStateOf(TriggerGesture.LONG_PRESS_RESULT) }

    var unitPickerTarget by remember { mutableStateOf<SetupUnitTarget?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var isSaving by remember { mutableStateOf(false) }

    val errTooShort = stringResource(R.string.setup_err_too_short)
    val errDigitsOnly = stringResource(R.string.setup_err_digits_only)
    val errMismatch = stringResource(R.string.setup_err_mismatch)
    val errSameUnits = stringResource(R.string.setup_err_same_units)

    DisposableEffect(Unit) {
        onDispose {
            code = ""
            confirmCode = ""
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onCancel, enabled = !isSaving) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = stringResource(R.string.setup_back_cd),
                    tint = colors.textPrimary
                )
            }
            Text(
                text = stringResource(R.string.setup_title),
                style = MaterialTheme.typography.titleMedium,
                color = colors.textPrimary
            )
        }
        HorizontalDivider(color = colors.divider)

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Plain, direct no-recovery warning
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = colors.surfaceElevated,
                border = BorderStroke(1.dp, colors.divider)
            ) {
                Text(
                    text = stringResource(R.string.setup_no_recovery_warning),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                    modifier = Modifier.padding(14.dp)
                )
            }

            // Entry mode selection
            Text(
                text = stringResource(R.string.setup_mode_section),
                style = MaterialTheme.typography.labelMedium,
                color = colors.textSecondary
            )
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ModeOptionCard(
                    title = stringResource(R.string.setup_mode_keypad_pin),
                    description = stringResource(R.string.setup_mode_keypad_pin_desc),
                    selected = inputMode == TriggerInputMode.KEYPAD_PIN,
                    onClick = {
                        inputMode = TriggerInputMode.KEYPAD_PIN
                        code = ""
                        confirmCode = ""
                        errorMessage = null
                    }
                )
                ModeOptionCard(
                    title = stringResource(R.string.setup_mode_passphrase),
                    description = stringResource(R.string.setup_mode_passphrase_desc),
                    selected = inputMode == TriggerInputMode.PASSPHRASE_PROMPT,
                    onClick = {
                        inputMode = TriggerInputMode.PASSPHRASE_PROMPT
                        code = ""
                        confirmCode = ""
                        errorMessage = null
                    }
                )
            }

            // Passphrase / PIN inputs
            val isPin = inputMode == TriggerInputMode.KEYPAD_PIN
            val fieldColors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = colors.textPrimary,
                unfocusedBorderColor = colors.divider,
                focusedTextColor = colors.textPrimary,
                unfocusedTextColor = colors.textPrimary,
                focusedLabelColor = colors.textPrimary,
                unfocusedLabelColor = colors.textSecondary,
                cursorColor = colors.textPrimary
            )

            OutlinedTextField(
                value = code,
                onValueChange = { next ->
                    code = if (isPin) normalizeAsciiDigits(next).take(16) else next.take(64)
                    errorMessage = null
                },
                label = {
                    Text(
                        stringResource(
                            if (isPin) R.string.setup_pin_label else R.string.setup_passphrase_label
                        )
                    )
                },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(
                    keyboardType = if (isPin) KeyboardType.NumberPassword else KeyboardType.Password
                ),
                colors = fieldColors,
                modifier = Modifier.fillMaxWidth()
            )

            OutlinedTextField(
                value = confirmCode,
                onValueChange = { next ->
                    confirmCode = if (isPin) normalizeAsciiDigits(next).take(16) else next.take(64)
                    errorMessage = null
                },
                label = {
                    Text(
                        stringResource(
                            if (isPin) R.string.setup_pin_confirm_label else R.string.setup_passphrase_confirm_label
                        )
                    )
                },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(
                    keyboardType = if (isPin) KeyboardType.NumberPassword else KeyboardType.Password
                ),
                colors = fieldColors,
                modifier = Modifier.fillMaxWidth()
            )

            // Trigger unit pair configuration
            Text(
                text = stringResource(R.string.setup_trigger_pair_section),
                style = MaterialTheme.typography.labelMedium,
                color = colors.textSecondary
            )

            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(UnitCategory.entries, key = { it.name }) { cat ->
                    val selected = cat == category
                    Surface(
                        onClick = {
                            category = cat
                            val pair = UnitCatalog.defaultPairFor(cat)
                            fromUnit = pair.first
                            toUnit = pair.second
                            errorMessage = null
                        },
                        shape = RoundedCornerShape(8.dp),
                        color = if (selected) colors.textPrimary else colors.surfaceElevated,
                        border = BorderStroke(1.dp, if (selected) colors.textPrimary else colors.divider)
                    ) {
                        Text(
                            text = stringResource(cat.labelRes()),
                            style = MaterialTheme.typography.labelMedium,
                            color = if (selected) colors.background else colors.textSecondary,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                UnitSelectorButton(
                    label = stringResource(R.string.converter_from_label),
                    unit = fromUnit,
                    onClick = { unitPickerTarget = SetupUnitTarget.FROM },
                    modifier = Modifier.weight(1f)
                )
                UnitSelectorButton(
                    label = stringResource(R.string.converter_to_label),
                    unit = toUnit,
                    onClick = { unitPickerTarget = SetupUnitTarget.TO },
                    modifier = Modifier.weight(1f)
                )
            }

            // Trigger gesture
            Text(
                text = stringResource(R.string.setup_trigger_gesture_section),
                style = MaterialTheme.typography.labelMedium,
                color = colors.textSecondary
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                GestureChip(
                    label = stringResource(R.string.setup_gesture_long_press),
                    selected = gesture == TriggerGesture.LONG_PRESS_RESULT,
                    onClick = { gesture = TriggerGesture.LONG_PRESS_RESULT },
                    modifier = Modifier.weight(1f)
                )
                GestureChip(
                    label = stringResource(R.string.setup_gesture_triple_swap),
                    selected = gesture == TriggerGesture.TRIPLE_TAP_SWAP,
                    onClick = { gesture = TriggerGesture.TRIPLE_TAP_SWAP },
                    modifier = Modifier.weight(1f)
                )
            }

            errorMessage?.let { msg ->
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.destructive
                )
            }

            Spacer(modifier = Modifier.height(4.dp))

            Button(
                onClick = {
                    val trimmed = code.trim()
                    when {
                        trimmed.length < 4 -> errorMessage = errTooShort
                        isPin && !trimmed.all { it in '0'..'9' } -> errorMessage = errDigitsOnly
                        trimmed != confirmCode.trim() -> errorMessage = errMismatch
                        fromUnit.id == toUnit.id -> errorMessage = errSameUnits
                        else -> {
                            isSaving = true
                            errorMessage = null
                            val chars = trimmed.toCharArray()
                            val config = TriggerConfig(
                                category = category,
                                fromUnitId = fromUnit.id,
                                toUnitId = toUnit.id,
                                gesture = gesture,
                                inputMode = inputMode
                            )
                            scope.launch {
                                val result = sessionManager.createPrimaryVault(chars)
                                if (result.isSuccess) {
                                    triggerPrefsRepo.saveConfig(config)
                                    code = ""
                                    confirmCode = ""
                                    isSaving = false
                                    onSetupComplete()
                                } else {
                                    isSaving = false
                                    errorMessage = result.exceptionOrNull()?.message ?: "Setup failed"
                                }
                            }
                        }
                    }
                },
                enabled = !isSaving,
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.textPrimary,
                    contentColor = colors.background
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
            ) {
                if (isSaving) {
                    CircularProgressIndicator(
                        color = colors.background,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.size(10.dp))
                    Text(text = stringResource(R.string.setup_creating))
                } else {
                    Text(text = stringResource(R.string.setup_save_action))
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
        }
    }

    unitPickerTarget?.let { target ->
        UnitPickerSheet(
            units = UnitCatalog.unitsFor(category),
            selectedUnitId = if (target == SetupUnitTarget.FROM) fromUnit.id else toUnit.id,
            onSelect = { selected ->
                if (target == SetupUnitTarget.FROM) fromUnit = selected else toUnit = selected
                errorMessage = null
            },
            onDismiss = { unitPickerTarget = null }
        )
    }
}

@Composable
private fun ModeOptionCard(
    title: String,
    description: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val colors = LocalMetricPadColors.current
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = if (selected) colors.surfaceActive else colors.surfaceElevated,
        border = BorderStroke(1.dp, if (selected) colors.textPrimary else colors.divider),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                color = colors.textPrimary
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = description,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSecondary
            )
        }
    }
}

@Composable
private fun UnitSelectorButton(
    label: String,
    unit: MeasurementUnit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalMetricPadColors.current
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = colors.surfaceElevated,
        border = BorderStroke(1.dp, colors.divider),
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(text = label, style = MaterialTheme.typography.labelMedium, color = colors.textSecondary)
                Text(
                    text = "${unit.symbol} · ${unit.displayName}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textPrimary,
                    maxLines = 1
                )
            }
            Icon(
                imageVector = Icons.Rounded.KeyboardArrowDown,
                contentDescription = null,
                tint = colors.textSecondary,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
private fun GestureChip(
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
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 10.dp)
        )
    }
}

/**
 * Normalizes any Unicode decimal digits (including Arabic-Indic ٠-٩ and Persian ۰-۹) to
 * ASCII '0'..'9' and strips non-digits so PINs entered on localized keyboards always match
 * the converter's ASCII numeric keypad.
 */
fun normalizeAsciiDigits(raw: String): String = buildString(raw.length) {
    for (ch in raw) {
        val digit = Character.digit(ch, 10)
        if (digit in 0..9) {
            append(('0'.code + digit).toChar())
        }
    }
}

