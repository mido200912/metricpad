package dev.metricpad.app.core.security

enum class AutoLockTimeout(val durationMs: Long) {
    IMMEDIATE_ON_BACKGROUND(0L),
    SECONDS_30(30_000L),
    MINUTE_1(60_000L),
    MINUTES_5(300_000L)
}

/**
 * Pure monotonic-clock auto-lock evaluator.
 * Uses elapsed realtime (unaffected by wall-clock changes) to decide both foreground inactivity
 * expiration and background ON_STOP lock behavior while ignoring configuration changes.
 */
class AutoLockController(
    private val elapsedRealtimeMs: () -> Long
) {
    @Volatile
    private var lastInteractionElapsedMs: Long = elapsedRealtimeMs()

    fun recordInteraction() {
        lastInteractionElapsedMs = elapsedRealtimeMs()
    }

    fun resetOnUnlock() {
        lastInteractionElapsedMs = elapsedRealtimeMs()
    }

    /**
     * Evaluates whether `MainActivity.onStop()` should immediately lock the active vault.
     * Always returns false during screen rotations (`isChangingConfigurations`) or while a
     * system Photo Picker / SAF / MediaStore dialog is temporarily in front.
     */
    fun shouldLockOnStop(
        timeout: AutoLockTimeout,
        isChangingConfigurations: Boolean,
        awaitingExternalPicker: Boolean
    ): Boolean {
        if (isChangingConfigurations || awaitingExternalPicker) return false
        return timeout == AutoLockTimeout.IMMEDIATE_ON_BACKGROUND
    }

    /**
     * Checks whether a timed inactivity window has elapsed.
     * Call synchronously in `onStart`/`onResume` before drawing vault UI as well as on foreground tick.
     */
    fun isExpired(timeout: AutoLockTimeout): Boolean {
        if (timeout == AutoLockTimeout.IMMEDIATE_ON_BACKGROUND) return false
        val elapsed = elapsedRealtimeMs() - lastInteractionElapsedMs
        return elapsed >= timeout.durationMs
    }

    fun remainingUntilLockMs(timeout: AutoLockTimeout): Long {
        if (timeout == AutoLockTimeout.IMMEDIATE_ON_BACKGROUND) return Long.MAX_VALUE
        val elapsed = (elapsedRealtimeMs() - lastInteractionElapsedMs).coerceAtLeast(0L)
        return (timeout.durationMs - elapsed).coerceAtLeast(0L)
    }
}
