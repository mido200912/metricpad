package dev.metricpad.app.feature.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.metricpad.app.R
import dev.metricpad.app.core.security.LauncherIconAlias
import dev.metricpad.app.ui.theme.LocalMetricPadColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun IconSwitcherSheet(
    activeAlias: LauncherIconAlias,
    onConfirmSwitch: (LauncherIconAlias) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LocalMetricPadColors.current
    var pendingAlias by remember { mutableStateOf<LauncherIconAlias?>(null) }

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
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(R.string.icon_switcher_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.textPrimary
                )
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, stringResource(R.string.prefs_close_cd), tint = colors.textSecondary)
                }
            }
            Text(
                text = stringResource(R.string.icon_switcher_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSecondary
            )
            HorizontalDivider(color = colors.divider)

            LauncherIconAlias.entries.forEach { alias ->
                val isCurrent = alias == activeAlias
                Surface(
                    onClick = {
                        if (!isCurrent) {
                            pendingAlias = alias
                        }
                    },
                    shape = RoundedCornerShape(12.dp),
                    color = if (isCurrent) colors.surfaceActive else colors.surface,
                    border = BorderStroke(1.dp, if (isCurrent) colors.textPrimary else colors.divider),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(colors.surfaceElevated),
                            contentAlignment = Alignment.Center
                        ) {
                            Image(
                                painter = painterResource(alias.previewForegroundRes),
                                contentDescription = stringResource(alias.labelRes),
                                modifier = Modifier.size(44.dp)
                            )
                        }
                        Spacer(modifier = Modifier.size(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(alias.labelRes),
                                style = MaterialTheme.typography.bodyLarge,
                                color = colors.textPrimary
                            )
                            if (isCurrent) {
                                Text(
                                    text = stringResource(R.string.icon_switcher_active_badge),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = colors.textSecondary
                                )
                            }
                        }
                        if (isCurrent) {
                            Icon(Icons.Rounded.Check, contentDescription = null, tint = colors.textPrimary)
                        }
                    }
                }
            }
        }
    }

    pendingAlias?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingAlias = null },
            containerColor = colors.surfaceElevated,
            titleContentColor = colors.textPrimary,
            textContentColor = colors.textSecondary,
            title = { Text(stringResource(R.string.icon_switcher_confirm_title)) },
            text = { Text(stringResource(R.string.icon_switcher_confirm_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingAlias = null
                        onConfirmSwitch(target)
                        onDismiss()
                    }
                ) {
                    Text(stringResource(R.string.action_confirm), color = colors.textPrimary)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingAlias = null }) {
                    Text(stringResource(R.string.action_cancel), color = colors.textSecondary)
                }
            }
        )
    }
}
