package app.trace.service

import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import app.trace.R
import app.trace.ui.MainActivity

/**
 * Foreground service (type = microphone) that keeps the speech model resident
 * and lets the microphone be used while another app is in front.
 *
 * Android 14+ rules (verified against developer.android.com, Nov 2026):
 *  - A microphone FGS must be *created* while the app is eligible for
 *    while-in-use mic access, otherwise startForeground() throws
 *    SecurityException. Eligible: a visible activity of ours, or a process
 *    bound by a system component (our AccessibilityService, milestone 2).
 *  - Starting any FGS from the background additionally needs an exemption
 *    (e.g. SYSTEM_ALERT_WINDOW + a visible overlay on Android 15+, or a
 *    battery-optimisation exemption).
 * Both failure modes are caught and surfaced instead of crashing.
 */
class DictationService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            DictationHost.cancel()
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
            running = false
            return START_NOT_STICKY
        }
        try {
            ServiceCompat.startForeground(
                this, NOTIF_ID, buildNotification(),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
            )
            running = true
        } catch (e: Exception) {
            val why = when {
                Build.VERSION.SDK_INT >= 31 && e is ForegroundServiceStartNotAllowedException ->
                    "Android blocked starting the dictation service from the background. Open Trace once, or check that battery optimisation is off for Trace."
                e is SecurityException ->
                    "Android refused microphone access for the background service. Open Trace once to re-arm it."
                else -> "Could not start dictation service: ${e.message}"
            }
            Log.e(TAG, why, e)
            lastStartError = why
            running = false
            stopSelf()
            return START_NOT_STICKY
        }
        lastStartError = null
        DictationHost.connect()
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        super.onDestroy()
    }

    private fun buildNotification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, getString(R.string.notif_channel), NotificationManager.IMPORTANCE_LOW).apply {
                    setShowBadge(false)
                }
            )
        }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, DictationService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_trace)
            .setContentTitle(getString(R.string.notif_ready))
            .setContentText("Speech model loaded. Nothing leaves this phone.")
            .setContentIntent(open)
            .addAction(0, "Turn off", stop)
            .setOngoing(true)
            .setSilent(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    companion object {
        private const val TAG = "DictationService"
        private const val CHANNEL = "dictation"
        private const val NOTIF_ID = 1
        const val ACTION_STOP = "app.trace.STOP"

        @Volatile var running = false
            private set
        @Volatile var lastStartError: String? = null
            private set

        /** Starts (or re-arms) the service. Returns false if Android refused. */
        fun start(context: Context): Boolean = try {
            context.startForegroundService(Intent(context, DictationService::class.java))
            true
        } catch (e: Exception) {
            Log.e(TAG, "startForegroundService failed", e)
            lastStartError = e.message
            false
        }
    }
}
