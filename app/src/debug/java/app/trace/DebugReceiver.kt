package app.trace

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import app.trace.bubble.TraceAccessibilityService
import app.trace.selftest.SelfCheck

/**
 * DEBUG BUILDS ONLY (src/debug). Lets automated tests drive the bubble without
 * a microphone:  adb shell am broadcast -a app.trace.DEBUG_SPEAK -p app.trace.dictation
 */
class DebugReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        when (i.action) {
            "app.trace.DEBUG_SPEAK" -> {
                val svc = TraceAccessibilityService.instance
                Log.i("DebugReceiver", "speak: service=${svc != null} bubbleShown=${svc?.bubble?.isShown}")
                svc?.bubble?.debugSpeak(SelfCheck.loadClip(c))
            }
            "app.trace.DEBUG_DELIVER" -> {
                val text = i.getStringExtra("text").orEmpty()
                Log.i("DebugReceiver", "deliver ${text.length} chars into ${TraceAccessibilityService.foregroundPackage}")
                TraceAccessibilityService.instance?.bubble?.debugDeliver(text)
            }
            "app.trace.DEBUG_FIX" -> TraceAccessibilityService.instance?.bubble?.let { b ->
                if (i.hasExtra("pick")) b.debugPickSuggestion(i.getIntExtra("pick", 0))
                else b.debugOpenFix(i.getIntExtra("word", -1), i.getBooleanExtra("typing", false))
            }
            "app.trace.DEBUG_CHIP" -> app.trace.bubble.AutoLearn.listener?.invoke(
                i.getStringExtra("heard") ?: "Ray", i.getStringExtra("corrected") ?: "Rae", i.getBooleanExtra("auto", false))
            "app.trace.DEBUG_MICCHECK" -> Thread {
                Log.i("DebugReceiver", "miccheck (foreground=${TraceAccessibilityService.foregroundPackage}): ${SelfCheck.micCheckPublic(c)}")
            }.start()
        }
    }
}
