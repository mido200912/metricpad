package dev.metricpad.app.feature.settings

import androidx.compose.runtime.Composable
import dev.metricpad.app.feature.disguise.TriggerConfig
import dev.metricpad.app.feature.vault.ui.TriggerRuleDialog

/**
 * Settings entry wrapper for configuring the stealth converter trigger unit pair,
 * gesture, and entry mode.
 */
@Composable
fun TriggerConfigSheet(
    initial: TriggerConfig,
    onSave: (TriggerConfig) -> Unit,
    onDismiss: () -> Unit
) {
    TriggerRuleDialog(
        initial = initial,
        onSave = onSave,
        onDismiss = onDismiss
    )
}
