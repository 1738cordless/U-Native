#include "unative/gx2/gx2_state.hpp"
#include "unative/common/types.hpp"

namespace unative {

void Gx2State::init(uint32_t cmd_buffer_addr, uint32_t cmd_buffer_size) {
    initialized_ = true;
    cmd_buffer_addr_ = cmd_buffer_addr;
    cmd_buffer_size_ = cmd_buffer_size;
    stats_ = {};
    Logger::info("GX2", "GX2 initialized (cmd buffer size=" + std::to_string(cmd_buffer_size) + ")");
}

void Gx2State::shutdown() {
    initialized_ = false;
    Logger::info("GX2", "GX2 shutdown after " + std::to_string(stats_.frame_count) + " frames");
}

void Gx2State::set_clear_color(float r, float g, float b, float a) {
    clear_color_ = {r, g, b, a};
    stats_.clear_calls++;
}

void Gx2State::set_viewport(const Gx2Viewport& vp) {
    viewport_ = vp;
}

void Gx2State::draw_ex(Gx2PrimitiveMode /*mode*/, uint32_t /*count*/, uint32_t /*first_vertex*/) {
    stats_.draw_calls++;
}

void Gx2State::swap_scan_buffers() {
    stats_.frame_count++;
    if (on_swap_) {
        on_swap_(*this);
    }
}

} // namespace unative
