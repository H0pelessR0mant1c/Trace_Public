package app.trace.llm

/**
 * The safety net for the cleanup model. Small language models sometimes answer
 * a dictated question, summarize, or reword (seen in vetting). Trace only
 * accepts a result that is recognisably the same text with small edits;
 * anything else is discarded and the user's own words stay.
 */
object CleanupGuard {
    data class Verdict(val accepted: Boolean, val text: String, val reason: String)

    private val wordRe = Regex("""[\p{L}\p{N}']+""")

    fun words(s: String) = wordRe.findAll(s.lowercase()).map { it.value }.toList()

    fun editDistance(a: List<String>, b: List<String>): Int {
        var prev = IntArray(b.size + 1) { it }
        for (i in 1..a.size) {
            val cur = IntArray(b.size + 1); cur[0] = i
            for (j in 1..b.size) cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            prev = cur
        }
        return prev[b.size]
    }

    /** Strips wrappers small models sometimes add (tags, quotes, "Corrected:" prefixes). */
    fun unwrap(raw: String): String {
        var t = raw.trim()
        t = t.replace(Regex("""</?transcript>""", RegexOption.IGNORE_CASE), "").trim()
        t = t.replace(Regex("""</?context>[^<]*(</context>)?|\s*/no_think\b|<think>\s*</think>""", RegexOption.IGNORE_CASE), "").trim()
        t = t.replace(Regex("""^(corrected( transcript)?|output|here is the corrected (text|transcript))\s*:\s*""", RegexOption.IGNORE_CASE), "")
        if (t.length >= 2 && ((t.first() == '"' && t.last() == '"') || (t.first() == '“' && t.last() == '”'))) t = t.substring(1, t.length - 1)
        return t.trim()
    }

    fun check(input: String, rawOutput: String): Verdict {
        val out = unwrap(rawOutput)
        if (out.isBlank()) return Verdict(false, input, "empty")
        val a = words(input); val b = words(out)
        if (a.isEmpty()) return Verdict(false, input, "no words")
        val ratio = b.size.toFloat() / a.size
        if (ratio < 0.7f || ratio > 1.3f) return Verdict(false, input, "length changed")
        val changed = editDistance(a, b).toFloat() / a.size
        // Up to ~30% of words may change (fillers removed, mis-hearings fixed); more is a rewrite.
        if (changed > 0.3f) return Verdict(false, input, "too many words changed")
        if (out.count { it == '\n' } > input.count { it == '\n' } + 1) return Verdict(false, input, "added lines")
        droppedWords(a, b)?.let { return Verdict(false, input, it) }
        return Verdict(true, out, "ok")
    }

    private val fillers = setOf("um", "umm", "uh", "uhh", "erm", "er", "ah", "eh", "hmm", "mm", "mhm")

    /**
     * Words the model removed that weren't fillers or stutters. A run of 3+ such words, or the
     * last real word, means a sentence or the ending was dropped (a cut-off), never a cleanup.
     * Returns the reason, or null when only fillers/repeats went missing.
     */
    fun droppedWords(a: List<String>, b: List<String>): String? {
        // LCS alignment: which input words survive in the output.
        val n = a.size; val m = b.size
        val dp = Array(n + 1) { IntArray(m + 1) }
        for (i in n - 1 downTo 0) for (j in m - 1 downTo 0)
            dp[i][j] = if (a[i] == b[j]) dp[i + 1][j + 1] + 1 else maxOf(dp[i + 1][j], dp[i][j + 1])
        val kept = BooleanArray(n)
        var lastMatchB = -1
        var i = 0; var j = 0
        while (i < n && j < m) {
            when {
                a[i] == b[j] -> { kept[i] = true; lastMatchB = j; i++; j++ }
                dp[i + 1][j] >= dp[i][j + 1] -> i++
                else -> j++
            }
        }
        fun harmless(k: Int) = a[k] in fillers || (k > 0 && a[k] == a[k - 1]) || (k + 1 < n && a[k] == a[k + 1])
        var run = 0
        for (k in 0 until n) {
            run = if (!kept[k] && !harmless(k)) run + 1 else 0
            if (run >= 3) return "dropped words"
        }
        val lastReal = (n - 1 downTo 0).firstOrNull { a[it] !in fillers } ?: return null
        // The last real word may be corrected (a different word in its place), but the output
        // must not simply stop before it: something has to follow the last word that matched.
        if (!kept[lastReal] && lastMatchB == m - 1) return "ending dropped"
        return null
    }
}
