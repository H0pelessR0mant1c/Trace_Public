// Desktop vetting harness: runs exactly trace_llm.cpp against a GGUF file.
// usage: vet_llm <model.gguf> <system-prompt-file> <input text...>
#include <cstdio>
#include <cstdlib>
#include <fstream>
#include <sstream>
#include "trace_llm.h"
int main(int argc, char** argv) {
    if (argc < 4) { std::fprintf(stderr, "usage: vet_llm model.gguf system.txt text\n"); return 2; }
    std::ifstream f(argv[2]); std::stringstream ss; ss << f.rdbuf();
    trace::Llm llm;
    const char* ctx_env = std::getenv("VET_CTX");
    const char* th_env = std::getenv("VET_THREADS");
    const char* bias_env = std::getenv("VET_COMMA_BIAS");
    std::string err = llm.load(argv[1], ctx_env ? std::atoi(ctx_env) : 512, th_env ? std::atoi(th_env) : 4,
                               bias_env ? static_cast<float>(std::atof(bias_env)) : 0.0f);
    if (!err.empty()) { std::fprintf(stderr, "load error: %s\n", err.c_str()); return 1; }
    for (int i = 3; i < argc; ++i) {
        trace::LlmStats st;
        std::string out = llm.complete(ss.str(), argv[i], 160, 30000, &st);
        std::printf("IN : %s\nOUT: %s\n    prompt=%d out=%d prefill=%lldms decode=%lldms timeout=%d finished=%d\n",
                    argv[i], out.c_str(), st.prompt_tokens, st.output_tokens,
                    (long long)st.prefill_ms, (long long)st.decode_ms, st.timed_out ? 1 : 0, st.finished ? 1 : 0);
    }
    return 0;
}
