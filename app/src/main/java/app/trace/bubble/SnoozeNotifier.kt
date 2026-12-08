package app.trace.bubble

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import app.trace.R
import app.trace.Settings
import app.trace.data.DictEntry
import app.trace.data.TraceData
import java.text.DateFormat
import java.util.Date

/** Quiet notifications for the bubble: "hidden until …" and "add this word?". */
object SnoozeNotifier {
    private const val CHANNEL = "bubble"
    private const val SNOOZE_ID = 2
    const val LEARN_ID = 3
    const val ACTION_SHOW_NOW = "app.trace.action.SHOW_BUBBLE"
    const val ACTION_LEARN = "app.trace.action.LEARN_WORD"

    fun channel(c: Context) {
        val nm = c.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Bubble", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
        }
    }

    private fun pending(c: Context, action: String, code: Int, extras: Intent.() -> Unit = {}) = PendingIntent.getBroadcast(
        c, code, Intent(action).setPackage(c.packageName).setClass(c, BubbleActionReceiver::class.java).apply(extras),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    fun show(c: Context, until: Long) {
        channel(c)
        val time = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(until))
        val n = NotificationCompat.Builder(c, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_trace)
            .setContentTitle("Bubble hidden until $time")
            .setContentText("Tap Show now, or shake your phone to bring it back.")
            .setSilent(true).setOngoing(false).setTimeoutAfter(until - System.currentTimeMillis())
            .addAction(0, "Show now", pending(c, ACTION_SHOW_NOW, 10))
            .setContentIntent(pending(c, ACTION_SHOW_NOW, 11))
            .build()
        runCatching { c.getSystemService(NotificationManager::class.java).notify(SNOOZE_ID, n) }
    }

    fun cancel(c: Context) = runCatching { c.getSystemService(NotificationManager::class.java).cancel(SNOOZE_ID) }

    fun offerWord(c: Context, heard: String, corrected: String) {
        channel(c)
        val n = NotificationCompat.Builder(c, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_trace)
            .setContentTitle("Add “$corrected” to your dictionary?")
            .setContentText("Trace heard “$heard”. Next time it will write “$corrected”.")
            .setSilent(true).setAutoCancel(true).setTimeoutAfter(5 * 60_000L)
            .addAction(0, "Add", pending(c, ACTION_LEARN, 20) { putExtra("heard", heard); putExtra("corrected", corrected) })
            .build()
        runCatching { c.getSystemService(NotificationManager::class.java).notify(LEARN_ID, n) }
    }
}

/** Handles the notification buttons (not exported: only Trace's own PendingIntents reach it). */
class BubbleActionReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        when (i.action) {
            SnoozeNotifier.ACTION_SHOW_NOW -> {
                Settings.setSnoozedUntil(c, 0)
                SnoozeNotifier.cancel(c)
                TraceAccessibilityService.instance?.bubble?.unsnooze()
            }
            SnoozeNotifier.ACTION_LEARN -> {
                val heard = i.getStringExtra("heard")?.take(64).orEmpty()
                val corrected = i.getStringExtra("corrected")?.take(64).orEmpty()
                if (heard.isNotBlank() && corrected.isNotBlank()) {
                    TraceData.get(c).launch { insert(DictEntry(word = corrected, soundsLike = heard)) }
                }
                runCatching { c.getSystemService(android.app.NotificationManager::class.java).cancel(SnoozeNotifier.LEARN_ID) }
            }
        }
    }
}
