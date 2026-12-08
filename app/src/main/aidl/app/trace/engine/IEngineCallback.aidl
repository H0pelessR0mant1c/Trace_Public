package app.trace.engine;

oneway interface IEngineCallback {
    /** state: 0 unloaded, 1 loading, 2 ready, 3 error. */
    void onLoadState(int state, float progress, String engineKey, String message);
    void onPartial(int utterance, String text);
    void onFinal(int utterance, String text, long decodeMs, int enginePssMb);
    void onSelfTest(String text, long decodeMs, String error);
    /** A model finished loading: its id, RAM it added (PSS, MB) and whether it streams text. */
    void onLoaded(String modelId, int ramMb, boolean streaming);
}
