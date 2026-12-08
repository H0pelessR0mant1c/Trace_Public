package app.trace.text

import org.junit.Assert.assertEquals
import org.junit.Test

class CleanupTest {
    private fun c(s: String) = Cleanup.apply(s)

    @Test fun removesFillers() {
        assertEquals("So I think we should go.", c("Um, so I think, uh, we should go."))
        assertEquals("Let's meet at noon.", c("Uh let's meet at noon."))
        assertEquals("It's fine, honestly.", c("It's fine, you know, honestly."))
    }

    @Test fun keepsWordsThatLookLikeFillers() {
        assertEquals("Do you know where it is?", c("Do you know where it is?"))
        assertEquals("The trial period ends Friday.", c("The trial period ends Friday."))
    }

    @Test fun spokenPunctuationAtEndAndLines() {
        assertEquals("Hello there.\nHow are you?", c("hello there period new line how are you question mark"))
        assertEquals("Thanks!", c("thanks exclamation point"))
    }

    @Test fun newParagraph() {
        assertEquals("First part.\n\nSecond part.", c("First part. New paragraph. Second part."))
    }

    @Test fun scratchThat() {
        assertEquals("Let's meet Monday.", c("Let's meet Monday. Actually make it Tuesday, scratch that."))
        assertEquals("Hi Sam.", c("Hi Sam. I'll call tomorrow scratch that"))
    }

    @Test fun repeatedWords() {
        assertEquals("I think the plan works.", c("I I think the the plan works."))
    }

    @Test fun numberedList() {
        assertEquals("Shopping:\n1. Milk\n2. Eggs\n3. Bread", c("Shopping: number one milk, number two eggs, number three bread"))
    }

    @Test fun contextCapitalisation() {
        assertEquals("And then we left.", Cleanup.fitToContext("And then we left.", ""))
        assertEquals("and then we left.", Cleanup.fitToContext("And then we left.", "We ate dinner"))
        assertEquals("Sarah called.", Cleanup.fitToContext("Sarah called.", "Guess what"))
        assertEquals("The end.", Cleanup.fitToContext("the end.", "It works. "))
    }
}
