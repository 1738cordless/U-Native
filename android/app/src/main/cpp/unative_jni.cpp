#include <android/log.h>
#include <android/native_window_jni.h>
#include <jni.h>

#include <atomic>
#include <cmath>
#include <iomanip>
#include <memory>
#include <mutex>
#include <sstream>
#include <string>
#include <thread>

#include "unative/cafe/runtime.hpp"

namespace {

constexpr const char* LOG_TAG = "UNative";

std::mutex g_session_mutex;
std::shared_ptr<unative::UNativeSession> g_session;
std::mutex g_stop_mutex;
std::weak_ptr<unative::UNativeSession> g_active_session_weak;
std::thread g_game_thread;
ANativeWindow* g_window = nullptr;
std::atomic<bool> g_runtime_running{false};
std::mutex g_status_mutex;
std::string g_runtime_status_msg = "Idle";
std::mutex g_build_progress_mutex;
unative::BuildProgressInfo g_build_progress{};

// Must be called with g_session_mutex held!
// Always stops and joins the game thread BEFORE shutting down Vulkan or destroying g_session.
void stop_game_thread_locked() {
    if (g_session) {
        g_session->request_stop();
    }
    if (g_game_thread.joinable()) {
        g_game_thread.join();
    }
    g_runtime_running.store(false);
    if (g_session) {
        g_session->detach_graphics();
    }
    if (g_window) {
        ANativeWindow_release(g_window);
        g_window = nullptr;
    }
}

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

std::string serialize_wua_metadata_json(const unative::WuaTitleMetadata& m) {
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
    return js.str();
}

std::string serialize_build_summary_json(const unative::BuildSummary& s) {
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
    return js.str();
}

} // namespace

extern "C" {

// Inspects a .wua file from a file path.
JNIEXPORT jstring JNICALL
Java_org_unative_app_nativebridge_UNativeBridge_nativeInspectWua(JNIEnv* env, jobject, jstring jpath) {
    ensure_android_logger();
    unative::WuaArchive archive;
    auto res = archive.open(jstring_to_std(env, jpath));
    if (!res) {
        const std::string err = "{\"ok\":false,\"error\":\"" + escape_json(res.error_message) + "\"}";
        return env->NewStringUTF(err.c_str());
    }
    return env->NewStringUTF(serialize_wua_metadata_json(archive.metadata()).c_str());
}

// Zero-copy inspection directly from an Android SAF detached file descriptor (takes ownership of fd).
JNIEXPORT jstring JNICALL
Java_org_unative_app_nativebridge_UNativeBridge_nativeInspectWuaFd(JNIEnv* env, jobject, jint fd, jstring jname) {
    ensure_android_logger();
    unative::WuaArchive archive;
    auto res = archive.open_from_fd(static_cast<int>(fd), jstring_to_std(env, jname));
    if (!res) {
        const std::string err = "{\"ok\":false,\"error\":\"" + escape_json(res.error_message) + "\"}";
        return env->NewStringUTF(err.c_str());
    }
    return env->NewStringUTF(serialize_wua_metadata_json(archive.metadata()).c_str());
}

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

JNIEXPORT jbyteArray JNICALL
Java_org_unative_app_nativebridge_UNativeBridge_nativeLoadWuaIconRgbaFd(JNIEnv* env, jobject, jint fd, jstring jname, jintArray outDims) {
    ensure_android_logger();
    unative::WuaArchive archive;
    if (!archive.open_from_fd(static_cast<int>(fd), jstring_to_std(env, jname))) return nullptr;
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

JNIEXPORT jstring JNICALL
Java_org_unative_app_nativebridge_UNativeBridge_nativeBuildGame(JNIEnv* env, jobject, jstring jpath) {
    ensure_android_logger();
    const std::string path = jstring_to_std(env, jpath);

    std::lock_guard<std::mutex> lock(g_session_mutex);
    stop_game_thread_locked();

    g_session.reset();
    g_session = std::make_shared<unative::UNativeSession>();
    {
        std::lock_guard<std::mutex> sl(g_stop_mutex);
        g_active_session_weak = g_session;
    }
    auto res = g_session->load_and_compile_wua(path);
    if (!res) {
        const std::string err = "{\"ok\":false,\"error\":\"" + escape_json(res.error_message) + "\"}";
        return env->NewStringUTF(err.c_str());
    }
    return env->NewStringUTF(serialize_build_summary_json(*res.value).c_str());
}

// Zero-copy build directly from an Android SAF detached file descriptor (works on 15 GB microSD .wua files!).
JNIEXPORT jstring JNICALL
Java_org_unative_app_nativebridge_UNativeBridge_nativeBuildGameFd(JNIEnv* env, jobject, jint fd, jstring jname) {
    ensure_android_logger();
    const std::string name = jstring_to_std(env, jname);

    std::lock_guard<std::mutex> lock(g_session_mutex);
    stop_game_thread_locked();

    g_session.reset();
    g_session = std::make_shared<unative::UNativeSession>();
    {
        std::lock_guard<std::mutex> sl(g_stop_mutex);
        g_active_session_weak = g_session;
    }
    auto res = g_session->load_and_compile_wua_fd(static_cast<int>(fd), name);
    if (!res) {
        const std::string err = "{\"ok\":false,\"error\":\"" + escape_json(res.error_message) + "\"}";
        return env->NewStringUTF(err.c_str());
    }
    return env->NewStringUTF(serialize_build_summary_json(*res.value).c_str());
}

// Standalone build: unpacks overlaid Base + Update + DLC from .wua FD into outDir with live progress,
// then compiles the standalone folder so the original .wua is no longer required to launch.
JNIEXPORT jstring JNICALL
Java_org_unative_app_nativebridge_UNativeBridge_nativeBuildWuaToDirFd(
    JNIEnv* env, jobject, jint fd, jstring jname, jstring joutDir) {
    ensure_android_logger();
    const std::string name = jstring_to_std(env, jname);
    const std::string out_dir = jstring_to_std(env, joutDir);

    {
        std::lock_guard<std::mutex> pl(g_build_progress_mutex);
        g_build_progress = unative::BuildProgressInfo{0, 0.0f, 0, 0, 0, 0, "Preparing build..."};
    }

    std::lock_guard<std::mutex> lock(g_session_mutex);
    stop_game_thread_locked();

    g_session.reset();
    g_session = std::make_shared<unative::UNativeSession>();
    {
        std::lock_guard<std::mutex> sl(g_stop_mutex);
        g_active_session_weak = g_session;
    }
    auto res = g_session->build_wua_to_directory_fd(
        static_cast<int>(fd), name, out_dir,
        [](const unative::BuildProgressInfo& info) {
            std::lock_guard<std::mutex> pl(g_build_progress_mutex);
            g_build_progress = info;
        });
    if (!res) {
        const std::string err = "{\"ok\":false,\"error\":\"" + escape_json(res.error_message) + "\"}";
        return env->NewStringUTF(err.c_str());
    }
    return env->NewStringUTF(serialize_build_summary_json(*res.value).c_str());
}

// Fast launch/load directly from a standalone built game directory (no .wua required!).
JNIEXPORT jstring JNICALL
Java_org_unative_app_nativebridge_UNativeBridge_nativeLoadBuiltDir(JNIEnv* env, jobject, jstring jdir) {
    ensure_android_logger();
    const std::string dir = jstring_to_std(env, jdir);

    std::lock_guard<std::mutex> lock(g_session_mutex);
    stop_game_thread_locked();

    g_session.reset();
    g_session = std::make_shared<unative::UNativeSession>();
    {
        std::lock_guard<std::mutex> sl(g_stop_mutex);
        g_active_session_weak = g_session;
    }
    auto res = g_session->load_and_compile_directory(dir);
    if (!res) {
        const std::string err = "{\"ok\":false,\"error\":\"" + escape_json(res.error_message) + "\"}";
        return env->NewStringUTF(err.c_str());
    }
    return env->NewStringUTF(serialize_build_summary_json(*res.value).c_str());
}

JNIEXPORT jstring JNICALL
Java_org_unative_app_nativebridge_UNativeBridge_nativeInspectBuiltDir(JNIEnv* env, jobject, jstring jdir) {
    ensure_android_logger();
    unative::WuaArchive archive;
    auto res = archive.open_directory(jstring_to_std(env, jdir));
    if (!res) {
        const std::string err = "{\"ok\":false,\"error\":\"" + escape_json(res.error_message) + "\"}";
        return env->NewStringUTF(err.c_str());
    }
    return env->NewStringUTF(serialize_wua_metadata_json(archive.metadata()).c_str());
}

JNIEXPORT jbyteArray JNICALL
Java_org_unative_app_nativebridge_UNativeBridge_nativeLoadBuiltDirIconRgba(JNIEnv* env, jobject, jstring jdir, jintArray outDims) {
    ensure_android_logger();
    unative::WuaArchive archive;
    if (!archive.open_directory(jstring_to_std(env, jdir))) return nullptr;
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

JNIEXPORT jstring JNICALL
Java_org_unative_app_nativebridge_UNativeBridge_nativeGetBuildProgressJson(JNIEnv* env, jobject) {
    unative::BuildProgressInfo snap{};
    {
        std::lock_guard<std::mutex> pl(g_build_progress_mutex);
        snap = g_build_progress;
    }
    std::ostringstream js;
    js << "{"
       << "\"stageIndex\":" << snap.stage_index
       << ",\"progress\":" << std::fixed << std::setprecision(4) << snap.progress
       << ",\"filesDone\":" << snap.files_done
       << ",\"filesTotal\":" << snap.files_total
       << ",\"bytesDone\":" << snap.bytes_done
       << ",\"bytesTotal\":" << snap.bytes_total
       << ",\"detail\":\"" << escape_json(snap.detail) << "\""
       << "}";
    return env->NewStringUTF(js.str().c_str());
}

JNIEXPORT void JNICALL
Java_org_unative_app_nativebridge_UNativeBridge_nativeSetSaveDir(JNIEnv* env, jobject, jstring jsaveDir) {
    ensure_android_logger();
    const std::string dir = jstring_to_std(env, jsaveDir);
    std::lock_guard<std::mutex> lock(g_session_mutex);
    if (g_session && !dir.empty()) {
        g_session->cafe_os_mut().set_save_directory(dir);
        unative::Logger::info("SAVE", "Configured per-game persistent save directory: " + dir);
    }
}

JNIEXPORT jboolean JNICALL
Java_org_unative_app_nativebridge_UNativeBridge_nativeStartWithSurface(
    JNIEnv* env, jobject, jobject surface, jint width, jint height,
    jfloat resScale, jboolean vsync, jint screenMode,
    jstring customDriverDir, jstring customDriverLib,
    jstring hookLibDir, jstring cacheDir, jboolean patchBcn,
    jint frameGenMode, jint frameGenTargetFps, jint fpsCap, jboolean asyncShaders) {
    ensure_android_logger();
    std::lock_guard<std::mutex> lock(g_session_mutex);
    if (!g_session) return JNI_FALSE;

    // CRITICAL: Always stop & join any running game thread BEFORE recreating Vulkan swapchain/surface!
    stop_game_thread_locked();

    if (surface) {
        g_window = ANativeWindow_fromSurface(env, surface);
    }

    unative::VulkanConfig cfg{};
    cfg.width = static_cast<uint32_t>(width);
    cfg.height = static_cast<uint32_t>(height);
    cfg.resolution_scale = resScale;
    cfg.vsync = (vsync == JNI_TRUE);
    cfg.screen_mode = static_cast<unative::Gx2ScreenMode>(screenMode);
    cfg.custom_driver_dir = jstring_to_std(env, customDriverDir);
    cfg.custom_driver_lib = jstring_to_std(env, customDriverLib);
    cfg.hook_lib_dir = jstring_to_std(env, hookLibDir);
    cfg.cache_dir = jstring_to_std(env, cacheDir);
    cfg.patch_bcn_textures = (patchBcn == JNI_TRUE);
    cfg.frame_gen_mode = static_cast<int32_t>(frameGenMode);
    cfg.frame_gen_target_fps = static_cast<int32_t>(frameGenTargetFps);
    cfg.fps_cap = static_cast<int32_t>(fpsCap);
    cfg.async_shaders = (asyncShaders == JNI_TRUE);

    auto init_res = g_session->attach_graphics(g_window, cfg);
    if (!init_res) {
        unative::Logger::error("Vulkan", "Init failed: " + init_res.error_message);
        std::lock_guard<std::mutex> sl(g_status_mutex);
        g_runtime_status_msg = "Vulkan init failed: " + init_res.error_message;
        return JNI_FALSE;
    }
    g_session->present_initial_frame();

    {
        std::lock_guard<std::mutex> sl(g_status_mutex);
        g_runtime_status_msg = "Booting Wii U title...";
    }
    auto session_ref = g_session;
    g_runtime_running.store(true);
    g_game_thread = std::thread([session_ref] {
        if (session_ref) {
            auto run_res = session_ref->run(UINT64_MAX);
            std::lock_guard<std::mutex> sl(g_status_mutex);
            if (!run_res) {
                unative::Logger::warn("Runtime", "Execution stopped: " + run_res.error_message);
                g_runtime_status_msg = run_res.error_message;
            } else {
                g_runtime_status_msg = "Stopped";
            }
        }
        g_runtime_running.store(false);
    });
    return JNI_TRUE;
}

JNIEXPORT void JNICALL
Java_org_unative_app_nativebridge_UNativeBridge_nativeRequestStop(JNIEnv*, jobject) {
    std::shared_ptr<unative::UNativeSession> s;
    {
        std::lock_guard<std::mutex> sl(g_stop_mutex);
        s = g_active_session_weak.lock();
    }
    if (s) {
        s->request_stop();
    }
}

JNIEXPORT void JNICALL
Java_org_unative_app_nativebridge_UNativeBridge_nativeStopGame(JNIEnv*, jobject) {
    // Signal stop BEFORE waiting for g_session_mutex so any active session exits immediately
    {
        std::shared_ptr<unative::UNativeSession> s;
        {
            std::lock_guard<std::mutex> sl(g_stop_mutex);
            s = g_active_session_weak.lock();
        }
        if (s) s->request_stop();
    }
    std::lock_guard<std::mutex> lock(g_session_mutex);
    stop_game_thread_locked();
}

JNIEXPORT void JNICALL
Java_org_unative_app_nativebridge_UNativeBridge_nativeUpdateInput(
    JNIEnv*, jobject, jint buttons, jfloat lx, jfloat ly, jfloat rx, jfloat ry,
    jboolean touchActive, jint touchX, jint touchY, jfloat gx, jfloat gy, jfloat gz) {
    std::shared_ptr<unative::UNativeSession> session_ref;
    {
        std::unique_lock<std::mutex> lock(g_session_mutex, std::try_to_lock);
        if (!lock.owns_lock() || !g_session) return;
        session_ref = g_session;
    }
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
    session_ref->update_input(st);
}

JNIEXPORT jstring JNICALL
Java_org_unative_app_nativebridge_UNativeBridge_nativeGetRuntimeStatusJson(JNIEnv* env, jobject) {
    std::string status_msg;
    {
        std::lock_guard<std::mutex> sl(g_status_mutex);
        status_msg = g_runtime_status_msg;
    }
    std::shared_ptr<unative::UNativeSession> session_ref;
    {
        std::unique_lock<std::mutex> lock(g_session_mutex, std::try_to_lock);
        if (lock.owns_lock()) session_ref = g_session;
    }
    const bool running = g_runtime_running.load();
    uint64_t insns = 0, hle = 0, frames = 0, draws = 0, shaders = 0, fs_reads = 0, gen_frames = 0;
    float fps = 0.0f;
    bool halted = false;
    std::string gpu = "Initializing Vulkan...";
    std::string last_report;
    if (session_ref) {
        insns = session_ref->cpu().instructions_executed;
        halted = session_ref->cpu().halted;
        const auto& diag = session_ref->cafe_os().diagnostics();
        hle = diag.total_hle_calls;
        frames = diag.gx2_swaps;
        fs_reads = diag.fs_reads;
        draws = session_ref->gx2().stats().draw_calls;
        shaders = session_ref->gx2().stats().shader_compilations;
        gpu = session_ref->vulkan().device_name();
        const float raw_fps = session_ref->vulkan().current_fps();
        fps = std::isfinite(raw_fps) ? raw_fps : 0.0f;
        gen_frames = session_ref->vulkan().generated_frames();
        last_report = session_ref->cafe_os().last_os_report();
    }
    std::ostringstream js;
    js << "{"
       << "\"running\":" << (running ? "true" : "false")
       << ",\"halted\":" << (halted ? "true" : "false")
       << ",\"status\":\"" << escape_json(status_msg) << "\""
       << ",\"instructions\":" << insns
       << ",\"hleCalls\":" << hle
       << ",\"gx2Frames\":" << frames
       << ",\"gx2Draws\":" << draws
       << ",\"shaders\":" << shaders
       << ",\"fsReads\":" << fs_reads
       << ",\"fps\":" << std::fixed << std::setprecision(1) << fps
       << ",\"generatedFrames\":" << gen_frames
       << ",\"gpu\":\"" << escape_json(gpu) << "\""
       << ",\"lastReport\":\"" << escape_json(last_report) << "\""
       << "}";
    return env->NewStringUTF(js.str().c_str());
}

JNIEXPORT jstring JNICALL
Java_org_unative_app_nativebridge_UNativeBridge_nativeGetDiagnosticsReport(JNIEnv* env, jobject) {
    std::lock_guard<std::mutex> lock(g_session_mutex);
    if (g_session) {
        return env->NewStringUTF(g_session->generate_full_diagnostic_report().c_str());
    }
    std::ostringstream out;
    out << "No active game build session yet.\n\n[RECENT CORE LOGS]\n";
    for (const auto& line : unative::Logger::get_recent_logs(200)) {
        out << "  " << line << "\n";
    }
    return env->NewStringUTF(out.str().c_str());
}

} // extern "C"
