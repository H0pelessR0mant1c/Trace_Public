package app.trace.engine

import app.trace.models.CatalogModel
import app.trace.models.ModelRuntime
import java.io.File

object EngineFactory {
    /** [threads]: the phone's fast cores (DeviceProfile.inferenceThreads), 2–4. */
    fun create(model: CatalogModel, dir: File, threads: Int = 4): SpeechEngine = when (model.runtime) {
        ModelRuntime.MOONSHINE -> MoonshineEngine(model.id, model.moonshineArch, dir)
        ModelRuntime.SHERPA_TRANSDUCER -> ParakeetEngine(model.id, dir, threads)
        ModelRuntime.LLAMA -> error("${model.id} is not a speech model")
    }
}
