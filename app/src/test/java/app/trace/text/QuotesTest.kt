package app.trace.text

import org.junit.Assert.assertEquals
import org.junit.Test

class QuotesTest {
    private fun q(s: String) = Quotes.apply(s)

    // ---- direct speech gets quotes
    @Test fun commaAfterGoes() = assertEquals("And then she goes, \"I'm not paying for that.\"", q("And then she goes, I'm not paying for that."))
    @Test fun commaAfterSaid() = assertEquals("So my boss said, \"We need the report by Friday, no excuses.\"", q("So my boss said, we need the report by Friday, no excuses."))
    @Test fun toldMeImperative() = assertEquals("He told me, \"Don't worry about it, I've got it covered.\"", q("He told me, don't worry about it, I've got it covered."))
    @Test fun textedQuestion() = assertEquals("She texted me, \"Can you pick up milk on the way home?\"", q("She texted me, can you pick up milk on the way home?"))
    @Test fun wasLike() = assertEquals("Rae was like, \"That's the worst idea I've ever heard.\"", q("Rae was like, that's the worst idea I've ever heard."))
    @Test fun askedInvertedQuestion() = assertEquals("I asked him, \"What time does the game start?\"", q("I asked him what time does the game start."))
    @Test fun askedYesNoQuestion() = assertEquals("My mom asked, \"Are you coming home for dinner?\"", q("My mom asked are you coming home for dinner"))
    @Test fun goesWithoutComma() = assertEquals("And he goes, \"I'm not doing that again.\"", q("And he goes I'm not doing that again."))
    @Test fun oneWordReply() = assertEquals("So I said, \"Okay.\"", q("So I said, okay."))
    @Test fun spokenQuoteMarks() = assertEquals("He said, \"We ship Friday.\"", q("He said quote we ship Friday end quote."))
    @Test fun spokenQuoteAfterVerb() = assertEquals("The sign says, \"No parking after six.\"", q("The sign says quote no parking after six."))
    @Test fun quoteInsideLongerText() = assertEquals(
        "We talked for a bit. Then she said, \"I'll handle it.\" After that we left.",
        q("We talked for a bit. Then she said, I'll handle it. After that we left."))

    // ---- reported speech and look-alikes are left alone
    @Test fun reportedSpeech() = assertEquals("He said he'd be about twenty minutes late.", q("He said he'd be about twenty minutes late."))
    @Test fun reportedWithFirstPerson() = assertEquals("He told me I could borrow his car tomorrow.", q("He told me I could borrow his car tomorrow."))
    @Test fun embeddedQuestion() = assertEquals("I asked him what time it starts.", q("I asked him what time it starts."))
    @Test fun askIf() = assertEquals("Ask Rae if she wants to get lunch tomorrow.", q("Ask Rae if she wants to get lunch tomorrow."))
    @Test fun tellRei() = assertEquals("Tell Rae I said thanks for the help yesterday.", q("Tell Rae I said thanks for the help yesterday."))
    @Test fun saidHowever() = assertEquals("She said, however, that it was fine.", q("She said, however, that it was fine."))
    @Test fun quoteAsNoun() = assertEquals("The quote from the vendor was too high.", q("The quote from the vendor was too high."))
    @Test fun wentComma() = assertEquals("We went, I think, around noon.", q("We went, I think, around noon."))
    @Test fun letsGo() = assertEquals("Let's go, I'm ready.", q("Let's go, I'm ready."))
    @Test fun alreadyQuoted() = assertEquals("She said, \"I'm here.\"", q("She said, \"I'm here.\""))

    // ---- quotes added by the cleanup model
    @Test fun keepsGoodModelQuotes() = assertEquals("And then she goes, \"I'm not paying for that.\"",
        Quotes.sanitize("and then she goes i'm not paying for that", "And then she goes, \"I'm not paying for that.\""))
    @Test fun removesBadModelQuotes() = assertEquals("Ask Rae if she wants to get lunch tomorrow.",
        Quotes.sanitize("Ask Rae if she wants to get lunch tomorrow.", "Ask Rae, \"if she wants to get lunch tomorrow.\""))
}
