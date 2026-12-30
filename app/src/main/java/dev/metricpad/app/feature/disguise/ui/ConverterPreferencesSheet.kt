package dev.metricpad.app.feature.disguise.ui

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.metricpad.app.BuildConfig
import dev.metricpad.app.R
import dev.metricpad.app.feature.disguise.domain.DecimalPrecision
import dev.metricpad.app.ui.theme.AppThemeMode
import dev.metricpad.app.ui.theme.LocalMetricPadColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConverterPreferencesSheet(
    themeMode: AppThemeMode,
    precision: DecimalPrecision,
    hasRecents: Boolean,
    onSelectTheme: (AppThemeMode) -> Unit,
    onSelectPrecision: (DecimalPrecision) -> Unit,
    onClearRecents: () -> Unit,
    onDismiss: () -> Unit,
    onVersionSetupTriggered: (() -> Unit)? = null,
    extraFooterContent: (@Composable () -> Unit)? = null
) {
    val colors = LocalMetricPadColors.current
    var versionTapCount by remember { mutableIntStateOf(0) }
    var lastVersionTapMs by remember { mutableLongStateOf(0L) }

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
                .padding(horizontal = 20.dp, vertical = 16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.prefs_title),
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
            Spacer(modifier = Modifier.height(16.dp))

            // Theme selector
            SectionHeader(text = stringResource(R.string.prefs_theme_section))
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val options = listOf(
                    AppThemeMode.DARK to R.string.prefs_theme_dark,
                    AppThemeMode.LIGHT to R.string.prefs_theme_light,
                    AppThemeMode.SYSTEM to R.string.prefs_theme_system
                )
                options.forEach { (mode, labelRes) ->
                    OptionChip(
                        label = stringResource(labelRes),
                        selected = themeMode == mode,
                        onClick = { onSelectTheme(mode) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            // Decimal precision selector
            SectionHeader(text = stringResource(R.string.prefs_precision_section))
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val options = listOf(
                    DecimalPrecision.AUTO to R.string.prefs_precision_auto,
                    DecimalPrecision.TWO to R.string.prefs_precision_2,
                    DecimalPrecision.FOUR to R.string.prefs_precision_4,
                    DecimalPrecision.SIX to R.string.prefs_precision_6
                )
                options.forEach { (prec, labelRes) ->
                    OptionChip(
                        label = stringResource(labelRes),
                        selected = precision == prec,
                        onClick = { onSelectPrecision(prec) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            // History action
            SectionHeader(text = stringResource(R.string.prefs_history_section))
            Spacer(modifier = Modifier.height(8.dp))
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = colors.surface,
                border = BorderStroke(1.dp, colors.divider),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = hasRecents) {
                        onClearRecents()
                    }
            ) {
                Text(
                    text = stringResource(R.string.prefs_clear_history_action),
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (hasRecents) colors.destructive else colors.textSecondary,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
                )
            }

            Spacer(modifier = Modifier.height(18.dp))
            HorizontalDivider(color = colors.divider)
            Spacer(modifier = Modifier.height(14.dp))

            SectionHeader(text = stringResource(R.string.prefs_about_section))
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.prefs_about_summary),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSecondary
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.prefs_version_label, BuildConfig.VERSION_NAME),
                style = MaterialTheme.typography.labelMedium,
                color = colors.textSecondary,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(
                        interactionSource = androidx.compose.runtime.remember {
                            androidx.compose.foundation.interaction.MutableInteractionSource()
                        },
                        indication = null
                    ) {
                        val callback = onVersionSetupTriggered ?: return@clickable
                        val now = System.currentTimeMillis()
                        if (now - lastVersionTapMs > 2_500L) {
                            versionTapCount = 1
                        } else {
                            versionTapCount += 1
                        }
                        lastVersionTapMs = now
                        if (versionTapCount >= 5) {
                            versionTapCount = 0
                            onDismiss()
                            callback()
                        }
                    }
                    .padding(vertical = 6.dp)
            )

            if (extraFooterContent != null) {
                Spacer(modifier = Modifier.height(12.dp))
                extraFooterContent()
            }

            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}

@Composable
private fun SectionHeader(text: String) {
    val colors = LocalMetricPadColors.current
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = colors.textSecondary
    )
}

@Composable
private fun OptionChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalMetricPadColors.current
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(8.dp),
        color = if (selected) colors.textPrimary else colors.surface,
        border = BorderStroke(1.dp, if (selected) colors.textPrimary else colors.divider)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) colors.background else colors.textPrimary,
            maxLines = 1,
            modifier = Modifier
                .padding(horizontal = 8.dp, vertical = 10.dp)
                .fillMaxWidth(),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center
        )
    }
}
