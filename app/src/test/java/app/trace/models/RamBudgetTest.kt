package app.trace.models

import org.junit.Assert.assertEquals
import org.junit.Test

class RamBudgetTest {
    private fun m(id: String) = ModelCatalog.byId(id)!!

    @Test fun defaultComboIsWithinBudget() {
        val t = RamBudget.total(m("moonshine-medium"), null)
        assertEquals(645, t.speechMb); assertEquals(RamBudget.Level.WITHIN_BUDGET, t.level)
    }

    @Test fun mediumPlusLightCleanupFits() =
        assertEquals(RamBudget.Level.WITHIN_BUDGET, RamBudget.total(m("moonshine-medium"), m("qwen3-0.6b")).level)

    @Test fun parakeetPlusQwen17NeedsHeadsUp() =
        assertEquals(RamBudget.Level.OVER_BUDGET, RamBudget.total(m("parakeet-tdt-v2"), m("qwen3-1.7b")).level)

    @Test fun measuredValuesReplaceEstimates() {
        val t = RamBudget.total(m("parakeet-tdt-v2"), m("qwen3-1.7b")) { id -> if (id == "parakeet-tdt-v2") 700 else 1000 }
        assertEquals(1700, t.modelsMb)
    }

    @Test fun capIsEnforced() {
        val t = RamBudget.Total(2000, 1200)
        assertEquals(RamBudget.Level.OVER_CAP, t.level)
    }

    @Test fun everyCatalogComboIsUnderTheCap() {
        for (s in ModelCatalog.speech) for (c in ModelCatalog.cleanup + listOf(null))
            assert(RamBudget.total(s, c).level != RamBudget.Level.OVER_CAP) { "${s.id}+${c?.id} over cap" }
    }

    @Test fun format() { assertEquals("645 MB", RamBudget.format(645)); assertEquals("1.50 GB", RamBudget.format(1536)) }
}
