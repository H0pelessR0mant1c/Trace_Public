package app.trace.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Process
import android.util.Log
import kotlin.math.sqrt

/**
 * Microphone capture at 16 kHz mono. Audio only ever lives in memory: chunks
 * are handed to [onChunk] and dropped. Nothing is written to disk.
 */
interface AudioSource {
    fun start(): Boolean
    fun stop()
}

/** Plays pre-recorded PCM in real time as if it came from the mic (self-test / debug). */
class ClipSource(
    private val pcm: FloatArray,
    private val onChunk: (FloatArray) -> Unit,
    private val onLevel: (Float) -> Unit,
) : AudioSource {
    @Volatile private var running = false
    private var thread: Thread? = null
    private val lock = Any()
    private var i = 0
    override fun start(): Boolean {
        running = true
        thread = Thread({
            while (running) {
                val more = synchronized(lock) {
                    if (!running || i >= pcm.size) return@synchronized -1
                    val n = minOf(AudioCapture.CHUNK, pcm.size - i)
                    val c = pcm.copyOfRange(i, i + n); i += n
                    onLevel(sqrt(c.fold(0.0) { a, v -> a + v * v } / n).toFloat())
                    onChunk(c)
                    n
                }
                if (more < 0) break
                Thread.sleep(more * 1000L / AudioCapture.SAMPLE_RATE)
            }
            // After the clip: silence until stopped, like a real mic.
            while (running) { onLevel(0f); onChunk(FloatArray(AudioCapture.CHUNK)); Thread.sleep(40) }
        }, "trace-clip").apply { start() }
        return true
    }
    /** Like a real mic, everything "recorded" before stop is delivered: flush any unplayed part. */
    override fun stop() {
        running = false; thread?.join(500)
        synchronized(lock) { if (i < pcm.size) { onChunk(pcm.copyOfRange(i, pcm.size)); i = pcm.size } }
        onLevel(0f)
    }
}

class AudioCapture(
    private val onChunk: (FloatArray) -> Unit,
    private val onLevel: (Float) -> Unit,
) : AudioSource {
    @Volatile private var running = false
    private var thread: Thread? = null
    private var record: AudioRecord? = null

    /** Starts capture. Returns false if the microphone could not be opened. */
    @SuppressLint("MissingPermission") // checked by callers before starting
    override fun start(): Boolean {
        if (running) return true
        val minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        // Two seconds of headroom so a slow decode pass never drops audio.
        val bufBytes = maxOf(minBuf, SAMPLE_RATE * 2 * 2)
        val rec = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION, SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufBytes,
            )
        } catch (e: Exception) {
            Log.e(TAG, "AudioRecord init failed", e); return false
        }
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release(); return false
        }
        try {
            rec.startRecording()
        } catch (e: Exception) {
            Log.e(TAG, "startRecording failed", e); rec.release(); return false
        }
        if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
            rec.release(); return false
        }
        record = rec
        running = true
        thread = Thread({ loop(rec) }, "trace-audio").apply { start() }
        return true
    }

    private fun loop(rec: AudioRecord) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        val pcm = ShortArray(CHUNK)
        while (running) {
            val n = rec.read(pcm, 0, pcm.size, AudioRecord.READ_BLOCKING)
            if (n <= 0) {
                if (n < 0) Log.w(TAG, "read error $n")
                continue
            }
            emit(pcm, n)
        }
        // Drain whatever arrived between the release tap and stop().
        while (true) {
            val n = rec.read(pcm, 0, pcm.size, AudioRecord.READ_NON_BLOCKING)
            if (n <= 0) break
            emit(pcm, n)
        }
    }

    private fun emit(pcm: ShortArray, n: Int) {
        val f = FloatArray(n)
        var sum = 0.0
        for (i in 0 until n) {
            val v = pcm[i] / 32768f
            f[i] = v
            sum += v * v
        }
        onLevel(sqrt(sum / n).toFloat())
        onChunk(f)
    }

    /** Stops capture; blocks until the final chunk has been delivered. */
    override fun stop() {
        if (!running) return
        running = false
        record?.let { runCatching { it.stop() } }
        thread?.join(500)
        record?.release()
        record = null
        thread = null
        onLevel(0f)
    }

    companion object {
        private const val TAG = "AudioCapture"
        const val SAMPLE_RATE = 16_000
        /** 40 ms chunks keep UI levels lively; Moonshine batches passes itself. */
        const val CHUNK = 640
    }
}
