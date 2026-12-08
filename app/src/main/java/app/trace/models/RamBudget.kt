package app.trace.models

/**
 * Trace's RAM budget (user's rule, Nov 15): target ≤ 1.5 GB for speech + cleanup
 * together, allowed above that only after a clear heads-up, never above 3 GB.
 */
object RamBudget {
    const val BUDGET_MB = 1536
    const val CAP_MB = 3072
    /** The app itself (UI, bubble, buffers) on top of the models, measured ~120–150 MB. */
    const val APP_MB = 150

    enum class Level { WITHIN_BUDGET, OVER_BUDGET, OVER_CAP }

    data class Total(val speechMb: Int, val cleanupMb: Int, val appMb: Int = APP_MB) {
        val totalMb: Int get() = speechMb + cleanupMb + appMb
        val modelsMb: Int get() = speechMb + cleanupMb
        /** The budget and cap apply to the models (speech + cleanup), as agreed. */
        val level: Level get() = when {
            modelsMb > CAP_MB -> Level.OVER_CAP
            modelsMb > BUDGET_MB -> Level.OVER_BUDGET
            else -> Level.WITHIN_BUDGET
        }
    }

    fun total(speech: CatalogModel?, cleanup: CatalogModel?, measured: (String) -> Int? = { null }): Total =
        Total(
            speechMb = speech?.let { measured(it.id) ?: it.ramMb } ?: 0,
            cleanupMb = cleanup?.let { measured(it.id) ?: it.ramMb } ?: 0,
        )

    fun format(mb: Int): String = if (mb >= 1024) "%.2f GB".format(mb / 1024f) else "$mb MB"
}
