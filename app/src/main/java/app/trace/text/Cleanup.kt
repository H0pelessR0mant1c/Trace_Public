package app.trace.text

/**
 * Rule-based cleanup of raw speech-to-text output. Pure functions, no Android
 * dependencies, so it is unit tested on the JVM.
 */
object Cleanup {

    private val fillerWords = "um+|uh+m*|uhm|erm?|hmm+|mm+"
    /** ", uh," — a filler set off by commas is removed with both commas. */
    private val commaFiller = Regex("""(?i),\s*(?:$fillerWords)\s*,""")
    private val fillers = Regex("""(?i)(^|[\s,])(um+|uh+m*|uhm|erm?|hmm+|mm+)(?=[\s,.!?]|$)[,]?""")
    private val youKnowMid = Regex("""(?i),\s*you know,\s*""")
    private val youKnowStart = Regex("""(?i)^you know,\s*""")
    private val iMeanStart = Regex("""(?i)^(so,?\s+)?i mean,\s*""")
    private val repeated = Regex("""(?i)\b(\w+)(\s+\1\b)+""")

    private val scratch = Regex("""(?i)[,.]?\s*\b(scratch that|delete that|strike that)\b[,.!]?""")
    private val actuallyFix = Regex("""(?i)\b(?:no,?\s+)?wait,?\s+(?:no,?\s+)?actually,?\s+""")

    private val commands = listOf(
        Regex("""(?i),?\s*\bnew paragraph\b[,.]?\s*""") to "\n\n",
        Regex("""(?i),?\s*\b(new line|next line)\b[,.]?\s*""") to "\n",
    )
    /** Spoken punctuation, only honoured at the end of the utterance or before a line break. */
    private val spokenPunct = listOf(
        "question mark" to "?", "exclamation mark" to "!", "exclamation point" to "!",
        "full stop" to ".", "period" to ".", "comma" to ",", "colon" to ":", "semicolon" to ";",
    )

    fun apply(raw: String): String {
        var t = " " + dropLeadingNoise(raw.trim()) + " "
        // Backtracking: "…, scratch that" drops the clause before it.
        t = backtrack(t)
        t = actuallyFix.replace(t, " ")
        t = commaFiller.replace(t, " ")
        t = fillers.replace(t) { m -> m.groupValues[1] }
        t = youKnowMid.replace(t, ", ")
        t = t.trim()
        t = youKnowStart.replace(t, "")
        t = iMeanStart.replace(t, "")
        t = repeated.replace(t) { it.groupValues[1] }
        t = spokenPunctuation(t)
        for ((re, rep) in commands) t = re.replace(t, rep)
        t = numberedList(t)
        t = tidy(t)
        t = Punctuation.apply(t)
        t = Quotes.apply(t)
        return t
    }

    private fun backtrack(s: String): String {
        var t = s
        while (true) {
            val m = scratch.find(t) ?: break
            val before = t.substring(0, m.range.first)
            // Drop back to the previous sentence/clause boundary.
            val cut = maxOf(before.lastIndexOfAny(charArrayOf('.', '!', '?', '\n')), -1)
            t = before.substring(0, cut + 1) + " " + t.substring(m.range.last + 1)
        }
        return t
    }

    private fun spokenPunctuation(s: String): String {
        var t = s
        for ((word, mark) in spokenPunct) {
            // end of utterance
            t = Regex("""(?i)[,.]?\s+$word[.!?]?\s*$""").replace(t, mark)
            // before an explicit line break command
            t = Regex("""(?i)[,.]?\s+$word[.,]?(?=\s+(new line|next line|new paragraph)\b)""").replace(t, mark)
        }
        return t
    }

    private val ordinals = listOf("one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten")

    /** "number one buy milk number two call mom" -> "1. Buy milk\n2. Call mom" */
    private fun numberedList(s: String): String {
        val marker = Regex("""(?i)[,.]?\s*\bnumber (one|two|three|four|five|six|seven|eight|nine|ten|\d+)\b[,.:]?\s*""")
        val found = marker.findAll(s).toList()
        if (found.size < 2) return s
        val nums = found.map { m -> m.groupValues[1].lowercase().let { w -> ordinals.indexOf(w).takeIf { it >= 0 }?.plus(1) ?: w.toIntOrNull() ?: -1 } }
        if (nums.first() != 1 || nums.zipWithNext().any { (a, b) -> b != a + 1 }) return s
        val sb = StringBuilder(s.substring(0, found.first().range.first).trim())
        if (sb.isNotEmpty()) sb.append("\n")
        found.forEachIndexed { i, m ->
            val end = if (i + 1 < found.size) found[i + 1].range.first else s.length
            val item = s.substring(m.range.last + 1, end).trim().trimEnd(',', ';')
            sb.append("${nums[i]}. ").append(item.replaceFirstChar { it.uppercase() })
            if (i + 1 < found.size) sb.append("\n")
        }
        return sb.toString()
    }

    private fun tidy(s: String): String {
        var t = s
        t = t.replace(Regex("""[ \t]+"""), " ")
        t = t.replace(Regex(""" +([,.!?;:])"""), "$1")
        t = t.replace(Regex("""([,;:])(?=[^\s\d"')\]])"""), "$1 ")
        t = t.replace(Regex(""",+"""), ",")
        t = t.replace(Regex("""^[,;:.\s]+"""), "")
        t = t.replace(Regex(""",([.!?])"""), "$1")
        t = t.replace(Regex(""" *\n *"""), "\n")
        t = t.replace(Regex("""\bi\b"""), "I")
        t = t.replaceFirstChar { it.uppercase() }
        // Capitalise after sentence ends and line breaks.
        t = Regex("""([.!?]\s+|\n)([a-z])""").replace(t) { it.groupValues[1] + it.groupValues[2].uppercase() }
        return t.trim(' ')
    }

    private val lowerable = setOf(
        "the", "a", "an", "and", "but", "or", "so", "then", "it", "its", "it's", "we", "you", "they", "this", "that",
        "these", "those", "there", "here", "to", "for", "with", "of", "in", "on", "at", "is", "are", "was", "were",
        "be", "if", "when", "because", "also", "just", "maybe", "please", "can", "could", "would", "should", "will",
        "my", "our", "your", "their", "his", "her", "he", "she", "not", "no", "yes", "okay", "ok", "what", "how", "why",
    )

    fun isCommonWord(w: String) = w.lowercase() in lowerable

    /** "A remind me…": a stray one-letter word (other than "I"/"a" in context) at the very start is a noise. */
    fun dropLeadingNoise(text: String): String {
        val m = Regex("""^([A-Za-z])\s+([a-z]\w*)""").find(text) ?: return text
        val letter = m.groupValues[1]
        if (letter == "I" || letter == "i") return text
        // "A cat sat" is fine; "A remind me" is not: keep "A"/"a" only before a likely noun phrase (no verb check
        // possible here), so drop it only when the next word is a common verb-like start.
        val next = m.groupValues[2].lowercase()
        val verbs = setOf("remind", "send", "call", "text", "write", "tell", "ask", "add", "set", "open", "please", "can", "could", "what", "how", "why", "let's", "lets")
        return if (letter.lowercase() != "a" || next in verbs) text.substring(m.groups[2]!!.range.first).replaceFirstChar { it.uppercase() } else text
    }

    /**
     * Fits [text] to what is already before the cursor: capitalise at the start of
     * a sentence; continue lower-case mid-sentence (only for common words, so
     * names keep their capital).
     */
    fun fitToContext(text: String, before: String): String {
        if (text.isEmpty()) return text
        val prev = before.trimEnd(' ', '\t')
        val sentenceStart = prev.isEmpty() || prev.last() in ".!?\n"
        return if (sentenceStart) text.replaceFirstChar { it.uppercase() } else {
            val first = text.takeWhile { it.isLetter() || it == '\'' }
            if (first.lowercase() in lowerable && first != "I") text.replaceFirstChar { it.lowercase() } else text
        }
    }
}
