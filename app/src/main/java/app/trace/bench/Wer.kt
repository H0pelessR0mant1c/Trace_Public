package app.trace.bench

/** Word error rate with light normalisation (case, punctuation, numerals). */
object Wer {
    data class Score(val errors: Int, val refWords: Int) {
        val wer: Double get() = if (refWords == 0) 0.0 else errors.toDouble() / refWords
    }

    fun score(reference: String, hypothesis: String): Score {
        val r = normalize(reference)
        val h = normalize(hypothesis)
        return Score(editDistance(r, h), r.size)
    }

    fun normalize(text: String): List<String> {
        val spaced = text.lowercase()
            .replace(Regex("(\\d+):(\\d+)"), "$1 $2")
            .replace(Regex("(\\d),(\\d)"), "$1$2")
            .replace('-', ' ')
            .replace(Regex("[^a-z0-9' ]"), " ")
            .replace("'", "")
        return spaced.split(Regex("\\s+")).filter { it.isNotEmpty() }.flatMap { tok ->
            if (tok.all(Char::isDigit) && tok.length <= 4) numberToWords(tok.toInt()).split(' ') else listOf(tok)
        }
    }

    fun editDistance(a: List<String>, b: List<String>): Int {
        var prev = IntArray(b.size + 1) { it }
        for (i in 1..a.size) {
            val cur = IntArray(b.size + 1)
            cur[0] = i
            for (j in 1..b.size) {
                cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            }
            prev = cur
        }
        return prev[b.size]
    }

    private val ones = listOf(
        "zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten",
        "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen",
    )
    private val tens = listOf("", "", "twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety")

    fun numberToWords(n: Int): String = when {
        n < 20 -> ones[n]
        n < 100 -> tens[n / 10] + if (n % 10 != 0) " " + ones[n % 10] else ""
        n < 1000 -> ones[n / 100] + " hundred" + if (n % 100 != 0) " " + numberToWords(n % 100) else ""
        else -> numberToWords(n / 1000) + " thousand" + if (n % 1000 != 0) " " + numberToWords(n % 1000) else ""
    }
}
