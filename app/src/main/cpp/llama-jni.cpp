#include <jni.h>
#include <string>
#include <vector>
#include <memory>
#include <atomic>
#include <mutex>
#include <condition_variable>
#include <chrono>
#include <thread>
#include <algorithm>
#include <cctype>
#include <cstring>
#include <sstream>
#include <iomanip>
#include <map>
#include <unordered_map>
#include <cstdlib>
#include <fstream>
#include <android/log.h>
#if defined(__ANDROID__)
#include <dlfcn.h>
#endif
#if defined(__linux__)
#include <cerrno>
#include <sched.h>
#include <sys/resource.h>
#include <sys/stat.h>
#include <sys/syscall.h>
#include <unistd.h>
#endif

#include "llama.h"
#include "common.h"
#include "chat.h"
#include "prompt-cache.h"
#include "prompt-budget.h"
#include "runtime-warmup.h"
#include "llama-arch.h"
#include "native-operation-control.h"
#include "ggml.h"
#include "ggml-cpu.h"
#include "gguf.h"
#include "gguf-backend-config.h"
#include "utf-conversion.h"
#include "llama-multimodal.h"

#ifdef GGML_USE_VULKAN
#include <vulkan/vulkan.h>
#include "ggml-vulkan.h"
#endif

#if defined(__ANDROID__)
#include <android/trace.h>
#define TRACE_BEGIN(name) ATrace_beginSection(name)
#define TRACE_END() ATrace_endSection()
#else
#define TRACE_BEGIN(name) ((void)0)
#define TRACE_END() ((void)0)
#endif

#ifndef LLAMA_UPSTREAM_REVISION
#error "LLAMA_UPSTREAM_REVISION must be defined by CMake"
#endif

struct ScopedTrace {
    explicit ScopedTrace(const char * name) { TRACE_BEGIN(name); }
    ~ScopedTrace() { TRACE_END(); }
};

// Model templates are untrusted metadata. Never let parser exceptions cross JNI.
static common_chat_templates_ptr safe_chat_templates(const llama_model * model) {
    try { return common_chat_templates_init(model, ""); }
    catch (const std::exception & e) { __android_log_print(ANDROID_LOG_WARN, "SolusLlamaJNI", "Unsupported chat template: %s", e.what()); }
    catch (...) { __android_log_print(ANDROID_LOG_WARN, "SolusLlamaJNI", "Unsupported chat template"); }
    return nullptr;
}

// Templates like Gemma 2/3/4 prepend <bos> themselves; strip any duplicate added by add_special=true.
static void strip_duplicate_leading_bos(const llama_vocab * vocab, std::vector<llama_token> & tokens) {
    if (!vocab || !llama_vocab_get_add_bos(vocab)) return;
    const llama_token bos = llama_vocab_bos(vocab);
    if (bos == LLAMA_TOKEN_NULL) return;
    while (tokens.size() >= 2 && tokens[0] == bos && tokens[1] == bos) {
        tokens.erase(tokens.begin());
    }
}

enum SolusBackend {
    SOLUS_BACKEND_CPU = 0,
    SOLUS_BACKEND_VULKAN = 1
};

extern "C" {
    void solus_record_numerical_anomaly(const char * reason);
    int solus_has_numerical_anomaly(void);
    void solus_clear_numerical_anomaly(void);
}

enum SolusFailureCategory {
    SOLUS_FAILURE_NONE = 0,
    SOLUS_FAILURE_UNKNOWN = 1,
    SOLUS_FAILURE_PROMPT_EMPTY = 2,
    SOLUS_FAILURE_UNSUPPORTED_TEMPLATE = 3,
    SOLUS_FAILURE_TOKENIZATION_ERROR = 4,
    SOLUS_FAILURE_PROMPT_DECODE_FAILED = 5,
    SOLUS_FAILURE_GENERATION_DECODE_FAILED = 6,
    SOLUS_FAILURE_NUMERICAL_INSTABILITY = 7,
    SOLUS_FAILURE_BACKEND_EXECUTION = 8,
    SOLUS_FAILURE_OUT_OF_MEMORY = 9,
    SOLUS_FAILURE_USER_STOPPED = 10,
    SOLUS_FAILURE_CONTEXT_CAPACITY = 11,
    SOLUS_FAILURE_RESPONSE_FORMAT_ERROR = 12
};

static std::atomic<int> g_last_failure_category{SOLUS_FAILURE_NONE};
static std::atomic<int> g_last_failure_code{0};

static const char * solus_failure_category_name(int cat) {
    switch (cat) {
        case SOLUS_FAILURE_NONE: return "None";
        case SOLUS_FAILURE_CONTEXT_CAPACITY: return "ContextCapacityExceeded";
        case SOLUS_FAILURE_PROMPT_EMPTY: return "PromptEmpty";
        case SOLUS_FAILURE_UNSUPPORTED_TEMPLATE: return "UnsupportedTemplate";
        case SOLUS_FAILURE_TOKENIZATION_ERROR: return "TokenizationError";
        case SOLUS_FAILURE_PROMPT_DECODE_FAILED: return "PromptDecodeFailed";
        case SOLUS_FAILURE_GENERATION_DECODE_FAILED: return "GenerationDecodeFailed";
        case SOLUS_FAILURE_NUMERICAL_INSTABILITY: return "NumericalInstability";
        case SOLUS_FAILURE_BACKEND_EXECUTION: return "BackendExecution";
        case SOLUS_FAILURE_OUT_OF_MEMORY: return "OutOfMemory";
        case SOLUS_FAILURE_USER_STOPPED: return "UserStopped";
        case SOLUS_FAILURE_RESPONSE_FORMAT_ERROR: return "ResponseFormatError";
        default: return "Unknown";
    }
}

struct ProbePositionRecord {
    llama_token token;
    std::vector<float> probs;
};

static std::mutex g_probe_mutex;
// CPU and GPU holders intentionally share references for the same artifact only.
static std::map<std::pair<std::string, int>, std::vector<ProbePositionRecord>> g_probe_reference_runs;

#define LOG_TAG "SolusLlamaJNI"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

static std::mutex g_log_mutex;
static std::string g_last_error_log;
static std::vector<std::string> g_load_error_lines;
static std::vector<std::string> g_recent_logs;

static bool is_generic_load_wrapper(const std::string & msg) {
    return msg.find("llama_model_load_from_file_impl: failed to load model") != std::string::npos ||
           msg == "llama_model_load: failed to load model" ||
           msg.find("failed to load model from ") != std::string::npos;
}

static bool is_deterministic_load_error(const std::vector<std::string> & errors) {
    for (const auto & msg : errors) {
        if (msg.find("unknown model architecture") != std::string::npos ||
            (msg.find("tensor '") != std::string::npos && msg.find("not found") != std::string::npos) ||
            msg.find("key not found in model") != std::string::npos ||
            msg.find("has wrong shape; expected") != std::string::npos ||
            msg.find("invalid magic") != std::string::npos ||
            msg.find("bad magic") != std::string::npos ||
            msg.find("bad GGUF version") != std::string::npos ||
            msg.find("GGUFv1 is no longer supported") != std::string::npos ||
            msg.find("only supports up to version") != std::string::npos ||
            msg.find("wrong version") != std::string::npos ||
            msg.find("invalid ggml type") != std::string::npos ||
            msg.find("not a multiple of block size") != std::string::npos ||
            msg.find("unsupported tensor type") != std::string::npos ||
            msg.find("invalid tensor") != std::string::npos ||
            msg.find("failed to read tensor data") != std::string::npos ||
            msg.find("corrupt") != std::string::npos ||
            msg.find("truncated") != std::string::npos ||
            msg.find("not a valid GGUF") != std::string::npos ||
            msg.find("failed to load GGUF split") != std::string::npos ||
            msg.find("illegal split file idx") != std::string::npos ||
            msg.find("invalid split count") != std::string::npos ||
            msg.find("mismatch between text model") != std::string::npos ||
            msg.find("unknown vision projector type") != std::string::npos) {
            return true;
        }
    }
    return false;
}

static std::pair<int, std::string> classify_load_failure(const std::vector<std::string> & errors, const std::string & fallback) {
    std::string best;
    for (const auto & msg : errors) {
        if (!is_generic_load_wrapper(msg) && !msg.empty()) {
            best = msg;
            if (msg.find("unknown model architecture") != std::string::npos) {
                return { SOLUS_FAILURE_UNSUPPORTED_TEMPLATE,
                    msg + " — this model requires a newer Solus / llama.cpp build." };
            }
            if (msg.find("unknown vision projector type") != std::string::npos ||
                msg.find("mismatch between text model") != std::string::npos ||
                msg.find("mismatch between vision and audio mmproj") != std::string::npos) {
                return { SOLUS_FAILURE_UNSUPPORTED_TEMPLATE, msg };
            }
            if (msg.find("tensor '") != std::string::npos && msg.find("not found") != std::string::npos) {
                return { SOLUS_FAILURE_UNSUPPORTED_TEMPLATE,
                    "Missing required GGUF tensor (" + msg + ") — this model uses a newer or incompatible GGUF layout." };
            }
            if (msg.find("has wrong shape; expected") != std::string::npos) {
                return { SOLUS_FAILURE_UNSUPPORTED_TEMPLATE,
                    "Incompatible GGUF tensor shape (" + msg + ") — this model uses a newer or incompatible GGUF layout." };
            }
            if (msg.find("key not found in model") != std::string::npos) {
                return { SOLUS_FAILURE_UNSUPPORTED_TEMPLATE,
                    "Missing required GGUF metadata (" + msg + ") — this model uses a newer or incompatible GGUF layout." };
            }
            if (msg.find("failed to load GGUF split") != std::string::npos ||
                msg.find("illegal split file idx") != std::string::npos ||
                msg.find("invalid split count") != std::string::npos ||
                msg.find("is duplicated") != std::string::npos) {
                return { SOLUS_FAILURE_UNKNOWN,
                    "Incomplete multi-part GGUF (" + msg + ") — one or more shard files are missing or unreadable." };
            }
            if (msg.find("invalid magic") != std::string::npos ||
                msg.find("bad magic") != std::string::npos ||
                msg.find("bad GGUF version") != std::string::npos ||
                msg.find("GGUFv1 is no longer supported") != std::string::npos ||
                msg.find("only supports up to version") != std::string::npos ||
                msg.find("wrong version") != std::string::npos ||
                msg.find("not a multiple of block size") != std::string::npos ||
                msg.find("failed to read tensor data") != std::string::npos ||
                msg.find("corrupt") != std::string::npos ||
                msg.find("truncated") != std::string::npos ||
                msg.find("not a valid GGUF") != std::string::npos) {
                return { SOLUS_FAILURE_UNKNOWN,
                    "Corrupt or invalid GGUF file (" + msg + ") — re-download or verify SHA-256." };
            }
            if (msg.find("unsupported tensor type") != std::string::npos ||
                msg.find("invalid ggml type") != std::string::npos ||
                msg.find("unknown type") != std::string::npos) {
                return { SOLUS_FAILURE_UNSUPPORTED_TEMPLATE,
                    "Unsupported GGUF quantization/tensor type (" + msg + ") — try a standard Q4_K_M or Q8_0 quant." };
            }
            if (msg.find("out of memory") != std::string::npos ||
                msg.find("failed to allocate") != std::string::npos ||
                msg.find("bad_alloc") != std::string::npos ||
                msg.find("VK_ERROR_OUT_OF_DEVICE_MEMORY") != std::string::npos) {
                return { SOLUS_FAILURE_OUT_OF_MEMORY, msg };
            }
            if (msg.find("device lost") != std::string::npos ||
                msg.find("vk::DeviceLostError") != std::string::npos ||
                msg.find("vk::SystemError") != std::string::npos) {
                return { SOLUS_FAILURE_BACKEND_EXECUTION, msg };
            }
        }
    }
    if (!best.empty()) return { SOLUS_FAILURE_UNKNOWN, best };
    return { SOLUS_FAILURE_UNKNOWN, fallback.empty() ? "Unsupported architecture or invalid GGUF model files" : fallback };
}

static void set_last_failure(int category, int code, const std::string & detail = "") {
    g_last_failure_category.store(category, std::memory_order_release);
    g_last_failure_code.store(code, std::memory_order_release);
    if (!detail.empty()) {
        std::lock_guard<std::mutex> lock(g_log_mutex);
        g_last_error_log = detail;
    }
}

static void llama_jni_log_callback(enum ggml_log_level level, const char * text, void * /* user_data */) {
    if (!text) return;

    int android_prio = ANDROID_LOG_INFO;
    switch (level) {
        case GGML_LOG_LEVEL_ERROR:
            android_prio = ANDROID_LOG_ERROR;
            break;
        case GGML_LOG_LEVEL_WARN:
            android_prio = ANDROID_LOG_WARN;
            break;
        case GGML_LOG_LEVEL_INFO:
            android_prio = ANDROID_LOG_INFO;
            break;
        case GGML_LOG_LEVEL_DEBUG:
            android_prio = ANDROID_LOG_DEBUG;
            break;
        default:
            android_prio = ANDROID_LOG_INFO;
            break;
    }
    __android_log_print(android_prio, LOG_TAG, "%s", text);

    std::lock_guard<std::mutex> lock(g_log_mutex);
    std::string msg(text);
    while (!msg.empty() && (msg.back() == '\n' || msg.back() == '\r')) {
        msg.pop_back();
    }
    if (!msg.empty()) {
        const bool isFatalPattern =
            level == GGML_LOG_LEVEL_ERROR ||
            msg.find("error") != std::string::npos ||
            msg.find("failed") != std::string::npos ||
            msg.find("unknown model architecture") != std::string::npos ||
            msg.find("key not found in model") != std::string::npos ||
            msg.find("has wrong shape; expected") != std::string::npos ||
            msg.find("bad GGUF version") != std::string::npos ||
            msg.find("GGUFv1 is no longer supported") != std::string::npos ||
            msg.find("only supports up to version") != std::string::npos ||
            msg.find("invalid ggml type") != std::string::npos ||
            msg.find("not a multiple of block size") != std::string::npos ||
            msg.find("mismatch between text model") != std::string::npos ||
            msg.find("unknown vision projector type") != std::string::npos ||
            msg.find("device lost") != std::string::npos;
        if (isFatalPattern) {
            if (!is_generic_load_wrapper(msg) || g_last_error_log.empty()) {
                g_last_error_log = msg;
            }
            if (g_load_error_lines.size() < 40) {
                g_load_error_lines.push_back(msg);
            }
        }
        if (g_recent_logs.size() >= 60) {
            g_recent_logs.erase(g_recent_logs.begin());
        }
        g_recent_logs.push_back(msg);
    }
}

static void ensure_logging_and_backend_initialized() {
    static std::once_flag init_flag;
    std::call_once(init_flag, []() {
        llama_log_set(llama_jni_log_callback, nullptr);
        ggml_log_set(llama_jni_log_callback, nullptr);
#if defined(GGML_BACKEND_DL) && defined(__ANDROID__)
        Dl_info info{};
        if (dladdr(reinterpret_cast<const void *>(&ensure_logging_and_backend_initialized), &info) && info.dli_fname) {
            std::string so_path(info.dli_fname);
            const auto last_slash = so_path.find_last_of('/');
            if (last_slash != std::string::npos) {
                const std::string native_lib_dir = so_path.substr(0, last_slash);
                ggml_backend_load_all_from_path(native_lib_dir.c_str());
                LOGI("SolusLlamaJNI: Loaded dynamic ggml backends from %s", native_lib_dir.c_str());
            } else {
                ggml_backend_load_all();
            }
        } else {
            ggml_backend_load_all();
        }
        // When native libs are stored unextracted inside an APK/split bundle (base.apk!/lib/<abi>),
        // directory_iterator fails on the virtual zip path. Fall back to bare SONAMEs so Bionic's
        // linker namespace can resolve them directly.
        if (ggml_backend_reg_by_name("Vulkan") == nullptr) {
            ggml_backend_load("libggml-vulkan.so");
        }
        static const char * const kCpuSonameFallbacks[] = {
            "libggml-cpu-android_armv9.2_2.so",
            "libggml-cpu-android_armv9.2_1.so",
            "libggml-cpu-android_armv9.0_1.so",
            "libggml-cpu-android_armv8.6_1.so",
            "libggml-cpu-android_armv8.2_2.so",
            "libggml-cpu-android_armv8.2_1.so",
            "libggml-cpu-android_armv8.0_1.so",
            "libggml-cpu.so"
        };
        for (const char * soname : kCpuSonameFallbacks) {
            if (ggml_backend_dev_by_type(GGML_BACKEND_DEVICE_TYPE_CPU) != nullptr) break;
            ggml_backend_load(soname);
        }
        if (ggml_backend_dev_by_type(GGML_BACKEND_DEVICE_TYPE_CPU) == nullptr) {
            LOGE("SolusLlamaJNI: No ggml CPU backend registered (reg_count=%zu)", ggml_backend_reg_count());
        }
#endif
        llama_backend_init();
        LOGI("SolusLlamaJNI: Global llama.cpp logging and backend initialized");
    });
}

static std::string escape_json(const std::string & s) {
    std::ostringstream o;
    for (auto c = s.cbegin(); c != s.cend(); c++) {
        switch (*c) {
        case '"': o << "\\\""; break;
        case '\\': o << "\\\\"; break;
        case '\b': o << "\\b"; break;
        case '\f': o << "\\f"; break;
        case '\n': o << "\\n"; break;
        case '\r': o << "\\r"; break;
        case '\t': o << "\\t"; break;
        default:
            if ('\x00' <= *c && *c <= '\x1f') {
                o << "\\u"
                  << std::hex << std::setw(4) << std::setfill('0') << static_cast<int>(*c);
            } else {
                o << *c;
            }
        }
    }
    return o.str();
}

#if defined(__linux__)
// Probes max CPU frequencies once so inference + newly spawned ggml worker threads
// can stay pinned to the fastest big/prime cores (avoiding Cortex-A55 drift).
static const std::vector<int> & get_cpus_sorted_by_freq_desc() {
    static const std::vector<int> sorted_cpus = []() {
        const long ncpu = std::max(1L, sysconf(_SC_NPROCESSORS_CONF));
        std::vector<std::pair<long, int>> entries;
        entries.reserve(static_cast<size_t>(ncpu));
        for (long c = 0; c < ncpu && c < CPU_SETSIZE; ++c) {
            long freq = 0;
            std::ifstream f("/sys/devices/system/cpu/cpu" + std::to_string(c) + "/cpufreq/cpuinfo_max_freq");
            if (f.is_open()) {
                f >> freq;
            }
            entries.emplace_back(freq, static_cast<int>(c));
        }
        std::stable_sort(entries.begin(), entries.end(), [](const auto & a, const auto & b) {
            return a.first > b.first;
        });
        std::vector<int> result;
        result.reserve(entries.size());
        for (const auto & e : entries) result.push_back(e.second);
        return result;
    }();
    return sorted_cpus;
}

static bool has_heterogeneous_cpu_freqs() {
    static const bool hetero = []() {
        const long ncpu = std::max(1L, sysconf(_SC_NPROCESSORS_CONF));
        long min_f = -1, max_f = -1;
        for (long c = 0; c < ncpu && c < CPU_SETSIZE; ++c) {
            long freq = 0;
            std::ifstream f("/sys/devices/system/cpu/cpu" + std::to_string(c) + "/cpufreq/cpuinfo_max_freq");
            if (f.is_open() && (f >> freq) && freq > 0) {
                if (min_f < 0 || freq < min_f) min_f = freq;
                if (max_f < 0 || freq > max_f) max_f = freq;
            }
        }
        return min_f > 0 && max_f > min_f;
    }();
    return hetero;
}

static int get_perf_core_count() {
    static const int perf_cores = []() {
        const long ncpu = std::max(1L, sysconf(_SC_NPROCESSORS_CONF));
        std::vector<long> freqs;
        freqs.reserve(static_cast<size_t>(ncpu));
        for (long c = 0; c < ncpu && c < CPU_SETSIZE; ++c) {
            long freq = 0;
            std::ifstream f("/sys/devices/system/cpu/cpu" + std::to_string(c) + "/cpufreq/cpuinfo_max_freq");
            if (f.is_open() && (f >> freq) && freq > 0) {
                freqs.push_back(freq);
            }
        }
        if (freqs.empty()) return static_cast<int>(ncpu);
        std::vector<long> levels = freqs;
        std::sort(levels.begin(), levels.end());
        levels.erase(std::unique(levels.begin(), levels.end()), levels.end());
        if (levels.size() <= 1) return static_cast<int>(freqs.size());
        double max_ratio = 0.0;
        long split_high = levels.back();
        for (size_t i = 0; i + 1 < levels.size(); ++i) {
            const double ratio = static_cast<double>(levels[i + 1]) / static_cast<double>(levels[i]);
            if (ratio > max_ratio) {
                max_ratio = ratio;
                split_high = levels[i + 1];
            }
        }
        if (max_ratio < 1.10) return static_cast<int>(freqs.size());
        int count = 0;
        for (long f : freqs) {
            if (f >= split_high) ++count;
        }
        return std::max(1, count);
    }();
    return perf_cores;
}

static uint64_t get_available_ram_bytes() {
    std::ifstream meminfo("/proc/meminfo");
    if (meminfo.is_open()) {
        std::string key;
        uint64_t value = 0;
        std::string unit;
        while (meminfo >> key >> value >> unit) {
            if (key == "MemAvailable:") {
                return value * 1024ULL;
            }
        }
    }
    const long pages = sysconf(_SC_AVPHYS_PAGES);
    const long page_size = sysconf(_SC_PAGE_SIZE);
    if (pages > 0 && page_size > 0) {
        return static_cast<uint64_t>(pages) * static_cast<uint64_t>(page_size);
    }
    return 0ULL;
}

static uint64_t sum_model_files_bytes(const std::vector<std::string> & paths) {
    uint64_t total = 0ULL;
    for (const auto & p : paths) {
        struct stat st{};
        if (stat(p.c_str(), &st) == 0 && st.st_size > 0) {
            total += static_cast<uint64_t>(st.st_size);
        }
    }
    return total;
}

static const char * load_mode_name_str(llama_load_mode mode) {
    switch (mode) {
        case LLAMA_LOAD_MODE_NONE: return "none";
        case LLAMA_LOAD_MODE_MMAP: return "mmap";
        case LLAMA_LOAD_MODE_MLOCK: return "mlock";
        case LLAMA_LOAD_MODE_MMAP_MLOCK: return "mmap_mlock";
        case LLAMA_LOAD_MODE_DIRECT_IO: return "direct_io";
        default: return "auto";
    }
}

// PocketPal Android optimization: mmap OFF (LLAMA_LOAD_MODE_NONE) + repack ON
// eliminates cold flash page-fault stalls during prefill when the model fits safely in RAM.
static llama_load_mode choose_preferred_load_mode(const std::vector<std::string> & paths) {
    const uint64_t total_bytes = sum_model_files_bytes(paths);
    const uint64_t avail_bytes = get_available_ram_bytes();
    if (total_bytes > 0ULL && avail_bytes > 0ULL &&
        static_cast<double>(total_bytes) * 1.15 < static_cast<double>(avail_bytes)) {
        return LLAMA_LOAD_MODE_NONE;
    }
    return LLAMA_LOAD_MODE_MMAP;
}

struct SolusThreadPolicyGuard {
    bool have_affinity = false;
    cpu_set_t prev_affinity;
    bool have_nice = false;
    int prev_nice = 0;

    explicit SolusThreadPolicyGuard(int target_threads, int target_nice = -4) {
        CPU_ZERO(&prev_affinity);
        have_affinity = sched_getaffinity(0, sizeof(prev_affinity), &prev_affinity) == 0;
        const id_t tid = static_cast<id_t>(syscall(SYS_gettid));
        errno = 0;
        const int n = getpriority(PRIO_PROCESS, tid);
        if (!(n == -1 && errno != 0)) {
            have_nice = true;
            prev_nice = n;
        }
        setpriority(PRIO_PROCESS, tid, std::clamp(target_nice, -10, 19));

        const auto & sorted = get_cpus_sorted_by_freq_desc();
        if (target_threads > 0 &&
            has_heterogeneous_cpu_freqs() &&
            static_cast<size_t>(target_threads) < sorted.size()) {
            cpu_set_t pin_set;
            CPU_ZERO(&pin_set);
            for (int i = 0; i < target_threads; ++i) {
                CPU_SET(sorted[static_cast<size_t>(i)], &pin_set);
            }
            sched_setaffinity(0, sizeof(pin_set), &pin_set);
        }
    }

    ~SolusThreadPolicyGuard() {
        if (have_affinity) {
            sched_setaffinity(0, sizeof(prev_affinity), &prev_affinity);
        }
        if (have_nice) {
            const id_t tid = static_cast<id_t>(syscall(SYS_gettid));
            setpriority(PRIO_PROCESS, tid, prev_nice);
        }
    }
};
#else
struct SolusThreadPolicyGuard {
    explicit SolusThreadPolicyGuard(int, int = -4) {}
};
#endif

struct LlamaContextHolder {
    llama_model * model = nullptr;
    llama_context * ctx = nullptr;
    const llama_vocab * vocab = nullptr;
    std::string tool_request_json;
    std::string tool_response_json;
    std::string model_path;
    std::vector<std::string> model_paths;
    std::string projector_path;
    std::unique_ptr<LlamaMultimodalContext> multimodal;

    int n_threads = 4;
    int n_threads_batch = 4;
    int n_ctx = 2048;
    int n_batch = 512;
    int n_ubatch = 512;
    std::string load_mode_name = "mmap";
    std::string kv_type_name = "f16";
    std::string fa_type_name = "auto";
    std::vector<llama_token> cached_tokens;

    // Cached compiled Jinja2 chat template: avoids re-parsing model metadata 3-4x per turn.
    common_chat_templates_ptr chat_templates;
    bool chat_templates_initialized = false;
    std::mutex chat_templates_mutex;

    const common_chat_templates * get_or_init_chat_templates() {
        std::lock_guard<std::mutex> lock(chat_templates_mutex);
        if (!chat_templates_initialized) {
            chat_templates_initialized = true;
            if (model) {
                chat_templates = safe_chat_templates(model);
            }
        }
        return chat_templates.get();
    }

    // Persistent ggml worker pool (IRIDIS optimization): avoids creating/joining
    // worker threads on every decoded token for CPU-only loads. Resolved dynamically
    // via ggml_backend_reg_get_proc_address because Solus uses GGML_BACKEND_DL=ON.
    // Reuses one shared pool when batch_n == dec_n (matching IRIDIS & PocketPal).
    // If the user explicitly spans efficiency cores on a big.LITTLE SoC, disable
    // hybrid spin-polling (poll = 0) so fast cores do not busy-spin on stragglers.
    ggml_threadpool * threadpool = nullptr;
    ggml_threadpool * threadpool_batch = nullptr;
    decltype(ggml_threadpool_free) * threadpool_free_fn = nullptr;
    decltype(ggml_threadpool_pause) * threadpool_pause_fn = nullptr;
    int threadpool_threads = 0;
    int threadpool_batch_threads = 0;
    std::mutex threadpool_mutex;

    void ensure_threadpool() {
        if (!ctx || active_backend != SOLUS_BACKEND_CPU) return;
        const int dec_n = n_threads;
        const int batch_n = n_threads_batch > 0 ? n_threads_batch : dec_n;
        if (dec_n <= 1 && batch_n <= 1) return;
        std::lock_guard<std::mutex> tp_lock(threadpool_mutex);
        if (threadpool && threadpool_threads == dec_n && threadpool_batch_threads == batch_n) return;
        if (threadpool || threadpool_batch) {
            llama_detach_threadpool(ctx);
            if (threadpool_free_fn) {
                if (threadpool) threadpool_free_fn(threadpool);
                if (threadpool_batch && threadpool_batch != threadpool) threadpool_free_fn(threadpool_batch);
            }
            threadpool = nullptr;
            threadpool_batch = nullptr;
            threadpool_threads = 0;
            threadpool_batch_threads = 0;
        }
        auto * cpu_dev = ggml_backend_dev_by_type(GGML_BACKEND_DEVICE_TYPE_CPU);
        if (!cpu_dev) return;
        auto * reg = ggml_backend_dev_backend_reg(cpu_dev);
        if (!reg) return;
        auto * new_fn = reinterpret_cast<decltype(ggml_threadpool_new) *>(
            ggml_backend_reg_get_proc_address(reg, "ggml_threadpool_new"));
        auto * free_fn = reinterpret_cast<decltype(ggml_threadpool_free) *>(
            ggml_backend_reg_get_proc_address(reg, "ggml_threadpool_free"));
        if (!new_fn || !free_fn) return;

        threadpool_free_fn = free_fn;
        threadpool_pause_fn = reinterpret_cast<decltype(ggml_threadpool_pause) *>(
            ggml_backend_reg_get_proc_address(reg, "ggml_threadpool_pause"));

        const bool hetero = has_heterogeneous_cpu_freqs();
        const int perf_cores = get_perf_core_count();

        ggml_threadpool * dec_tp = nullptr;
        {
            SolusThreadPolicyGuard dec_pin(dec_n, -4);
            ggml_threadpool_params tpp = ggml_threadpool_params_default(dec_n);
            tpp.paused = true;
            if (hetero && dec_n > perf_cores) {
                tpp.poll = 0;
            }
            dec_tp = new_fn(&tpp);
        }
        if (!dec_tp) return;

        ggml_threadpool * bat_tp = dec_tp;
        if (batch_n != dec_n) {
            SolusThreadPolicyGuard batch_pin(batch_n, -4);
            ggml_threadpool_params tpp_batch = ggml_threadpool_params_default(batch_n);
            tpp_batch.paused = true;
            if (hetero && batch_n > perf_cores) {
                tpp_batch.poll = 0;
            }
            bat_tp = new_fn(&tpp_batch);
            if (!bat_tp) {
                free_fn(dec_tp);
                return;
            }
        }
        threadpool = dec_tp;
        threadpool_batch = bat_tp;
        threadpool_threads = dec_n;
        threadpool_batch_threads = batch_n;
        llama_attach_threadpool(ctx, threadpool, threadpool_batch);
    }

    void idle_threadpool() {
        std::lock_guard<std::mutex> tp_lock(threadpool_mutex);
        if (threadpool_pause_fn) {
            if (threadpool) threadpool_pause_fn(threadpool);
            if (threadpool_batch && threadpool_batch != threadpool) threadpool_pause_fn(threadpool_batch);
        }
    }

    void free_threadpool() {
        std::lock_guard<std::mutex> tp_lock(threadpool_mutex);
        if (ctx && (threadpool || threadpool_batch)) {
            llama_detach_threadpool(ctx);
        }
        if (threadpool_free_fn) {
            if (threadpool) threadpool_free_fn(threadpool);
            if (threadpool_batch && threadpool_batch != threadpool) threadpool_free_fn(threadpool_batch);
        }
        threadpool = nullptr;
        threadpool_batch = nullptr;
        threadpool_threads = 0;
        threadpool_batch_threads = 0;
    }

    std::atomic<uint64_t> active_generation_id{0};
    std::atomic<uint64_t> cancelled_generation_id{0};
    std::atomic<bool> stop_requested{false};
    std::atomic<bool> is_generating{false};
    std::atomic<bool> is_closed{false};
    std::atomic<int> active_leases{0};

    std::mutex state_mutex;
    std::condition_variable gen_cv;

    int requested_backend = SOLUS_BACKEND_CPU;
    int active_backend = SOLUS_BACKEND_CPU;
    int n_gpu_layers = 0;
    std::shared_ptr<NativeOperationControl> op_control = nullptr;
    std::vector<ggml_backend_dev_t> gpu_devices_storage;
    GgufBackendInspection backend_inspection;

    ~LlamaContextHolder() {
        if (multimodal) {
            multimodal->free();
            multimodal.reset();
        }
        free_threadpool();
        chat_templates.reset();
        if (ctx) {
            llama_free(ctx);
            ctx = nullptr;
        }
        if (model) {
            llama_model_free(model);
            model = nullptr;
        }
    }
};

static std::mutex g_holder_registry_mutex;
static std::unordered_map<jlong, std::shared_ptr<LlamaContextHolder>> g_holder_registry;
static std::atomic<jlong> g_next_holder_handle{1};

static jlong register_holder(std::shared_ptr<LlamaContextHolder> holder) {
    if (!holder) return 0;
    const jlong id = g_next_holder_handle.fetch_add(1, std::memory_order_relaxed);
    std::lock_guard<std::mutex> lock(g_holder_registry_mutex);
    g_holder_registry.emplace(id, std::move(holder));
    return id;
}

static std::shared_ptr<LlamaContextHolder> acquire_holder(jlong handle) {
    if (handle <= 0) return nullptr;
    std::lock_guard<std::mutex> lock(g_holder_registry_mutex);
    auto it = g_holder_registry.find(handle);
    if (it == g_holder_registry.end()) return nullptr;
    if (!it->second || it->second->is_closed.load(std::memory_order_acquire)) {
        return nullptr;
    }
    return it->second;
}

static std::shared_ptr<LlamaContextHolder> unregister_holder(jlong handle) {
    if (handle <= 0) return nullptr;
    std::lock_guard<std::mutex> lock(g_holder_registry_mutex);
    auto it = g_holder_registry.find(handle);
    if (it == g_holder_registry.end()) return nullptr;
    auto holder = std::move(it->second);
    g_holder_registry.erase(it);
    return holder;
}

static void clear_prompt_cache(LlamaContextHolder * holder) {
    if (!holder) return;
    holder->cached_tokens.clear();
    if (holder->ctx) {
        llama_memory_t mem = llama_get_memory(holder->ctx);
        if (mem) {
            llama_memory_clear(mem, true);
        }
    }
}

static inline void clear_prompt_cache(const std::shared_ptr<LlamaContextHolder> & holder) {
    clear_prompt_cache(holder.get());
}

static bool llama_jni_abort_callback(void * data) {
    if (!data) return false;
    auto * holder = static_cast<LlamaContextHolder *>(data);
    if (holder->op_control && holder->op_control->is_cancelled()) {
        return true;
    }
    return holder->stop_requested.load(std::memory_order_relaxed) ||
           holder->is_closed.load(std::memory_order_relaxed);
}

static bool audit_logits_numerics(llama_context * ctx, const char * phase, int token_pos) {
    (void)phase;
    (void)token_pos;
    if (!ctx) return true;

    const float * logits = llama_get_logits_ith(ctx, -1);
    if (!logits) return true;

    const llama_model * mdl = llama_get_model(ctx);
    if (!mdl) return true;

    int n_vocab = 0;
    {
        const llama_vocab * v = llama_model_get_vocab(mdl);
        if (v) n_vocab = llama_vocab_n_tokens(v);
    }
    if (n_vocab <= 0 || n_vocab > 256 * 1024) return true;

    for (int i = 0; i < n_vocab; ++i) {
        float v = logits[i];
        if (v != v || v > 3.4028235e+38f || v < -3.4028235e+38f) {
            return false;
        }
    }
    return true;
}

static void batch_add(llama_batch & batch, llama_token id, llama_pos pos, const std::vector<llama_seq_id> & seq_ids, bool logits) {
    batch.token   [batch.n_tokens] = id;
    batch.pos     [batch.n_tokens] = pos;
    batch.n_seq_id[batch.n_tokens] = static_cast<int32_t>(seq_ids.size());
    for (size_t i = 0; i < seq_ids.size(); ++i) {
        batch.seq_id[batch.n_tokens][i] = seq_ids[i];
    }
    batch.logits  [batch.n_tokens] = logits ? 1 : 0;
    batch.n_tokens++;
}

static jstring safe_new_string(JNIEnv *env, const char *utf8, size_t len) {
    if (!utf8 || len == 0) {
        return env->NewStringUTF("");
    }

    std::vector<uint16_t> utf16;
    utf16.reserve(len);

    size_t i = 0;
    while (i < len) {
        uint32_t cp = 0;
        uint8_t c0 = static_cast<uint8_t>(utf8[i]);

        if (c0 < 0x80) {
            cp = c0;
            i += 1;
        } else if ((c0 & 0xE0) == 0xC0) {
            if (i + 1 >= len) break;
            uint8_t c1 = static_cast<uint8_t>(utf8[i + 1]);
            if ((c1 & 0xC0) != 0x80) { i += 1; continue; }
            cp = ((c0 & 0x1F) << 6) | (c1 & 0x3F);
            i += 2;
        } else if ((c0 & 0xF0) == 0xE0) {
            if (i + 2 >= len) break;
            uint8_t c1 = static_cast<uint8_t>(utf8[i + 1]);
            uint8_t c2 = static_cast<uint8_t>(utf8[i + 2]);
            if ((c1 & 0xC0) != 0x80 || (c2 & 0xC0) != 0x80) { i += 1; continue; }
            cp = ((c0 & 0x0F) << 12) | ((c1 & 0x3F) << 6) | (c2 & 0x3F);
            i += 3;
        } else if ((c0 & 0xF8) == 0xF0) {
            if (i + 3 >= len) break;
            uint8_t c1 = static_cast<uint8_t>(utf8[i + 1]);
            uint8_t c2 = static_cast<uint8_t>(utf8[i + 2]);
            uint8_t c3 = static_cast<uint8_t>(utf8[i + 3]);
            if ((c1 & 0xC0) != 0x80 || (c2 & 0xC0) != 0x80 || (c3 & 0xC0) != 0x80) { i += 1; continue; }
            cp = ((c0 & 0x07) << 18) | ((c1 & 0x3F) << 12) | ((c2 & 0x3F) << 6) | (c3 & 0x3F);
            i += 4;
        } else {
            i += 1;
            continue;
        }

        if (cp <= 0xFFFF) {
            utf16.push_back(static_cast<uint16_t>(cp));
        } else if (cp <= 0x10FFFF) {
            cp -= 0x10000;
            utf16.push_back(static_cast<uint16_t>(0xD800 + (cp >> 10)));
            utf16.push_back(static_cast<uint16_t>(0xDC00 + (cp & 0x3FF)));
        }
    }

    return env->NewString(reinterpret_cast<const jchar *>(utf16.data()), static_cast<jsize>(utf16.size()));
}

static jstring safe_new_string(JNIEnv *env, const std::string &s) {
    return safe_new_string(env, s.data(), s.size());
}

static std::string jstring_to_utf8(JNIEnv *env, jstring jstr) {
    if (!env || !jstr) return "";
    jsize len = env->GetStringLength(jstr);
    if (len == 0) return "";
    const jchar *chars = env->GetStringChars(jstr, nullptr);
    if (!chars) return "";
    std::string result = solus::utf16_to_utf8(reinterpret_cast<const uint16_t *>(chars), static_cast<size_t>(len));
    env->ReleaseStringChars(jstr, chars);
    return result;
}

static bool jstring_to_path_utf8(JNIEnv *env, jstring jstr, std::string &out_path) {
    if (!env || !jstr) return false;
    jsize len = env->GetStringLength(jstr);
    if (len == 0) {
        out_path.clear();
        return true;
    }
    const jchar *chars = env->GetStringChars(jstr, nullptr);
    if (!chars) return false;
    bool ok = solus::utf16_to_path_utf8(reinterpret_cast<const uint16_t *>(chars), static_cast<size_t>(len), out_path);
    env->ReleaseStringChars(jstr, chars);
    return ok;
}

// Extract complete UTF-8 sequences from buffer
static std::string extract_complete_utf8(std::string & buffer) {
    size_t valid_end = 0;
    size_t i = 0;
    const size_t len = buffer.size();

    while (i < len) {
        unsigned char c = static_cast<unsigned char>(buffer[i]);
        size_t char_len = 0;

        if (c < 0x80) {
            char_len = 1;
        } else if ((c & 0xE0) == 0xC0) {
            char_len = 2;
        } else if ((c & 0xF0) == 0xE0) {
            char_len = 3;
        } else if ((c & 0xF8) == 0xF0) {
            char_len = 4;
        } else {
            // Invalid byte: skip it
            i++;
            valid_end = i;
            continue;
        }

        if (i + char_len <= len) {
            bool valid_continuation = true;
            for (size_t j = 1; j < char_len; ++j) {
                unsigned char cont = static_cast<unsigned char>(buffer[i + j]);
                if ((cont & 0xC0) != 0x80) {
                    valid_continuation = false;
                    break;
                }
            }
            if (valid_continuation) {
                i += char_len;
                valid_end = i;
            } else {
                i++;
                valid_end = i;
            }
        } else {
            // Incomplete UTF-8 sequence at end of buffer
            break;
        }
    }

    if (valid_end == 0) {
        return "";
    }

    std::string result = buffer.substr(0, valid_end);
    buffer.erase(0, valid_end);
    return result;
}

static bool call_jni_string_method_checked(JNIEnv *env, jobject obj, jmethodID method, const char *utf8_str) {
    if (!obj || !method) return false;
    jstring jstr = safe_new_string(env, utf8_str, utf8_str ? strlen(utf8_str) : 0);
    env->CallVoidMethod(obj, method, jstr);
    env->DeleteLocalRef(jstr);
    if (env->ExceptionCheck()) {
        LOGE("SolusLlamaJNI: Exception in JNI string callback");
        env->ExceptionClear();
        return false;
    }
    return true;
}

static bool call_jni_void_method_checked(JNIEnv *env, jobject obj, jmethodID method) {
    if (!obj || !method) return false;
    env->CallVoidMethod(obj, method);
    if (env->ExceptionCheck()) {
        LOGE("SolusLlamaJNI: Exception in JNI void callback");
        env->ExceptionClear();
        return false;
    }
    return true;
}

static bool call_jni_structured_token_method_checked(JNIEnv *env, jobject obj, jmethodID method, const char *answer, const char *reasoning, bool is_thinking_active) {
    if (!obj || !method) return false;
    jstring jans = safe_new_string(env, answer, answer ? strlen(answer) : 0);
    jstring jreas = safe_new_string(env, reasoning, reasoning ? strlen(reasoning) : 0);
    env->CallVoidMethod(obj, method, jans, jreas, static_cast<jboolean>(is_thinking_active));
    env->DeleteLocalRef(jans);
    env->DeleteLocalRef(jreas);
    if (env->ExceptionCheck()) {
        LOGE("SolusLlamaJNI: Exception in JNI structured token callback");
        env->ExceptionClear();
        return false;
    }
    return true;
}

struct NativeLeaseGuard {
    std::shared_ptr<LlamaContextHolder> holder;
    llama_sampler * smpl = nullptr;
    llama_batch batch{};
    bool batch_initialized = false;
    bool owns_generation = false;
    bool lease_acquired = false;

    explicit NativeLeaseGuard(std::shared_ptr<LlamaContextHolder> h) : holder(std::move(h)) {}

    bool try_acquire() {
        if (!holder) return false;
        std::lock_guard<std::mutex> lock(holder->state_mutex);
        if (holder->is_closed.load(std::memory_order_acquire)) {
            return false;
        }
        holder->active_leases.fetch_add(1, std::memory_order_acq_rel);
        lease_acquired = true;
        return true;
    }

    ~NativeLeaseGuard() {
        if (smpl) {
            llama_sampler_free(smpl);
            smpl = nullptr;
        }
        if (batch_initialized) {
            llama_batch_free(batch);
            batch_initialized = false;
        }
        if (holder && lease_acquired) {
            {
                std::lock_guard<std::mutex> lock(holder->state_mutex);
                if (owns_generation) holder->is_generating.store(false, std::memory_order_release);
                holder->active_leases.fetch_sub(1, std::memory_order_acq_rel);
            }
            holder->gen_cv.notify_all();
        }
    }
};

static bool format_and_tokenize_prompt(
        LlamaContextHolder * holder,
        JNIEnv * env,
        jstring prompt_str,
        jobjectArray roles_array,
        jobjectArray contents_array,
        std::vector<llama_token> & out_tokens,
        std::string & out_error,
        int & out_failure_category,
        int requested_output_tokens = 1024,
        size_t history_skip = 0,
        size_t document_limit = SIZE_MAX,
        bool enable_thinking = true,
        std::unique_ptr<common_chat_session> * out_session = nullptr,
        double * out_session_ms = nullptr) {
    if (!holder || !holder->model || !holder->vocab || !holder->ctx) {
        out_error = "Model context is invalid";
        out_failure_category = SOLUS_FAILURE_UNKNOWN;
        return false;
    }

    if (!holder->tool_request_json.empty()) {
        try {
            const auto request = common_json::parse(holder->tool_request_json);
            const common_chat_templates * tmpls = holder->get_or_init_chat_templates();
            if (!tmpls) throw std::runtime_error("No chat template");
            common_chat_templates_inputs inputs;
            inputs.messages = common_chat_msgs_parse_oaicompat(request.at("messages"));
            inputs.tools = common_chat_tools_parse_oaicompat(request.at("tools"));
            inputs.tool_choice = request.value("allow_calls", true) ? COMMON_CHAT_TOOL_CHOICE_AUTO : COMMON_CHAT_TOOL_CHOICE_NONE;
            inputs.enable_thinking = enable_thinking;
            inputs.reasoning_format = COMMON_REASONING_FORMAT_AUTO;
            inputs.chat_template_kwargs["enable_thinking"] = enable_thinking ? "true" : "false";
            std::unique_ptr<common_chat_session> local_session;
            std::string prompt_text;
            const auto sess_t0 = std::chrono::steady_clock::now();
            if (out_session) {
                local_session = std::make_unique<common_chat_session>(tmpls, holder->vocab, inputs);
                prompt_text = local_session->prompt().str();
                if (out_session_ms) {
                    *out_session_ms += std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - sess_t0).count();
                }
            } else {
                auto params = common_chat_templates_apply(tmpls, inputs);
                prompt_text = params.prompt.str();
            }
            out_tokens = common_tokenize(holder->ctx, prompt_text, true, true);
            strip_duplicate_leading_bos(holder->vocab, out_tokens);
            uint32_t reserve = output_token_reserve(holder->n_ctx, requested_output_tokens);
            bool trimmed_messages = false;
            while (out_tokens.size() + reserve > static_cast<size_t>(holder->n_ctx)) {
                // Drop complete old user turns, preserving all calls/results in the current turn.
                size_t last_user = inputs.messages.size();
                for (size_t i = 0; i < inputs.messages.size(); ++i) if (inputs.messages[i].role == "user") last_user = i;
                size_t first = 0;
                while (first < inputs.messages.size() && inputs.messages[first].role == "system") ++first;
                if (first < last_user) {
                    size_t end = first + 1;
                    while (end < last_user && inputs.messages[end].role != "user") ++end;
                    inputs.messages.erase(inputs.messages.begin() + first, inputs.messages.begin() + end);
                } else {
                    bool trimmed = false;
                    for (size_t i = inputs.messages.size(); i-- > 0;) {
                        if (inputs.messages[i].role == "user" && trim_lowest_ranked_rag_chunk(inputs.messages[i].content)) {
                            trimmed = true;
                            break;
                        }
                    }
                    if (!trimmed) break;
                }
                trimmed_messages = true;
                auto params = common_chat_templates_apply(tmpls, inputs);
                out_tokens = common_tokenize(holder->ctx, params.prompt.str(), true, true);
                strip_duplicate_leading_bos(holder->vocab, out_tokens);
            }
            if (!out_tokens.empty() && out_tokens.size() + reserve > static_cast<size_t>(holder->n_ctx)) {
                const uint32_t shrunk = shrink_output_token_reserve(out_tokens.size(), static_cast<uint32_t>(holder->n_ctx), reserve);
                if (shrunk > 0u) {
                    reserve = shrunk;
                }
            }
            if (out_tokens.empty() || out_tokens.size() + reserve > static_cast<size_t>(holder->n_ctx)) {
                out_error = "This message is too long for the model's " + std::to_string(holder->n_ctx) +
                            "-token context window. Shorten it or switch to a larger-context model.";
                out_failure_category = SOLUS_FAILURE_CONTEXT_CAPACITY;
                return false;
            }
            if (out_session) {
                if (trimmed_messages || !local_session) {
                    const auto rebuild_t0 = std::chrono::steady_clock::now();
                    local_session = std::make_unique<common_chat_session>(tmpls, holder->vocab, inputs);
                    if (out_session_ms) {
                        *out_session_ms += std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - rebuild_t0).count();
                    }
                }
                *out_session = std::move(local_session);
                if (request.value("allow_calls", true) && (*out_session)->parser().empty()) throw std::runtime_error("Template has no tool-call parser");
            }
            return true;
        } catch (const std::exception & e) {
            out_error = std::string("Tool template failed: ") + e.what();
            out_failure_category = SOLUS_FAILURE_UNSUPPORTED_TEMPLATE;
            return false;
        }
    }

    std::vector<std::string> roles_storage;
    std::vector<std::string> contents_storage;
    bool had_structured_messages = false;

    if (roles_array != nullptr && contents_array != nullptr) {
        jsize msg_count = env->GetArrayLength(roles_array);
        jsize content_count = env->GetArrayLength(contents_array);

        if (msg_count > 0 && msg_count == content_count) {
            had_structured_messages = true;
            roles_storage.reserve(msg_count);
            contents_storage.reserve(msg_count);

            for (jsize i = 0; i < msg_count; ++i) {
                auto role_obj = (jstring)env->GetObjectArrayElement(roles_array, i);
                auto content_obj = (jstring)env->GetObjectArrayElement(contents_array, i);

                std::string r_val = "user";
                std::string c_val = "";

                if (role_obj != nullptr) {
                    r_val = jstring_to_utf8(env, role_obj);
                    if (r_val.empty()) r_val = "user";
                    env->DeleteLocalRef(role_obj);
                }

                if (content_obj != nullptr) {
                    c_val = jstring_to_utf8(env, content_obj);
                    env->DeleteLocalRef(content_obj);
                }

                roles_storage.push_back(r_val);
                contents_storage.push_back(c_val);
            }
        }
    }

    if (roles_storage.empty() && prompt_str != nullptr) {
        std::string raw_p = jstring_to_utf8(env, prompt_str);
        if (!raw_p.empty()) {
            roles_storage.push_back("user");
            contents_storage.push_back(raw_p);
        }
    }

    if (history_skip > 0 && !roles_storage.empty()) {
        size_t last_user = roles_storage.size();
        for (size_t i = 0; i < roles_storage.size(); ++i) if (roles_storage[i] == "user") last_user = i;
        size_t removed = 0;
        for (size_t i = 0; i < last_user && removed < history_skip;) {
            if (roles_storage[i] == "system") { ++i; continue; }
            roles_storage.erase(roles_storage.begin() + i);
            contents_storage.erase(contents_storage.begin() + i);
            --last_user;
            ++removed;
        }
    }
    if (!contents_storage.empty() && document_limit != SIZE_MAX) {
        limit_attached_document(contents_storage.back(), document_limit);
    }

    std::string formatted_prompt;
    bool applied_chat_template = false;
    std::unique_ptr<common_chat_session> local_session;
    bool modified_messages = false;

    if (!roles_storage.empty()) {
        const common_chat_templates * tmpls = holder->get_or_init_chat_templates();
        if (tmpls) {
            common_chat_templates_inputs inputs;
            for (size_t i = 0; i < roles_storage.size(); ++i) {
                common_chat_msg msg;
                msg.role = roles_storage[i];
                msg.content = contents_storage[i];
                inputs.messages.push_back(msg);
            }
            inputs.add_generation_prompt = true;
            inputs.use_jinja = true;
            inputs.reasoning_format = COMMON_REASONING_FORMAT_AUTO;
            inputs.enable_thinking = enable_thinking;
            inputs.chat_template_kwargs["enable_thinking"] = enable_thinking ? "true" : "false";

            if (out_session) {
                const auto sess_t0 = std::chrono::steady_clock::now();
                try {
                    local_session = std::make_unique<common_chat_session>(tmpls, holder->vocab, inputs);
                    formatted_prompt = local_session->prompt().str();
                    applied_chat_template = true;
                } catch (const std::exception & e) {
                    LOGW("SolusLlamaJNI: common_chat_session init failed: %s", e.what());
                    local_session.reset();
                } catch (...) {
                    local_session.reset();
                }
                if (out_session_ms) {
                    *out_session_ms += std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - sess_t0).count();
                }
            }
            if (!applied_chat_template) {
                try {
                    common_chat_params chat_params = common_chat_templates_apply(tmpls, inputs);
                    formatted_prompt = chat_params.prompt.str();
                    applied_chat_template = true;
                } catch (const std::exception & e) {
                    LOGW("SolusLlamaJNI: common_chat_templates_apply failed: %s", e.what());
                }
            }
        }

        if (!applied_chat_template) {
            if (had_structured_messages) {
                out_error = "Model does not contain a supported chat template";
                out_failure_category = SOLUS_FAILURE_UNSUPPORTED_TEMPLATE;
                LOGE("SolusLlamaJNI: %s", out_error.c_str());
                return false;
            } else {
                formatted_prompt = contents_storage.empty() ? "" : contents_storage[0];
            }
        }
    } else {
        out_error = "Prompt is empty";
        out_failure_category = SOLUS_FAILURE_PROMPT_EMPTY;
        return false;
    }

    out_tokens = common_tokenize(holder->ctx, formatted_prompt, true, true);
    strip_duplicate_leading_bos(holder->vocab, out_tokens);

    if (out_tokens.empty()) {
        out_error = "Prompt produced 0 tokens";
        out_failure_category = SOLUS_FAILURE_PROMPT_EMPTY;
        return false;
    }

    uint32_t reserve = output_token_reserve(static_cast<uint32_t>(holder->n_ctx), requested_output_tokens);

    auto reformat_and_tokenize = [&]() -> bool {
        modified_messages = true;
        const common_chat_templates * loop_tmpls = holder->get_or_init_chat_templates();
        if (loop_tmpls) {
            common_chat_templates_inputs loop_inputs;
            for (size_t i = 0; i < roles_storage.size(); ++i) {
                common_chat_msg msg;
                msg.role = roles_storage[i];
                msg.content = contents_storage[i];
                loop_inputs.messages.push_back(msg);
            }
            loop_inputs.add_generation_prompt = true;
            loop_inputs.use_jinja = true;
            loop_inputs.reasoning_format = COMMON_REASONING_FORMAT_AUTO;
            loop_inputs.enable_thinking = enable_thinking;
            loop_inputs.chat_template_kwargs["enable_thinking"] = enable_thinking ? "true" : "false";
            try {
                common_chat_params chat_params = common_chat_templates_apply(loop_tmpls, loop_inputs);
                formatted_prompt = chat_params.prompt.str();
                out_tokens = common_tokenize(holder->ctx, formatted_prompt, true, true);
                strip_duplicate_leading_bos(holder->vocab, out_tokens);
                return true;
            } catch (...) {
                return false;
            }
        } else if (!had_structured_messages && !contents_storage.empty()) {
            formatted_prompt = contents_storage.back();
            out_tokens = common_tokenize(holder->ctx, formatted_prompt, true, true);
            strip_duplicate_leading_bos(holder->vocab, out_tokens);
            return true;
        }
        return false;
    };

    // Step 1: Drop the oldest conversation turns first.
    while (out_tokens.size() + reserve > static_cast<size_t>(holder->n_ctx)) {
        size_t drop_count = oldest_history_turn_size(roles_storage);
        if (drop_count == 0) {
            break;
        }
        size_t first = 0;
        while (first < roles_storage.size() && roles_storage[first] == "system") ++first;
        for (size_t d = 0; d < drop_count && first < roles_storage.size(); ++d) {
            roles_storage.erase(roles_storage.begin() + first);
            contents_storage.erase(contents_storage.begin() + first);
        }
        if (!reformat_and_tokenize()) break;
    }

    // Step 2: Trim lower-ranked RAG chunks (and attached document tail if present).
    while (!contents_storage.empty() && out_tokens.size() + reserve > static_cast<size_t>(holder->n_ctx)) {
        if (!trim_lowest_ranked_rag_chunk(contents_storage.back())) {
            break;
        }
        if (!reformat_and_tokenize()) break;
    }
    if (!contents_storage.empty() && out_tokens.size() + reserve > static_cast<size_t>(holder->n_ctx)) {
        size_t doc_cap = contents_storage.back().size() / 2;
        while (out_tokens.size() + reserve > static_cast<size_t>(holder->n_ctx)) {
            if (!limit_attached_document(contents_storage.back(), doc_cap)) {
                break;
            }
            if (!reformat_and_tokenize()) break;
            if (doc_cap == 0) break;
            doc_cap = (doc_cap > 256) ? (doc_cap / 2) : 0;
        }
    }

    // Step 3: Dynamically shrink output reserve down to kMinOutputTokenReserve (128).
    if (out_tokens.size() + reserve > static_cast<size_t>(holder->n_ctx)) {
        const uint32_t shrunk = shrink_output_token_reserve(out_tokens.size(), static_cast<uint32_t>(holder->n_ctx), reserve);
        if (shrunk > 0u) {
            reserve = shrunk;
        }
    }

    // Step 4: If single turn + system prompt still exceeds contextWindow - 128, report clean capacity error.
    if (out_tokens.size() + reserve > static_cast<size_t>(holder->n_ctx)) {
        out_error = "Context capacity exceeded: prompt tokens (" + std::to_string(out_tokens.size()) +
                    ") + output reserve (" + std::to_string(reserve) +
                    ") exceeds context window (" + std::to_string(holder->n_ctx) + ")";
        out_failure_category = SOLUS_FAILURE_CONTEXT_CAPACITY;
        LOGE("SolusLlamaJNI: %s", out_error.c_str());
        return false;
    }

    if (out_session && applied_chat_template && !roles_storage.empty()) {
        if (!modified_messages && local_session) {
            *out_session = std::move(local_session);
        } else {
            const common_chat_templates * final_tmpls = holder->get_or_init_chat_templates();
            if (final_tmpls) {
                common_chat_templates_inputs final_inputs;
                for (size_t i = 0; i < roles_storage.size(); ++i) {
                    common_chat_msg msg;
                    msg.role = roles_storage[i];
                    msg.content = contents_storage[i];
                    final_inputs.messages.push_back(msg);
                }
                final_inputs.add_generation_prompt = true;
                final_inputs.use_jinja = true;
                final_inputs.reasoning_format = COMMON_REASONING_FORMAT_AUTO;
                final_inputs.enable_thinking = enable_thinking;
                final_inputs.chat_template_kwargs["enable_thinking"] = enable_thinking ? "true" : "false";
                const auto rebuild_t0 = std::chrono::steady_clock::now();
                try {
                    *out_session = std::make_unique<common_chat_session>(final_tmpls, holder->vocab, final_inputs);
                } catch (const std::exception & e) {
                    LOGW("SolusLlamaJNI: common_chat_session init failed: %s", e.what());
                } catch (...) {}
                if (out_session_ms) {
                    *out_session_ms += std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - rebuild_t0).count();
                }
            }
        }
    }

    return true;
}

static bool is_vulkan_supported_internal() {
    ensure_logging_and_backend_initialized();

    if (ggml_backend_dev_by_type(GGML_BACKEND_DEVICE_TYPE_CPU) == nullptr) {
        set_last_failure(SOLUS_FAILURE_BACKEND_EXECUTION, -8, "No ggml CPU backend library loaded");
        return 0;
    }
#if defined(GGML_USE_VULKAN) || defined(GGML_BACKEND_DL)
    ggml_backend_reg_t reg = ggml_backend_reg_by_name("Vulkan");
#ifdef GGML_USE_VULKAN
    if (!reg) {
        reg = ggml_backend_vk_reg();
    }
#endif
    return reg && ggml_backend_reg_dev_count(reg) > 0;
#else
    return false;
#endif
}

extern "C" {

// Called only while Kotlin holds the native operation lock and a lifecycle lease.
JNIEXPORT jstring JNICALL
Java_com_shounak_localmeshai_ai_LlamaCppEngine_nativeRenderPortableChat(
        JNIEnv * env, jclass, jstring source, jstring messages, jstring bos, jstring eos, jboolean thinking) {
    try {
        const auto text = jstring_to_utf8(env, source);
        if (text.empty() || text.size() > 262144) throw std::runtime_error("Invalid chat template size");
        auto tmpls = common_chat_templates_init(nullptr, text, jstring_to_utf8(env, bos), jstring_to_utf8(env, eos));
        if (!tmpls) throw std::runtime_error("Unable to initialize chat template");
        common_chat_templates_inputs inputs;
        inputs.messages = common_chat_msgs_parse_oaicompat(common_json::parse(jstring_to_utf8(env, messages)));
        inputs.enable_thinking = thinking == JNI_TRUE;
        inputs.chat_template_kwargs["enable_thinking"] = thinking == JNI_TRUE ? "true" : "false";
        return safe_new_string(env, common_chat_templates_apply(tmpls.get(), inputs).prompt.str());
    } catch (const std::exception & error) {
        auto clazz = env->FindClass("java/lang/IllegalArgumentException");
        if (clazz) env->ThrowNew(clazz, error.what());
        return nullptr;
    }
}

JNIEXPORT jboolean JNICALL
Java_com_shounak_localmeshai_ai_LlamaCppEngine_nativeSupportsTools(JNIEnv *, jclass, jlong handle) {
    auto holder = acquire_holder(handle);
    if (!holder) return JNI_FALSE;
    NativeLeaseGuard lease_guard(holder);
    if (!lease_guard.try_acquire() || !holder->model) return JNI_FALSE;
    try {
        const common_chat_templates * tmpls = holder->get_or_init_chat_templates();
        if (!tmpls) return JNI_FALSE;
        auto caps = common_chat_templates_get_caps(tmpls);
        return (caps.value("supports_tools", false) && caps.value("supports_tool_calls", false)) ? JNI_TRUE : JNI_FALSE;
    } catch (...) { return JNI_FALSE; }
}

JNIEXPORT void JNICALL
Java_com_shounak_localmeshai_ai_LlamaCppEngine_nativeSetToolRequest(JNIEnv * env, jclass, jlong handle, jstring request) {
    auto holder = acquire_holder(handle);
    if (!holder) return;
    NativeLeaseGuard lease_guard(holder);
    if (!lease_guard.try_acquire()) return;
    std::lock_guard<std::mutex> lock(holder->state_mutex);
    holder->tool_request_json = request ? jstring_to_utf8(env, request) : "";
    holder->tool_response_json.clear();
}

JNIEXPORT jstring JNICALL
Java_com_shounak_localmeshai_ai_LlamaCppEngine_nativeGetToolResponse(JNIEnv * env, jclass, jlong handle) {
    auto holder = acquire_holder(handle);
    if (!holder) return safe_new_string(env, "", 0);
    NativeLeaseGuard lease_guard(holder);
    if (!lease_guard.try_acquire()) return safe_new_string(env, "", 0);
    std::string response_copy;
    {
        std::lock_guard<std::mutex> lock(holder->state_mutex);
        response_copy = holder->tool_response_json;
    }
    return safe_new_string(env, response_copy);
}

JNIEXPORT jstring JNICALL
Java_com_shounak_localmeshai_ai_LlamaCppEngine_nativeGetLastError(
        JNIEnv *env,
        jclass /*clazz*/) {
    std::lock_guard<std::mutex> lock(g_log_mutex);
    return safe_new_string(env, g_last_error_log);
}

enum class ReasoningPrefixState {
    ORDINARY_ANSWER,
    OPEN_THINKING,
    CLOSED_THINKING
};

static ReasoningPrefixState inspect_prefix_reasoning_state(
    const std::string & prefix,
    const std::string & start_tag,
    const std::vector<std::string> & end_tags
) {
    if (start_tag.empty() || prefix.empty()) {
        return ReasoningPrefixState::ORDINARY_ANSWER;
    }
    size_t start_pos = prefix.find(start_tag);
    if (start_pos == std::string::npos) {
        return ReasoningPrefixState::ORDINARY_ANSWER;
    }
    for (const auto & end_tag : end_tags) {
        if (!end_tag.empty()) {
            size_t end_pos = prefix.find(end_tag, start_pos + start_tag.length());
            if (end_pos != std::string::npos) {
                return ReasoningPrefixState::CLOSED_THINKING;
            }
        }
    }
    return ReasoningPrefixState::OPEN_THINKING;
}

JNIEXPORT jstring JNICALL
Java_com_shounak_localmeshai_ai_LlamaCppEngine_nativeInspectModel(
        JNIEnv *env,
        jclass /*clazz*/,
        jstring model_path_str) {
    if (model_path_str == nullptr) return nullptr;
    std::string model_path;
    if (!jstring_to_path_utf8(env, model_path_str, model_path) || model_path.empty()) {
        return nullptr;
    }

    {
        std::lock_guard<std::mutex> lock(g_log_mutex);
        g_last_error_log.clear();
        g_load_error_lines.clear();
    }
    struct gguf_init_params params = {
        /* .no_alloc   = */ true,
        /* .ctx        = */ nullptr,
    };
    struct gguf_context * ctx = gguf_init_from_file(model_path.c_str(), params);
    if (!ctx) {
        std::vector<std::string> errors_copy;
        std::string last_err;
        {
            std::lock_guard<std::mutex> lock(g_log_mutex);
            errors_copy = g_load_error_lines;
            last_err = g_last_error_log;
        }
        const auto classified = classify_load_failure(errors_copy, last_err.empty() ? "Failed to parse GGUF file header or invalid format" : last_err);
        std::ostringstream err_json;
        err_json << "{\"valid\":false,\"error\":\"" << escape_json(classified.second) << "\"}";
        return safe_new_string(env, err_json.str());
    }

    uint32_t version = gguf_get_version(ctx);
    int64_t n_tensors = gguf_get_n_tensors(ctx);

    auto get_str_val = [&](int key_idx) -> std::string {
        if (key_idx < 0) return "";
        if (gguf_get_kv_type(ctx, key_idx) == GGUF_TYPE_STRING) {
            const char * s = gguf_get_val_str(ctx, key_idx);
            return s ? s : "";
        }
        return "";
    };

    auto get_u32_val = [&](int key_idx) -> uint32_t {
        if (key_idx < 0) return 0;
        enum gguf_type type = gguf_get_kv_type(ctx, key_idx);
        if (type == GGUF_TYPE_UINT32) return gguf_get_val_u32(ctx, key_idx);
        if (type == GGUF_TYPE_INT32) { int32_t v = gguf_get_val_i32(ctx, key_idx); return v > 0 ? static_cast<uint32_t>(v) : 0; }
        if (type == GGUF_TYPE_UINT16) return gguf_get_val_u16(ctx, key_idx);
        if (type == GGUF_TYPE_INT16) { int16_t v = gguf_get_val_i16(ctx, key_idx); return v > 0 ? static_cast<uint32_t>(v) : 0; }
        if (type == GGUF_TYPE_UINT64) return static_cast<uint32_t>(gguf_get_val_u64(ctx, key_idx));
        if (type == GGUF_TYPE_INT64) { int64_t v = gguf_get_val_i64(ctx, key_idx); return v > 0 ? static_cast<uint32_t>(v) : 0; }
        return 0;
    };

    auto get_bool_val = [&](int key_idx) -> bool {
        if (key_idx < 0) return false;
        if (gguf_get_kv_type(ctx, key_idx) == GGUF_TYPE_BOOL) {
            return gguf_get_val_bool(ctx, key_idx);
        }
        return false;
    };

    auto get_split_val = [&](int key_idx) -> int32_t {
        if (key_idx < 0) return -1;
        enum gguf_type type = gguf_get_kv_type(ctx, key_idx);
        if (type == GGUF_TYPE_UINT16) return static_cast<int32_t>(gguf_get_val_u16(ctx, key_idx));
        if (type == GGUF_TYPE_UINT32) return static_cast<int32_t>(gguf_get_val_u32(ctx, key_idx));
        if (type == GGUF_TYPE_INT16) return static_cast<int32_t>(gguf_get_val_i16(ctx, key_idx));
        if (type == GGUF_TYPE_INT32) return static_cast<int32_t>(gguf_get_val_i32(ctx, key_idx));
        if (type == GGUF_TYPE_UINT8) return static_cast<int32_t>(gguf_get_val_u8(ctx, key_idx));
        if (type == GGUF_TYPE_INT8) return static_cast<int32_t>(gguf_get_val_i8(ctx, key_idx));
        return -1;
    };

    int arch_idx = gguf_find_key(ctx, "general.architecture");
    std::string arch = get_str_val(arch_idx);

    int name_idx = gguf_find_key(ctx, "general.name");
    std::string name = get_str_val(name_idx);

    int desc_idx = gguf_find_key(ctx, "general.description");
    std::string desc = get_str_val(desc_idx);

    int32_t n_ctx_train = 0;
    std::string ctx_key = arch + ".context_length";
    int ctx_idx = gguf_find_key(ctx, ctx_key.c_str());
    if (ctx_idx >= 0) {
        n_ctx_train = static_cast<int32_t>(get_u32_val(ctx_idx));
    }

    int32_t n_embd = 0;
    std::string embd_key = arch + ".embedding_length";
    int embd_idx = gguf_find_key(ctx, embd_key.c_str());
    if (embd_idx >= 0) {
        n_embd = static_cast<int32_t>(get_u32_val(embd_idx));
    }

    int32_t n_layer = 0;
    std::string layer_key = arch + ".block_count";
    int layer_idx = gguf_find_key(ctx, layer_key.c_str());
    if (layer_idx >= 0) {
        n_layer = static_cast<int32_t>(get_u32_val(layer_idx));
    }

    int tmpl_idx = gguf_find_key(ctx, "tokenizer.chat_template");
    bool has_chat_template = (tmpl_idx >= 0);

    bool has_unsupported_tensor_type = false;
    std::string unsupported_type_name = "";
    std::map<std::string, int> quant_counts;
    bool has_diffusion_tensors = false;

    auto starts_with_cstr = [](const char * s, const char * prefix) -> bool {
        if (!s || !prefix) return false;
        size_t len = strlen(prefix);
        return strncmp(s, prefix, len) == 0;
    };

    for (int64_t i = 0; i < n_tensors; ++i) {
        const char * tensor_name = gguf_get_tensor_name(ctx, i);
        if (tensor_name && (
                starts_with_cstr(tensor_name, "model.diffusion_model.") ||
                starts_with_cstr(tensor_name, "diffusion_model.") ||
                starts_with_cstr(tensor_name, "cond_stage_model.") ||
                starts_with_cstr(tensor_name, "first_stage_model.") ||
                starts_with_cstr(tensor_name, "double_blocks.") ||
                starts_with_cstr(tensor_name, "single_blocks."))) {
            has_diffusion_tensors = true;
        }
        enum ggml_type tt = gguf_get_tensor_type(ctx, i);
        if (tt >= GGML_TYPE_COUNT || tt < 0) {
            has_unsupported_tensor_type = true;
            unsupported_type_name = "type_" + std::to_string(static_cast<int>(tt));
        } else {
            const char * tname = ggml_type_name(tt);
            if (!tname) {
                has_unsupported_tensor_type = true;
                unsupported_type_name = "unknown_type_" + std::to_string(static_cast<int>(tt));
            } else {
                quant_counts[tname]++;
            }
        }
    }

    std::string primary_quant = "unknown";
    int max_q_count = 0;
    for (const auto & pair : quant_counts) {
        if (pair.first != "F32" && pair.first != "F16" && pair.second > max_q_count) {
            max_q_count = pair.second;
            primary_quant = pair.first;
        }
    }
    if (primary_quant == "unknown" && !quant_counts.empty()) {
        primary_quant = quant_counts.begin()->first;
    }

    llm_arch arch_id = arch.empty() ? LLM_ARCH_UNKNOWN : llm_arch_from_string(arch);
    bool arch_supported = (arch_id != LLM_ARCH_UNKNOWN);

    int split_no_idx = gguf_find_key(ctx, "split.no");
    int split_count_idx = gguf_find_key(ctx, "split.count");
    int32_t split_no = get_split_val(split_no_idx);
    int32_t split_count = get_split_val(split_count_idx);

    bool malformed_split = false;
    if ((split_no_idx >= 0 && split_count_idx < 0) || (split_no_idx < 0 && split_count_idx >= 0) ||
        (split_no >= 0 && split_count <= 0) || (split_count > 0 && split_no < 0) || (split_no >= split_count && split_count > 0)) {
        malformed_split = true;
    }

    int proj_type_idx = gguf_find_key(ctx, "clip.projector_type");
    int vision_proj_type_idx = gguf_find_key(ctx, "clip.vision.projector_type");
    int audio_proj_type_idx = gguf_find_key(ctx, "clip.audio.projector_type");
    int has_vis_idx = gguf_find_key(ctx, "clip.has_vision_encoder");
    int has_aud_idx = gguf_find_key(ctx, "clip.has_audio_encoder");

    bool clip_has_vision_encoder = (has_vis_idx >= 0) ? get_bool_val(has_vis_idx) : false;
    bool clip_has_audio_encoder = (has_aud_idx >= 0) ? get_bool_val(has_aud_idx) : false;

    bool is_projector = (arch == "clip") || (proj_type_idx >= 0) || (vision_proj_type_idx >= 0) ||
                        (audio_proj_type_idx >= 0) || (has_vis_idx >= 0) || (has_aud_idx >= 0);

    // An audio projector must not automatically enable image support
    if (is_projector) {
        if (has_vis_idx < 0 && has_aud_idx < 0) {
            if (audio_proj_type_idx >= 0) {
                clip_has_audio_encoder = true;
                clip_has_vision_encoder = false;
            } else {
                clip_has_vision_encoder = true;
            }
        }
    }

    std::string lower_arch = arch;
    std::transform(lower_arch.begin(), lower_arch.end(), lower_arch.begin(), [](unsigned char c) {
        return static_cast<char>(std::tolower(c));
    });
    const bool has_tokenizer_metadata =
            gguf_find_key(ctx, "tokenizer.ggml.tokens") >= 0 ||
            gguf_find_key(ctx, "tokenizer.ggml.model") >= 0;
    const bool is_diffusion_arch =
            lower_arch == "sd1" || lower_arch == "sd1.5" || lower_arch == "sd2" ||
            lower_arch == "sdxl" || lower_arch == "sd3" || lower_arch == "flux" ||
            lower_arch == "wan" || lower_arch == "chroma" || lower_arch == "qwen_image" ||
            lower_arch == "z_image" || lower_arch == "stable-diffusion" ||
            lower_arch == "stable_diffusion" || lower_arch == "diffusion" ||
            lower_arch == "ldm" || lower_arch == "unet";
    const bool is_diffusion = !is_projector && !has_tokenizer_metadata &&
            (has_diffusion_tensors || is_diffusion_arch);
    if (is_diffusion && arch.empty()) {
        arch = "stable-diffusion";
    }

    bool is_supported = (arch_supported || is_projector || is_diffusion) && !has_unsupported_tensor_type && !malformed_split;
    std::string error_msg = "";
    if (malformed_split) {
        error_msg = "Model has malformed or incomplete split metadata (split.no=" + std::to_string(split_no) + ", split.count=" + std::to_string(split_count) + ")";
    } else if (arch.empty() && !is_projector && !is_diffusion) {
        error_msg = "Model missing general.architecture metadata";
    } else if (!arch_supported && !is_projector && !is_diffusion) {
        error_msg = "Architecture '" + arch + "' is not supported by llama.cpp runtime";
    } else if (has_unsupported_tensor_type) {
        error_msg = "Model uses unsupported tensor quantization type: " + unsupported_type_name;
    }

    std::string template_str = has_chat_template ? get_str_val(tmpl_idx) : "";
    const auto tokenizer_tokens = gguf_find_key(ctx, "tokenizer.ggml.tokens");
    const bool valid_tokens = tokenizer_tokens < 0 || (gguf_get_kv_type(ctx, tokenizer_tokens) == GGUF_TYPE_ARRAY &&
        gguf_get_arr_type(ctx, tokenizer_tokens) == GGUF_TYPE_STRING);
    if (!valid_tokens) { is_supported = false; error_msg = "Tokenizer tokens must be an array of strings"; }

    gguf_free(ctx);

    std::ostringstream json;
    json << "{"
         << "\"valid\":true,"
         << "\"version\":" << version << ","
         << "\"architecture\":\"" << escape_json(arch) << "\","
         << "\"name\":\"" << escape_json(name) << "\","
         << "\"desc\":\"" << escape_json(desc) << "\","
         << "\"n_tensors\":" << n_tensors << ","
         << "\"n_ctx_train\":" << n_ctx_train << ","
         << "\"n_embd\":" << n_embd << ","
         << "\"n_layer\":" << n_layer << ","
         << "\"has_chat_template\":" << (has_chat_template ? "true" : "false") << ","
         << "\"chat_template\":\"" << escape_json(template_str) << "\","
         << "\"primary_quant\":\"" << escape_json(primary_quant) << "\","
         << "\"is_supported\":" << (is_supported ? "true" : "false") << ","
         << "\"split_no\":" << split_no << ","
         << "\"split_count\":" << split_count << ","
         << "\"is_projector\":" << (is_projector ? "true" : "false") << ","
         << "\"is_diffusion\":" << (is_diffusion ? "true" : "false") << ","
         << "\"clip_has_vision_encoder\":" << (clip_has_vision_encoder ? "true" : "false") << ","
         << "\"clip_has_audio_encoder\":" << (clip_has_audio_encoder ? "true" : "false") << ","
         << "\"error\":\"" << escape_json(error_msg) << "\""
         << "}";

    return safe_new_string(env, json.str());
}

JNIEXPORT jboolean JNICALL
Java_com_shounak_localmeshai_ai_LlamaCppEngine_nativeIsVulkanAvailable(
        JNIEnv * /*env*/,
        jclass /*clazz*/) {
    return static_cast<jboolean>(is_vulkan_supported_internal());
}

JNIEXPORT jstring JNICALL
Java_com_shounak_localmeshai_ai_LlamaCppEngine_nativeGetVulkanDeviceInfo(
        JNIEnv *env,
        jclass /*clazz*/) {
    ensure_logging_and_backend_initialized();

    if (ggml_backend_dev_by_type(GGML_BACKEND_DEVICE_TYPE_CPU) == nullptr) {
        set_last_failure(SOLUS_FAILURE_BACKEND_EXECUTION, -8, "No ggml CPU backend library loaded");
        return 0;
    }
    std::ostringstream json;
    json << "{";
#if defined(GGML_USE_VULKAN) || defined(GGML_BACKEND_DL)
    ggml_backend_reg_t reg = ggml_backend_reg_by_name("Vulkan");
#ifdef GGML_USE_VULKAN
    if (!reg) reg = ggml_backend_vk_reg();
#endif
    if (reg && ggml_backend_reg_dev_count(reg) > 0) {
        size_t count = ggml_backend_reg_dev_count(reg);
        json << "\"available\":true,"
             << "\"device_count\":" << count << ","
             << "\"devices\":[";
        for (size_t i = 0; i < count; ++i) {
            ggml_backend_dev_t dev = ggml_backend_reg_dev_get(reg, i);
            const char * name = dev ? ggml_backend_dev_name(dev) : "Unknown";
            size_t free_mem = 0, total_mem = 0;
            if (dev) ggml_backend_dev_memory(dev, &free_mem, &total_mem);
            if (i > 0) json << ",";
            json << "{\"index\":" << i
                 << ",\"name\":\"" << escape_json(name ? name : "Unknown") << "\""
                 << ",\"free_memory_mb\":" << (free_mem / (1024 * 1024))
                 << ",\"total_memory_mb\":" << (total_mem / (1024 * 1024))
                 << "}";
        }
        json << "]}";
    } else {
        json << "\"available\":false,\"device_count\":0,\"devices\":[]}";
    }
#else
    json << "\"available\":false,\"device_count\":0,\"devices\":[]}";
#endif
    return safe_new_string(env, json.str());
}

JNIEXPORT jstring JNICALL
Java_com_shounak_localmeshai_ai_LlamaCppEngine_nativeGetActiveBackend(
        JNIEnv *env,
        jobject /*thiz*/,
        jlong handle) {
    auto holder = acquire_holder(handle);
    if (!holder) return safe_new_string(env, "CPU");
    return safe_new_string(env, holder->active_backend == SOLUS_BACKEND_VULKAN ? "Vulkan" : "CPU");
}

JNIEXPORT jlong JNICALL
Java_com_shounak_localmeshai_ai_LlamaCppEngine_nativeCreateOperationControl(
        JNIEnv * /*env*/,
        jclass /*clazz*/) {
    return static_cast<jlong>(NativeOperationControlRegistry::instance().create());
}

JNIEXPORT void JNICALL
Java_com_shounak_localmeshai_ai_LlamaCppEngine_nativeCancelOperationControl(
        JNIEnv * /*env*/,
        jclass /*clazz*/,
        jlong control_id) {
    NativeOperationControlRegistry::instance().cancel(static_cast<uint64_t>(control_id));
}

JNIEXPORT void JNICALL
Java_com_shounak_localmeshai_ai_LlamaCppEngine_nativeReleaseOperationControl(
        JNIEnv * /*env*/,
        jclass /*clazz*/,
        jlong control_id) {
    NativeOperationControlRegistry::instance().release(static_cast<uint64_t>(control_id));
}

JNIEXPORT jint JNICALL
Java_com_shounak_localmeshai_ai_LlamaCppEngine_nativeGetOperationControlProgress(
        JNIEnv * /*env*/,
        jclass /*clazz*/,
        jlong control_id) {
    auto op = NativeOperationControlRegistry::instance().get(static_cast<uint64_t>(control_id));
    if (!op) return -1;
    return op->is_cancelled() ? -2 : op->get_progress();
}

JNIEXPORT jstring JNICALL
Java_com_shounak_localmeshai_ai_LlamaCppEngine_nativeGetOperationControlSnapshot(
        JNIEnv *env,
        jclass /*clazz*/,
        jlong control_id) {
    auto op = NativeOperationControlRegistry::instance().get(static_cast<uint64_t>(control_id));
    if (!op) return nullptr;
    return safe_new_string(env, op->get_snapshot_json());
}

JNIEXPORT jlong JNICALL
Java_com_shounak_localmeshai_ai_LlamaCppEngine_nativeInitModelBundle(
        JNIEnv *env,
        jclass /*clazz*/,
        jobjectArray model_paths_array,
        jstring projector_path_str,
        jint n_threads,
        jint n_threads_batch,
        jint n_ctx,
        jint n_batch,
        jint n_ubatch,
        jint backend,
        jint n_gpu_layers,
        jlong operation_control_id) {

    if (!model_paths_array || env->GetArrayLength(model_paths_array) == 0) {
        LOGE("nativeInitModelBundle called with empty model paths");
        return 0;
    }

    std::vector<std::string> model_paths;
    jsize n_paths = env->GetArrayLength(model_paths_array);
    model_paths.reserve(n_paths);
    for (jsize i = 0; i < n_paths; ++i) {
        auto p_obj = (jstring)env->GetObjectArrayElement(model_paths_array, i);
        std::string p_str;
        if (p_obj && jstring_to_path_utf8(env, p_obj, p_str) && !p_str.empty()) {
            model_paths.push_back(p_str);
        }
        if (p_obj) env->DeleteLocalRef(p_obj);
    }

    if (model_paths.empty()) {
        LOGE("nativeInitModelBundle: no valid model paths resolved");
        return 0;
    }

    std::string projector_path = "";
    if (projector_path_str) {
        jstring_to_path_utf8(env, projector_path_str, projector_path);
    }

    std::shared_ptr<NativeOperationControl> op_control =
        NativeOperationControlRegistry::instance().get(static_cast<uint64_t>(operation_control_id));

    if (op_control && op_control->is_cancelled()) {
        set_last_failure(SOLUS_FAILURE_USER_STOPPED, -2, "Model loading cancelled before start");
        return 0;
    }

    ensure_logging_and_backend_initialized();

    if (ggml_backend_dev_by_type(GGML_BACKEND_DEVICE_TYPE_CPU) == nullptr) {
        set_last_failure(SOLUS_FAILURE_BACKEND_EXECUTION, -8, "No ggml CPU backend library loaded");
        return 0;
    }

    {
        std::lock_guard<std::mutex> lock(g_log_mutex);
        g_last_error_log.clear();
        g_load_error_lines.clear();
    }

    int requested_backend = backend;
    int active_backend = SOLUS_BACKEND_CPU;
    int effective_gpu_layers = 0;

    auto holder = std::make_shared<LlamaContextHolder>();
    holder->requested_backend = requested_backend;
    holder->model_paths = model_paths;
    holder->model_path = model_paths[0];
    holder->projector_path = projector_path;
    holder->op_control = op_control;

    llama_model_params mparams = llama_model_default_params();
    llama_context_params cparams = llama_context_default_params();
    const llama_load_mode preferred_load_mode = choose_preferred_load_mode(model_paths);
    const llama_load_mode alt_load_mode = (preferred_load_mode == LLAMA_LOAD_MODE_NONE)
        ? LLAMA_LOAD_MODE_MMAP
        : LLAMA_LOAD_MODE_NONE;
    mparams.load_mode = preferred_load_mode;
    mparams.use_extra_bufts = true;

    if (op_control) {
        op_control->set_stage(requested_backend == SOLUS_BACKEND_VULKAN ? "GpuLoading" : "CpuLoading");
        mparams.progress_callback_user_data = op_control.get();
        mparams.progress_callback = [](float progress, void * user_data) -> bool {
            if (!user_data) return true;
            auto * op = static_cast<NativeOperationControl *>(user_data);
            if (op->is_cancelled()) return false;
            op->set_progress(static_cast<int>(progress * 1000.0f), static_cast<int64_t>(progress * 1000.0f), 1000);
            return true;
        };
    }

    if (requested_backend == SOLUS_BACKEND_VULKAN) {
        if (is_vulkan_supported_internal() && configure_vulkan_backend_params(mparams, cparams, holder->gpu_devices_storage, n_gpu_layers)) {
            effective_gpu_layers = (n_gpu_layers > 0) ? n_gpu_layers : 99;
        } else {
            configure_cpu_backend_params(mparams, cparams);
            holder->gpu_devices_storage.clear();
            effective_gpu_layers = 0;
            requested_backend = SOLUS_BACKEND_CPU;
            holder->requested_backend = SOLUS_BACKEND_CPU;
        }
    } else {
        configure_cpu_backend_params(mparams, cparams);
        holder->gpu_devices_storage.clear();
        effective_gpu_layers = 0;
    }

    auto load_model_helper = [&](const llama_model_params & mp) -> llama_model * {
        if (model_paths.size() == 1) {
            return llama_model_load_from_file(model_paths[0].c_str(), mp);
        } else {
            std::vector<const char *> c_paths;
            for (const auto & p : model_paths) c_paths.push_back(p.c_str());
            return llama_model_load_from_splits(c_paths.data(), c_paths.size(), mp);
        }
    };

    auto has_deterministic_failure = [&]() -> bool {
        std::lock_guard<std::mutex> lock(g_log_mutex);
        return is_deterministic_load_error(g_load_error_lines);
    };

    TRACE_BEGIN("model_loading");
    llama_model * model = load_model_helper(mparams);

    if (op_control && op_control->is_cancelled()) {
        TRACE_END();
        if (model) llama_model_free(model);
        set_last_failure(SOLUS_FAILURE_USER_STOPPED, -2, "Model loading cancelled");
        return 0;
    }

    if (!model && !has_deterministic_failure()) {
        mparams.load_mode = alt_load_mode;
        model = load_model_helper(mparams);
    }

    // Vulkan fallback to CPU if model loading failed on GPU (skip pointless retries on deterministic schema/file errors)
    if (!model && mparams.n_gpu_layers > 0 && !has_deterministic_failure()) {
        configure_cpu_backend_params(mparams, cparams);
        holder->gpu_devices_storage.clear();
        effective_gpu_layers = 0;
        requested_backend = SOLUS_BACKEND_CPU;
        holder->requested_backend = SOLUS_BACKEND_CPU;
        mparams.load_mode = preferred_load_mode;
        model = load_model_helper(mparams);
        if (!model && !has_deterministic_failure()) {
            mparams.load_mode = alt_load_mode;
            model = load_model_helper(mparams);
        }
    }
    TRACE_END();
    if (model) {
        holder->load_mode_name = load_mode_name_str(mparams.load_mode);
        LOGI("SolusLlamaJNI: Model loaded load_mode=%s extra_bufts=%s backend=%s n_gpu_layers=%d",
             holder->load_mode_name.c_str(),
             mparams.use_extra_bufts ? "true" : "false",
             (mparams.n_gpu_layers > 0) ? "Vulkan" : "CPU",
             mparams.n_gpu_layers);
    }

    if (!model) {
        std::vector<std::string> errors_copy;
        std::string last_err;
        {
            std::lock_guard<std::mutex> lock(g_log_mutex);
            errors_copy = g_load_error_lines;
            last_err = g_last_error_log;
        }
        const auto classified = classify_load_failure(errors_copy, last_err);
        const int fail_code = (classified.first == SOLUS_FAILURE_OUT_OF_MEMORY) ? -9 :
                              (classified.first == SOLUS_FAILURE_UNSUPPORTED_TEMPLATE) ? -3 : -1;
        set_last_failure(classified.first, fail_code, classified.second);
        return 0;
    }

    if (!llama_model_has_decoder(model)) {
        LOGE("SolusLlamaJNI: Model does not have a decoder (non-generative model)");
        llama_model_free(model);
        set_last_failure(SOLUS_FAILURE_UNSUPPORTED_TEMPLATE, -3, "Model does not contain a decoder (non-generative model)");
        return 0;
    }

    const llama_vocab * vocab = llama_model_get_vocab(model);
    if (!vocab) {
        llama_model_free(model);
        set_last_failure(SOLUS_FAILURE_UNKNOWN, -1, "Failed to extract vocabulary");
        return 0;
    }

    int train_ctx = llama_model_n_ctx_train(model);
    int effective_ctx = n_ctx > 0 ? n_ctx : 2048;
    if (train_ctx > 0 && effective_ctx > train_ctx) {
        effective_ctx = train_ctx;
    }
    if (effective_ctx <= 0 || effective_ctx > 8192) {
        effective_ctx = 2048;
    }

    const int hw_cores = std::max(1, (int)std::thread::hardware_concurrency());
    const int max_allowed_threads = std::min(32, std::max(8, hw_cores));
    int effective_threads = n_threads > 0 ? n_threads : std::min(8, hw_cores);
    if (effective_threads > max_allowed_threads) effective_threads = max_allowed_threads;
    int effective_threads_batch = n_threads_batch > 0 ? n_threads_batch : effective_threads;
    if (effective_threads_batch > max_allowed_threads) effective_threads_batch = max_allowed_threads;

    uint32_t eff_batch = n_batch > 0 ? static_cast<uint32_t>(n_batch) : 512;
    uint32_t eff_ubatch = n_ubatch > 0 ? static_cast<uint32_t>(n_ubatch) : 512;
    if (eff_batch > static_cast<uint32_t>(effective_ctx)) eff_batch = static_cast<uint32_t>(effective_ctx);
    if (eff_ubatch > eff_batch) eff_ubatch = eff_batch;

    if (model && llama_model_has_encoder(model)) {
        // Encoder models process prompt tokens in an encode pass bounded by n_ubatch.
        // Size batch and micro-batch to accommodate the accepted prompt budget.
        uint32_t prompt_budget = static_cast<uint32_t>(effective_ctx) > 128u
            ? static_cast<uint32_t>(effective_ctx) - output_token_reserve(static_cast<uint32_t>(effective_ctx), 0)
            : static_cast<uint32_t>(effective_ctx);
        if (eff_batch < prompt_budget) eff_batch = prompt_budget;
        if (eff_ubatch < prompt_budget) eff_ubatch = prompt_budget;
        if (eff_batch > static_cast<uint32_t>(effective_ctx)) eff_batch = static_cast<uint32_t>(effective_ctx);
        if (eff_ubatch > eff_batch) eff_ubatch = eff_batch;
    }

    holder->model = model;
    holder->vocab = vocab;
    holder->n_threads = effective_threads;
    holder->n_threads_batch = effective_threads_batch;
    holder->n_ctx = effective_ctx;
    holder->n_batch = static_cast<int>(eff_batch);
    holder->n_ubatch = static_cast<int>(eff_ubatch);
    holder->requested_backend = requested_backend;
    holder->active_backend = (mparams.n_gpu_layers > 0) ? SOLUS_BACKEND_VULKAN : SOLUS_BACKEND_CPU;
    holder->n_gpu_layers = effective_gpu_layers;

    const bool allow_kv_q8 = (model && !llama_model_has_encoder(model));
    cparams.n_ctx = static_cast<uint32_t>(effective_ctx);
    cparams.n_batch = eff_batch;
    cparams.n_ubatch = eff_ubatch;
    cparams.n_seq_max = 1;
    cparams.kv_unified = false;
    cparams.no_perf = true;
    cparams.n_threads = effective_threads;
    cparams.n_threads_batch = effective_threads_batch;
    cparams.flash_attn_type = LLAMA_FLASH_ATTN_TYPE_AUTO;
    if (allow_kv_q8) {
        cparams.type_k = GGML_TYPE_Q8_0;
        cparams.type_v = GGML_TYPE_Q8_0;
    }
    cparams.abort_callback = llama_jni_abort_callback;
    cparams.abort_callback_data = holder.get();

    auto init_ctx_with_fa_kv_fallback = [&](llama_model * m, llama_context_params & cp) -> llama_context * {
        llama_context * created = llama_init_from_model(m, cp);
        if (!created && allow_kv_q8 && (cp.type_k != GGML_TYPE_F16 || cp.type_v != GGML_TYPE_F16) && !(op_control && op_control->is_cancelled())) {
            LOGW("SolusLlamaJNI: Q8_0 KV cache init failed; retrying with F16 KV cache + Flash Attention AUTO");
            {
                std::lock_guard<std::mutex> lock(g_log_mutex);
                g_last_error_log.clear();
                g_load_error_lines.clear();
            }
            cp.type_k = GGML_TYPE_F16;
            cp.type_v = GGML_TYPE_F16;
            cp.flash_attn_type = LLAMA_FLASH_ATTN_TYPE_AUTO;
            created = llama_init_from_model(m, cp);
        }
        if (!created && cp.flash_attn_type != LLAMA_FLASH_ATTN_TYPE_DISABLED && !(op_control && op_control->is_cancelled())) {
            LOGW("SolusLlamaJNI: Flash Attention AUTO init failed; retrying with Flash Attention DISABLED");
            {
                std::lock_guard<std::mutex> lock(g_log_mutex);
                g_last_error_log.clear();
                g_load_error_lines.clear();
            }
            cp.type_k = GGML_TYPE_F16;
            cp.type_v = GGML_TYPE_F16;
            cp.flash_attn_type = LLAMA_FLASH_ATTN_TYPE_DISABLED;
            created = llama_init_from_model(m, cp);
        }
        return created;
    };

    llama_context * ctx = init_ctx_with_fa_kv_fallback(model, cparams);
    if (!ctx && mparams.n_gpu_layers > 0 && !(op_control && op_control->is_cancelled())) {
        // Fallback to CPU if GPU context allocation failed
        {
            std::lock_guard<std::mutex> lock(g_log_mutex);
            g_last_error_log.clear();
            g_load_error_lines.clear();
        }
        configure_cpu_backend_params(mparams, cparams);
        holder->gpu_devices_storage.clear();
        effective_gpu_layers = 0;
        requested_backend = SOLUS_BACKEND_CPU;
        holder->requested_backend = SOLUS_BACKEND_CPU;
        mparams.load_mode = preferred_load_mode;
        cparams.flash_attn_type = LLAMA_FLASH_ATTN_TYPE_AUTO;
        if (allow_kv_q8) {
            cparams.type_k = GGML_TYPE_Q8_0;
            cparams.type_v = GGML_TYPE_Q8_0;
        }
        llama_model_free(model);
        model = nullptr;
        holder->model = nullptr;
        holder->vocab = nullptr;
        model = load_model_helper(mparams);
        if (!model && !has_deterministic_failure() && !(op_control && op_control->is_cancelled())) {
            mparams.load_mode = alt_load_mode;
            model = load_model_helper(mparams);
        }
        if (model) {
            holder->load_mode_name = load_mode_name_str(mparams.load_mode);
            vocab = llama_model_get_vocab(model);
            holder->model = model;
            holder->vocab = vocab;
            ctx = init_ctx_with_fa_kv_fallback(model, cparams);
        }
    }

    if (!ctx && model && !(op_control && op_control->is_cancelled())) {
        const uint32_t fallback_ctxs[] = { 1024u, 512u };
        for (uint32_t fallback_ctx : fallback_ctxs) {
            if (op_control && op_control->is_cancelled()) break;
            if (cparams.n_ctx <= fallback_ctx) continue;
            cparams.n_ctx = fallback_ctx;
            if (llama_model_has_encoder(model)) {
                uint32_t prompt_budget = cparams.n_ctx > 128u
                    ? cparams.n_ctx - output_token_reserve(cparams.n_ctx, 0)
                    : cparams.n_ctx;
                cparams.n_batch = prompt_budget;
                cparams.n_ubatch = prompt_budget;
            } else {
                cparams.n_batch = std::min(eff_batch, fallback_ctx <= 512u ? 64u : 128u);
                cparams.n_ubatch = std::min(eff_ubatch, fallback_ctx <= 512u ? 32u : 64u);
            }
            ctx = llama_init_from_model(model, cparams);
            if (ctx) break;
        }
    }

    if (!ctx) {
        if (op_control && op_control->is_cancelled()) {
            set_last_failure(SOLUS_FAILURE_USER_STOPPED, 1, "Model loading cancelled by user");
            return 0;
        }
        std::vector<std::string> errors_copy;
        std::string last_err;
        {
            std::lock_guard<std::mutex> lock(g_log_mutex);
            errors_copy = g_load_error_lines;
            last_err = g_last_error_log;
        }
        const auto classified = classify_load_failure(errors_copy, last_err.empty() ? "Failed to allocate llama context" : last_err);
        const int fail_code = (classified.first == SOLUS_FAILURE_OUT_OF_MEMORY) ? -9 :
                              (classified.first == SOLUS_FAILURE_UNSUPPORTED_TEMPLATE) ? -3 : -9;
        const int fail_cat = (classified.first == SOLUS_FAILURE_UNKNOWN) ? SOLUS_FAILURE_OUT_OF_MEMORY : classified.first;
        set_last_failure(fail_cat, fail_code, classified.second);
        return 0;
    }

    holder->ctx = ctx;
    holder->kv_type_name = (cparams.type_k == GGML_TYPE_Q8_0) ? "q8_0" : "f16";
    holder->fa_type_name = (cparams.flash_attn_type == LLAMA_FLASH_ATTN_TYPE_AUTO) ? "auto" :
                           (cparams.flash_attn_type == LLAMA_FLASH_ATTN_TYPE_ENABLED) ? "on" : "off";
    holder->n_ctx = static_cast<int>(llama_n_ctx(ctx));
    holder->n_batch = static_cast<int>(llama_n_batch(ctx));
    holder->n_ubatch = static_cast<int>(llama_n_ubatch(ctx));
    holder->active_backend = (mparams.n_gpu_layers > 0) ? SOLUS_BACKEND_VULKAN : SOLUS_BACKEND_CPU;
    holder->n_gpu_layers = effective_gpu_layers;
    llama_set_abort_callback(ctx, llama_jni_abort_callback, holder.get());

    holder->backend_inspection = inspect_gguf_backend(ctx);
    if (mparams.n_gpu_layers == 0) {
        if (!holder->backend_inspection.is_cpu_isolated) {
            set_last_failure(SOLUS_FAILURE_BACKEND_EXECUTION, -8, "CPU isolation check failed");
            return 0;
        }
    }

    // Initialize multimodal projector if specified
    if (!projector_path.empty()) {
        {
            std::lock_guard<std::mutex> lock(g_log_mutex);
            g_last_error_log.clear();
            g_load_error_lines.clear();
        }
        holder->multimodal = std::make_unique<LlamaMultimodalContext>();
        std::string mm_err;
        // Safe mobile default: keep vision projector on CPU unless Vulkan offload is explicitly active.
        const bool mm_use_gpu = (holder->requested_backend == SOLUS_BACKEND_VULKAN &&
                                 holder->active_backend == SOLUS_BACKEND_VULKAN &&
                                 holder->n_gpu_layers > 0);
        bool mm_ok = holder->multimodal->init(projector_path, model, mm_use_gpu, effective_threads_batch, mm_err, op_control.get());
        if (!mm_ok) {
            if (op_control && op_control->is_cancelled()) {
                set_last_failure(SOLUS_FAILURE_USER_STOPPED, 1, "Multimodal projector loading cancelled by user");
                return 0;
            }
            std::vector<std::string> errors_copy;
            std::string last_err;
            {
                std::lock_guard<std::mutex> lock(g_log_mutex);
                errors_copy = g_load_error_lines;
                last_err = g_last_error_log;
            }
            const auto classified = classify_load_failure(errors_copy, last_err.empty() ? mm_err : last_err);
            const int mm_code = (classified.first == SOLUS_FAILURE_OUT_OF_MEMORY) ? -9 :
                                (classified.first == SOLUS_FAILURE_UNSUPPORTED_TEMPLATE) ? -3 : -4;
            const int mm_cat = (classified.first == SOLUS_FAILURE_UNKNOWN) ? SOLUS_FAILURE_BACKEND_EXECUTION : classified.first;
            LOGE("SolusLlamaJNI: Multimodal projector initialization failed: %s", classified.second.c_str());
            set_last_failure(mm_cat, mm_code, "Multimodal projector initialization failed: " + classified.second);
            return 0;
        }
    }

    return register_holder(std::move(holder));
}

JNIEXPORT jlong JNICALL
Java_com_shounak_localmeshai_ai_LlamaCppEngine_nativeInitModel(
        JNIEnv *env,
        jclass clazz,
        jstring model_path_str,
        jint n_threads,
        jint n_threads_batch,
        jint n_ctx,
        jint n_batch,
        jint n_ubatch,
        jint backend,
        jint n_gpu_layers,
        jlong operation_control_id) {

    if (!model_path_str) return 0;
    jclass string_cls = env->FindClass("java/lang/String");
    jobjectArray paths_arr = env->NewObjectArray(1, string_cls, model_path_str);
    jlong handle = Java_com_shounak_localmeshai_ai_LlamaCppEngine_nativeInitModelBundle(
        env, clazz, paths_arr, nullptr, n_threads, n_threads_batch, n_ctx, n_batch, n_ubatch, backend, n_gpu_layers, operation_control_id);
    env->DeleteLocalRef(paths_arr);
    return handle;
}

JNIEXPORT jint JNICALL
Java_com_shounak_localmeshai_ai_LlamaCppEngine_nativeGenerateMultimodalStream(
        JNIEnv *env,
        jobject /* thiz */,
        jlong handle,
        jlong generation_id,
        jstring prompt_str,
        jobjectArray roles_array,
        jobjectArray contents_array,
        jintArray media_types_array,
        jintArray media_message_indices_array,
        jintArray image_widths_array,
        jintArray image_heights_array,
        jobjectArray image_bytes_array,
        jobjectArray audio_floats_array,
        jfloat temperature,
        jfloat top_p,
        jint top_k,
        jfloat min_p,
        jfloat repeat_penalty,
        jint max_tokens,
        jint seed,
        jboolean enable_thinking,
        jobject callback_obj) try {

    if (handle == 0 || callback_obj == nullptr) {
        LOGE("SolusLlamaJNI: nativeGenerateMultimodalStream called with invalid arguments");
        return -1;
    }

    auto holder = acquire_holder(handle);
    if (!holder || !holder->model || !holder->ctx || !holder->vocab) {
        LOGE("SolusLlamaJNI: Context is closed or invalid");
        return -1;
    }

    NativeLeaseGuard lease_guard(holder);
    if (!lease_guard.try_acquire()) {
        LOGE("SolusLlamaJNI: Context was closed before acquiring lease");
        return -1;
    }

    bool expected = false;
    if (!holder->is_generating.compare_exchange_strong(expected, true, std::memory_order_acq_rel)) {
        LOGW("SolusLlamaJNI: Generation already in progress");
        return -1;
    }
    lease_guard.owns_generation = true;

    uint64_t gid = static_cast<uint64_t>(generation_id);
    holder->active_generation_id.store(gid, std::memory_order_release);

    jclass callback_class = env->GetObjectClass(callback_obj);
    if (env->ExceptionCheck() || !callback_class) {
        if (env->ExceptionCheck()) env->ExceptionClear();
        return -1;
    }

    jmethodID on_token_method = env->GetMethodID(callback_class, "onToken", "(Ljava/lang/String;)V");
    if (env->ExceptionCheck() || on_token_method == nullptr) {
        if (env->ExceptionCheck()) env->ExceptionClear();
        env->DeleteLocalRef(callback_class);
        return -1;
    }
    jmethodID on_complete_method = env->GetMethodID(callback_class, "onComplete", "()V");
    if (env->ExceptionCheck() || on_complete_method == nullptr) {
        if (env->ExceptionCheck()) env->ExceptionClear();
        env->DeleteLocalRef(callback_class);
        return -1;
    }
    jmethodID on_stop_method = env->GetMethodID(callback_class, "onStop", "()V");
    if (env->ExceptionCheck() || on_stop_method == nullptr) {
        if (env->ExceptionCheck()) env->ExceptionClear();
        env->DeleteLocalRef(callback_class);
        return -1;
    }
    jmethodID on_error_method = env->GetMethodID(callback_class, "onError", "(Ljava/lang/String;)V");
    if (env->ExceptionCheck() || on_error_method == nullptr) {
        if (env->ExceptionCheck()) env->ExceptionClear();
        env->DeleteLocalRef(callback_class);
        return -1;
    }
    jmethodID on_metrics_method = env->GetMethodID(callback_class, "onMetrics", "(JJI)V");
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        on_metrics_method = nullptr;
    }
    jmethodID on_metrics_ext_method = env->GetMethodID(callback_class, "onMetrics", "(JJIIII)V");
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        on_metrics_ext_method = nullptr;
    }
    jmethodID on_first_token_method = env->GetMethodID(callback_class, "onFirstToken", "()V");
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        on_first_token_method = nullptr;
    }
    jmethodID on_structured_token_method = env->GetMethodID(callback_class, "onStructuredToken", "(Ljava/lang/String;Ljava/lang/String;Z)V");
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        on_structured_token_method = nullptr;
    }
    env->DeleteLocalRef(callback_class);

    bool already_cancelled;
    {
        std::lock_guard<std::mutex> lock(holder->state_mutex);
        holder->stop_requested.store(false, std::memory_order_release);
        holder->op_control.reset(); // The initialization token must not own later turns.
        already_cancelled = gid != 0 && holder->cancelled_generation_id.load(std::memory_order_acquire) >= gid;
        if (holder->multimodal) {
            if (already_cancelled) holder->multimodal->request_cancel();
            else holder->multimodal->clear_cancel();
        }
    }
    if (already_cancelled) {
        if (on_stop_method) call_jni_void_method_checked(env, callback_obj, on_stop_method);
        return 1;
    }

    solus_clear_numerical_anomaly();
    g_last_failure_category.store(SOLUS_FAILURE_NONE, std::memory_order_release);
    g_last_failure_code.store(0, std::memory_order_release);

    // Extract media parts if present
    std::vector<MultimodalMediaPart> media_parts;
    if ((media_types_array || image_widths_array || image_heights_array || image_bytes_array || audio_floats_array) &&
        !(media_types_array && image_widths_array && image_heights_array)) {
        if (on_error_method) call_jni_string_method_checked(env, callback_obj, on_error_method, "Media metadata is incomplete");
        return -1;
    }
    if (media_types_array && image_widths_array && image_heights_array) {
        jsize n_media = env->GetArrayLength(media_types_array);
        if (env->GetArrayLength(image_widths_array) != n_media || env->GetArrayLength(image_heights_array) != n_media ||
            (media_message_indices_array && env->GetArrayLength(media_message_indices_array) != n_media) ||
            (image_bytes_array && env->GetArrayLength(image_bytes_array) != n_media) ||
            (audio_floats_array && env->GetArrayLength(audio_floats_array) != n_media)) {
            if (on_error_method) call_jni_string_method_checked(env, callback_obj, on_error_method, "Media array lengths do not match");
            return -1;
        }
        if (n_media > 0) {
            std::vector<jint> type_values(n_media), width_values(n_media), height_values(n_media), index_values(n_media);
            env->GetIntArrayRegion(media_types_array, 0, n_media, type_values.data());
            env->GetIntArrayRegion(image_widths_array, 0, n_media, width_values.data());
            env->GetIntArrayRegion(image_heights_array, 0, n_media, height_values.data());
            if (media_message_indices_array) env->GetIntArrayRegion(media_message_indices_array, 0, n_media, index_values.data());
            if (env->ExceptionCheck()) return -1;
            const jint * types = type_values.data();
            const jint * widths = width_values.data();
            const jint * heights = height_values.data();
            const jint * msg_indices = media_message_indices_array ? index_values.data() : nullptr;
            std::string media_error;
            if (!types || !widths || !heights || (media_message_indices_array && !msg_indices)) media_error = "Could not read media arrays";
            for (jsize i = 0; i < n_media; ++i) {
                if (!media_error.empty()) break;
                MultimodalMediaPart part;
                part.message_index = msg_indices ? msg_indices[i] : -1;
                if (types[i] == 0) { // Image
                    part.type = MultimodalMediaPart::IMAGE;
                    part.width = static_cast<uint32_t>(widths[i]);
                    part.height = static_cast<uint32_t>(heights[i]);
                    if (image_bytes_array) {
                        auto b_arr = (jbyteArray)env->GetObjectArrayElement(image_bytes_array, i);
                        if (b_arr) {
                            jsize b_len = env->GetArrayLength(b_arr);
                            if (widths[i] <= 0 || heights[i] <= 0 ||
                                static_cast<uint64_t>(widths[i]) * static_cast<uint64_t>(heights[i]) * 3 != static_cast<uint64_t>(b_len)) {
                                env->DeleteLocalRef(b_arr);
                                media_error = "Image RGB byte length does not match its dimensions";
                                break;
                            }
                            part.rgb_data.resize(b_len);
                            env->GetByteArrayRegion(b_arr, 0, b_len, reinterpret_cast<jbyte *>(part.rgb_data.data()));
                            env->DeleteLocalRef(b_arr);
                        }
                    }
                    if (part.rgb_data.empty()) { media_error = "Image data is missing"; break; }
                } else if (types[i] == 1) { // Audio
                    part.type = MultimodalMediaPart::AUDIO;
                    if (audio_floats_array) {
                        auto f_arr = (jfloatArray)env->GetObjectArrayElement(audio_floats_array, i);
                        if (f_arr) {
                            jsize f_len = env->GetArrayLength(f_arr);
                            part.audio_pcm.resize(f_len);
                            env->GetFloatArrayRegion(f_arr, 0, f_len, part.audio_pcm.data());
                            env->DeleteLocalRef(f_arr);
                        }
                    }
                    if (part.audio_pcm.empty()) { media_error = "Audio data is missing"; break; }
                } else {
                    media_error = "Unsupported media type";
                    break;
                }
                media_parts.push_back(std::move(part));
            }

            if (!media_error.empty()) {
                if (on_error_method) call_jni_string_method_checked(env, callback_obj, on_error_method, media_error.c_str());
                return -1;
            }
        }
    }

    const auto prefill_started = std::chrono::steady_clock::now();
    double tmpl_tok_ms = 0.0;
    double chat_session_ms = 0.0;
    auto kv_eval_started = prefill_started;
    // Pin inference + newly spawned ggml worker pool to fastest cores & raise priority
    // for the duration of this turn; restores exact caller affinity/nice on exit.
    SolusThreadPolicyGuard thread_policy_guard(std::max(holder->n_threads, holder->n_threads_batch), -4);
    holder->ensure_threadpool();
    struct PoolIdleGuard {
        LlamaContextHolder * h;
        ~PoolIdleGuard() { if (h) h->idle_threadpool(); }
    } pool_idle_guard{holder.get()};

    int n_cur = 0;
    size_t prompt_tokens_count = 0;
    size_t reused_tokens_count = 0;

    int batch_size = holder->n_batch > 0 ? holder->n_batch : 512;
    lease_guard.batch = llama_batch_init(batch_size, 0, 1);
    lease_guard.batch_initialized = true;
    llama_batch & batch = lease_guard.batch;
    std::vector<llama_seq_id> seq_ids = { 0 };
    std::unique_ptr<common_chat_session> chat_session;

    if (!media_parts.empty()) {
        if (!holder->multimodal || !holder->multimodal->is_valid()) {
            std::string err = "Multimodal input provided, but no compatible projector is loaded";
            set_last_failure(SOLUS_FAILURE_UNSUPPORTED_TEMPLATE, -3, err);
            if (on_error_method) call_jni_string_method_checked(env, callback_obj, on_error_method, err.c_str());
            return -3;
        }

        // Disable prefix-cache reuse for multimodal requests; replay structured prompt fresh
        clear_prompt_cache(holder);

        std::vector<std::string> roles_storage;
        std::vector<std::string> contents_storage;
        if (roles_array != nullptr && contents_array != nullptr) {
            jsize msg_count = env->GetArrayLength(roles_array);
            jsize content_count = env->GetArrayLength(contents_array);
            if (msg_count > 0 && msg_count == content_count) {
                roles_storage.reserve(msg_count);
                contents_storage.reserve(msg_count);
                for (jsize i = 0; i < msg_count; ++i) {
                    auto r_obj = (jstring)env->GetObjectArrayElement(roles_array, i);
                    auto c_obj = (jstring)env->GetObjectArrayElement(contents_array, i);
                    std::string r_val = r_obj ? jstring_to_utf8(env, r_obj) : "user";
                    std::string c_val = c_obj ? jstring_to_utf8(env, c_obj) : "";
                    if (r_val.empty()) r_val = "user";
                    roles_storage.push_back(r_val);
                    contents_storage.push_back(c_val);
                    if (r_obj) env->DeleteLocalRef(r_obj);
                    if (c_obj) env->DeleteLocalRef(c_obj);
                }
            }
        }

        if (roles_storage.empty() && prompt_str != nullptr) {
            std::string raw_p = jstring_to_utf8(env, prompt_str);
            if (!raw_p.empty()) {
                roles_storage.push_back("user");
                contents_storage.push_back(raw_p);
            }
        }

        if (roles_storage.empty()) {
            roles_storage.push_back("user");
            contents_storage.push_back("");
        }

        const char * marker = holder->multimodal->get_marker();
        std::string marker_str = (marker && marker[0] != '\0') ? marker : mtmd_default_marker();

        int default_target_idx = static_cast<int>(contents_storage.size()) - 1;
        for (int i = static_cast<int>(roles_storage.size()) - 1; i >= 0; --i) {
            if (roles_storage[i] == "user") {
                default_target_idx = i;
                break;
            }
        }

        std::vector<int> markers_needed(contents_storage.size(), 0);
        for (const auto & part : media_parts) {
            int target_idx = (part.message_index >= 0 && part.message_index < static_cast<int>(contents_storage.size()))
                ? part.message_index
                : default_target_idx;
            if (target_idx < 0) target_idx = 0;
            markers_needed[target_idx]++;
        }

        for (size_t i = 0; i < contents_storage.size(); ++i) {
            if (markers_needed[i] > 0) {
                size_t existing = 0;
                size_t p = 0;
                while ((p = contents_storage[i].find(marker_str, p)) != std::string::npos) {
                    existing++;
                    p += marker_str.length();
                }
                while (existing < static_cast<size_t>(markers_needed[i])) {
                    contents_storage[i] = marker_str + "\n" + contents_storage[i];
                    existing++;
                }
            }
        }

        const common_chat_templates * tmpls = holder->get_or_init_chat_templates();
        std::string formatted_prompt;
        bool applied_template = false;

        if (tmpls) {
            common_chat_templates_inputs inputs;
            for (size_t i = 0; i < roles_storage.size(); ++i) {
                common_chat_msg msg;
                msg.role = roles_storage[i];
                msg.content = contents_storage[i];
                inputs.messages.push_back(msg);
            }
            inputs.add_generation_prompt = true;
            inputs.use_jinja = true;
            inputs.enable_thinking = enable_thinking;
            inputs.chat_template_kwargs["enable_thinking"] = enable_thinking ? "true" : "false";
            inputs.reasoning_format = COMMON_REASONING_FORMAT_AUTO;

            const auto sess_t0 = std::chrono::steady_clock::now();
            try {
                chat_session = std::make_unique<common_chat_session>(tmpls, holder->vocab, inputs);
                formatted_prompt = chat_session->prompt().str();
                applied_template = true;
            } catch (const std::exception & e) {
                LOGW("SolusLlamaJNI: Multimodal chat_session init failed: %s", e.what());
                chat_session.reset();
            } catch (...) {
                chat_session.reset();
            }
            chat_session_ms += std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - sess_t0).count();
            if (!applied_template) {
                try {
                    common_chat_params chat_params = common_chat_templates_apply(tmpls, inputs);
                    formatted_prompt = chat_params.prompt.str();
                    applied_template = true;
                } catch (const std::exception & e) {
                    LOGW("SolusLlamaJNI: Multimodal chat template apply failed: %s", e.what());
                } catch (...) {}
            }
        }
        kv_eval_started = std::chrono::steady_clock::now();
        tmpl_tok_ms = std::chrono::duration<double, std::milli>(kv_eval_started - prefill_started).count();

        if (!applied_template) {
            if (!roles_storage.empty()) {
                set_last_failure(SOLUS_FAILURE_UNSUPPORTED_TEMPLATE, -4, "Chat template apply failed for structured messages");
                if (on_error_method) call_jni_string_method_checked(env, callback_obj, on_error_method, "Chat template apply failed for structured messages");
                return -4;
            }
            formatted_prompt = contents_storage.empty() ? "" : contents_storage.back();
        }

        llama_pos new_n_past = 0;
        std::string mm_eval_err;
        bool eval_ok = false;

        while (true) {
            eval_ok = holder->multimodal->eval_multimodal_prompt(
                holder->ctx,
                formatted_prompt,
                media_parts,
                0,
                batch_size,
                max_tokens,
                new_n_past,
                prompt_tokens_count,
                mm_eval_err
            );
            if (eval_ok) break;

            if (mm_eval_err.find("Context capacity exceeded") != std::string::npos) {
                size_t drop_count = oldest_history_turn_size(roles_storage);
                if (drop_count > 0 && roles_storage.size() > drop_count + 1) {
                    size_t first = 0;
                    while (first < roles_storage.size() && roles_storage[first] == "system") ++first;
                    for (size_t d = 0; d < drop_count && first < roles_storage.size(); ++d) {
                        roles_storage.erase(roles_storage.begin() + first);
                        contents_storage.erase(contents_storage.begin() + first);
                    }

                    // Remove media parts belonging to dropped turns and re-index remaining parts
                    for (auto it = media_parts.begin(); it != media_parts.end(); ) {
                        if (it->message_index >= static_cast<int>(first) &&
                            it->message_index < static_cast<int>(first + drop_count)) {
                            it = media_parts.erase(it);
                        } else {
                            if (it->message_index >= static_cast<int>(first + drop_count)) {
                                it->message_index -= static_cast<int>(drop_count);
                            }
                            ++it;
                        }
                    }

                    int cur_target_idx = static_cast<int>(contents_storage.size()) - 1;
                    for (int i = static_cast<int>(roles_storage.size()) - 1; i >= 0; --i) {
                        if (roles_storage[i] == "user") {
                            cur_target_idx = i;
                            break;
                        }
                    }

                    std::vector<int> loop_markers_needed(contents_storage.size(), 0);
                    for (auto & part : media_parts) {
                        int t_idx = (part.message_index >= 0 && part.message_index < static_cast<int>(contents_storage.size()))
                            ? part.message_index
                            : cur_target_idx;
                        if (t_idx < 0) t_idx = 0;
                        part.message_index = t_idx;
                        loop_markers_needed[t_idx]++;
                    }

                    for (size_t i = 0; i < contents_storage.size(); ++i) {
                        size_t p = 0;
                        while ((p = contents_storage[i].find(marker_str, p)) != std::string::npos) {
                            contents_storage[i].erase(p, marker_str.length());
                            if (p < contents_storage[i].length() && contents_storage[i][p] == '\n') {
                                contents_storage[i].erase(p, 1);
                            }
                        }
                        for (int m = 0; m < loop_markers_needed[i]; ++m) {
                            contents_storage[i] = marker_str + "\n" + contents_storage[i];
                        }
                    }

                    if (tmpls) {
                        common_chat_templates_inputs loop_inputs;
                        for (size_t i = 0; i < roles_storage.size(); ++i) {
                            common_chat_msg msg;
                            msg.role = roles_storage[i];
                            msg.content = contents_storage[i];
                            loop_inputs.messages.push_back(msg);
                        }
                        loop_inputs.add_generation_prompt = true;
                        loop_inputs.use_jinja = true;
                        loop_inputs.enable_thinking = enable_thinking;
                        loop_inputs.chat_template_kwargs["enable_thinking"] = enable_thinking ? "true" : "false";
                        loop_inputs.reasoning_format = COMMON_REASONING_FORMAT_AUTO;
                        try {
                            chat_session = std::make_unique<common_chat_session>(tmpls, holder->vocab, loop_inputs);
                            formatted_prompt = chat_session->prompt().str();
                            continue;
                        } catch (...) {
                            chat_session.reset();
                        }
                    }
                }
            }
            break;
        }

        if (!eval_ok) {
            if (holder->stop_requested.load(std::memory_order_relaxed) ||
                holder->is_closed.load(std::memory_order_relaxed) ||
                (gid != 0 && holder->cancelled_generation_id.load(std::memory_order_acquire) >= gid)) {
                set_last_failure(SOLUS_FAILURE_USER_STOPPED, 1, "Stopped during multimodal prompt decode");
                if (on_stop_method) call_jni_void_method_checked(env, callback_obj, on_stop_method);
                return 1;
            }
            if (mm_eval_err.find("Context capacity exceeded") != std::string::npos) {
                set_last_failure(SOLUS_FAILURE_CONTEXT_CAPACITY, -7, mm_eval_err);
                if (on_error_method) call_jni_string_method_checked(env, callback_obj, on_error_method, mm_eval_err.c_str());
                return -7;
            }
            set_last_failure(SOLUS_FAILURE_PROMPT_DECODE_FAILED, -5, mm_eval_err);
            if (on_error_method) call_jni_string_method_checked(env, callback_obj, on_error_method, mm_eval_err.c_str());
            return -5;
        }

        n_cur = static_cast<int>(new_n_past);
        // M-RoPE positions can be smaller than the number of occupied KV cells.
        reused_tokens_count = 0;
    } else {
        // Standard text generation with Jinja chat templates and prefix caching
        std::vector<llama_token> prompt_tokens;
        std::string prompt_err;
        int prompt_cat = SOLUS_FAILURE_NONE;
        if (!format_and_tokenize_prompt(holder.get(), env, prompt_str, roles_array, contents_array, prompt_tokens, prompt_err, prompt_cat, max_tokens, 0, SIZE_MAX, enable_thinking, &chat_session, &chat_session_ms)) {
            set_last_failure(prompt_cat, -4, prompt_err);
            if (on_error_method) call_jni_string_method_checked(env, callback_obj, on_error_method, prompt_err.c_str());
            return -4;
        }
        kv_eval_started = std::chrono::steady_clock::now();
        tmpl_tok_ms = std::chrono::duration<double, std::milli>(kv_eval_started - prefill_started).count();

        size_t reused_tokens = reusable_prompt_tokens(holder->cached_tokens, prompt_tokens);
        llama_memory_t mem = llama_get_memory(holder->ctx);
        // IRIDIS SWA guard: if sliding-window attention evicted the start of the cached prefix,
        // partial rollback into an incomplete window is unsafe/invalid — clear cleanly instead.
        if (reused_tokens > 0 && mem && llama_model_n_swa(holder->model) > 0) {
            const llama_pos pos_min = llama_memory_seq_pos_min(mem, 0);
            if (pos_min > 0 && static_cast<llama_pos>(reused_tokens) < pos_min) {
                LOGI("SolusLlamaJNI: SWA evicted prefix (reused=%zu pos_min=%d); clearing KV cache", reused_tokens, static_cast<int>(pos_min));
                reused_tokens = 0;
            }
        }
        bool rm_ok = reused_tokens > 0 && mem && llama_memory_seq_rm(mem, 0, static_cast<llama_pos>(reused_tokens), -1);
        if (reused_tokens == 0 || !rm_ok) {
            if (reused_tokens > 0 && !rm_ok) {
                LOGI("SolusLlamaJNI: KV partial rollback failed (reused=%zu); clearing KV cache", reused_tokens);
            }
            clear_prompt_cache(holder);
            reused_tokens = 0;
        } else {
            holder->cached_tokens.resize(reused_tokens);
        }

        prompt_tokens_count = prompt_tokens.size();
        reused_tokens_count = reused_tokens;

        if (llama_model_has_encoder(holder->model)) {
            clear_prompt_cache(holder);
            reused_tokens = 0;
            reused_tokens_count = 0;

            if (holder->stop_requested.load(std::memory_order_relaxed) || holder->is_closed.load(std::memory_order_relaxed)) {
                set_last_failure(SOLUS_FAILURE_USER_STOPPED, 1, "Stopped during prompt encode");
                if (on_stop_method) call_jni_void_method_checked(env, callback_obj, on_stop_method);
                return 1;
            }

            uint32_t ubatch = llama_n_ubatch(holder->ctx);
            if (ubatch > 0 && prompt_tokens.size() > static_cast<size_t>(ubatch)) {
                clear_prompt_cache(holder);
                std::string err_msg = "Prompt tokens (" + std::to_string(prompt_tokens.size()) +
                                      ") exceed encoder micro-batch limit (" + std::to_string(ubatch) + ")";
                LOGE("SolusLlamaJNI: %s", err_msg.c_str());
                set_last_failure(SOLUS_FAILURE_CONTEXT_CAPACITY, -7, err_msg);
                if (on_error_method) call_jni_string_method_checked(env, callback_obj, on_error_method, err_msg.c_str());
                return -7;
            }

            llama_batch enc_batch = llama_batch_init(static_cast<int32_t>(prompt_tokens.size()), 0, 1);
            for (size_t i = 0; i < prompt_tokens.size(); ++i) {
                batch_add(enc_batch, prompt_tokens[i], static_cast<llama_pos>(i), seq_ids, true);
            }

            int32_t enc_res = llama_encode(holder->ctx, enc_batch);
            llama_batch_free(enc_batch);

            if (enc_res != 0) {
                clear_prompt_cache(holder);
                if (enc_res == 2 || holder->stop_requested.load(std::memory_order_relaxed) || holder->is_closed.load(std::memory_order_relaxed)) {
                    set_last_failure(SOLUS_FAILURE_USER_STOPPED, 1, "Stopped during prompt encode");
                    if (on_stop_method) call_jni_void_method_checked(env, callback_obj, on_stop_method);
                    return 1;
                }
                std::string detail;
                {
                    std::lock_guard<std::mutex> lock(g_log_mutex);
                    detail = g_last_error_log.empty() ? "Failed to encode prompt tokens" : "Failed to encode prompt tokens: " + g_last_error_log;
                }
                set_last_failure(SOLUS_FAILURE_PROMPT_DECODE_FAILED, -5, detail);
                if (on_error_method) call_jni_string_method_checked(env, callback_obj, on_error_method, detail.c_str());
                return -5;
            }

            if (solus_has_numerical_anomaly() || !audit_logits_numerics(holder->ctx, "PROMPT_ENCODE", static_cast<int>(prompt_tokens.size() - 1))) {
                set_last_failure(SOLUS_FAILURE_NUMERICAL_INSTABILITY, -2, "Numerical anomaly after prompt encode");
                clear_prompt_cache(holder);
                if (on_error_method) call_jni_string_method_checked(env, callback_obj, on_error_method, "Numerical anomaly after prompt encode");
                return -2;
            }

            llama_token decoder_start_token = llama_model_decoder_start_token(holder->model);
            if (decoder_start_token == LLAMA_TOKEN_NULL) {
                decoder_start_token = llama_vocab_bos(holder->vocab);
            }
            if (decoder_start_token == LLAMA_TOKEN_NULL) {
                clear_prompt_cache(holder);
                set_last_failure(SOLUS_FAILURE_UNSUPPORTED_TEMPLATE, -3, "Model defines neither a decoder start token nor a BOS token");
                if (on_error_method) call_jni_string_method_checked(env, callback_obj, on_error_method, "Model defines neither a decoder start token nor a BOS token");
                return -3;
            }
            batch.n_tokens = 0;
            batch_add(batch, decoder_start_token, 0, seq_ids, true);
            int32_t start_dec_res = llama_decode(holder->ctx, batch);
            if (start_dec_res != 0) {
                clear_prompt_cache(holder);
                if (start_dec_res == 2 || holder->stop_requested.load(std::memory_order_relaxed) || holder->is_closed.load(std::memory_order_relaxed)) {
                    set_last_failure(SOLUS_FAILURE_USER_STOPPED, 1, "Stopped during decoder start");
                    if (on_stop_method) call_jni_void_method_checked(env, callback_obj, on_stop_method);
                    return 1;
                }
                set_last_failure(SOLUS_FAILURE_PROMPT_DECODE_FAILED, -5, "Failed to decode decoder start token");
                if (on_error_method) call_jni_string_method_checked(env, callback_obj, on_error_method, "Failed to decode decoder start token");
                return -5;
            }
            batch.n_tokens = 0;

            n_cur = 1;
        } else {
            bool aborted = false;
            bool decode_failed = false;
            int32_t last_dec_res = 0;
            for (size_t i = reused_tokens; i < prompt_tokens.size(); ++i) {
                if (holder->stop_requested.load(std::memory_order_relaxed) || holder->is_closed.load(std::memory_order_relaxed)) {
                    aborted = true;
                    break;
                }
                bool is_last = (i == prompt_tokens.size() - 1);
                batch_add(batch, prompt_tokens[i], static_cast<llama_pos>(i), seq_ids, is_last);

                if (batch.n_tokens == batch_size || is_last) {
                    int32_t dec_res = llama_decode(holder->ctx, batch);
                    if (dec_res != 0) {
                        last_dec_res = dec_res;
                        decode_failed = true;
                        break;
                    }
                    if (is_last || solus_has_numerical_anomaly()) {
                        if (solus_has_numerical_anomaly() || !audit_logits_numerics(holder->ctx, "PROMPT_DECODE", static_cast<int>(i))) {
                            set_last_failure(SOLUS_FAILURE_NUMERICAL_INSTABILITY, -2, "Numerical anomaly after prompt decode");
                            clear_prompt_cache(holder);
                            if (on_error_method) call_jni_string_method_checked(env, callback_obj, on_error_method, "Numerical anomaly after prompt decode");
                            return -2;
                        }
                    }
                    batch.n_tokens = 0;
                }
            }

            if (decode_failed || aborted) {
                clear_prompt_cache(holder);
                if (last_dec_res == 2 || holder->stop_requested.load(std::memory_order_relaxed) || holder->is_closed.load(std::memory_order_relaxed)) {
                    set_last_failure(SOLUS_FAILURE_USER_STOPPED, 1, "Stopped during prompt decode");
                    if (on_stop_method) call_jni_void_method_checked(env, callback_obj, on_stop_method);
                    return 1;
                } else if (last_dec_res == 1) {
                    set_last_failure(SOLUS_FAILURE_CONTEXT_CAPACITY, -7, "Context capacity exceeded during prompt decode (no KV slot available)");
                    if (on_error_method) call_jni_string_method_checked(env, callback_obj, on_error_method, "Context capacity exceeded during prompt decode (no KV slot available)");
                    return -7;
                } else {
                    std::string detail;
                    {
                        std::lock_guard<std::mutex> lock(g_log_mutex);
                        detail = g_last_error_log.empty() ? "Failed to decode prompt tokens" : "Failed to decode prompt tokens: " + g_last_error_log;
                    }
                    set_last_failure(SOLUS_FAILURE_PROMPT_DECODE_FAILED, -5, detail);
                    if (on_error_method) call_jni_string_method_checked(env, callback_obj, on_error_method, detail.c_str());
                    return -5;
                }
            }

            holder->cached_tokens = prompt_tokens;
            n_cur = static_cast<int>(prompt_tokens.size());
        }
    }

    // Initialize Sampler Chain
    llama_sampler_chain_params sparams = llama_sampler_chain_default_params();
    llama_sampler * smpl = llama_sampler_chain_init(sparams);
    if (!smpl) {
        set_last_failure(SOLUS_FAILURE_OUT_OF_MEMORY, -9, "Failed to allocate sampler chain");
        if (on_error_method) call_jni_string_method_checked(env, callback_obj, on_error_method, "Failed to allocate sampler chain");
        return -9;
    }
    lease_guard.smpl = smpl;

    float eff_temp = temperature >= 0.0f ? temperature : 0.7f;
    if (eff_temp <= 0.0f) {
        llama_sampler_chain_add(smpl, llama_sampler_init_greedy());
    } else {
        float eff_repeat_penalty = repeat_penalty > 0.0f ? repeat_penalty : 1.1f;
        if (eff_repeat_penalty > 1.0f) {
            int32_t n_vocab = llama_vocab_n_tokens(holder->vocab);
            llama_sampler_chain_add(smpl, llama_sampler_init_penalties(n_vocab, 64, eff_repeat_penalty, 0.0f, 0.0f));
        }
        int eff_top_k = top_k > 0 ? top_k : (top_k < 0 ? 40 : 0);
        if (eff_top_k > 0) {
            llama_sampler_chain_add(smpl, llama_sampler_init_top_k(eff_top_k));
        }
        float eff_top_p = (top_p > 0.0f && top_p <= 1.0f) ? top_p : (top_p < 0.0f ? 0.95f : 1.0f);
        if (eff_top_p < 1.0f) {
            llama_sampler_chain_add(smpl, llama_sampler_init_top_p(eff_top_p, 1));
        }
        float eff_min_p = (min_p > 0.0f && min_p < 1.0f) ? min_p : (min_p < 0.0f ? 0.05f : 0.0f);
        if (eff_min_p > 0.0f) {
            llama_sampler_chain_add(smpl, llama_sampler_init_min_p(eff_min_p, 1));
        }
        llama_sampler_chain_add(smpl, llama_sampler_init_temp(eff_temp));
        uint32_t eff_seed = seed != 0 ? static_cast<uint32_t>(seed) : LLAMA_DEFAULT_SEED;
        llama_sampler_chain_add(smpl, llama_sampler_init_dist(eff_seed));
    }

    const auto decode_started = std::chrono::steady_clock::now();
    {
        const double prefill_total_ms = std::chrono::duration<double, std::milli>(decode_started - prefill_started).count();
        const double kv_eval_ms = std::chrono::duration<double, std::milli>(decode_started - kv_eval_started).count();
        const size_t eval_tokens = prompt_tokens_count > reused_tokens_count ? (prompt_tokens_count - reused_tokens_count) : 0;
        const double pp_tok_s = (kv_eval_ms > 0.0 && eval_tokens > 0) ? (static_cast<double>(eval_tokens) * 1000.0 / kv_eval_ms) : 0.0;
        LOGI("SolusLlamaJNI: PREFILL total=%.0fms tmpl_tok=%.0fms sess=%.0fms kv_eval=%.0fms tok=%zu reused=%zu eval=%zu pp=%.1f tok/s ctx=%d b=%d/%d thr=%d/%d backend=%s load=%s kv=%s fa=%s",
             prefill_total_ms, tmpl_tok_ms, chat_session_ms, kv_eval_ms,
             prompt_tokens_count, reused_tokens_count, eval_tokens, pp_tok_s,
             holder->n_ctx, holder->n_batch, holder->n_ubatch,
             holder->n_threads, holder->n_threads_batch,
             (holder->active_backend == SOLUS_BACKEND_VULKAN) ? "Vulkan" : "CPU",
             holder->load_mode_name.c_str(),
             holder->kv_type_name.c_str(),
             holder->fa_type_name.c_str());
    }
    // Narrow the calling thread onto fast performance cores for memory-bound decode
    // (prefill above ran across the wider n_threads_batch core mask).
    SolusThreadPolicyGuard decode_policy_guard(holder->n_threads, -4);
    int n_generated = 0;
    int max_gen = max_tokens > 0 ? max_tokens : 1024;
    std::string utf8_stream_buf;
    llama_token eos_token = llama_vocab_eos(holder->vocab);

    bool first_token_notified = false;
    bool aborted = false;
    bool hit_context_limit = false;
    bool thinking_started = false;
    bool thinking_finished = false;
    std::string rolling_piece_window;
    std::string raw_generated;
    int consecutive_parser_failures = 0;
    int silent_structured_tokens = 0;
    bool emitted_any_structured = false;
    std::string last_accepted_content;
    std::string last_accepted_reasoning;
    size_t last_accepted_content_len = 0;
    size_t last_accepted_reasoning_len = 0;
    bool last_sent_thinking_active = false;
    bool sent_any_structured_frame = false;
    auto last_structured_emit_time = std::chrono::steady_clock::now();
    if (chat_session && !chat_session->thinking_start_tag().empty()) {
        ReasoningPrefixState prefix_state = inspect_prefix_reasoning_state(
            chat_session->generation_prompt(),
            chat_session->thinking_start_tag(),
            chat_session->thinking_end_tags()
        );
        if (prefix_state == ReasoningPrefixState::OPEN_THINKING) {
            thinking_started = true;
            thinking_finished = false;
        } else if (prefix_state == ReasoningPrefixState::CLOSED_THINKING) {
            thinking_started = true;
            thinking_finished = true;
        } else {
            thinking_started = false;
            thinking_finished = false;
        }
    }

    while (n_generated < max_gen) {
        holder->idle_threadpool();
        if (holder->stop_requested.load(std::memory_order_relaxed) || holder->is_closed.load(std::memory_order_relaxed)) {
            aborted = true;
            break;
        }

        const size_t occupied_cells = media_parts.empty() ? static_cast<size_t>(n_cur)
            : prompt_tokens_count + static_cast<size_t>(n_generated);
        if (occupied_cells >= static_cast<size_t>(holder->n_ctx)) {
            set_last_failure(SOLUS_FAILURE_CONTEXT_CAPACITY, -7, "Context window limit reached");
            hit_context_limit = true;
            break;
        }

        const bool audit_full_logits =
            (n_generated == 0) ||
            (holder->active_backend == SOLUS_BACKEND_VULKAN && (n_generated & 31) == 0);
        if (solus_has_numerical_anomaly() || (audit_full_logits && !audit_logits_numerics(holder->ctx, "PRE_SAMPLE", n_cur))) {
            set_last_failure(SOLUS_FAILURE_NUMERICAL_INSTABILITY, -2, "Numerical anomaly before sample");
            clear_prompt_cache(holder);
            if (on_error_method) call_jni_string_method_checked(env, callback_obj, on_error_method, "Numerical anomaly before sample");
            return -2;
        }

        llama_token token = llama_sampler_sample(smpl, holder->ctx, -1);
        const int32_t n_vocab_gen = llama_vocab_n_tokens(holder->vocab);
        if (token < 0 || token >= n_vocab_gen) {
            clear_prompt_cache(holder);
            set_last_failure(SOLUS_FAILURE_GENERATION_DECODE_FAILED, -6, "Sampler returned out-of-bounds token id");
            if (on_error_method) call_jni_string_method_checked(env, callback_obj, on_error_method, "Sampler returned out-of-bounds token id");
            return -6;
        }

        if (llama_vocab_is_eog(holder->vocab, token) || token == eos_token) {
            break;
        }

        if (!first_token_notified) {
            first_token_notified = true;
            if (on_first_token_method) call_jni_void_method_checked(env, callback_obj, on_first_token_method);
        }

        char piece_buf[128] = {0};
        int n_piece = llama_token_to_piece(holder->vocab, token, piece_buf, sizeof(piece_buf), 0, false);
        if (n_piece < 0) {
            std::vector<char> big_piece(-n_piece);
            n_piece = llama_token_to_piece(holder->vocab, token, big_piece.data(), big_piece.size(), 0, false);
            if (n_piece > 0) utf8_stream_buf.append(big_piece.data(), n_piece);
        } else if (n_piece > 0) {
            utf8_stream_buf.append(piece_buf, n_piece);
        }

        std::string piece_to_emit = extract_complete_utf8(utf8_stream_buf);
        if (!piece_to_emit.empty() && raw_generated.size() < 65536) {
            raw_generated.append(piece_to_emit);
        }
        if (!piece_to_emit.empty() && !holder->stop_requested.load(std::memory_order_relaxed) && !holder->is_closed.load(std::memory_order_relaxed)) {
            if (!call_jni_string_method_checked(env, callback_obj, on_token_method, piece_to_emit.c_str())) {
                aborted = true;
                break;
            }
        }

        if (chat_session && on_structured_token_method && !holder->stop_requested.load(std::memory_order_relaxed) && !holder->is_closed.load(std::memory_order_relaxed)) {
            std::string token_piece = common_token_to_piece(holder->vocab, token, true);
            rolling_piece_window += token_piece;
            if (rolling_piece_window.size() > 128) {
                rolling_piece_window.erase(0, rolling_piece_window.size() - 128);
            }
            common_chat_input token_chunk;
            token_chunk.append(token_piece, token);
            bool is_thinking_active = false;
            try {
                chat_session->feed(token_chunk);
                consecutive_parser_failures = 0;
                const auto & cmsg = chat_session->msg();
                const bool structured_changed =
                    !sent_any_structured_frame ||
                    cmsg.content.size() != last_accepted_content_len ||
                    cmsg.reasoning_content.size() != last_accepted_reasoning_len;
                const bool has_visible_output = !cmsg.content.empty() || !cmsg.reasoning_content.empty();
                if (has_visible_output) {
                    emitted_any_structured = true;
                    silent_structured_tokens = 0;
                } else {
                    silent_structured_tokens++;
                }
                if (!cmsg.reasoning_content.empty()) {
                    thinking_started = true;
                }
                if (!cmsg.content.empty()) {
                    thinking_finished = true;
                }
                for (const auto & end_tag : chat_session->thinking_end_tags()) {
                    if (!end_tag.empty() && rolling_piece_window.find(end_tag) != std::string::npos) {
                        thinking_finished = true;
                        break;
                    }
                }
                is_thinking_active = thinking_started && !thinking_finished;
                const bool state_flipped = is_thinking_active != last_sent_thinking_active;
                const auto now_structured = std::chrono::steady_clock::now();
                const bool interval_elapsed = std::chrono::duration_cast<std::chrono::milliseconds>(
                    now_structured - last_structured_emit_time).count() >= 40;
                if ((has_visible_output || (is_thinking_active && emitted_any_structured)) &&
                    (!sent_any_structured_frame || state_flipped || (structured_changed && interval_elapsed))) {
                    sent_any_structured_frame = true;
                    last_sent_thinking_active = is_thinking_active;
                    last_accepted_content = cmsg.content;
                    last_accepted_reasoning = cmsg.reasoning_content;
                    last_accepted_content_len = cmsg.content.size();
                    last_accepted_reasoning_len = cmsg.reasoning_content.size();
                    last_structured_emit_time = now_structured;
                    if (!call_jni_structured_token_method_checked(env, callback_obj, on_structured_token_method,
                            cmsg.content.c_str(), cmsg.reasoning_content.c_str(), is_thinking_active)) {
                        aborted = true;
                        break;
                    }
                }
                // Guard against templates whose PEG parser silently swallows tokens (e.g. Qwen3.5/DeepSeek distills
                // after a pre-closed <think>\n\n</think>\n\n prompt). In plain chat, reset chat_session so Kotlin's
                // rawBuffer (parsed by ThinkingTextUtils) handles the full stream in O(1) per token.
                if (holder->tool_request_json.empty() && !emitted_any_structured &&
                    silent_structured_tokens >= 16 && raw_generated.find("<tool_call>") == std::string::npos) {
                    LOGW("SolusLlamaJNI: structured parser produced no output after %d tokens; falling back to raw token stream",
                         silent_structured_tokens);
                    chat_session.reset();
                }
            } catch (const std::exception & e) {
                consecutive_parser_failures++;
                LOGW("SolusLlamaJNI: chat_session feed error (%d consecutive): %s", consecutive_parser_failures, e.what());
                for (const auto & end_tag : chat_session->thinking_end_tags()) {
                    if (!end_tag.empty() && rolling_piece_window.find(end_tag) != std::string::npos) {
                        thinking_finished = true;
                        break;
                    }
                }
                is_thinking_active = thinking_started && !thinking_finished;
                if (!last_accepted_content.empty() || !last_accepted_reasoning.empty() || (is_thinking_active && emitted_any_structured)) {
                    if (!call_jni_structured_token_method_checked(env, callback_obj, on_structured_token_method,
                            last_accepted_content.c_str(), last_accepted_reasoning.c_str(), is_thinking_active)) {
                        aborted = true;
                        break;
                    }
                }
                if (consecutive_parser_failures >= 5 && !holder->stop_requested.load(std::memory_order_relaxed) && !holder->is_closed.load(std::memory_order_relaxed)) {
                    LOGW("SolusLlamaJNI: disabling structured parser after %d consecutive failures; falling back to raw token stream (%s)",
                         consecutive_parser_failures, e.what());
                    chat_session.reset();
                }
            } catch (...) {
                consecutive_parser_failures++;
                is_thinking_active = thinking_started && !thinking_finished;
                if (!last_accepted_content.empty() || !last_accepted_reasoning.empty() || (is_thinking_active && emitted_any_structured)) {
                    if (!call_jni_structured_token_method_checked(env, callback_obj, on_structured_token_method,
                            last_accepted_content.c_str(), last_accepted_reasoning.c_str(), is_thinking_active)) {
                        aborted = true;
                        break;
                    }
                }
                if (consecutive_parser_failures >= 5 && !holder->stop_requested.load(std::memory_order_relaxed) && !holder->is_closed.load(std::memory_order_relaxed)) {
                    LOGW("SolusLlamaJNI: disabling structured parser after %d consecutive unknown failures; falling back to raw token stream",
                         consecutive_parser_failures);
                    chat_session.reset();
                }
            }
        }

        batch.n_tokens = 0;
        batch_add(batch, token, static_cast<llama_pos>(n_cur), seq_ids, true);

        const int32_t gen_dec_res = llama_decode(holder->ctx, batch);
        if (gen_dec_res != 0) {
            if (gen_dec_res == 2 || holder->stop_requested.load(std::memory_order_relaxed) || holder->is_closed.load(std::memory_order_relaxed)) {
                aborted = true;
                break;
            }
            clear_prompt_cache(holder);
            if (gen_dec_res == 1) {
                set_last_failure(SOLUS_FAILURE_CONTEXT_CAPACITY, -7, "Context capacity exceeded during token generation (no KV slot available)");
                if (on_error_method) call_jni_string_method_checked(env, callback_obj, on_error_method, "Context capacity exceeded during token generation (no KV slot available)");
                return -7;
            }
            std::string detail;
            {
                std::lock_guard<std::mutex> lock(g_log_mutex);
                detail = g_last_error_log.empty() ? "Decode failed during token generation" : "Decode failed during token generation: " + g_last_error_log;
            }
            set_last_failure(SOLUS_FAILURE_GENERATION_DECODE_FAILED, -6, detail);
            if (on_error_method) call_jni_string_method_checked(env, callback_obj, on_error_method, detail.c_str());
            return -6;
        }

        holder->cached_tokens.push_back(token);
        n_cur++;
        n_generated++;
    }

    if (!utf8_stream_buf.empty() && !aborted && !holder->stop_requested.load(std::memory_order_relaxed) && !holder->is_closed.load(std::memory_order_relaxed)) {
        raw_generated.append(utf8_stream_buf);
        call_jni_string_method_checked(env, callback_obj, on_token_method, utf8_stream_buf.c_str());
    }

    if (chat_session) {
        try {
            chat_session->finish(); // common_chat_parse applies the template's native PEG parser.
            const auto & msg = chat_session->msg();
            if (!holder->tool_request_json.empty() && !aborted) {
                holder->tool_response_json = common_chat_msgs_to_json_oaicompat({msg}).at(0).dump();
            }
            if (on_structured_token_method && !aborted) {
                const bool finish_has_visible = !msg.content.empty() || !msg.reasoning_content.empty();
                if (finish_has_visible || emitted_any_structured || !holder->tool_request_json.empty()) {
                    call_jni_structured_token_method_checked(env, callback_obj, on_structured_token_method,
                        msg.content.c_str(), msg.reasoning_content.c_str(), false);
                }
            }
        } catch (const std::exception & e) {
            LOGW("SolusLlamaJNI: chat_session finish error: %s", e.what());
            if (on_structured_token_method && !aborted &&
                (emitted_any_structured || !last_accepted_content.empty() || !last_accepted_reasoning.empty())) {
                call_jni_structured_token_method_checked(env, callback_obj, on_structured_token_method,
                    last_accepted_content.c_str(), last_accepted_reasoning.c_str(), false);
            }
        } catch (...) {
            if (on_structured_token_method && !aborted &&
                (emitted_any_structured || !last_accepted_content.empty() || !last_accepted_reasoning.empty())) {
                call_jni_structured_token_method_checked(env, callback_obj, on_structured_token_method,
                    last_accepted_content.c_str(), last_accepted_reasoning.c_str(), false);
            }
        }
    }

    if (!media_parts.empty()) {
        clear_prompt_cache(holder);
    }

    const auto decode_finished = std::chrono::steady_clock::now();
    const double prefill_ms = std::chrono::duration<double, std::milli>(decode_started - prefill_started).count();
    const double decode_ms = std::chrono::duration<double, std::milli>(decode_finished - decode_started).count();

    const int total_prompt_tokens = static_cast<int>(prompt_tokens_count);
    const int reused_prompt_tokens = static_cast<int>(reused_tokens_count);
    const int evaluated_prompt_tokens = static_cast<int>(prompt_tokens_count > reused_tokens_count ? prompt_tokens_count - reused_tokens_count : 0);

    if (aborted) {
        clear_prompt_cache(holder);
        set_last_failure(SOLUS_FAILURE_USER_STOPPED, 1, "Generation stopped");
        if (on_metrics_ext_method) {
            env->CallVoidMethod(callback_obj, on_metrics_ext_method,
                static_cast<jlong>(prefill_ms), static_cast<jlong>(decode_ms), static_cast<jint>(n_generated),
                static_cast<jint>(total_prompt_tokens), static_cast<jint>(reused_prompt_tokens), static_cast<jint>(evaluated_prompt_tokens));
            if (env->ExceptionCheck()) env->ExceptionClear();
        }
        if (on_stop_method) call_jni_void_method_checked(env, callback_obj, on_stop_method);
        return 1;
    }

    if (hit_context_limit) {
        clear_prompt_cache(holder);
        set_last_failure(SOLUS_FAILURE_CONTEXT_CAPACITY, -7, "Context window limit reached");
        if (on_metrics_ext_method) {
            env->CallVoidMethod(callback_obj, on_metrics_ext_method,
                static_cast<jlong>(prefill_ms), static_cast<jlong>(decode_ms), static_cast<jint>(n_generated),
                static_cast<jint>(total_prompt_tokens), static_cast<jint>(reused_prompt_tokens), static_cast<jint>(evaluated_prompt_tokens));
            if (env->ExceptionCheck()) env->ExceptionClear();
        }
        if (on_error_method) call_jni_string_method_checked(env, callback_obj, on_error_method, "Context window limit reached");
        return -7;
    }

    set_last_failure(SOLUS_FAILURE_NONE, 0, "");
    if (on_metrics_ext_method) {
        env->CallVoidMethod(callback_obj, on_metrics_ext_method,
            static_cast<jlong>(prefill_ms), static_cast<jlong>(decode_ms), static_cast<jint>(n_generated),
            static_cast<jint>(total_prompt_tokens), static_cast<jint>(reused_prompt_tokens), static_cast<jint>(evaluated_prompt_tokens));
        if (env->ExceptionCheck()) env->ExceptionClear();
    }
    if (on_complete_method) call_jni_void_method_checked(env, callback_obj, on_complete_method);
    return 0;
} catch (const std::bad_alloc &) {
    if (!env->ExceptionCheck()) {
        if (jclass cls = env->FindClass("java/lang/OutOfMemoryError")) {
            env->ThrowNew(cls, "Native generation ran out of memory");
            env->DeleteLocalRef(cls);
        }
    }
    return -1;
} catch (const std::exception & error) {
    if (!env->ExceptionCheck()) {
        if (jclass cls = env->FindClass("java/lang/IllegalStateException")) {
            env->ThrowNew(cls, error.what());
            env->DeleteLocalRef(cls);
        }
    }
    return -1;
} catch (...) {
    if (!env->ExceptionCheck()) {
        if (jclass cls = env->FindClass("java/lang/IllegalStateException")) {
            env->ThrowNew(cls, "Native generation failed");
            env->DeleteLocalRef(cls);
        }
    }
    return -1;
}

JNIEXPORT jint JNICALL
Java_com_shounak_localmeshai_ai_LlamaCppEngine_nativeGenerateStream(
        JNIEnv *env,
        jobject thiz,
        jlong handle,
        jlong generation_id,
        jstring prompt_str,
        jobjectArray roles_array,
        jobjectArray contents_array,
        jfloat temperature,
        jfloat top_p,
        jint top_k,
        jfloat min_p,
        jfloat repeat_penalty,
        jint max_tokens,
        jint seed,
        jboolean enable_thinking,
        jobject callback_obj) {
    return Java_com_shounak_localmeshai_ai_LlamaCppEngine_nativeGenerateMultimodalStream(
        env, thiz, handle, generation_id, prompt_str, roles_array, contents_array,
        nullptr, nullptr, nullptr, nullptr, nullptr, nullptr,
        temperature, top_p, top_k, min_p, repeat_penalty, max_tokens, seed, enable_thinking, callback_obj);
}

JNIEXPORT void JNICALL
Java_com_shounak_localmeshai_ai_LlamaCppEngine_nativeStop(
        JNIEnv * /* env */,
        jobject /* thiz */,
        jlong handle,
        jlong generation_id) {
    auto holder = acquire_holder(handle);
    if (!holder) return;
    uint64_t gid = static_cast<uint64_t>(generation_id);
    std::lock_guard<std::mutex> lock(holder->state_mutex);
    const auto active = holder->active_generation_id.load(std::memory_order_acquire);
    if (gid != 0 && active != 0 && gid < active) return;
    if (gid == 0) gid = active;
    if (gid > holder->cancelled_generation_id.load(std::memory_order_relaxed)) holder->cancelled_generation_id.store(gid, std::memory_order_release);
    holder->stop_requested.store(true, std::memory_order_release);
    if (holder->multimodal) {
        holder->multimodal->request_cancel();
    }
}

JNIEXPORT jboolean JNICALL
Java_com_shounak_localmeshai_ai_LlamaCppEngine_nativeSetThreads(
        JNIEnv * /* env */,
        jclass /* clazz */,
        jlong handle,
        jint n_threads,
        jint n_threads_batch) {
    auto holder = acquire_holder(handle);
    if (!holder) return JNI_FALSE;
    NativeLeaseGuard lease_guard(holder);
    if (!lease_guard.try_acquire() || !holder->ctx) return JNI_FALSE;

    const int hw_cores = std::max(1, (int)std::thread::hardware_concurrency());
    const int max_allowed = std::min(32, std::max(8, hw_cores));
    const int eff_threads = std::max(1, std::min(n_threads > 0 ? (int)n_threads : std::min(8, hw_cores), max_allowed));
    const int eff_batch = std::max(1, std::min(n_threads_batch > 0 ? (int)n_threads_batch : eff_threads, max_allowed));

    std::lock_guard<std::mutex> lock(holder->state_mutex);
    if (holder->is_closed.load() || !holder->ctx) return JNI_FALSE;
    llama_set_n_threads(holder->ctx, eff_threads, eff_batch);
    const int old_threads = holder->n_threads;
    const int old_batch = holder->n_threads_batch;
    holder->n_threads = eff_threads;
    holder->n_threads_batch = eff_batch;
    if (eff_threads != old_threads || eff_batch != old_batch) {
        holder->free_threadpool();
    }
    LOGI("SolusLlamaJNI: Updated runtime thread count to n_threads=%d, n_threads_batch=%d", eff_threads, eff_batch);
    return JNI_TRUE;
}

JNIEXPORT jboolean JNICALL
Java_com_shounak_localmeshai_ai_LlamaCppEngine_nativeSupportsVision(
        JNIEnv * /* env */,
        jclass /* clazz */,
        jlong handle) {
    auto holder = acquire_holder(handle);
    if (!holder) return JNI_FALSE;
    NativeLeaseGuard lease_guard(holder);
    if (!lease_guard.try_acquire() || !holder->multimodal) return JNI_FALSE;
    return holder->multimodal->supports_vision() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jstring JNICALL
Java_com_shounak_localmeshai_ai_LlamaCppEngine_nativeGetMetadata(
        JNIEnv *env,
        jobject /* thiz */,
        jlong handle) {
    auto holder = acquire_holder(handle);
    if (!holder) return nullptr;
    NativeLeaseGuard lease_guard(holder);
    if (!lease_guard.try_acquire() || !holder->model) return nullptr;

    char desc_buf[256] = {0};
    llama_model_desc(holder->model, desc_buf, sizeof(desc_buf));

    char arch_buf[128] = {0};
    llama_model_meta_val_str(holder->model, "general.architecture", arch_buf, sizeof(arch_buf));

    uint64_t n_params = llama_model_n_params(holder->model);
    int32_t n_ctx_train = llama_model_n_ctx_train(holder->model);
    int32_t n_vocab = holder->vocab ? llama_vocab_n_tokens(holder->vocab) : 0;
    const char *chat_tmpl = llama_model_chat_template(holder->model, nullptr);

    bool supports_vision = holder->multimodal && holder->multimodal->supports_vision();
    bool supports_audio = holder->multimodal && holder->multimodal->supports_audio();
    int audio_sample_rate = holder->multimodal ? holder->multimodal->get_audio_sample_rate() : -1;
    bool has_decoder = llama_model_has_decoder(holder->model);

    std::ostringstream json;
    json << "{"
         << "\"desc\":\"" << escape_json(desc_buf) << "\","
         << "\"architecture\":\"" << escape_json(arch_buf) << "\","
         << "\"n_params\":" << n_params << ","
         << "\"n_ctx_train\":" << n_ctx_train << ","
         << "\"n_vocab\":" << n_vocab << ","
         << "\"has_chat_template\":" << (chat_tmpl != nullptr ? "true" : "false") << ","
         << "\"chat_template\":\"" << escape_json(chat_tmpl != nullptr ? chat_tmpl : "") << "\","
         << "\"backend\":\"" << (holder->active_backend == SOLUS_BACKEND_VULKAN ? "Vulkan" : "CPU") << "\","
         << "\"n_ctx\":" << holder->n_ctx << ","
         << "\"n_batch\":" << holder->n_batch << ","
         << "\"n_ubatch\":" << holder->n_ubatch << ","
         << "\"n_gpu_layers\":" << holder->n_gpu_layers << ","
         << "\"effective_offload_kqv\":" << (holder->backend_inspection.effective_offload_kqv ? "true" : "false") << ","
         << "\"is_cpu_isolated\":" << (holder->backend_inspection.is_cpu_isolated ? "true" : "false") << ","
         << "\"gpu_compute_buffer_bytes\":" << static_cast<uint64_t>(holder->backend_inspection.gpu_compute_buffer_bytes) << ","
         << "\"backend_policy_version\":" << holder->backend_inspection.backend_policy_version << ","
         << "\"supports_vision\":" << (supports_vision ? "true" : "false") << ","
         << "\"supports_audio\":" << (supports_audio ? "true" : "false") << ","
         << "\"audio_sample_rate\":" << audio_sample_rate << ","
         << "\"has_decoder\":" << (has_decoder ? "true" : "false") << ","
         << "\"upstream_revision\":\"" << LLAMA_UPSTREAM_REVISION << "\","
         << "\"actual_compute_backends\":[";
    for (size_t i = 0; i < holder->backend_inspection.compute_backend_names.size(); ++i) {
        if (i > 0) json << ",";
        json << "\"" << escape_json(holder->backend_inspection.compute_backend_names[i]) << "\"";
    }
    json << "]}";

    return safe_new_string(env, json.str());
}

JNIEXPORT void JNICALL
Java_com_shounak_localmeshai_ai_LlamaCppEngine_nativeClearProbeReferences(JNIEnv *, jclass) {
    std::lock_guard<std::mutex> lock(g_probe_mutex);
    g_probe_reference_runs.clear();
}

JNIEXPORT jobject JNICALL
Java_com_shounak_localmeshai_ai_LlamaCppEngine_nativeAllocateTensorBuffer(JNIEnv * env, jclass, jlong bytes) {
    if (bytes <= 0 || bytes > 512LL * 1024 * 1024) {
        if (jclass cls = env->FindClass("java/lang/IllegalArgumentException")) {
            env->ThrowNew(cls, "Invalid tensor buffer size");
            env->DeleteLocalRef(cls);
        }
        return nullptr;
    }
    void * memory = std::malloc(static_cast<size_t>(bytes));
    if (!memory) {
        if (jclass cls = env->FindClass("java/lang/OutOfMemoryError")) {
            env->ThrowNew(cls, "Not enough native memory for ONNX logits; shorten the conversation");
            env->DeleteLocalRef(cls);
        }
        return nullptr;
    }
    jobject buffer = env->NewDirectByteBuffer(memory, bytes);
    if (!buffer) std::free(memory);
    return buffer;
}

JNIEXPORT void JNICALL
Java_com_shounak_localmeshai_ai_LlamaCppEngine_nativeFreeTensorBuffer(JNIEnv * env, jclass, jobject buffer) {
    std::free(env->GetDirectBufferAddress(buffer));
}

JNIEXPORT jboolean JNICALL
Java_com_shounak_localmeshai_ai_LlamaCppEngine_nativeWarmup(JNIEnv *, jclass, jlong handle) {
    auto holder = acquire_holder(handle);
    if (!holder) return JNI_FALSE;
    NativeLeaseGuard lease_guard(holder);
    if (!lease_guard.try_acquire() || !holder->ctx || !holder->model || !holder->vocab || llama_jni_abort_callback(holder.get())) {
        return JNI_FALSE;
    }
    clear_prompt_cache(holder);
    llama_token token = llama_vocab_bos(holder->vocab);
    if (token == LLAMA_TOKEN_NULL) {
        auto tokens = common_tokenize(holder->vocab, "Hi", false, false);
        if (tokens.empty()) return JNI_FALSE;
        token = tokens.front();
    }
    int status = warmup_prefill(llama_model_has_encoder(holder->model), [&]() {
        const int encoded = llama_encode(holder->ctx, llama_batch_get_one(&token, 1));
        token = llama_model_decoder_start_token(holder->model);
        if (token == LLAMA_TOKEN_NULL) token = llama_vocab_bos(holder->vocab);
        return token == LLAMA_TOKEN_NULL ? -1 : encoded;
    }, [&]() { return llama_decode(holder->ctx, llama_batch_get_one(&token, 1)); });
    if (status == 0 && !llama_jni_abort_callback(holder.get())) {
        const float * logits = llama_get_logits_ith(holder->ctx, -1);
        if (logits) {
            token = static_cast<llama_token>(std::max_element(logits, logits + llama_vocab_n_tokens(holder->vocab)) - logits);
            status = llama_decode(holder->ctx, llama_batch_get_one(&token, 1));
        } else status = -1;
    }
    clear_prompt_cache(holder);
    llama_perf_context_reset(holder->ctx);
    return status == 0 && !llama_jni_abort_callback(holder.get()) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_shounak_localmeshai_ai_LlamaCppEngine_nativeResetAfterValidation(
        JNIEnv *, jobject, jlong handle) {
    auto holder = acquire_holder(handle);
    if (!holder) return;
    NativeLeaseGuard lease_guard(holder);
    if (!lease_guard.try_acquire()) return;
    clear_prompt_cache(holder);
    solus_clear_numerical_anomaly();
    std::lock_guard<std::mutex> lock(g_probe_mutex);
    g_probe_reference_runs.clear();
}

static bool compute_softmax(const float * logits, int n_vocab, std::vector<float> & out_probs) {
    if (!logits || n_vocab <= 0) return false;
    out_probs.resize(n_vocab);
    float max_logit = logits[0];
    for (int i = 1; i < n_vocab; ++i) {
        if (logits[i] > max_logit) max_logit = logits[i];
    }
    double sum = 0.0;
    for (int i = 0; i < n_vocab; ++i) {
        double e = exp(static_cast<double>(logits[i] - max_logit));
        out_probs[i] = static_cast<float>(e);
        sum += e;
    }
    if (sum <= 0.0 || !std::isfinite(sum)) return false;
    float inv_sum = static_cast<float>(1.0 / sum);
    for (int i = 0; i < n_vocab; ++i) {
        out_probs[i] *= inv_sum;
    }
    return true;
}

JNIEXPORT jstring JNICALL
Java_com_shounak_localmeshai_ai_LlamaCppEngine_nativeProbeReference(
        JNIEnv *env,
        jobject /* thiz */,
        jlong handle,
        jint prompt_index,
        jobjectArray roles_array,
        jobjectArray contents_array,
        jint n_positions,
        jlong operation_control_id) {

    auto holder = acquire_holder(handle);
    if (!holder) return safe_new_string(env, "{\"success\":false,\"error\":\"Context is null\"}");
    NativeLeaseGuard lease_guard(holder);
    if (!lease_guard.try_acquire() || !holder->ctx || !holder->model || !holder->vocab) {
        return safe_new_string(env, "{\"success\":false,\"error\":\"Context or model is null\"}");
    }

    std::shared_ptr<NativeOperationControl> op_control =
        NativeOperationControlRegistry::instance().get(static_cast<uint64_t>(operation_control_id));

    std::vector<llama_token> prompt_tokens;
    std::string err;
    int cat = SOLUS_FAILURE_NONE;
    if (!format_and_tokenize_prompt(holder.get(), env, nullptr, roles_array, contents_array, prompt_tokens, err, cat)) {
        std::string res = std::string("{\"success\":false,\"error\":\"") + escape_json(err) + "\",\"category\":\"" + solus_failure_category_name(cat) + "\"}";
        return safe_new_string(env, res);
    }

    clear_prompt_cache(holder);
    solus_clear_numerical_anomaly();

    int n_pos = (n_positions > 0 && n_positions <= 64) ? n_positions : 8;
    int total_probe_units = static_cast<int>(prompt_tokens.size()) + n_pos;
    if (op_control) {
        op_control->set_stage("CpuReference");
        op_control->set_progress(0, 0, total_probe_units);
    }

    int batch_size = holder->n_batch > 0 ? holder->n_batch : 256;
    llama_batch batch = llama_batch_init(batch_size, 0, 1);
    std::vector<llama_seq_id> seq_ids = { 0 };

    bool decode_ok = true;
    for (size_t i = 0; i < prompt_tokens.size(); ++i) {
        if (op_control && op_control->is_cancelled()) {
            llama_batch_free(batch);
            return safe_new_string(env, "{\"success\":false,\"cancelled\":true,\"error\":\"Operation cancelled\"}");
        }
        bool is_last = (i == prompt_tokens.size() - 1);
        batch_add(batch, prompt_tokens[i], static_cast<llama_pos>(i), seq_ids, is_last);
        if (batch.n_tokens == batch_size || is_last) {
            if (llama_decode(holder->ctx, batch) != 0) {
                decode_ok = false;
                break;
            }
            if (solus_has_numerical_anomaly() || (is_last && !audit_logits_numerics(holder->ctx, "PROBE_REF_PROMPT", static_cast<int>(i)))) {
                decode_ok = false;
                break;
            }
            batch.n_tokens = 0;
        }
        if (op_control) {
            int completed = static_cast<int>(i + 1);
            int permille = static_cast<int>((static_cast<float>(completed) / static_cast<float>(total_probe_units)) * 1000.0f);
            op_control->set_progress(permille, completed, total_probe_units);
        }
    }
    llama_batch_free(batch);

    if (op_control && op_control->is_cancelled()) {
        return safe_new_string(env, "{\"success\":false,\"cancelled\":true,\"error\":\"Operation cancelled\"}");
    }

    if (!decode_ok || solus_has_numerical_anomaly()) {
        return safe_new_string(env, "{\"success\":false,\"error\":\"Prompt decode failed or non-finite logits\"}");
    }

    int n_vocab = llama_vocab_n_tokens(holder->vocab);
    int n_cur = static_cast<int>(prompt_tokens.size());

    std::vector<ProbePositionRecord> records;
    records.reserve(n_pos);

    for (int p = 0; p < n_pos; ++p) {
        if (op_control && op_control->is_cancelled()) {
            return safe_new_string(env, "{\"success\":false,\"cancelled\":true,\"error\":\"Operation cancelled\"}");
        }
        const float * logits = llama_get_logits_ith(holder->ctx, -1);
        if (!logits || solus_has_numerical_anomaly()) {
            return safe_new_string(env, "{\"success\":false,\"error\":\"Null logits or anomaly at probe position\"}");
        }

        std::vector<float> probs;
        if (!compute_softmax(logits, n_vocab, probs) || solus_has_numerical_anomaly()) {
            return safe_new_string(env, "{\"success\":false,\"error\":\"Softmax failed or anomaly\"}");
        }

        llama_token greedy_token = 0;
        float max_prob = probs[0];
        for (int v = 1; v < n_vocab; ++v) {
            if (probs[v] > max_prob) {
                max_prob = probs[v];
                greedy_token = static_cast<llama_token>(v);
            }
        }

        records.push_back({ greedy_token, probs });

        if (p < n_pos - 1) {
            llama_batch step_batch = llama_batch_init(1, 0, 1);
            batch_add(step_batch, greedy_token, static_cast<llama_pos>(n_cur), seq_ids, true);
            int d_res = llama_decode(holder->ctx, step_batch);
            llama_batch_free(step_batch);
            if (d_res != 0 || solus_has_numerical_anomaly()) {
                return safe_new_string(env, "{\"success\":false,\"error\":\"Decode failed during reference greedy walk\"}");
            }
            n_cur++;
        }
        if (op_control) {
            int completed = static_cast<int>(prompt_tokens.size()) + p + 1;
            int permille = static_cast<int>((static_cast<float>(completed) / static_cast<float>(total_probe_units)) * 1000.0f);
            op_control->set_progress(permille, completed, total_probe_units);
        }
    }

    {
        std::lock_guard<std::mutex> lock(g_probe_mutex);
        g_probe_reference_runs[{holder->model_path, prompt_index}] = records;
    }

    std::ostringstream json;
    json << "{\"success\":true,\"positions\":" << records.size() << "}";
    return safe_new_string(env, json.str());
}

JNIEXPORT jstring JNICALL
Java_com_shounak_localmeshai_ai_LlamaCppEngine_nativeProbeCompare(
        JNIEnv *env,
        jobject /* thiz */,
        jlong handle,
        jint prompt_index,
        jobjectArray roles_array,
        jobjectArray contents_array,
        jint n_positions,
        jlong operation_control_id) {

    auto holder = acquire_holder(handle);
    if (!holder) return safe_new_string(env, "{\"success\":false,\"error\":\"Context is null\"}");
    NativeLeaseGuard lease_guard(holder);
    if (!lease_guard.try_acquire() || !holder->ctx || !holder->model || !holder->vocab) {
        return safe_new_string(env, "{\"success\":false,\"error\":\"Context or model is null\"}");
    }

    std::vector<ProbePositionRecord> ref_records;
    {
        std::lock_guard<std::mutex> lock(g_probe_mutex);
        auto it = g_probe_reference_runs.find({holder->model_path, prompt_index});
        if (it == g_probe_reference_runs.end()) {
            return safe_new_string(env, "{\"success\":false,\"error\":\"No reference run recorded for prompt index\"}");
        }
        ref_records = it->second;
    }
    const auto current_vocab = llama_vocab_n_tokens(holder->vocab);
    if (ref_records.empty() || std::any_of(ref_records.begin(), ref_records.end(), [current_vocab](const ProbePositionRecord & record) {
            return record.probs.size() != static_cast<size_t>(current_vocab) || record.token < 0 || record.token >= current_vocab;
        })) return safe_new_string(env, "{\"success\":false,\"error\":\"Reference vocabulary does not match this model\"}");

    std::shared_ptr<NativeOperationControl> op_control =
        NativeOperationControlRegistry::instance().get(static_cast<uint64_t>(operation_control_id));

    std::vector<llama_token> prompt_tokens;
    std::string err;
    int cat = SOLUS_FAILURE_NONE;
    if (!format_and_tokenize_prompt(holder.get(), env, nullptr, roles_array, contents_array, prompt_tokens, err, cat)) {
        std::string res = std::string("{\"success\":false,\"error\":\"") + escape_json(err) + "\",\"category\":\"" + solus_failure_category_name(cat) + "\"}";
        return safe_new_string(env, res);
    }

    clear_prompt_cache(holder);
    solus_clear_numerical_anomaly();

    int n_pos = (n_positions > 0 && n_positions <= static_cast<int>(ref_records.size()))
                ? n_positions : static_cast<int>(ref_records.size());
    int total_probe_units = static_cast<int>(prompt_tokens.size()) + n_pos;
    if (op_control) {
        op_control->set_stage("GpuExecution");
        op_control->set_progress(0, 0, total_probe_units);
    }

    int batch_size = holder->n_batch > 0 ? holder->n_batch : 256;
    llama_batch batch = llama_batch_init(batch_size, 0, 1);
    std::vector<llama_seq_id> seq_ids = { 0 };

    bool decode_ok = true;
    for (size_t i = 0; i < prompt_tokens.size(); ++i) {
        if (op_control && op_control->is_cancelled()) {
            llama_batch_free(batch);
            return safe_new_string(env, "{\"success\":false,\"cancelled\":true,\"error\":\"Operation cancelled\"}");
        }
        bool is_last = (i == prompt_tokens.size() - 1);
        batch_add(batch, prompt_tokens[i], static_cast<llama_pos>(i), seq_ids, is_last);
        if (batch.n_tokens == batch_size || is_last) {
            if (llama_decode(holder->ctx, batch) != 0) {
                decode_ok = false;
                break;
            }
            if (solus_has_numerical_anomaly() || (is_last && !audit_logits_numerics(holder->ctx, "PROBE_CMP_PROMPT", static_cast<int>(i)))) {
                decode_ok = false;
                break;
            }
            batch.n_tokens = 0;
        }
        if (op_control) {
            int completed = static_cast<int>(i + 1);
            int permille = static_cast<int>((static_cast<float>(completed) / static_cast<float>(total_probe_units)) * 1000.0f);
            op_control->set_progress(permille, completed, total_probe_units);
        }
    }
    llama_batch_free(batch);

    if (op_control && op_control->is_cancelled()) {
        return safe_new_string(env, "{\"success\":false,\"cancelled\":true,\"error\":\"Operation cancelled\"}");
    }

    if (!decode_ok || solus_has_numerical_anomaly()) {
        return safe_new_string(env, "{\"success\":false,\"error\":\"Prompt decode failed or non-finite logits on GPU\"}");
    }

    int n_vocab = llama_vocab_n_tokens(holder->vocab);
    int n_cur = static_cast<int>(prompt_tokens.size());

    double sum_kl = 0.0;
    double max_kl = 0.0;
    int top1_matches = 0;

    for (int p = 0; p < n_pos; ++p) {
        if (op_control && op_control->is_cancelled()) {
            return safe_new_string(env, "{\"success\":false,\"cancelled\":true,\"error\":\"Operation cancelled\"}");
        }
        const float * logits = llama_get_logits_ith(holder->ctx, -1);
        if (!logits || solus_has_numerical_anomaly()) {
            return safe_new_string(env, "{\"success\":false,\"error\":\"Null logits or anomaly at compare position\"}");
        }

        std::vector<float> gpu_probs;
        if (!compute_softmax(logits, n_vocab, gpu_probs) || solus_has_numerical_anomaly()) {
            return safe_new_string(env, "{\"success\":false,\"error\":\"Softmax failed or anomaly on GPU\"}");
        }

        llama_token gpu_token = 0;
        float gpu_max_prob = gpu_probs[0];
        for (int v = 1; v < n_vocab; ++v) {
            if (gpu_probs[v] > gpu_max_prob) {
                gpu_max_prob = gpu_probs[v];
                gpu_token = static_cast<llama_token>(v);
            }
        }

        if (gpu_token == ref_records[p].token) {
            top1_matches++;
        }

        const auto & ref_probs = ref_records[p].probs;
        double pos_kl = 0.0;
        constexpr double EPS = 1e-12;
        for (int v = 0; v < n_vocab; ++v) {
            double p_ref = std::max(static_cast<double>(ref_probs[v]), EPS);
            double q_gpu = std::max(static_cast<double>(gpu_probs[v]), EPS);
            pos_kl += p_ref * log(p_ref / q_gpu);
        }
        if (pos_kl < 0.0) pos_kl = 0.0;
        sum_kl += pos_kl;
        if (pos_kl > max_kl) max_kl = pos_kl;

        llama_token step_token = ref_records[p].token;
        if (p < n_pos - 1) {
            llama_batch step_batch = llama_batch_init(1, 0, 1);
            batch_add(step_batch, step_token, static_cast<llama_pos>(n_cur), seq_ids, true);
            int d_res = llama_decode(holder->ctx, step_batch);
            llama_batch_free(step_batch);
            if (d_res != 0 || solus_has_numerical_anomaly()) {
                return safe_new_string(env, "{\"success\":false,\"error\":\"Decode failed during teacher-forced walk on GPU\"}");
            }
            n_cur++;
        }
        if (op_control) {
            int completed = static_cast<int>(prompt_tokens.size()) + p + 1;
            int permille = static_cast<int>((static_cast<float>(completed) / static_cast<float>(total_probe_units)) * 1000.0f);
            op_control->set_progress(permille, completed, total_probe_units);
        }
    }

    double mean_kl = n_pos > 0 ? (sum_kl / n_pos) : 0.0;
    float top1_agreement = n_pos > 0 ? (static_cast<float>(top1_matches) / static_cast<float>(n_pos)) : 0.0f;

    std::ostringstream json;
    json << "{"
         << "\"success\":true,"
         << "\"positions_evaluated\":" << n_pos << ","
         << "\"mean_kl\":" << mean_kl << ","
         << "\"max_kl\":" << max_kl << ","
         << "\"top1_agreement\":" << top1_agreement << ","
         << "\"top1_matches\":" << top1_matches
         << "}";
    return safe_new_string(env, json.str());
}

JNIEXPORT void JNICALL
Java_com_shounak_localmeshai_ai_LlamaCppEngine_nativeFree(
        JNIEnv * /* env */,
        jobject /* thiz */,
        jlong handle) {
    auto holder = unregister_holder(handle);
    if (!holder) return;

    holder->stop_requested.store(true, std::memory_order_release);

    {
        std::unique_lock<std::mutex> lock(holder->state_mutex);
        holder->is_closed.store(true, std::memory_order_release);
        if (holder->multimodal) {
            holder->multimodal->request_cancel();
        }
        holder->gen_cv.wait(lock, [&holder]() {
            return holder->active_leases.load(std::memory_order_acquire) == 0 &&
                   !holder->is_generating.load(std::memory_order_acquire);
        });
    }

    if (holder->multimodal) {
        holder->multimodal->free();
        holder->multimodal.reset();
    }

    if (holder->ctx) {
        llama_free(holder->ctx);
        holder->ctx = nullptr;
    }
    if (holder->model) {
        llama_model_free(holder->model);
        holder->model = nullptr;
    }
    LOGI("SolusLlamaJNI: Native context and model freed safely");
}

JNIEXPORT jstring JNICALL
Java_com_shounak_localmeshai_ai_LlamaCppEngine_nativeGetLastFailureCategory(
        JNIEnv *env,
        jclass /*clazz*/) {
    int cat = g_last_failure_category.load(std::memory_order_acquire);
    return safe_new_string(env, solus_failure_category_name(cat));
}

JNIEXPORT jint JNICALL
Java_com_shounak_localmeshai_ai_LlamaCppEngine_nativeGetLastFailureCode(
        JNIEnv * /*env*/,
        jclass /*clazz*/) {
    return g_last_failure_code.load(std::memory_order_acquire);
}

} // extern "C"
