package app.trace.engine

import android.app.Service
import android.content.ComponentCallbacks2
import android.content.Intent
import android.os.IBinder
import android.os.RemoteException
import android.os.SystemClock
import android.util.Log
import app.trace.models.ModelCatalog
import app.trace.models.ModelKind
import app.trace.models.ModelStore
import app.trace.service.MemoryProbe
import java.util.concurrent.Executors

/**
 * Runs in the ":engine" process and owns the resident speech model. The main
 * process captures audio and streams it here; text goes back via callback.
 * A native crash here only kills this process: Android restarts it and the app
 * reconnects (see DictationHost).
 */
class EngineService : Service() {

    // Native inference gets a generous stack (Java threads default to ~1 MB).
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(null, r, "trace-engine", 64L shl 20) }
    private var engine: SpeechEngine? = null
    @Volatile private var callback: IEngineCallback? = null
    private var current = 0
    private var lastPartial = ""
    private var bias: List<String> = emptyList()
    private var wantedId: String? = null

    private fun cb(block: IEngineCallback.() -> Unit) {
        val c = callback ?: return
        try { c.block() } catch (e: RemoteException) { Log.w(TAG, "callback failed") }
    }

    private val binder = object : IEngine.Stub() {
        override fun setCallback(cb: IEngineCallback?) { callback = cb; worker.execute { reportState() } }
        override fun load(modelId: String) = worker.execute { doLoad(modelId) }
        override fun start(utterance: Int) = worker.execute {
            val e = engine ?: return@execute
            current = utterance; lastPartial = ""
            e.start()
        }
        override fun feed(utterance: Int, pcm: FloatArray) = worker.execute {
            val e = engine ?: return@execute
            if (utterance != current) { pcm.fill(0f); return@execute }
            e.feed(pcm)
            pcm.fill(0f)  // the binder's copy of the audio is wiped once used
            if (e.streaming) {
                val p = e.partial.value
                if (p != lastPartial) { lastPartial = p; cb { onPartial(utterance, p) } }
            }
        }
        override fun stop(utterance: Int) = worker.execute {
            val e = engine
            if (e == null || utterance != current) { cb { onFinal(utterance, "", 0, 0) }; return@execute }
            val t = SystemClock.elapsedRealtime()
            val text = runCatching { e.stop() }.getOrElse { Log.e(TAG, "stop failed"); "" }
            val ms = SystemClock.elapsedRealtime() - t
            current = 0
            cb { onFinal(utterance, text, ms, MemoryProbe.snapshot().pssMb) }
        }
        override fun cancel(utterance: Int) = worker.execute {
            if (utterance == current) { runCatching { engine?.cancel() }; current = 0 }
        }
        override fun setBiasTerms(terms: MutableList<String>?) = worker.execute {
            bias = terms.orEmpty().toList(); engine?.setBiasTerms(bias)
        }
        override fun selfTest(pcm: FloatArray) = worker.execute {
            val e = engine
            if (e == null) { cb { onSelfTest("", 0, "engine not loaded") }; return@execute }
            try {
                e.start()
                var i = 0
                while (i < pcm.size) { val n = minOf(640, pcm.size - i); e.feed(pcm.copyOfRange(i, i + n)); i += n }
                val t = SystemClock.elapsedRealtime()
                val text = e.stop()
                cb { onSelfTest(text, SystemClock.elapsedRealtime() - t, null) }
            } catch (t: Throwable) {
                cb { onSelfTest("", 0, t.javaClass.simpleName + ": " + t.message) }
            } finally {
                pcm.fill(0f)
            }
        }
    }

    private var state = 0
    private var stateMsg = ""
    private var stateKey = ""
    private fun setState(s: Int, progress: Float, key: String, msg: String) {
        state = s; stateMsg = msg; stateKey = key
        cb { onLoadState(s, progress, key, msg) }
    }
    private fun reportState() = cb { onLoadState(state, 1f, stateKey, stateMsg) }

    private fun doLoad(modelId: String) {
        wantedId = modelId
        val cur = engine
        if (cur != null && cur.modelId == modelId && cur.isLoaded) { reportState(); return }
        val model = ModelCatalog.byId(modelId)
        if (model == null || model.kind != ModelKind.SPEECH) { setState(3, 0f, modelId, "Unknown speech model $modelId"); return }
        try {
            cur?.close(); engine = null
            System.gc()
            setState(1, 0f, modelId, "Preparing ${model.name}")
            val before = MemoryProbe.snapshot()
            val t0 = SystemClock.elapsedRealtime()
            var lastPct = -1
            val dir = ModelStore.ensureReady(this, model) { stage, p ->
                val pct = (p * 100).toInt()
                if (pct != lastPct) { lastPct = pct; cb { onLoadState(1, p, modelId, "$stage ${model.name}") } }
            }
            val t1 = SystemClock.elapsedRealtime()
            setState(1, 1f, modelId, "Loading ${model.name}")
            val e = EngineFactory.create(model, dir,
                app.trace.models.ThermalGuard.threads(this, app.trace.models.DeviceProfile.get(this).inferenceThreads))
            e.load()
            if (bias.isNotEmpty()) e.setBiasTerms(bias)
            val t2 = SystemClock.elapsedRealtime()
            // One silent pass so the first real utterance skips first-run costs.
            e.start(); repeat(10) { e.feed(FloatArray(1600)) }; e.stop()
            engine = e
            val after = MemoryProbe.snapshot()
            val ramMb = (after.pssMb - before.pssMb).coerceAtLeast(1)
            cb { onLoaded(modelId, ramMb, e.streaming) }
            setState(2, 1f, modelId,
                "${model.name} · ORT ${NativeLibs.ORT_VERSION}: verify ${t1 - t0} ms, load ${t2 - t1} ms, " +
                    "warm-up ${SystemClock.elapsedRealtime() - t2} ms · model ≈$ramMb MB (engine process $after)")
        } catch (e: ModelStore.VerificationException) {
            engine = null
            setState(3, 0f, modelId, "${model.name}: ${e.message}. Re-download or re-import it in Settings → Models.")
        } catch (t: Throwable) {
            Log.e(TAG, "load failed: ${t.javaClass.simpleName}")
            engine = null
            setState(3, 0f, modelId, "Could not load ${model.name}: ${t.javaClass.simpleName}: ${t.message}")
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // Only under severe pressure: free the speech model (it reloads on next use).
        @Suppress("DEPRECATION")
        if (level >= ComponentCallbacks2.TRIM_MEMORY_COMPLETE) worker.execute {
            if (current == 0) { engine?.close(); engine = null; setState(0, 0f, stateKey, "Unloaded to free memory") }
        }
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onDestroy() {
        worker.execute { engine?.close(); engine = null }
        worker.shutdown()
        super.onDestroy()
    }

    companion object { private const val TAG = "EngineService" }
}
