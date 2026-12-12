#pragma once

#include <array>
#include <cstdint>
#include <functional>
#include <span>
#include <string>
#include <unordered_map>
#include <vector>
#include "unative/gx2/latte_spirv.hpp"

namespace unative {

enum class Gx2SurfaceFormat : uint32_t {
    UNORM_R8_G8_B8_A8     = 0x001A,
    SRGB_R8_G8_B8_A8      = 0x041A,
    UNORM_R5_G6_B5        = 0x0008,
    FLOAT_R32_G32_B32_A32 = 0x0823,
    UNORM_BC1             = 0x0031,
    UNORM_BC3             = 0x0033,
    UNORM_BC5             = 0x0035,
    FLOAT_D32             = 0x080E,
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

struct Gx2Scissor {
    uint32_t x = 0;
    uint32_t y = 0;
    uint32_t width = 1280;
    uint32_t height = 720;
};

struct Gx2RenderTargetInfo {
    uint32_t width = 1280;
    uint32_t height = 720;
    uint32_t format = 0x001A;
    uint32_t image_va = 0;
    uint32_t pitch = 1280;
};

struct Gx2AttribBufferBinding {
    uint32_t addr = 0;
    uint32_t size = 0;
    uint32_t stride = 0;
};

struct Gx2DrawCommand {
    Gx2PrimitiveMode mode = Gx2PrimitiveMode::Triangles;
    uint32_t count = 0;
    uint32_t first_vertex = 0;
    bool indexed = false;
    uint64_t vs_hash = 0;
    uint64_t ps_hash = 0;
};

struct Gx2Stats {
    uint64_t frame_count = 0;
    uint64_t draw_calls = 0;
    uint64_t shader_compilations = 0;
    uint64_t shader_cache_hits = 0;
    uint64_t clear_calls = 0;
};

// Clean-room GX2 (Wii U Latte GPU) state tracker & presentation interface.
// Tracks render targets, Latte R700 shaders (compiled to SPIR-V on demand),
// vertex attribute bindings, and per-frame draw commands for VulkanBackend.
class Gx2State {
public:
    using SwapCallback = std::function<void(const Gx2State&)>;

    void init(uint32_t cmd_buffer_addr, uint32_t cmd_buffer_size);
    void shutdown();
    void set_clear_color(float r, float g, float b, float a);
    void set_viewport(const Gx2Viewport& vp);
    void set_scissor(const Gx2Scissor& sc);
    void set_color_buffer(const Gx2RenderTargetInfo& rt);
    void set_depth_buffer(const Gx2RenderTargetInfo& rt);
    void set_attrib_buffer(uint32_t slot, uint32_t addr, uint32_t size, uint32_t stride);
    void bind_vertex_shader(std::span<const uint8_t> latte_bytecode);
    void bind_pixel_shader(std::span<const uint8_t> latte_bytecode);
    void draw_ex(Gx2PrimitiveMode mode, uint32_t count, uint32_t first_vertex, bool indexed = false);
    void swap_scan_buffers();
    void set_swap_callback(SwapCallback cb) { on_swap_ = std::move(cb); }

    [[nodiscard]] bool is_initialized() const noexcept { return initialized_; }
    [[nodiscard]] const Gx2ClearColor& clear_color() const noexcept { return clear_color_; }
    [[nodiscard]] const Gx2Viewport& viewport() const noexcept { return viewport_; }
    [[nodiscard]] const Gx2Scissor& scissor() const noexcept { return scissor_; }
    [[nodiscard]] const Gx2RenderTargetInfo& color_buffer() const noexcept { return color_buffer_; }
    [[nodiscard]] const std::vector<Gx2DrawCommand>& pending_draws() const noexcept { return pending_draws_; }
    [[nodiscard]] const SpirvModule* find_cached_shader(uint64_t hash) const;
    [[nodiscard]] const Gx2Stats& stats() const noexcept { return stats_; }

private:
    bool initialized_ = false;
    uint32_t cmd_buffer_addr_ = 0;
    uint32_t cmd_buffer_size_ = 0;
    Gx2ClearColor clear_color_{};
    Gx2Viewport viewport_{};
    Gx2Scissor scissor_{};
    Gx2RenderTargetInfo color_buffer_{};
    Gx2RenderTargetInfo depth_buffer_{};
    std::array<Gx2AttribBufferBinding, 16> attrib_buffers_{};
    uint64_t active_vs_hash_ = 0;
    uint64_t active_ps_hash_ = 0;
    LatteToSpirvCompiler shader_compiler_{};
    std::unordered_map<uint64_t, SpirvModule> shader_cache_;
    std::vector<Gx2DrawCommand> pending_draws_;
    Gx2Stats stats_{};
    SwapCallback on_swap_;
};

} // namespace unative
