package app.trace.service

import android.os.Debug
import java.io.File

data class MemorySnapshot(val pssMb: Int, val rssMb: Int, val nativeHeapMb: Int) {
    override fun toString() = "PSS ${pssMb} MB · RSS ${rssMb} MB · native heap ${nativeHeapMb} MB"
}

object MemoryProbe {
    fun snapshot(): MemorySnapshot {
        val mi = Debug.MemoryInfo()
        Debug.getMemoryInfo(mi)
        val rssKb = runCatching {
            File("/proc/self/status").readLines().first { it.startsWith("VmRSS") }
                .split(Regex("\\s+"))[1].toInt()
        }.getOrDefault(0)
        return MemorySnapshot(
            pssMb = mi.totalPss / 1024,
            rssMb = rssKb / 1024,
            nativeHeapMb = (Debug.getNativeHeapAllocatedSize() / (1024 * 1024)).toInt(),
        )
    }
}
