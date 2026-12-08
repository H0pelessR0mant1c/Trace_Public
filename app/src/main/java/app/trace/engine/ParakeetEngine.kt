package app.trace.engine

import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * NVIDIA Parakeet TDT 0.6B (int8) via sherpa-onnx 1.13.8 on ONNX Runtime 1.32.
 * Not streaming: audio is kept in RAM while you speak and transcribed in one
 * pass on release (the same model Wispr-class accuracy needs: full context).
 * The audio buffer is zeroed after every utterance.
 */
class ParakeetEngine(
    override val modelId: String,
    private val dir: File,
    private val threads: Int = 4,
) : SpeechEngine {

    override val streaming = false
    private val _partial = MutableStateFlow("")
    override val partial: StateFlow<String> = _partial
    private var recognizer: OfflineRecognizer? = null

    // PCM since the last split (at most ~28 s at 16 kHz), reused between utterances.
    private var buf = FloatArray(16_000 * 10)
    private var len = 0

    override val isLoaded: Boolean get() = recognizer != null

    override fun load() {
        if (isLoaded) return
        NativeLibs.loadOrt()
        val model = OfflineModelConfig(
            transducer = OfflineTransducerModelConfig(
                encoder = File(dir, "encoder.int8.onnx").path,
                decoder = File(dir, "decoder.int8.onnx").path,
                joiner = File(dir, "joiner.int8.onnx").path,
            ),
            tokens = File(dir, "tokens.txt").path,
            numThreads = threads,
            debug = false,
            provider = "cpu",
            modelType = "nemo_transducer",
        )
        val config = OfflineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80, dither = 0f),
            modelConfig = model,
            decodingMethod = "greedy_search",
        )
        recognizer = OfflineRecognizer(null, config)
    }

    // Long dictations: audio is split at a pause every ~20–28 s and each piece is transcribed in
    // the background while you keep talking (Parakeet's accuracy and memory are best on pieces
    // under ~30 s, and a single pass over minutes of audio would be slow on release). There is no
    // fixed length limit any more; 0.3 cut everything after 60 s.
    private val worker = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(null, r, "parakeet-decode", 64L shl 20) }
    private val pieces = ArrayList<java.util.concurrent.Future<String>>()

    override fun start() {
        check(isLoaded) { "Engine not loaded" }
        wipe()
        pieces.clear()
        _partial.value = ""
    }

    override fun feed(samples: FloatArray, count: Int) {
        if (len + count > buf.size) {
            val bigger = FloatArray(maxOf(buf.size * 2, len + count))
            System.arraycopy(buf, 0, bigger, 0, len)
            buf.fill(0f)
            buf = bigger
        }
        System.arraycopy(samples, 0, buf, len, count)
        len += count
        if (len >= SPLIT_MAX) splitAtPause()
    }

    /** Sends everything up to the quietest moment between 20 and 28 s off to be transcribed. */
    private fun splitAtPause() {
        val cut = PauseFinder.quietestCut(buf, SPLIT_MIN, minOf(len, SPLIT_MAX), SAMPLE_RATE)
        val piece = buf.copyOf(cut)
        System.arraycopy(buf, cut, buf, 0, len - cut)
        buf.fill(0f, len - cut, len)
        len -= cut
        pieces += worker.submit<String> { decode(piece).also { t -> _partial.value = (_partial.value + " " + t).trim() } }
    }

    override fun stop(): String {
        recognizer ?: return ""
        val tail = if (len >= SAMPLE_RATE / 5) buf.copyOf(len) else null  // under 0.2 s: nothing said
        wipe()
        val texts = pieces.map { runCatching { it.get() }.getOrDefault("") }.toMutableList()
        pieces.clear()
        if (tail != null) texts += runCatching { worker.submit<String> { decode(tail) }.get() }.getOrDefault("")
        _partial.value = ""
        return LineJoiner.join(texts)
    }

    /** One pass over [pcm] (wiped afterwards). Short silences are added before and after. */
    private fun decode(pcm: FloatArray): String {
        val r = recognizer ?: return ""
        val stream = r.createStream()
        return try {
            // Silence first: a piece that starts straight into speech (a long-dictation seam, or talking
            // the instant you tap) could lose words near its start ("My laptop, which is barely a year
            // old, keeps…" lost the clause). LibriSpeech WER unchanged (3.40 → 3.43%).
            stream.acceptWaveform(FloatArray(LEAD_PAD), SAMPLE_RATE)
            stream.acceptWaveform(pcm, SAMPLE_RATE)
            if (TAIL_PAD > 0) stream.acceptWaveform(FloatArray(TAIL_PAD), SAMPLE_RATE)
            r.decode(stream)
            r.getResult(stream).text.trim()
        } finally {
            pcm.fill(0f)
            stream.release()
        }
    }

    override fun cancel() {
        pieces.forEach { it.cancel(false) }
        pieces.clear()
        wipe()
        _partial.value = ""
    }

    private fun wipe() {
        buf.fill(0f, 0, len)
        len = 0
    }

    override fun close() {
        cancel()
        worker.shutdown()
        recognizer?.release()
        recognizer = null
    }

    companion object {
        const val SAMPLE_RATE = 16_000
        private const val SPLIT_MIN = SAMPLE_RATE * 20
        private const val SPLIT_MAX = SAMPLE_RATE * 28
        /** Silence appended after the last word (set from the desktop benchmark, see VETTING.md). */
        private const val LEAD_PAD = SAMPLE_RATE * 3 / 10  // 0.3 s
        private const val TAIL_PAD = SAMPLE_RATE * 6 / 10  // 0.6 s: 3.50% → 3.40% WER on audio cut right after the last word
    }
}

/** Finds where to split long audio: the quietest ~400 ms between two points. */
object PauseFinder {
    fun quietestCut(pcm: FloatArray, from: Int, to: Int, rate: Int): Int {
        val frame = rate / 50                       // 20 ms
        val win = 20                                // 400 ms window
        val nFrames = (to - from) / frame
        if (nFrames <= win) return to
        val e = DoubleArray(nFrames) { f ->
            var sum = 0.0; val o = from + f * frame
            for (i in o until o + frame) sum += pcm[i] * pcm[i]
            sum
        }
        var acc = 0.0
        for (f in 0 until win) acc += e[f]
        var best = acc; var bestAt = 0
        for (f in win until nFrames) {
            acc += e[f] - e[f - win]
            if (acc < best) { best = acc; bestAt = f - win + 1 }
        }
        return from + (bestAt + win / 2) * frame    // middle of the quietest window
    }
}
