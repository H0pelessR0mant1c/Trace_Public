package app.trace.text

import android.content.Context
import app.trace.data.TraceData

/** STT text -> what gets typed. Runs on the main process after each utterance. */
object TextPipeline {
    /** [screenNames]: names visible on screen while dictating (in memory only, for this one dictation). */
    fun process(context: Context, raw: String, beforeCursor: String, record: Boolean = true, screenNames: Collection<String> = emptyList()): String {
        var t = Cleanup.apply(raw)
        val data = TraceData.get(context)
        t = data.applySnippets(t)
        t = data.applyDictionary(t)
        t = app.trace.data.NameFixer.apply(t, screenNames + data.memoryNames(), keep = data.dictionaryWords())
        t = Cleanup.fitToContext(t, beforeCursor)
        if (record && t.isNotBlank()) data.addHistory(t)
        return t
    }
}
