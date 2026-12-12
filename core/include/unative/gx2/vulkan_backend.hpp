#pragma once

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
    std::string custom_driver_path; // Optional Mesa Turnip libvulkan_freedreno.so path on Android
};

// Clean-room Vulkan 1.3 presentation & GX2 replay backend for Android (and headless test mode on desktop).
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

private:
    bool ready_ = false;
    VulkanConfig config_{};
    std::string device_name_ = "Headless Software";
    std::string driver_info_ = "U Native Diagnostic Backend";
    [[maybe_unused]] void* impl_ = nullptr; // Opaque VkInstance/VkDevice/VkSwapchain state when UNATIVE_ENABLE_VULKAN=ON
};

} // namespace unative
