package app.trace.service

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Makes crashes visible on the phone itself, without adb. Contains stack traces
 * and Android's exit reasons only — never audio or transcripts.
 */
object CrashReports {
    private fun dir(c: Context) = File(c.noBackupFilesDir, "crash").apply { mkdirs() }

    fun installHandler(context: Context, process: String) {
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching {
                val sw = StringWriter(); e.printStackTrace(PrintWriter(sw))
                File(dir(context), "java-$process.txt").writeText(
                    "${stamp(System.currentTimeMillis())} process=$process thread=${t.name}\n$sw"
                )
            }
            prev?.uncaughtException(t, e)
        }
    }

    fun noteEngineDeath(context: Context) {
        runCatching { File(dir(context), "engine-deaths.txt").appendText("${stamp(System.currentTimeMillis())} engine process died\n") }
    }

    fun clear(context: Context) { dir(context).listFiles()?.forEach { it.delete() } }

    /** Human-readable report of recent crashes and process exits. */
    fun report(context: Context): String = buildString {
        appendLine("Trace crash report · ${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        appendLine("CPU: ${cpuFeatures()}")
        dir(context).listFiles()?.sortedBy { it.name }?.forEach { f ->
            appendLine("--- ${f.name}"); appendLine(f.readText().take(6000))
        }
        if (Build.VERSION.SDK_INT >= 30) {
            val am = context.getSystemService(ActivityManager::class.java)
            val exits = runCatching { am.getHistoricalProcessExitReasons(context.packageName, 0, 16) }.getOrDefault(emptyList())
            // Skip routine exits (app updated, force-stopped, swiped away).
            val routine = setOf(ApplicationExitInfo.REASON_USER_REQUESTED, ApplicationExitInfo.REASON_PACKAGE_UPDATED,
                ApplicationExitInfo.REASON_EXIT_SELF, ApplicationExitInfo.REASON_DEPENDENCY_DIED)
            for (x in exits.filter { it.reason !in routine }) {
                appendLine("--- exit ${stamp(x.timestamp)} ${x.processName} reason=${reasonName(x.reason)} status=${x.status}")
                x.description?.let { appendLine("    $it") }
                if (x.reason == ApplicationExitInfo.REASON_CRASH_NATIVE || x.reason == ApplicationExitInfo.REASON_ANR) {
                    val trace = runCatching { x.traceInputStream?.use { it.readBytes() } }.getOrNull()
                    if (trace != null) appendLine(printableStrings(trace).take(60).joinToString("\n") { "    $it" })
                }
            }
        }
    }

    fun hasCrashes(context: Context): Boolean {
        if (dir(context).listFiles()?.isNotEmpty() == true) return true
        if (Build.VERSION.SDK_INT < 30) return false
        val am = context.getSystemService(ActivityManager::class.java)
        return runCatching {
            am.getHistoricalProcessExitReasons(context.packageName, 0, 4).any {
                it.reason == ApplicationExitInfo.REASON_CRASH || it.reason == ApplicationExitInfo.REASON_CRASH_NATIVE
            }
        }.getOrDefault(false)
    }

    /** Native tombstones are protobuf; the readable parts (signal, frames, symbols) are plain strings. */
    private fun printableStrings(b: ByteArray): List<String> {
        val out = ArrayList<String>()
        val sb = StringBuilder()
        for (byte in b) {
            val c = byte.toInt() and 0xff
            if (c in 0x20..0x7e) sb.append(c.toChar()) else {
                if (sb.length >= 6) out += sb.toString()
                sb.setLength(0)
            }
        }
        return out.distinct().filter { s -> s.any { it.isLetter() } }
    }

    private fun cpuFeatures(): String = runCatching {
        File("/proc/cpuinfo").readLines().firstOrNull { it.startsWith("Features") || it.startsWith("flags") }?.substringAfter(":")?.trim()
            ?.split(" ")?.filter { it.startsWith("sme") || it.startsWith("sve") || it in setOf("i8mm", "bf16", "asimddp", "avx2", "avx512f") }
            ?.joinToString(" ")
    }.getOrNull() ?: "?"

    private fun reasonName(r: Int) = when (r) {
        ApplicationExitInfo.REASON_CRASH -> "JAVA_CRASH"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "NATIVE_CRASH"
        ApplicationExitInfo.REASON_ANR -> "ANR"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "LOW_MEMORY"
        ApplicationExitInfo.REASON_USER_REQUESTED -> "USER_REQUESTED"
        ApplicationExitInfo.REASON_USER_STOPPED -> "USER_STOPPED"
        ApplicationExitInfo.REASON_SIGNALED -> "SIGNALED"
        ApplicationExitInfo.REASON_EXIT_SELF -> "EXIT_SELF"
        ApplicationExitInfo.REASON_OTHER -> "OTHER"
        ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "DEPENDENCY_DIED"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "EXCESSIVE_RESOURCE_USAGE"
        ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "PERMISSION_CHANGE"
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "INIT_FAILURE"
        else -> "code $r"
    }

    private fun stamp(t: Long) = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(t))
}
