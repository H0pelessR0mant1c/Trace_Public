package app.trace.service

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import app.trace.Settings
import app.trace.audio.AudioCapture
import app.trace.audio.AudioSource
import app.trace.audio.ClipSource
import app.trace.engine.EngineService
import app.trace.engine.IEngine
import app.trace.engine.IEngineCallback
import app.trace.models.ModelCatalog
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

sealed interface DictationState {
    data object Unloaded : DictationState
    data class Loading(val progress: Float, val modelId: String, val message: String) : DictationState
    data object Ready : DictationState
    data object Listening : DictationState
    data object Processing : DictationState
    data class Error(val message: String) : DictationState
}

data class UtteranceResult(
    val text: String,
    /** Who started this utterance: "bubble", "ime" or "app". */
    val owner: String,
    val modelId: String,
    /** Wall time from the user's release/stop tap to final text. */
    val releaseToTextMs: Long,
    /** Of which: the engine's final flush/decode. */
    val finalDecodeMs: Long,
    val audioMs: Long,
    val enginePssMb: Int,
    val appPssMb: Int,
)

/**
 * Main-process side of dictation. Owns the microphone and talks to the speech
 * engine in the separate ":engine" process. If that process dies (e.g. a native
 * crash), Android restarts it, we reconnect and reload, and the rest of the app
 * keeps running. If dictation starts while the model is still loading, audio is
 * held in RAM and fed in as soon as it is ready, so no words are lost.
 */
object DictationHost {
    private const val TAG = "DictationHost"
    private const val MAX_BUFFERED_SAMPLES = 16_000 * 180  // 3 min held while the model loads
    private lateinit var appContext: Context
    private val main = Handler(Looper.getMainLooper())

    @Volatile private var engine: IEngine? = null
    @Volatile private var engineReady = false
    private var bindRequested = false
    @Volatile private var wantedModel: String = "moonshine-medium"
    @Volatile private var loadedModel: String = ""

    private var capture: AudioSource? = null
    @Volatile private var utterance = 0
    @Volatile private var samples = 0L
    private var tRelease = 0L
    private var audioMsAtStop = 0L
    @Volatile var owner = "app"
        private set

    // Audio captured before the engine was ready (utterance id -> chunks).
    private val bufferLock = Any()
    private var bufferingFor = 0
    private val buffered = ArrayList<FloatArray>()
    private var bufferedSamples = 0

    private val _state = MutableStateFlow<DictationState>(DictationState.Unloaded)
    val state: StateFlow<DictationState> = _state.asStateFlow()
    private val _level = MutableStateFlow(0f)
    val level: StateFlow<Float> = _level.asStateFlow()
    private val _partial = MutableStateFlow("")
    val partial: StateFlow<String> = _partial.asStateFlow()
    private val _last = MutableStateFlow<UtteranceResult?>(null)
    val lastResult: StateFlow<UtteranceResult?> = _last.asStateFlow()
    private val _loadInfo = MutableStateFlow("")
    val loadInfo: StateFlow<String> = _loadInfo.asStateFlow()
    private val _engineCrashes = MutableStateFlow(0)
    val engineCrashes: StateFlow<Int> = _engineCrashes.asStateFlow()
    /** False for engines that transcribe on release (no live text while speaking). */
    private val _streaming = MutableStateFlow(true)
    val streaming: StateFlow<Boolean> = _streaming.asStateFlow()

    private val resultListeners = CopyOnWriteArrayList<(UtteranceResult) -> Unit>()
    fun addResultListener(l: (UtteranceResult) -> Unit) { resultListeners += l }
    fun removeResultListener(l: (UtteranceResult) -> Unit) { resultListeners -= l }

    @Volatile private var selfTestCallback: ((String, Long, String?) -> Unit)? = null

    fun init(context: Context) { appContext = context.applicationContext }

    val currentModelId: String get() = loadedModel.ifEmpty { wantedModel }

    // ---------------------------------------------------------------- engine link

    private val callback = object : IEngineCallback.Stub() {
        override fun onLoadState(state: Int, progress: Float, key: String?, message: String?) {
            val id = key.orEmpty()
            engineReady = state == 2
            when (state) {
                1 -> if (!isBusy()) _state.value = DictationState.Loading(progress, id, message.orEmpty())
                2 -> {
                    loadedModel = id
                    _loadInfo.value = message.orEmpty()
                    flushBuffered()
                    if (!isBusy()) _state.value = DictationState.Ready
                }
                3 -> { _loadInfo.value = message.orEmpty(); if (!isBusy()) _state.value = DictationState.Error(message.orEmpty()) }
                else -> engine?.load(wantedModel)
            }
        }
        override fun onLoaded(modelId: String?, ramMb: Int, streaming: Boolean) {
            if (modelId.isNullOrEmpty()) return
            _streaming.value = streaming
            if (ramMb > 0) Settings.setMeasuredRam(appContext, modelId, ramMb)
        }
        override fun onPartial(u: Int, text: String?) { if (u == utterance) _partial.value = text.orEmpty() }
        override fun onFinal(u: Int, text: String?, decodeMs: Long, enginePssMb: Int) {
            // A late final (after the timeout said "no result") is still delivered, as long as no
            // newer dictation has started: losing words silently is worse than them arriving late.
            if (u != utterance) return
            if (_state.value !is DictationState.Processing && timedOutUtterance != u) return
            timedOutUtterance = -1
            main.removeCallbacks(finalTimeout)
            val r = UtteranceResult(
                text = text.orEmpty().trim(), owner = owner, modelId = loadedModel,
                releaseToTextMs = SystemClock.elapsedRealtime() - tRelease, finalDecodeMs = decodeMs,
                audioMs = audioMsAtStop, enginePssMb = enginePssMb, appPssMb = MemoryProbe.snapshot().pssMb,
            )
            _partial.value = r.text
            _last.value = r
            _state.value = DictationState.Ready
            main.post { resultListeners.forEach { runCatching { it(r) }.onFailure { e -> Log.e(TAG, "listener failed: ${e.javaClass.simpleName}") } } }
        }
        override fun onSelfTest(text: String?, decodeMs: Long, error: String?) {
            val cb = selfTestCallback; selfTestCallback = null
            main.post { cb?.invoke(text.orEmpty(), decodeMs, error) }
        }
    }

    private fun isBusy() = _state.value is DictationState.Listening || _state.value is DictationState.Processing

    private val deathRecipient = IBinder.DeathRecipient { main.post { onEngineDied() } }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder) {
            val e = IEngine.Stub.asInterface(service)
            runCatching { service.linkToDeath(deathRecipient, 0) }
            engine = e
            e.setCallback(callback)
            if (biasTerms.isNotEmpty()) e.setBiasTerms(biasTerms)
            e.load(wantedModel)
        }
        override fun onServiceDisconnected(name: ComponentName?) = onEngineDied()
    }

    private fun onEngineDied() {
        if (engine == null) return
        engine = null
        engineReady = false
        _engineCrashes.value++
        Log.e(TAG, "Speech engine process died; Android will restart it")
        capture?.stop(); capture = null
        utterance++
        clearBuffer()
        _level.value = 0f
        _state.value = DictationState.Error("Speech engine stopped unexpectedly — restarting…")
        CrashReports.noteEngineDeath(appContext)
    }

    /** Binds to the engine process (idempotent) and loads the selected model. */
    fun connect() {
        wantedModel = Settings.speechModel(appContext).id
        if (!bindRequested) {
            bindRequested = appContext.bindService(
                Intent(appContext, EngineService::class.java), connection,
                Context.BIND_AUTO_CREATE or Context.BIND_IMPORTANT,
            )
            if (!bindRequested) _state.value = DictationState.Error("Could not start the speech engine")
        } else {
            engine?.load(wantedModel)
        }
    }

    fun ensureLoaded(modelId: String) {
        wantedModel = modelId
        val e = engine
        if (e == null) connect() else e.load(modelId)
    }

    @Volatile private var biasTerms: List<String> = emptyList()
    fun setBiasTerms(terms: List<String>) { biasTerms = terms; runCatching { engine?.setBiasTerms(terms) } }

    // ---------------------------------------------------------------- dictation

    val isListening get() = _state.value is DictationState.Listening

    /**
     * Starts listening. Works while the model is still loading (audio is held and
     * fed in when it's ready). Returns false only if the engine is in an error state,
     * busy, or the microphone can't be opened.
     */
    fun startListening(owner: String = "app", injected: FloatArray? = null): Boolean {
        val s = _state.value
        if (s is DictationState.Listening) return true
        if (s is DictationState.Processing) return false
        if (s is DictationState.Error && engine != null && !engineReady) return false
        this.owner = owner
        if (engine == null) connect()
        val u = ++utterance
        samples = 0
        val ready = engineReady && engine != null
        synchronized(bufferLock) {
            clearBufferLocked()
            if (ready) runCatching { engine?.start(u) } else bufferingFor = u
        }
        val onChunk: (FloatArray) -> Unit = { chunk -> samples += chunk.size; deliver(u, chunk) }
        val onLevel: (Float) -> Unit = { _level.value = it }
        val cap: AudioSource = if (injected != null) ClipSource(injected, onChunk, onLevel) else AudioCapture(onChunk, onLevel)
        if (!cap.start()) {
            runCatching { engine?.cancel(u) }
            clearBuffer()
            _state.value = DictationState.Error("Microphone unavailable (permission missing, or another app is using it)")
            return false
        }
        capture = cap
        _partial.value = ""
        _state.value = DictationState.Listening
        return true
    }

    private fun deliver(u: Int, chunk: FloatArray) {
        synchronized(bufferLock) {
            if (bufferingFor == u) {
                if (bufferedSamples + chunk.size <= MAX_BUFFERED_SAMPLES) { buffered += chunk; bufferedSamples += chunk.size }
                else chunk.fill(0f)
                return
            }
        }
        runCatching { engine?.feed(u, chunk) }
        chunk.fill(0f)  // Trace's own copy of the audio is wiped once sent
    }

    /** Engine became ready: start the waiting utterance and feed what was held. */
    private fun flushBuffered() {
        synchronized(bufferLock) {
            val u = bufferingFor
            if (u == 0 || u != utterance) return
            val e = engine ?: return
            runCatching {
                e.start(u)
                for (c in buffered) { e.feed(u, c); c.fill(0f) }
            }
            buffered.clear(); bufferedSamples = 0; bufferingFor = 0
        }
    }

    private fun clearBufferLocked() {
        for (c in buffered) c.fill(0f)
        buffered.clear(); bufferedSamples = 0; bufferingFor = 0
    }

    private fun clearBuffer() = synchronized(bufferLock) { clearBufferLocked() }

    /** Ends the utterance. The text arrives via [lastResult] and result listeners. */
    fun stopListening() {
        if (_state.value !is DictationState.Listening) return
        tRelease = SystemClock.elapsedRealtime()
        _state.value = DictationState.Processing
        val cap = capture; capture = null
        val u = utterance
        Thread({
            cap?.stop() // delivers the tail before we ask for the final text
            audioMsAtStop = samples * 1000 / AudioCapture.SAMPLE_RATE
            // Still loading? Wait (up to 60 s) for the model, then transcribe what was held.
            val deadline = SystemClock.elapsedRealtime() + 60_000
            while (synchronized(bufferLock) { bufferingFor == u } && SystemClock.elapsedRealtime() < deadline) {
                if (_state.value is DictationState.Error || utterance != u) break
                Thread.sleep(50)
            }
            val e = engine
            if (e == null || synchronized(bufferLock) { bufferingFor == u }) {
                clearBuffer()
                main.post { _state.value = DictationState.Error("Speech model isn't ready — try again in a moment") }
                return@Thread
            }
            runCatching { e.stop(u) }
            main.postDelayed(finalTimeout, 15_000)
        }, "trace-stop").start()
    }

    @Volatile private var timedOutUtterance = -1
    private val finalTimeout = Runnable {
        if (_state.value is DictationState.Processing) {
            timedOutUtterance = utterance
            _state.value = DictationState.Error("Speech engine is slow — the text will appear when it's ready")
        }
    }

    fun cancel() {
        if (_state.value !is DictationState.Listening) return
        val u = utterance
        utterance++
        capture?.stop(); capture = null
        clearBuffer()
        runCatching { engine?.cancel(u) }
        _partial.value = ""
        _level.value = 0f
        _state.value = if (engineReady) DictationState.Ready else DictationState.Unloaded
    }

    /** Transcribes [pcm] (16 kHz mono) without the microphone. */
    fun selfTest(pcm: FloatArray, done: (text: String, decodeMs: Long, error: String?) -> Unit) {
        val e = engine
        if (e == null) { done("", 0, "speech engine not connected"); return }
        selfTestCallback = done
        e.selfTest(pcm)
    }

    val modelName: String get() = ModelCatalog.byId(currentModelId)?.name ?: currentModelId
}
