package app.trace.data

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import app.trace.Settings
import app.trace.insert.Insertion
import org.json.JSONObject

/**
 * Opt-in "Collect training examples" (off by default). After each dictation it watches the field you dictated into for
 * two minutes, like Learn-from-corrections does, and keeps one example: what the speech model heard, what Trace typed,
 * and the dictated part of the field once you stopped editing. Nothing else from the field, no app name.
 * A rewrite (most of the words changed) isn't a correction and is dropped.
 */
object TrainingExamples {
    private const val WINDOW_MS = 120_000L
    private val main = Handler(Looper.getMainLooper())

    private class Pending(val input: String, var ins: Insertion, val armedAt: Long) { var latest: String? = null }
    private var pending: Pending? = null
    private var appContext: Context? = null

    /** A dictation was typed. Saves the previous one first. */
    fun begin(c: Context, heard: String, ins: Insertion) {
        if (!Settings.collectExamples(c)) { pending = null; return }
        finish()
        appContext = c.applicationContext
        pending = Pending(heard, ins, SystemClock.elapsedRealtime())
        main.removeCallbacks(timeout); main.postDelayed(timeout, WINDOW_MS)
    }

    /** Cheap check for the accessibility service: an example is waiting for edits in this app. */
    fun watching(pkgName: String?): Boolean = pending?.let { it.ins.pkg == pkgName && SystemClock.elapsedRealtime() - it.armedAt <= WINDOW_MS } == true

    /** The cleanup model's version replaced Trace's first text. */
    fun replaced(ins: Insertion) { pending?.ins = ins }

    fun onTextChanged(node: AccessibilityNodeInfo?) {
        val p = pending ?: return
        if (node == null || node.isPassword || node.packageName?.toString() != p.ins.pkg) return
        if (SystemClock.elapsedRealtime() - p.armedAt > WINDOW_MS) { finish(); return }
        p.latest = node.text?.toString()
    }

    private val timeout = Runnable { finish() }

    /** Saves the pending example (if collecting is on and it isn't a rewrite). */
    fun finish() {
        val p = pending ?: return; pending = null
        val c = appContext ?: return
        if (!Settings.collectExamples(c)) return
        val traceText = p.ins.inserted.trim()
        val target = p.latest?.let { dictatedPart(p.ins, it) } ?: traceText
        if (!isCorrection(traceText, target)) return
        val ex = TrainingExample(input = p.input.trim(), trace = traceText, target = target.trim(), edited = target.trim() != traceText)
        TraceData.get(c).launch { insert(ex); trimExamples() }
    }

    /**
     * The dictated part of [now]: the field minus the text that was before and after the dictation when Trace typed it.
     * Null when that text was changed too (then we can't tell where the dictation is).
     */
    fun dictatedPart(ins: Insertion, now: String): String? {
        val before = ins.fieldAfter.substring(0, ins.start.coerceIn(0, ins.fieldAfter.length))
        val afterStart = (ins.start + ins.inserted.length).coerceIn(0, ins.fieldAfter.length)
        val after = ins.fieldAfter.substring(afterStart)
        if (!now.startsWith(before) || !now.endsWith(after) || now.length < before.length + after.length) return null
        return now.substring(before.length, now.length - after.length)
    }

    private val word = Regex("""[\p{L}\p{N}][\p{L}\p{N}'’-]*""")

    /** At least half of Trace's words are still there, in order, and something is left. */
    fun isCorrection(trace: String, target: String): Boolean {
        val a = word.findAll(trace.lowercase()).map { it.value }.toList()
        val b = word.findAll(target.lowercase()).map { it.value }.toList()
        if (a.isEmpty() || b.isEmpty()) return false
        val dp = Array(a.size + 1) { IntArray(b.size + 1) }
        for (i in a.size - 1 downTo 0) for (j in b.size - 1 downTo 0)
            dp[i][j] = if (a[i] == b[j]) dp[i + 1][j + 1] + 1 else maxOf(dp[i + 1][j], dp[i][j + 1])
        return dp[0][0] * 2 >= a.size && dp[0][0] * 2 >= b.size
    }

    /** One JSON object per line, the format tools/training reads. */
    fun toJsonl(list: List<TrainingExample>): String = buildString {
        for (e in list) append(JSONObject().put("input", e.input).put("trace", e.trace).put("target", e.target)
            .put("edited", e.edited).toString()).append('\n')
    }
}
