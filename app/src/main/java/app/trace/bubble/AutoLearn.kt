package app.trace.bubble

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import app.trace.data.Learning
import app.trace.data.TraceData
import app.trace.insert.Insertion
import app.trace.text.Cleanup

/**
 * "Learn from your corrections": after a dictation, if you change one or a few of the dictated words
 * (e.g. "Ray" → "Rae") within two minutes, Trace offers to remember it, as a chip next to the bubble.
 * The same fix made twice is learned automatically (with Undo). Only the two words are kept.
 *
 * 0.3 compared on every keystroke and offered once, so backspacing "Ray" could offer "Ray → Ra" and then
 * go quiet. Now it waits until you've stopped typing for 1.5 s.
 */
object AutoLearn {
    private const val WINDOW_MS = 120_000L
    private const val SETTLE_MS = 1_500L

    /** Shows the offer: (heard, corrected, learnedAutomatically). Set by the bubble; falls back to a notification. */
    var listener: ((String, String, Boolean) -> Unit)? = null

    private val main = Handler(Looper.getMainLooper())
    private var armedAt = 0L
    private var words: List<String> = emptyList()
    private var pkg: String? = null
    private val handled = HashSet<Pair<String, String>>()
    @Volatile private var latest: String? = null
    private var appContext: Context? = null

    private val wordRe = Regex("""[\p{L}][\p{L}'’-]*""")

    fun arm(ins: Insertion) {
        words = wordRe.findAll(ins.inserted).map { it.value }.toList()
        pkg = ins.pkg
        armedAt = SystemClock.elapsedRealtime()
        handled.clear()
        main.removeCallbacks(evaluate)
    }

    /** Cheap check before fetching anything: armed, within two minutes, and in the app dictated into. */
    fun watching(pkgName: String?): Boolean =
        words.size >= 2 && pkgName == pkg && SystemClock.elapsedRealtime() - armedAt <= WINDOW_MS

    fun onTextChanged(c: Context, node: AccessibilityNodeInfo?) {
        if (node == null || words.size < 2) return
        if (SystemClock.elapsedRealtime() - armedAt > WINDOW_MS) { words = emptyList(); return }
        if (node.packageName?.toString() != pkg || node.isPassword) return
        latest = node.text?.toString()
        appContext = c.applicationContext
        main.removeCallbacks(evaluate)
        main.postDelayed(evaluate, SETTLE_MS)
    }

    private val evaluate = Runnable {
        val c = appContext ?: return@Runnable
        val now = wordRe.findAll(latest.orEmpty()).map { it.value }.toList()
        for ((old, new) in findReplacements(words, now)) {
            if (!handled.add(old to new)) continue
            val n = Learning.countFix(c, old, new)
            if (n >= 2) {
                TraceData.get(c).launch { Learning.remember(c, old, new, "auto") }
                show(c, old, new, auto = true)
            } else show(c, old, new, auto = false)
        }
    }

    private fun show(c: Context, old: String, new: String, auto: Boolean) {
        val l = listener
        if (l != null) l(old, new, auto) else if (!auto) SnoozeNotifier.offerWord(c, old, new)
    }

    /** One-for-one word changes between [original] and [now] (at most 3; none if the text was rewritten). */
    fun findReplacements(original: List<String>, now: List<String>): List<Pair<String, String>> {
        val a = original; val b = now
        if (a.isEmpty() || b.isEmpty()) return emptyList()
        val dp = Array(a.size + 1) { IntArray(b.size + 1) }
        for (i in a.size - 1 downTo 0) for (j in b.size - 1 downTo 0)
            dp[i][j] = if (a[i].equals(b[j], true)) dp[i + 1][j + 1] + 1 else maxOf(dp[i + 1][j], dp[i][j + 1])
        // Most of the dictation must still be there, or this isn't a correction.
        if (dp[0][0] < a.size - 3 || dp[0][0] * 2 < a.size) return emptyList()
        val out = ArrayList<Pair<String, String>>()
        var i = 0; var j = 0
        var gapA = ArrayList<String>(); var gapB = ArrayList<String>()
        fun flush(atStartOfB: Boolean) {
            // Edits at the very start of the field belong to text before the dictation, not to it.
            if (gapA.size == 1 && gapB.size == 1 && !atStartOfB) {
                val old = gapA[0]; val new = gapB[0]
                if (!old.equals(new, true) && new.length >= 2 && !Cleanup.isCommonWord(new.lowercase())) out += old to new
            }
            gapA = ArrayList(); gapB = ArrayList()
        }
        var matchedOnce = false
        while (i < a.size && j < b.size) {
            if (a[i].equals(b[j], true)) {
                if (gapA.isNotEmpty() || (gapB.isNotEmpty() && matchedOnce)) flush(false) else { gapA = ArrayList(); gapB = ArrayList() }
                matchedOnce = true; i++; j++
            } else if (dp[i + 1][j] > dp[i][j + 1]) { gapA += a[i]; i++ }
            else if (dp[i][j + 1] > dp[i + 1][j]) { gapB += b[j]; j++ }
            else { gapA += a[i]; gapB += b[j]; i++; j++ }
        }
        while (i < a.size) gapA += a[i++]
        // Words after the dictation (still typing on) don't count as replacements unless a dictated word is missing.
        if (gapA.isNotEmpty()) { while (j < b.size && gapB.size < gapA.size) gapB += b[j++]; flush(false) }
        return out.take(3)
    }

    /** 0.3 API, kept for its tests: exactly one word changed. */
    fun findSingleReplacement(original: List<String>, now: List<String>): Pair<String, String>? {
        val n = original.size
        if (now.size < n) return null
        for (start in 0..now.size - n) {
            var diff = -1; var count = 0
            for (k in 0 until n) if (!now[start + k].equals(original[k], ignoreCase = false)) { diff = k; count++; if (count > 1) break }
            if (count != 1) continue
            val old = original[diff]; val new = now[start + diff]
            if (old.equals(new, ignoreCase = true)) return null
            if (new.length < 2 || Cleanup.isCommonWord(new)) return null
            return old to new
        }
        return null
    }
}
