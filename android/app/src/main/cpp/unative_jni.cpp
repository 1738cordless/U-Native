#include <android/log.h>
#include <android/native_window_jni.h>
#include <jni.h>

#include <memory>
#include <mutex>
#include <sstream>
#include <string>
#include <thread>

#include "unative/cafe/runtime.hpp"

namespace {

constexpr const char* LOG_TAG = "UNative";

std::mutex g_session_mutex;
std::unique_ptr<unative::UNativeSession> g_session;
std::thread g_game_thread;
ANativeWindow* g_window = nullptr;

std::string jstring_to_std(JNIEnv* env, jstring s) {
    if (!s) return {};
    const char* chars = env->GetStringUTFChars(s, nullptr);
    std::string out(chars ? chars : "");
    if (chars) env->ReleaseStringUTFChars(s, chars);
    return out;
}

void ensure_android_logger() {
    static std::once_flag flag;
    std::call_once(flag, [] {
        unative::Logger::set_callback([](unative::LogLevel lvl, const std::string& cat, const std::string& msg) {
            int prio = ANDROID_LOG_INFO;
            switch (lvl) {
                case unative::LogLevel::Debug: prio = ANDROID_LOG_DEBUG; break;
                case unative::LogLevel::Info:  prio = ANDROID_LOG_INFO;  break;
                case unative::LogLevel::Warn:  prio = ANDROID_LOG_WARN;  break;
                case unative::LogLevel::Error: prio = ANDROID_LOG_ERROR; break;
            }
            __android_log_print(prio, LOG_TAG, "[%s] %s", cat.c_str(), msg.c_str());
        });
    });
}

std::string escape_json(const std::string& in) {
    std::string out;
    out.reserve(in.size() + 8);
    for (char c : in) {
        switch (c) {
            case '"':  out += "\\\""; break;
            case '\\': out += "\\\\"; break;
            case '\n': out += "\\n"; break;
            case '\r': out += "\\r"; break;
            default:   out.push_back(c); break;
        }
    }
    return out;
}

} // namespace

extern "C" {

// Inspects a .wua file and returns metadata JSON for the Android Library UI.
JNIEXPORT jstring JNICALL
Java_org_unative_app_nativebridge_UNativeBridge_nativeInspectWua(JNIEnv* env, jobject, jstring jpath) {
    ensure_android_logger();
    const std::string path = jstring_to_std(env, jpath);

    unative::WuaArchive archive;
    auto res = archive.open(path);
    if (!res) {
        const std::string err = "{\"ok\":false,\"error\":\"" + escape_json(res.error_message) + "\"}";
        return env->NewStringUTF(err.c_str());
    }

    const auto& m = archive.metadata();
    std::ostringstream js;
    js << "{\"ok\":true"
       << ",\"titleId\":\"" << escape_json(m.title_id) << "\""
       << ",\"titleName\":\"" << escape_json(m.title_name) << "\""
       << ",\"shortName\":\"" << escape_json(m.short_name) << "\""
       << ",\"publisher\":\"" << escape_json(m.publisher) << "\""
       << ",\"productCode\":\"" << escape_json(m.product_code) << "\""
       << ",\"version\":" << m.title_version
       << ",\"hasUpdate\":" << (m.has_update ? "true" : "false")
       << ",\"hasDlc\":" << (m.has_dlc ? "true" : "false")
       << ",\"mainRpx\":\"" << escape_json(m.main_rpx_path) << "\""
       << "}";
    return env->NewStringUTF(js.str().c_str());
}

// Decodes meta/iconTex.tga from a .wua archive into [width, height, ...RGBA bytes].
JNIEXPORT jbyteArray JNICALL
Java_org_unative_app_nativebridge_UNativeBridge_nativeLoadWuaIconRgba(JNIEnv* env, jobject, jstring jpath, jintArray outDims) {
    ensure_android_logger();
    unative::WuaArchive archive;
    if (!archive.open(jstring_to_std(env, jpath))) return nullptr;

    auto icon = archive.read_icon_rgba();
    if (!icon) return nullptr;

    if (outDims && env->GetArrayLength(outDims) >= 2) {
        jint dims[2] = {static_cast<jint>(icon.value->width), static_cast<jint>(icon.value->height)};
        env->SetIntArrayRegion(outDims, 0, 2, dims);
    }

    jbyteArray arr = env->NewByteArray(static_cast<jsize>(icon.value->pixels.size()));
    if (arr) {
        env->SetByteArrayRegion(arr, 0, static_cast<jsize>(icon.value->pixels.size()),
                                reinterpret_cast<const jbyte*>(icon.value->pixels.data()));
    }
    return arr;
}

// Loads a .wua game and statically compiles its PowerPC RPX ahead-of-time for ARM64 execution.
JNIEXPORT jstring JNICALL
Java_org_unative_app_nativebridge_UNativeBridge_nativeBuildGame(JNIEnv* env, jobject, jstring jpath) {
    ensure_android_logger();
    const std::string path = jstring_to_std(env, jpath);

    std::lock_guard<std::mutex> lock(g_session_mutex);
    if (g_session) {
        g_session->request_stop();
    }
    if (g_game_thread.joinable()) {
        g_game_thread.join();
    }

    g_session = std::make_unique<unative::UNativeSession>();
    auto res = g_session->load_and_compile_wua(path);
    if (!res) {
        const std::string err = "{\"ok\":false,\"error\":\"" + escape_json(res.error_message) + "\"}";
        return env->NewStringUTF(err.c_str());
    }

    const auto& s = *res.value;
    std::ostringstream js;
    js << "{\"ok\":true"
       << ",\"titleName\":\"" << escape_json(s.metadata.title_name) << "\""
       << ",\"titleId\":\"" << escape_json(s.metadata.title_id) << "\""
       << ",\"functions\":" << s.analysis.function_count
       << ",\"instructions\":" << s.analysis.total_instructions
       << ",\"decodedInstructions\":" << s.analysis.decoded_instructions
       << ",\"nativeArm64Blocks\":" << s.aot.native_arm64_blocks
       << ",\"imports\":" << s.rpx_imports
       << ",\"compileMs\":" << s.aot.compile_time_ms
       << "}";
    return env->NewStringUTF(js.str().c_str());
}

// Attaches Android SurfaceView to the Vulkan 1.3 GX2 backend and starts the native game thread.
JNIEXPORT jboolean JNICALL
Java_org_unative_app_nativebridge_UNativeBridge_nativeStartWithSurface(
    JNIEnv* env, jobject, jobject surface, jint width, jint height,
    jfloat resScale, jboolean vsync, jint screenMode, jstring customDriverPath) {
    ensure_android_logger();
    std::lock_guard<std::mutex> lock(g_session_mutex);
    if (!g_session) return JNI_FALSE;

    if (g_window) {
        ANativeWindow_release(g_window);
        g_window = nullptr;
    }
    if (surface) {
        g_window = ANativeWindow_fromSurface(env, surface);
    }

    unative::VulkanConfig cfg{};
    cfg.width = static_cast<uint32_t>(width);
    cfg.height = static_cast<uint32_t>(height);
    cfg.resolution_scale = resScale;
    cfg.vsync = (vsync == JNI_TRUE);
    cfg.screen_mode = static_cast<unative::Gx2ScreenMode>(screenMode);
    cfg.custom_driver_path = jstring_to_std(env, customDriverPath);

    auto init_res = g_session->attach_graphics(g_window, cfg);
    if (!init_res) {
        __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, "Vulkan init failed: %s", init_res.error_message.c_str());
        return JNI_FALSE;
    }

    if (g_game_thread.joinable()) {
        g_session->request_stop();
        g_game_thread.join();
    }

    g_game_thread = std::thread([] {
        if (g_session) {
            g_session->run(500'000'000ull);
        }
    });
    return JNI_TRUE;
}

JNIEXPORT void JNICALL
Java_org_unative_app_nativebridge_UNativeBridge_nativeStopGame(JNIEnv*, jobject) {
    std::lock_guard<std::mutex> lock(g_session_mutex);
    if (g_session) {
        g_session->request_stop();
    }
    if (g_game_thread.joinable()) {
        g_game_thread.join();
    }
    if (g_window) {
        ANativeWindow_release(g_window);
        g_window = nullptr;
    }
}

JNIEXPORT void JNICALL
Java_org_unative_app_nativebridge_UNativeBridge_nativeUpdateInput(
    JNIEnv*, jobject, jint buttons, jfloat lx, jfloat ly, jfloat rx, jfloat ry,
    jboolean touchActive, jint touchX, jint touchY, jfloat gx, jfloat gy, jfloat gz) {
    if (!g_session) return;
    unative::VpadInputState st{};
    st.buttons_held = static_cast<uint32_t>(buttons);
    st.left_stick_x = lx;
    st.left_stick_y = ly;
    st.right_stick_x = rx;
    st.right_stick_y = ry;
    st.touch_active = (touchActive == JNI_TRUE);
    st.touch_x = static_cast<uint16_t>(touchX);
    st.touch_y = static_cast<uint16_t>(touchY);
    st.gyro_x = gx;
    st.gyro_y = gy;
    st.gyro_z = gz;
    g_session->update_input(st);
}

JNIEXPORT jstring JNICALL
Java_org_unative_app_nativebridge_UNativeBridge_nativeGetDiagnosticsReport(JNIEnv* env, jobject) {
    std::lock_guard<std::mutex> lock(g_session_mutex);
    if (!g_session) return env->NewStringUTF("No active U Native session.");

    const auto& diag = g_session->cafe_os().diagnostics();
    std::ostringstream out;
    out << "=== U Native Diagnostic Report ===\n"
        << "Title: " << g_session->archive().metadata().title_name
        << " [" << g_session->archive().metadata().title_id << "]\n"
        << "GPU: " << g_session->vulkan().device_name()
        << " (" << g_session->vulkan().driver_info() << ")\n"
        << "Instructions Executed: " << g_session->cpu().instructions_executed << "\n"
        << "HLE Calls: " << diag.total_hle_calls << " | GX2 Frames: " << diag.gx2_swaps << "\n"
        << "Missing Cafe OS Imports (" << diag.missing_imports.size() << "):\n";
    for (const auto& [sym, cnt] : diag.missing_imports) {
        out << "  - " << sym << " (" << cnt << "x)\n";
    }
    return env->NewStringUTF(out.str().c_str());
}

} // extern "C"
