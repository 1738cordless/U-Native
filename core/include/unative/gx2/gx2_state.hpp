#pragma once

#include <cstdint>
#include <functional>
#include <string>
#include <vector>

namespace unative {

enum class Gx2SurfaceFormat : uint32_t {
    UNORM_R8_G8_B8_A8   = 0x001A,
    SRGB_R8_G8_B8_A8    = 0x041A,
    UNORM_R5_G6_B5      = 0x0008,
    FLOAT_R32_G32_B32_A32 = 0x0823,
    UNORM_BC1           = 0x0031,
    UNORM_BC3           = 0x0033,
    UNORM_BC5           = 0x0035,
    FLOAT_D32           = 0x080E,
};

enum class Gx2PrimitiveMode : uint32_t {
    Points        = 0x01,
    Lines         = 0x02,
    LineStrip     = 0x03,
    Triangles     = 0x04,
    TriangleFan   = 0x05,
    TriangleStrip = 0x06,
    Quads         = 0x13,
};

enum class Gx2ScreenMode : uint8_t {
    TvOnly = 0,
    GamePadOnly = 1,
    PictureInPicture = 2,
    DualScreen = 3,
};

struct Gx2ClearColor {
    float r = 0.05f;
    float g = 0.07f;
    float b = 0.14f;
    float a = 1.0f;
};

struct Gx2Viewport {
    float x = 0.0f;
    float y = 0.0f;
    float width = 1280.0f;
    float height = 720.0f;
    float near_z = 0.0f;
    float far_z = 1.0f;
};

struct Gx2Stats {
    uint64_t frame_count = 0;
    uint64_t draw_calls = 0;
    uint64_t shader_compilations = 0;
    uint64_t clear_calls = 0;
};

// Clean-room GX2 (Wii U Latte GPU) state tracker & presentation interface.
// Feeds directly into VulkanBackend on Android (Vulkan 1.3 + optional Turnip driver).
class Gx2State {
public:
    using SwapCallback = std::function<void(const Gx2State&)>;

    void init(uint32_t cmd_buffer_addr, uint32_t cmd_buffer_size);
    void shutdown();
    void set_clear_color(float r, float g, float b, float a);
    void set_viewport(const Gx2Viewport& vp);
    void draw_ex(Gx2PrimitiveMode mode, uint32_t count, uint32_t first_vertex);
    void swap_scan_buffers();
    void set_swap_callback(SwapCallback cb) { on_swap_ = std::move(cb); }

    [[nodiscard]] bool is_initialized() const noexcept { return initialized_; }
    [[nodiscard]] const Gx2ClearColor& clear_color() const noexcept { return clear_color_; }
    [[nodiscard]] const Gx2Viewport& viewport() const noexcept { return viewport_; }
    [[nodiscard]] const Gx2Stats& stats() const noexcept { return stats_; }

private:
    bool initialized_ = false;
    uint32_t cmd_buffer_addr_ = 0;
    uint32_t cmd_buffer_size_ = 0;
    Gx2ClearColor clear_color_{};
    Gx2Viewport viewport_{};
    Gx2Stats stats_{};
    SwapCallback on_swap_;
};

} // namespace unative
