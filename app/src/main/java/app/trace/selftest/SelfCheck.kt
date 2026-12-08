package app.trace.selftest

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import app.trace.bench.Wer
import app.trace.Settings
import app.trace.models.ModelStore
import app.trace.security.KeyVault
import app.trace.models.download.NetworkProbe
import app.trace.service.DictationHost
import app.trace.service.DictationState
import java.nio.ByteBuffer
import java.nio.ByteOrder

data class CheckResult(val name: String, val ok: Boolean, val detail: String)

/**
 * One-tap health check. Runs on a background thread; reports each step.
 * The test clip is a public-domain LibriVox reading bundled in the APK.
 */
object SelfCheck {
    const val CLIP_TEXT = "It was the best of times, it was the worst of times."

    fun loadClip(context: Context): FloatArray {
        val bytes = context.assets.open("selftest/clip.wav").use { it.readBytes() }
        // Canonical 44-byte header, 16 kHz mono s16le (made with ffmpeg).
        val bb = ByteBuffer.wrap(bytes, 44, bytes.size - 44).order(ByteOrder.LITTLE_ENDIAN)
        return FloatArray((bytes.size - 44) / 2) { bb.short / 32768f }
    }

    fun run(context: Context, report: (CheckResult) -> Unit) {
        Thread({
            val speech = Settings.speechModel(context)
            report(CheckResult("Speech model available", ModelStore.isAvailable(context, speech),
                speech.name + if (ModelStore.isBundled(context, speech)) " (built in)" else ""))

            // Engine loaded?
            var waited = 0
            while (DictationHost.state.value !is DictationState.Ready && waited < 60_000) {
                if (DictationHost.state.value is DictationState.Error) break
                Thread.sleep(250); waited += 250
            }
            val st = DictationHost.state.value
            report(CheckResult("Speech engine loads", st is DictationState.Ready,
                if (st is DictationState.Ready) DictationHost.loadInfo.value else st.toString()))

            if (st is DictationState.Ready) {
                val lock = Object()
                var text = ""; var ms = 0L; var err: String? = "timeout"
                DictationHost.selfTest(loadClip(context)) { t, d, e -> synchronized(lock) { text = t; ms = d; err = e; lock.notifyAll() } }
                synchronized(lock) { lock.wait(30_000) }
                val wer = Wer.score(CLIP_TEXT, text)
                report(CheckResult("Transcribes test clip", err == null && wer.wer <= 0.25,
                    err ?: "\"$text\" · WER ${"%.0f".format(wer.wer * 100)}% · final decode $ms ms"))
            }

            report(micCheck(context))
            val level = KeyVault.securityLevel(context)
            report(CheckResult("Encryption (AES-256-GCM, Keystore)", KeyVault.selfTest(context) && level != KeyVault.Level.SOFTWARE,
                "round trip OK, unique IVs · key in ${level.label}"))
            val db = context.getDatabasePath("trace.db")
            val header = if (db.exists()) db.inputStream().use { s -> ByteArray(15).also { s.read(it) } } else ByteArray(0)
            report(CheckResult("Database encrypted (SQLCipher)", db.exists() && !String(header, Charsets.US_ASCII).startsWith("SQLite format"),
                when {
                    !db.exists() -> "not created yet"
                    app.trace.security.DbKey.migrationError != null -> "still unencrypted: migration failed (${app.trace.security.DbKey.migrationError}); retried next start, your data is safe"
                    else -> "no plaintext SQLite header"
                }))
            if (NetworkProbe.hasInternetPermission(context)) {
                val off = !Settings.downloadsAllowed(context)
                report(CheckResult("Network locked down", off, if (off) "full build · downloads switch is off · only the downloader may use the network"
                    else "downloads switch is ON — it turns itself off after downloading"))
            } else {
                val net = NetworkProbe.selfTest(context)
                report(CheckResult("No network access", "BLOCKED" in net, net))
            }
        }, "trace-selfcheck").start()
    }

    fun micCheckPublic(context: Context) = micCheck(context)

    @SuppressLint("MissingPermission")
    private fun micCheck(context: Context): CheckResult {
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
            return CheckResult("Microphone", false, "permission not granted")
        if (DictationHost.isListening) return CheckResult("Microphone", true, "in use by dictation")
        val rec = runCatching {
            AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, 16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, 32000)
        }.getOrNull() ?: return CheckResult("Microphone", false, "could not open")
        return try {
            rec.startRecording()
            val buf = ShortArray(4800)
            var got = 0
            repeat(3) { val n = rec.read(buf, 0, buf.size); if (n > 0) got += n }
            val silenced = rec.activeRecordingConfiguration?.isClientSilenced == true
            CheckResult("Microphone", got > 0 && !silenced,
                if (silenced) "Android is silencing the mic for Trace" else "read $got samples")
        } catch (e: Exception) {
            CheckResult("Microphone", false, e.toString())
        } finally {
            runCatching { rec.stop() }; rec.release()
        }
    }
}
