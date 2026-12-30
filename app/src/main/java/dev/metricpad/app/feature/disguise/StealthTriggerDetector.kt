package dev.metricpad.app.feature.disguise

/**
 * Pure gesture detector implementing [StealthTriggerBridge] while keeping `feature.disguise`
 * unaware of cryptographic or vault internals.
 *
 * Always returns `false` on PIN attempts so the converter executes normally if the code is
 * wrong — leaving zero visual error, toast, vibration, or lockout hint on the cover screen.
 */
class StealthTriggerDetector(
    private val configProvider: () -> TriggerConfig,
    private val isConfiguredProvider: () -> Boolean,
    private val onAttemptKeypadUnlock: (CharArray) -> Unit,
    private val onRequestPassphrasePrompt: () -> Unit,
    private val onEmptyInputTrigger: () -> Boolean = { false },
    private val clockMillis: () -> Long = { System.currentTimeMillis() }
) : StealthTriggerBridge {

    private var swapTapCount = 0
    private var lastSwapTapMs = 0L

    override fun onResultLongPressed(context: ConverterContext): Boolean {
        if (!isConfiguredProvider()) return false
        val config = configProvider()
        if (config.gesture != TriggerGesture.LONG_PRESS_RESULT) return false
        if (!matchesExactPair(context, config)) return false

        return dispatchTrigger(config, context.rawInput)
    }

    override fun onSwapTapped(context: ConverterContext): Boolean {
        if (!isConfiguredProvider()) return false
        val config = configProvider()
        if (config.gesture != TriggerGesture.TRIPLE_TAP_SWAP) return false

        // Because taps 1 and 2 swap the unit pair back and forth, match either direction of the pair.
        if (!matchesUnorderedPair(context, config)) {
            swapTapCount = 0
            return false
        }

        val now = clockMillis()
        if (now - lastSwapTapMs > TRIPLE_TAP_WINDOW_MS) {
            swapTapCount = 1
        } else {
            swapTapCount += 1
        }
        lastSwapTapMs = now

        if (swapTapCount >= REQUIRED_SWAP_TAPS) {
            swapTapCount = 0
            return dispatchTrigger(config, context.rawInput)
        }
        return false
    }

    private fun dispatchTrigger(config: TriggerConfig, rawInput: String): Boolean {
        val cleaned = rawInput.trim()
        // Optional stealth biometric trigger activates only when converter input is empty.
        if (cleaned.isEmpty() && onEmptyInputTrigger()) {
            return true
        }
        return when (config.inputMode) {
            TriggerInputMode.KEYPAD_PIN -> {
                if (cleaned.isNotEmpty()) {
                    onAttemptKeypadUnlock(cleaned.toCharArray())
                }
                // Let converter behave cleanly without error hints if the PIN does not match.
                false
            }
            TriggerInputMode.PASSPHRASE_PROMPT -> {
                onRequestPassphrasePrompt()
                true
            }
        }
    }

    private fun matchesExactPair(context: ConverterContext, config: TriggerConfig): Boolean =
        context.category == config.category &&
            context.fromUnitId == config.fromUnitId &&
            context.toUnitId == config.toUnitId

    private fun matchesUnorderedPair(context: ConverterContext, config: TriggerConfig): Boolean {
        if (context.category != config.category) return false
        return (context.fromUnitId == config.fromUnitId && context.toUnitId == config.toUnitId) ||
            (context.fromUnitId == config.toUnitId && context.toUnitId == config.fromUnitId)
    }

    companion object {
        private const val REQUIRED_SWAP_TAPS = 3
        private const val TRIPLE_TAP_WINDOW_MS = 1_800L
    }
}
