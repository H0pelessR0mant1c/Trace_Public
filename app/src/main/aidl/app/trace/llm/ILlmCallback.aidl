package app.trace.llm;

oneway interface ILlmCallback {
    /** state: 0 unloaded, 1 loading, 2 ready, 3 error. */
    void onState(int state, String modelId, String message, int ramMb);
    /** stats: promptTokens, outputTokens, prefillMs, decodeMs, timedOut(0/1). */
    void onResult(int requestId, String text, in long[] stats);
}
