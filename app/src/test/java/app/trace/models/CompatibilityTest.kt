package app.trace.models

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CompatibilityTest {
    private fun phone(ramGb: Int, fast: Int, ghz: Double, dot: Boolean) =
        DeviceProfile(ramGb * 1024 - 400, 8, fast, ghz, dot, false, 36, true, 50_000, "test")
    private val flagship = phone(16, 6, 4.6, true)      // recent flagship class
    private val budget = phone(4, 2, 2.2, true)         // 2 big + 6 little, 4 GB
    private val old = phone(3, 4, 1.8, false)           // Cortex-A53-only, no dot product
    private fun m(id: String) = ModelCatalog.byId(id)!!

    @Test fun flagshipRunsEverything() = ModelCatalog.all.filter { it.id != "moonshine-tiny" }.forEach {
        assertEquals(it.id, Fit.RECOMMENDED, Compatibility.check(it, flagship, installed = false).fit)
    }
    @Test fun budgetPhoneGetsMoonshineAtMinimum() = assertEquals(Fit.MINIMUM, Compatibility.check(m("moonshine-medium"), budget, true).fit)
    @Test fun budgetPhoneCantRunParakeet() = assertEquals(Fit.UNSUPPORTED, Compatibility.check(m("parakeet-tdt-v2"), budget, false).fit)
    @Test fun noDotProductBlocksCleanup() {
        val r = Compatibility.check(m("qwen3-0.6b"), old, false)
        assertEquals(Fit.UNSUPPORTED, r.fit)
        assertTrue(r.reasons.joinToString(), r.reasons.any { "dot-product" in it })
    }
    @Test fun eightGbPhoneReportsAsEight() = assertEquals(Fit.RECOMMENDED,
        Compatibility.check(m("parakeet-tdt-v2"), DeviceProfile(7600, 8, 4, 3.2, true, false, 34, true, 50_000, "x"), false).fit)
    @Test fun threadsFollowFastCores() {
        assertEquals(2, budget.inferenceThreads); assertEquals(4, flagship.inferenceThreads)
    }
    @Test fun speedVerdicts() {
        assertTrue(Compatibility.speedVerdict(300, 4600).startsWith("Smooth"))
        assertTrue(Compatibility.speedVerdict(1200, 4600).startsWith("OK"))
        assertTrue(Compatibility.speedVerdict(3000, 4600).startsWith("Slow"))
    }
}
