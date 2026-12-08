package app.trace.ui

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings as AndroidSettings
import android.view.accessibility.AccessibilityManager
import android.view.inputmethod.InputMethodManager
import app.trace.Settings
import app.trace.bubble.TraceAccessibilityService

/** One onboarding step. [auto] steps are detected; others are confirmed by the user. */
data class SetupStep(
    val key: String,
    val title: String,
    val why: String,
    val how: List<String>,
    val action: String,
    val required: Boolean,
    val auto: Boolean,
)

object Setup {
    val isHonor: Boolean get() = Build.MANUFACTURER.equals("HONOR", true) || Build.BRAND.equals("HONOR", true)

    val steps = listOf(
        SetupStep("mic", "Microphone", "So Trace can hear you. Audio never leaves the phone.",
            listOf("Tap Allow, then choose “While using the app”."), "Allow", true, true),
        SetupStep("notifications", "Notifications", "Shows a quiet “Dictation ready” notice that keeps the speech model loaded.",
            listOf("Tap Allow."), "Allow", false, true),
        SetupStep("restricted", "Allow restricted settings", "Android blocks accessibility for apps installed from a file until you allow it once.",
            listOf("Tap “Open app info”.", "Tap ⋮ (top-right) → “Allow restricted settings”. Confirm with your PIN.",
                "If you don't see ⋮ or the option, it's already allowed — mark this done."), "Open app info", false, false),
        SetupStep("accessibility", "Turn on the Trace bubble", "Lets Trace see when a text field is selected and type your words into it. Never reads password fields.",
            listOf("Tap “Open accessibility”.",
                if (isHonor) "Honor: Accessibility → “Installed services” (or “Downloaded apps”) → Trace." else "Find Trace under “Downloaded apps” / “Installed services”.",
                "Switch it ON and confirm."), "Open accessibility", true, true),
        SetupStep("battery", "Don't put Trace to sleep", "Stops Android from closing Trace in the background.",
            listOf("Tap “Allow” and confirm."), "Allow", true, true),
        SetupStep("autostart", "Honor: App launch", "MagicOS closes apps it manages automatically, which makes the bubble disappear.",
            listOf("Tap “Open app launch” (or Settings → Battery → App launch).", "Find Trace and switch “Manage automatically” OFF.",
                "In the pop-up keep Auto-launch, Secondary launch and Run in background ON → OK."), "Open app launch", false, false),
        SetupStep("recents", "Lock Trace in Recents", "MagicOS won't clear locked apps when you tap “clear all”.",
            listOf("Open Recents (swipe up and hold).", "Swipe DOWN on the Trace card (a lock icon appears)."), "Done", false, false),
        SetupStep("keyboard", "Backup: Trace voice keyboard (optional)", "For the rare app that won't accept text from the bubble.",
            listOf("Tap “Open keyboards”, switch “Trace voice keyboard” ON.", "Switch to it with the keyboard icon when needed."), "Open keyboards", false, true),
    )

    fun isDone(c: Context, step: SetupStep): Boolean = when (step.key) {
        "mic" -> c.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        "notifications" -> Build.VERSION.SDK_INT < 33 || c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        "accessibility" -> accessibilityEnabled(c)
        "restricted" -> accessibilityEnabled(c) || Settings.manualStepDone(c, step.key)
        "battery" -> c.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(c.packageName)
        "keyboard" -> c.getSystemService(InputMethodManager::class.java).enabledInputMethodList.any { it.packageName == c.packageName } ||
            Settings.manualStepDone(c, step.key)
        else -> Settings.manualStepDone(c, step.key)
    }

    fun accessibilityEnabled(c: Context): Boolean {
        val am = c.getSystemService(AccessibilityManager::class.java)
        val enabled = AndroidSettings.Secure.getString(c.contentResolver, AndroidSettings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        return TraceAccessibilityService.instance != null ||
            enabled.split(':').any { it.startsWith(c.packageName + "/") } && am.isEnabled
    }

    fun requiredDone(c: Context) = steps.filter { it.required }.all { isDone(c, it) }

    fun intentFor(c: Context, step: SetupStep): Intent? = when (step.key) {
        "restricted" -> appDetails(c)
        "accessibility" -> Intent(AndroidSettings.ACTION_ACCESSIBILITY_SETTINGS)
        "battery" -> Intent(AndroidSettings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${c.packageName}"))
        "autostart" -> honorAppLaunch(c) ?: appDetails(c)
        "keyboard" -> Intent(AndroidSettings.ACTION_INPUT_METHOD_SETTINGS)
        else -> null
    }?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    private fun appDetails(c: Context) = Intent(AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${c.packageName}"))

    /** MagicOS "App launch" screen; component names differ between versions. */
    private fun honorAppLaunch(c: Context): Intent? = listOf(
        ComponentName("com.hihonor.systemmanager", "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
        ComponentName("com.hihonor.systemmanager", "com.hihonor.systemmanager.appcontrol.activity.StartupAppControlActivity"),
        ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
    ).map { Intent().setComponent(it) }.firstOrNull { it.resolveActivity(c.packageManager) != null }
}
