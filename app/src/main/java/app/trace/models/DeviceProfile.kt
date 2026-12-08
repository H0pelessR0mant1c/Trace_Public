package app.trace.models

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.StatFs
import java.io.File

/**
 * What this phone can do, for the game-style Minimum / Recommended check on each model.
 * Read once from the system: total RAM, CPU cores and their top speeds, instruction support,
 * Android version and free storage. Nothing leaves the phone.
 */
data class DeviceProfile(
    val totalRamMb: Int,
    val cores: Int,
    /** Cores within 75% of the fastest core's top speed (big + prime cores). */
    val fastCores: Int,
    val maxGhz: Double,
    /** ARMv8.2 dot product: the cleanup models need it (without it they'd crash, not just run slowly). */
    val dotProd: Boolean,
    val i8mm: Boolean,
    val sdk: Int,
    val arm64: Boolean,
    val freeStorageMb: Long,
    val soc: String,
) {
    /** Threads for speech and cleanup: the fast cores (2–4). Slow cores would hold a pass back. */
    val inferenceThreads: Int get() = fastCores.coerceIn(2, 4)

    val summary: String get() = buildString {
        append("${"%.0f".format(totalRamMb / 1024.0)} GB RAM · $cores cores ($fastCores fast")
        if (maxGhz >= 0.3) append(", up to ${"%.1f".format(maxGhz)} GHz")
        append(") · ")
        append(if (dotProd) "dot product ✓" else "no dot product")
        append(" · Android ${Build.VERSION.RELEASE}")
        if (soc.isNotBlank()) append(" · $soc")
    }

    companion object {
        @Volatile private var cached: DeviceProfile? = null

        fun get(c: Context): DeviceProfile = cached ?: read(c).also { cached = it }

        private fun read(c: Context): DeviceProfile {
            val mi = ActivityManager.MemoryInfo().also { c.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
            val freqs = (0 until 64).mapNotNull { i ->
                runCatching { File("/sys/devices/system/cpu/cpu$i/cpufreq/cpuinfo_max_freq").readText().trim().toLong() }.getOrNull()
            }
            val cores = Runtime.getRuntime().availableProcessors()
            val max = freqs.maxOrNull() ?: 0L
            val fast = if (freqs.isEmpty()) minOf(cores, 4) else freqs.count { it >= max * 0.75 }
            val features = runCatching { File("/proc/cpuinfo").readLines().firstOrNull { it.startsWith("Features") }.orEmpty() }.getOrDefault("")
            val free = runCatching { StatFs(c.filesDir.path).availableBytes / (1 shl 20) }.getOrDefault(0L)
            val soc = if (Build.VERSION.SDK_INT >= 31) "${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}".trim() else Build.HARDWARE
            return DeviceProfile(
                totalRamMb = (mi.totalMem / (1 shl 20)).toInt(),
                cores = cores, fastCores = fast, maxGhz = max / 1_000_000.0,
                dotProd = " asimddp" in "$features " || Build.SUPPORTED_ABIS.firstOrNull() == "x86_64",
                i8mm = " i8mm" in "$features ",
                sdk = Build.VERSION.SDK_INT, arm64 = Build.SUPPORTED_64_BIT_ABIS.isNotEmpty(),
                freeStorageMb = free, soc = soc,
            )
        }
    }
}

/** Minimum / Recommended per model, like a game's system requirements. */
data class Requirements(
    val minRamGb: Int, val recRamGb: Int,
    val minFastCores: Int, val recFastCores: Int,
    val recGhz: Double = 0.0,
    val needsDotProd: Boolean = false,
)

enum class Fit(val label: String) { RECOMMENDED("Recommended for this phone"), MINIMUM("Runs here, may be slow"), UNSUPPORTED("Not supported on this phone") }

data class FitResult(val fit: Fit, val reasons: List<String>)

object Compatibility {
    fun requirements(m: CatalogModel): Requirements = when (m.id) {
        "moonshine-small" -> Requirements(3, 4, 2, 4)
        "moonshine-medium" -> Requirements(4, 6, 2, 4)
        "parakeet-tdt-v2", "parakeet-tdt-v3" -> Requirements(6, 8, 4, 4, recGhz = 2.8)
        "qwen3-0.6b", "trace-punct-0.6b" -> Requirements(6, 8, 2, 4, needsDotProd = true)
        "gemma3-1b", "qwen3-1.7b" -> Requirements(8, 12, 4, 4, recGhz = 2.8, needsDotProd = true)
        else -> Requirements(2, 3, 1, 2)  // test model
    }

    fun check(m: CatalogModel, d: DeviceProfile, installed: Boolean): FitResult {
        val r = requirements(m)
        val ramGb = d.totalRamMb / 1024.0 + 0.75  // "8 GB" phones report 7.3–7.7 GB (memory reserved by the system)
        val hard = ArrayList<String>(); val soft = ArrayList<String>()
        if (!d.arm64) hard += "needs a 64-bit phone"
        if (r.needsDotProd && !d.dotProd) hard += "needs a CPU with dot-product instructions (ARMv8.2, about 2019 or newer)"
        if (ramGb < r.minRamGb) hard += "needs ${r.minRamGb} GB RAM (this phone: ${"%.0f".format(d.totalRamMb / 1024.0)} GB)"
        if (!installed && d.freeStorageMb < m.downloadBytes / (1 shl 20) + 300) hard += "needs ${m.downloadBytes / (1 shl 20) + 300} MB free storage"
        if (d.fastCores < r.minFastCores) soft += "only ${d.fastCores} fast core(s); ${r.minFastCores}+ recommended"
        if (ramGb < r.recRamGb) soft += "${r.recRamGb} GB RAM recommended"
        if (d.fastCores < r.recFastCores) soft += "${r.recFastCores} fast cores recommended"
        if (r.recGhz > 0 && d.maxGhz in 0.1..<r.recGhz) soft += "a faster chip (${r.recGhz} GHz+) recommended"
        return when {
            hard.isNotEmpty() -> FitResult(Fit.UNSUPPORTED, hard)
            soft.isNotEmpty() -> FitResult(Fit.MINIMUM, soft.distinct())
            else -> FitResult(Fit.RECOMMENDED, emptyList())
        }
    }

    /** Speed-test verdict from a decode time for a clip of [audioMs]. */
    fun speedVerdict(decodeMs: Long, audioMs: Long): String {
        val rtf = decodeMs.toDouble() / audioMs.coerceAtLeast(1)
        val tenSec = (rtf * 10).let { "%.1f".format(it) }
        return when {
            rtf <= 0.1 -> "Smooth: a 10-second dictation is ready in about $tenSec s."
            rtf <= 0.3 -> "OK: a 10-second dictation takes about $tenSec s after you stop."
            else -> "Slow on this phone: about $tenSec s per 10 seconds of speech. A smaller model will feel better."
        }
    }
}
