#include "unative/gx2/gx2_state.hpp"
#include "unative/cafe/memory.hpp"
#include "unative/common/endian.hpp"
#include "unative/common/types.hpp"

#include <algorithm>
#include <cmath>
#include <cstring>

namespace unative {

namespace {
constexpr size_t MAX_FRAME_VERTICES = 65536;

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
    shader_cache_.clear();
    fetch_shaders_.clear();
    active_fetch_shader_va_ = 0;
    vs_uniform_regs_.fill(0.0f);
    ps_uniform_regs_.fill(0.0f);
    has_vs_uniforms_ = false;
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
    if (fetch_va) {
        fetch_shaders_[fetch_va] = std::move(attribs);
    }
}

void Gx2State::set_fetch_shader(uint32_t fetch_va) {
    if (recording_dl_va_) {
        display_lists_[recording_dl_va_].push_back(DisplayListOp{DisplayListOp::Kind::FetchShader, fetch_va, 0, 0, 0, 0, 0, 0, 0, 0, 0, {}});
        return;
    }
    active_fetch_shader_va_ = fetch_va;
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
}

void Gx2State::set_pixel_uniform_reg(uint32_t offset, std::span<const float> values) {
    for (size_t i = 0; i < values.size(); ++i) {
        const size_t idx = offset + i;
        if (idx < ps_uniform_regs_.size()) {
            ps_uniform_regs_[idx] = values[i];
        }
    }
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
        return;
    }
    const uint32_t w = mem.read32(tex_va + 0x04);
    const uint32_t h = mem.read32(tex_va + 0x08);
    const uint32_t fmt = mem.read32(tex_va + 0x14);
    const uint32_t tile_mode = mem.read32(tex_va + 0x1C);
    const uint32_t img_va = mem.read32(tex_va + 0x24);
    const uint32_t pitch = std::max(w, mem.read32(tex_va + 0x3C));

    if (!img_va || w == 0 || h == 0 || w > 4096 || h > 4096) {
        active_tex0_va_ = 0;
        active_tex0_hash_ = 0;
        return;
    }
    // Skip binding our own TV colorbuffer as a texture (used for TV->DRC GamePad mirror blit)
    if (img_va == color_buffer_.image_va || (img_va >= 0xF4000000u && img_va < 0xF6000000u && w == 1280 && h == 720)) {
        active_tex0_va_ = 0;
        active_tex0_hash_ = 0;
        return;
    }

    const uint32_t fmt_base = fmt & 0x3Fu;
    const bool is_bc1 = (fmt_base == 0x31u);
    const bool is_bc3 = (fmt_base == 0x33u);
    uint32_t bpp = 4;
    if (fmt_base == 0x01) bpp = 1;
    else if (fmt_base == 0x07 || fmt_base == 0x08 || fmt_base == 0x0B) bpp = 2;
    else if (fmt_base == 0x1A) bpp = 4;
    else if (is_bc1 || is_bc3) bpp = is_bc1 ? 8u : 16u; // bytes per 4x4 BC block
    else {
        // Unsupported compressed/exotic format for now -> untextured fallback
        active_tex0_va_ = 0;
        active_tex0_hash_ = 0;
        return;
    }

    const uint32_t bw = (is_bc1 || is_bc3) ? ((w + 3u) >> 2) : w;
    const uint32_t bh = (is_bc1 || is_bc3) ? ((h + 3u) >> 2) : h;
    const uint32_t bpitch = (is_bc1 || is_bc3) ? std::max(bw, (pitch + 3u) >> 2) : pitch;
    const size_t src_bytes = static_cast<size_t>(bpitch) * static_cast<size_t>(bh) * bpp;
    const uint8_t* src = mem.translate(img_va, src_bytes);
    if (!src) {
        const size_t min_bytes = (bh > 0)
            ? (static_cast<size_t>(bpitch) * static_cast<size_t>(bh - 1) * bpp + static_cast<size_t>(bw) * bpp)
            : bpp;
        src = mem.translate(img_va, min_bytes);
        if (!src) {
            active_tex0_va_ = 0;
            active_tex0_hash_ = 0;
            return;
        }
    }

    if (trace_draws_ && decoded_textures_.size() < 12) {
        char tbuf[192];
        std::snprintf(tbuf, sizeof(tbuf), "GX2Tex va=0x%X %ux%u pitch=%u fmt=0x%X tile=%u",
                      img_va, w, h, pitch, fmt, tile_mode);
        Logger::info("GX2Tex", tbuf);
    }

    // Fast content sample hash (metadata + 64 evenly spaced 32-bit samples)
    uint64_t hval = 14695981039346656037ull;
    auto mix = [&](uint64_t v) { hval ^= v; hval *= 1099511628211ull; };
    mix(w); mix(h); mix(fmt); mix(pitch); mix(tile_mode);
    const size_t sample_span = static_cast<size_t>(bw) * static_cast<size_t>(bh) * bpp;
    const size_t stride_s = std::max<size_t>(4, sample_span / 64);
    for (size_t off = 0; off + 4 <= sample_span; off += stride_s) {
        uint32_t word = 0;
        std::memcpy(&word, src + off, 4);
        mix(word);
    }

    active_tex0_va_ = img_va;
    active_tex0_hash_ = hval;

    if (auto it = decoded_textures_.find(img_va); it != decoded_textures_.end() && it->second.hash == hval) {
        return; // Cache hit!
    }

    // Evict cache if over 128 MiB budget
    constexpr size_t MAX_TEX_CACHE_BYTES = 128u * 1024u * 1024u;
    if (decoded_texture_bytes_ + static_cast<size_t>(w) * h * 4 > MAX_TEX_CACHE_BYTES) {
        decoded_textures_.clear();
        decoded_texture_bytes_ = 0;
    }

    Gx2DecodedTexture dt;
    dt.image_va = img_va;
    dt.width = w;
    dt.height = h;
    dt.hash = hval;
    dt.rgba.resize(static_cast<size_t>(w) * static_cast<size_t>(h) * 4u);

    // Decode linear RGBA8 / R5G6B5 / RGBA4 / RG8 / R8 (and 8x8 micro-tiled fallback if tile_mode >= 2)
    auto read_pixel_rgba = [&](uint32_t x, uint32_t y, uint8_t* out) {
        size_t idx = static_cast<size_t>(y) * pitch + x;
        if (tile_mode >= 2 && (pitch % 8u) == 0 && (h % 8u) == 0) {
            // Standard R600/Latte 1D_THIN1 8x8 micro-tile addressing
            const uint32_t tx = x >> 3;
            const uint32_t ty = y >> 3;
            const uint32_t tiles_per_row = pitch >> 3;
            const uint32_t lx = x & 7u;
            const uint32_t ly = y & 7u;
            const uint32_t micro = ((lx & 1u) << 0) | ((lx & 2u) << 0) | ((ly & 1u) << 2) |
                                   ((lx & 4u) << 1) | ((ly & 2u) << 3) | ((ly & 4u) << 3);
            idx = (static_cast<size_t>(ty) * tiles_per_row + tx) * 64u + micro;
        }
        const uint8_t* p = src + idx * bpp;
        if (fmt_base == 0x1A) {
            out[0] = p[0]; out[1] = p[1]; out[2] = p[2]; out[3] = p[3];
        } else if (fmt_base == 0x08) { // R5G6B5
            const uint16_t v = static_cast<uint16_t>((p[0] << 8) | p[1]);
            out[0] = static_cast<uint8_t>(((v >> 11) & 0x1Fu) * 255u / 31u);
            out[1] = static_cast<uint8_t>(((v >> 5)  & 0x3Fu) * 255u / 63u);
            out[2] = static_cast<uint8_t>(( v        & 0x1Fu) * 255u / 31u);
            out[3] = 255u;
        } else if (fmt_base == 0x0B) { // RGBA4
            const uint16_t v = static_cast<uint16_t>((p[0] << 8) | p[1]);
            out[0] = static_cast<uint8_t>(((v >> 12) & 0xFu) * 17u);
            out[1] = static_cast<uint8_t>(((v >> 8)  & 0xFu) * 17u);
            out[2] = static_cast<uint8_t>(((v >> 4)  & 0xFu) * 17u);
            out[3] = static_cast<uint8_t>(( v        & 0xFu) * 17u);
        } else if (fmt_base == 0x07) { // RG8 / LA8
            out[0] = p[0]; out[1] = p[0]; out[2] = p[0]; out[3] = p[1];
        } else { // R8 / A8
            out[0] = 255u; out[1] = 255u; out[2] = 255u; out[3] = p[0];
        }
    };

    if (is_bc1 || is_bc3) {
        // Software BC1 (DXT1) / BC3 (DXT5) 4x4 block decoder (linear & 1D_THIN1 8x8 block micro-tiling)
        for (uint32_t by = 0; by < bh; ++by) {
            for (uint32_t bx = 0; bx < bw; ++bx) {
                size_t bidx = static_cast<size_t>(by) * bpitch + bx;
                if (tile_mode >= 2 && (bpitch % 8u) == 0 && (bh % 8u) == 0) {
                    const uint32_t tx = bx >> 3, ty = by >> 3, tpr = bpitch >> 3;
                    const uint32_t lx = bx & 7u, ly = by & 7u;
                    const uint32_t micro = ((lx & 1u) << 0) | ((lx & 2u) << 0) | ((ly & 1u) << 2) |
                                           ((lx & 4u) << 1) | ((ly & 2u) << 3) | ((ly & 4u) << 3);
                    bidx = (static_cast<size_t>(ty) * tpr + tx) * 64u + micro;
                }
                const uint8_t* blk = src + bidx * bpp;
                const uint8_t* cblk = is_bc3 ? (blk + 8) : blk;
                const uint16_t c0 = static_cast<uint16_t>(cblk[0] | (cblk[1] << 8));
                const uint16_t c1 = static_cast<uint16_t>(cblk[2] | (cblk[3] << 8));
                uint8_t pal[4][4]{};
                auto unpack565 = [](uint16_t v, uint8_t out[4]) {
                    out[0] = static_cast<uint8_t>(((v >> 11) & 31u) * 255u / 31u);
                    out[1] = static_cast<uint8_t>(((v >> 5) & 63u) * 255u / 63u);
                    out[2] = static_cast<uint8_t>((v & 31u) * 255u / 31u);
                    out[3] = 255u;
                };
                unpack565(c0, pal[0]);
                unpack565(c1, pal[1]);
                if (c0 > c1 || is_bc3) {
                    for (int k = 0; k < 3; ++k) {
                        pal[2][k] = static_cast<uint8_t>((2 * pal[0][k] + pal[1][k]) / 3);
                        pal[3][k] = static_cast<uint8_t>((pal[0][k] + 2 * pal[1][k]) / 3);
                    }
                    pal[2][3] = pal[3][3] = 255u;
                } else {
                    for (int k = 0; k < 3; ++k) pal[2][k] = static_cast<uint8_t>((pal[0][k] + pal[1][k]) / 2);
                    pal[2][3] = 255u;
                    pal[3][0] = pal[3][1] = pal[3][2] = pal[3][3] = 0u;
                }
                const uint32_t cbits = static_cast<uint32_t>(cblk[4]) | (static_cast<uint32_t>(cblk[5]) << 8) |
                                       (static_cast<uint32_t>(cblk[6]) << 16) | (static_cast<uint32_t>(cblk[7]) << 24);
                uint8_t apal[8]{};
                uint64_t abits = 0;
                if (is_bc3) {
                    apal[0] = blk[0]; apal[1] = blk[1];
                    if (apal[0] > apal[1]) {
                        for (int k = 1; k <= 6; ++k) apal[k + 1] = static_cast<uint8_t>(((7 - k) * apal[0] + k * apal[1]) / 7);
                    } else {
                        for (int k = 1; k <= 4; ++k) apal[k + 1] = static_cast<uint8_t>(((5 - k) * apal[0] + k * apal[1]) / 5);
                        apal[6] = 0u; apal[7] = 255u;
                    }
                    for (int k = 0; k < 6; ++k) abits |= (static_cast<uint64_t>(blk[2 + k]) << (k * 8));
                }
                for (uint32_t py = 0; py < 4; ++py) {
                    const uint32_t y = by * 4 + py;
                    if (y >= h) continue;
                    for (uint32_t px = 0; px < 4; ++px) {
                        const uint32_t x = bx * 4 + px;
                        if (x >= w) continue;
                        const uint32_t pi = py * 4 + px;
                        const uint32_t ci = (cbits >> (pi * 2)) & 3u;
                        uint8_t* dst = dt.rgba.data() + (static_cast<size_t>(y) * w + x) * 4u;
                        dst[0] = pal[ci][0]; dst[1] = pal[ci][1]; dst[2] = pal[ci][2];
                        dst[3] = is_bc3 ? apal[(abits >> (pi * 3)) & 7u] : pal[ci][3];
                    }
                }
            }
        }
    } else if (fmt_base == 0x1A && tile_mode <= 1) {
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

    if (auto old = decoded_textures_.find(img_va); old != decoded_textures_.end()) {
        decoded_texture_bytes_ -= old->second.rgba.size();
    }
    decoded_texture_bytes_ += dt.rgba.size();
    decoded_textures_[img_va] = std::move(dt);
}

void Gx2State::bind_vertex_shader(std::span<const uint8_t> latte_bytecode) {
    if (latte_bytecode.size() < 8) return;
    const uint64_t key = fnv1a_span(latte_bytecode, 0x5653u);
    active_vs_hash_ = key;
    if (shader_cache_.contains(key)) {
        stats_.shader_cache_hits++;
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
    const uint64_t key = fnv1a_span(latte_bytecode, 0x5053u);
    active_ps_hash_ = key;
    if (shader_cache_.contains(key)) {
        stats_.shader_cache_hits++;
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

    // Skip Wii U GamePad (DRC 854x480) mirror-pass draws when rendering the primary TV swapchain
    if ((std::abs(viewport_.width - 854.0f) < 1.0f && std::abs(viewport_.height - 480.0f) < 1.0f) ||
        (color_buffer_.width == 854 && color_buffer_.height == 480)) {
        return;
    }

    // Format-aware attribute classification (handles arbitrary shader layouts, e.g. BADLAND loc0=RGBA8, loc1=FLOAT3, loc2=FLOAT2)
    Gx2AttribStreamInfo pos_stream{0, 0, 0, 0x00000811u, 0};
    bool has_pos_stream = false;
    bool has_color_stream = false;
    Gx2AttribStreamInfo col_stream{};
    bool has_uv_stream = false;
    Gx2AttribStreamInfo uv_stream{};

    if (auto it = fetch_shaders_.find(active_fetch_shader_va_); it != fetch_shaders_.end() && !it->second.empty()) {
        // Pass 1: find FLOAT3 (0x11) or FLOAT4 (0x13) position stream first
        for (const auto& s : it->second) {
            const uint32_t fb = s.format & 0x3Fu;
            if (fb == 0x11u || fb == 0x13u) {
                pos_stream = s;
                has_pos_stream = true;
                break;
            }
        }
        // Fallback position: first FLOAT2 (0x0D) stream if no FLOAT3/FLOAT4
        if (!has_pos_stream) {
            for (const auto& s : it->second) {
                if ((s.format & 0x3Fu) == 0x0Du) {
                    pos_stream = s;
                    has_pos_stream = true;
                    break;
                }
            }
        }
        if (!has_pos_stream) pos_stream = it->second[0];

        // Pass 2: find Color (RGBA8 0x0A or secondary FLOAT4 0x13) and UV (secondary FLOAT2 0x0D)
        for (const auto& s : it->second) {
            if (s.location == pos_stream.location && s.buffer == pos_stream.buffer && s.offset == pos_stream.offset) {
                continue;
            }
            const uint32_t fb = s.format & 0x3Fu;
            if (!has_color_stream && (fb == 0x0Au || fb == 0x13u)) {
                col_stream = s;
                has_color_stream = true;
            } else if (!has_uv_stream && fb == 0x0Du) {
                uv_stream = s;
                has_uv_stream = true;
            }
        }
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
    const bool use_tex = (active_tex0_va_ != 0 && has_uv_stream && decoded_textures_.contains(active_tex0_va_));

    // When textured, default vertex color is pure white (1,1,1,1); otherwise subtle per-draw tint
    const uint32_t draw_id = static_cast<uint32_t>(stats_.draw_calls);
    const float fallback_r = use_tex ? 1.0f : (0.35f + 0.55f * static_cast<float>((draw_id * 53u) & 255u) / 255.0f);
    const float fallback_g = use_tex ? 1.0f : (0.45f + 0.50f * static_cast<float>((draw_id * 97u) & 255u) / 255.0f);
    const float fallback_b = use_tex ? 1.0f : (0.60f + 0.38f * static_cast<float>((draw_id * 131u) & 255u) / 255.0f);

    const uint32_t max_in = std::min<uint32_t>(count, 4096u);
    if (trace_draws_ && stats_.draw_calls <= 15) {
        char buf[320];
        std::snprintf(buf, sizeof(buf),
            "Draw #%llu mode=%u cnt=%u idx=%d fs=0x%X posBuf=(0x%X,stride=%u) fmt=0x%X hasCol=%d hasUV=%d tex=0x%X useMvp=%d vp=(%.0fx%.0f)",
            static_cast<unsigned long long>(stats_.draw_calls), static_cast<uint32_t>(mode), count,
            indexed ? 1 : 0, active_fetch_shader_va_, pos_buf.addr, pos_buf.stride,
            pos_stream.format, has_color_stream ? 1 : 0, has_uv_stream ? 1 : 0,
            use_tex ? active_tex0_va_ : 0u, use_mvp ? 1 : 0, vp_w, vp_h);
        Logger::info("GX2Draw", buf);
    }

    auto fetch_vertex = [&](uint32_t i) -> Gx2RenderVertex {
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
        const uint32_t p_fmt = pos_stream.format & 0x3Fu;
        float x = read_guest_float_swapped(mem, p_va + 0, pos_stream.endian_swap);
        float y = read_guest_float_swapped(mem, p_va + 4, pos_stream.endian_swap);
        float z = (p_fmt == 0x0Du || pos_buf.stride < 12) ? 0.0f : read_guest_float_swapped(mem, p_va + 8, pos_stream.endian_swap);
        float w = 1.0f;

        if (!is_finite_f(x)) x = 0.0f;
        if (!is_finite_f(y)) y = 0.0f;
        if (!is_finite_f(z)) z = 0.0f;

        float ox = x, oy = y, oz = z, ow = w;
        if (use_mvp) {
            const auto& m = vs_uniform_regs_;
            if (mvp_row_major) {
                ox = m[0]  * x + m[1]  * y + m[2]  * z + m[3]  * w;
                oy = m[4]  * x + m[5]  * y + m[6]  * z + m[7]  * w;
                oz = m[8]  * x + m[9]  * y + m[10] * z + m[11] * w;
                ow = m[12] * x + m[13] * y + m[14] * z + m[15] * w;
            } else {
                ox = m[0] * x + m[4] * y + m[8]  * z + m[12] * w;
                oy = m[1] * x + m[5] * y + m[9]  * z + m[13] * w;
                oz = m[2] * x + m[6] * y + m[10] * z + m[14] * w;
                ow = m[3] * x + m[7] * y + m[11] * z + m[15] * w;
            }
            if (!is_finite_f(ow) || std::abs(ow) < 1.0e-5f) {
                ox = x; oy = y; oz = 0.0f; ow = 1.0f;
            }
        }
        if (!use_mvp && (std::abs(ox) > 2.5f || std::abs(oy) > 2.5f)) {
            ox = (x / vp_w) * 2.0f - 1.0f;
            oy = (y / vp_h) * 2.0f - 1.0f;
            oz = 0.0f;
            ow = 1.0f;
        }
        oy = -oy;

        Gx2RenderVertex rv;
        rv.pos[0] = ox; rv.pos[1] = oy; rv.pos[2] = std::clamp(oz, 0.0f, ow); rv.pos[3] = ow;

        if (has_uv_stream) {
            const auto& uv_buf = attrib_buffers_[uv_stream.buffer & 15u];
            if (uv_buf.addr && uv_buf.stride) {
                const uint32_t u_va = uv_buf.addr + v_idx * uv_buf.stride + uv_stream.offset;
                float u = read_guest_float_swapped(mem, u_va + 0, uv_stream.endian_swap);
                float v = read_guest_float_swapped(mem, u_va + 4, uv_stream.endian_swap);
                rv.uv[0] = is_finite_f(u) ? u : 0.0f;
                rv.uv[1] = is_finite_f(v) ? v : 0.0f;
            }
        }

        if (has_color_stream) {
            const auto& col_buf = attrib_buffers_[col_stream.buffer & 15u];
            if (col_buf.addr && col_buf.stride) {
                const uint32_t c_va = col_buf.addr + v_idx * col_buf.stride + col_stream.offset;
                if ((col_stream.format & 0x3Fu) == 0x0Au) {
                    rv.color[0] = mem.read8(c_va + 0) / 255.0f;
                    rv.color[1] = mem.read8(c_va + 1) / 255.0f;
                    rv.color[2] = mem.read8(c_va + 2) / 255.0f;
                    rv.color[3] = mem.read8(c_va + 3) / 255.0f;
                } else {
                    rv.color[0] = std::clamp(read_guest_float_swapped(mem, c_va + 0, col_stream.endian_swap), 0.0f, 1.0f);
                    rv.color[1] = std::clamp(read_guest_float_swapped(mem, c_va + 4, col_stream.endian_swap), 0.0f, 1.0f);
                    rv.color[2] = std::clamp(read_guest_float_swapped(mem, c_va + 8, col_stream.endian_swap), 0.0f, 1.0f);
                    rv.color[3] = std::clamp(read_guest_float_swapped(mem, c_va + 12, col_stream.endian_swap), 0.0f, 1.0f);
                }
            }
        } else {
            rv.color[0] = fallback_r; rv.color[1] = fallback_g; rv.color[2] = fallback_b; rv.color[3] = 1.0f;
        }

        if (trace_draws_ && stats_.draw_calls <= 15 && i < 4) {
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
            Gx2RenderVertex v0 = fetch_vertex(0);
            Gx2RenderVertex v1 = fetch_vertex(1);
            for (uint32_t i = 2; i < max_in; ++i) {
                Gx2RenderVertex v2 = fetch_vertex(i);
                if (i & 1u) push_tri(v1, v0, v2);
                else        push_tri(v0, v1, v2);
                v0 = v1;
                v1 = v2;
            }
            break;
        }
        case Gx2PrimitiveMode::TriangleFan: {
            Gx2RenderVertex v0 = fetch_vertex(0);
            Gx2RenderVertex prev = fetch_vertex(1);
            for (uint32_t i = 2; i < max_in; ++i) {
                Gx2RenderVertex cur = fetch_vertex(i);
                push_tri(v0, prev, cur);
                prev = cur;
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
        if (!frame_batches_.empty() &&
            frame_batches_.back().tex_image_va == b_tex &&
            frame_batches_.back().tex_hash == b_hash &&
            frame_batches_.back().first_vertex + frame_batches_.back().vertex_count == batch_start) {
            frame_batches_.back().vertex_count += added;
        } else {
            frame_batches_.push_back(Gx2FrameDrawBatch{batch_start, added, b_tex, b_hash});
        }
    }
}

void Gx2State::swap_scan_buffers() {
    stats_.frame_count++;
    if (on_swap_) {
        on_swap_(*this);
    }
    pending_draws_.clear();
    frame_vertices_.clear();
    frame_batches_.clear();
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
