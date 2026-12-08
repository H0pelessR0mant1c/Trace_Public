package app.trace.bench

import android.content.Context
import app.trace.security.SecureStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/** Phrases for the accuracy run. Editable in the Benchmark tab. */
val DEFAULT_PHRASES = listOf(
    "Can you summarize the last three emails from Sarah about the quarterly budget?",
    "Remind me to pick up groceries after work tomorrow.",
    "I'll be there in about fifteen minutes, traffic is terrible.",
    "Write a Python function that parses a CSV file and returns a dictionary.",
    "The meeting has been moved to Thursday at two thirty.",
    "Please refactor this component to use React hooks instead of classes.",
    "Honestly I think we should push the launch back a week.",
    "Add milk, eggs, spinach and sourdough bread to the shopping list.",
    "What's the difference between a mutex and a semaphore?",
    "Happy birthday! Hope you have an amazing day with the family.",
)

data class BenchEntry(
    /** "Speech model + cleanup model" (or "+ rules only"). */
    val combo: String,
    val index: Int,
    val reference: String,
    val raw: String,
    val final: String,
    val rawScore: Wer.Score,
    val finalScore: Wer.Score,
    val releaseToTextMs: Long,
    val cleanupMs: Long,
    val audioMs: Long,
    val ramMb: Int,
)

/**
 * Benchmark state. Transcripts stay in memory (Copy report to take them out);
 * phrases, Wispr reference lines and per-combination summaries are kept in the
 * AES-256-GCM store so the model manager can show them.
 */
object BenchSession {
    private val _entries = MutableStateFlow<List<BenchEntry>>(emptyList())
    val entries: StateFlow<List<BenchEntry>> = _entries
    val phrases = MutableStateFlow(DEFAULT_PHRASES)
    /** What Wispr Flow produced for each phrase (pasted by the user), aligned by line. */
    val wispr = MutableStateFlow<List<String>>(emptyList())
    private var loaded = false

    fun load(c: Context) {
        if (loaded) return
        loaded = true
        SecureStore.getString(c, "bench|phrases")?.let { s -> runCatching { JSONArray(s) }.getOrNull()?.let { a -> phrases.value = List(a.length()) { a.getString(it) } } }
        SecureStore.getString(c, "bench|wispr")?.let { s -> runCatching { JSONArray(s) }.getOrNull()?.let { a -> wispr.value = List(a.length()) { a.getString(it) } } }
    }

    fun setPhrases(c: Context, p: List<String>) { phrases.value = p; SecureStore.putString(c, "bench|phrases", JSONArray(p).toString()); clear() }
    fun setWispr(c: Context, lines: List<String>) { wispr.value = lines; SecureStore.putString(c, "bench|wispr", JSONArray(lines).toString()) }

    fun record(c: Context, e: BenchEntry) {
        _entries.value = _entries.value.filterNot { it.combo == e.combo && it.index == e.index } + e
        summaries().firstOrNull { it.combo == e.combo }?.let { s ->
            SecureStore.putString(c, "bench|summary|${s.combo}", JSONObject()
                .put("n", s.n).put("wer", s.finalWer).put("p50", s.p50).put("ram", s.ramMb)
                .put("vsWispr", s.vsWispr ?: -1.0).toString())
        }
    }

    fun clear() { _entries.value = emptyList() }

    /** Wispr's score on the same reference phrases (lines the user pasted). */
    fun wisprScore(): Wer.Score? {
        val w = wispr.value
        if (w.isEmpty()) return null
        var errors = 0; var words = 0
        phrases.value.forEachIndexed { i, ref ->
            val hyp = w.getOrNull(i)?.trim().orEmpty()
            if (hyp.isEmpty()) return@forEachIndexed
            val s = Wer.score(ref, hyp); errors += s.errors; words += s.refWords
        }
        return if (words == 0) null else Wer.Score(errors, words)
    }

    data class Summary(val combo: String, val n: Int, val rawWer: Double, val finalWer: Double, val p50: Long, val p90: Long,
                       val cleanupP50: Long, val ramMb: Int, val vsWispr: Double?)

    /** Accuracy relative to Wispr: (1 − WER_combo) / (1 − WER_wispr), as a percentage. */
    fun relativeToWispr(finalWer: Double): Double? {
        val w = wisprScore() ?: return null
        val wAcc = 1.0 - w.wer
        if (wAcc <= 0.0) return null
        return (1.0 - finalWer) / wAcc * 100.0
    }

    fun summaries(): List<Summary> = _entries.value.groupBy { it.combo }.map { (combo, list) ->
        val lat = list.map { it.releaseToTextMs }.sorted()
        val cl = list.map { it.cleanupMs }.sorted()
        val words = list.sumOf { it.finalScore.refWords }.coerceAtLeast(1)
        val finalWer = list.sumOf { it.finalScore.errors }.toDouble() / words
        Summary(
            combo = combo, n = list.size,
            rawWer = list.sumOf { it.rawScore.errors }.toDouble() / list.sumOf { it.rawScore.refWords }.coerceAtLeast(1),
            finalWer = finalWer, p50 = lat[lat.size / 2], p90 = lat[((lat.size - 1) * 0.9).toInt()],
            cleanupP50 = cl[cl.size / 2], ramMb = list.maxOf { it.ramMb }, vsWispr = relativeToWispr(finalWer),
        )
    }

    /** Stored summaries (survive restarts) for the model manager. */
    fun storedSummaries(c: Context): Map<String, JSONObject> = SecureStore.keys(c).filter { it.startsWith("bench|summary|") }
        .associate { it.removePrefix("bench|summary|") to JSONObject(SecureStore.getString(c, it) ?: "{}") }

    fun report(device: String): String = buildString {
        appendLine("Trace benchmark — $device")
        wisprScore()?.let { appendLine("Wispr Flow (pasted): WER=${"%.1f".format(it.wer * 100)}% on ${it.refWords} words") }
        for (s in summaries()) {
            appendLine("${s.combo}: n=${s.n} WER raw=${"%.1f".format(s.rawWer * 100)}% final=${"%.1f".format(s.finalWer * 100)}% " +
                "release→text p50=${s.p50}ms p90=${s.p90}ms cleanup p50=${s.cleanupP50}ms RAM=${s.ramMb}MB" +
                (s.vsWispr?.let { " · ${"%.0f".format(it)}% of Wispr's accuracy" } ?: ""))
        }
        appendLine()
        for (e in _entries.value.sortedWith(compareBy({ it.combo }, { it.index }))) {
            appendLine("[${e.combo} #${e.index + 1}] raw ${e.rawScore.errors}/${e.rawScore.refWords}, final ${e.finalScore.errors}/${e.finalScore.refWords}, ${e.releaseToTextMs}ms")
            appendLine("  ref:   ${e.reference}")
            appendLine("  raw:   ${e.raw}")
            if (e.final != e.raw) appendLine("  final: ${e.final}")
        }
    }
}
