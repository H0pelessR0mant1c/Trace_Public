package app.trace.text

import org.junit.Assert.assertEquals
import org.junit.Test

class PunctuationTest {
    private fun p(s: String) = Punctuation.apply(s)
    @Test fun labelColon() = assertEquals("Note to self: call the dentist.", p("Note to self, call the dentist."))
    @Test fun quickQuestion() = assertEquals("Quick question: do you know where the keys are?", p("Quick question. Do you know where the keys are?"))
    @Test fun reminder() = assertEquals("Reminder: the trash goes out Tuesday.", p("Reminder, the trash goes out Tuesday."))
    @Test fun labelKeepsI() = assertEquals("Quick question: I need the keys.", p("Quick question. I need the keys."))
    @Test fun exclamation() = assertEquals("Happy birthday! I hope you have a great day.", p("Happy birthday. I hope you have a great day."))
    @Test fun noWay() = assertEquals("No way! I can't believe it.", p("No way, I can't believe it."))
    @Test fun timeDot() = assertEquals("My flight leaves at 6:15 in the morning.", p("My flight leaves at 6.15 in the morning."))
    @Test fun dollarSpace() = assertEquals("It was about \$45 last year.", p("It was about\$45 last year."))
    @Test fun trayVersion() = assertEquals("This is dictated on Trace 0.5, so it works.", p("This is dictated on tray 0.5, so it works."))
    @Test fun trayDictated() = assertEquals("I dictated this with Trace.", p("I dictated this with tray."))
    @Test fun trayStays() = assertEquals("Put the ice cube tray in the freezer.", p("Put the ice cube tray in the freezer."))
    @Test fun becauseLong() = assertEquals("I'm going to use it a lot more and add whatever feedback I have to the list for the next version and ship it, because it works well.",
        p("I'm going to use it a lot more and add whatever feedback I have to the list for the next version and ship it. Because it works well."))
    @Test fun dollarKeeps() = assertEquals("It costs \$45.", p("It costs \$45."))
    @Test fun priceStays() = assertEquals("It costs 6.15 dollars.", p("It costs 6.15 dollars."))
    @Test fun clauseComma() = assertEquals("Let me know if you have any questions, and we can set up a call.", p("Let me know if you have any questions and we can set up a call."))
    @Test fun butComma() = assertEquals("I tried calling the landlord, but nobody picked up.", p("I tried calling the landlord but nobody picked up."))
    @Test fun listStays() = assertEquals("We need eggs, milk and bread.", p("We need eggs, milk and bread."))
    @Test fun shortStays() = assertEquals("Rae and I are going.", p("Rae and I are going."))
    @Test fun objectStays() = assertEquals("I want to thank Rae and you.", p("I want to thank Rae and you."))
    @Test fun youAndI() = assertEquals("I think it's between you and I really.", p("I think it's between you and I really."))

    @Test fun joinsButAfterPause() = assertEquals("We want to improve the product, but at the same time, we need customers.",
        p("We want to improve the product. But at the same time, we need customers."))
    @Test fun keepsLongSentenceBreak() {
        val s = "We spent the whole quarter rebuilding the onboarding flow for new customers in every single region we serve. But it paid off."
        assertEquals(s, p(s))
    }
    @Test fun keepsQuestionBreak() = assertEquals("Are you coming? But only if you want to.", p("Are you coming? But only if you want to."))
}
