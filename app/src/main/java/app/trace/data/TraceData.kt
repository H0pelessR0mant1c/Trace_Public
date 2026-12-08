package app.trace.data

import android.content.Context
import app.trace.service.DictationHost
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * App-wide access to the dictionary, snippets, history and stats. Dictionary
 * and snippets are cached in memory so the text pipeline never waits on disk.
 */
class TraceData private constructor(private val context: Context) {
    val db = TraceDb.create(context)
    val dao = db.dao()
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile private var matcher = PhoneticMatcher(emptyList())
    @Volatile private var snippets: List<Snippet> = emptyList()
    @Volatile private var notes: List<String> = emptyList()
    @Volatile private var noteNames: Set<String> = emptySet()
    @Volatile private var dictWords: List<String> = emptyList()
    private val _stats = MutableStateFlow(Stats.load(context))
    val stats: StateFlow<Stats> = _stats

    init {
        // Load once synchronously (a few rows) so the very first dictation after
        // a restart already uses the dictionary; then follow changes.
        kotlinx.coroutines.runBlocking(Dispatchers.IO) {
            rebuildDictionary(dao.dictionaryNow())
            snippets = dao.snippetsNow()
            setNotes(dao.memoryNow())
        }
        io.launch { dao.memory().collect { setNotes(it) } }
        io.launch { dao.dictionary().collect { list -> rebuildDictionary(list) } }
        io.launch { dao.snippets().collect { snippets = it } }
    }

    private fun setNotes(list: List<MemoryNote>) {
        notes = list.map { it.text }
        noteNames = NameFixer.namesInNotes(notes)
    }

    /** Memory notes that mention a word from [text] (for the cleanup prompt), at most [max]. */
    fun relevantNotes(text: String, max: Int = 3): List<String> {
        if (!app.trace.Settings.memoryEnabled(context)) return emptyList()
        val words = Regex("""[\p{L}']{3,}""").findAll(text.lowercase()).map { it.value }.toSet()
        return notes.filter { n -> Regex("""[\p{L}']{3,}""").findAll(n.lowercase()).any { it.value in words && it.value !in STOP } }.take(max)
    }

    /** Names Trace knows from Memory (used like names on screen). */
    fun memoryNames(): Set<String> = if (app.trace.Settings.memoryEnabled(context)) noteNames else emptySet()

    /** Dictionary words as written (never "corrected" into a name). */
    fun dictionaryWords(): List<String> = dictWords

    private fun rebuildDictionary(list: List<DictEntry>) {
        dictWords = list.map { it.word }
        matcher = PhoneticMatcher(list.map { e ->
            PhoneticMatcher.Entry(e.word, e.soundsLike.split(',').map { it.trim() }.filter { it.isNotEmpty() }, e.replacement)
        })
        // Also bias the speech model itself towards these words.
        terms = list.map { it.replacement.ifBlank { it.word } }
        DictationHost.setBiasTerms(terms)
    }

    fun applyDictionary(text: String): String = matcher.apply(text)

    @Volatile private var terms: List<String> = emptyList()
    /** Dictionary words as they should be written (for the cleanup model's prompt). */
    fun dictionaryTermsNow(): List<String> = terms

    /** The cleanup model improved the last dictation: keep History in sync. */
    fun replaceLatestHistory(old: String, new: String) { io.launch { dao.replaceLatest(old, new) } }

    fun applySnippets(text: String): String {
        var t = text
        for (s in snippets) {
            val trig = s.trigger.trim()
            if (trig.isEmpty()) continue
            val re = Regex("""(?i)\b${Regex.escape(trig)}\b[.!?]?""")
            t = re.replace(t) { s.expansion.replace("$", "\\$") }
        }
        return t
    }

    fun addHistory(text: String) {
        val words = text.split(Regex("\\s+")).count { it.isNotBlank() }
        _stats.value = _stats.value.plus(words).also { it.save(context) }
        io.launch { dao.insert(HistoryEntry(text = text, timestamp = System.currentTimeMillis())); dao.trimHistory() }
    }

    fun recordSpeech(audioMs: Long) {
        _stats.value = _stats.value.copy(speakingMs = _stats.value.speakingMs + audioMs).also { it.save(context) }
    }

    fun launch(block: suspend TraceDao.() -> Unit) { io.launch { dao.block() } }

    companion object {
        private val STOP = setOf("the", "and", "for", "with", "that", "this", "from", "have", "you", "your", "are", "was", "but", "not",
            "they", "she", "her", "his", "him", "our", "out", "all", "can", "will", "just", "about", "what", "when", "there", "been")
        @Volatile private var instance: TraceData? = null
        private val _ready = MutableStateFlow<TraceData?>(null)
        /** Becomes non-null once the encrypted database is open. Screens wait on this instead of blocking. */
        val ready: StateFlow<TraceData?> = _ready

        /** Opens the database on first use (SQLCipher key derivation + first reads): call off the main thread. */
        fun get(c: Context): TraceData = instance ?: synchronized(this) {
            instance ?: TraceData(c.applicationContext).also { instance = it; _ready.value = it }
        }
    }
}

/** Aggregate counters only (no text). */
data class Stats(val words: Long, val utterances: Long, val speakingMs: Long) {
    val wpm: Int get() = if (speakingMs < 5_000) 0 else (words * 60_000 / speakingMs).toInt()
    fun plus(w: Int) = copy(words = words + w, utterances = utterances + 1)
    fun save(c: Context) {
        app.trace.security.SecureStore.putLong(c, "stats|words", words)
        app.trace.security.SecureStore.putLong(c, "stats|utterances", utterances)
        app.trace.security.SecureStore.putLong(c, "stats|speaking_ms", speakingMs)
    }

    companion object {
        /** Stats live in the encrypted store; migrate (and delete) the old plaintext prefs once. */
        fun load(c: Context): Stats {
            val old = c.getSharedPreferences("stats", Context.MODE_PRIVATE)
            if (old.contains("words")) {
                Stats(old.getLong("words", 0), old.getLong("utterances", 0), old.getLong("speaking_ms", 0)).save(c)
                old.edit().clear().apply()
                c.deleteSharedPreferences("stats")
            }
            val s = app.trace.security.SecureStore
            return Stats(s.getLong(c, "stats|words"), s.getLong(c, "stats|utterances"), s.getLong(c, "stats|speaking_ms"))
        }
    }
}
