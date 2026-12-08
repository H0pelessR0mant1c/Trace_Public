package app.trace.llm;

import app.trace.llm.ILlmCallback;

/** On-device cleanup model in its own ":llm" process. All calls are queued in order. */
oneway interface ILlm {
    void setCallback(ILlmCallback cb);
    void load(String modelId);
    void clean(int requestId, String systemPrompt, String text, int maxTokens, long timeoutMs);
    void unload();
}
