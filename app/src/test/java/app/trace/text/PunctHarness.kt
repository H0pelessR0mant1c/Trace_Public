package app.trace.text

import app.trace.engine.LineJoiner
import app.trace.llm.CleanupGuard
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Not a regular test: runs Trace's real text code over a file for tools/vetting/punct (skipped unless
 * TRACE_PUNCT_IN is set). Modes: "rules" ({name, pieces} -> joined like ParakeetEngine, then Cleanup rules),
 * "post" ({name, input, llm} -> CleanupGuard + Quotes.sanitize, i.e. what the app would type).
 */
class PunctHarness {
    @Test fun run() {
        val inPath = System.getenv("TRACE_PUNCT_IN")
        assumeTrue(inPath != null)
        val mode = System.getenv("TRACE_PUNCT_MODE") ?: "rules"
        val out = File(System.getenv("TRACE_PUNCT_OUT")!!).bufferedWriter()
        File(inPath!!).forEachLine { line ->
            val j = JSONObject(line)
            val o = JSONObject().put("name", j.getString("name"))
            when (mode) {
                "rules" -> {
                    val arr = j.getJSONArray("pieces")
                    val pieces = (0 until arr.length()).map { arr.getString(it) }
                    val joined = LineJoiner.join(pieces)
                    o.put("joined", joined).put("out", Cleanup.apply(joined))
                }
                else -> {
                    val ws = j.getJSONArray("windows")
                    val parts = ArrayList<String>(); val reasons = ArrayList<String>()
                    for (k in 0 until ws.length()) {
                        val w = ws.getJSONObject(k)
                        val input = w.getString("input"); val llm = w.getString("llm")
                        val v = CleanupGuard.check(input, llm)
                        reasons += v.reason
                        parts += if (v.accepted) Quotes.sanitize(input, v.text) else input
                    }
                    o.put("reason", reasons.joinToString(",")).put("out", parts.joinToString(" "))
                }
            }
            out.write(o.toString()); out.newLine()
        }
        out.close()
    }
}
