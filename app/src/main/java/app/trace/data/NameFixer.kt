package app.trace.data

import app.trace.text.Cleanup
import org.apache.commons.codec.language.DoubleMetaphone

/**
 * "Auto context": names Trace knows right now (visible on screen while you dictate, or written in
 * your Memory notes) fix sound-alikes in the dictation: "Ray" in a chat titled "Rae" becomes "Rae".
 *
 * Deliberately narrow, because a wrong name is worse than a missed one:
 * - only words the recogniser wrote capitalised (it capitalises names), so "a ray of light" is safe;
 * - not common words, not words that are themselves one of the known names or dictionary words;
 * - must sound the same (Double Metaphone) and be spelled close (at most 2 edits), same first sound.
 */
object NameFixer {
    private val dm = DoubleMetaphone().apply { maxCodeLen = 6 }
    private val token = Regex("""\b[A-Z][a-z']{1,15}\b""")

    fun apply(text: String, names: Collection<String>, keep: Collection<String> = emptyList()): String {
        val known = names.map { it.trim() }.filter { it.length in 2..16 && it[0].isUpperCase() }.distinct()
        if (known.isEmpty() || text.isBlank()) return text
        val knownLower = known.map { it.lowercase() }.toSet() + keep.map { it.lowercase() }
        return token.replace(text) { m ->
            val w = m.value
            // The recogniser capitalises every sentence's first word, so only mid-sentence capitals
            // are evidence of a name ("Read the doc" must not become "Reid the doc").
            val before = text.substring(0, m.range.first).trimEnd(' ', '"', '“', '\'', '(')
            if (before.isEmpty() || before.last() in ".!?\n:") return@replace w
            val lw = w.lowercase().removeSuffix("'s")
            if (lw in knownLower || Cleanup.isCommonWord(lw) || lw == "i") return@replace w
            val best = known.filter { n -> soundsSame(lw, n.lowercase()) && edits(lw, n.lowercase()) <= 2 }
                .minByOrNull { edits(lw, it.lowercase()) } ?: return@replace w
            if (w.endsWith("'s")) "$best's" else best
        }
    }

    /**
     * Fix panel suggestions for a tapped word: known words/names that sound like it (or are spelled close),
     * best first. "Ray" with candidates [Rae, Marcus, Raymond] -> [Rae].
     */
    fun suggest(word: String, candidates: Collection<String>, max: Int = 5): List<String> {
        val w = word.lowercase().removeSuffix("'s")
        if (w.length < 2) return emptyList()
        return candidates.map { it.trim() }.filter { it.isNotEmpty() && !it.equals(word, true) }.distinct()
            .mapNotNull { cnd ->
                val c = cnd.lowercase(); val e = edits(w, c)
                val score = when {
                    soundsSame(w, c) && e <= 3 -> e
                    e <= 1 && w.length >= 4 -> e + 2
                    else -> return@mapNotNull null
                }
                cnd to score
            }.sortedBy { it.second }.map { it.first }.take(max)
    }

    private fun soundsSame(a: String, b: String): Boolean {
        if (a.isEmpty() || b.isEmpty()) return false
        val ka = setOf(dm.doubleMetaphone(a), dm.doubleMetaphone(a, true))
        val kb = setOf(dm.doubleMetaphone(b), dm.doubleMetaphone(b, true))
        return ka.intersect(kb).any { it.isNotEmpty() } && ka.first().take(1) == kb.first().take(1)
    }

    fun edits(a: String, b: String): Int {
        var prev = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val cur = IntArray(b.length + 1); cur[0] = i
            for (j in 1..b.length) cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            prev = cur
        }
        return prev[b.length]
    }

    /** Capitalised words that look like names in short labels (chat titles, contact names, authors). */
    fun namesIn(labels: Sequence<String>, limit: Int = 30): Set<String> {
        val out = LinkedHashSet<String>()
        for (l in labels) {
            val t = l.trim()
            if (t.isEmpty() || t.length > 40 || t.split(' ').size > 4) continue
            for (m in token.findAll(t)) {
                val w = m.value.removeSuffix("'s")
                if (w.length < 2 || Cleanup.isCommonWord(w.lowercase()) || w in UI_WORDS) continue
                out += w
                if (out.size >= limit) return out
            }
        }
        return out
    }

    /** Names written in Memory notes ("Rae is my coworker"). Sentence-initial common words are skipped. */
    fun namesInNotes(notes: List<String>): Set<String> =
        notes.flatMap { n -> token.findAll(n).map { it.value.removeSuffix("'s") }.filter { w ->
            w.length >= 2 && !Cleanup.isCommonWord(w.lowercase()) && w !in UI_WORDS && w != "I"
        }.toList() }.toSet()

    private val UI_WORDS = setOf(
        "Search", "Settings", "Home", "Chats", "Calls", "Status", "Online", "Offline", "Today", "Yesterday", "Send", "Message",
        "Messages", "Reply", "Forward", "Delete", "Edit", "Copy", "Share", "More", "Back", "Done", "Cancel", "Save", "New",
        "Notes", "Note", "Inbox", "Sent", "Drafts", "Archive", "Contacts", "Camera", "Photos", "Gallery", "Video", "Voice",
        "Typing", "Mute", "Unmute", "Pinned", "Groups", "Group", "Community", "Updates", "Channels", "Menu", "Open", "Close",
        "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday", "January", "February", "March", "April",
        "May", "June", "July", "August", "September", "October", "November", "December", "Am", "Pm", "Ok", "Okay", "Yes", "No",
        "Trace", "Google", "Android", "Microsoft", "SwiftKey", "Gboard", "Keyboard", "Emoji", "Sticker", "Stickers", "Attach",
    )
}
