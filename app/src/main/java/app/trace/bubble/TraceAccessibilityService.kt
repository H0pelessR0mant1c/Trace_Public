package app.trace.bubble

import app.trace.data.NameFixer
import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import app.trace.service.DictationHost
import app.trace.service.DictationService

/**
 * Watches for a focused, editable, non-password text field and shows the
 * bubble over it; inserts dictated text into it. Keeping this service bound is
 * also what keeps Trace alive on MagicOS and gives it microphone access while
 * another app is in front.
 */
class TraceAccessibilityService : AccessibilityService() {

    var bubble: BubbleController? = null
        private set

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        DictationHost.connect()
        // Keep the model warm with the foreground service. Allowed here when the
        // battery optimisation exemption is granted; harmless if refused.
        // Started once the main thread is idle (see MainActivity.onResume for why).
        android.os.Handler(mainLooper).postDelayed({
            if (!DictationService.running) runCatching { DictationService.start(this) }
        }, 2_000)
        bubble = BubbleController(this).also { it.refresh() }
    }

    /** Last editable field seen in a focus/tap/selection event (signal 2). */
    private var lastEditable: AccessibilityNodeInfo? = null
    /** Whether the last focused field was a password field (from the event itself). */
    @Volatile var lastFocusWasPassword = false
        private set

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        val pkg = event.packageName?.toString()
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
            event.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            appInFront(pkg)?.let { foregroundPackage = it }
        }
        if (event.eventType == AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED && !event.isPassword) {
            // Fetching the field is a cross-process call: only while auto-learn is watching that app.
            if (app.trace.bubble.AutoLearn.watching(pkg) || app.trace.data.TrainingExamples.watching(pkg)) bubble?.onTextChanged(runCatching { event.source }.getOrNull())
            // Typing doesn't change focus or the keyboard: no need to re-check whether the bubble should show.
            return
        }
        when (event.eventType) {
            AccessibilityEvent.TYPE_VIEW_FOCUSED, AccessibilityEvent.TYPE_VIEW_CLICKED,
            AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED -> {
                val src = runCatching { event.source }.getOrNull()
                if (src != null && src.isEditable) {
                    lastEditable = src
                    lastFocusWasPassword = event.isPassword || src.isPassword
                } else if (event.eventType == AccessibilityEvent.TYPE_VIEW_FOCUSED && src != null) {
                    // Focus moved to something that is not a text field.
                    lastEditable = null; lastFocusWasPassword = false
                }
            }
        }
        // Caret moves while typing don't change anything either, unless the field itself changed.
        if (event.eventType == AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED && bubble?.isShown == true) return
        bubble?.onWindowEvent()
    }

    /**
     * The app you're actually in: the focused (or active) *application* window. 0.4 took the package of any
     * window-state event, so MagicOS overlays (screen recorder controls) and Trace's own panel briefly counted
     * as "the app", making "Match the app" flicker and confusing auto-learn (recordings, Nov 30).
     */
    private fun appInFront(eventPkg: String?): String? {
        val fromWindows = runCatching {
            val apps = windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            (apps.firstOrNull { it.isFocused } ?: apps.firstOrNull { it.isActive })?.root?.packageName?.toString()
        }.getOrNull()
        val p = fromWindows ?: eventPkg ?: return null
        return p.takeIf { it != packageName && !isSystemUi(it) && !isKeyboard(it) }
    }

    private fun isKeyboard(pkg: String) = pkg == currentImePackage()
    private fun currentImePackage(): String? = runCatching {
        android.provider.Settings.Secure.getString(contentResolver, android.provider.Settings.Secure.DEFAULT_INPUT_METHOD)
            ?.substringBefore('/')
    }.getOrNull()

    private fun isSystemUi(pkg: String) = pkg == "com.android.systemui"

    /**
     * The field being typed into, or null. Never returns password fields.
     * Signal 1: Android's input focus. Signal 2: the last editable field that
     * produced a focus/tap/selection event (some apps and OEM builds don't
     * report input focus the standard way).
     */
    fun focusedEditable(): AccessibilityNodeInfo? {
        val focus = runCatching { findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }.getOrNull()?.takeIf { it.isEditable }
        val node = focus ?: lastEditable?.takeIf { runCatching { it.refresh() && it.isFocused }.getOrDefault(false) } ?: return null
        if (node.isPassword) return null
        return node
    }

    /** Signal 3: the on-screen keyboard is showing. */
    /**
     * Names visible in the app you're dictating into (chat title, contact names, message authors), for
     * "auto context". Short labels only, never the text field itself or password fields; at most 400 nodes.
     * Returned to the caller for one dictation, never stored or logged.
     */
    fun screenNames(): Set<String> {
        if (!app.trace.Settings.screenContext(this)) return emptySet()
        return runCatching {
            val labels = ArrayList<String>()
            windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }.forEach { w ->
                w.title?.toString()?.let { labels += it }
            }
            val root = rootInActiveWindow ?: return@runCatching NameFixer.namesIn(labels.asSequence())
            if (root.packageName?.toString() == packageName) return@runCatching emptySet<String>()
            val queue = ArrayDeque<AccessibilityNodeInfo>(); queue += root
            var seen = 0
            while (queue.isNotEmpty() && seen < 400) {
                val n = queue.removeFirst(); seen++
                if (!n.isEditable && !n.isPassword) {
                    n.text?.toString()?.let { if (it.length <= 40) labels += it }
                    n.contentDescription?.toString()?.let { if (it.length <= 40) labels += it }
                }
                for (i in 0 until n.childCount) n.getChild(i)?.let { queue += it }
            }
            NameFixer.namesIn(labels.asSequence())
        }.getOrDefault(emptySet())
    }

    fun keyboardVisible(): Boolean = runCatching {
        windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
    }.getOrDefault(false)

    /**
     * Top of the on-screen keyboard in screen pixels, or null if hidden. Some
     * keyboards report a window as tall as the screen; such values are ignored
     * so the bubble is never pushed up under the status bar.
     */
    fun keyboardTop(): Int? = runCatching {
        windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }?.let { w ->
            val r = android.graphics.Rect(); w.getBoundsInScreen(r); r.top
        }
    }.getOrNull()?.takeIf { it > resources.displayMetrics.heightPixels * 0.3f }

    /** True when the screen in front belongs to Trace itself. */
    fun traceInFront(): Boolean = foregroundPackage == packageName

    override fun onInterrupt() {}

    /** Disabled in Settings (or rebinding): retire the bubble now, its window token is about to die. */
    override fun onUnbind(intent: android.content.Intent?): Boolean {
        bubble?.destroy(); bubble = null
        if (instance === this) instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        bubble?.destroy(); bubble = null
        if (instance === this) instance = null
        super.onDestroy()
    }

    companion object {
        @Volatile var instance: TraceAccessibilityService? = null
        @Volatile var foregroundPackage: String? = null
        fun refreshBubble() { instance?.bubble?.refresh() }
    }
}
