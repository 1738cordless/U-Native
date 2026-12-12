#include "unative/gx2/gx2_state.hpp"
#include "unative/common/types.hpp"

namespace unative {

namespace {
uint64_t fnv1a_span(std::span<const uint8_t> data, uint64_t seed_salt) noexcept {
    uint64_t h = 14695981039346656037ull ^ seed_salt;
    for (uint8_t b : data) {
        h ^= b;
        h *= 1099511628211ull;
    }
    return h;
}
} // namespace

void Gx2State::init(uint32_t cmd_buffer_addr, uint32_t cmd_buffer_size) {
    initialized_ = true;
    cmd_buffer_addr_ = cmd_buffer_addr;
    cmd_buffer_size_ = cmd_buffer_size;
    stats_ = {};
    pending_draws_.clear();
    shader_cache_.clear();
    active_vs_hash_ = 0;
    active_ps_hash_ = 0;
    Logger::info("GX2", "GX2 initialized (cmd buffer size=" + std::to_string(cmd_buffer_size) + ")");
}

void Gx2State::shutdown() {
    initialized_ = false;
    pending_draws_.clear();
    Logger::info("GX2", "GX2 shutdown after " + std::to_string(stats_.frame_count) + " frames (" +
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

void Gx2State::swap_scan_buffers() {
    stats_.frame_count++;
    if (on_swap_) {
        on_swap_(*this);
    }
    pending_draws_.clear();
}

const SpirvModule* Gx2State::find_cached_shader(uint64_t hash) const {
    auto it = shader_cache_.find(hash);
    return (it != shader_cache_.end()) ? &it->second : nullptr;
}

} // namespace unative
