package app.trace.text

import app.trace.bubble.AutoLearn
import org.junit.Assert.assertEquals
import org.junit.Test

class AutoLearnTest {
    private fun w(s: String) = s.split(' ')
    @Test fun oneFix() = assertEquals(listOf("Ray" to "Rae"), AutoLearn.findReplacements(w("Can you ask Ray about lunch"), w("Can you ask Rae about lunch")))
    @Test fun twoFixes() = assertEquals(listOf("Ray" to "Rae", "Markus" to "Marcus"),
        AutoLearn.findReplacements(w("Tell Ray and Markus the plan"), w("Tell Rae and Marcus the plan")))
    @Test fun textBeforeDictation() = assertEquals(listOf("Ray" to "Rae"),
        AutoLearn.findReplacements(w("ask Ray about lunch"), w("Hi there ask Rae about lunch")))
    @Test fun typingOnAfterwards() = assertEquals(emptyList<Pair<String, String>>(),
        AutoLearn.findReplacements(w("ask Ray about lunch"), w("ask Ray about lunch tomorrow please")))
    @Test fun capitalisationOnly() = assertEquals(emptyList<Pair<String, String>>(), AutoLearn.findReplacements(w("ask ray now"), w("ask Ray now")))
    @Test fun rewritten() = assertEquals(emptyList<Pair<String, String>>(),
        AutoLearn.findReplacements(w("can you ask Ray about lunch"), w("never mind I will do it myself later")))
    @Test fun commonWordIgnored() = assertEquals(emptyList<Pair<String, String>>(), AutoLearn.findReplacements(w("meet Sam today"), w("meet the today")))
    /** The 0.3 bug: half-typed words aren't offered, because nothing is compared until typing settles. */
    @Test fun settledEditOnly() = assertEquals(listOf("Ray" to "Rae"), AutoLearn.findReplacements(w("ask Ray about it"), w("ask Rae about it")))
}
