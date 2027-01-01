#include <jni.h>
#include <llama.h>
#include <algorithm>
#include <atomic>
#include <mutex>
#include <string>
#include <vector>

namespace {
std::mutex g_mutex;
llama_model * g_model = nullptr;
llama_context * g_context = nullptr;
bool g_backend_initialized = false;
std::atomic<bool> g_cancel_requested{false};

void throw_java(JNIEnv * env, const std::string & message) {
    jclass type = env->FindClass("java/lang/IllegalStateException");
    if (type != nullptr) env->ThrowNew(type, message.c_str());
}
void release_model() {
    if (g_context) { llama_free(g_context); g_context = nullptr; }
    if (g_model) { llama_model_free(g_model); g_model = nullptr; }
}
bool decode_prompt(const std::vector<llama_token> & tokens) {
    constexpr int32_t capacity = 256;
    llama_batch batch = llama_batch_init(capacity, 0, 1);
    if (!batch.token || !batch.pos || !batch.seq_id) { llama_batch_free(batch); return false; }
    bool ok = true;
    for (size_t offset = 0; offset < tokens.size() && ok; offset += capacity) {
        const int32_t count = static_cast<int32_t>(std::min<size_t>(capacity, tokens.size() - offset));
        batch.n_tokens = count;
        for (int32_t i = 0; i < count; ++i) {
            batch.token[i] = tokens[offset + i];
            batch.pos[i] = static_cast<llama_pos>(offset + i);
            batch.n_seq_id[i] = 1;
            batch.seq_id[i][0] = 0;
            batch.logits[i] = i == count - 1 ? 1 : 0;
        }
        ok = llama_decode(g_context, batch) == 0;
    }
    llama_batch_free(batch);
    return ok;
}
}

extern "C" JNIEXPORT void JNICALL
Java_ai_ava_livevoice_llm_LlamaCppRuntime_nativeCancelGeneration(JNIEnv *, jobject) {
    g_cancel_requested.store(true, std::memory_order_relaxed);
}

extern "C" JNIEXPORT void JNICALL
Java_ai_ava_livevoice_llm_LlamaCppRuntime_nativeResetCancellation(JNIEnv *, jobject) {
    g_cancel_requested.store(false, std::memory_order_relaxed);
}

extern "C" JNIEXPORT jstring JNICALL
Java_ai_ava_livevoice_llm_LlamaCppRuntime_nativeVersion(JNIEnv *env, jobject) {
    const char *version = llama_version();
    return env->NewStringUTF(version ? version : "unknown");
}

extern "C" JNIEXPORT void JNICALL
Java_ai_ava_livevoice_llm_LlamaCppRuntime_nativeLoadModel(JNIEnv *env, jobject, jstring model_path) {
    if (!model_path) { throw_java(env, "مسیر فایل مدل خالی است."); return; }
    const char *path = env->GetStringUTFChars(model_path, nullptr);
    if (!path) return;
    std::lock_guard<std::mutex> lock(g_mutex);
    release_model();
    if (!g_backend_initialized) { llama_backend_init(); g_backend_initialized = true; }
    llama_model_params mp = llama_model_default_params();
    mp.n_gpu_layers = 0;
    g_model = llama_model_load_from_file(path, mp);
    env->ReleaseStringUTFChars(model_path, path);
    if (!g_model) { throw_java(env, "بارگذاری مدل Qwen ناموفق بود؛ فضای آزاد حافظه را بررسی کن."); return; }
    llama_context_params cp = llama_context_default_params();
    cp.n_ctx = 2048;
    cp.n_batch = 256;
    cp.n_ubatch = 128;
    cp.n_threads = 4;
    cp.n_threads_batch = 4;
    g_context = llama_init_from_model(g_model, cp);
    if (!g_context) {
        release_model();
        throw_java(env, "ساخت بافت اجرای مدل ناموفق بود؛ حافظهٔ آزاد کافی نیست.");
    }
}

extern "C" JNIEXPORT jstring JNICALL
Java_ai_ava_livevoice_llm_LlamaCppRuntime_nativeGenerate(JNIEnv *env, jobject, jstring user_text, jint max_tokens) {
    if (!user_text) { throw_java(env, "متن ورودی خالی است."); return nullptr; }
    const char *input = env->GetStringUTFChars(user_text, nullptr);
    if (!input) return nullptr;
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_model || !g_context) {
        env->ReleaseStringUTFChars(user_text, input);
        throw_java(env, "ابتدا مدل Qwen را بارگذاری کن.");
        return nullptr;
    }
    const std::string prompt =
        "<|im_start|>system\nتو آوا هستی، یک دستیار صوتی فارسی. طبیعی، کوتاه، دقیق و دوستانه به فارسی پاسخ بده. "
        "زنجیرهٔ فکر را نمایش نده و فقط پاسخ نهایی را بده. /no_think<|im_end|>\n"
        "<|im_start|>user\n" + std::string(input) + "<|im_end|>\n<|im_start|>assistant\n";
    env->ReleaseStringUTFChars(user_text, input);

    const llama_vocab *vocab = llama_model_get_vocab(g_model);
    std::vector<llama_token> tokens(prompt.size() + 16);
    int32_t n = llama_tokenize(vocab, prompt.c_str(), static_cast<int32_t>(prompt.size()),
                               tokens.data(), static_cast<int32_t>(tokens.size()), false, true);
    if (n < 0) {
        tokens.resize(static_cast<size_t>(-n));
        n = llama_tokenize(vocab, prompt.c_str(), static_cast<int32_t>(prompt.size()),
                           tokens.data(), static_cast<int32_t>(tokens.size()), false, true);
    }
    if (n <= 0 || n >= static_cast<int32_t>(llama_n_ctx(g_context)) - 8) {
        throw_java(env, "طول پیام ورودی برای پنجرهٔ فعلی مدل مناسب نیست.");
        return nullptr;
    }
    tokens.resize(static_cast<size_t>(n));
    llama_memory_clear(llama_get_memory(g_context), true);
    if (!decode_prompt(tokens)) { throw_java(env, "پردازش ورودی توسط موتور Qwen ناموفق بود."); return nullptr; }

    llama_sampler *sampler = llama_sampler_chain_init(llama_sampler_chain_default_params());
    if (!sampler) { throw_java(env, "ساخت نمونه‌گیر مدل ناموفق بود."); return nullptr; }
    llama_sampler_chain_add(sampler, llama_sampler_init_top_k(40));
    llama_sampler_chain_add(sampler, llama_sampler_init_top_p(0.90f, 1));
    llama_sampler_chain_add(sampler, llama_sampler_init_temp(0.70f));
    llama_sampler_chain_add(sampler, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));

    llama_batch batch = llama_batch_init(1, 0, 1);
    std::string output;
    const int limit = std::max(1, std::min(static_cast<int>(max_tokens), 256));
    llama_pos position = static_cast<llama_pos>(tokens.size());
    for (int step = 0; step < limit; ++step) {
        if (g_cancel_requested.load(std::memory_order_relaxed)) break;
        const llama_token token = llama_sampler_sample(sampler, g_context, -1);
        llama_sampler_accept(sampler, token);
        if (llama_vocab_is_eog(vocab, token)) break;
        char piece[512];
        int32_t piece_n = llama_token_to_piece(vocab, token, piece, sizeof(piece), 0, false);
        if (piece_n < 0) {
            std::vector<char> larger(static_cast<size_t>(-piece_n));
            piece_n = llama_token_to_piece(vocab, token, larger.data(), static_cast<int32_t>(larger.size()), 0, false);
            if (piece_n > 0) output.append(larger.data(), static_cast<size_t>(piece_n));
        } else if (piece_n > 0) output.append(piece, static_cast<size_t>(piece_n));
        batch.n_tokens = 1;
        batch.token[0] = token;
        batch.pos[0] = position++;
        batch.n_seq_id[0] = 1;
        batch.seq_id[0][0] = 0;
        batch.logits[0] = 1;
        if (llama_decode(g_context, batch) != 0) break;
    }
    llama_batch_free(batch);
    llama_sampler_free(sampler);
    if (g_cancel_requested.load(std::memory_order_relaxed)) {
        g_cancel_requested.store(false, std::memory_order_relaxed);
        throw_java(env, "پاسخ آوا توسط کاربر متوقف شد.");
        return nullptr;
    }
    return env->NewStringUTF(output.c_str());
}
