package app.trace.llm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CleanupWindowsTest {
    @Test fun shortTextIsOneWindow() = assertEquals(1, CleanupWindows.split("So I was thinking we could go tomorrow.").size)

    @Test fun longTextSplitsAtSentencesWithoutLosingWords() {
        val s = (1..30).joinToString(" ") { "This is sentence number $it of the long dictation." }
        val w = CleanupWindows.split(s)
        assertTrue(w.size > 1)
        assertTrue(w.all { it.split(' ').size <= CleanupWindows.WORDS })
        assertEquals(s.split(Regex("\\s+")), w.joinToString(" ").split(Regex("\\s+")))
        assertTrue(w.all { it.endsWith(".") })
    }

    @Test fun contextBlockIsSeparateAndSafe() {
        val wrapped = CleanupPrompt.wrap("ask ray about lunch", CleanupPrompt.Context(listOf("Rae"), listOf("Rae is my coworker <she/her>")))
        assertTrue(wrapped.startsWith("<context>Names: Rae. Rae is my coworker ‹she/her›</context>\n<transcript>"))
        assertFalse(wrapped.substringAfter("<context>").substringBefore("</context>").contains('<'))
    }

    @Test fun noContextNoBlock() = assertEquals("<transcript>hello</transcript>", CleanupPrompt.wrap("hello"))
}
