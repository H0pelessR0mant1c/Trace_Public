package app.trace

import android.app.Application
import android.content.ComponentCallbacks2
import app.trace.llm.LlmClient
import app.trace.models.ModelStore
import app.trace.service.CrashReports
import app.trace.service.DictationHost

class TraceApp : Application() {
    override fun onCreate() {
        super.onCreate()
        val process = getProcessName().substringAfter(':', "main")
        CrashReports.installHandler(this, process)
        if (process == "main") {
            DictationHost.init(this)
            runCatching { app.trace.ui.IconSwitcher.ensureLauncherEntry(this) }
            LlmClient.init(this)
            Thread({
                // Warm the dictionary/snippet cache (opens the encrypted database, migrating
                // an older plaintext one), remove leftovers from older versions.
                app.trace.data.TraceData.get(this)
                ModelStore.cleanupLegacy(this)
                runCatching { app.trace.models.ModelVerifyJob.schedule(this) }
                // The per-app insertion log used to be plaintext; it now lives in the encrypted store.
                deleteSharedPreferences("insertion_log")
            }, "trace-init").start()
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // Memory pressure: the optional cleanup model goes first (its own process
        // also unloads itself). The speech model only goes under severe pressure.
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW && getProcessName().indexOf(':') < 0) LlmClient.onTrimMemory()
    }
}
