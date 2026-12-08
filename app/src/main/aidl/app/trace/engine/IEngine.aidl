package app.trace.engine;

import app.trace.engine.IEngineCallback;

/**
 * The speech engine lives in its own process (":engine") so a native crash in
 * ONNX Runtime can never take down the bubble or the app. All calls are oneway
 * and are processed in order on a single engine thread.
 */
oneway interface IEngine {
    void setCallback(IEngineCallback cb);
    void load(String engineKey);
    void start(int utterance);
    void feed(int utterance, in float[] pcm);
    void stop(int utterance);
    void cancel(int utterance);
    void setBiasTerms(in List<String> terms);
    void selfTest(in float[] pcm);
}
