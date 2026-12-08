package app.trace.data

import org.apache.commons.codec.language.DoubleMetaphone

/**
 * Post-STT personal-dictionary correction. For each dictionary word, looks for
 * 1–3 word spans in the text that sound like it (Double Metaphone) or are
 * spelled close to it (Levenshtein), and rewrites them.
 */
class PhoneticMatcher(entries: List<Entry>) {
    data class Entry(val word: String, val soundsLike: List<String>, val replacement: String)

    private val dm = DoubleMetaphone().apply { maxCodeLen = 8 }
    private data class Target(val out: String, val keys: Set<String>, val spellings: List<String>, val words: Int)

    private val targets = entries.filter { it.word.isNotBlank() }.map { e ->
        val spellings = (listOf(e.word) + e.soundsLike).map { it.lowercase().trim() }.filter { it.isNotEmpty() }
        Target(
            out = e.replacement.ifBlank { e.word },
            keys = spellings.flatMap { codes(it) }.toSet(),
            spellings = spellings,
            words = spellings.maxOf { it.split(' ').size }.coerceIn(1, 3),
        )
    }

    private fun codes(s: String): List<String> {
        val joined = s.replace(Regex("[^a-z]"), "")
        if (joined.isEmpty()) return emptyList()
        return listOfNotNull(dm.doubleMetaphone(joined), dm.doubleMetaphone(joined, true)).filter { it.isNotEmpty() }.distinct()
    }

    fun apply(text: String): String {
        if (targets.isEmpty() || text.isBlank()) return text
        val tokens = Regex("""[A-Za-z][A-Za-z']*""").findAll(text).toList()
        val out = StringBuilder()
        var cursor = 0
        var i = 0
        while (i < tokens.size) {
            var matched = false
            for (t in targets) {
                for (n in t.words downTo 1) {
                    if (i + n > tokens.size) continue
                    val span = tokens.subList(i, i + n)
                    // Spans must be contiguous words (no punctuation between).
                    if (n > 1 && (1 until n).any { k -> text.substring(span[k - 1].range.last + 1, span[k].range.first).isNotBlank() }) continue
                    val phrase = span.joinToString(" ") { it.value }.lowercase()
                    if (phrase == t.out.lowercase()) {
                        // Already right; just fix the capitalisation.
                        out.append(text, cursor, span.first().range.first).append(t.out)
                        cursor = span.last().range.last + 1; i += n; matched = true; break
                    }
                    if (matches(phrase, t)) {
                        out.append(text, cursor, span.first().range.first).append(t.out)
                        cursor = span.last().range.last + 1; i += n; matched = true; break
                    }
                }
                if (matched) break
            }
            if (!matched) i++
        }
        out.append(text, cursor, text.length)
        return out.toString()
    }

    private fun matches(phrase: String, t: Target): Boolean {
        val bare = phrase.replace(Regex("[^a-z]"), "")
        if (bare.length < 3 || bare in COMMON) return false
        // An explicit "sounds like" spelling always matches exactly.
        if (t.spellings.any { it == phrase }) return true
        val word = t.spellings.first().replace(Regex("[^a-z]"), "")
        val sim = similarity(bare, word)
        // Close spelling of the dictionary word itself (kubernetis -> Kubernetes).
        if (word.length >= 4 && sim >= 0.8) return true
        // Sounds the same AND is reasonably close in spelling. Matching sound
        // alone rewrote ordinary words ("cold" -> "Claude"), so both are required.
        val pc = codes(phrase)
        return sim >= 0.6 && bare.first() == word.first() && pc.any { it in t.keys }
    }

    companion object {
        /** Common words never rewritten by sound alone. */
        private val COMMON = setOf(
            "the", "and", "that", "this", "with", "have", "from", "they", "will", "would", "there", "their", "what",
            "about", "which", "when", "make", "like", "time", "just", "know", "take", "into", "year", "your", "good",
            "some", "could", "them", "other", "than", "then", "look", "only", "come", "over", "think", "also", "back",
            "after", "work", "first", "well", "even", "want", "because", "these", "give", "most", "said", "say",
        )

        fun similarity(a: String, b: String): Double {
            val d = levenshtein(a, b)
            return 1.0 - d.toDouble() / maxOf(a.length, b.length)
        }

        fun levenshtein(a: String, b: String): Int {
            var prev = IntArray(b.length + 1) { it }
            for (i in 1..a.length) {
                val cur = IntArray(b.length + 1); cur[0] = i
                for (j in 1..b.length) cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
                prev = cur
            }
            return prev[b.length]
        }
    }
}
