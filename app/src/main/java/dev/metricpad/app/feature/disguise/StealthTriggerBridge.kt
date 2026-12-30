package dev.metricpad.app.feature.disguise

import dev.metricpad.app.feature.disguise.domain.UnitCategory

/**
 * Snapshot of current converter inputs passed to any gesture listener.
 * Keeps `feature.disguise` strictly decoupled from vault/crypto packages so the cover
 * utility can be replaced independently.
 */
data class ConverterContext(
    val category: UnitCategory,
    val fromUnitId: String,
    val toUnitId: String,
    val rawInput: String,
    val formattedResult: String
)

/**
 * Hook interface for optional secondary actions bound to neutral converter gestures.
 * Returning true indicates the gesture was consumed; false lets the converter perform its default behavior.
 */
interface StealthTriggerBridge {
    fun onSwapTapped(context: ConverterContext): Boolean = false
    fun onResultLongPressed(context: ConverterContext): Boolean = false
    fun onEqualsTapped(context: ConverterContext): Boolean = false
}

object NoOpStealthTriggerBridge : StealthTriggerBridge
