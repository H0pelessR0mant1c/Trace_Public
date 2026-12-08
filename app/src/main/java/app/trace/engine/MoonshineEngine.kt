package app.trace.engine

import ai.moonshine.voice.Transcriber
import ai.moonshine.voice.TranscriberOption
import ai.moonshine.voice.TranscriptEvent
import android.util.Log
import java.io.File
import java.util.function.Consumer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Moonshine v2 streaming models (official Moonshine Voice library 0.1.6) on
 * ONNX Runtime 1.32. Text streams while speaking; Moonshine also supports
 * key-term biasing, which receives the personal dictionary.
 */
class MoonshineEngine(
    override val modelId: String,
    private val arch: Int,
    private val dir: File,
) : SpeechEngine {

    override val streaming = true
    private var transcriber: Transcriber? = null
    private val lines = LinkedHashMap<Long, String>()
    private val _partial = MutableStateFlow("")
    override val partial: StateFlow<String> = _partial
    private var biasTerms: List<String> = emptyList()

    private val listener = Consumer<TranscriptEvent> { event ->
        val line = when (event) {
            is TranscriptEvent.LineStarted -> event.line
            is TranscriptEvent.LineUpdated -> event.line
            is TranscriptEvent.LineTextChanged -> event.line
            is TranscriptEvent.LineCompleted -> event.line
            is TranscriptEvent.Error -> { Log.w(TAG, "Transcriber error"); null }
            else -> null
        } ?: return@Consumer
        synchronized(lines) {
            lines[line.id] = line.text.orEmpty()
            _partial.value = joined()
        }
    }

    override val isLoaded: Boolean get() = transcriber?.isLoaded == true

    override fun load() {
        if (isLoaded) return
        NativeLibs.loadMoonshine()
        val options = listOf(
            // Split less at pauses. Moonshine's VAD (default 0.5) cut utterances at short
            // pauses and decoded each piece without the rest; the user's benchmark traced
            // about half of all errors to that. Turning VAD off entirely (0) was tested and
            // REJECTED: Moonshine Medium then returned empty text for short dictations.
            // 0.1 was the lowest tested value that stayed reliable on both models while
            // roughly halving the splits; LineJoiner tidies the rest.
            TranscriberOption("vad_threshold", "0.1"),
            TranscriberOption("vad_max_segment_duration", "30"),
            // Privacy + memory: no per-line PCM copies, never a debug WAV on disk.
            TranscriberOption("return_audio_data", "false"),
            TranscriberOption("identify_speakers", "false"),
        )
        val t = Transcriber(options)
        t.loadFromFiles(dir.absolutePath, arch)
        t.addListener(listener)
        t.setUpdateInterval(0.3)
        transcriber = t
        if (biasTerms.isNotEmpty()) applyBias(t)
    }

    override fun start() {
        val t = checkNotNull(transcriber) { "Engine not loaded" }
        synchronized(lines) { lines.clear() }
        _partial.value = ""
        t.start()
    }

    override fun feed(samples: FloatArray, count: Int) {
        val t = transcriber ?: return
        t.addAudio(if (count == samples.size) samples else samples.copyOf(count), SAMPLE_RATE)
    }

    override fun stop(): String {
        val t = transcriber ?: return ""
        t.stop()
        val text = synchronized(lines) { joined().also { lines.clear() } }
        _partial.value = ""
        return text
    }

    override fun setBiasTerms(terms: List<String>) {
        biasTerms = terms.map { it.replace(",", " ").trim() }.filter { it.isNotEmpty() }.distinct().take(200)
        transcriber?.let(::applyBias)
    }

    private fun applyBias(t: Transcriber) {
        runCatching { t.setKeyterms(biasTerms) }.onFailure { Log.w(TAG, "setKeyterms failed") }
    }

    override fun close() {
        transcriber?.let { it.removeAllListeners(); it.close() }
        transcriber = null
    }

    /** Joins lines; with VAD off there is normally only one. */
    private fun joined(): String = LineJoiner.join(lines.values.toList())

    companion object {
        const val SAMPLE_RATE = 16_000
        private const val TAG = "MoonshineEngine"
    }
}

/** Joins recogniser lines without the artificial sentence breaks at pauses. */
object LineJoiner {
    private val continuation = setOf(
        "and", "but", "or", "so", "because", "then", "which", "that", "who", "it's", "its", "to", "of", "for", "with",
        "in", "on", "at", "as", "if", "when", "while", "than", "instead", "plus", "also",
    )

    fun join(lines: List<String>): String {
        val parts = lines.map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.isEmpty()) return ""
        val sb = StringBuilder(parts[0])
        for (next in parts.drop(1)) {
            val firstWord = next.takeWhile { it.isLetter() || it == '\'' }.lowercase()
            if (sb.endsWith(".") && firstWord in continuation) {
                sb.setLength(sb.length - 1)
                sb.append(' ').append(next.replaceFirstChar { it.lowercase() })
            } else {
                sb.append(' ').append(next)
            }
        }
        return sb.toString()
    }
}
