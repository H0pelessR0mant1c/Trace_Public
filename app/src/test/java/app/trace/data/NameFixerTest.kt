package app.trace.data

import org.junit.Assert.assertEquals
import org.junit.Test

class NameFixerTest {
    private val names = listOf("Rae", "Marcus", "Priya")
    @Test fun fixesSoundAlikeName() = assertEquals("Can you ask Rae about lunch?", NameFixer.apply("Can you ask Ray about lunch?", names))
    @Test fun fixesPossessive() = assertEquals("We're taking Rae's car.", NameFixer.apply("We're taking Ray's car.", names))
    @Test fun leavesLowercaseWords() = assertEquals("There was a ray of light.", NameFixer.apply("There was a ray of light.", names))
    @Test fun leavesSentenceStart() = assertEquals("Read the doc before Friday.", NameFixer.apply("Read the doc before Friday.", listOf("Reid")))
    @Test fun leavesOtherNames() = assertEquals("Tell Sam and Rae.", NameFixer.apply("Tell Sam and Rae.", names))
    @Test fun leavesDifferentSounds() = assertEquals("Ask Robert first.", NameFixer.apply("Ask Robert first.", names))
    @Test fun fixesSpellingVariant() = assertEquals("Send it to Marcus.", NameFixer.apply("Send it to Markus.", names))
    @Test fun keepsDictionaryWords() = assertEquals("Ask Ray.", NameFixer.apply("Ask Ray.", names, keep = listOf("Ray")))

    @Test fun namesFromLabels() {
        val got = NameFixer.namesIn(sequenceOf("Rae", "Online", "Marcus Lee", "Today", "Hey, are you still coming tonight? I'll be there"))
        assertEquals(setOf("Rae", "Marcus", "Lee"), got)
    }
    @Test fun namesFromNotes() = assertEquals(setOf("Rae", "Mochi"), NameFixer.namesInNotes(listOf("Rae is my coworker", "My dog is Mochi")))

    @Test fun suggestsSoundAlikes() = assertEquals(listOf("Rae"), NameFixer.suggest("Ray", listOf("Rae", "Marcus", "Raymond", "Priya")))
    @Test fun suggestsCloseSpelling() = assertEquals(listOf("Marcus"), NameFixer.suggest("Markus", listOf("Rae", "Marcus")))
    @Test fun noSuggestionForUnrelated() = assertEquals(emptyList<String>(), NameFixer.suggest("lunch", listOf("Rae", "Marcus")))
}
