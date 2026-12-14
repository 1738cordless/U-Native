#pragma once

#include <array>
#include <cstdint>
#include <functional>
#include <span>
#include <string>
#include <unordered_map>
#include <unordered_set>
#include <vector>
#include "unative/gx2/latte_spirv.hpp"

namespace unative {

class GuestMemory;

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

struct Gx2AttribStreamInfo {
    uint32_t location = 0;
    uint32_t buffer = 0;
    uint32_t offset = 0;
    uint32_t format = 0;
    uint32_t endian_swap = 0;
};

// Matches VulkanBackend's 40-byte vertex input layout (loc 0 = vec4 pos, loc 1 = vec4 color, loc 2 = vec2 uv)
struct Gx2RenderVertex {
    float pos[4]   = {0.0f, 0.0f, 0.0f, 1.0f};
    float color[4] = {1.0f, 1.0f, 1.0f, 1.0f};
    float uv[2]    = {0.0f, 0.0f};
};

struct Gx2DecodedTexture {
    uint32_t image_va = 0;
    uint32_t width = 0;
    uint32_t height = 0;
    uint64_t hash = 0;
    uint64_t validated_epoch = 0;
    uint64_t last_used_frame = 0;
    uint32_t raw_w = 0;
    uint32_t raw_h = 0;
    uint32_t raw_fmt = 0;
    uint32_t raw_pitch = 0;
    uint32_t raw_tile = 0;
    uint32_t raw_comp = 0;
    std::vector<uint8_t> rgba; // Linear RGBA8 (width * height * 4)
};

enum class Gx2TexWrapMode : uint8_t {
    ClampToEdge = 0,
    Repeat = 1,
    MirroredRepeat = 2,
};

struct Gx2FrameDrawBatch {
    uint32_t first_vertex = 0;
    uint32_t vertex_count = 0;
    uint32_t tex_image_va = 0; // 0 = untextured (use 1x1 white fallback)
    uint64_t tex_hash = 0;
    bool additive = false;     // true when GX2SetBlendControl selects additive dst=ONE
    Gx2TexWrapMode wrap_u = Gx2TexWrapMode::ClampToEdge;
    Gx2TexWrapMode wrap_v = Gx2TexWrapMode::ClampToEdge;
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
    uint64_t vertices_submitted = 0;
    uint64_t shader_compilations = 0;
    uint64_t shader_cache_hits = 0;
    uint64_t clear_calls = 0;
};

// Clean-room GX2 (Wii U Latte GPU) state tracker, vertex assembler & presentation interface.
// Translates GX2 attribute buffers, fetch shaders, uniforms, and indexed/non-indexed draw calls
// into Vulkan triangle lists for VulkanBackend.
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
    void register_fetch_shader(uint32_t fetch_va, std::vector<Gx2AttribStreamInfo> attribs);
    void set_fetch_shader(uint32_t fetch_va);
    void set_vertex_uniform_reg(uint32_t offset, std::span<const float> values);
    void set_pixel_uniform_reg(uint32_t offset, std::span<const float> values);
    void set_pixel_texture(const GuestMemory& mem, uint32_t slot, uint32_t tex_va);
    void set_pixel_sampler(const GuestMemory& mem, uint32_t slot, uint32_t sampler_va);
    void set_additive_blend(bool additive);
    void set_color_write_enabled(bool enabled) noexcept { color_write_enabled_ = enabled; }
    void invalidate_textures() noexcept { tex_invalidate_epoch_++; }
    void bind_vertex_shader(std::span<const uint8_t> latte_bytecode);
    void bind_pixel_shader(std::span<const uint8_t> latte_bytecode);
    void bind_vertex_shader_va(uint32_t prog_va, std::span<const uint8_t> latte_bytecode);
    void bind_pixel_shader_va(uint32_t prog_va, std::span<const uint8_t> latte_bytecode);
    void draw_ex(Gx2PrimitiveMode mode, uint32_t count, uint32_t first_vertex, bool indexed = false);
    void submit_draw(const GuestMemory& mem, Gx2PrimitiveMode mode, uint32_t count,
                     uint32_t first_vertex, bool indexed, uint32_t index_type, uint32_t indices_va);
    void swap_scan_buffers();

    // GX2 Display List recording & replay (used heavily by SM3DW, Mario Kart 8, and Nintendo agl/sead titles)
    void begin_display_list(uint32_t dl_va, uint32_t max_bytes);
    uint32_t end_display_list(uint32_t dl_va);
    void call_display_list(const GuestMemory& mem, uint32_t dl_va);
    [[nodiscard]] bool is_recording_display_list() const noexcept { return recording_dl_va_ != 0; }
    [[nodiscard]] uint32_t current_display_list_va() const noexcept { return recording_dl_va_; }
    [[nodiscard]] uint32_t current_display_list_size() const noexcept { return recording_dl_size_; }

    void set_swap_callback(SwapCallback cb) { on_swap_ = std::move(cb); }
    void set_trace_draws(bool enable) { trace_draws_ = enable; }
    void set_trace_frame(uint64_t frame_num) { trace_frame_ = frame_num; }

    [[nodiscard]] bool is_initialized() const noexcept { return initialized_; }
    [[nodiscard]] const Gx2ClearColor& clear_color() const noexcept { return clear_color_; }
    [[nodiscard]] const Gx2Viewport& viewport() const noexcept { return viewport_; }
    [[nodiscard]] const Gx2Scissor& scissor() const noexcept { return scissor_; }
    [[nodiscard]] const Gx2RenderTargetInfo& color_buffer() const noexcept { return color_buffer_; }
    [[nodiscard]] const std::vector<Gx2DrawCommand>& pending_draws() const noexcept { return pending_draws_; }
    [[nodiscard]] const std::vector<Gx2RenderVertex>& frame_vertices() const noexcept { return frame_vertices_; }
    [[nodiscard]] const std::vector<Gx2FrameDrawBatch>& frame_batches() const noexcept { return frame_batches_; }
    [[nodiscard]] const Gx2DecodedTexture* find_decoded_texture(uint32_t image_va) const;
    [[nodiscard]] const std::unordered_map<uint32_t, Gx2DecodedTexture>& decoded_textures() const noexcept { return decoded_textures_; }
    [[nodiscard]] uint64_t texture_decode_epoch() const noexcept { return tex_decode_epoch_; }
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
    struct CachedFetchLayout {
        Gx2AttribStreamInfo pos_stream{0, 0, 0, 0x00000811u, 0};
        Gx2AttribStreamInfo col_stream{};
        Gx2AttribStreamInfo uv_stream{};
        bool has_pos = false;
        bool has_col = false;
        bool has_uv = false;
    };
    std::array<Gx2AttribBufferBinding, 16> attrib_buffers_{};
    std::unordered_map<uint32_t, std::vector<Gx2AttribStreamInfo>> fetch_shaders_;
    std::unordered_map<uint32_t, CachedFetchLayout> fetch_layouts_;
    uint32_t active_fetch_shader_va_ = 0;
    CachedFetchLayout active_fetch_layout_{};
    bool has_active_fetch_layout_ = false;
    std::array<float, 1024> vs_uniform_regs_{};
    std::array<float, 1024> ps_uniform_regs_{};
    bool has_vs_uniforms_ = false;
    uint32_t last_lyt_pane_slot_ = 0;
    uint32_t last_lyt_uv_slot_ = 0;
    uint32_t last_lyt_mv_slot_ = 0;
    uint32_t last_lyt_proj_slot_ = 0;
    uint64_t active_vs_hash_ = 0;
    uint64_t active_ps_hash_ = 0;
    LatteToSpirvCompiler shader_compiler_{};
    std::unordered_map<uint64_t, SpirvModule> shader_cache_;
    std::unordered_map<uint64_t, uint64_t> vs_va_cache_;
    std::unordered_map<uint64_t, uint64_t> ps_va_cache_;
    uint64_t tex_invalidate_epoch_ = 1;
    uint64_t tex_decode_epoch_ = 1;
    uint64_t frame_counter_ = 1;
    std::vector<Gx2DrawCommand> pending_draws_;
    std::vector<Gx2RenderVertex> frame_vertices_;
    std::vector<Gx2FrameDrawBatch> frame_batches_;
    uint32_t active_tex0_va_ = 0;
    uint64_t active_tex0_hash_ = 0;
    bool active_tex0_valid_ = false;
    bool active_tex0_is_rt_ = false;
    uint32_t last_tex0_struct_va_ = 0;
    uint64_t last_tex0_struct_epoch_ = 0;
    Gx2TexWrapMode active_wrap_u_ = Gx2TexWrapMode::ClampToEdge;
    Gx2TexWrapMode active_wrap_v_ = Gx2TexWrapMode::ClampToEdge;
    bool additive_blend_ = false;
    bool color_write_enabled_ = true;
    float centered_ortho_hw_ = 0.0f;
    float centered_ortho_hh_ = 0.0f;
    std::unordered_set<uint32_t> render_target_vas_;
    std::unordered_map<uint32_t, Gx2DecodedTexture> decoded_textures_;
    size_t decoded_texture_bytes_ = 0;
    Gx2Stats stats_{};
    SwapCallback on_swap_;
    bool trace_draws_ = false;
    uint64_t trace_frame_ = 0;

    struct DisplayListOp {
        enum class Kind : uint8_t {
            ClearColor, Viewport, Scissor, ColorBuffer, AttribBuffer,
            FetchShader, VertexUniformReg, PixelTexture, PixelSampler, BlendMode, Draw
        } kind = Kind::Draw;
        uint32_t u0 = 0, u1 = 0, u2 = 0, u3 = 0, u4 = 0, u5 = 0;
        float f0 = 0.0f, f1 = 0.0f, f2 = 0.0f, f3 = 0.0f;
        std::vector<float> uniforms;
    };
    uint32_t recording_dl_va_ = 0;
    uint32_t recording_dl_size_ = 0;
    bool replaying_dl_ = false;
    std::unordered_map<uint32_t, std::vector<DisplayListOp>> display_lists_;
};

} // namespace unative
