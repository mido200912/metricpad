package dev.metricpad.app.feature.disguise

import dev.metricpad.app.feature.disguise.domain.UnitCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StealthTriggerDetectorTest {

    @Test
    fun longPressResult_triggersOnlyOnConfiguredPairWhenConfigured() {
        val captured = mutableListOf<String>()
        var configured = false
        val config = TriggerConfig(
            category = UnitCategory.TEMPERATURE,
            fromUnitId = "temp_c",
            toUnitId = "temp_f",
            gesture = TriggerGesture.LONG_PRESS_RESULT,
            inputMode = TriggerInputMode.KEYPAD_PIN
        )

        val detector = StealthTriggerDetector(
            configProvider = { config },
            isConfiguredProvider = { configured },
            onAttemptKeypadUnlock = { captured.add(String(it)) },
            onRequestPassphrasePrompt = {}
        )

        val matchingCtx = ConverterContext(
            category = UnitCategory.TEMPERATURE,
            fromUnitId = "temp_c",
            toUnitId = "temp_f",
            rawInput = "2580",
            formattedResult = "4676"
        )
        val wrongPairCtx = matchingCtx.copy(fromUnitId = "temp_f", toUnitId = "temp_c")

        // Before setup: ignored
        assertFalse(detector.onResultLongPressed(matchingCtx))
        assertTrue(captured.isEmpty())

        configured = true
        // Wrong pair: ignored
        assertFalse(detector.onResultLongPressed(wrongPairCtx))
        assertTrue(captured.isEmpty())

        // Exact pair: dispatches PIN silently without consuming normal converter UX
        assertFalse(detector.onResultLongPressed(matchingCtx))
        assertEquals(listOf("2580"), captured)
    }

    @Test
    fun tripleTapSwap_handlesUnitFlipAcrossThreeRapidTaps() {
        val captured = mutableListOf<String>()
        var now = 1_000L
        val config = TriggerConfig(
            category = UnitCategory.TEMPERATURE,
            fromUnitId = "temp_c",
            toUnitId = "temp_f",
            gesture = TriggerGesture.TRIPLE_TAP_SWAP,
            inputMode = TriggerInputMode.KEYPAD_PIN
        )

        val detector = StealthTriggerDetector(
            configProvider = { config },
            isConfiguredProvider = { true },
            onAttemptKeypadUnlock = { captured.add(String(it)) },
            onRequestPassphrasePrompt = {},
            clockMillis = { now }
        )

        val cToF = ConverterContext(UnitCategory.TEMPERATURE, "temp_c", "temp_f", "9090", "16394")
        val fToC = ConverterContext(UnitCategory.TEMPERATURE, "temp_f", "temp_c", "9090", "5032.22")

        // Tap 1 (C -> F), Tap 2 (swapped F -> C), Tap 3 (back to C -> F) within window
        assertFalse(detector.onSwapTapped(cToF))
        now += 300L
        assertFalse(detector.onSwapTapped(fToC))
        assertTrue(captured.isEmpty())
        now += 300L
        assertFalse(detector.onSwapTapped(cToF))
        assertEquals(listOf("9090"), captured)
    }

    @Test
    fun passphrasePromptMode_opensPromptOnlyWhenConfigured() {
        var promptOpened = 0
        val config = TriggerConfig(
            category = UnitCategory.LENGTH,
            fromUnitId = "len_m",
            toUnitId = "len_ft",
            gesture = TriggerGesture.LONG_PRESS_RESULT,
            inputMode = TriggerInputMode.PASSPHRASE_PROMPT
        )

        val detector = StealthTriggerDetector(
            configProvider = { config },
            isConfiguredProvider = { true },
            onAttemptKeypadUnlock = {},
            onRequestPassphrasePrompt = { promptOpened++ }
        )

        val ctx = ConverterContext(UnitCategory.LENGTH, "len_m", "len_ft", "1", "3.2808")
        assertTrue(detector.onResultLongPressed(ctx))
        assertEquals(1, promptOpened)
    }
}
