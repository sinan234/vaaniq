#include <jni.h>
#include <atomic>
#include <string>
#include <vector>
#include "llama.h"

struct Engine {
    llama_model* model = nullptr;
    llama_context* ctx = nullptr;
    std::atomic<bool> cancel{false};
};

extern "C" JNIEXPORT jlong JNICALL
Java_io_github_sinan234_vaaniq_engine_llama_LlamaEngine_nativeLoad(
        JNIEnv* env, jobject, jstring path) {
    const char* p = env->GetStringUTFChars(path, nullptr);
    llama_backend_init();
    auto mparams = llama_model_default_params();
    llama_model* model = llama_model_load_from_file(p, mparams);
    env->ReleaseStringUTFChars(path, p);
    if (!model) return 0;
    auto cparams = llama_context_default_params();
    cparams.n_ctx = 2048;
    cparams.n_batch = 2048;
    cparams.n_threads = 4;
    llama_context* ctx = llama_init_from_model(model, cparams);
    if (!ctx) { llama_model_free(model); return 0; }
    auto* e = new Engine();
    e->model = model; e->ctx = ctx;
    return reinterpret_cast<jlong>(e);
}

extern "C" JNIEXPORT jstring JNICALL
Java_io_github_sinan234_vaaniq_engine_llama_LlamaEngine_nativeGenerate(
        JNIEnv* env, jobject, jlong handle, jstring prompt, jint maxTokens) {
    auto* e = reinterpret_cast<Engine*>(handle);
    if (!e) return env->NewStringUTF("");
    e->cancel = false;
    const char* p = env->GetStringUTFChars(prompt, nullptr);
    std::string text(p);
    env->ReleaseStringUTFChars(prompt, p);
    const llama_vocab* vocab = llama_model_get_vocab(e->model);
    int n = -llama_tokenize(vocab, text.c_str(), (int)text.size(), nullptr, 0, true, true);
    std::vector<llama_token> tokens(n);
    if (llama_tokenize(vocab, text.c_str(), (int)text.size(), tokens.data(), n, true, true) < 0)
        return env->NewStringUTF("");
    llama_memory_clear(llama_get_memory(e->ctx), true);
    llama_batch batch = llama_batch_get_one(tokens.data(), (int)tokens.size());
    std::string out;
    auto sparams = llama_sampler_chain_default_params();
    llama_sampler* sampler = llama_sampler_chain_init(sparams);
    llama_sampler_chain_add(sampler, llama_sampler_init_temp(0.7f));
    llama_sampler_chain_add(sampler, llama_sampler_init_dist(42));
    for (int i = 0; i < maxTokens && !e->cancel; i++) {
        if (llama_decode(e->ctx, batch) != 0) break;
        llama_token tok = llama_sampler_sample(sampler, e->ctx, -1);
        if (llama_vocab_is_eog(vocab, tok)) break;
        char buf[256];
        int len = llama_token_to_piece(vocab, tok, buf, sizeof(buf), 0, true);
        if (len > 0) out.append(buf, len);
        batch = llama_batch_get_one(&tok, 1);
    }
    llama_sampler_free(sampler);
    return env->NewStringUTF(out.c_str());
}

extern "C" JNIEXPORT void JNICALL
Java_io_github_sinan234_vaaniq_engine_llama_LlamaEngine_nativeCancel(
        JNIEnv*, jobject, jlong handle) {
    auto* e = reinterpret_cast<Engine*>(handle);
    if (e) e->cancel = true;
}

extern "C" JNIEXPORT void JNICALL
Java_io_github_sinan234_vaaniq_engine_llama_LlamaEngine_nativeFree(
        JNIEnv*, jobject, jlong handle) {
    auto* e = reinterpret_cast<Engine*>(handle);
    if (!e) return;
    if (e->ctx) llama_free(e->ctx);
    if (e->model) llama_model_free(e->model);
    delete e;
}
