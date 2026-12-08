package app.trace.engine

import kotlinx.coroutines.flow.StateFlow

/**
 * A speech-to-text engine. Implementations are chosen by the model catalog
 * (app.trace.models.ModelCatalog); only one is loaded at a time.
 *
 * Threading: all calls come from the single engine thread in the :engine process.
 */
interface SpeechEngine : AutoCloseable {
    val modelId: String

    /** True if text appears while speaking (Moonshine); false = transcribed on release (Parakeet). */
    val streaming: Boolean

    /** Live hypothesis for the current utterance (always empty for non-streaming engines). */
    val partial: StateFlow<String>

    fun load()
    val isLoaded: Boolean

    /** Begins a new utterance. */
    fun start()

    /** Feeds 16 kHz mono float PCM in [-1, 1]. The engine copies what it keeps. */
    fun feed(samples: FloatArray, count: Int = samples.size)

    /** Ends the utterance and returns the final text. */
    fun stop(): String

    /** Abandons the current utterance. */
    fun cancel() { runCatching { stop() } }

    /** Words the decoder should favour (personal dictionary). Engines that can't bias ignore this. */
    fun setBiasTerms(terms: List<String>) {}

    override fun close()
}
