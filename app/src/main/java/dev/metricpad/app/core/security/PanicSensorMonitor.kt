package dev.metricpad.app.core.security

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlin.math.sqrt

/**
 * Pure accelerometer gesture state machine for debounced panic lock detection.
 *
 * - Shake: requires >= 2 distinct peaks exceeding 2.6g (with >= 140ms inter-peak refractory gap
 *   so one continuous sample burst cannot double-count) within a 550ms window.
 * - Face-down flip: requires the device to first be upright/tilted (z > 3.0 m/s^2) and then
 *   remain face-down (z < -8.5 m/s^2) continuously for >= 300ms.
 */
class PanicGestureEvaluator {
    private var shakeFirstPeakMs: Long = -1L
    private var shakeLastPeakMs: Long = -1L
    private var shakePeakCount: Int = 0

    private var wasUpright: Boolean = false
    private var faceDownStartMs: Long = -1L

    fun reset() {
        shakeFirstPeakMs = -1L
        shakeLastPeakMs = -1L
        shakePeakCount = 0
        wasUpright = false
        faceDownStartMs = -1L
    }

    fun onAccelerometerSample(
        x: Float,
        y: Float,
        z: Float,
        timestampMs: Long,
        shakeEnabled: Boolean,
        flipEnabled: Boolean
    ): Boolean {
        if (shakeEnabled && evaluateShake(x, y, z, timestampMs)) {
            reset()
            return true
        }
        if (flipEnabled && evaluateFaceDownFlip(z, timestampMs)) {
            reset()
            return true
        }
        return false
    }

    private fun evaluateShake(x: Float, y: Float, z: Float, nowMs: Long): Boolean {
        val magnitude = sqrt((x * x + y * y + z * z).toDouble())
        val gForce = magnitude / GRAVITY_EARTH
        if (gForce < SHAKE_G_THRESHOLD) {
            if (shakeFirstPeakMs >= 0L && nowMs - shakeFirstPeakMs > SHAKE_WINDOW_MS) {
                shakePeakCount = 0
                shakeFirstPeakMs = -1L
                shakeLastPeakMs = -1L
            }
            return false
        }

        // Ignore samples within the same single acceleration spike.
        if (shakeLastPeakMs >= 0L && nowMs - shakeLastPeakMs < SHAKE_PEAK_DEBOUNCE_MS) {
            return false
        }

        if (shakeFirstPeakMs < 0L || nowMs - shakeFirstPeakMs > SHAKE_WINDOW_MS) {
            shakeFirstPeakMs = nowMs
            shakeLastPeakMs = nowMs
            shakePeakCount = 1
            return false
        }

        shakeLastPeakMs = nowMs
        shakePeakCount += 1
        return shakePeakCount >= REQUIRED_SHAKE_PEAKS
    }

    private fun evaluateFaceDownFlip(z: Float, nowMs: Long): Boolean {
        if (z > UPRIGHT_Z_THRESHOLD) {
            wasUpright = true
            faceDownStartMs = -1L
            return false
        }
        if (!wasUpright) {
            return false
        }
        if (z < FACE_DOWN_Z_THRESHOLD) {
            if (faceDownStartMs < 0L) {
                faceDownStartMs = nowMs
                return false
            }
            return (nowMs - faceDownStartMs) >= FACE_DOWN_SUSTAIN_MS
        } else {
            faceDownStartMs = -1L
            return false
        }
    }

    companion object {
        const val GRAVITY_EARTH = 9.80665
        const val SHAKE_G_THRESHOLD = 2.6
        const val SHAKE_WINDOW_MS = 550L
        const val SHAKE_PEAK_DEBOUNCE_MS = 140L
        const val REQUIRED_SHAKE_PEAKS = 2

        const val UPRIGHT_Z_THRESHOLD = 3.0f
        const val FACE_DOWN_Z_THRESHOLD = -8.5f
        const val FACE_DOWN_SUSTAIN_MS = 300L
    }
}

/**
 * Android SensorManager wrapper registering `TYPE_ACCELEROMETER` strictly while the vault is
 * unlocked, resumed, and at least one panic gesture toggle is enabled.
 */
class PanicSensorMonitor(
    context: Context,
    private val onPanicLockTriggered: () -> Unit
) : SensorEventListener {

    private val sensorManager = context.applicationContext.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val accelerometer: Sensor? = sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val evaluator = PanicGestureEvaluator()

    private var registered = false
    private var shakeEnabled = false
    private var flipEnabled = false

    fun updateState(
        isUnlocked: Boolean,
        isResumed: Boolean,
        shakeEnabled: Boolean,
        flipEnabled: Boolean
    ) {
        this.shakeEnabled = shakeEnabled
        this.flipEnabled = flipEnabled
        val shouldListen = isUnlocked && isResumed && (shakeEnabled || flipEnabled)
        if (shouldListen) {
            startListening()
        } else {
            stopListening()
        }
    }

    fun stopListening() {
        if (!registered) return
        registered = false
        sensorManager?.unregisterListener(this)
        evaluator.reset()
    }

    private fun startListening() {
        if (registered || accelerometer == null) return
        evaluator.reset()
        registered = sensorManager?.registerListener(
            this,
            accelerometer,
            SensorManager.SENSOR_DELAY_UI
        ) == true
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (!registered || event == null || event.sensor.type != Sensor.TYPE_ACCELEROMETER) return
        val timestampMs = event.timestamp / 1_000_000L
        val triggered = evaluator.onAccelerometerSample(
            x = event.values[0],
            y = event.values[1],
            z = event.values[2],
            timestampMs = timestampMs,
            shakeEnabled = shakeEnabled,
            flipEnabled = flipEnabled
        )
        if (triggered) {
            stopListening()
            onPanicLockTriggered()
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}
