package dev.metricpad.app.feature.disguise.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.metricpad.app.R
import dev.metricpad.app.feature.disguise.ConverterUiState
import dev.metricpad.app.feature.disguise.ConverterViewModel
import dev.metricpad.app.feature.disguise.data.RecentConversion
import dev.metricpad.app.feature.disguise.domain.MeasurementUnit
import dev.metricpad.app.feature.disguise.domain.UnitCatalog
import dev.metricpad.app.feature.disguise.domain.UnitCategory
import dev.metricpad.app.ui.theme.LocalMetricPadColors
import kotlinx.coroutines.launch

private enum class PickerTarget {
    FROM,
    TO
}

@Composable
fun ConverterScreen(
    viewModel: ConverterViewModel,
    onVersionSetupTriggered: (() -> Unit)? = null,
    preferencesExtraFooter: (@Composable () -> Unit)? = null
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val colors = LocalMetricPadColors.current
    val clipboard = LocalClipboardManager.current
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val copiedMessage = stringResource(R.string.converter_copied_toast)

    var pickerTarget by remember { mutableStateOf<PickerTarget?>(null) }
    var showPreferences by remember { mutableStateOf(false) }

    val copyResult: () -> Unit = {
        if (state.resultText.isNotBlank()) {
            clipboard.setText(AnnotatedString(state.resultText))
            scope.launch {
                snackbarHostState.currentSnackbarData?.dismiss()
                snackbarHostState.showSnackbar(copiedMessage)
            }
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
            ConverterTopBar(onOpenPreferences = { showPreferences = true })

            CategoryStrip(
                selected = state.category,
                onSelect = viewModel::selectCategory
            )

            Spacer(modifier = Modifier.height(12.dp))

            ConversionPanel(
                state = state,
                onSelectFrom = { pickerTarget = PickerTarget.FROM },
                onSelectTo = { pickerTarget = PickerTarget.TO },
                onSwap = viewModel::swapUnits,
                onCopyResult = copyResult,
                onLongPressResult = {
                    val consumed = viewModel.onResultLongPressed()
                    if (!consumed) {
                        copyResult()
                    }
                },
                modifier = Modifier.padding(horizontal = 16.dp)
            )

            Spacer(modifier = Modifier.height(12.dp))

            RecentsStrip(
                recents = state.recents,
                onSelectRecent = viewModel::restoreRecent,
                onClearRecents = viewModel::clearRecents,
                modifier = Modifier.weight(1f, fill = true)
            )

            NumericKeypad(
                allowNegative = state.category == UnitCategory.TEMPERATURE,
                onDigit = viewModel::onDigit,
                onDecimal = viewModel::onDecimalPoint,
                onNegate = viewModel::onNegate,
                onBackspace = viewModel::onBackspace,
                onClear = viewModel::onClear,
                onEquals = viewModel::onEqualsPressed,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            )
        }
    }

    pickerTarget?.let { target ->
        val units = UnitCatalog.unitsFor(state.category)
        val selectedId = if (target == PickerTarget.FROM) state.fromUnit.id else state.toUnit.id
        UnitPickerSheet(
            units = units,
            selectedUnitId = selectedId,
            onSelect = { unit ->
                if (target == PickerTarget.FROM) {
                    viewModel.selectFromUnit(unit)
                } else {
                    viewModel.selectToUnit(unit)
                }
            },
            onDismiss = { pickerTarget = null }
        )
    }

    if (showPreferences) {
        ConverterPreferencesSheet(
            themeMode = state.themeMode,
            precision = state.precision,
            hasRecents = state.recents.isNotEmpty(),
            onSelectTheme = viewModel::setThemeMode,
            onSelectPrecision = viewModel::setPrecision,
            onClearRecents = viewModel::clearRecents,
            onDismiss = { showPreferences = false },
            onVersionSetupTriggered = onVersionSetupTriggered,
            extraFooterContent = preferencesExtraFooter
        )
    }
}

@Composable
private fun ConverterTopBar(onOpenPreferences: () -> Unit) {
    val colors = LocalMetricPadColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = stringResource(R.string.app_name),
            style = MaterialTheme.typography.titleMedium,
            color = colors.textPrimary
        )
        IconButton(onClick = onOpenPreferences) {
            Icon(
                imageVector = Icons.Rounded.Tune,
                contentDescription = stringResource(R.string.converter_settings_cd),
                tint = colors.textSecondary
            )
        }
    }
}

@Composable
private fun CategoryStrip(
    selected: UnitCategory,
    onSelect: (UnitCategory) -> Unit
) {
    val colors = LocalMetricPadColors.current
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        items(UnitCategory.entries, key = { it.name }) { category ->
            val isSelected = category == selected
            Surface(
                onClick = { onSelect(category) },
                shape = RoundedCornerShape(8.dp),
                color = if (isSelected) colors.textPrimary else colors.surfaceElevated,
                border = BorderStroke(
                    1.dp,
                    if (isSelected) colors.textPrimary else colors.divider
                )
            ) {
                Text(
                    text = stringResource(category.labelRes()),
                    style = MaterialTheme.typography.labelLarge,
                    color = if (isSelected) colors.background else colors.textSecondary,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ConversionPanel(
    state: ConverterUiState,
    onSelectFrom: () -> Unit,
    onSelectTo: () -> Unit,
    onSwap: () -> Unit,
    onCopyResult: () -> Unit,
    onLongPressResult: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalMetricPadColors.current

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = colors.surfaceElevated,
        border = BorderStroke(1.dp, colors.divider)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Input ("From") section
            UnitRowBlock(
                roleLabel = stringResource(R.string.converter_from_label),
                unit = state.fromUnit,
                valueText = state.inputText.ifEmpty { "0" },
                isPlaceholder = state.inputText.isEmpty(),
                onSelectUnit = onSelectFrom,
                trailingAction = null
            )

            // Hairline divider with centered swap button
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                contentAlignment = Alignment.Center
            ) {
                HorizontalDivider(color = colors.divider)
                Surface(
                    onClick = onSwap,
                    shape = CircleShape,
                    color = colors.surfaceActive,
                    border = BorderStroke(1.dp, colors.divider),
                    modifier = Modifier.size(36.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.SwapVert,
                            contentDescription = stringResource(R.string.converter_swap_cd),
                            tint = colors.textPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            // Output ("To") section — supports tap-to-copy and long-press hook
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .combinedClickable(
                        onClick = onCopyResult,
                        onLongClick = onLongPressResult
                    )
            ) {
                UnitRowBlock(
                    roleLabel = stringResource(R.string.converter_to_label),
                    unit = state.toUnit,
                    valueText = state.resultText.ifEmpty { "0" },
                    isPlaceholder = state.resultText.isEmpty(),
                    onSelectUnit = onSelectTo,
                    trailingAction = {
                        IconButton(
                            onClick = onCopyResult,
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ContentCopy,
                                contentDescription = stringResource(R.string.converter_copy_cd),
                                tint = colors.textSecondary,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                )
            }
        }
    }
}

@Composable
private fun UnitRowBlock(
    roleLabel: String,
    unit: MeasurementUnit,
    valueText: String,
    isPlaceholder: Boolean,
    onSelectUnit: () -> Unit,
    trailingAction: (@Composable () -> Unit)?
) {
    val colors = LocalMetricPadColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Surface(
                onClick = onSelectUnit,
                shape = RoundedCornerShape(8.dp),
                color = colors.surface,
                border = BorderStroke(1.dp, colors.divider)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(start = 10.dp, end = 6.dp, top = 6.dp, bottom = 6.dp)
                ) {
                    Text(
                        text = "${unit.symbol} · ${unit.displayName}",
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = null,
                        tint = colors.textSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = roleLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.textSecondary
                )
                trailingAction?.invoke()
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Keep numeric values LTR even when the surrounding UI layout is RTL (e.g. Arabic).
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                contentAlignment = Alignment.CenterEnd
            ) {
                Text(
                    text = valueText,
                    style = MaterialTheme.typography.displaySmall,
                    color = if (isPlaceholder) colors.textSecondary else colors.textPrimary,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun RecentsStrip(
    recents: List<RecentConversion>,
    onSelectRecent: (RecentConversion) -> Unit,
    onClearRecents: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalMetricPadColors.current

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = stringResource(R.string.converter_recents_title),
                style = MaterialTheme.typography.labelMedium,
                color = colors.textSecondary
            )
            if (recents.isNotEmpty()) {
                TextButton(
                    onClick = onClearRecents,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = stringResource(R.string.converter_clear_recents),
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.textSecondary
                    )
                }
            }
        }

        if (recents.isEmpty()) {
            Text(
                text = stringResource(R.string.converter_recents_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSecondary,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp)
            )
        } else {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                items(recents, key = { it.id }) { item ->
                    Surface(
                        onClick = { onSelectRecent(item) },
                        shape = RoundedCornerShape(10.dp),
                        color = colors.surfaceElevated,
                        border = BorderStroke(1.dp, colors.divider)
                    ) {
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                            Text(
                                text = "${item.inputText} ${item.fromSymbol} = ${item.resultText} ${item.toSymbol}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.textPrimary,
                                maxLines = 1,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NumericKeypad(
    allowNegative: Boolean,
    onDigit: (Char) -> Unit,
    onDecimal: () -> Unit,
    onNegate: () -> Unit,
    onBackspace: () -> Unit,
    onClear: () -> Unit,
    onEquals: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalMetricPadColors.current

    // Keep digit layout LTR across locales so 7-8-9 stays top-left like hardware calculators.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Column(
            modifier = modifier,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            KeypadRow {
                DigitKey("7", onClick = { onDigit('7') }, modifier = Modifier.weight(1f))
                DigitKey("8", onClick = { onDigit('8') }, modifier = Modifier.weight(1f))
                DigitKey("9", onClick = { onDigit('9') }, modifier = Modifier.weight(1f))
                ActionKey(
                    label = stringResource(R.string.converter_key_clear),
                    onClick = onClear,
                    modifier = Modifier.weight(1f)
                )
            }
            KeypadRow {
                DigitKey("4", onClick = { onDigit('4') }, modifier = Modifier.weight(1f))
                DigitKey("5", onClick = { onDigit('5') }, modifier = Modifier.weight(1f))
                DigitKey("6", onClick = { onDigit('6') }, modifier = Modifier.weight(1f))
                Surface(
                    onClick = onBackspace,
                    shape = RoundedCornerShape(10.dp),
                    color = colors.surfaceActive,
                    border = BorderStroke(1.dp, colors.divider),
                    modifier = Modifier
                        .weight(1f)
                        .height(54.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Backspace,
                            contentDescription = stringResource(R.string.converter_key_backspace_cd),
                            tint = colors.textPrimary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
            KeypadRow {
                DigitKey("1", onClick = { onDigit('1') }, modifier = Modifier.weight(1f))
                DigitKey("2", onClick = { onDigit('2') }, modifier = Modifier.weight(1f))
                DigitKey("3", onClick = { onDigit('3') }, modifier = Modifier.weight(1f))
                ActionKey(
                    label = stringResource(R.string.converter_key_negate),
                    enabled = allowNegative,
                    onClick = onNegate,
                    modifier = Modifier.weight(1f)
                )
            }
            KeypadRow {
                DigitKey("0", onClick = { onDigit('0') }, modifier = Modifier.weight(2f))
                DigitKey(".", onClick = onDecimal, modifier = Modifier.weight(1f))
                Surface(
                    onClick = onEquals,
                    shape = RoundedCornerShape(10.dp),
                    color = colors.textPrimary,
                    modifier = Modifier
                        .weight(1f)
                        .height(54.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = stringResource(R.string.converter_key_save),
                            style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.background
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun KeypadRow(content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        content = content
    )
}

@Composable
private fun DigitKey(
    label: String,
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
            .height(54.dp)
            .clip(RoundedCornerShape(10.dp))
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = label,
                style = MaterialTheme.typography.headlineSmall,
                color = colors.textPrimary
            )
        }
    }
}

@Composable
private fun ActionKey(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val colors = LocalMetricPadColors.current
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(10.dp),
        color = colors.surfaceActive,
        border = BorderStroke(1.dp, colors.divider),
        modifier = modifier.height(54.dp)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = label,
                style = MaterialTheme.typography.titleMedium,
                color = if (enabled) colors.textPrimary else colors.textSecondary.copy(alpha = 0.4f)
            )
        }
    }
}
