package dev.metricpad.app.feature.disguise

import dev.metricpad.app.feature.disguise.domain.UnitCategory

enum class TriggerGesture {
    LONG_PRESS_RESULT,
    TRIPLE_TAP_SWAP
}

enum class TriggerInputMode {
    KEYPAD_PIN,
    PASSPHRASE_PROMPT
}

/**
 * Non-sensitive trigger recipe stored in DataStore.
 * Never holds any passphrase, PIN, salt, or hash.
 */
data class TriggerConfig(
    val category: UnitCategory = UnitCategory.TEMPERATURE,
    val fromUnitId: String = "temp_c",
    val toUnitId: String = "temp_f",
    val gesture: TriggerGesture = TriggerGesture.LONG_PRESS_RESULT,
    val inputMode: TriggerInputMode = TriggerInputMode.KEYPAD_PIN
)
