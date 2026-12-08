package app.trace.bench

import org.junit.Assert.assertEquals
import org.junit.Test

class WerTest {
    @Test fun identicalIsZero() {
        assertEquals(0, Wer.score("Hello, world!", "hello world").errors)
    }

    @Test fun numeralsMatchSpokenNumbers() {
        assertEquals(0, Wer.score("I'll be there in about fifteen minutes", "I'll be there in about 15 minutes.").errors)
        assertEquals(0, Wer.score("moved to Thursday at two thirty", "Moved to Thursday at 2:30.").errors)
    }

    @Test fun countsSubstitutionsInsertionsDeletions() {
        val s = Wer.score("the cat sat on the mat", "the bat sat on mat today")
        // cat->bat (sub), delete "the", insert "today"
        assertEquals(3, s.errors)
        assertEquals(6, s.refWords)
    }

    @Test fun numberWords() {
        assertEquals("one hundred twenty three", Wer.numberToWords(123))
        assertEquals("two thousand twenty six", Wer.numberToWords(2026))
    }
}
