package dev.metricpad.app.core.security

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

class AutoLockAndPanicTest {

    @Test
    fun autoLockController_enforcesTimeoutsAndIgnoresConfigChangeAndPicker() {
        var nowMs = 10_000L
        val controller = AutoLockController(elapsedRealtimeMs = { nowMs })

        // Immediate mode locks on normal onStop, but NEVER on rotation or external picker
        assertTrue(
            controller.shouldLockOnStop(
                timeout = AutoLockTimeout.IMMEDIATE_ON_BACKGROUND,
                isChangingConfigurations = false,
                awaitingExternalPicker = false
            )
        )
        assertFalse(
            controller.shouldLockOnStop(
                timeout = AutoLockTimeout.IMMEDIATE_ON_BACKGROUND,
                isChangingConfigurations = true,
                awaitingExternalPicker = false
            )
        )
        assertFalse(
            controller.shouldLockOnStop(
                timeout = AutoLockTimeout.IMMEDIATE_ON_BACKGROUND,
                isChangingConfigurations = false,
                awaitingExternalPicker = true
            )
        )

        // Timed mode does NOT lock immediately on stop, expires strictly on monotonic elapsed time
        assertFalse(
            controller.shouldLockOnStop(
                timeout = AutoLockTimeout.SECONDS_30,
                isChangingConfigurations = false,
                awaitingExternalPicker = false
            )
        )
        controller.resetOnUnlock()
        nowMs += 29_999L
        assertFalse(controller.isExpired(AutoLockTimeout.SECONDS_30))
        assertEquals(1L, controller.remainingUntilLockMs(AutoLockTimeout.SECONDS_30))

        // User touch resets the 30s countdown
        controller.recordInteraction()
        nowMs += 20_000L
        assertFalse(controller.isExpired(AutoLockTimeout.SECONDS_30))

        nowMs += 10_000L
        assertTrue(controller.isExpired(AutoLockTimeout.SECONDS_30))
        assertEquals(0L, controller.remainingUntilLockMs(AutoLockTimeout.SECONDS_30))
    }

    @Test
    fun panicGestureEvaluator_shakeRequiresTwoDebouncedPeaksWithinWindow() {
        val eval = PanicGestureEvaluator()
        val spike = 27.0f // ~2.75g (> 2.6g threshold)

        // Peak 1 at t=1000
        assertFalse(eval.onAccelerometerSample(spike, 0f, 0f, 1_000L, shakeEnabled = true, flipEnabled = false))
        // Sample 50ms later is inside same spike burst -> debounced
        assertFalse(eval.onAccelerometerSample(spike, 0f, 0f, 1_050L, shakeEnabled = true, flipEnabled = false))
        // Peak 2 at t=1250 (250ms after peak 1, within 550ms window) -> triggers!
        assertTrue(eval.onAccelerometerSample(spike, 0f, 0f, 1_250L, shakeEnabled = true, flipEnabled = false))

        // Peaks too far apart (> 550ms) do NOT trigger
        assertFalse(eval.onAccelerometerSample(spike, 0f, 0f, 2_000L, shakeEnabled = true, flipEnabled = false))
        assertFalse(eval.onAccelerometerSample(spike, 0f, 0f, 2_700L, shakeEnabled = true, flipEnabled = false))
    }

    @Test
    fun panicGestureEvaluator_flipRequiresUprightThenSustainedFaceDown() {
        val eval = PanicGestureEvaluator()

        // Already face-down without prior upright reading must NOT trigger
        assertFalse(eval.onAccelerometerSample(0f, 0f, -9.6f, 1_000L, shakeEnabled = false, flipEnabled = true))
        assertFalse(eval.onAccelerometerSample(0f, 0f, -9.6f, 1_500L, shakeEnabled = false, flipEnabled = true))

        // Device held upright (z > 3.0) arms flip detector
        assertFalse(eval.onAccelerometerSample(0f, 0f, 8.5f, 2_000L, shakeEnabled = false, flipEnabled = true))

        // Brief face-down dip (< 300ms) followed by tilt back up cancels pending flip
        assertFalse(eval.onAccelerometerSample(0f, 0f, -9.2f, 2_200L, shakeEnabled = false, flipEnabled = true))
        assertFalse(eval.onAccelerometerSample(0f, 0f, -9.2f, 2_400L, shakeEnabled = false, flipEnabled = true))
        assertFalse(eval.onAccelerometerSample(0f, 0f, 1.0f, 2_450L, shakeEnabled = false, flipEnabled = true))

        // Sustained face-down (>= 300ms) triggers panic lock
        assertFalse(eval.onAccelerometerSample(0f, 0f, -9.5f, 3_000L, shakeEnabled = false, flipEnabled = true))
        assertFalse(eval.onAccelerometerSample(0f, 0f, -9.5f, 3_200L, shakeEnabled = false, flipEnabled = true))
        assertTrue(eval.onAccelerometerSample(0f, 0f, -9.5f, 3_320L, shakeEnabled = false, flipEnabled = true))
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class IconAliasManagerTest {

    @Test
    fun switchAlias_keepsExactlyOneAliasEnabled() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val pm = context.packageManager
        val pkg = context.packageName

        assertTrue(IconAliasManager.switchAlias(context, LauncherIconAlias.UNIT_LOG))
        assertEquals(LauncherIconAlias.UNIT_LOG, IconAliasManager.getActiveAlias(context))
        assertEquals(
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
            pm.getComponentEnabledSetting(ComponentName(pkg, LauncherIconAlias.UNIT_LOG.componentClassName))
        )
        assertEquals(
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            pm.getComponentEnabledSetting(ComponentName(pkg, LauncherIconAlias.METRIC_PAD.componentClassName))
        )
        assertEquals(
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            pm.getComponentEnabledSetting(ComponentName(pkg, LauncherIconAlias.SIMPLE_TIMER.componentClassName))
        )

        assertTrue(IconAliasManager.switchAlias(context, LauncherIconAlias.SIMPLE_TIMER))
        assertEquals(LauncherIconAlias.SIMPLE_TIMER, IconAliasManager.getActiveAlias(context))
    }
}
