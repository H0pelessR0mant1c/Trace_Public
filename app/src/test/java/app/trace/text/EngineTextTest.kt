package app.trace.text

import app.trace.bubble.AutoLearn
import app.trace.engine.LineJoiner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EngineTextTest {
    @Test fun joinsPauseSplitLines() {
        // From the user's benchmark: "…a CSV file. And returns a dictionary"
        assertEquals("Write a Python function that parses a CSV file and returns a dictionary",
            LineJoiner.join(listOf("Write a Python function that parses a CSV file.", "And returns a dictionary")))
        assertEquals("First sentence. Second one.", LineJoiner.join(listOf("First sentence.", "Second one.")))
        assertEquals("", LineJoiner.join(listOf(" ", "")))
    }

    @Test fun dropsLeadingNoise() {
        assertEquals("Remind me to pick up groceries.", Cleanup.dropLeadingNoise("A remind me to pick up groceries."))
        assertEquals("A cat sat on the mat.", Cleanup.dropLeadingNoise("A cat sat on the mat."))
        assertEquals("I think so.", Cleanup.dropLeadingNoise("I think so."))
    }

    @Test fun autoLearnFindsSingleWordFix() {
        assertEquals("Ray" to "Rae", AutoLearn.findSingleReplacement(listOf("Ask", "Ray", "about", "lunch"), listOf("Hi", "Ask", "Rae", "about", "lunch")))
    }

    @Test fun autoLearnIgnoresCaseOnlyAndMultipleEdits() {
        assertNull(AutoLearn.findSingleReplacement(listOf("ask", "ray"), listOf("Ask", "ray")))
        assertNull(AutoLearn.findSingleReplacement(listOf("ask", "ray", "now"), listOf("tell", "rae", "now")))
        assertNull(AutoLearn.findSingleReplacement(listOf("meet", "Sam", "today"), listOf("meet", "the", "today")))  // common word
    }
}
