package app.trace.text

import app.trace.data.PhoneticMatcher
import org.junit.Assert.assertEquals
import org.junit.Test

class PhoneticMatcherTest {
    private val m = PhoneticMatcher(listOf(
        PhoneticMatcher.Entry("Claude", listOf("clod", "cloud"), ""),
        PhoneticMatcher.Entry("Kubernetes", emptyList(), ""),
        PhoneticMatcher.Entry("Wei Zhang", emptyList(), ""),
        PhoneticMatcher.Entry("Obsidian", emptyList(), ""),
    ))

    @Test fun soundsLike() = assertEquals("Ask Claude about it.", m.apply("Ask clod about it."))
    @Test fun nearSpelling() = assertEquals("Deploy it on Kubernetes.", m.apply("Deploy it on kubernetis."))
    @Test fun multiWord() = assertEquals("Email Wei Zhang today.", m.apply("Email way zhang today."))
    @Test fun fixesCase() = assertEquals("Open Obsidian.", m.apply("Open obsidian."))
    @Test fun leavesCommonWordsAlone() = assertEquals("The weather is cold and the cloud is grey.".replace("cloud", "Claude"),
        m.apply("The weather is cold and the cloud is grey."))
    @Test fun noFalsePositive() = assertEquals("I closed the door.", m.apply("I closed the door."))

    // The real-world case: Moonshine hears the name "Rae" as "Ray".
    private val rae = PhoneticMatcher(listOf(PhoneticMatcher.Entry("Rae", listOf("Ray"), "")))
    @Test fun raeFromRay() = assertEquals("Ask Rae if she's free.", rae.apply("Ask Ray if she's free."))
    @Test fun raeLowercase() = assertEquals("I told Rae about it.", rae.apply("I told ray about it."))
    @Test fun raeAlreadyRight() = assertEquals("Rae said yes.", rae.apply("Rae said yes."))
    // Without a "sounds like" entry, short words are NOT rewritten by sound alone
    // (Mei/May/my share the same phonetic code).
    private val raeBare = PhoneticMatcher(listOf(PhoneticMatcher.Entry("Mei", emptyList(), "")))
    @Test fun shortWordNeedsSoundsLike() = assertEquals("Ask May.", raeBare.apply("Ask May."))
}
