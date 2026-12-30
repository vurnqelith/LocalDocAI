#include <jni.h>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <string>
#include <vector>

namespace {

constexpr uint32_t GGUF_MAGIC = 0x46554747u; // "GGUF" little-endian

enum GgufValueType : uint32_t {
    GGUF_TYPE_UINT8 = 0,
    GGUF_TYPE_INT8 = 1,
    GGUF_TYPE_UINT16 = 2,
    GGUF_TYPE_INT16 = 3,
    GGUF_TYPE_UINT32 = 4,
    GGUF_TYPE_INT32 = 5,
    GGUF_TYPE_FLOAT32 = 6,
    GGUF_TYPE_BOOL = 7,
    GGUF_TYPE_STRING = 8,
    GGUF_TYPE_ARRAY = 9,
    GGUF_TYPE_UINT64 = 10,
    GGUF_TYPE_INT64 = 11,
    GGUF_TYPE_FLOAT64 = 12
};

template <typename T>
bool read_val(FILE* fp, T& out) {
    return std::fread(&out, sizeof(T), 1, fp) == 1;
}

bool read_string(FILE* fp, std::string& out, uint64_t max_len = 1u << 20) {
    uint64_t len = 0;
    if (!read_val(fp, len) || len > max_len) return false;
    out.resize(static_cast<size_t>(len));
    if (len == 0) return true;
    return std::fread(out.data(), 1, static_cast<size_t>(len), fp) == len;
}

bool skip_bytes(FILE* fp, uint64_t count) {
    return std::fseek(fp, static_cast<long>(count), SEEK_CUR) == 0;
}

bool skip_value(FILE* fp, uint32_t type) {
    switch (type) {
        case GGUF_TYPE_UINT8:
        case GGUF_TYPE_INT8:
        case GGUF_TYPE_BOOL:
            return skip_bytes(fp, 1);
        case GGUF_TYPE_UINT16:
        case GGUF_TYPE_INT16:
            return skip_bytes(fp, 2);
        case GGUF_TYPE_UINT32:
        case GGUF_TYPE_INT32:
        case GGUF_TYPE_FLOAT32:
            return skip_bytes(fp, 4);
        case GGUF_TYPE_UINT64:
        case GGUF_TYPE_INT64:
        case GGUF_TYPE_FLOAT64:
            return skip_bytes(fp, 8);
        case GGUF_TYPE_STRING: {
            uint64_t len = 0;
            if (!read_val(fp, len)) return false;
            return skip_bytes(fp, len);
        }
        case GGUF_TYPE_ARRAY: {
            uint32_t elem_type = 0;
            uint64_t count = 0;
            if (!read_val(fp, elem_type) || !read_val(fp, count)) return false;
            for (uint64_t i = 0; i < count; ++i) {
                if (!skip_value(fp, elem_type)) return false;
            }
            return true;
        }
        default:
            return false;
    }
}

std::string ftype_to_label(uint32_t ftype) {
    switch (ftype) {
        case 0: return "F32";
        case 1: return "F16";
        case 2: return "Q4_0";
        case 3: return "Q4_1";
        case 7: return "Q8_0";
        case 8: return "Q8_1";
        case 10: return "Q2_K";
        case 11: return "Q3_K_S";
        case 12: return "Q3_K_M";
        case 13: return "Q3_K_L";
        case 14: return "Q4_K_S";
        case 15: return "Q4_K_M";
        case 16: return "Q5_K_S";
        case 17: return "Q5_K_M";
        case 18: return "Q6_K";
        case 19: return "IQ2_XXS";
        case 20: return "IQ2_XS";
        case 21: return "Q2_K_S";
        case 22: return "IQ3_XS";
        case 23: return "IQ3_XXS";
        case 24: return "IQ1_S";
        case 25: return "IQ4_NL";
        case 26: return "IQ3_S";
        case 27: return "IQ3_M";
        case 28: return "IQ2_S";
        case 29: return "IQ2_M";
        case 30: return "IQ4_XS";
        case 31: return "IQ1_M";
        case 32: return "BF16";
        default: return "UNKNOWN";
    }
}

} // namespace

extern "C" JNIEXPORT jobject JNICALL
Java_com_localdoc_ai_data_llm_LlamaEngine_nativeInspectGgufHeader(
    JNIEnv* env,
    jobject /*thiz*/,
    jstring jPath
) {
    if (jPath == nullptr) return nullptr;
    const char* path = env->GetStringUTFChars(jPath, nullptr);
    if (path == nullptr) return nullptr;

    FILE* fp = std::fopen(path, "rb");
    env->ReleaseStringUTFChars(jPath, path);
    if (fp == nullptr) return nullptr;

    uint32_t magic = 0, version = 0;
    uint64_t tensor_count = 0, kv_count = 0;
    if (!read_val(fp, magic) || magic != GGUF_MAGIC ||
        !read_val(fp, version) || (version != 2 && version != 3) ||
        !read_val(fp, tensor_count) || !read_val(fp, kv_count)) {
        std::fclose(fp);
        return nullptr;
    }

    std::string name, arch, quant_label, chat_tmpl;
    uint32_t context_length = 0;
    uint64_t param_count = 0;

    for (uint64_t i = 0; i < kv_count && i < 1024; ++i) {
        std::string key;
        uint32_t type = 0;
        if (!read_string(fp, key, 1024) || !read_val(fp, type)) break;

        if (key == "general.name" && type == GGUF_TYPE_STRING) {
            if (!read_string(fp, name, 4096)) break;
        } else if (key == "general.architecture" && type == GGUF_TYPE_STRING) {
            if (!read_string(fp, arch, 256)) break;
        } else if (key == "general.file_type" && type == GGUF_TYPE_UINT32) {
            uint32_t ftype = 0;
            if (!read_val(fp, ftype)) break;
            quant_label = ftype_to_label(ftype);
        } else if (key == "tokenizer.chat_template" && type == GGUF_TYPE_STRING) {
            if (!read_string(fp, chat_tmpl, 65536)) break;
        } else if (key.ends_with(".context_length") && type == GGUF_TYPE_UINT32) {
            if (!read_val(fp, context_length)) break;
        } else if (key == "general.parameter_count" && type == GGUF_TYPE_UINT64) {
            if (!read_val(fp, param_count)) break;
        } else {
            if (!skip_value(fp, type)) break;
        }
    }

    std::fclose(fp);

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

    jstring jName = env->NewStringUTF(name.c_str());
    jstring jArch = env->NewStringUTF(arch.c_str());
    jstring jQuant = env->NewStringUTF(quant_label.c_str());
    jstring jTmpl = env->NewStringUTF(chat_tmpl.c_str());
    jobject result = env->NewObject(
        cls, ctor, jName, jArch, jQuant, jTmpl,
        static_cast<jlong>(param_count), static_cast<jint>(context_length)
    );
    env->DeleteLocalRef(jName);
    env->DeleteLocalRef(jArch);
    env->DeleteLocalRef(jQuant);
    env->DeleteLocalRef(jTmpl);
    env->DeleteLocalRef(cls);
    return result;
}
