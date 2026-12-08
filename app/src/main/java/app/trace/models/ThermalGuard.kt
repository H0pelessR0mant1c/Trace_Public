package app.trace.models

import android.content.Context
import android.os.PowerManager

/**
 * Keeps Trace from adding heat when the phone is already warm or saving battery. Uses Android's own
 * thermal status (the same signal games use to drop quality): from MODERATE up, and in battery saver,
 * the optional cleanup model is skipped (the punctuation rules still run) and speech uses 2 threads.
 */
object ThermalGuard {
    fun status(c: Context): Int = runCatching { c.getSystemService(PowerManager::class.java).currentThermalStatus }
        .getOrDefault(PowerManager.THERMAL_STATUS_NONE)

    /** null = cleanup may run; otherwise why not (shown in Diagnostics). */
    fun cleanupBlockedReason(c: Context): String? {
        val pm = c.getSystemService(PowerManager::class.java) ?: return null
        return when {
            status(c) >= PowerManager.THERMAL_STATUS_MODERATE -> "phone is warm"
            pm.isPowerSaveMode -> "battery saver"
            else -> null
        }
    }

    fun threads(c: Context, base: Int): Int {
        val pm = c.getSystemService(PowerManager::class.java)
        return if (status(c) >= PowerManager.THERMAL_STATUS_MODERATE || pm?.isPowerSaveMode == true) minOf(base, 2) else base
    }

    fun label(c: Context): String = when (status(c)) {
        PowerManager.THERMAL_STATUS_NONE -> "normal"
        PowerManager.THERMAL_STATUS_LIGHT -> "light"
        PowerManager.THERMAL_STATUS_MODERATE -> "moderate (cleanup paused)"
        PowerManager.THERMAL_STATUS_SEVERE -> "severe (cleanup paused)"
        else -> "critical (cleanup paused)"
    }
}
