package app.trace.engine

import ai.moonshine.voice.JNI

/**
 * Native libraries. All speech engines share ONE ONNX Runtime (official 1.32.0);
 * Moonshine and sherpa-onnx were re-pointed at it at build time (see
 * app/build.gradle.kts, FetchNativeTask). Loading it first is not required (the
 * dynamic linker resolves it), but doing so gives a clear error if it is missing.
 */
object NativeLibs {
    const val ORT_VERSION = "1.32.0"
    @Volatile private var ort = false
    @Volatile private var moonshine = false

    @Synchronized fun loadOrt() {
        if (ort) return
        System.loadLibrary("onnxruntime")
        ort = true
    }

    @Synchronized fun loadMoonshine() {
        loadOrt()
        if (moonshine) return
        JNI.ensureLibraryLoaded()
        moonshine = true
    }
}
