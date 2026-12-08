#include <algorithm>
#include "trace_llm.h"

#include <chrono>
#include <cstring>
#include <mutex>
#include <vector>

#include "llama.h"

#pragma GCC diagnostic ignored "-Wdeprecated-declarations"

namespace trace {
namespace {

int64_t now_ms() {
    return std::chrono::duration_cast<std::chrono::milliseconds>(
               std::chrono::steady_clock::now().time_since_epoch()).count();
}

std::once_flag g_backend_once;

// llama.cpp logs prompts at debug level; keep only warnings/errors and never
// forward any text that could contain the user's words.
void quiet_log(ggml_log_level level, const char* msg, void*) {
    (void)msg;
    (void)level;
}

}  // namespace

Llm::~Llm() { unload(); }

void Llm::unload() {
    cached_prefix_.clear();
    cached_prefix_tokens_ = 0;
    std::vector<uint8_t>().swap(prefix_state_);
    if (sampler_) { llama_sampler_free(sampler_); sampler_ = nullptr; }
    if (ctx_) { llama_free(ctx_); ctx_ = nullptr; }
    if (model_) { llama_model_free(model_); model_ = nullptr; }
}

uint64_t Llm::model_bytes() const { return model_ ? llama_model_size(model_) : 0; }

std::string Llm::load(const std::string& path, int n_ctx, int n_threads, float comma_bias) {
    std::call_once(g_backend_once, [] {
        llama_log_set(quiet_log, nullptr);
        llama_backend_init();
    });
    unload();
    if (n_ctx < 256 || n_ctx > 8192) return "invalid context size";
    if (n_threads < 1 || n_threads > 16) return "invalid thread count";
    if (!(comma_bias >= -4.0f && comma_bias <= 4.0f)) return "invalid comma bias";

    llama_model_params mp = llama_model_default_params();
    mp.load_mode = LLAMA_LOAD_MODE_MMAP;  // weights are paged in from the file, not copied
    mp.n_gpu_layers = 0;     // CPU only
    // Don't make a second, repacked copy of the weights in RAM: keeps memory close
    // to the file size, which is what the RAM budget promises.
    mp.use_extra_bufts = false;
    model_ = llama_model_load_from_file(path.c_str(), mp);
    if (!model_) return "could not load model file";

    llama_context_params cp = llama_context_default_params();
    cp.n_ctx = static_cast<uint32_t>(n_ctx);
    cp.n_batch = 256;
    cp.n_ubatch = 128;      // smaller compute buffers; prompts here are short
    cp.n_threads = n_threads;
    cp.n_threads_batch = n_threads;
    cp.no_perf = true;
    ctx_ = llama_init_from_model(model_, cp);
    if (!ctx_) { unload(); return "could not create context"; }

    llama_sampler_chain_params sp = llama_sampler_chain_default_params();
    sp.no_perf = true;
    sampler_ = llama_sampler_chain_init(sp);
    if (comma_bias != 0.0f) {
        // Models fine-tuned for Trace's punctuation are a little shy of commas; a small bias on the ","
        // token (looked up in this model's own vocab) evens that out. Skipped if "," isn't one token.
        const llama_vocab* vocab = llama_model_get_vocab(model_);
        llama_token comma[4];
        if (llama_tokenize(vocab, ",", 1, comma, 4, false, false) == 1) {
            llama_logit_bias bias{comma[0], comma_bias};
            llama_sampler_chain_add(sampler_, llama_sampler_init_logit_bias(llama_vocab_n_tokens(vocab), 1, &bias));
        }
    }
    llama_sampler_chain_add(sampler_, llama_sampler_init_greedy());

    const char* tmpl = llama_model_chat_template(model_, nullptr);
    qwen3_ = tmpl && std::strstr(tmpl, "<think>") != nullptr;
    // "/no_think" is a Qwen3-only switch; Qwen3.5 copies it into its answer. The empty think block
    // below works for every template with <think>.
    char arch[64] = {0};
    llama_model_meta_val_str(model_, "general.architecture", arch, sizeof(arch));
    no_think_switch_ = qwen3_ && (std::strcmp(arch, "qwen3") == 0 || std::strcmp(arch, "qwen3moe") == 0);
    n_ctx_ = n_ctx;
    return "";
}

// llama_decode takes at most n_batch tokens per call (more aborts the process), so long
// prompts — e.g. a system prompt with many dictionary terms — are fed in n_batch pieces.
bool Llm::decode_all(std::vector<int32_t>& toks) {
    const int step = static_cast<int>(llama_n_batch(ctx_));
    for (size_t i = 0; i < toks.size(); i += static_cast<size_t>(step)) {
        const int n = static_cast<int>(std::min(toks.size() - i, static_cast<size_t>(step)));
        if (llama_decode(ctx_, llama_batch_get_one(toks.data() + i, n)) != 0) return false;
    }
    return true;
}

std::string Llm::complete(const std::string& system_prompt, const std::string& text,
                          int max_tokens, int64_t timeout_ms, LlmStats* stats) {
    LlmStats local;
    LlmStats& st = stats ? *stats : local;
    if (!ctx_ || !model_) return "";
    if (max_tokens < 1) return "";
    const llama_vocab* vocab = llama_model_get_vocab(model_);

    // Build the chat prompt with the model's own template.
    std::string user = text;
    if (no_think_switch_) user += " /no_think";
    llama_chat_message msgs[2] = {{"system", system_prompt.c_str()}, {"user", user.c_str()}};
    const char* tmpl = llama_model_chat_template(model_, nullptr);
    std::vector<char> buf(system_prompt.size() + user.size() + 1024);
    int n = llama_chat_apply_template(tmpl, msgs, 2, true, buf.data(), static_cast<int32_t>(buf.size()));
    if (n < 0) return "";
    if (static_cast<size_t>(n) > buf.size()) {
        buf.resize(static_cast<size_t>(n) + 1);
        n = llama_chat_apply_template(tmpl, msgs, 2, true, buf.data(), static_cast<int32_t>(buf.size()));
        if (n < 0 || static_cast<size_t>(n) > buf.size()) return "";
    }
    std::string prompt(buf.data(), static_cast<size_t>(n));
    if (qwen3_) prompt += "<think>\n\n</think>\n\n";  // empty thinking block = answer directly

    // The chat prompt = [constant prefix: system prompt + user-turn opener] + [text + closers].
    // Find where the user's text starts so the prefix can be reused from the KV cache.
    const size_t text_pos = prompt.find(user);
    if (text_pos == std::string::npos) return "";
    const std::string prefix = prompt.substr(0, text_pos);
    std::string rest = prompt.substr(text_pos);

    auto tokenize = [&](const std::string& s, bool add_bos, std::vector<llama_token>& out) -> bool {
        int n = -llama_tokenize(vocab, s.c_str(), static_cast<int32_t>(s.size()), nullptr, 0, add_bos, true);
        if (n <= 0 || n > n_ctx_) return false;
        out.resize(static_cast<size_t>(n));
        return llama_tokenize(vocab, s.c_str(), static_cast<int32_t>(s.size()), out.data(), n, add_bos, true) == n;
    };

    llama_memory_t mem = llama_get_memory(ctx_);
    llama_sampler_reset(sampler_);
    const int64_t t0 = now_ms();
    if (prefix != cached_prefix_ || cached_prefix_tokens_ == 0) {
        llama_memory_clear(mem, true);
        std::vector<llama_token> ptoks;
        if (!tokenize(prefix, true, ptoks)) return "";
        if (!decode_all(ptoks)) {
            cached_prefix_.clear(); cached_prefix_tokens_ = 0; return "";
        }
        cached_prefix_ = prefix;
        cached_prefix_tokens_ = static_cast<int>(ptoks.size());
        // Only hybrid/recurrent models need the snapshot; plain attention models drop the tail cheaply.
        const bool stateful = llama_model_is_recurrent(model_) || llama_model_is_hybrid(model_);
        prefix_state_.resize(stateful ? llama_state_seq_get_size(ctx_, 0) : 0);
        if (!prefix_state_.empty() &&
            llama_state_seq_get_data(ctx_, prefix_state_.data(), prefix_state_.size(), 0) != prefix_state_.size()) {
            prefix_state_.clear();
        }
    } else if (!llama_memory_seq_rm(mem, 0, cached_prefix_tokens_, -1)) {
        // Hybrid/recurrent models can't drop just the previous dictation: without this, the previous
        // dictation's state leaked into the next answer (found Nov 30 with Qwen3.5: every answer repeated
        // the first). Restore the snapshot taken right after the prefix; if that fails, start over.
        llama_memory_clear(mem, true);
        bool restored = !prefix_state_.empty() &&
            llama_state_seq_set_data(ctx_, prefix_state_.data(), prefix_state_.size(), 0) > 0;
        if (!restored) {
            cached_prefix_.clear(); cached_prefix_tokens_ = 0; prefix_state_.clear();
            std::vector<llama_token> ptoks;
            if (!tokenize(prefix, true, ptoks) || !decode_all(ptoks)) return "";
            cached_prefix_ = prefix; cached_prefix_tokens_ = static_cast<int>(ptoks.size());
        }
    }
    std::vector<llama_token> tokens;
    if (!tokenize(rest, false, tokens)) return "";
    const int n_tok = static_cast<int>(tokens.size());
    if (cached_prefix_tokens_ + n_tok + max_tokens >= n_ctx_) return "";
    st.prompt_tokens = cached_prefix_tokens_ + n_tok;
    if (!decode_all(tokens)) {
        cached_prefix_.clear(); cached_prefix_tokens_ = 0; return "";
    }
    st.prefill_ms = now_ms() - t0;

    std::string out;
    char piece[256];
    const int64_t t1 = now_ms();
    for (int i = 0; i < max_tokens; ++i) {
        if (timeout_ms > 0 && now_ms() - t0 > timeout_ms) { st.timed_out = true; break; }
        llama_token tok = llama_sampler_sample(sampler_, ctx_, -1);
        if (llama_vocab_is_eog(vocab, tok)) { st.finished = true; break; }
        int len = llama_token_to_piece(vocab, tok, piece, sizeof(piece), 0, false);
        if (len < 0 || len > static_cast<int>(sizeof(piece))) break;
        out.append(piece, static_cast<size_t>(len));
        st.output_tokens++;
        llama_token next = tok;
        if (llama_decode(ctx_, llama_batch_get_one(&next, 1)) != 0) break;
    }
    st.decode_ms = now_ms() - t1;
    // Wipe the token buffers that held the user's text.
    std::fill(tokens.begin(), tokens.end(), 0);
    std::fill(prompt.begin(), prompt.end(), '\0');
    std::fill(rest.begin(), rest.end(), '\0');
    std::fill(user.begin(), user.end(), '\0');
    std::memset(piece, 0, sizeof(piece));
    return out;
}

}  // namespace trace
