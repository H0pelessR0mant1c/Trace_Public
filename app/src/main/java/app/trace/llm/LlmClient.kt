package app.trace.llm

import app.trace.models.ThermalGuard
import app.trace.text.Quotes
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import app.trace.Settings
import app.trace.data.TraceData
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Main-process side of the optional cleanup model. Binds the ":llm" process only
 * while cleanup is enabled and in use:
 *  - loads when you start dictating (not when the bubble appears),
 *  - unloads 3 min after its last use ([IDLE_UNLOAD_MS]), 5 min after the screen turns off
 *    (cancelled on unlock), or when Android reports memory pressure.
 */
object LlmClient {
    private const val TAG = "LlmClient"
    /** Kept loaded for 3 min after use: long enough not to reload between dictations, short enough to free RAM. */
    private const val IDLE_UNLOAD_MS = 3 * 60_000L
    private const val MAX_WINDOWS = 4
    private const val STAT_TIMED_OUT = 4
    private const val STAT_FINISHED = 5
    private const val SCREEN_OFF_UNLOAD_MS = 5 * 60_000L

    data class Status(val state: Int = 0, val modelId: String = "", val message: String = "", val ramMb: Int = 0)
    data class Outcome(val text: String, val accepted: Boolean, val reason: String, val ms: Long)

    private lateinit var app: Context
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var service: ILlm? = null
    private var bound = false
    private val ids = AtomicInteger(1)
    private val pending = ConcurrentHashMap<Int, (String, LongArray) -> Unit>()
    private val _status = MutableStateFlow(Status())
    val status: StateFlow<Status> = _status
    @Volatile private var loadedId: String? = null

    private val callback = object : ILlmCallback.Stub() {
        override fun onState(state: Int, modelId: String?, message: String?, ramMb: Int) {
            loadedId = if (state == 2) modelId else null
            _status.value = Status(state, modelId.orEmpty(), message.orEmpty(), ramMb)
            if (state == 2 && ramMb > 0 && modelId != null) Settings.setMeasuredRam(app, modelId, ramMb)
        }
        override fun onResult(requestId: Int, text: String?, stats: LongArray?) {
            pending.remove(requestId)?.let { done -> main.post { done(text.orEmpty(), stats ?: LongArray(6)) } }
        }
    }

    private val conn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, b: IBinder) {
            val s = ILlm.Stub.asInterface(b)
            service = s
            s.setCallback(callback)
            Settings.cleanupModel(app)?.let { s.load(it.id) }
        }
        override fun onServiceDisconnected(name: ComponentName?) {
            service = null; loadedId = null
            _status.value = Status(3, "", "Cleanup model stopped", 0)
            pending.clear()
        }
    }

    fun init(c: Context) {
        app = c.applicationContext
        val f = IntentFilter().apply { addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_USER_PRESENT) }
        app.registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, i: Intent) {
                when (i.action) {
                    Intent.ACTION_SCREEN_OFF -> { main.removeCallbacks(unloadRunnable); main.postDelayed(unloadRunnable, SCREEN_OFF_UNLOAD_MS) }
                    Intent.ACTION_USER_PRESENT -> main.removeCallbacks(unloadRunnable)
                }
            }
        }, f, Context.RECEIVER_NOT_EXPORTED)
    }

    private val unloadRunnable = Runnable { unbind("idle") }

    /** Loads the selected model in the background (called when you start dictating). */
    fun prewarm() {
        val m = Settings.cleanupModel(app) ?: run { if (bound) unbind("cleanup off"); return }
        main.removeCallbacks(unloadRunnable)
        main.postDelayed(unloadRunnable, IDLE_UNLOAD_MS)
        val s = service
        if (s != null) { if (loadedId != m.id) s.load(m.id); return }
        if (!bound) bound = app.bindService(Intent(app, LlmService::class.java), conn, Context.BIND_AUTO_CREATE)
    }

    /** One cleanup result without any text (for Diagnostics). */
    data class Record(val at: Long, val accepted: Boolean, val reason: String, val ms: Long, val words: Int, val windows: Int)
    private val recent = ArrayDeque<Record>()
    fun recentOutcomes(): List<Record> = synchronized(recent) { recent.toList().reversed() }
    private fun record(r: Record) = synchronized(recent) { recent.addLast(r); while (recent.size > 20) recent.removeFirst() }

    /**
     * Cleans [text] with the selected model. [done] gets the final text to use and
     * whether the model's version was accepted by [CleanupGuard]. Never blocks typing:
     * callers insert the rule-cleaned text first and replace it if this improves it.
     *
     * Long dictations are cleaned in windows of up to [CleanupWindows.WORDS] words (0.3 skipped
     * anything over ~150 words: it didn't fit the context). Each window gets [perWindowMs] and its
     * own guard check; windows the guard rejects keep your words.
     */
    fun clean(text: String, perWindowMs: Long, context: CleanupPrompt.Context = CleanupPrompt.Context(), done: (Outcome) -> Unit) {
        val m = Settings.cleanupModel(app)
        val s = service
        if (m == null || s == null || loadedId != m.id) { prewarm(); done(Outcome(text, false, "model not ready", 0)); return }
        if (CleanupGuard.words(text).size < CleanupPrompt.MIN_WORDS) { done(Outcome(text, false, "too short", 0)); return }
        ThermalGuard.cleanupBlockedReason(app)?.let { why ->
            record(Record(System.currentTimeMillis(), false, why, 0, CleanupGuard.words(text).size, 0))
            done(Outcome(text, false, why, 0)); return
        }
        main.removeCallbacks(unloadRunnable)
        main.postDelayed(unloadRunnable, IDLE_UNLOAD_MS)
        // At most MAX_WINDOWS model passes per dictation (~240 words); the rest keeps the rule-based
        // punctuation. Keeps a long dictation from running the big cores flat out for 20 s.
        val all = CleanupWindows.split(text)
        val windows = all.take(MAX_WINDOWS)
        val rest = all.drop(MAX_WINDOWS)
        val t0 = SystemClock.elapsedRealtime()
        val results = ArrayList<Outcome>()
        fun next(i: Int) {
            if (i == windows.size) {
                val accepted = results.any { it.accepted }
                val joined = (results.map { it.text.trim() } + rest).joinToString(" ")
                val reason = results.map { it.reason }.distinct().joinToString(", ")
                val ms = SystemClock.elapsedRealtime() - t0
                record(Record(System.currentTimeMillis(), accepted, reason, ms, CleanupGuard.words(text).size, windows.size))
                done(Outcome(if (accepted) joined else text, accepted, reason, ms))
                return
            }
            cleanOne(s, windows[i], perWindowMs, context) { o -> results += o; main.post { next(i + 1) } }
        }
        next(0)
    }

    private fun cleanOne(s: ILlm, text: String, timeoutMs: Long, context: CleanupPrompt.Context, done: (Outcome) -> Unit) {
        val id = ids.getAndIncrement()
        val t0 = SystemClock.elapsedRealtime()
        var finished = false
        val timeout = Runnable {
            if (!finished) { finished = true; pending.remove(id); done(Outcome(text, false, "too slow", SystemClock.elapsedRealtime() - t0)) }
        }
        pending[id] = { out, stats ->
            if (!finished) {
                finished = true; main.removeCallbacks(timeout)
                // Only a complete answer may replace the user's words. Output cut short by the time
                // or token limit looked fine to the length check and silently chopped dictations.
                val complete = stats.size > STAT_FINISHED && stats[STAT_FINISHED] == 1L
                val v = if (complete) CleanupGuard.check(text, out).let { it.copy(text = if (it.accepted) Quotes.sanitize(text, it.text) else it.text) }
                    else CleanupGuard.Verdict(false, text, if (stats.getOrElse(STAT_TIMED_OUT) { 0L } == 1L) "too slow" else "unfinished")
                done(Outcome(v.text, v.accepted, v.reason, SystemClock.elapsedRealtime() - t0))
            }
        }
        main.postDelayed(timeout, timeoutMs)
        val terms = TraceData.get(app).dictionaryTermsNow()
        runCatching {
            s.clean(id, CleanupPrompt.system(terms), CleanupPrompt.wrap(text, context), (CleanupGuard.words(text).size * 3 + 24), timeoutMs)
        }.onFailure { pending.remove(id); main.removeCallbacks(timeout); if (!finished) { finished = true; done(Outcome(text, false, "error", 0)) } }
    }

    /** Called from TraceApp.onTrimMemory: the cleanup model goes first. */
    fun onTrimMemory() = unbind("memory pressure")

    fun unbind(reason: String) {
        main.removeCallbacks(unloadRunnable)
        runCatching { service?.unload() }
        if (bound) runCatching { app.unbindService(conn) }
        bound = false; service = null; loadedId = null
        _status.value = Status(0, "", "Unloaded ($reason)", 0)
        Log.i(TAG, "cleanup model unloaded: $reason")
    }
}
