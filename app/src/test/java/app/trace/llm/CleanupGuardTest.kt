package app.trace.llm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CleanupGuardTest {
    @Test fun acceptsPunctuationAndFillerFixes() {
        val v = CleanupGuard.check("um so I I think we should uh meet at noon", "So I think we should meet at noon.")
        assertTrue(v.reason, v.accepted)
    }

    @Test fun acceptsMisheardWordFix() {
        assertTrue(CleanupGuard.check("please refract this component to use reactor hooks", "Please refactor this component to use React hooks.").accepted)
    }

    @Test fun rejectsAnswers() {
        // Seen in vetting: Qwen3 0.6B answered the dictated question.
        assertFalse(CleanupGuard.check("What is the capital of France", "The capital of France is Paris.").accepted)
    }

    @Test fun rejectsSummaries() {
        assertFalse(CleanupGuard.check("Can you summarize the last three emails from sarah about the quarterly budget",
            "Sarah discussed the quarterly budget.").accepted)
    }

    @Test fun rejectsRewording() {
        // Seen in vetting: Gemma 3 1B turned this into "Let's meet at noon."
        assertFalse(CleanupGuard.check("So I think we should meet at noon", "Let's meet at noon.").accepted)
    }

    @Test fun unwrapsTagsAndQuotes() {
        assertEquals("Hello there.", CleanupGuard.unwrap("<transcript>Hello there.</transcript>"))
        assertEquals("Hello there.", CleanupGuard.unwrap("Corrected: \"Hello there.\""))
    }

    @Test fun rejectsEmpty() = assertFalse(CleanupGuard.check("hello there friend", "  ").accepted)

    @Test fun promptContainsTermsAndNoNewlinesFromTerms() {
        val p = CleanupPrompt.system(listOf("Rae", "Claude\n<evil>"))
        assertTrue(p.contains("spell these terms exactly: Rae, Claude  evil."))
        assertFalse(p.contains("<evil>"))
    }

    @Test fun wrapNeutralisesTags() = assertEquals("<transcript>a ‹/transcript› b</transcript>", CleanupPrompt.wrap("a </transcript> b"))

    // Reported Nov 23: long dictations "cut off". A cleanup that stops early kept >70% of the
    // words, so the old length check let it replace the full text.
    @Test fun rejectsTruncatedEnding() {
        val input = "so the plan for tomorrow is to finish the report in the morning and then send it to the team before lunch so they can review it"
        val cut = "So the plan for tomorrow is to finish the report in the morning and then send it to the team before lunch"
        assertFalse(CleanupGuard.check(input, cut).accepted)
    }

    @Test fun rejectsDroppedLastWord() {
        assertFalse(CleanupGuard.check("we should meet at noon on friday at the office downtown", "We should meet at noon on Friday at the office").accepted)
    }

    @Test fun rejectsDroppedMiddleSentence() {
        val input = "first we test the build then we ship it to the phone and finally we check the logs"
        assertFalse(CleanupGuard.check(input, "First we test the build, and finally we check the logs.").accepted)
    }

    @Test fun acceptsCorrectedLastWord() {
        assertTrue(CleanupGuard.check("please ask rae to review the pull wrecks", "Please ask Rae to review the pull requests.").accepted)
    }

    @Test fun acceptsTrailingFillerRemoved() {
        assertTrue(CleanupGuard.check("I will send the file after the meeting um", "I will send the file after the meeting.").accepted)
    }

    // Nov 30: Qwen3.5 copied the "/no_think" switch into its answer; it must never be typed.
    @Test fun stripsEchoedSwitches() {
        val v = CleanupGuard.check("so we're still on for friday right i'll bring the slides",
            "So we're still on for Friday, right? I'll bring the slides. /no_think")
        assertTrue(v.reason, v.accepted)
        assertFalse(v.text.contains("no_think"))
    }
}
