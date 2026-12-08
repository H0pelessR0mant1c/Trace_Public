package app.trace.llm

/** JNI bridge to app/src/main/cpp/jni_llm.cpp (llama.cpp, pinned b12465). */
internal object NativeLlm {
    init { System.loadLibrary("tracellm") }
    @JvmStatic external fun nativeLoad(path: String, nCtx: Int, nThreads: Int, commaBias: Float): String
    @JvmStatic external fun nativeComplete(system: String, text: String, maxTokens: Int, timeoutMs: Long, statsOut: LongArray): String
    @JvmStatic external fun nativeModelBytes(): Long
    @JvmStatic external fun nativeUnload()
}
