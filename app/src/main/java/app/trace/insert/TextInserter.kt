package app.trace.insert

import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import android.view.accessibility.AccessibilityNodeInfo
import app.trace.Settings
import app.trace.security.SecureStore

enum class InsertMethod(val label: String) {
    SET_TEXT("set text at cursor"),
    PASTE("clipboard paste"),
    IME("Trace keyboard"),
    FAILED("failed"),
}

/** Where a dictation landed, so a cleaned-up version can replace it if nothing changed since. */
data class Insertion(
    val method: InsertMethod,
    val pkg: String?,
    val node: AccessibilityNodeInfo?,
    /** Start of the inserted text in the field, and the exact text inserted (with any leading space). */
    val start: Int,
    val inserted: String,
    /** The whole field right after insertion. */
    val fieldAfter: String,
)

/**
 * Inserts dictated text into the focused field:
 *  1. ACTION_SET_TEXT (text spliced in at the cursor, selection moved after it), verified;
 *  2. clipboard + ACTION_PASTE (clip marked sensitive; previous clipboard restored or cleared);
 *  3. the Trace voice keyboard (commitText), if it is the active input method.
 * Rich-text editors that keep their own document model (Honor/Huawei/Samsung Notes) and apps
 * the user switched to "paste mode" use paste first and never set text: set text would only
 * change what's displayed, not what the app saves or shares.
 */
class TextInserter(private val service: AccessibilityService) {

    private val main = Handler(Looper.getMainLooper())

    fun insert(target: AccessibilityNodeInfo?, rawText: String): Insertion {
        var text = rawText.trim()
        val failed = Insertion(InsertMethod.FAILED, null, null, 0, "", "")
        if (text.isEmpty()) return failed
        val node = target?.takeIf { it.refresh() } ?: findFocusedEditable() ?: run {
            return if (TraceImeBridge.commit(text)) Insertion(record(null, InsertMethod.IME), null, null, 0, text, "") else failed
        }
        if (node.isPassword) return failed
        // Single-line fields (names, search boxes, URLs) silently drop line breaks.
        if (!node.isMultiLine) text = text.replace(Regex("""\s*\n+\s*"""), " ")
        val pkg = node.packageName?.toString()

        val before = currentText(node)
        val s = selStart(node)
        val ins = spaced(before, s, text)
        val pasteOnly = usesPaste(service, pkg)
        val order = when {
            pasteOnly -> listOf(InsertMethod.PASTE)
            InsertionLog.preferred(service, pkg) == InsertMethod.PASTE -> listOf(InsertMethod.PASTE, InsertMethod.SET_TEXT)
            else -> listOf(InsertMethod.SET_TEXT, InsertMethod.PASTE)
        }
        for (m in order) {
            val ok = when (m) {
                InsertMethod.SET_TEXT -> trySetText(node, before, s, selEnd(node), ins)
                InsertMethod.PASTE -> tryPaste(node, before, ins)
                else -> false
            }
            if (ok) {
                node.refresh()
                return Insertion(record(pkg, m), pkg, node, s, ins, currentText(node))
            }
        }
        if (TraceImeBridge.commit(ins)) return Insertion(record(pkg, InsertMethod.IME), pkg, null, s, ins, "")
        record(pkg, InsertMethod.FAILED)
        return failed
    }

    /**
     * Replaces a previous [Insertion] with [newText] — only if the field still contains
     * exactly what it did right after inserting (the user hasn't typed or moved on).
     */
    fun replace(prev: Insertion, newText: String): Boolean {
        val node = prev.node ?: return false
        if (!node.refresh() || prev.fieldAfter.isEmpty()) return false
        val now = currentText(node)
        if (now != prev.fieldAfter) return false
        val end = prev.start + prev.inserted.length
        if (end > now.length || now.substring(prev.start, end) != prev.inserted) return false
        val lead = prev.inserted.takeWhile { it == ' ' }
        val replacement = lead + newText.trim()
        return when (prev.method) {
            InsertMethod.SET_TEXT -> trySetText(node, now, prev.start, end, replacement)
            InsertMethod.PASTE -> {
                node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, Bundle().apply {
                    putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, prev.start)
                    putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, end)
                }) && tryPaste(node, now, replacement)
            }
            else -> false
        }
    }

    fun findFocusedEditable(): AccessibilityNodeInfo? {
        val f = service.rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            ?: service.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        return f?.takeIf { it.isEditable }
    }

    private fun currentText(n: AccessibilityNodeInfo): String =
        if (n.isShowingHintText) "" else n.text?.toString().orEmpty()

    private fun selStart(n: AccessibilityNodeInfo): Int {
        val len = currentText(n).length
        val s = n.textSelectionStart
        return if (s < 0 || s > len) len else s
    }

    private fun selEnd(n: AccessibilityNodeInfo): Int {
        val len = currentText(n).length
        val e = n.textSelectionEnd
        return if (e < 0 || e > len) selStart(n) else maxOf(e, selStart(n))
    }

    private fun trySetText(n: AccessibilityNodeInfo, before: String, s: Int, e: Int, ins: String): Boolean {
        if (!n.actionList.any { it.id == AccessibilityNodeInfo.ACTION_SET_TEXT }) return false
        val updated = before.substring(0, s) + ins + before.substring(e)
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, updated) }
        if (!n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) return false
        val caret = s + ins.length
        n.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, Bundle().apply {
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, caret)
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, caret)
        })
        // Verify: some apps (e.g. web views) report success but ignore the text.
        n.refresh()
        return squash(currentText(n)).contains(squash(ins))
    }

    /** Fields may normalise whitespace; compare without it. */
    private fun squash(s: String) = s.replace(Regex("""\s+"""), "")

    private fun tryPaste(n: AccessibilityNodeInfo, before: String, ins: String): Boolean {
        if (!n.actionList.any { it.id == AccessibilityNodeInfo.ACTION_PASTE }) return false
        val cm = service.getSystemService(ClipboardManager::class.java) ?: return false
        // Android only lets the foreground app / IME read the clipboard; if we
        // can't read it we clear our text afterwards instead of restoring.
        val previous = runCatching { cm.primaryClip }.getOrNull()
        val clip = ClipData.newPlainText("Trace dictation", ins).apply {
            description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
        }
        cm.setPrimaryClip(clip)
        val ok = n.performAction(AccessibilityNodeInfo.ACTION_PASTE)
        main.postDelayed({
            runCatching { if (previous != null) cm.setPrimaryClip(previous) else cm.clearPrimaryClip() }
        }, 400)
        if (!ok) return false
        n.refresh()
        val after = currentText(n)
        return after != before || squash(after).contains(squash(ins))
    }

    companion object {
        /**
         * Rich-text editors that keep their own document model: text set through
         * accessibility only changes the view (seen in Honor Notes: the note's share
         * preview stayed empty). Paste goes through the editor's real input path.
         */
        val BUILTIN_PASTE_APPS = setOf(
            "com.hihonor.notepad", "com.huawei.notepad", "com.example.android.notepad",
            "com.samsung.android.app.notes", "com.miui.notes", "com.coloros.note", "com.oneplus.note",
        )

        fun usesPaste(c: Context, pkg: String?): Boolean =
            pkg != null && (pkg in BUILTIN_PASTE_APPS || pkg in Settings.pasteModeApps(c))

        /** Adds a leading space when the cursor follows a word. */
        fun spaced(before: String, cursor: Int, text: String): String {
            if (cursor <= 0 || cursor > before.length) return text
            val prev = before[cursor - 1]
            val first = text.firstOrNull() ?: return text
            val noSpaceBefore = first in ".,!?;:)'\"" || prev.isWhitespace() || prev in "([\"'/@#"
            return if (noSpaceBefore) text else " $text"
        }
    }

    private fun record(pkg: String?, m: InsertMethod): InsertMethod {
        InsertionLog.record(service, pkg ?: "?", m)
        android.util.Log.d("TextInserter", "inserted via $m into ${pkg ?: "?"}") // stripped in release
        return m
    }
}

/** Which insertion method worked, per app. Package names and counts only, AES-256-GCM encrypted. */
object InsertionLog {
    private const val PREFIX = "ins|"

    fun record(c: Context, pkg: String, m: InsertMethod) {
        val key = "$PREFIX$pkg|${m.name}"
        SecureStore.putLong(c, key, SecureStore.getLong(c, key) + 1)
        if (m != InsertMethod.FAILED) SecureStore.putString(c, "${PREFIX}last|$pkg", m.name)
    }

    fun preferred(c: Context, pkg: String?): InsertMethod? =
        pkg?.let { SecureStore.getString(c, "${PREFIX}last|$it") }?.let { runCatching { InsertMethod.valueOf(it) }.getOrNull() }

    /** Package names seen so far (for the per-app paste-mode switches). */
    fun apps(c: Context): List<String> = SecureStore.keys(c)
        .filter { it.startsWith(PREFIX) && !it.startsWith("${PREFIX}last|") }
        .map { it.removePrefix(PREFIX).substringBefore('|') }.filter { it != "?" }.distinct().sorted()

    /** e.g. "com.anthropic.claude: set text at cursor ×12" */
    fun summary(c: Context): List<String> = SecureStore.keys(c)
        .filter { it.startsWith(PREFIX) && !it.startsWith("${PREFIX}last|") }
        .map { k -> val (pkg, m) = k.removePrefix(PREFIX).split("|"); "$pkg: ${InsertMethod.valueOf(m).label} ×${SecureStore.getLong(c, k)}" }
        .sorted()

    fun clear(c: Context) = SecureStore.removePrefix(c, PREFIX)
}
