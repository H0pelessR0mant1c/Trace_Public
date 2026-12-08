package app.trace.text

/**
 * Quotation marks for direct speech, the way Wispr writes it:
 *   "and then she goes, I'm not paying for that"  ->  And then she goes, "I'm not paying for that."
 *   "I asked him what time does the game start"   ->  I asked him, "What time does the game start?"
 *   "he said quote we ship friday end quote"       ->  he said, "we ship friday"
 * Reported speech ("he said he'd be late", "he told me I could borrow his car") is left alone.
 *
 * Rules only fire on strong signals, because a wrong quote is worse than a missing one:
 * a reporting verb followed by a comma (the recogniser writes one where the speaker paused before
 * quoting) and words people say out loud, or a question asked word-for-word (inverted: "does the
 * game start"). [sanitize] applies the same test to quotes the cleanup model adds.
 */
object Quotes {
    /** said / asked / goes / was like / told me … (the verb that introduces someone's words). */
    private const val REPORT =
        """(?:said|says|asked|asks|goes|replied|answered|yelled|shouted|screamed|whispered|added|wrote|""" +
        """(?:was|were|is|'s|am|'m) like|told (?:me|him|her|us|them|everyone)|""" +
        """(?:texted|messaged|emailed|asked|told)(?: (?:me|him|her|us|them))?)"""

    /** First words of something said aloud (I…, we…, you…, imperatives, interjections, questions). */
    private val STARTERS = setOf(
        "i", "i'm", "i'll", "i've", "i'd", "we", "we're", "we'll", "we've", "we'd", "let's", "you", "you're", "you'll",
        "you've", "your", "my", "our", "me", "us", "don't", "do", "does", "did", "can", "can't", "could", "couldn't", "will",
        "won't", "would", "wouldn't", "should", "shouldn't", "are", "aren't", "is", "isn't", "was", "wasn't", "were", "have",
        "haven't", "has", "please", "stop", "wait", "come", "go", "get", "look", "listen", "hey", "hi", "hello", "thanks",
        "thank", "yes", "yeah", "yep", "no", "nope", "nah", "okay", "ok", "oh", "wow", "sorry", "what", "what's", "where",
        "where's", "when", "why", "who", "who's", "how", "how's", "which", "that's", "it's", "this", "there's", "here's",
        "never", "seriously", "honestly", "dude", "man", "guys", "mom", "dad",
    )

    private const val AUX = "do|does|did|is|are|was|were|can|could|will|would|should|have|has|am"
    private const val PRON = "you|we|they|i|he|she|it|y'all"
    private const val WH = "what|where|when|why|who|how|which"

    /** reporting verb + comma + a sentence that starts like speech. */
    private val commaForm = Regex("""(?i)\b($REPORT)[,:]\s+(?!["“])([^.!?\n"“”]*?[^\s.!?"“”])\s*([.!?]+|(?=\n)|$)""")
    /** "asked (him) are you coming" / "asked what time does it start": an inverted question. */
    private val askedQuestion = Regex(
        """(?i)\b(asked(?: (?:me|him|her|us|them|everyone))?)\s+(?!["“])((?:(?:$WH)(?:\s+\w+)?\s+(?:$AUX)\s+|(?:$AUX)\s+(?:$PRON)\s+)[^.!?\n"“”]*?[^\s.!?"“”])\s*([.!?]+|(?=\n)|$)""")
    /** "goes I'm not doing that" (no comma): only after a person and with first/second person or an interjection. */
    private val likeForm = Regex(
        """\b((?:[Ss]he|[Hh]e|[Tt]hey|I|[Mm]y \w+|[Hh]is \w+|[Hh]er \w+|[A-Z][a-z]+) (?:goes|went|(?:was|were|is) like))\s+(?!["“])((?:I|I'm|I'll|I've|[Ww]e|[Ww]e're|[Yy]ou|[Yy]ou're|[Nn]o|[Yy]es|[Yy]eah|[Oo]h|[Ww]ow|[Ww]hat|[Ss]eriously|[Dd]ude)\b[^.!?\n"“”]*?[^\s.!?"“”])\s*([.!?]+|(?=\n)|$)""")
    /** Spoken quote marks: "quote … end quote", or "said quote …" up to the end of the sentence. */
    private val spokenPair = Regex(
        """(?i)\b(?:open )?quote\b,?\s+(.+?)[,.]?\s+\b(?:end quote|end of quote|close quote|unquote)\b([.!?]?)""")
    private val spokenAfterVerb = Regex("""(?i)\b($REPORT)\s+quote\b,?\s+([^.!?\n"“”]+?)\s*([.!?]|(?=\n)|$)""")

    fun apply(text: String): String {
        var t = spokenPair.replace(text) { m -> "\"${m.groupValues[1].trim().trimEnd(',')}\"${m.groupValues[2]}" }
        t = spokenAfterVerb.replace(t) { m ->
            "${m.groupValues[1]}, \"${m.groupValues[2].trim().replaceFirstChar { it.uppercase() }}${m.groupValues[3].ifEmpty { "." }}\""
        }
        // said "x" (from "said quote x end quote") -> said, "x"
        t = Regex("""(?i)\b($REPORT),?\s+"([^"\n]+)"([.!?]?)""").replace(t) { m ->
            val inner = m.groupValues[2].trim().replaceFirstChar { it.uppercase() }
            val end = if (inner.last() in ".!?") "" else m.groupValues[3]
            "${m.groupValues[1]}, \"$inner$end\""
        }
        t = commaForm.replace(t) { m -> quote(m, requireStarter = true) ?: m.value }
        t = askedQuestion.replace(t) { m -> quote(m, requireStarter = false, question = true) ?: m.value }
        t = likeForm.replace(t) { m -> quote(m, requireStarter = false) ?: m.value }
        return t
    }

    private fun quote(m: MatchResult, requireStarter: Boolean, question: Boolean = false): String? {
        val verb = m.groupValues[1]
        val words = m.groupValues[2].trim()
        val first = words.takeWhile { it.isLetter() || it == '\'' || it == '’' }.lowercase().replace('’', '\'')
        if (requireStarter && first !in STARTERS) return null
        if (words.split(' ').size < 2 && first !in setOf("no", "yes", "yeah", "nope", "okay", "ok", "thanks", "wow", "seriously")) return null
        var end = m.groupValues[3]
        if (question && end.isEmpty() || question && end == ".") end = "?"
        if (end.isEmpty()) end = "."
        val inner = words.replaceFirstChar { it.uppercase() }
        return "$verb, \"$inner$end\""
    }

    /**
     * Quotes the cleanup model added are kept only if they pass the same test; otherwise the marks
     * (and a comma the model put before them) are removed and its other fixes stay.
     */
    fun sanitize(input: String, output: String): String {
        if (!output.contains('"') && !output.contains('“')) return output
        val pair = Regex("""(,?\s*)["“]([^"“”]+)["”]""")
        return pair.replace(output) { m ->
            val inner = m.groupValues[2]
            if (input.contains("\"$inner") || input.contains("“$inner")) return@replace m.value  // was already quoted
            val before = output.substring(0, m.range.first)
            val first = inner.trimStart().takeWhile { it.isLetter() || it == '\'' || it == '’' }.lowercase().replace('’', '\'')
            val introduced = Regex("""(?i)\b$REPORT\s*$""").containsMatchIn(before)
            val questionLike = Regex("""(?i)^\s*(?:(?:$WH)(?:\s+\w+)?\s+(?:$AUX)|(?:$AUX)\s+(?:$PRON))\b""").containsMatchIn(inner)
            if (introduced && (first in STARTERS || questionLike)) m.value
            else (if (m.groupValues[1].contains(',') && !commaInInput(input, before)) " " else m.groupValues[1]) + inner
        }.replace(Regex(""" +([.,!?])"""), "$1").replace(Regex("""\s{2,}"""), " ").trim()
    }

    private fun commaInInput(input: String, before: String): Boolean {
        val prev = Regex("""([\p{L}']+)\s*$""").find(before)?.groupValues?.get(1) ?: return false
        return Regex("""(?i)\b${Regex.escape(prev)},""").containsMatchIn(input)
    }
}
