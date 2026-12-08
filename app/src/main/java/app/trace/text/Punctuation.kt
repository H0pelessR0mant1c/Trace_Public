package app.trace.text

/**
 * Punctuation rules with strong cues, for every dictation (cleanup model or not). Measured on the
 * synthetic dictation set (tools/vetting/punct): Parakeet's own punctuation is good at full stops and
 * question marks, weaker on these.
 */
object Punctuation {
    /** "Note to self call the dentist" -> "Note to self: call the dentist". Only at the very start. */
    private val label = Regex(
        """^(note to self|reminder|quick question|heads up|fyi|update|ps|p\.s\.|idea(?: for [\w' ]{1,30}?)?|to do|todo)[,.:]?\s+(?=\S)""",
        RegexOption.IGNORE_CASE)

    /** Short exclamations that end a sentence ("No way. I can't believe" -> "No way! I can't believe"). */
    private val exclaim = Regex(
        """(?i)(^|[.!?]\s+)(no way|happy birthday|congratulations|congrats|oh my god|oh my gosh|thank you so much|thanks so much|""" +
            """that's amazing|amazing|awesome|wow|yay|ugh|oh no|good luck|well done|welcome back|merry christmas|happy new year)[,.](?=\s+[A-Z]|$)""")

    /**
     * Comma before and/but/so when a new clause clearly starts ("...the garage and the dog's leash" stays,
     * "...any questions and we can set up a call" -> "..., and we can..."). Needs 4+ words before it in the
     * same sentence, and a subject right after.
     */
    private val conj = Regex(
        """(?<=[\p{L}'’])\s+(and|but|so)\s+(?=(?:I|I'm|I'll|I've|I'd|we|we're|we'll|we've|you|you're|you'll|they|they're|they'll|""" +
            """he|he's|she|she's|it|it's|there|there's|that's|let's|everything|nobody|everyone)\s+[\p{L}'’]+)""")

    /** Parakeet writes clock times with a dot ("6.15"). After at/by/around/until/from or before am/pm: 6:15. */
    private val time = Regex("""(?i)\b(at|by|around|until|till|from|before|after|between|and|to)\s+(\d{1,2})\.(\d{2})\b|\b(\d{1,2})\.(\d{2})(?=\s*(?:a\.?m\.?|p\.?m\.?|o'clock|in the (?:morning|afternoon|evening)|tonight|tomorrow))""")

    /** Parakeet glues dollar amounts to the word before ("about$45"). */
    private val dollar = Regex("""(?<=\p{L})\$(?=\d)""")

    /**
     * Parakeet hears the app's own name as "tray". Only where it can't be the household word: before a version
     * number ("tray 0.5") or after "dictated/typed on/with/in/using".
     */
    private val trayVersion = Regex("""\b[Tt]ray(?=\s+v?\d+(?:\.\d+)+\b)""")
    private val trayDictated = Regex("""(?i)(\b(?:dictated|typed|written|said)(?: (?:this|it|that))? (?:on|with|in|using|through) )tray\b""")

    fun apply(text: String): String {
        var t = dollar.replace(text) { " \$" }
        t = trayDictated.replace(trayVersion.replace(t) { "Trace" }) { it.groupValues[1] + "Trace" }
        t = label.replace(t) { m ->
            val head = m.groupValues[1].replaceFirstChar { it.uppercase() }
            "$head: "
        }.let { s ->
            // lower-case the first word after a label colon unless it's "I" or a name-like word
            Regex("""^([^:\n]{2,40}): ([A-Z])([a-z])""").replace(s) { m ->
                val w = s.substring(m.groups[2]!!.range.first).takeWhile { it.isLetter() || it == '\'' }
                if (w == "I" || w.startsWith("I'")) m.value
                else if (Cleanup.isCommonWord(w.lowercase()) || w.lowercase() in VERBS) "${m.groupValues[1]}: ${m.groupValues[2].lowercase()}${m.groupValues[3]}"
                else m.value
            }
        }
        t = exclaim.replace(t) { m -> "${m.groupValues[1]}${m.groupValues[2]}!" }
        t = time.replace(t) { m ->
            if (m.groupValues[1].isNotEmpty()) {
                val h = m.groupValues[2].toInt(); val min = m.groupValues[3].toInt()
                if (h in 0..23 && min in 0..59) "${m.groupValues[1]} ${m.groupValues[2]}:${m.groupValues[3]}" else m.value
            } else {
                val h = m.groupValues[4].toInt(); val min = m.groupValues[5].toInt()
                if (h in 0..23 && min in 0..59) "${m.groupValues[4]}:${m.groupValues[5]}" else m.value
            }
        }
        t = commaBeforeClause(t)
        t = joinConjunctionSentences(t)
        return t
    }

    /**
     * Parakeet ends a sentence at every pause, so "…product innovation. But at the same time…" is common. A
     * sentence that starts with a conjunction is joined to the previous one when that one is short (≤ 15 words).
     * Real speech (Earnings-22): comma F1 0.47 → 0.49, full stop 0.80 → 0.82; synthetic set unchanged.
     */
    private val conjStart = Regex("""([^.!?\n"“”]*)\.\s+(But|And|So|Because|Which|Or)\b(?!')""")

    private fun joinConjunctionSentences(t: String): String = conjStart.replace(t) { m ->
        val prev = m.groupValues[1]
        // "Because" almost always continues the sentence before it, so it is joined after longer ones too.
        val limit = if (m.groupValues[2] == "Because") 40 else 15
        if (prev.isBlank() || prev.trim().split(Regex("\\s+")).size > limit) m.value
        else "$prev, ${m.groupValues[2].lowercase()}"
    }

    private fun commaBeforeClause(t: String): String {
        val sb = StringBuilder(); var last = 0
        for (m in conj.findAll(t)) {
            val sentenceStart = maxOf(t.lastIndexOfAny(charArrayOf('.', '!', '?', '\n', ',', ';', ':'), m.range.first) + 1, 0)
            val before = t.substring(sentenceStart, m.range.first).trim()
            val wordsBefore = before.split(Regex("\\s+")).count { it.isNotBlank() }
            // "you and I", "between us and them": a pronoun right before isn't a clause end.
            val prev = before.substringAfterLast(' ').lowercase()
            if (wordsBefore < 4 || prev in PRONOUN_OBJ) continue
            sb.append(t, last, m.range.first).append(", ").append(m.groupValues[1]).append(' ')
            last = m.range.last + 1
        }
        sb.append(t, last, t.length)
        return sb.toString()
    }

    private val PRONOUN_OBJ = setOf("you", "me", "him", "her", "us", "them", "between")
    private val VERBS = setOf("call", "buy", "book", "renew", "send", "pick", "take", "bring", "check", "email", "text", "pay",
        "clean", "finish", "fix", "remember", "ask", "tell", "do", "make", "get", "let", "add", "move", "cancel")
}
