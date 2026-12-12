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
    shader_cache_.clear();
    fetch_shaders_.clear();
    active_fetch_shader_va_ = 0;
    vs_uniform_regs_.fill(0.0f);
    ps_uniform_regs_.fill(0.0f);
    has_vs_uniforms_ = false;
    active_vs_hash_ = 0;
    active_ps_hash_ = 0;
    Logger::info("GX2", "GX2 initialized (cmd buffer size=" + std::to_string(cmd_buffer_size) + ")");
}

void Gx2State::shutdown() {
    initialized_ = false;
    pending_draws_.clear();
    frame_vertices_.clear();
    Logger::info("GX2", "GX2 shutdown after " + std::to_string(stats_.frame_count) + " frames (" +
                        std::to_string(stats_.draw_calls) + " draws, " +
                        std::to_string(stats_.shader_compilations) + " shaders compiled)");
}

void Gx2State::set_clear_color(float r, float g, float b, float a) {
    clear_color_ = {r, g, b, a};
    stats_.clear_calls++;
}

void Gx2State::set_viewport(const Gx2Viewport& vp) {
    viewport_ = vp;
}

void Gx2State::set_scissor(const Gx2Scissor& sc) {
    scissor_ = sc;
}

void Gx2State::set_color_buffer(const Gx2RenderTargetInfo& rt) {
    color_buffer_ = rt;
}

void Gx2State::set_depth_buffer(const Gx2RenderTargetInfo& rt) {
    depth_buffer_ = rt;
}

void Gx2State::set_attrib_buffer(uint32_t slot, uint32_t addr, uint32_t size, uint32_t stride) {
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
    active_fetch_shader_va_ = fetch_va;
}

void Gx2State::set_vertex_uniform_reg(uint32_t offset, std::span<const float> values) {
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
    draw_ex(mode, count, first_vertex, indexed);
    if (count < 3 || frame_vertices_.size() >= MAX_FRAME_VERTICES) return;

    // Locate position & optional color attribute streams from bound fetch shader (or default buffer 0)
    Gx2AttribStreamInfo pos_stream{0, 0, 0, 0x00000811u, 0}; // default: loc 0, buf 0, off 0, FLOAT_32_32_32
    bool has_color_stream = false;
    Gx2AttribStreamInfo col_stream{};

    if (auto it = fetch_shaders_.find(active_fetch_shader_va_); it != fetch_shaders_.end() && !it->second.empty()) {
        pos_stream = it->second[0];
        for (const auto& s : it->second) {
            if (s.location == 0) pos_stream = s;
            const uint32_t fmt_base = s.format & 0x3Fu;
            // Detect RGBA8 (0x0A) or FLOAT4 (0x13) color attribute on location >= 1
            if (s.location >= 1 && (fmt_base == 0x0Au || fmt_base == 0x13u) && !has_color_stream) {
                col_stream = s;
                has_color_stream = true;
            }
        }
    }

    const auto& pos_buf = attrib_buffers_[pos_stream.buffer & 15u];
    if (pos_buf.addr == 0 || pos_buf.stride == 0) return;

    // Check if vs_uniform_regs_[0..15] holds a plausible 4x4 projection/MVP matrix
    bool use_mvp = false;
    if (has_vs_uniforms_) {
        const float m00 = vs_uniform_regs_[0], m11 = vs_uniform_regs_[5], m33 = vs_uniform_regs_[15];
        if (is_finite_f(m00) && is_finite_f(m11) && is_finite_f(m33) &&
            std::abs(m00) > 1.0e-5f && std::abs(m11) > 1.0e-5f &&
            (std::abs(m33) > 1.0e-5f || std::abs(vs_uniform_regs_[14]) > 1.0e-5f)) {
            use_mvp = true;
        }
    }

    const float vp_w = (viewport_.width > 1.0f) ? viewport_.width : 1280.0f;
    const float vp_h = (viewport_.height > 1.0f) ? viewport_.height : 720.0f;

    // Default tint color per draw (subtle variation if game didn't supply vertex colors so geometry is clearly visible)
    const uint32_t draw_id = static_cast<uint32_t>(stats_.draw_calls);
    const float fallback_r = 0.35f + 0.55f * static_cast<float>((draw_id * 53u) & 255u) / 255.0f;
    const float fallback_g = 0.45f + 0.50f * static_cast<float>((draw_id * 97u) & 255u) / 255.0f;
    const float fallback_b = 0.60f + 0.38f * static_cast<float>((draw_id * 131u) & 255u) / 255.0f;

    const uint32_t max_in = std::min<uint32_t>(count, 4096u);
    auto fetch_vertex = [&](uint32_t i) -> Gx2RenderVertex {
        uint32_t v_idx = first_vertex + i;
        if (indexed && indices_va != 0) {
            // GX2IndexType: 0=U16_LE, 1=U32_LE, 4=U16_BE, 9=U32_BE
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
            // Column-major or row-major check: standard OpenGL/GX2 4x4 uniform matrix multiply
            ox = m[0] * x + m[4] * y + m[8]  * z + m[12] * w;
            oy = m[1] * x + m[5] * y + m[9]  * z + m[13] * w;
            oz = m[2] * x + m[6] * y + m[10] * z + m[14] * w;
            ow = m[3] * x + m[7] * y + m[11] * z + m[15] * w;
            if (!is_finite_f(ow) || std::abs(ow) < 1.0e-5f) {
                ox = x; oy = y; oz = 0.0f; ow = 1.0f;
            }
        }
        // If vertex is still in pixel coordinates (e.g. 2D Cocos2d/UI quads), map cleanly into NDC
        if (std::abs(ox) > 2.5f * std::abs(ow) || std::abs(oy) > 2.5f * std::abs(ow)) {
            ox = (x / vp_w) * 2.0f - 1.0f;
            oy = (y / vp_h) * 2.0f - 1.0f;
            oz = 0.0f;
            ow = 1.0f;
        }
        // Flip Y for Vulkan clip space (Y-down vs GX2 Y-up)
        oy = -oy;

        Gx2RenderVertex rv;
        rv.pos[0] = ox; rv.pos[1] = oy; rv.pos[2] = std::clamp(oz, 0.0f, ow); rv.pos[3] = ow;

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
                return rv;
            }
        }
        rv.color[0] = fallback_r; rv.color[1] = fallback_g; rv.color[2] = fallback_b; rv.color[3] = 1.0f;
        return rv;
    };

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
}

void Gx2State::swap_scan_buffers() {
    stats_.frame_count++;
    if (on_swap_) {
        on_swap_(*this);
    }
    pending_draws_.clear();
    frame_vertices_.clear();
}

const SpirvModule* Gx2State::find_cached_shader(uint64_t hash) const {
    auto it = shader_cache_.find(hash);
    return (it != shader_cache_.end()) ? &it->second : nullptr;
}

} // namespace unative
