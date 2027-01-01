#include <jni.h>
#include <android/log.h>

#include <algorithm>
#include <atomic>
#include <chrono>
#include <cstdint>
#include <cstring>
#include <memory>
#include <mutex>
#include <string>
#include <unordered_map>
#include <vector>

#include "stable-diffusion.h"

#define SD_LOG_TAG "SolusSD"
#define SD_LOGI(...) __android_log_print(ANDROID_LOG_INFO, SD_LOG_TAG, __VA_ARGS__)
#define SD_LOGW(...) __android_log_print(ANDROID_LOG_WARN, SD_LOG_TAG, __VA_ARGS__)
#define SD_LOGE(...) __android_log_print(ANDROID_LOG_ERROR, SD_LOG_TAG, __VA_ARGS__)

namespace {

JavaVM* g_jvm = nullptr;
std::once_flag g_log_init_once;
std::mutex g_error_mutex;
std::string g_last_error;

struct SolusSdContext {
    sd_ctx_t* ctx = nullptr;
    bool vae_tiling = true;
    std::mutex op_mutex;
    std::atomic<bool> cancel_requested{false};
    std::atomic<bool> is_released{false};

    ~SolusSdContext() {
        if (ctx != nullptr) {
            sd_ctx_free(ctx);
            ctx = nullptr;
        }
    }
};

std::mutex g_ctx_registry_mutex;
std::unordered_map<jlong, std::shared_ptr<SolusSdContext>> g_ctx_registry;
std::atomic<jlong> g_next_handle{1};

void set_last_error(const std::string& msg) {
    std::lock_guard<std::mutex> lock(g_error_mutex);
    g_last_error = msg;
}

void clear_last_error() {
    std::lock_guard<std::mutex> lock(g_error_mutex);
    g_last_error.clear();
}

std::string get_last_error_copy() {
    std::lock_guard<std::mutex> lock(g_error_mutex);
    return g_last_error;
}

void sd_android_log_callback(enum sd_log_level_t level, const char* text, void* /*data*/) {
    if (text == nullptr) return;
    switch (level) {
        case SD_LOG_ERROR:
            __android_log_print(ANDROID_LOG_ERROR, SD_LOG_TAG, "%s", text);
            break;
        case SD_LOG_WARN:
            __android_log_print(ANDROID_LOG_WARN, SD_LOG_TAG, "%s", text);
            break;
        case SD_LOG_INFO:
            __android_log_print(ANDROID_LOG_INFO, SD_LOG_TAG, "%s", text);
            break;
        case SD_LOG_VERBOSE:
        case SD_LOG_DEBUG:
        default:
            __android_log_print(ANDROID_LOG_DEBUG, SD_LOG_TAG, "%s", text);
            break;
    }
}

void ensure_sd_logging_initialized() {
    std::call_once(g_log_init_once, []() {
        sd_set_log_callback(sd_android_log_callback, nullptr, false);
    });
}

std::string jstring_to_utf8(JNIEnv* env, jstring jstr) {
    if (jstr == nullptr) return {};
    const char* chars = env->GetStringUTFChars(jstr, nullptr);
    if (chars == nullptr) return {};
    std::string out(chars);
    env->ReleaseStringUTFChars(jstr, chars);
    return out;
}

jstring utf8_to_jstring(JNIEnv* env, const std::string& str) {
    return env->NewStringUTF(str.c_str());
}

std::shared_ptr<SolusSdContext> lookup_context(jlong handle_id) {
    if (handle_id <= 0) return nullptr;
    std::lock_guard<std::mutex> lock(g_ctx_registry_mutex);
    auto it = g_ctx_registry.find(handle_id);
    if (it == g_ctx_registry.end()) return nullptr;
    return it->second;
}

const char* map_sample_method(jint sample_method) {
    switch (sample_method) {
        case 1: return "lcm";
        case 2: return "euler_a";
        case 3: return "euler";
        case 4: return "dpm++2m";
        case 5: return "ddim_trailing";
        case 6: return "tcd";
        case 0:
        default:
            return nullptr;
    }
}

struct ProgressCallbackState {
    SolusSdContext* owner = nullptr;
    jobject callback_global = nullptr;
    jmethodID on_progress_method = nullptr;
    std::chrono::steady_clock::time_point started_at;
    int requested_steps = 1;
    int last_reported_step = 0;
    bool saw_sampling = false;
};

void on_native_progress(const sd_generation_progress_t* progress, void* userdata) {
    auto* state = static_cast<ProgressCallbackState*>(userdata);
    if (state == nullptr || state->owner == nullptr) return;

    if (state->owner->cancel_requested.load(std::memory_order_acquire)) {
        sd_cancel_generation(state->owner->ctx, SD_CANCEL_ALL);
        return;
    }

    if (state->callback_global == nullptr || state->on_progress_method == nullptr || g_jvm == nullptr) {
        return;
    }

    const auto now = std::chrono::steady_clock::now();
    const float elapsed_sec = std::chrono::duration<float>(now - state->started_at).count();

    const char* raw_stage = (progress != nullptr && progress->stage != nullptr) ? progress->stage : "";
    const int64_t raw_completed = progress != nullptr ? std::max<int64_t>(0, progress->completed) : 0;
    const int64_t raw_total = progress != nullptr ? std::max<int64_t>(0, progress->total) : 0;

    const char* reported_stage = "encoding";
    int step = 0;
    int total_steps = state->requested_steps;

    if (std::strcmp(raw_stage, "sampling") == 0) {
        state->saw_sampling = true;
        reported_stage = "sampling";
        total_steps = raw_total > 0 ? static_cast<int>(raw_total) : state->requested_steps;
        step = static_cast<int>(std::min<int64_t>(raw_completed, total_steps));
        state->last_reported_step = step;
    } else if (std::strcmp(raw_stage, "loading") == 0) {
        reported_stage = state->saw_sampling ? "vae_loading" : "loading";
        step = static_cast<int>(std::min<int64_t>(raw_completed, INT32_MAX));
        total_steps = static_cast<int>(std::min<int64_t>(raw_total, INT32_MAX));
    } else if (std::strcmp(raw_stage, "tiling") == 0) {
        reported_stage = "decoding";
        step = static_cast<int>(std::min<int64_t>(raw_completed, INT32_MAX));
        total_steps = static_cast<int>(std::min<int64_t>(raw_total, INT32_MAX));
    } else if (state->saw_sampling) {
        reported_stage = "decoding";
        step = 0;
        total_steps = 0;
    } else {
        reported_stage = "encoding";
        step = 0;
        total_steps = state->requested_steps;
    }

    JNIEnv* env = nullptr;
    bool attached = false;
    const jint env_status = g_jvm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6);
    if (env_status == JNI_EDETACHED) {
        if (g_jvm->AttachCurrentThread(&env, nullptr) != JNI_OK || env == nullptr) {
            return;
        }
        attached = true;
    } else if (env_status != JNI_OK || env == nullptr) {
        return;
    }

    jstring stage_jstr = env->NewStringUTF(reported_stage);
    env->CallVoidMethod(
        state->callback_global,
        state->on_progress_method,
        stage_jstr,
        static_cast<jint>(step),
        static_cast<jint>(total_steps),
        static_cast<jfloat>(elapsed_sec)
    );
    if (stage_jstr != nullptr) {
        env->DeleteLocalRef(stage_jstr);
    }
    if (env->ExceptionCheck()) {
        SD_LOGW("Exception in Kotlin SdProgressCallback.onProgress");
        env->ExceptionClear();
    }

    if (attached) {
        g_jvm->DetachCurrentThread();
    }
}

void throw_runtime_exception(JNIEnv* env, const char* class_name, const std::string& message) {
    jclass ex_cls = env->FindClass(class_name);
    if (ex_cls != nullptr) {
        env->ThrowNew(ex_cls, message.c_str());
        env->DeleteLocalRef(ex_cls);
    }
}

}  // namespace

extern "C" {

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM* vm, void* /*reserved*/) {
    g_jvm = vm;
    return JNI_VERSION_1_6;
}

JNIEXPORT jstring JNICALL
Java_com_shounak_localmeshai_ai_image_StableDiffusionEngine_nativeGetLastError(
        JNIEnv* env,
        jclass /*clazz*/) {
    const std::string err = get_last_error_copy();
    if (err.empty()) return nullptr;
    return utf8_to_jstring(env, err);
}

JNIEXPORT jlong JNICALL
Java_com_shounak_localmeshai_ai_image_StableDiffusionEngine_nativeInit(
        JNIEnv* env,
        jclass /*clazz*/,
        jstring model_path_jstr,
        jint threads,
        jboolean vae_tiling,
        jstring vae_path_jstr,
        jstring clip_l_path_jstr,
        jstring clip_g_path_jstr,
        jstring t5xxl_path_jstr,
        jstring llm_path_jstr) {
    ensure_sd_logging_initialized();
    clear_last_error();
    if (g_jvm == nullptr && env != nullptr) {
        env->GetJavaVM(&g_jvm);
    }

    const std::string model_path = jstring_to_utf8(env, model_path_jstr);
    if (model_path.empty()) {
        const std::string err = "Stable Diffusion model path is empty.";
        SD_LOGE("%s", err.c_str());
        set_last_error(err);
        return 0L;
    }

    const int safe_threads = std::clamp(static_cast<int>(threads), 1, 6);
    SD_LOGI("Initializing stable-diffusion.cpp context: path=%s threads=%d vae_tiling=%s",
            model_path.c_str(), safe_threads, vae_tiling ? "true" : "false");

    sd_ctx_opt_t* ctx_opt = sd_ctx_opt_create();
    if (ctx_opt == nullptr) {
        const std::string err = "Out of memory allocating sd_ctx_opt_t.";
        SD_LOGE("%s", err.c_str());
        set_last_error(err);
        return 0L;
    }

    auto record_opt_error = [&](const char* key) {
        const char* native_err = sd_get_last_error();
        std::string msg = std::string("Failed setting Stable Diffusion option '") + key + "': " +
                          (native_err && *native_err ? native_err : "unknown error");
        SD_LOGE("%s", msg.c_str());
        set_last_error(msg);
    };

    if (sd_opt_set_string(ctx_opt, "model_path", model_path.c_str()) != SD_STATUS_OK) {
        record_opt_error("model_path");
        sd_opt_free(ctx_opt);
        return 0L;
    }
    // Optional companion files for Flux/SD3/Chroma-class checkpoints (empty = not provided).
    const struct { const char* key; jstring value; } companions[] = {
        {"vae_path", vae_path_jstr},
        {"clip_l_path", clip_l_path_jstr},
        {"clip_g_path", clip_g_path_jstr},
        {"t5xxl_path", t5xxl_path_jstr},
        {"llm_path", llm_path_jstr},
    };
    for (const auto& c : companions) {
        const std::string path = c.value != nullptr ? jstring_to_utf8(env, c.value) : std::string();
        if (path.empty()) continue;
        SD_LOGI("Using companion %s=%s", c.key, path.c_str());
        if (sd_opt_set_string(ctx_opt, c.key, path.c_str()) != SD_STATUS_OK) {
            record_opt_error(c.key);
            sd_opt_free(ctx_opt);
            return 0L;
        }
    }
    if (sd_opt_set_int(ctx_opt, "n_threads", safe_threads) != SD_STATUS_OK) {
        record_opt_error("n_threads");
        sd_opt_free(ctx_opt);
        return 0L;
    }
    if (sd_opt_set_bool(ctx_opt, "enable_mmap", true) != SD_STATUS_OK) {
        SD_LOGW("enable_mmap=true not supported for context, continuing cleanly");
    }
    if (sd_opt_set_bool(ctx_opt, "run_once", true) != SD_STATUS_OK) {
        SD_LOGW("run_once=true not supported for context, continuing cleanly");
    }
    if (sd_opt_set_bool(ctx_opt, "eager_load", false) != SD_STATUS_OK) {
        SD_LOGW("eager_load=false not supported for context, continuing cleanly");
    }

    sd_ctx_t* raw_ctx = nullptr;
    const sd_status_t status = sd_ctx_create(ctx_opt, &raw_ctx);
    sd_opt_free(ctx_opt);

    if (status != SD_STATUS_OK || raw_ctx == nullptr) {
        const char* native_err = sd_get_last_error();
        std::string msg = "Failed to initialize Stable Diffusion context: " +
                          std::string(native_err && *native_err ? native_err : "sd_ctx_create failed");
        SD_LOGE("%s", msg.c_str());
        set_last_error(msg);
        if (raw_ctx != nullptr) {
            sd_ctx_free(raw_ctx);
        }
        return 0L;
    }

    if (!sd_ctx_supports_image_generation(raw_ctx)) {
        const char* native_err = sd_get_last_error();
        std::string msg = "GGUF model does not support offline image generation: " +
                          std::string(native_err && *native_err ? native_err : "unsupported model family");
        SD_LOGE("%s", msg.c_str());
        set_last_error(msg);
        sd_ctx_free(raw_ctx);
        return 0L;
    }

    const char* version_name = sd_get_model_version_name(raw_ctx);
    SD_LOGI("Loaded diffusion model family=%s", version_name ? version_name : "Unknown");

    auto wrapper = std::make_shared<SolusSdContext>();
    wrapper->ctx = raw_ctx;
    wrapper->vae_tiling = (vae_tiling == JNI_TRUE);

    const jlong handle_id = g_next_handle.fetch_add(1, std::memory_order_relaxed);
    {
        std::lock_guard<std::mutex> lock(g_ctx_registry_mutex);
        g_ctx_registry[handle_id] = std::move(wrapper);
    }

    return handle_id;
}

JNIEXPORT jbyteArray JNICALL
Java_com_shounak_localmeshai_ai_image_StableDiffusionEngine_nativeGenerate(
        JNIEnv* env,
        jclass /*clazz*/,
        jlong ctx_ptr,
        jstring prompt_jstr,
        jstring negative_prompt_jstr,
        jint width,
        jint height,
        jint steps,
        jfloat cfg_scale,
        jint sample_method,
        jlong seed,
        jobject callback) {
    clear_last_error();
    if (g_jvm == nullptr && env != nullptr) {
        env->GetJavaVM(&g_jvm);
    }
    auto wrapper = lookup_context(ctx_ptr);
    if (!wrapper || wrapper->ctx == nullptr) {
        const std::string err = "Stable Diffusion engine is not initialized.";
        SD_LOGE("%s", err.c_str());
        set_last_error(err);
        return nullptr;
    }

    std::lock_guard<std::mutex> op_lock(wrapper->op_mutex);
    if (wrapper->is_released.load(std::memory_order_acquire) || wrapper->ctx == nullptr) {
        const std::string err = "Stable Diffusion engine was released.";
        SD_LOGW("%s", err.c_str());
        set_last_error(err);
        return nullptr;
    }
    wrapper->cancel_requested.store(false, std::memory_order_release);
    sd_cancel_generation(wrapper->ctx, SD_CANCEL_RESET);

    const std::string prompt = jstring_to_utf8(env, prompt_jstr);
    const std::string negative_prompt = jstring_to_utf8(env, negative_prompt_jstr);
    const int safe_width = std::clamp(static_cast<int>(width), 64, 2048);
    const int safe_height = std::clamp(static_cast<int>(height), 64, 2048);
    const int safe_steps = std::clamp(static_cast<int>(steps), 1, 100);
    const float safe_cfg = std::max(0.0f, static_cast<float>(cfg_scale));

    sd_img_gen_opt_t* img_opt = sd_img_gen_opt_create();
    if (img_opt == nullptr) {
        const std::string err = "Out of memory allocating sd_img_gen_opt_t.";
        SD_LOGE("%s", err.c_str());
        set_last_error(err);
        return nullptr;
    }

    sd_status_t opt_status = sd_opt_set_string(img_opt, "prompt", prompt.c_str());
    if (opt_status == SD_STATUS_OK && !negative_prompt.empty()) {
        opt_status = sd_opt_set_string(img_opt, "negative_prompt", negative_prompt.c_str());
    }
    if (opt_status == SD_STATUS_OK) {
        opt_status = sd_opt_set_int(img_opt, "width", safe_width);
    }
    if (opt_status == SD_STATUS_OK) {
        opt_status = sd_opt_set_int(img_opt, "height", safe_height);
    }
    if (opt_status == SD_STATUS_OK) {
        opt_status = sd_opt_set_int(img_opt, "sample.steps", safe_steps);
    }
    if (opt_status == SD_STATUS_OK) {
        opt_status = sd_opt_set_float(img_opt, "sample.guidance.txt_cfg", static_cast<double>(safe_cfg));
    }
    if (opt_status == SD_STATUS_OK) {
        opt_status = sd_opt_set_int(img_opt, "seed", static_cast<int64_t>(seed));
    }
    if (opt_status == SD_STATUS_OK) {
        opt_status = sd_opt_set_int(img_opt, "batch_count", 1);
    }
    if (opt_status == SD_STATUS_OK && wrapper->vae_tiling) {
        opt_status = sd_opt_set_bool(img_opt, "vae_tiling.enabled", true);
    }
    const char* method_name = map_sample_method(sample_method);
    if (opt_status == SD_STATUS_OK && method_name != nullptr) {
        opt_status = sd_opt_set_string(img_opt, "sample.method", method_name);
    }

    if (opt_status != SD_STATUS_OK) {
        const char* native_err = sd_get_last_error();
        std::string msg = "Invalid generation parameter: " +
                          std::string(native_err && *native_err ? native_err : "parameter rejected");
        SD_LOGE("%s", msg.c_str());
        set_last_error(msg);
        sd_opt_free(img_opt);
        return nullptr;
    }

    ProgressCallbackState progress_state;
    progress_state.owner = wrapper.get();
    progress_state.started_at = std::chrono::steady_clock::now();
    progress_state.requested_steps = safe_steps;

    if (callback != nullptr) {
        jclass cb_cls = env->GetObjectClass(callback);
        if (cb_cls != nullptr) {
            progress_state.on_progress_method = env->GetMethodID(cb_cls, "onProgress", "(Ljava/lang/String;IIF)V");
            env->DeleteLocalRef(cb_cls);
            if (env->ExceptionCheck()) {
                env->ExceptionClear();
                progress_state.on_progress_method = nullptr;
            }
        }
        if (progress_state.on_progress_method != nullptr) {
            progress_state.callback_global = env->NewGlobalRef(callback);
        }
    }

    const sd_progress_options_t progress_opts = {
        /* .console_progress = */ false,
        /* .preview = */ { nullptr, 0, false, false }
    };
    sd_ctx_set_progress_callback(wrapper->ctx, on_native_progress, &progress_state, &progress_opts);

    sd_result_t* result = nullptr;
    const sd_status_t gen_status = sd_generate_image(wrapper->ctx, img_opt, &result);

    sd_ctx_set_progress_callback(wrapper->ctx, nullptr, nullptr, nullptr);
    sd_opt_free(img_opt);

    if (progress_state.callback_global != nullptr) {
        env->DeleteGlobalRef(progress_state.callback_global);
        progress_state.callback_global = nullptr;
    }

    if (gen_status == SD_STATUS_CANCELLED || wrapper->cancel_requested.load(std::memory_order_acquire)) {
        if (result != nullptr) {
            sd_result_free(result);
        }
        SD_LOGI("Image generation cancelled by caller");
        return nullptr;
    }

    if (gen_status != SD_STATUS_OK || result == nullptr || sd_result_get_image_count(result) == 0) {
        const char* native_err = sd_get_last_error();
        std::string detail;
        if (native_err && *native_err) {
            detail = native_err;
        } else {
            // The library gave no text: say what it did return so the failure is still diagnosable.
            detail = "stable-diffusion.cpp returned status " + std::to_string(static_cast<int>(gen_status)) +
                     (result == nullptr ? " with no result" : " with an empty result");
        }
        std::string msg = "Image generation failed: " + detail;
        SD_LOGE("%s", msg.c_str());
        set_last_error(msg);
        if (result != nullptr) {
            sd_result_free(result);
        }
        if (gen_status == SD_STATUS_OUT_OF_MEMORY) {
            throw_runtime_exception(env, "java/lang/OutOfMemoryError", msg);
        }
        return nullptr;
    }

    const sd_tensor_t* image = sd_result_get_image(result, 0);
    if (image == nullptr || sd_tensor_type(image) != SD_TENSOR_U8 || sd_tensor_rank(image) != 3) {
        set_last_error("Unexpected image tensor layout returned by stable-diffusion.cpp.");
        sd_result_free(result);
        return nullptr;
    }

    const int64_t channels = sd_tensor_dim(image, 0);
    const int64_t out_w = sd_tensor_dim(image, 1);
    const int64_t out_h = sd_tensor_dim(image, 2);
    const size_t src_bytes = sd_tensor_byte_size(image);
    const auto* src_data = static_cast<const uint8_t*>(sd_tensor_data(image));

    if (src_data == nullptr || channels < 3 || out_w <= 0 || out_h <= 0 ||
        src_bytes < static_cast<size_t>(channels * out_w * out_h)) {
        set_last_error("Invalid image pixel buffer returned by stable-diffusion.cpp.");
        sd_result_free(result);
        return nullptr;
    }

    const size_t pixel_count = static_cast<size_t>(out_w) * static_cast<size_t>(out_h);
    const size_t rgb_bytes = pixel_count * 3;
    jbyteArray java_rgb = env->NewByteArray(static_cast<jsize>(rgb_bytes));
    if (java_rgb == nullptr) {
        sd_result_free(result);
        set_last_error("Failed allocating Java ByteArray for generated RGB image.");
        return nullptr;
    }

    if (channels == 3) {
        env->SetByteArrayRegion(java_rgb, 0, static_cast<jsize>(rgb_bytes),
                                reinterpret_cast<const jbyte*>(src_data));
    } else {
        std::vector<uint8_t> packed(rgb_bytes);
        for (size_t i = 0; i < pixel_count; ++i) {
            packed[i * 3 + 0] = src_data[i * static_cast<size_t>(channels) + 0];
            packed[i * 3 + 1] = src_data[i * static_cast<size_t>(channels) + 1];
            packed[i * 3 + 2] = src_data[i * static_cast<size_t>(channels) + 2];
        }
        env->SetByteArrayRegion(java_rgb, 0, static_cast<jsize>(rgb_bytes),
                                reinterpret_cast<const jbyte*>(packed.data()));
    }

    sd_result_free(result);
    return java_rgb;
}

JNIEXPORT void JNICALL
Java_com_shounak_localmeshai_ai_image_StableDiffusionEngine_nativeCancel(
        JNIEnv* /*env*/,
        jclass /*clazz*/,
        jlong ctx_ptr) {
    auto wrapper = lookup_context(ctx_ptr);
    if (!wrapper || wrapper->ctx == nullptr) return;
    wrapper->cancel_requested.store(true, std::memory_order_release);
    sd_cancel_generation(wrapper->ctx, SD_CANCEL_ALL);
}

JNIEXPORT void JNICALL
Java_com_shounak_localmeshai_ai_image_StableDiffusionEngine_nativeRelease(
        JNIEnv* /*env*/,
        jclass /*clazz*/,
        jlong ctx_ptr) {
    if (ctx_ptr <= 0) return;
    std::shared_ptr<SolusSdContext> removed;
    {
        std::lock_guard<std::mutex> lock(g_ctx_registry_mutex);
        auto it = g_ctx_registry.find(ctx_ptr);
        if (it != g_ctx_registry.end()) {
            removed = std::move(it->second);
            g_ctx_registry.erase(it);
        }
    }
    if (removed) {
        // Cancel any in-flight call if released out-of-band, then wait for op_mutex before freeing.
        removed->is_released.store(true, std::memory_order_release);
        removed->cancel_requested.store(true, std::memory_order_release);
        if (removed->ctx != nullptr) {
            sd_cancel_generation(removed->ctx, SD_CANCEL_ALL);
        }
        {
            std::lock_guard<std::mutex> op_lock(removed->op_mutex);
        }
        removed.reset();
        SD_LOGI("Released stable-diffusion.cpp context handle=%lld", static_cast<long long>(ctx_ptr));
    }
}

}  // extern "C"
