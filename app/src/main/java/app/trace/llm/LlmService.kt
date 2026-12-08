package app.trace.llm

import android.app.Service
import android.content.ComponentCallbacks2
import android.content.Intent
import android.os.IBinder
import android.os.RemoteException
import android.util.Log
import app.trace.models.ModelCatalog
import app.trace.models.ModelKind
import app.trace.models.ModelStore
import app.trace.service.MemoryProbe
import java.io.File
import java.util.concurrent.Executors

/**
 * Hosts the optional cleanup model in its own ":llm" process: if it misbehaves or
 * Android needs memory, only this process is affected, and unloading returns
 * all of its memory to the system.
 */
class LlmService : Service() {
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(null, r, "trace-llm", 64L shl 20) }
    @Volatile private var callback: ILlmCallback? = null
    private var loadedId: String? = null

    private fun cb(block: ILlmCallback.() -> Unit) {
        val c = callback ?: return
        try { c.block() } catch (_: RemoteException) {}
    }

    private val binder = object : ILlm.Stub() {
        override fun setCallback(cb: ILlmCallback?) { callback = cb }
        override fun load(modelId: String) = worker.execute { doLoad(modelId) }
        override fun unload() = worker.execute { doUnload("Unloaded") }
        override fun clean(requestId: Int, systemPrompt: String, text: String, maxTokens: Int, timeoutMs: Long) = worker.execute {
            if (loadedId == null) { cb { onResult(requestId, "", longArrayOf(0, 0, 0, 0, 0)) }; return@execute }
            val stats = LongArray(6)
            val out = runCatching { NativeLlm.nativeComplete(systemPrompt, text, maxTokens.coerceIn(8, 512), timeoutMs, stats) }.getOrDefault("")
            cb { onResult(requestId, out, stats) }
        }
    }

    private fun doLoad(modelId: String) {
        if (loadedId == modelId) { cb { onState(2, modelId, "ready", 0) }; return }
        val m = ModelCatalog.byId(modelId)
        if (m == null || m.kind != ModelKind.CLEANUP) { cb { onState(3, modelId, "unknown cleanup model", 0) }; return }
        try {
            cb { onState(1, modelId, "Verifying ${m.name}", 0) }
            NativeLlm.nativeUnload(); loadedId = null
            val before = MemoryProbe.snapshot().pssMb
            val dir = ModelStore.ensureReady(this, m)
            cb { onState(1, modelId, "Loading ${m.name}", 0) }
            // Fast cores only: on 2-big + 6-little chips, four threads would wait on the little ones.
            val threads = app.trace.models.ThermalGuard.threads(this, app.trace.models.DeviceProfile.get(this).inferenceThreads)
            val err = NativeLlm.nativeLoad(File(dir, m.files.first().name).path, CONTEXT, threads, m.commaBias)
            if (err.isNotEmpty()) { cb { onState(3, modelId, err, 0) }; return }
            // Touch the weights once so RAM is measured honestly and the first dictation isn't slow.
            NativeLlm.nativeComplete(CleanupPrompt.system(emptyList()), CleanupPrompt.wrap("hello there"), 8, 30_000, LongArray(5))
            loadedId = modelId
            val ram = (MemoryProbe.snapshot().pssMb - before).coerceAtLeast(1)
            cb { onState(2, modelId, "${m.name} ready", ram) }
        } catch (e: ModelStore.VerificationException) {
            cb { onState(3, modelId, "${m.name}: ${e.message}", 0) }
        } catch (t: Throwable) {
            Log.e(TAG, "load failed: ${t.javaClass.simpleName}")
            cb { onState(3, modelId, "Could not load ${m.name}: ${t.javaClass.simpleName}", 0) }
        }
    }

    private fun doUnload(reason: String) {
        runCatching { NativeLlm.nativeUnload() }
        val id = loadedId; loadedId = null
        if (id != null) cb { onState(0, id, reason, 0) }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // Android is running low: give the cleanup model's memory back first.
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) worker.execute { doUnload("Unloaded to free memory") }
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onDestroy() {
        worker.execute { runCatching { NativeLlm.nativeUnload() } }
        worker.shutdown()
        super.onDestroy()
    }

    companion object { private const val TAG = "LlmService" }
}

/** Prompt (~400 tokens incl. quote examples) + dictation + answer. 512 left long dictations uncleaned. */
private const val CONTEXT = 1024
