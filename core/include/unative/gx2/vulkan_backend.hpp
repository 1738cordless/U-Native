#pragma once

#include <atomic>
#include <cstdint>
#include <string>
#include "unative/common/types.hpp"
#include "unative/gx2/gx2_state.hpp"

namespace unative {

struct VulkanConfig {
    uint32_t width = 1280;
    uint32_t height = 720;
    float resolution_scale = 1.0f;
    bool vsync = true;
    Gx2ScreenMode screen_mode = Gx2ScreenMode::TvOnly;

    // Rootless custom Adreno/Turnip driver loading (via libadrenotools on Android arm64-v8a)
    std::string custom_driver_dir;  // Extracted driver folder containing meta.json + .so
    std::string custom_driver_lib;  // Library filename from meta.json, e.g. "vulkan.ad0722.so" or "libvulkan_freedreno.so"
    std::string hook_lib_dir;       // Android applicationInfo.nativeLibraryDir
    std::string cache_dir;          // Shader/driver redirect cache directory (SD card or internal)
    bool patch_bcn_textures = true; // Enable Adreno BCn hardware texture support for Wii U BC1-BC7 textures

    // Per-game / global presentation controls (forwarded from PerGameProfileStore)
    int32_t frame_gen_mode = 0;       // 0 = Off, 1 = 2x, 2 = Adaptive 60, 3 = Adaptive 120
    int32_t frame_gen_target_fps = 0; // 0, 60, or 120
    int32_t fps_cap = 0;              // 0 = Native, 30, 60, or 999 = Unlocked
    bool async_shaders = true;
};

// Clean-room Vulkan 1.1/1.3 presentation & GX2 replay backend for Android (tuned for Adreno 722 / 650+)
// and headless diagnostic mode on desktop.
class VulkanBackend {
public:
    VulkanBackend();
    ~VulkanBackend();

    VulkanBackend(const VulkanBackend&) = delete;
    VulkanBackend& operator=(const VulkanBackend&) = delete;

    // Initializes Vulkan against an ANativeWindow* (Android) or null (headless diagnostic mode).
    VoidResult initialize(void* native_window, const VulkanConfig& config);
    void shutdown();

    void present_frame(const Gx2State& gx2);
    void resize(uint32_t width, uint32_t height);

    [[nodiscard]] bool is_ready() const noexcept { return ready_; }
    [[nodiscard]] const std::string& device_name() const noexcept { return device_name_; }
    [[nodiscard]] const std::string& driver_info() const noexcept { return driver_info_; }
    [[nodiscard]] float current_fps() const noexcept { return current_fps_.load(std::memory_order_relaxed); }
    [[nodiscard]] uint64_t generated_frames() const noexcept { return generated_frames_.load(std::memory_order_relaxed); }

private:
    bool ready_ = false;
    VulkanConfig config_{};
    std::string device_name_ = "Headless Software";
    std::string driver_info_ = "U Native Diagnostic Backend";
    std::atomic<float> current_fps_{0.0f};
    std::atomic<uint64_t> generated_frames_{0};
    uint64_t presented_since_sample_ = 0;
    uint64_t last_fps_sample_ns_ = 0;
    uint64_t last_real_frame_ns_ = 0;
    std::vector<Gx2RenderVertex> prev_frame_verts_;
    std::vector<Gx2FrameDrawBatch> prev_frame_batches_;
    [[maybe_unused]] void* impl_ = nullptr; // Opaque Vulkan dispatch & swapchain state when UNATIVE_ENABLE_VULKAN=ON
};

} // namespace unative
