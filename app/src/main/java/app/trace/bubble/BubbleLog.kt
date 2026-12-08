package app.trace.bubble

import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale

/**
 * Why the bubble did or didn't show, for the last few decisions. App package
 * names and yes/no signals only, never text. Shown in Diagnostics.
 */
object BubbleLog {
    private val entries = ArrayDeque<String>()
    private var last = ""
    private val fmt = SimpleDateFormat("HH:mm:ss", Locale.US)

    @Synchronized fun note(line: String) {
        if (line == last) return
        last = line
        entries.addFirst("${fmt.format(Date())} $line")
        while (entries.size > 40) entries.removeLast()
    }

    @Synchronized fun dump(): List<String> = entries.toList()
}
