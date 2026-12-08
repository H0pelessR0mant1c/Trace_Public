// JNI bridge for app.trace.llm.NativeLlm. One model per process (the :llm process).
#include <jni.h>
#include <memory>
#include <mutex>
#include <string>
#include <vector>

#include "trace_llm.h"

namespace {
std::mutex g_mu;
std::unique_ptr<trace::Llm> g_llm;

std::string to_utf8(JNIEnv* env, jstring s) {
    if (!s) return {};
    const jsize len = env->GetStringUTFLength(s);
    if (len < 0 || len > (1 << 20)) return {};  // 1 MB cap on inputs
    const char* c = env->GetStringUTFChars(s, nullptr);
    if (!c) return {};
    std::string out(c, static_cast<size_t>(len));
    env->ReleaseStringUTFChars(s, c);
    return out;
}

// Modified UTF-8 (what NewStringUTF wants) can't take 4-byte sequences; build via UTF-16.
jstring from_utf8(JNIEnv* env, const std::string& s) {
    std::vector<jchar> u16;
    u16.reserve(s.size());
    size_t i = 0;
    while (i < s.size()) {
        unsigned char c = static_cast<unsigned char>(s[i]);
        uint32_t cp; size_t n;
        if (c < 0x80) { cp = c; n = 1; }
        else if ((c >> 5) == 0x6) { cp = c & 0x1F; n = 2; }
        else if ((c >> 4) == 0xE) { cp = c & 0x0F; n = 3; }
        else if ((c >> 3) == 0x1E) { cp = c & 0x07; n = 4; }
        else { ++i; continue; }  // invalid lead byte: skip
        if (i + n > s.size()) break;
        bool ok = true;
        for (size_t k = 1; k < n; ++k) {
            unsigned char cc = static_cast<unsigned char>(s[i + k]);
            if ((cc >> 6) != 0x2) { ok = false; break; }
            cp = (cp << 6) | (cc & 0x3F);
        }
        i += ok ? n : 1;
        if (!ok) continue;
        if (cp >= 0x10000) {
            cp -= 0x10000;
            u16.push_back(static_cast<jchar>(0xD800 + (cp >> 10)));
            u16.push_back(static_cast<jchar>(0xDC00 + (cp & 0x3FF)));
        } else {
            u16.push_back(static_cast<jchar>(cp));
        }
    }
    return env->NewString(u16.data(), static_cast<jsize>(u16.size()));
}
}  // namespace

extern "C" {

JNIEXPORT jstring JNICALL
Java_app_trace_llm_NativeLlm_nativeLoad(JNIEnv* env, jclass, jstring path, jint n_ctx, jint n_threads, jfloat comma_bias) {
    std::lock_guard<std::mutex> lock(g_mu);
    if (!g_llm) g_llm = std::make_unique<trace::Llm>();
    std::string err = g_llm->load(to_utf8(env, path), n_ctx, n_threads, comma_bias);
    return env->NewStringUTF(err.c_str());
}

JNIEXPORT jstring JNICALL
Java_app_trace_llm_NativeLlm_nativeComplete(JNIEnv* env, jclass, jstring system, jstring text,
                                            jint max_tokens, jlong timeout_ms, jlongArray stats_out) {
    std::lock_guard<std::mutex> lock(g_mu);
    if (!g_llm || !g_llm->loaded()) return env->NewStringUTF("");
    trace::LlmStats st;
    std::string sys = to_utf8(env, system);
    std::string in = to_utf8(env, text);
    std::string out = g_llm->complete(sys, in, max_tokens, timeout_ms, &st);
    std::fill(in.begin(), in.end(), '\0');
    if (stats_out && env->GetArrayLength(stats_out) >= 6) {
        jlong v[6] = {st.prompt_tokens, st.output_tokens, st.prefill_ms, st.decode_ms, st.timed_out ? 1 : 0, st.finished ? 1 : 0};
        env->SetLongArrayRegion(stats_out, 0, 6, v);
    }
    jstring result = from_utf8(env, out);
    std::fill(out.begin(), out.end(), '\0');
    return result;
}

JNIEXPORT jlong JNICALL
Java_app_trace_llm_NativeLlm_nativeModelBytes(JNIEnv*, jclass) {
    std::lock_guard<std::mutex> lock(g_mu);
    return g_llm ? static_cast<jlong>(g_llm->model_bytes()) : 0;
}

JNIEXPORT void JNICALL
Java_app_trace_llm_NativeLlm_nativeUnload(JNIEnv*, jclass) {
    std::lock_guard<std::mutex> lock(g_mu);
    if (g_llm) g_llm->unload();
}

}  // extern "C"
