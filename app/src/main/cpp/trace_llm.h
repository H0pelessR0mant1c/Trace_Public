// Trace on-device cleanup model: a thin, bounds-checked layer over llama.cpp.
// Shared by the Android JNI wrapper (jni_llm.cpp) and the desktop vetting harness.
#pragma once
#include <vector>
#include <cstdint>
#include <string>

struct llama_model;
struct llama_context;
struct llama_sampler;

namespace trace {

struct LlmStats {
    int prompt_tokens = 0;
    int output_tokens = 0;
    int64_t prefill_ms = 0;
    int64_t decode_ms = 0;
    bool timed_out = false;
    bool finished = false;  // the model ended its answer itself (end-of-text token)
};

class Llm {
public:
    ~Llm();
    // Returns an empty string on success, otherwise an error message.
    // comma_bias: added to the "," token's logit (0 = none). Set per model in the catalog.
    std::string load(const std::string& path, int n_ctx, int n_threads, float comma_bias = 0.0f);
    bool loaded() const { return ctx_ != nullptr; }
    // Rewrites `text` following `system_prompt`. Greedy decoding (deterministic).
    // Stops at end-of-generation, `max_tokens`, or `timeout_ms`.
    std::string complete(const std::string& system_prompt, const std::string& text,
                         int max_tokens, int64_t timeout_ms, LlmStats* stats);
    uint64_t model_bytes() const;
    void unload();

private:
    bool decode_all(std::vector<int32_t>& toks);  // llama_token
    llama_model* model_ = nullptr;
    llama_context* ctx_ = nullptr;
    llama_sampler* sampler_ = nullptr;
    bool qwen3_ = false;   // template uses <think> blocks: disable thinking
    int n_ctx_ = 0;
    // Prefix cache: the KV entries for the (long, constant) system prompt are kept
    // between requests, so each dictation only processes its own few tokens.
    std::string cached_prefix_;
    int cached_prefix_tokens_ = 0;
    // Snapshot of the model state right after the cached prefix. Hybrid models (Qwen3.5, LFM2, Granite-H)
    // keep a recurrent state that can't be partially removed, so the prefix is restored from this instead.
    std::vector<uint8_t> prefix_state_;
    bool no_think_switch_ = false;
};

}  // namespace trace
