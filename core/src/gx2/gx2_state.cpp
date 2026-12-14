#include "unative/gx2/gx2_state.hpp"
#include "unative/cafe/memory.hpp"
#include "unative/common/endian.hpp"
#include "unative/common/types.hpp"

#include <algorithm>
#include <cmath>
#include <cstring>

namespace unative {

namespace {
constexpr size_t MAX_FRAME_VERTICES = 131072;

inline float read_f32_ptr(const uint8_t* p, uint32_t endian_swap) noexcept {
    if (endian_swap == 2u) {
        float f = 0.0f;
        std::memcpy(&f, p, 4);
        return f;
    }
    const uint32_t be = (static_cast<uint32_t>(p[0]) << 24) |
                        (static_cast<uint32_t>(p[1]) << 16) |
                        (static_cast<uint32_t>(p[2]) << 8)  |
                        static_cast<uint32_t>(p[3]);
    float f = 0.0f;
    std::memcpy(&f, &be, 4);
    return f;
}

uint64_t fnv1a_span(std::span<const uint8_t> data, uint64_t seed_salt) noexcept {
    uint64_t h = 14695981039346656037ull ^ seed_salt;
    for (uint8_t b : data) {
        h ^= b;
        h *= 1099511628211ull;
    }
    return h;
}

float read_guest_float_swapped(const GuestMemory& mem, uint32_t addr, uint32_t endian_swap) {
    // GX2_ENDIAN_SWAP_NONE (0): raw big-endian in guest memory; GX2_ENDIAN_SWAP_8_IN_32 (2): little-endian
    if (endian_swap == 2) {
        if (const uint8_t* p = mem.translate(addr, 4)) {
            float f = 0.0f;
            std::memcpy(&f, p, 4);
            return f;
        }
        return 0.0f;
    }
    return mem.read_f32(addr);
}

bool is_finite_f(float v) noexcept {
    return std::isfinite(v) && std::abs(v) < 1.0e6f;
}

// Clean-room AMD R600 / Wii U Latte (2 pipes, 4 banks, 256B pipe interleave) texture address calculator.
// Returns element index (pixel index for uncompressed, 4x4 block index for BCn) or byte offset.
uint32_t latte_micro_tile_index(uint32_t x, uint32_t y, uint32_t bpp_bits) noexcept {
    const uint32_t x0 = (x >> 0) & 1u, x1 = (x >> 1) & 1u, x2 = (x >> 2) & 1u;
    const uint32_t y0 = (y >> 0) & 1u, y1 = (y >> 1) & 1u, y2 = (y >> 2) & 1u;
    switch (bpp_bits) {
        case 8:   return (x0 << 0) | (x1 << 1) | (x2 << 2) | (y1 << 3) | (y0 << 4) | (y2 << 5);
        case 16:  return (x0 << 0) | (x1 << 1) | (x2 << 2) | (y0 << 3) | (y1 << 4) | (y2 << 5);
        case 32:  return (x0 << 0) | (x1 << 1) | (y0 << 2) | (x2 << 3) | (y1 << 4) | (y2 << 5);
        case 64:  return (x0 << 0) | (y0 << 1) | (x1 << 2) | (x2 << 3) | (y1 << 4) | (y2 << 5);
        case 128: return (y0 << 0) | (x0 << 1) | (x1 << 2) | (x2 << 3) | (y1 << 4) | (y2 << 5);
        default:  return (x0 << 0) | (x1 << 1) | (y0 << 2) | (x2 << 3) | (y1 << 4) | (y2 << 5);
    }
}

size_t latte_macro_tiled_byte_offset(uint32_t x, uint32_t y, uint32_t bpp_bits, uint32_t pitch,
                                     uint32_t tile_mode, uint32_t swizzle) noexcept {
    constexpr uint32_t NUM_PIPES = 2u;
    constexpr uint32_t NUM_BANKS = 4u;
    constexpr uint32_t PIPE_INTERLEAVE_BYTES = 256u;
    constexpr uint32_t SPLIT_SIZE = 2048u;

    const uint32_t micro_tile_bytes = (64u * bpp_bits + 7u) / 8u;
    const uint32_t pixel_index = latte_micro_tile_index(x, y, bpp_bits);
    const uint32_t elem_offset = (pixel_index * bpp_bits) >> 3;

    // Determine macro tile aspect ratio for 2D_TILED_THIN1 (4/8), THIN2 (5/9), THIN4 (6/10)
    uint32_t macro_aspect = 1u;
    if (tile_mode == 5u || tile_mode == 9u) macro_aspect = 2u;
    else if (tile_mode == 6u || tile_mode == 10u) macro_aspect = 4u;

    const uint32_t macro_tile_width  = (8u * NUM_BANKS) / macro_aspect; // 32 for THIN1
    const uint32_t macro_tile_height = (8u * NUM_PIPES) * macro_aspect; // 16 for THIN1

    const uint32_t pipe_swizzle = (swizzle >> 8) & 1u;
    const uint32_t bank_swizzle = (swizzle >> 9) & 3u;

    // R600/Latte pipe & bank coordinate hashing (2 pipes, 4 banks)
    const uint32_t pipe = (((y >> 3) ^ (x >> 3)) & 1u) ^ pipe_swizzle;
    const uint32_t bank_bit0 = ((y >> 5) ^ (x >> 3)) & 1u;
    const uint32_t bank_bit1 = ((y >> 4) ^ (x >> 4)) & 1u;
    const uint32_t bank = ((bank_bit0 | (bank_bit1 << 1)) ^ bank_swizzle) & 3u;

    const uint32_t macro_tiles_per_row = std::max(1u, (pitch + macro_tile_width - 1u) / macro_tile_width);
    const uint32_t macro_tile_index = (y / macro_tile_height) * macro_tiles_per_row + (x / macro_tile_width);

    // Unified R600/Latte byte address assembly for all bpp (8, 16, 32, 64, 128 bits/element):
    // Within each (pipe, bank) channel, micro-tiles pack sequentially; then insert [bank(2) | pipe(1)] at bit 8.
    const size_t total_offset = static_cast<size_t>(elem_offset) +
                                static_cast<size_t>(macro_tile_index) * static_cast<size_t>(micro_tile_bytes);
    const size_t offset_low  = total_offset & (PIPE_INTERLEAVE_BYTES - 1u);
    const size_t offset_high = (total_offset & ~size_t(PIPE_INTERLEAVE_BYTES - 1u)) << 3;
    (void)SPLIT_SIZE;

    return offset_low
         | (static_cast<size_t>(pipe) << 8)
         | (static_cast<size_t>(bank) << 9)
         | offset_high;
}

void apply_gx2_comp_map(uint8_t rgba[4], uint32_t comp_map) noexcept {
    // Default identity map is 0x00010203 (R=0, G=1, B=2, A=3); 0 also treated as identity.
    if (comp_map == 0u || comp_map == 0x00010203u) return;
    const uint8_t src[6] = {rgba[0], rgba[1], rgba[2], rgba[3], 0u, 255u};
    const uint32_t s0 = (comp_map >> 24) & 0xFFu;
    const uint32_t s1 = (comp_map >> 16) & 0xFFu;
    const uint32_t s2 = (comp_map >> 8)  & 0xFFu;
    const uint32_t s3 = (comp_map >> 0)  & 0xFFu;
    if (s0 < 6u) rgba[0] = src[s0];
    if (s1 < 6u) rgba[1] = src[s1];
    if (s2 < 6u) rgba[2] = src[s2];
    if (s3 < 6u) rgba[3] = src[s3];
}
} // namespace

void Gx2State::init(uint32_t cmd_buffer_addr, uint32_t cmd_buffer_size) {
    initialized_ = true;
    cmd_buffer_addr_ = cmd_buffer_addr;
    cmd_buffer_size_ = cmd_buffer_size;
    stats_ = {};
    pending_draws_.clear();
    frame_vertices_.clear();
    frame_batches_.clear();
    decoded_textures_.clear();
    decoded_texture_bytes_ = 0;
    active_tex0_va_ = 0;
    active_tex0_hash_ = 0;
    active_tex0_valid_ = false;
    active_tex0_is_rt_ = false;
    last_tex0_struct_va_ = 0;
    last_tex0_struct_epoch_ = 0;
    additive_blend_ = false;
    shader_cache_.clear();
    vs_va_cache_.clear();
    ps_va_cache_.clear();
    tex_invalidate_epoch_ = 1;
    tex_decode_epoch_ = 1;
    frame_counter_ = 1;
    active_wrap_u_ = Gx2TexWrapMode::ClampToEdge;
    active_wrap_v_ = Gx2TexWrapMode::ClampToEdge;
    fetch_shaders_.clear();
    fetch_layouts_.clear();
    active_fetch_shader_va_ = 0;
    active_fetch_layout_ = {};
    has_active_fetch_layout_ = false;
    vs_uniform_regs_.fill(0.0f);
    ps_uniform_regs_.fill(0.0f);
    has_vs_uniforms_ = false;
    last_lyt_pane_slot_ = 0;
    last_lyt_uv_slot_ = 0;
    last_lyt_mv_slot_ = 0;
    last_lyt_proj_slot_ = 0;
    active_vs_hash_ = 0;
    active_ps_hash_ = 0;
    recording_dl_va_ = 0;
    recording_dl_size_ = 0;
    replaying_dl_ = false;
    display_lists_.clear();
    Logger::info("GX2", "GX2 initialized (cmd buffer size=" + std::to_string(cmd_buffer_size) + ")");
}

void Gx2State::begin_display_list(uint32_t dl_va, uint32_t max_bytes) {
    recording_dl_va_ = dl_va;
    recording_dl_size_ = max_bytes;
    if (dl_va) {
        auto& ops = display_lists_[dl_va];
        ops.clear();
        ops.reserve(64);
    }
}

uint32_t Gx2State::end_display_list(uint32_t dl_va) {
    const uint32_t target = dl_va ? dl_va : recording_dl_va_;
    recording_dl_va_ = 0;
    recording_dl_size_ = 0;
    if (auto it = display_lists_.find(target); it != display_lists_.end()) {
        return std::max<uint32_t>(64u, static_cast<uint32_t>(it->second.size() * 16u));
    }
    return 64u;
}

void Gx2State::call_display_list(const GuestMemory& mem, uint32_t dl_va) {
    if (!dl_va || replaying_dl_) return;
    auto it = display_lists_.find(dl_va);
    if (it == display_lists_.end() || it->second.empty()) return;
    // Copy ops in case a nested state update touches the map
    const auto ops = it->second;
    const uint32_t saved_rec = recording_dl_va_;
    recording_dl_va_ = 0;
    replaying_dl_ = true;
    for (const auto& op : ops) {
        switch (op.kind) {
            case DisplayListOp::Kind::ClearColor:
                set_clear_color(op.f0, op.f1, op.f2, op.f3);
                break;
            case DisplayListOp::Kind::Viewport:
                set_viewport(Gx2Viewport{op.f0, op.f1, op.f2, op.f3, 0.0f, 1.0f});
                break;
            case DisplayListOp::Kind::Scissor:
                set_scissor(Gx2Scissor{op.u0, op.u1, op.u2, op.u3});
                break;
            case DisplayListOp::Kind::ColorBuffer:
                set_color_buffer(Gx2RenderTargetInfo{op.u0, op.u1, op.u2, op.u3, op.u4});
                break;
            case DisplayListOp::Kind::AttribBuffer:
                set_attrib_buffer(op.u0, op.u1, op.u2, op.u3);
                break;
            case DisplayListOp::Kind::FetchShader:
                set_fetch_shader(op.u0);
                break;
            case DisplayListOp::Kind::VertexUniformReg:
                set_vertex_uniform_reg(op.u0, op.uniforms);
                break;
            case DisplayListOp::Kind::PixelTexture:
                set_pixel_texture(mem, op.u0, op.u1);
                break;
            case DisplayListOp::Kind::PixelSampler:
                set_pixel_sampler(mem, op.u0, op.u1);
                break;
            case DisplayListOp::Kind::BlendMode:
                set_additive_blend(op.u0 != 0);
                break;
            case DisplayListOp::Kind::Draw:
                submit_draw(mem, static_cast<Gx2PrimitiveMode>(op.u0), op.u1, op.u2,
                            op.u3 != 0, op.u4, op.u5);
                break;
        }
    }
    replaying_dl_ = false;
    recording_dl_va_ = saved_rec;
}

void Gx2State::shutdown() {
    initialized_ = false;
    pending_draws_.clear();
    frame_vertices_.clear();
    frame_batches_.clear();
    decoded_textures_.clear();
    decoded_texture_bytes_ = 0;
    Logger::info("GX2", "GX2 shutdown after " + std::to_string(stats_.frame_count) + " frames (" +
                        std::to_string(stats_.draw_calls) + " draws, " +
                        std::to_string(stats_.shader_compilations) + " shaders compiled)");
}

void Gx2State::set_clear_color(float r, float g, float b, float a) {
    if (recording_dl_va_) {
        display_lists_[recording_dl_va_].push_back(DisplayListOp{DisplayListOp::Kind::ClearColor, 0, 0, 0, 0, 0, 0, r, g, b, a, {}});
        return;
    }
    // Ignore clears targeting tiny offscreen bloom/post-process FBOs (e.g. 320x180, 160x90) or GamePad DRC (854x480)
    if ((color_buffer_.width > 0 && color_buffer_.width < 640u && color_buffer_.height < 400u) ||
        (color_buffer_.width == 854u && color_buffer_.height == 480u)) {
        return;
    }
    clear_color_ = {r, g, b, a};
    stats_.clear_calls++;
}

void Gx2State::set_viewport(const Gx2Viewport& vp) {
    if (recording_dl_va_) {
        display_lists_[recording_dl_va_].push_back(DisplayListOp{DisplayListOp::Kind::Viewport, 0, 0, 0, 0, 0, 0, vp.x, vp.y, vp.width, vp.height, {}});
        return;
    }
    viewport_ = vp;
}

void Gx2State::set_scissor(const Gx2Scissor& sc) {
    if (recording_dl_va_) {
        display_lists_[recording_dl_va_].push_back(DisplayListOp{DisplayListOp::Kind::Scissor, sc.x, sc.y, sc.width, sc.height, 0, 0, 0, 0, 0, 0, {}});
        return;
    }
    scissor_ = sc;
}

void Gx2State::set_color_buffer(const Gx2RenderTargetInfo& rt) {
    if (recording_dl_va_) {
        display_lists_[recording_dl_va_].push_back(DisplayListOp{DisplayListOp::Kind::ColorBuffer, rt.width, rt.height, rt.format, rt.image_va, rt.pitch, 0, 0, 0, 0, 0, {}});
        return;
    }
    color_buffer_ = rt;
    if (rt.image_va != 0) {
        render_target_vas_.insert(rt.image_va);
    }
}

void Gx2State::set_depth_buffer(const Gx2RenderTargetInfo& rt) {
    depth_buffer_ = rt;
}

void Gx2State::set_attrib_buffer(uint32_t slot, uint32_t addr, uint32_t size, uint32_t stride) {
    if (recording_dl_va_) {
        display_lists_[recording_dl_va_].push_back(DisplayListOp{DisplayListOp::Kind::AttribBuffer, slot, addr, size, stride, 0, 0, 0, 0, 0, 0, {}});
        return;
    }
    if (slot < attrib_buffers_.size()) {
        attrib_buffers_[slot] = {addr, size, stride};
    }
}

void Gx2State::register_fetch_shader(uint32_t fetch_va, std::vector<Gx2AttribStreamInfo> attribs) {
    if (!fetch_va) return;
    CachedFetchLayout layout{};
    if (!attribs.empty()) {
        // Pass 1: find FLOAT3 (0x11) or FLOAT4 (0x13) position stream first
        for (const auto& s : attribs) {
            const uint32_t fb = s.format & 0x3Fu;
            if (fb == 0x11u || fb == 0x13u) {
                layout.pos_stream = s;
                layout.has_pos = true;
                break;
            }
        }
        // Fallback position: first FLOAT2 (0x0D) stream if no FLOAT3/FLOAT4
        if (!layout.has_pos) {
            for (const auto& s : attribs) {
                if ((s.format & 0x3Fu) == 0x0Du) {
                    layout.pos_stream = s;
                    layout.has_pos = true;
                    break;
                }
            }
        }
        if (!layout.has_pos) layout.pos_stream = attribs[0];

        // Pass 2: find Color (RGBA8 0x0A or secondary FLOAT4 0x13) and UV (secondary FLOAT2 0x0D or FLOAT3 0x11)
        for (const auto& s : attribs) {
            if (s.location == layout.pos_stream.location &&
                s.buffer == layout.pos_stream.buffer &&
                s.offset == layout.pos_stream.offset) {
                continue;
            }
            const uint32_t fb = s.format & 0x3Fu;
            if (!layout.has_col && (fb == 0x0Au || fb == 0x13u)) {
                layout.col_stream = s;
                layout.has_col = true;
            } else if (!layout.has_uv && (fb == 0x0Du || fb == 0x11u)) {
                layout.uv_stream = s;
                layout.has_uv = true;
            }
        }
    }
    fetch_layouts_[fetch_va] = layout;
    fetch_shaders_[fetch_va] = std::move(attribs);
    if (active_fetch_shader_va_ == fetch_va) {
        active_fetch_layout_ = layout;
        has_active_fetch_layout_ = true;
    }
}

void Gx2State::set_fetch_shader(uint32_t fetch_va) {
    if (recording_dl_va_) {
        display_lists_[recording_dl_va_].push_back(DisplayListOp{DisplayListOp::Kind::FetchShader, fetch_va, 0, 0, 0, 0, 0, 0, 0, 0, 0, {}});
        return;
    }
    if (active_fetch_shader_va_ == fetch_va && has_active_fetch_layout_) return;
    active_fetch_shader_va_ = fetch_va;
    if (auto it = fetch_layouts_.find(fetch_va); it != fetch_layouts_.end()) {
        active_fetch_layout_ = it->second;
        has_active_fetch_layout_ = true;
    } else {
        active_fetch_layout_ = {};
        has_active_fetch_layout_ = false;
    }
}

void Gx2State::set_vertex_uniform_reg(uint32_t offset, std::span<const float> values) {
    if (recording_dl_va_) {
        DisplayListOp op;
        op.kind = DisplayListOp::Kind::VertexUniformReg;
        op.u0 = offset;
        op.uniforms.assign(values.begin(), values.end());
        display_lists_[recording_dl_va_].push_back(std::move(op));
        return;
    }
    for (size_t i = 0; i < values.size(); ++i) {
        const size_t idx = offset + i;
        if (idx < vs_uniform_regs_.size()) {
            vs_uniform_regs_[idx] = values[i];
        }
    }
    has_vs_uniforms_ = true;
    // Track most recently updated nw::lyt MV (12/16), Proj (28/32), pane-size rect (44/56/60/64) and UV row slots
    if (values.size() == 16 && (offset == 28u || offset == 32u)) {
        if (is_finite_f(values[0]) && is_finite_f(values[5]) &&
            std::abs(values[0]) > 1.0e-5f && std::abs(values[5]) > 1.0e-5f) {
            last_lyt_proj_slot_ = offset;
            last_lyt_mv_slot_ = offset - 16u;
        }
    } else if (values.size() == 12 && (offset == 12u || offset == 16u)) {
        last_lyt_mv_slot_ = offset;
    } else if (values.size() == 4 && (offset == 44u || offset == 56u || offset == 60u || offset == 64u)) {
        const float pw = values[0], ph = values[1], ox = values[2], oy = values[3];
        if (pw >= 1.0f && pw <= 4096.0f && ph >= 1.0f && ph <= 4096.0f &&
            std::abs(ox) <= 4096.0f && std::abs(oy) <= 4096.0f) {
            last_lyt_pane_slot_ = offset;
        }
    } else if (values.size() == 4 && (offset == 48u || offset == 52u)) {
        if (is_finite_f(values[0]) && std::abs(values[0]) > 1.0e-4f && std::abs(values[0]) <= 32.0f) {
            last_lyt_uv_slot_ = offset;
        }
    }
}

void Gx2State::set_pixel_uniform_reg(uint32_t offset, std::span<const float> values) {
    for (size_t i = 0; i < values.size(); ++i) {
        const size_t idx = offset + i;
        if (idx < ps_uniform_regs_.size()) {
            ps_uniform_regs_[idx] = values[i];
        }
    }
}

void Gx2State::set_additive_blend(bool additive) {
    if (recording_dl_va_) {
        display_lists_[recording_dl_va_].push_back(DisplayListOp{DisplayListOp::Kind::BlendMode, additive ? 1u : 0u, 0, 0, 0, 0, 0, 0, 0, 0, 0, {}});
        return;
    }
    additive_blend_ = additive;
}

void Gx2State::set_pixel_sampler(const GuestMemory& mem, uint32_t slot, uint32_t sampler_va) {
    if (recording_dl_va_) {
        if (slot == 0) {
            display_lists_[recording_dl_va_].push_back(DisplayListOp{DisplayListOp::Kind::PixelSampler, slot, sampler_va, 0, 0, 0, 0, 0, 0, 0, 0, {}});
        }
        return;
    }
    if (slot != 0) return;
    if (!sampler_va) {
        active_wrap_u_ = Gx2TexWrapMode::ClampToEdge;
        active_wrap_v_ = Gx2TexWrapMode::ClampToEdge;
        return;
    }
    // GX2Sampler::regs[0] (SQ_TEX_SAMPLER_WORD0_N): bits 0..2 = CLAMP_X, bits 3..5 = CLAMP_Y
    // 0=WRAP (Repeat), 1=MIRROR (MirroredRepeat), 2=CLAMP_LAST_TEXEL (ClampToEdge),
    // 3=MIRROR_ONCE_LAST_TEXEL, 4=CLAMP_HALF_BORDER, 5=MIRROR_ONCE_HALF_BORDER, 6=CLAMP_BORDER, 7=MIRROR_ONCE_BORDER
    const uint32_t w0 = mem.read32(sampler_va + 0x00);
    if (w0 == 0u) {
        active_wrap_u_ = Gx2TexWrapMode::ClampToEdge;
        active_wrap_v_ = Gx2TexWrapMode::ClampToEdge;
        return;
    }
    auto decode_clamp = [](uint32_t c) -> Gx2TexWrapMode {
        switch (c & 7u) {
            case 0u: return Gx2TexWrapMode::Repeat;
            case 1u:
            case 3u:
            case 5u:
            case 7u: return Gx2TexWrapMode::MirroredRepeat;
            default: return Gx2TexWrapMode::ClampToEdge;
        }
    };
    active_wrap_u_ = decode_clamp(w0 & 7u);
    active_wrap_v_ = decode_clamp((w0 >> 3) & 7u);
}

void Gx2State::set_pixel_texture(const GuestMemory& mem, uint32_t slot, uint32_t tex_va) {
    if (recording_dl_va_) {
        if (slot == 0) {
            display_lists_[recording_dl_va_].push_back(DisplayListOp{DisplayListOp::Kind::PixelTexture, slot, tex_va, 0, 0, 0, 0, 0, 0, 0, 0, {}});
        }
        return;
    }
    if (slot != 0) return;
    if (!tex_va) {
        active_tex0_va_ = 0;
        active_tex0_hash_ = 0;
        active_tex0_valid_ = false;
        active_tex0_is_rt_ = false;
        last_tex0_struct_va_ = 0;
        return;
    }
    // Ultra-fast O(1) short-circuit when the exact same GX2Texture struct is rebound within the same invalidate epoch
    if (tex_va == last_tex0_struct_va_ && last_tex0_struct_epoch_ == tex_invalidate_epoch_ &&
        active_tex0_valid_ && !active_tex0_is_rt_) {
        const uint32_t cur_img_va = mem.read32(tex_va + 0x24);
        if (cur_img_va == active_tex0_va_) {
            return;
        }
    }
    const uint32_t w = mem.read32(tex_va + 0x04);
    const uint32_t h = mem.read32(tex_va + 0x08);
    const uint32_t fmt = mem.read32(tex_va + 0x14);
    const uint32_t use = mem.read32(tex_va + 0x1C);
    const uint32_t img_size = mem.read32(tex_va + 0x20);
    const uint32_t img_va = mem.read32(tex_va + 0x24);
    const uint32_t tile_mode = mem.read32(tex_va + 0x30);
    const uint32_t swizzle = mem.read32(tex_va + 0x34);
    const uint32_t raw_pitch = mem.read32(tex_va + 0x3C);
    const uint32_t pitch = std::max(w, raw_pitch);
    const uint32_t comp_map = mem.read32(tex_va + 0x84);
    (void)use;

    if (!img_va || w == 0 || h == 0 || w > 4096 || h > 4096) {
        active_tex0_va_ = 0;
        active_tex0_hash_ = 0;
        active_tex0_valid_ = false;
        active_tex0_is_rt_ = false;
        last_tex0_struct_va_ = 0;
        return;
    }
    // Skip binding any currently active or screen-sized offscreen FBO / TV colorbuffer as a texture
    // (e.g. BADLAND's offscreen 1280x720 FBO blit or bloom passes, or TV->DRC mirror blit).
    // Guard render_target_vas_ with screen/FBO dimensions so freed+reused MEM2 texture VAs never false-positive!
    const bool is_fbo_dim = ((w == 1280u && h == 720u) || (w == 854u && h == 480u) ||
                             (w < 640u && h < 400u && (w == 320u || w == 160u || w == 640u)));
    if (img_va == color_buffer_.image_va ||
        (is_fbo_dim && render_target_vas_.contains(img_va)) ||
        (img_va >= 0xF4000000u && img_va < 0xF6000000u && w == 1280 && h == 720)) {
        active_tex0_va_ = 0;
        active_tex0_hash_ = 0;
        active_tex0_valid_ = false;
        active_tex0_is_rt_ = true;
        last_tex0_struct_va_ = 0;
        return;
    }
    active_tex0_is_rt_ = false;

    // Ultra-fast O(1) texture cache hit when GX2Invalidate hasn't modified GPU textures since last decode
    if (auto it = decoded_textures_.find(img_va);
        it != decoded_textures_.end() &&
        it->second.validated_epoch == tex_invalidate_epoch_ &&
        it->second.raw_w == w && it->second.raw_h == h &&
        it->second.raw_fmt == fmt && it->second.raw_pitch == pitch &&
        it->second.raw_tile == tile_mode && it->second.raw_comp == comp_map) {
        it->second.last_used_frame = frame_counter_;
        active_tex0_va_ = img_va;
        active_tex0_hash_ = it->second.hash;
        active_tex0_valid_ = true;
        last_tex0_struct_va_ = tex_va;
        last_tex0_struct_epoch_ = tex_invalidate_epoch_;
        return;
    }

    const uint32_t fmt_base = fmt & 0x3Fu;
    const bool is_bc1 = (fmt_base == 0x31u);
    const bool is_bc2 = (fmt_base == 0x32u);
    const bool is_bc3 = (fmt_base == 0x33u);
    const bool is_bc4 = (fmt_base == 0x34u);
    const bool is_bc5 = (fmt_base == 0x35u);
    const bool is_bc  = (is_bc1 || is_bc2 || is_bc3 || is_bc4 || is_bc5);
    uint32_t bpp = 4;
    if (fmt_base == 0x01 || fmt_base == 0x02) bpp = 1; // R8 / R4_G4 (Wii U .bffnt font glyph format!)
    else if (fmt_base == 0x05 || fmt_base == 0x07 || fmt_base == 0x08 || fmt_base == 0x0A || fmt_base == 0x0B) bpp = 2;
    else if (fmt_base == 0x0F || fmt_base == 0x1A) bpp = 4;
    else if (is_bc) bpp = (is_bc1 || is_bc4) ? 8u : 16u; // bytes per 4x4 BC block
    else {
        if (trace_draws_) {
            char ubuf[160];
            std::snprintf(ubuf, sizeof(ubuf), "GX2Tex UNSUPPORTED fmt=0x%X (base=0x%X) va=0x%X %ux%u tile=%u",
                          fmt, fmt_base, img_va, w, h, tile_mode);
            Logger::info("GX2Tex", ubuf);
        }
        active_tex0_va_ = 0;
        active_tex0_hash_ = 0;
        active_tex0_valid_ = false;
        last_tex0_struct_va_ = 0;
        return;
    }

    const uint32_t bw = is_bc ? ((w + 3u) >> 2) : w;
    const uint32_t bh = is_bc ? ((h + 3u) >> 2) : h;
    const uint32_t bpitch = is_bc ? std::max(bw, (pitch + 3u) >> 2) : pitch;
    const size_t calc_bytes = static_cast<size_t>(bpitch) * static_cast<size_t>(bh) * bpp;
    const size_t src_bytes = std::max<size_t>(calc_bytes, img_size);
    const uint8_t* src = mem.translate(img_va, src_bytes);
    size_t src_avail = src ? src_bytes : 0;
    if (!src) {
        src = mem.translate(img_va, calc_bytes);
        src_avail = src ? calc_bytes : 0;
    }
    if (!src) {
        const size_t min_bytes = (bh > 0)
            ? (static_cast<size_t>(bpitch) * static_cast<size_t>(bh - 1) * bpp + static_cast<size_t>(bw) * bpp)
            : bpp;
        src = mem.translate(img_va, min_bytes);
        src_avail = src ? min_bytes : 0;
        if (!src) {
            active_tex0_va_ = 0;
            active_tex0_hash_ = 0;
            active_tex0_valid_ = false;
            last_tex0_struct_va_ = 0;
            return;
        }
    }

    // Fast content sample hash (metadata + 64 evenly spaced 32-bit samples)
    uint64_t hval = 14695981039346656037ull;
    auto mix = [&](uint64_t v) { hval ^= v; hval *= 1099511628211ull; };
    mix(w); mix(h); mix(fmt); mix(pitch); mix(tile_mode); mix(swizzle); mix(comp_map);
    const size_t sample_span = static_cast<size_t>(bw) * static_cast<size_t>(bh) * bpp;
    const size_t stride_s = std::max<size_t>(4, sample_span / 64);
    for (size_t off = 0; off + 4 <= sample_span; off += stride_s) {
        uint32_t word = 0;
        std::memcpy(&word, src + off, 4);
        mix(word);
    }

    active_tex0_va_ = img_va;
    active_tex0_hash_ = hval;
    active_tex0_valid_ = true;
    last_tex0_struct_va_ = tex_va;
    last_tex0_struct_epoch_ = tex_invalidate_epoch_;

    if (auto it = decoded_textures_.find(img_va); it != decoded_textures_.end() && it->second.hash == hval) {
        it->second.validated_epoch = tex_invalidate_epoch_;
        it->second.last_used_frame = frame_counter_;
        it->second.raw_w = w;
        it->second.raw_h = h;
        it->second.raw_fmt = fmt;
        it->second.raw_pitch = pitch;
        it->second.raw_tile = tile_mode;
        it->second.raw_comp = comp_map;
        return; // Cache hit!
    }

    if (trace_draws_ && decoded_textures_.size() < 32) {
        char tbuf[224];
        std::snprintf(tbuf, sizeof(tbuf), "GX2Tex va=0x%X %ux%u pitch=%u fmt=0x%X tile=%u swz=0x%X imgSz=0x%X comp=0x%08X",
                      img_va, w, h, pitch, fmt, tile_mode, swizzle, img_size, comp_map);
        Logger::info("GX2Tex", tbuf);
    }

    // True LRU eviction over 384 MiB budget — NEVER nuke active textures used on the current frame!
    constexpr size_t MAX_TEX_CACHE_BYTES = 384u * 1024u * 1024u;
    const uint32_t out_w = (w > 2048u) ? (w >> 1) : w;
    const uint32_t out_h = (h > 2048u) ? (h >> 1) : h;
    const size_t new_bytes = static_cast<size_t>(out_w) * out_h * 4u;
    while (!decoded_textures_.empty() && decoded_texture_bytes_ + new_bytes > MAX_TEX_CACHE_BYTES) {
        auto victim = decoded_textures_.end();
        uint64_t oldest_frame = UINT64_MAX;
        for (auto it = decoded_textures_.begin(); it != decoded_textures_.end(); ++it) {
            if (it->first == img_va) continue;
            if (it->second.last_used_frame < frame_counter_ && it->second.last_used_frame < oldest_frame) {
                oldest_frame = it->second.last_used_frame;
                victim = it;
            }
        }
        if (victim == decoded_textures_.end()) break; // All cached textures are actively needed on this frame!
        decoded_texture_bytes_ -= victim->second.rgba.size();
        decoded_textures_.erase(victim);
    }

    Gx2DecodedTexture dt;
    dt.image_va = img_va;
    dt.width = w;
    dt.height = h;
    dt.hash = hval;
    dt.validated_epoch = tex_invalidate_epoch_;
    dt.last_used_frame = frame_counter_;
    dt.raw_w = w;
    dt.raw_h = h;
    dt.raw_fmt = fmt;
    dt.raw_pitch = pitch;
    dt.raw_tile = tile_mode;
    dt.raw_comp = comp_map;
    const bool direct_half_bc = (is_bc1 || is_bc2 || is_bc3) && (w > 2048u || h > 2048u);
    const uint32_t dec_w = direct_half_bc ? std::max(1u, w >> 1) : w;
    const uint32_t dec_h = direct_half_bc ? std::max(1u, h >> 1) : h;
    dt.width = dec_w;
    dt.height = dec_h;
    dt.rgba.resize(static_cast<size_t>(dec_w) * static_cast<size_t>(dec_h) * 4u);
    const bool identity_comp = (comp_map == 0u || comp_map == 0x00010203u);

    const uint32_t bpp_bits = bpp * 8u;
    // Wii U GX2_TILE_MODE_DEFAULT (0) resolves to 2D_TILED_THIN1 (4) on hardware for BCn textures (e.g. .bffnt FontData.szs!)
    const uint32_t eff_tile = (tile_mode == 0u && is_bc && w >= 32u && h >= 16u) ? 4u : tile_mode;
    const bool is_macro_tiled = (eff_tile >= 4u && eff_tile <= 15u);
    const bool is_micro_tiled = (eff_tile == 2u || eff_tile == 3u);

    auto compute_elem_byte_offset = [&](uint32_t ex, uint32_t ey, uint32_t epitch) -> size_t {
        if (is_macro_tiled) {
            return latte_macro_tiled_byte_offset(ex, ey, bpp_bits, epitch, eff_tile, swizzle);
        }
        if (is_micro_tiled) {
            const uint32_t tx = ex >> 3, ty = ey >> 3;
            const uint32_t tiles_per_row = std::max(1u, epitch >> 3);
            const uint32_t micro = latte_micro_tile_index(ex, ey, bpp_bits);
            return (static_cast<size_t>(ty) * tiles_per_row + tx) * (64u * bpp) + static_cast<size_t>(micro) * bpp;
        }
        return (static_cast<size_t>(ey) * epitch + ex) * bpp;
    };

    // Decode linear, 1D micro-tiled, or 2D macro-tiled RGBA8 / R5G6B5 / RGBA4 / RG8 / R8
    auto read_pixel_rgba = [&](uint32_t x, uint32_t y, uint8_t* out) {
        const size_t boff = compute_elem_byte_offset(x, y, pitch);
        if (boff + bpp > src_avail) {
            out[0] = out[1] = out[2] = out[3] = 0u;
            return;
        }
        const uint8_t* p = src + boff;
        if (fmt_base == 0x1A) {
            out[0] = p[0]; out[1] = p[1]; out[2] = p[2]; out[3] = p[3];
        } else if (fmt_base == 0x08) { // R5G6B5 (Latte GPU stores 16-bit packed texels little-endian: R=bits 0..4, G=5..10, B=11..15)
            const uint16_t v = static_cast<uint16_t>(p[0] | (p[1] << 8));
            out[0] = static_cast<uint8_t>(( v        & 0x1Fu) * 255u / 31u);
            out[1] = static_cast<uint8_t>(((v >> 5)  & 0x3Fu) * 255u / 63u);
            out[2] = static_cast<uint8_t>(((v >> 11) & 0x1Fu) * 255u / 31u);
            out[3] = 255u;
        } else if (fmt_base == 0x0B) { // RGBA4 (little-endian 16-bit)
            const uint16_t v = static_cast<uint16_t>(p[0] | (p[1] << 8));
            out[0] = static_cast<uint8_t>(( v        & 0xFu) * 17u);
            out[1] = static_cast<uint8_t>(((v >> 4)  & 0xFu) * 17u);
            out[2] = static_cast<uint8_t>(((v >> 8)  & 0xFu) * 17u);
            out[3] = static_cast<uint8_t>(((v >> 12) & 0xFu) * 17u);
        } else if (fmt_base == 0x0A) { // R5G5B5A1
            const uint16_t v = static_cast<uint16_t>(p[0] | (p[1] << 8));
            out[0] = static_cast<uint8_t>(( v        & 0x1Fu) * 255u / 31u);
            out[1] = static_cast<uint8_t>(((v >> 5)  & 0x1Fu) * 255u / 31u);
            out[2] = static_cast<uint8_t>(((v >> 10) & 0x1Fu) * 255u / 31u);
            out[3] = (v & 0x8000u) ? 255u : 0u;
        } else if (fmt_base == 0x05) { // UNORM_R16
            out[0] = p[1]; out[1] = p[1]; out[2] = p[1]; out[3] = p[1];
        } else if (fmt_base == 0x0F) { // UNORM_R16_G16
            out[0] = p[1]; out[1] = p[3]; out[2] = 0u; out[3] = 255u;
        } else if (fmt_base == 0x07) { // RG8 / LA8
            out[0] = p[0]; out[1] = p[1]; out[2] = 0u; out[3] = 255u;
        } else if (fmt_base == 0x02) { // UNORM_R4_G4 (Wii U .bffnt LA4 font texture!)
            out[0] = static_cast<uint8_t>((p[0] & 0xFu) * 17u);
            out[1] = static_cast<uint8_t>(((p[0] >> 4) & 0xFu) * 17u);
            out[2] = 0u;
            out[3] = 255u;
        } else { // R8 / A8
            out[0] = p[0]; out[1] = p[0]; out[2] = p[0]; out[3] = p[0];
        }
        apply_gx2_comp_map(out, comp_map);
    };

    if (is_bc) {
        // Software BC1..BC5 4x4 block decoder (linear, 1D_THIN1, & 2D_THIN1 macro-tiling)
        auto decode_bc4_chan = [](const uint8_t* blk, uint8_t out16[16]) {
            uint8_t pal[8]{};
            pal[0] = blk[0]; pal[1] = blk[1];
            if (pal[0] > pal[1]) {
                for (int k = 1; k <= 6; ++k) pal[k + 1] = static_cast<uint8_t>(((7 - k) * pal[0] + k * pal[1]) / 7);
            } else {
                for (int k = 1; k <= 4; ++k) pal[k + 1] = static_cast<uint8_t>(((5 - k) * pal[0] + k * pal[1]) / 5);
                pal[6] = 0u; pal[7] = 255u;
            }
            uint64_t bits = 0;
            for (int k = 0; k < 6; ++k) bits |= (static_cast<uint64_t>(blk[2 + k]) << (k * 8));
            for (int pi = 0; pi < 16; ++pi) out16[pi] = pal[(bits >> (pi * 3)) & 7u];
        };

        for (uint32_t by = 0; by < bh; ++by) {
            for (uint32_t bx = 0; bx < bw; ++bx) {
                const size_t boff = compute_elem_byte_offset(bx, by, bpitch);
                if (boff + bpp > src_avail) continue;
                const uint8_t* blk = src + boff;
                if (is_bc4 || is_bc5) {
                    uint8_t r16[16]{}, g16[16]{};
                    decode_bc4_chan(blk, r16);
                    if (is_bc5) decode_bc4_chan(blk + 8, g16);
                    for (uint32_t py = 0; py < 4; ++py) {
                        const uint32_t y = by * 4 + py;
                        if (y >= h) continue;
                        for (uint32_t px = 0; px < 4; ++px) {
                            const uint32_t x = bx * 4 + px;
                            if (x >= w) continue;
                            const uint32_t pi = py * 4 + px;
                            uint8_t* dst = dt.rgba.data() + (static_cast<size_t>(y) * w + x) * 4u;
                            if (is_bc5) {
                                dst[0] = r16[pi]; dst[1] = g16[pi]; dst[2] = 0u; dst[3] = 255u;
                            } else {
                                dst[0] = r16[pi]; dst[1] = r16[pi]; dst[2] = r16[pi]; dst[3] = r16[pi];
                            }
                            apply_gx2_comp_map(dst, comp_map);
                        }
                    }
                    continue;
                }

                const uint8_t* cblk = (is_bc2 || is_bc3) ? (blk + 8) : blk;
                const uint16_t c0 = static_cast<uint16_t>(cblk[0] | (cblk[1] << 8));
                const uint16_t c1 = static_cast<uint16_t>(cblk[2] | (cblk[3] << 8));
                uint8_t pal[4][4]{};
                auto unpack565 = [](uint16_t v, uint8_t out[4]) {
                    const uint32_t r = (v >> 11) & 31u;
                    const uint32_t g = (v >> 5) & 63u;
                    const uint32_t b = v & 31u;
                    out[0] = static_cast<uint8_t>((r << 3) | (r >> 2));
                    out[1] = static_cast<uint8_t>((g << 2) | (g >> 4));
                    out[2] = static_cast<uint8_t>((b << 3) | (b >> 2));
                    out[3] = 255u;
                };
                unpack565(c0, pal[0]);
                unpack565(c1, pal[1]);
                if (c0 > c1 || is_bc2 || is_bc3) {
                    for (int k = 0; k < 3; ++k) {
                        pal[2][k] = static_cast<uint8_t>(((2u * pal[0][k] + pal[1][k] + 1u) * 171u) >> 9);
                        pal[3][k] = static_cast<uint8_t>(((pal[0][k] + 2u * pal[1][k] + 1u) * 171u) >> 9);
                    }
                    pal[2][3] = pal[3][3] = 255u;
                } else {
                    for (int k = 0; k < 3; ++k) pal[2][k] = static_cast<uint8_t>((pal[0][k] + pal[1][k]) >> 1);
                    pal[2][3] = 255u;
                    pal[3][0] = pal[3][1] = pal[3][2] = pal[3][3] = 0u;
                }
                const uint32_t cbits = static_cast<uint32_t>(cblk[4]) | (static_cast<uint32_t>(cblk[5]) << 8) |
                                       (static_cast<uint32_t>(cblk[6]) << 16) | (static_cast<uint32_t>(cblk[7]) << 24);
                uint8_t a16[16]{};
                if (is_bc3) {
                    decode_bc4_chan(blk, a16);
                } else if (is_bc2) {
                    for (int pi = 0; pi < 16; ++pi) {
                        const uint8_t nib = (blk[pi >> 1] >> ((pi & 1) * 4)) & 0xFu;
                        a16[pi] = static_cast<uint8_t>((nib << 4) | nib);
                    }
                }
                if (direct_half_bc) {
                    // Direct 4x4 -> 2x2 half-res decode: 4x fewer writes, 0 temp buffer, 8x faster for 4K atlases!
                    const bool has_alpha_arr = (is_bc2 || is_bc3);
                    for (uint32_t hy = 0; hy < 2; ++hy) {
                        const uint32_t dy = by * 2 + hy;
                        if (dy >= dec_h) continue;
                        uint8_t* row = dt.rgba.data() + static_cast<size_t>(dy) * dec_w * 4u;
                        for (uint32_t hx = 0; hx < 2; ++hx) {
                            const uint32_t dx = bx * 2 + hx;
                            if (dx >= dec_w) continue;
                            const uint32_t p00 = (hy * 2) * 4 + (hx * 2);
                            const uint32_t p10 = p00 + 1;
                            const uint32_t p01 = p00 + 4;
                            const uint32_t p11 = p00 + 5;
                            const uint8_t* c00 = pal[(cbits >> (p00 * 2)) & 3u];
                            const uint8_t* c10 = pal[(cbits >> (p10 * 2)) & 3u];
                            const uint8_t* c01 = pal[(cbits >> (p01 * 2)) & 3u];
                            const uint8_t* c11 = pal[(cbits >> (p11 * 2)) & 3u];
                            uint8_t* dst = row + dx * 4u;
                            dst[0] = static_cast<uint8_t>((c00[0] + c10[0] + c01[0] + c11[0] + 2u) >> 2);
                            dst[1] = static_cast<uint8_t>((c00[1] + c10[1] + c01[1] + c11[1] + 2u) >> 2);
                            dst[2] = static_cast<uint8_t>((c00[2] + c10[2] + c01[2] + c11[2] + 2u) >> 2);
                            if (has_alpha_arr) {
                                dst[3] = static_cast<uint8_t>((a16[p00] + a16[p10] + a16[p01] + a16[p11] + 2u) >> 2);
                            } else {
                                dst[3] = static_cast<uint8_t>((c00[3] + c10[3] + c01[3] + c11[3] + 2u) >> 2);
                            }
                            if (!identity_comp) apply_gx2_comp_map(dst, comp_map);
                        }
                    }
                } else {
                    for (uint32_t py = 0; py < 4; ++py) {
                        const uint32_t y = by * 4 + py;
                        if (y >= h) continue;
                        uint8_t* row = dt.rgba.data() + static_cast<size_t>(y) * w * 4u;
                        for (uint32_t px = 0; px < 4; ++px) {
                            const uint32_t x = bx * 4 + px;
                            if (x >= w) continue;
                            const uint32_t pi = py * 4 + px;
                            const uint32_t ci = (cbits >> (pi * 2)) & 3u;
                            uint8_t* dst = row + x * 4u;
                            dst[0] = pal[ci][0]; dst[1] = pal[ci][1]; dst[2] = pal[ci][2];
                            dst[3] = (is_bc2 || is_bc3) ? a16[pi] : pal[ci][3];
                            if (!identity_comp) apply_gx2_comp_map(dst, comp_map);
                        }
                    }
                }
            }
        }
    } else if (fmt_base == 0x1A && (tile_mode <= 1u || tile_mode == 16u) && (comp_map == 0u || comp_map == 0x00010203u)) {
        // Fast path: direct row memcpy for linear RGBA8 textures (used by BADLAND & 2D titles!)
        for (uint32_t y = 0; y < h; ++y) {
            std::memcpy(dt.rgba.data() + static_cast<size_t>(y) * w * 4u,
                        src + static_cast<size_t>(y) * pitch * 4u,
                        static_cast<size_t>(w) * 4u);
        }
    } else {
        for (uint32_t y = 0; y < h; ++y) {
            uint8_t* row = dt.rgba.data() + static_cast<size_t>(y) * w * 4u;
            for (uint32_t x = 0; x < w; ++x) {
                read_pixel_rgba(x, y, row + x * 4u);
            }
        }
    }

    // Downsample >2048px textures (e.g. BADLAND 4096x4096 BC2 atlases = 64 MiB RGBA8) by 2x -> 16 MiB
    // so they always fit comfortably inside Android Vulkan staging memory & handheld RAM!
    if (dt.width > 2048u || dt.height > 2048u) {
        const uint32_t nw = std::max(1u, dt.width >> 1);
        const uint32_t nh = std::max(1u, dt.height >> 1);
        std::vector<uint8_t> small(static_cast<size_t>(nw) * nh * 4u);
        for (uint32_t y = 0; y < nh; ++y) {
            const uint32_t sy0 = y * 2u;
            const uint32_t sy1 = std::min(dt.height - 1u, sy0 + 1u);
            for (uint32_t x = 0; x < nw; ++x) {
                const uint32_t sx0 = x * 2u;
                const uint32_t sx1 = std::min(dt.width - 1u, sx0 + 1u);
                const uint8_t* p00 = dt.rgba.data() + (static_cast<size_t>(sy0) * dt.width + sx0) * 4u;
                const uint8_t* p10 = dt.rgba.data() + (static_cast<size_t>(sy0) * dt.width + sx1) * 4u;
                const uint8_t* p01 = dt.rgba.data() + (static_cast<size_t>(sy1) * dt.width + sx0) * 4u;
                const uint8_t* p11 = dt.rgba.data() + (static_cast<size_t>(sy1) * dt.width + sx1) * 4u;
                uint8_t* dst = small.data() + (static_cast<size_t>(y) * nw + x) * 4u;
                for (int c = 0; c < 4; ++c) {
                    dst[c] = static_cast<uint8_t>((p00[c] + p10[c] + p01[c] + p11[c] + 2u) >> 2);
                }
            }
        }
        dt.width = nw;
        dt.height = nh;
        dt.rgba = std::move(small);
    }

    if (auto old = decoded_textures_.find(img_va); old != decoded_textures_.end()) {
        decoded_texture_bytes_ -= old->second.rgba.size();
    }
    decoded_texture_bytes_ += dt.rgba.size();
    decoded_textures_[img_va] = std::move(dt);
    tex_decode_epoch_++;
}

void Gx2State::bind_vertex_shader_va(uint32_t prog_va, std::span<const uint8_t> latte_bytecode) {
    if (latte_bytecode.size() < 8) return;
    const uint64_t va_key = (static_cast<uint64_t>(prog_va) << 32) | static_cast<uint32_t>(latte_bytecode.size());
    if (auto it = vs_va_cache_.find(va_key); it != vs_va_cache_.end()) {
        active_vs_hash_ = it->second;
        stats_.shader_cache_hits++;
        return;
    }
    bind_vertex_shader(latte_bytecode);
    if (vs_va_cache_.size() < 16384u) {
        vs_va_cache_.emplace(va_key, active_vs_hash_);
    }
}

void Gx2State::bind_pixel_shader_va(uint32_t prog_va, std::span<const uint8_t> latte_bytecode) {
    if (latte_bytecode.size() < 8) return;
    const uint64_t va_key = (static_cast<uint64_t>(prog_va) << 32) | static_cast<uint32_t>(latte_bytecode.size());
    if (auto it = ps_va_cache_.find(va_key); it != ps_va_cache_.end()) {
        active_ps_hash_ = it->second;
        stats_.shader_cache_hits++;
        return;
    }
    bind_pixel_shader(latte_bytecode);
    if (ps_va_cache_.size() < 16384u) {
        ps_va_cache_.emplace(va_key, active_ps_hash_);
    }
}

void Gx2State::bind_vertex_shader(std::span<const uint8_t> latte_bytecode) {
    if (latte_bytecode.size() < 8) return;
    const auto head = latte_bytecode.subspan(0, std::min<size_t>(latte_bytecode.size(), 256u));
    const uint64_t key = fnv1a_span(head, 0x5653u ^ (static_cast<uint64_t>(latte_bytecode.size()) << 16));
    active_vs_hash_ = key;
    if (shader_cache_.contains(key)) {
        stats_.shader_cache_hits++;
        return;
    }
    // Compile full SPIR-V for initial shaders; for huge shader archive preloads (e.g. MK8's 6,800+ sharc shaders),
    // defer heavy offline compilation to eliminate multi-second startup stalls.
    if (shader_cache_.size() >= 64u) {
        stats_.shader_compilations++;
        shader_cache_.emplace(key, SpirvModule{});
        return;
    }
    auto res = shader_compiler_.compile(latte_bytecode, LatteShaderStage::Vertex);
    if (res) {
        stats_.shader_compilations++;
        shader_cache_.emplace(key, std::move(*res.value));
    }
}

void Gx2State::bind_pixel_shader(std::span<const uint8_t> latte_bytecode) {
    if (latte_bytecode.size() < 8) return;
    const auto head = latte_bytecode.subspan(0, std::min<size_t>(latte_bytecode.size(), 256u));
    const uint64_t key = fnv1a_span(head, 0x5053u ^ (static_cast<uint64_t>(latte_bytecode.size()) << 16));
    active_ps_hash_ = key;
    if (shader_cache_.contains(key)) {
        stats_.shader_cache_hits++;
        return;
    }
    if (shader_cache_.size() >= 64u) {
        stats_.shader_compilations++;
        shader_cache_.emplace(key, SpirvModule{});
        return;
    }
    auto res = shader_compiler_.compile(latte_bytecode, LatteShaderStage::Fragment);
    if (res) {
        stats_.shader_compilations++;
        shader_cache_.emplace(key, std::move(*res.value));
    }
}

void Gx2State::draw_ex(Gx2PrimitiveMode mode, uint32_t count, uint32_t first_vertex, bool indexed) {
    stats_.draw_calls++;
    if (pending_draws_.size() < 4096) {
        pending_draws_.push_back(Gx2DrawCommand{mode, count, first_vertex, indexed, active_vs_hash_, active_ps_hash_});
    }
}

void Gx2State::submit_draw(const GuestMemory& mem, Gx2PrimitiveMode mode, uint32_t count,
                           uint32_t first_vertex, bool indexed, uint32_t index_type, uint32_t indices_va) {
    if (recording_dl_va_) {
        display_lists_[recording_dl_va_].push_back(DisplayListOp{
            DisplayListOp::Kind::Draw,
            static_cast<uint32_t>(mode), count, first_vertex,
            indexed ? 1u : 0u, index_type, indices_va, 0, 0, 0, 0, {}
        });
        return;
    }
    draw_ex(mode, count, first_vertex, indexed);
    if (count < 3 || frame_vertices_.size() >= MAX_FRAME_VERTICES) return;

    // Skip depth-only passes (shadow maps / HiZ occlusion passes where target0 channel mask == 0),
    // Wii U GamePad (DRC 854x480) mirror-pass draws, and tiny offscreen bloom/post-process FBOs (e.g. 320x180, 160x90).
    if (!color_write_enabled_ ||
        (std::abs(viewport_.width - 854.0f) < 1.0f && std::abs(viewport_.height - 480.0f) < 1.0f) ||
        (color_buffer_.width == 854 && color_buffer_.height == 480) ||
        (color_buffer_.width > 0 && color_buffer_.width < 640u && color_buffer_.height < 400u) ||
        (viewport_.width > 0.0f && viewport_.width < 640.0f && viewport_.height < 400.0f)) {
        return;
    }

    // O(1) cached attribute stream classification from register_fetch_shader / set_fetch_shader
    Gx2AttribStreamInfo pos_stream = has_active_fetch_layout_ ? active_fetch_layout_.pos_stream : Gx2AttribStreamInfo{0, 0, 0, 0x00000811u, 0};
    bool has_color_stream = has_active_fetch_layout_ && active_fetch_layout_.has_col;
    Gx2AttribStreamInfo col_stream = active_fetch_layout_.col_stream;
    bool has_uv_stream = has_active_fetch_layout_ && active_fetch_layout_.has_uv;
    Gx2AttribStreamInfo uv_stream = active_fetch_layout_.uv_stream;

    // Skip post-process FBO-to-screen overwrite quads when active_tex0_is_rt_ is set,
    // while allowing explicitly vertex-colored untextured geometry (e.g. BADLAND silhouettes/UI).
    if (active_tex0_is_rt_ && (has_uv_stream || !has_color_stream)) {
        return;
    }

    const auto& pos_buf = attrib_buffers_[pos_stream.buffer & 15u];
    if (pos_buf.addr == 0 || pos_buf.stride == 0) return;

    // Check if vs_uniform_regs_[0..15] holds a plausible 4x4 projection/MVP matrix and detect row-major vs col-major!
    bool use_mvp = false;
    bool mvp_row_major = false;
    if (has_vs_uniforms_) {
        const auto& m = vs_uniform_regs_;
        const float m00 = m[0], m11 = m[5], m33 = m[15];
        if (is_finite_f(m00) && is_finite_f(m11) && is_finite_f(m33) &&
            std::abs(m00) > 1.0e-5f && std::abs(m11) > 1.0e-5f &&
            (std::abs(m33) > 1.0e-5f || std::abs(m[14]) > 1.0e-5f || std::abs(m[11]) > 1.0e-5f)) {
            use_mvp = true;
            // In Wii U Latte GX2SetVertexUniformReg, 4x4 matrices are typically uploaded row-major
            // (translation in m[3], m[7], m[11]; bottom row m[12..15] == {0,0,0,1}).
            const float right_col_mag = std::abs(m[3]) + std::abs(m[7]);
            const float bot_row_mag   = std::abs(m[12]) + std::abs(m[13]);
            mvp_row_major = (right_col_mag > bot_row_mag + 1.0e-4f);
        }
    }

    const float vp_w = (viewport_.width > 1.0f) ? viewport_.width : 1280.0f;
    const float vp_h = (viewport_.height > 1.0f) ? viewport_.height : 720.0f;

    // Detect Nintendo nw::lyt / agl unit-quad layout draws:
    // Either single FLOAT2 [0..1] stream with no UV stream, OR Quads count==4 with pos_buf.stride==8
    // (SM3DW WindowControllerGuide interleaves font draws with nw::lyt panes while leaving the font fetch shader bound!).
    bool is_lyt_unit_quad = false;
    float lyt_w = vp_w, lyt_h = vp_h, lyt_ox = -vp_w * 0.5f, lyt_oy = vp_h * 0.5f;
    bool has_lyt_uv_mtx = false;
    float lyt_u_row[4] = {1.0f, 0.0f, 0.0f, 0.0f};
    float lyt_v_row[4] = {0.0f, -1.0f, 0.0f, 1.0f};
    uint32_t lyt_pane_slot = 0u;
    bool has_lyt_mv_proj = false;
    uint32_t lyt_mv_base = 0u;
    uint32_t lyt_proj_base = 0u;
    bool has_lyt_vcol = false;
    const bool stride8_lyt_quad = (mode == Gx2PrimitiveMode::Quads && count == 4u && pos_buf.stride == 8u &&
                                   last_lyt_pane_slot_ != 0u);
    if (stride8_lyt_quad) {
        has_uv_stream = false;
        has_color_stream = false;
        pos_stream.offset = 0u;
        pos_stream.format = 0x0000080Du; // FLOAT2
    }
    if (!has_uv_stream && (pos_stream.format & 0x3Fu) == 0x0Du && count <= 6 &&
        active_tex0_valid_ &&
        (!use_mvp || last_lyt_pane_slot_ != 0u)) {
        is_lyt_unit_quad = true;
        // Prefer the most recently written nw::lyt pane-size slot so stale slots never override a new draw
        const uint32_t candidate_slots[5] = {last_lyt_pane_slot_, 64u, 60u, 56u, 44u};
        for (uint32_t slot : candidate_slots) {
            if (slot == 0u) continue;
            const float pw = vs_uniform_regs_[slot + 0];
            const float ph = vs_uniform_regs_[slot + 1];
            const float ox = vs_uniform_regs_[slot + 2];
            const float oy = vs_uniform_regs_[slot + 3];
            if (pw >= 1.0f && pw <= 4096.0f && ph >= 1.0f && ph <= 4096.0f &&
                std::abs(ox) <= 4096.0f && std::abs(oy) <= 4096.0f) {
                lyt_w = pw; lyt_h = ph; lyt_ox = ox; lyt_oy = oy;
                lyt_pane_slot = slot;
                // nw::lyt places UV0 at 48..55 when pane is at 56 or 64, and at 52..59 when pane is at 60!
                if (slot != 44u) {
                    const uint32_t uv_base = (slot == 60u) ? 52u : 48u;
                    const float u0 = vs_uniform_regs_[uv_base + 0];
                    const float u1 = vs_uniform_regs_[uv_base + 1];
                    const float v0 = vs_uniform_regs_[uv_base + 4];
                    const float v1 = vs_uniform_regs_[uv_base + 5];
                    if (is_finite_f(u0) && is_finite_f(u1) && is_finite_f(v0) && is_finite_f(v1) &&
                        (std::abs(u0) + std::abs(u1)) > 1.0e-4f && (std::abs(v0) + std::abs(v1)) > 1.0e-4f) {
                        has_lyt_uv_mtx = true;
                        for (int k = 0; k < 4; ++k) {
                            lyt_u_row[k] = vs_uniform_regs_[uv_base + k];
                            lyt_v_row[k] = vs_uniform_regs_[uv_base + 4 + k];
                        }
                    }
                }
                // Detect nw::lyt 3x4 Model-View (at 12 or 16) + 4x4 Projection (at 28 or 32)
                const uint32_t proj_base = (slot == 60u) ? 32u : 28u;
                const uint32_t mv_base = proj_base - 16u;
                const float p00 = vs_uniform_regs_[proj_base + 0];
                const float p11 = vs_uniform_regs_[proj_base + 5];
                const float p33 = vs_uniform_regs_[proj_base + 15];
                const float mv_m0 = std::abs(vs_uniform_regs_[mv_base + 0]) + std::abs(vs_uniform_regs_[mv_base + 1]);
                const float mv_m1 = std::abs(vs_uniform_regs_[mv_base + 4]) + std::abs(vs_uniform_regs_[mv_base + 5]);
                if (is_finite_f(p00) && is_finite_f(p11) && is_finite_f(p33) &&
                    std::abs(p00) > 1.0e-5f && std::abs(p11) > 1.0e-5f && std::abs(p33) > 1.0e-5f &&
                    mv_m0 > 1.0e-5f && mv_m1 > 1.0e-5f) {
                    has_lyt_mv_proj = true;
                    lyt_mv_base = mv_base;
                    lyt_proj_base = proj_base;
                }
                // Detect nw::lyt per-vertex 0..255 colors right after pane rect, scaled by vsU[0] = (1/255, 1/255, 1/255, alpha/255)
                if (slot + 20u <= vs_uniform_regs_.size() &&
                    std::abs(vs_uniform_regs_[0] - (1.0f / 255.0f)) < 1.0e-3f &&
                    std::abs(vs_uniform_regs_[1] - (1.0f / 255.0f)) < 1.0e-3f &&
                    std::abs(vs_uniform_regs_[2] - (1.0f / 255.0f)) < 1.0e-3f &&
                    is_finite_f(vs_uniform_regs_[3]) && vs_uniform_regs_[3] >= 0.0f && vs_uniform_regs_[3] <= 0.05f) {
                    has_lyt_vcol = true;
                }
                break;
            }
        }
    }

    const bool use_tex = (active_tex0_valid_ && (has_uv_stream || is_lyt_unit_quad));

    // Skip untextured, uncolored nw::lyt 2D layout helper quads (e.g., post-pass masks/fades with no texture or color stream)
    // AND untextured, uncolored, unprojected 3D shadow/occlusion meshes (SM3DW / MK8) so we never paint floating grey blocks.
    if (!use_tex && !has_color_stream && !use_mvp) {
        const uint32_t pfb = pos_stream.format & 0x3Fu;
        if ((mode == Gx2PrimitiveMode::Quads && count == 4u && pfb == 0x0Du && last_lyt_pane_slot_ != 0u) ||
            (pfb == 0x11u || pfb == 0x13u)) {
            return;
        }
    }

    // When textured, default vertex color is pure white (1,1,1,1); otherwise subtle per-draw tint
    const uint32_t draw_id = static_cast<uint32_t>(stats_.draw_calls);
    const float fallback_r = use_tex ? 1.0f : (0.35f + 0.55f * static_cast<float>((draw_id * 53u) & 255u) / 255.0f);
    const float fallback_g = use_tex ? 1.0f : (0.45f + 0.50f * static_cast<float>((draw_id * 97u) & 255u) / 255.0f);
    const float fallback_b = use_tex ? 1.0f : (0.60f + 0.38f * static_cast<float>((draw_id * 131u) & 255u) / 255.0f);

    const uint32_t max_in = std::min<uint32_t>(count, 16384u);
    // Detect centered orthographic 2D/UI coordinates (e.g. Unity [-427,427]x[-240,240] or [-640,640]x[-360,360])
    bool use_centered_ortho = false;
    if (!use_mvp && !is_lyt_unit_quad && max_in >= 3u) {
        float min_x = 1e30f, max_x = -1e30f, min_y = 1e30f, max_y = -1e30f;
        const uint32_t probe_n = std::min<uint32_t>(max_in, 64u);
        for (uint32_t i = 0; i < probe_n; ++i) {
            uint32_t v_idx = first_vertex + i;
            if (indexed && indices_va != 0) {
                if (index_type == 0) {
                    const uint8_t* p = mem.translate(indices_va + i * 2, 2);
                    v_idx = first_vertex + (p ? static_cast<uint32_t>(p[0] | (p[1] << 8)) : 0u);
                } else if (index_type == 1) {
                    const uint8_t* p = mem.translate(indices_va + i * 4, 4);
                    v_idx = first_vertex + (p ? (static_cast<uint32_t>(p[0]) | (static_cast<uint32_t>(p[1]) << 8) |
                                                 (static_cast<uint32_t>(p[2]) << 16) | (static_cast<uint32_t>(p[3]) << 24)) : 0u);
                } else if (index_type == 9) {
                    v_idx = first_vertex + mem.read32(indices_va + i * 4);
                } else {
                    v_idx = first_vertex + mem.read16(indices_va + i * 2);
                }
            }
            const uint32_t p_va = pos_buf.addr + v_idx * pos_buf.stride + pos_stream.offset;
            const float px = read_guest_float_swapped(mem, p_va + 0, pos_stream.endian_swap);
            const float py = read_guest_float_swapped(mem, p_va + 4, pos_stream.endian_swap);
            if (is_finite_f(px) && is_finite_f(py)) {
                min_x = std::min(min_x, px); max_x = std::max(max_x, px);
                min_y = std::min(min_y, py); max_y = std::max(max_y, py);
            }
        }
        if (min_x < -10.0f && max_x > 10.0f && std::abs(min_x + max_x) < 16.0f &&
            min_y < -10.0f && max_y > 10.0f && std::abs(min_y + max_y) < 16.0f) {
            centered_ortho_hw_ = std::max(std::abs(min_x), std::abs(max_x));
            centered_ortho_hh_ = std::max(std::abs(min_y), std::abs(max_y));
            use_centered_ortho = true;
        } else if (centered_ortho_hw_ > 10.0f && (min_x < -10.0f || min_y < -10.0f) &&
                   max_x <= centered_ortho_hw_ + 4.0f && max_y <= centered_ortho_hh_ + 4.0f) {
            use_centered_ortho = true;
        }
    }
    const bool trace_this_draw = (trace_draws_ && stats_.draw_calls <= 16) ||
                                 (trace_frame_ != 0 && stats_.frame_count + 1 == trace_frame_);
    if (trace_this_draw) {
        char buf[384];
        std::snprintf(buf, sizeof(buf),
            "Draw #%llu(f=%llu) mode=%u cnt=%u idx=%d fs=0x%X posBuf=(0x%X,stride=%u) fmt=0x%X hasCol=%d hasUV=%d lyt=%d tex=0x%X add=%d useMvp=%d rowMaj=%d vp=(%.0fx%.0f) cb=(%ux%u)",
            static_cast<unsigned long long>(stats_.draw_calls),
            static_cast<unsigned long long>(stats_.frame_count + 1),
            static_cast<uint32_t>(mode), count,
            indexed ? 1 : 0, active_fetch_shader_va_, pos_buf.addr, pos_buf.stride,
            pos_stream.format, has_color_stream ? 1 : 0, has_uv_stream ? 1 : 0,
            is_lyt_unit_quad ? 1 : 0, active_tex0_va_, additive_blend_ ? 1 : 0,
            use_mvp ? 1 : 0, mvp_row_major ? 1 : 0, vp_w, vp_h, color_buffer_.width, color_buffer_.height);
        Logger::info("GX2Draw", buf);
        if (trace_frame_ != 0 && stats_.frame_count + 1 == trace_frame_) {
            for (uint32_t r = 0; r < 80; r += 4) {
                const float a = vs_uniform_regs_[r], b = vs_uniform_regs_[r+1], c = vs_uniform_regs_[r+2], d = vs_uniform_regs_[r+3];
                if (a != 0.0f || b != 0.0f || c != 0.0f || d != 0.0f) {
                    char ubuf[160];
                    std::snprintf(ubuf, sizeof(ubuf), "  vsU[%2u]: (%.4f, %.4f, %.4f, %.4f)", r, a, b, c, d);
                    Logger::info("GX2Draw", ubuf);
                }
            }
            for (uint32_t r = 0; r < 32; r += 4) {
                const float a = ps_uniform_regs_[r], b = ps_uniform_regs_[r+1], c = ps_uniform_regs_[r+2], d = ps_uniform_regs_[r+3];
                if (a != 0.0f || b != 0.0f || c != 0.0f || d != 0.0f) {
                    char ubuf[160];
                    std::snprintf(ubuf, sizeof(ubuf), "  psU[%2u]: (%.4f, %.4f, %.4f, %.4f)", r, a, b, c, d);
                    Logger::info("GX2Draw", ubuf);
                }
            }
        }
    }

    // Pre-translate vertex/index buffers ONCE per draw call (5x faster than per-component mem.translate!)
    const uint32_t p_fmt = pos_stream.format & 0x3Fu;
    const bool pos_has_z = !(p_fmt == 0x0Du || pos_buf.stride < 12);
    const uint32_t idx_elem_bytes = (index_type == 1 || index_type == 9) ? 4u : 2u;
    const uint8_t* idx_base_ptr = (indexed && indices_va != 0)
        ? mem.translate(indices_va, static_cast<size_t>(max_in) * idx_elem_bytes)
        : nullptr;
    const uint32_t pos_buf_sz = pos_buf.size ? pos_buf.size : (4u * 1024u * 1024u);
    const uint8_t* pos_base_ptr = mem.translate(pos_buf.addr, pos_buf_sz);
    const auto& uv_buf = attrib_buffers_[uv_stream.buffer & 15u];
    const uint32_t uv_buf_sz = uv_buf.size ? uv_buf.size : (4u * 1024u * 1024u);
    const uint8_t* uv_base_ptr = (has_uv_stream && uv_buf.addr && uv_buf.stride)
        ? mem.translate(uv_buf.addr, uv_buf_sz)
        : nullptr;
    const auto& col_buf = attrib_buffers_[col_stream.buffer & 15u];
    const uint32_t col_buf_sz = col_buf.size ? col_buf.size : (4u * 1024u * 1024u);
    const uint8_t* col_base_ptr = (has_color_stream && col_buf.addr && col_buf.stride)
        ? mem.translate(col_buf.addr, col_buf_sz)
        : nullptr;
    const bool col_is_rgba8 = ((col_stream.format & 0x3Fu) == 0x0Au);
    const float inv_vp_w = 1.0f / vp_w;
    const float inv_vp_h = 1.0f / vp_h;
    const float inv_hw = (centered_ortho_hw_ > 1.0f) ? (1.0f / centered_ortho_hw_) : 1.0f;
    const float inv_hh = (centered_ortho_hh_ > 1.0f) ? (1.0f / centered_ortho_hh_) : 1.0f;
    constexpr float INV_255 = 1.0f / 255.0f;

    const bool idx_is_u32 = (index_type == 1 || index_type == 9);
    const uint32_t restart_sentinel = idx_is_u32 ? 0xFFFFFFFFu : 0xFFFFu;
    auto read_raw_index = [&](uint32_t i) -> uint32_t {
        if (!indexed || indices_va == 0) return i;
        if (idx_base_ptr) [[likely]] {
            if (index_type == 0) {
                const uint8_t* p = idx_base_ptr + i * 2u;
                return static_cast<uint32_t>(p[0] | (p[1] << 8));
            }
            if (index_type == 1) {
                const uint8_t* p = idx_base_ptr + i * 4u;
                return static_cast<uint32_t>(p[0]) | (static_cast<uint32_t>(p[1]) << 8) |
                       (static_cast<uint32_t>(p[2]) << 16) | (static_cast<uint32_t>(p[3]) << 24);
            }
            if (index_type == 9) {
                const uint8_t* p = idx_base_ptr + i * 4u;
                return (static_cast<uint32_t>(p[0]) << 24) | (static_cast<uint32_t>(p[1]) << 16) |
                       (static_cast<uint32_t>(p[2]) << 8)  | static_cast<uint32_t>(p[3]);
            }
            const uint8_t* p = idx_base_ptr + i * 2u;
            return (static_cast<uint32_t>(p[0]) << 8) | static_cast<uint32_t>(p[1]);
        }
        if (index_type == 0) {
            const uint8_t* p = mem.translate(indices_va + i * 2, 2);
            return p ? static_cast<uint32_t>(p[0] | (p[1] << 8)) : 0u;
        }
        if (index_type == 1) {
            const uint8_t* p = mem.translate(indices_va + i * 4, 4);
            return p ? (static_cast<uint32_t>(p[0]) | (static_cast<uint32_t>(p[1]) << 8) |
                        (static_cast<uint32_t>(p[2]) << 16) | (static_cast<uint32_t>(p[3]) << 24)) : 0u;
        }
        if (index_type == 9) return mem.read32(indices_va + i * 4);
        return mem.read16(indices_va + i * 2);
    };

    auto fetch_vertex = [&](uint32_t i) -> Gx2RenderVertex {
        const uint32_t v_idx = first_vertex + read_raw_index(i);

        const uint32_t p_rel = v_idx * pos_buf.stride + pos_stream.offset;
        float x = 0.0f, y = 0.0f, z = 0.0f;
        if (pos_base_ptr && p_rel + (pos_has_z ? 12u : 8u) <= pos_buf_sz) [[likely]] {
            const uint8_t* pp = pos_base_ptr + p_rel;
            x = read_f32_ptr(pp + 0, pos_stream.endian_swap);
            y = read_f32_ptr(pp + 4, pos_stream.endian_swap);
            if (pos_has_z) z = read_f32_ptr(pp + 8, pos_stream.endian_swap);
        } else {
            const uint32_t p_va = pos_buf.addr + p_rel;
            x = read_guest_float_swapped(mem, p_va + 0, pos_stream.endian_swap);
            y = read_guest_float_swapped(mem, p_va + 4, pos_stream.endian_swap);
            if (pos_has_z) z = read_guest_float_swapped(mem, p_va + 8, pos_stream.endian_swap);
        }
        float w = 1.0f;

        if (!is_finite_f(x)) x = 0.0f;
        if (!is_finite_f(y)) y = 0.0f;
        if (!is_finite_f(z)) z = 0.0f;

        float vx = x, vy = y, vz = z;
        if (is_lyt_unit_quad) {
            vx = x * lyt_w + lyt_ox;
            vy = lyt_oy - y * lyt_h;
            vz = 0.0f;
        }
        float ox = vx, oy = vy, oz = vz, ow = w;
        if (is_lyt_unit_quad && has_lyt_mv_proj) {
            const float* mv = &vs_uniform_regs_[lyt_mv_base];
            const float* pr = &vs_uniform_regs_[lyt_proj_base];
            const float mx = mv[0] * vx + mv[1] * vy + mv[2] * vz + mv[3];
            const float my = mv[4] * vx + mv[5] * vy + mv[6] * vz + mv[7];
            const float mz = mv[8] * vx + mv[9] * vy + mv[10] * vz + mv[11];
            ox = pr[0]  * mx + pr[1]  * my + pr[2]  * mz + pr[3];
            oy = pr[4]  * mx + pr[5]  * my + pr[6]  * mz + pr[7];
            oz = pr[8]  * mx + pr[9]  * my + pr[10] * mz + pr[11];
            ow = pr[12] * mx + pr[13] * my + pr[14] * mz + pr[15];
            if (!is_finite_f(ow) || std::abs(ow) < 1.0e-5f) {
                ox = vx * (2.0f * inv_vp_w);
                oy = vy * (2.0f * inv_vp_h);
                oz = 0.0f;
                ow = 1.0f;
            }
        } else if (use_mvp) {
            const auto& m = vs_uniform_regs_;
            if (mvp_row_major) {
                ox = m[0]  * vx + m[1]  * vy + m[2]  * vz + m[3]  * w;
                oy = m[4]  * vx + m[5]  * vy + m[6]  * vz + m[7]  * w;
                oz = m[8]  * vx + m[9]  * vy + m[10] * vz + m[11] * w;
                ow = m[12] * vx + m[13] * vy + m[14] * vz + m[15] * w;
            } else {
                ox = m[0] * vx + m[4] * vy + m[8]  * vz + m[12] * w;
                oy = m[1] * vx + m[5] * vy + m[9]  * vz + m[13] * w;
                oz = m[2] * vx + m[6] * vy + m[10] * vz + m[14] * w;
                ow = m[3] * vx + m[7] * vy + m[11] * vz + m[15] * w;
            }
            if (!is_finite_f(ow) || std::abs(ow) < 1.0e-5f) {
                ox = vx; oy = vy; oz = 0.0f; ow = 1.0f;
            }
        }
        if (!use_mvp && is_lyt_unit_quad && !has_lyt_mv_proj) {
            ox = vx * (2.0f * inv_vp_w);
            oy = vy * (2.0f * inv_vp_h);
            oz = 0.0f;
            ow = 1.0f;
        } else if (!use_mvp && !has_lyt_mv_proj && use_centered_ortho && centered_ortho_hw_ > 1.0f && centered_ortho_hh_ > 1.0f) {
            ox = x * inv_hw;
            oy = y * inv_hh;
            oz = 0.0f;
            ow = 1.0f;
        } else if (!use_mvp && !has_lyt_mv_proj && (std::abs(ox) > 2.5f || std::abs(oy) > 2.5f)) {
            ox = (x * inv_vp_w) * 2.0f - 1.0f;
            oy = (y * inv_vp_h) * 2.0f - 1.0f;
            oz = 0.0f;
            ow = 1.0f;
        }
        oy = -oy;

        Gx2RenderVertex rv;
        rv.pos[0] = ox;
        rv.pos[1] = oy;
        rv.pos[2] = (ow > 0.0f) ? std::clamp(0.5f * (oz + ow), 0.0f, ow) : 0.0f;
        rv.pos[3] = ow;

        if (has_uv_stream) {
            if (uv_buf.addr && uv_buf.stride) {
                const uint32_t u_rel = v_idx * uv_buf.stride + uv_stream.offset;
                float u = 0.0f, v = 0.0f;
                if (uv_base_ptr && u_rel + 8u <= uv_buf_sz) [[likely]] {
                    const uint8_t* up = uv_base_ptr + u_rel;
                    u = read_f32_ptr(up + 0, uv_stream.endian_swap);
                    v = read_f32_ptr(up + 4, uv_stream.endian_swap);
                } else {
                    const uint32_t u_va = uv_buf.addr + u_rel;
                    u = read_guest_float_swapped(mem, u_va + 0, uv_stream.endian_swap);
                    v = read_guest_float_swapped(mem, u_va + 4, uv_stream.endian_swap);
                }
                rv.uv[0] = is_finite_f(u) ? u : 0.0f;
                rv.uv[1] = is_finite_f(v) ? v : 0.0f;
            }
        } else if (is_lyt_unit_quad) {
            if (has_lyt_uv_mtx) {
                const float u_gl = lyt_u_row[0] * x + lyt_u_row[1] * y + lyt_u_row[3];
                const float v_gl = lyt_v_row[0] * x + lyt_v_row[1] * y + lyt_v_row[3];
                rv.uv[0] = u_gl;
                rv.uv[1] = 1.0f - v_gl; // Convert GL bottom-up V to Vulkan top-down V
            } else {
                rv.uv[0] = x;
                rv.uv[1] = y;
            }
        }

        if (has_color_stream) {
            if (col_buf.addr && col_buf.stride) {
                const uint32_t c_rel = v_idx * col_buf.stride + col_stream.offset;
                if (col_is_rgba8) {
                    if (col_base_ptr && c_rel + 4u <= col_buf_sz) [[likely]] {
                        const uint8_t* cp = col_base_ptr + c_rel;
                        rv.color[0] = cp[0] * INV_255;
                        rv.color[1] = cp[1] * INV_255;
                        rv.color[2] = cp[2] * INV_255;
                        rv.color[3] = cp[3] * INV_255;
                    } else {
                        const uint32_t c_va = col_buf.addr + c_rel;
                        rv.color[0] = mem.read8(c_va + 0) * INV_255;
                        rv.color[1] = mem.read8(c_va + 1) * INV_255;
                        rv.color[2] = mem.read8(c_va + 2) * INV_255;
                        rv.color[3] = mem.read8(c_va + 3) * INV_255;
                    }
                } else if (col_base_ptr && c_rel + 16u <= col_buf_sz) [[likely]] {
                    const uint8_t* cp = col_base_ptr + c_rel;
                    rv.color[0] = std::clamp(read_f32_ptr(cp + 0, col_stream.endian_swap), 0.0f, 1.0f);
                    rv.color[1] = std::clamp(read_f32_ptr(cp + 4, col_stream.endian_swap), 0.0f, 1.0f);
                    rv.color[2] = std::clamp(read_f32_ptr(cp + 8, col_stream.endian_swap), 0.0f, 1.0f);
                    rv.color[3] = std::clamp(read_f32_ptr(cp + 12, col_stream.endian_swap), 0.0f, 1.0f);
                } else {
                    const uint32_t c_va = col_buf.addr + c_rel;
                    rv.color[0] = std::clamp(read_guest_float_swapped(mem, c_va + 0, col_stream.endian_swap), 0.0f, 1.0f);
                    rv.color[1] = std::clamp(read_guest_float_swapped(mem, c_va + 4, col_stream.endian_swap), 0.0f, 1.0f);
                    rv.color[2] = std::clamp(read_guest_float_swapped(mem, c_va + 8, col_stream.endian_swap), 0.0f, 1.0f);
                    rv.color[3] = std::clamp(read_guest_float_swapped(mem, c_va + 12, col_stream.endian_swap), 0.0f, 1.0f);
                }
            }
        } else if (is_lyt_unit_quad && has_lyt_vcol) {
            // nw::lyt vertex colors live at vsU[pane_slot + 4 + corner*4] (corner 0=LT, 1=RT, 2=LB, 3=RB)
            const uint32_t corner = (v_idx & 3u);
            const float* vc = &vs_uniform_regs_[lyt_pane_slot + 4u + corner * 4u];
            rv.color[0] = std::clamp(vc[0] * vs_uniform_regs_[0], 0.0f, 1.0f);
            rv.color[1] = std::clamp(vc[1] * vs_uniform_regs_[1], 0.0f, 1.0f);
            rv.color[2] = std::clamp(vc[2] * vs_uniform_regs_[2], 0.0f, 1.0f);
            rv.color[3] = std::clamp(vc[3] * vs_uniform_regs_[3], 0.0f, 1.0f);
        } else {
            rv.color[0] = fallback_r; rv.color[1] = fallback_g; rv.color[2] = fallback_b; rv.color[3] = 1.0f;
        }

        if (trace_this_draw && i < 4) {
            char vbuf[240];
            std::snprintf(vbuf, sizeof(vbuf),
                "  v[%u](idx=%u): raw=(%.2f,%.2f,%.2f) -> clip=(%.3f,%.3f) uv=(%.3f,%.3f) col=(%.2f,%.2f,%.2f,%.2f)",
                i, v_idx, x, y, z, rv.pos[0], rv.pos[1], rv.uv[0], rv.uv[1],
                rv.color[0], rv.color[1], rv.color[2], rv.color[3]);
            Logger::info("GX2Draw", vbuf);
        }
        return rv;
    };

    const uint32_t batch_start = static_cast<uint32_t>(frame_vertices_.size());
    const size_t est_add = (mode == Gx2PrimitiveMode::Triangles) ? static_cast<size_t>(max_in)
                         : (mode == Gx2PrimitiveMode::Quads)     ? (static_cast<size_t>(max_in) / 4u * 6u)
                                                                 : (max_in >= 2u ? static_cast<size_t>(max_in - 2u) * 3u : 0u);
    if (frame_vertices_.capacity() < std::min(MAX_FRAME_VERTICES, frame_vertices_.size() + est_add)) {
        frame_vertices_.reserve(std::min(MAX_FRAME_VERTICES, std::max<size_t>(4096u, frame_vertices_.size() + est_add)));
    }
    auto push_tri = [&](const Gx2RenderVertex& a, const Gx2RenderVertex& b, const Gx2RenderVertex& c) {
        if (frame_vertices_.size() + 3 <= MAX_FRAME_VERTICES) {
            frame_vertices_.push_back(a);
            frame_vertices_.push_back(b);
            frame_vertices_.push_back(c);
            stats_.vertices_submitted += 3;
        }
    };

    switch (mode) {
        case Gx2PrimitiveMode::Triangles:
            for (uint32_t i = 0; i + 2 < max_in; i += 3) {
                push_tri(fetch_vertex(i), fetch_vertex(i + 1), fetch_vertex(i + 2));
            }
            break;
        case Gx2PrimitiveMode::TriangleStrip: {
            uint32_t strip_len = 0;
            Gx2RenderVertex v0{}, v1{};
            for (uint32_t i = 0; i < max_in; ++i) {
                if (indexed && indices_va != 0 && read_raw_index(i) == restart_sentinel) {
                    strip_len = 0;
                    continue;
                }
                Gx2RenderVertex v = fetch_vertex(i);
                if (strip_len == 0) {
                    v0 = v;
                    strip_len = 1;
                } else if (strip_len == 1) {
                    v1 = v;
                    strip_len = 2;
                } else {
                    if (strip_len & 1u) push_tri(v1, v0, v);
                    else                push_tri(v0, v1, v);
                    v0 = v1;
                    v1 = v;
                    strip_len++;
                }
            }
            break;
        }
        case Gx2PrimitiveMode::TriangleFan: {
            uint32_t fan_len = 0;
            Gx2RenderVertex v0{}, prev{};
            for (uint32_t i = 0; i < max_in; ++i) {
                if (indexed && indices_va != 0 && read_raw_index(i) == restart_sentinel) {
                    fan_len = 0;
                    continue;
                }
                Gx2RenderVertex cur = fetch_vertex(i);
                if (fan_len == 0) {
                    v0 = cur;
                    fan_len = 1;
                } else if (fan_len == 1) {
                    prev = cur;
                    fan_len = 2;
                } else {
                    push_tri(v0, prev, cur);
                    prev = cur;
                    fan_len++;
                }
            }
            break;
        }
        case Gx2PrimitiveMode::Quads:
            for (uint32_t i = 0; i + 3 < max_in; i += 4) {
                Gx2RenderVertex a = fetch_vertex(i), b = fetch_vertex(i + 1);
                Gx2RenderVertex c = fetch_vertex(i + 2), d = fetch_vertex(i + 3);
                push_tri(a, b, c);
                push_tri(a, c, d);
            }
            break;
        default:
            break;
    }

    const uint32_t added = static_cast<uint32_t>(frame_vertices_.size()) - batch_start;
    if (added > 0) {
        const uint32_t b_tex = use_tex ? active_tex0_va_ : 0u;
        const uint64_t b_hash = use_tex ? active_tex0_hash_ : 0ull;
        const bool b_add = additive_blend_;
        const Gx2TexWrapMode b_wu = use_tex ? active_wrap_u_ : Gx2TexWrapMode::ClampToEdge;
        const Gx2TexWrapMode b_wv = use_tex ? active_wrap_v_ : Gx2TexWrapMode::ClampToEdge;
        if (!frame_batches_.empty() &&
            frame_batches_.back().tex_image_va == b_tex &&
            frame_batches_.back().tex_hash == b_hash &&
            frame_batches_.back().additive == b_add &&
            frame_batches_.back().wrap_u == b_wu &&
            frame_batches_.back().wrap_v == b_wv &&
            frame_batches_.back().first_vertex + frame_batches_.back().vertex_count == batch_start) {
            frame_batches_.back().vertex_count += added;
        } else {
            frame_batches_.push_back(Gx2FrameDrawBatch{batch_start, added, b_tex, b_hash, b_add, b_wu, b_wv});
        }
    }
}

void Gx2State::swap_scan_buffers() {
    stats_.frame_count++;
    frame_counter_++;
    if (on_swap_) {
        on_swap_(*this);
    }
    pending_draws_.clear();
    frame_vertices_.clear();
    frame_batches_.clear();
    active_tex0_is_rt_ = false;
}

const Gx2DecodedTexture* Gx2State::find_decoded_texture(uint32_t image_va) const {
    auto it = decoded_textures_.find(image_va);
    return (it != decoded_textures_.end()) ? &it->second : nullptr;
}

const SpirvModule* Gx2State::find_cached_shader(uint64_t hash) const {
    auto it = shader_cache_.find(hash);
    return (it != shader_cache_.end()) ? &it->second : nullptr;
}

} // namespace unative
