#include <jni.h>
#include <android/log.h>

#include <algorithm>
#include <atomic>
#include <cstdint>
#include <cstring>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

#include "llama.h"

#define LOG_TAG "LocalDocLlama"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

std::once_flag g_backend_init_flag;
std::mutex g_engine_mutex;

llama_model* g_model = nullptr;
llama_context* g_ctx = nullptr;
std::string g_model_path;
std::string g_cached_template;
std::atomic<bool> g_stop_requested{false};
std::atomic<bool> g_is_generating{false};

void clear_context_memory(llama_context* ctx, bool clear_data = true) {
    if (ctx != nullptr) {
        llama_memory_t mem = llama_get_memory(ctx);
        if (mem != nullptr) {
            llama_memory_clear(mem, clear_data);
        }
    }
}

const llama_vocab* get_model_vocab(const llama_model* model) {
    return llama_model_get_vocab(model);
}

std::string read_meta_string(const llama_model* model, const char* key) {
    char buf[512];
    std::memset(buf, 0, sizeof(buf));
    int32_t len = llama_model_meta_val_str(model, key, buf, sizeof(buf));
    if (len <= 0) {
        return "";
    }
    if (static_cast<size_t>(len) >= sizeof(buf)) {
        std::vector<char> large(static_cast<size_t>(len) + 2, 0);
        len = llama_model_meta_val_str(model, key, large.data(), large.size());
        if (len > 0) {
            return std::string(large.data(), static_cast<size_t>(len));
        }
        return "";
    }
    return std::string(buf, static_cast<size_t>(len));
}

std::string resolve_chat_template(const llama_model* model) {
    // CRITICAL: Always query llama_model_chat_template(model, nullptr) first.
    // Newer llama.cpp releases fall back to ChatML when nullptr is passed directly
    // to llama_chat_apply_template().
    const char* embedded = llama_model_chat_template(model, nullptr);
    if (embedded != nullptr && std::strlen(embedded) > 0) {
        return std::string(embedded);
    }

    std::string meta_tmpl = read_meta_string(model, "tokenizer.chat_template");
    if (!meta_tmpl.empty()) {
        return meta_tmpl;
    }

    // Family fallback derived from GGUF architecture metadata
    std::string arch = read_meta_string(model, "general.architecture");
    std::string name = read_meta_string(model, "general.name");
    std::string combined = arch + " " + name;
    std::transform(combined.begin(), combined.end(), combined.begin(), ::tolower);

    if (combined.find("gemma") != std::string::npos) return "gemma";
    if (combined.find("phi-3") != std::string::npos || combined.find("phi3") != std::string::npos) return "phi3";
    if (combined.find("phi-4") != std::string::npos || combined.find("phi4") != std::string::npos) return "chatml";
    if (combined.find("mistral") != std::string::npos) return "mistral-v0.3";
    if (combined.find("llama-4") != std::string::npos || combined.find("llama4") != std::string::npos) return "llama4";
    if (combined.find("llama") != std::string::npos) return "llama3";
    if (combined.find("granite") != std::string::npos) return "granite";
    if (combined.find("deepseek") != std::string::npos) return "deepseek3";
    if (combined.find("qwen") != std::string::npos || combined.find("smollm") != std::string::npos || combined.find("lfm") != std::string::npos) return "chatml";
    return "chatml";
}

// Compute the length of valid complete UTF-8 prefix bytes so we never pass a
// split multibyte sequence into JNI NewStringUTF (which aborts CheckJNI).
size_t valid_utf8_prefix_len(const std::string& bytes) {
    size_t i = 0;
    const size_t n = bytes.size();
    while (i < n) {
        const unsigned char c = static_cast<unsigned char>(bytes[i]);
        size_t char_len = 0;
        if ((c & 0x80) == 0x00) {
            char_len = 1;
        } else if ((c & 0xE0) == 0xC0) {
            char_len = 2;
        } else if ((c & 0xF0) == 0xE0) {
            char_len = 3;
        } else if ((c & 0xF8) == 0xF0) {
            char_len = 4;
        } else {
            // Invalid leading byte; skip it safely
            i += 1;
            continue;
        }
        if (i + char_len > n) {
            break; // Incomplete trailing multibyte character; wait for next token
        }
        i += char_len;
    }
    return i;
}

// Convert UTF-8 std::string to jstring safely via java.lang.String(byte[], UTF_8)
// avoiding Modified UTF-8 issues on 4-byte emoji characters.
jstring to_java_utf8_string(JNIEnv* env, const char* data, size_t len) {
    jbyteArray arr = env->NewByteArray(static_cast<jsize>(len));
    if (arr == nullptr) return nullptr;
    if (len > 0) {
        env->SetByteArrayRegion(arr, 0, static_cast<jsize>(len), reinterpret_cast<const jbyte*>(data));
    }
    static jclass string_class = nullptr;
    static jmethodID string_ctor = nullptr;
    if (string_class == nullptr) {
        jclass local = env->FindClass("java/lang/String");
        string_class = reinterpret_cast<jclass>(env->NewGlobalRef(local));
        env->DeleteLocalRef(local);
        string_ctor = env->GetMethodID(string_class, "<init>", "([BLjava/lang/String;)V");
    }
    jstring charset = env->NewStringUTF("UTF-8");
    jstring result = reinterpret_cast<jstring>(env->NewObject(string_class, string_ctor, arr, charset));
    env->DeleteLocalRef(charset);
    env->DeleteLocalRef(arr);
    return result;
}

std::string from_java_string(JNIEnv* env, jstring jstr) {
    if (jstr == nullptr) return "";
    const char* chars = env->GetStringUTFChars(jstr, nullptr);
    if (chars == nullptr) return "";
    std::string out(chars);
    env->ReleaseStringUTFChars(jstr, chars);
    return out;
}

void llama_log_callback(ggml_log_level level, const char* text, void* /*user_data*/) {
    if (text == nullptr) return;
    switch (level) {
        case GGML_LOG_LEVEL_ERROR:
            __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, "%s", text);
            break;
        case GGML_LOG_LEVEL_WARN:
            __android_log_print(ANDROID_LOG_WARN, LOG_TAG, "%s", text);
            break;
        default:
            break;
    }
}

void ensure_backend_initialized() {
    std::call_once(g_backend_init_flag, []() {
        llama_log_set(llama_log_callback, nullptr);
        llama_backend_init();
        LOGI("llama.cpp backend initialized");
    });
}

void unload_locked() {
    if (g_ctx != nullptr) {
        llama_free(g_ctx);
        g_ctx = nullptr;
    }
    if (g_model != nullptr) {
        llama_model_free(g_model);
        g_model = nullptr;
    }
    g_model_path.clear();
    g_cached_template.clear();
}

std::string apply_template_safe(
    const std::string& tmpl,
    const std::vector<llama_chat_message>& messages,
    bool add_assistant
) {
    size_t estimated = 256;
    for (const auto& m : messages) {
        estimated += (m.content ? std::strlen(m.content) : 0) * 2 + 64;
    }
    std::vector<char> buffer(estimated);

    int32_t written = llama_chat_apply_template(
        tmpl.empty() ? nullptr : tmpl.c_str(),
        messages.data(),
        messages.size(),
        add_assistant,
        buffer.data(),
        static_cast<int32_t>(buffer.size())
    );

    if (written > static_cast<int32_t>(buffer.size())) {
        buffer.resize(static_cast<size_t>(written) + 16);
        written = llama_chat_apply_template(
            tmpl.empty() ? nullptr : tmpl.c_str(),
            messages.data(),
            messages.size(),
            add_assistant,
            buffer.data(),
            static_cast<int32_t>(buffer.size())
        );
    }

    if (written < 0) {
        // Fallback to ChatML built-in template if model's custom Jinja template
        // uses syntax unsupported by llama_chat_apply_template's C parser.
        LOGW("Custom template rejected by llama_chat_apply_template (%d); falling back to chatml", written);
        buffer.assign(estimated * 2, 0);
        written = llama_chat_apply_template(
            "chatml",
            messages.data(),
            messages.size(),
            add_assistant,
            buffer.data(),
            static_cast<int32_t>(buffer.size())
        );
    }

    if (written <= 0) {
        std::string plain;
        for (const auto& m : messages) {
            plain += m.role;
            plain += ": ";
            plain += m.content;
            plain += "\n\n";
        }
        if (add_assistant) {
            plain += "assistant: ";
        }
        return plain;
    }

    return std::string(buffer.data(), static_cast<size_t>(written));
}

std::string build_quantization_label(const llama_model* model) {
    char desc[256];
    std::memset(desc, 0, sizeof(desc));
    llama_model_desc(model, desc, sizeof(desc));
    return std::string(desc);
}

} // namespace

extern "C" {

JNIEXPORT jboolean JNICALL
Java_com_localdoc_ai_data_llm_LlamaEngine_nativeLoadModel(
    JNIEnv* env,
    jobject /*thiz*/,
    jstring jModelPath,
    jint nCtx,
    jint nThreads,
    jint nBatch,
    jboolean useQ8KvCache
) {
    std::lock_guard<std::mutex> lock(g_engine_mutex);
    ensure_backend_initialized();

    const std::string path = from_java_string(env, jModelPath);
    if (path.empty()) {
        LOGE("Empty model path");
        return JNI_FALSE;
    }

    unload_locked();

    // 6GB / Low-RAM optimization: strictly use mmap (stream weights from storage on demand)
    // and never mlock (which pins weights into physical RAM and triggers Android LMK).
    llama_model_params mparams = llama_model_default_params();
    mparams.load_mode = LLAMA_LOAD_MODE_MMAP;
    mparams.n_gpu_layers = 0; // Safe CPU inference across all Android SoCs

    LOGI("Loading model via mmap (no mlock): %s", path.c_str());
    llama_model* model = llama_model_load_from_file(path.c_str(), mparams);
    if (model == nullptr) {
        LOGE("Failed to load GGUF model: %s", path.c_str());
        return JNI_FALSE;
    }

    const int32_t clamped_ctx = std::clamp(static_cast<int32_t>(nCtx), 256, 4096);
    const int32_t clamped_batch = std::clamp(static_cast<int32_t>(nBatch), 32, 256);
    const int32_t hw_cores = static_cast<int32_t>(std::max(1u, std::thread::hardware_concurrency()));
    const int32_t clamped_threads = std::clamp(static_cast<int32_t>(nThreads), 1, hw_cores);

    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx = static_cast<uint32_t>(clamped_ctx);
    cparams.n_batch = static_cast<uint32_t>(std::min(clamped_batch, clamped_ctx));
    cparams.n_ubatch = cparams.n_batch;
    cparams.n_threads = clamped_threads;
    cparams.n_threads_batch = clamped_threads;

    if (useQ8KvCache == JNI_TRUE) {
        // Halves KV cache RAM usage on low-memory devices; flash attention enabled for quantized V cache
        cparams.type_k = GGML_TYPE_Q8_0;
        cparams.type_v = GGML_TYPE_Q8_0;
        cparams.flash_attn_type = LLAMA_FLASH_ATTN_TYPE_ENABLED;
    } else {
        cparams.type_k = GGML_TYPE_F16;
        cparams.type_v = GGML_TYPE_F16;
        cparams.flash_attn_type = LLAMA_FLASH_ATTN_TYPE_DISABLED;
    }

    llama_context* ctx = llama_init_from_model(model, cparams);
    if (ctx == nullptr && useQ8KvCache == JNI_TRUE) {
        // Safe fallback if a model architecture does not support Q8_0 KV / flash attention
        LOGW("Q8_0 KV + flash_attn context init failed; retrying with F16 KV at lean n_ctx/n_batch");
        cparams.type_k = GGML_TYPE_F16;
        cparams.type_v = GGML_TYPE_F16;
        cparams.flash_attn_type = LLAMA_FLASH_ATTN_TYPE_DISABLED;
        cparams.n_ctx = static_cast<uint32_t>(std::min(clamped_ctx, 512));
        cparams.n_batch = static_cast<uint32_t>(std::min(clamped_batch, 64));
        cparams.n_ubatch = cparams.n_batch;
        ctx = llama_init_from_model(model, cparams);
    }

    if (ctx == nullptr) {
        LOGE("Failed to allocate llama_context (n_ctx=%d, n_batch=%d)", clamped_ctx, clamped_batch);
        llama_model_free(model);
        return JNI_FALSE;
    }

    g_model = model;
    g_ctx = ctx;
    g_model_path = path;
    g_cached_template = resolve_chat_template(model);
    LOGI("Model loaded successfully. n_ctx=%u n_batch=%u q8kv=%d threads=%d",
         llama_n_ctx(ctx), llama_n_batch(ctx), (cparams.type_k == GGML_TYPE_Q8_0) ? 1 : 0, clamped_threads);
    return JNI_TRUE;
}

JNIEXPORT void JNICALL
Java_com_localdoc_ai_data_llm_LlamaEngine_nativeUnloadModel(JNIEnv* /*env*/, jobject /*thiz*/) {
    g_stop_requested.store(true);
    std::lock_guard<std::mutex> lock(g_engine_mutex);
    unload_locked();
    LOGI("Model unloaded and memory released");
}

JNIEXPORT void JNICALL
Java_com_localdoc_ai_data_llm_LlamaEngine_nativeClearKvCache(
    JNIEnv* /*env*/,
    jobject /*thiz*/,
    jboolean clearData
) {
    std::lock_guard<std::mutex> lock(g_engine_mutex);
    if (g_ctx != nullptr) {
        clear_context_memory(g_ctx, clearData == JNI_TRUE);
        LOGI("KV cache cleared (fullReset=%d)", clearData == JNI_TRUE ? 1 : 0);
    }
}

JNIEXPORT void JNICALL
Java_com_localdoc_ai_data_llm_LlamaEngine_nativeStopGeneration(JNIEnv* /*env*/, jobject /*thiz*/) {
    g_stop_requested.store(true);
}

JNIEXPORT jboolean JNICALL
Java_com_localdoc_ai_data_llm_LlamaEngine_nativeIsModelLoaded(JNIEnv* /*env*/, jobject /*thiz*/) {
    std::lock_guard<std::mutex> lock(g_engine_mutex);
    return (g_model != nullptr && g_ctx != nullptr) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_localdoc_ai_data_llm_LlamaEngine_nativeUpdateThreads(
    JNIEnv* /*env*/,
    jobject /*thiz*/,
    jint nThreads
) {
    std::lock_guard<std::mutex> lock(g_engine_mutex);
    if (g_ctx != nullptr) {
        const int32_t hw = static_cast<int32_t>(std::max(1u, std::thread::hardware_concurrency()));
        const int32_t clamped = std::clamp(static_cast<int32_t>(nThreads), 1, hw);
        llama_set_n_threads(g_ctx, clamped, clamped);
    }
}

JNIEXPORT jstring JNICALL
Java_com_localdoc_ai_data_llm_LlamaEngine_nativeGetLoadedModelTemplate(JNIEnv* env, jobject /*thiz*/) {
    std::lock_guard<std::mutex> lock(g_engine_mutex);
    return to_java_utf8_string(env, g_cached_template.data(), g_cached_template.size());
}

JNIEXPORT jobject JNICALL
Java_com_localdoc_ai_data_llm_LlamaEngine_nativeGetLoadedModelInfo(JNIEnv* env, jobject /*thiz*/) {
    std::lock_guard<std::mutex> lock(g_engine_mutex);
    if (g_model == nullptr) return nullptr;

    std::string arch = read_meta_string(g_model, "general.architecture");
    std::string name = read_meta_string(g_model, "general.name");
    std::string desc = build_quantization_label(g_model);
    uint64_t params = llama_model_n_params(g_model);
    int32_t train_ctx = llama_model_n_ctx_train(g_model);

    jclass cls = env->FindClass("com/localdoc/ai/data/llm/NativeModelInfo");
    if (cls == nullptr) return nullptr;
    jmethodID ctor = env->GetMethodID(
        cls,
        "<init>",
        "(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;JI)V"
    );
    if (ctor == nullptr) {
        env->DeleteLocalRef(cls);
        return nullptr;
    }

    jstring jArch = to_java_utf8_string(env, arch.data(), arch.size());
    jstring jName = to_java_utf8_string(env, name.data(), name.size());
    jstring jDesc = to_java_utf8_string(env, desc.data(), desc.size());
    jstring jTmpl = to_java_utf8_string(env, g_cached_template.data(), g_cached_template.size());

    jobject obj = env->NewObject(
        cls, ctor, jName, jArch, jDesc, jTmpl,
        static_cast<jlong>(params), static_cast<jint>(train_ctx)
    );

    env->DeleteLocalRef(jArch);
    env->DeleteLocalRef(jName);
    env->DeleteLocalRef(jDesc);
    env->DeleteLocalRef(jTmpl);
    env->DeleteLocalRef(cls);
    return obj;
}

JNIEXPORT jint JNICALL
Java_com_localdoc_ai_data_llm_LlamaEngine_nativeGenerateStream(
    JNIEnv* env,
    jobject /*thiz*/,
    jobjectArray jRoles,
    jobjectArray jContents,
    jfloat temperature,
    jfloat topP,
    jfloat repeatPenalty,
    jint maxNewTokens,
    jobject jCallback
) {
    if (jRoles == nullptr || jContents == nullptr || jCallback == nullptr) {
        return -1;
    }

    const jsize n_msgs = env->GetArrayLength(jRoles);
    if (n_msgs <= 0 || env->GetArrayLength(jContents) != n_msgs) {
        return -1;
    }

    // Copy chat messages out of JNI before locking/running inference
    std::vector<std::string> roles_storage;
    std::vector<std::string> contents_storage;
    roles_storage.reserve(static_cast<size_t>(n_msgs));
    contents_storage.reserve(static_cast<size_t>(n_msgs));

    for (jsize i = 0; i < n_msgs; ++i) {
        auto jRole = static_cast<jstring>(env->GetObjectArrayElement(jRoles, i));
        auto jContent = static_cast<jstring>(env->GetObjectArrayElement(jContents, i));
        roles_storage.push_back(from_java_string(env, jRole));
        contents_storage.push_back(from_java_string(env, jContent));
        env->DeleteLocalRef(jRole);
        env->DeleteLocalRef(jContent);
    }

    jclass cbClass = env->GetObjectClass(jCallback);
    jmethodID onTokenMethod = env->GetMethodID(cbClass, "onToken", "(Ljava/lang/String;)Z");
    env->DeleteLocalRef(cbClass);
    if (onTokenMethod == nullptr) {
        LOGE("TokenCallback.onToken(String)Z not found");
        return -1;
    }

    std::lock_guard<std::mutex> lock(g_engine_mutex);
    if (g_model == nullptr || g_ctx == nullptr) {
        LOGE("Cannot generate: model is not loaded");
        return -2;
    }

    g_stop_requested.store(false);
    g_is_generating.store(true);

    // Clear KV cache per turn so multi-document RAG contexts stay exact and bounded
    clear_context_memory(g_ctx);

    std::vector<llama_chat_message> messages;
    messages.reserve(static_cast<size_t>(n_msgs));
    for (size_t i = 0; i < roles_storage.size(); ++i) {
        messages.push_back(llama_chat_message{roles_storage[i].c_str(), contents_storage[i].c_str()});
    }

    const std::string prompt = apply_template_safe(g_cached_template, messages, true);
    const llama_vocab* vocab = get_model_vocab(g_model);

    // Estimate token count first (add_special = true preserves BOS for Gemma/Llama)
    int32_t n_prompt_tokens = -llama_tokenize(
        vocab, prompt.c_str(), static_cast<int32_t>(prompt.size()),
        nullptr, 0, true, true
    );
    if (n_prompt_tokens <= 0) {
        g_is_generating.store(false);
        return -3;
    }

    std::vector<llama_token> prompt_tokens(static_cast<size_t>(n_prompt_tokens));
    const int32_t tokenized = llama_tokenize(
        vocab, prompt.c_str(), static_cast<int32_t>(prompt.size()),
        prompt_tokens.data(), static_cast<int32_t>(prompt_tokens.size()), true, true
    );
    if (tokenized < 0) {
        g_is_generating.store(false);
        return -3;
    }
    prompt_tokens.resize(static_cast<size_t>(tokenized));

    const uint32_t n_ctx = llama_n_ctx(g_ctx);
    const int32_t min_generation_room = std::min(128, static_cast<int32_t>(n_ctx / 4));
    const int32_t max_prompt_allowed = static_cast<int32_t>(n_ctx) - min_generation_room;

    if (static_cast<int32_t>(prompt_tokens.size()) > max_prompt_allowed && max_prompt_allowed > 16) {
        // Keep beginning (system framing) + most recent tail of prompt so overflow never crashes
        const size_t keep_head = std::min<size_t>(128, static_cast<size_t>(max_prompt_allowed / 4));
        const size_t keep_tail = static_cast<size_t>(max_prompt_allowed) - keep_head;
        std::vector<llama_token> trimmed;
        trimmed.reserve(keep_head + keep_tail);
        trimmed.insert(trimmed.end(), prompt_tokens.begin(), prompt_tokens.begin() + static_cast<ptrdiff_t>(keep_head));
        trimmed.insert(trimmed.end(), prompt_tokens.end() - static_cast<ptrdiff_t>(keep_tail), prompt_tokens.end());
        prompt_tokens.swap(trimmed);
        LOGW("Prompt exceeded context; trimmed to %zu tokens (n_ctx=%u)", prompt_tokens.size(), n_ctx);
    }

    // Configure sampler chain: top-k -> top-p -> penalties -> temp -> dist / greedy
    // Running penalties after top-k/top-p avoids scanning Qwen3's 151k vocab on every token.
    auto sparams = llama_sampler_chain_default_params();
    llama_sampler* smpl = llama_sampler_chain_init(sparams);

    if (temperature <= 0.01f) {
        if (repeatPenalty > 1.0f) {
            llama_sampler_chain_add(
                smpl,
                llama_sampler_init_penalties(llama_vocab_n_tokens(vocab), 64, repeatPenalty, 0.0f, 0.0f)
            );
        }
        llama_sampler_chain_add(smpl, llama_sampler_init_greedy());
    } else {
        llama_sampler_chain_add(smpl, llama_sampler_init_top_k(40));
        llama_sampler_chain_add(smpl, llama_sampler_init_top_p(std::clamp(topP, 0.05f, 1.0f), 1));
        if (repeatPenalty > 1.0f) {
            llama_sampler_chain_add(
                smpl,
                llama_sampler_init_penalties(llama_vocab_n_tokens(vocab), 64, repeatPenalty, 0.0f, 0.0f)
            );
        }
        llama_sampler_chain_add(smpl, llama_sampler_init_temp(std::clamp(temperature, 0.01f, 2.0f)));
        llama_sampler_chain_add(smpl, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));
    }

    // Evaluate prompt in bounded chunks matching the context's allocated n_batch
    const int32_t batch_size = std::max(1, static_cast<int32_t>(llama_n_batch(g_ctx)));
    int32_t n_past = 0;
    while (n_past < static_cast<int32_t>(prompt_tokens.size())) {
        if (g_stop_requested.load()) {
            llama_sampler_free(smpl);
            g_is_generating.store(false);
            return 0;
        }
        const int32_t chunk = std::min(batch_size, static_cast<int32_t>(prompt_tokens.size()) - n_past);
        llama_batch batch = llama_batch_get_one(prompt_tokens.data() + n_past, chunk);
        if (llama_decode(g_ctx, batch) != 0) {
            LOGE("llama_decode failed during prompt eval at pos %d", n_past);
            llama_sampler_free(smpl);
            g_is_generating.store(false);
            return -4;
        }
        n_past += chunk;
    }

    const int32_t remaining_ctx = std::max(0, static_cast<int32_t>(n_ctx) - n_past);
    const int32_t gen_limit = std::min(static_cast<int32_t>(maxNewTokens), remaining_ctx);
    int32_t generated_count = 0;
    std::string pending_utf8;
    char piece_buf[256];

    while (generated_count < gen_limit && !g_stop_requested.load()) {
        const llama_token new_token = llama_sampler_sample(smpl, g_ctx, -1);
        llama_sampler_accept(smpl, new_token);

        if (llama_vocab_is_eog(vocab, new_token)) {
            break;
        }

        const int32_t piece_len = llama_token_to_piece(vocab, new_token, piece_buf, sizeof(piece_buf), 0, true);
        if (piece_len > 0) {
            pending_utf8.append(piece_buf, static_cast<size_t>(piece_len));
            const size_t valid_len = valid_utf8_prefix_len(pending_utf8);
            if (valid_len > 0) {
                jstring jPiece = to_java_utf8_string(env, pending_utf8.data(), valid_len);
                const jboolean keep_going = env->CallBooleanMethod(jCallback, onTokenMethod, jPiece);
                env->DeleteLocalRef(jPiece);
                if (env->ExceptionCheck()) {
                    env->ExceptionClear();
                    break;
                }
                pending_utf8.erase(0, valid_len);
                if (keep_going == JNI_FALSE) {
                    break;
                }
            }
        }

        llama_token token_arr[1] = {new_token};
        llama_batch next_batch = llama_batch_get_one(token_arr, 1);
        if (llama_decode(g_ctx, next_batch) != 0) {
            LOGE("llama_decode failed during token generation at step %d", generated_count);
            break;
        }
        ++generated_count;
    }

    // Flush any remaining complete UTF-8 bytes
    if (!pending_utf8.empty()) {
        jstring jTail = to_java_utf8_string(env, pending_utf8.data(), pending_utf8.size());
        env->CallBooleanMethod(jCallback, onTokenMethod, jTail);
        env->DeleteLocalRef(jTail);
        if (env->ExceptionCheck()) env->ExceptionClear();
    }

    llama_sampler_free(smpl);
    g_is_generating.store(false);
    return generated_count;
}

} // extern "C"
