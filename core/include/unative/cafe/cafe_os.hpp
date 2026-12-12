#pragma once

#include <array>
#include <cstdint>
#include <functional>
#include <string>
#include <unordered_map>
#include <vector>
#include "unative/common/types.hpp"
#include "unative/gx2/gx2_state.hpp"
#include "unative/ppc/ppc_state.hpp"

namespace unative {

class GuestMemory;
class WuaArchive;

// Wii U GamePad input state (mapped from Android touch / Bluetooth gamepad / IMU gyroscope)
struct VpadInputState {
    uint32_t buttons_held = 0;      // VPAD_BUTTON_* bitmask
    uint32_t buttons_triggered = 0;
    uint32_t buttons_released = 0;
    float left_stick_x = 0.0f;
    float left_stick_y = 0.0f;
    float right_stick_x = 0.0f;
    float right_stick_y = 0.0f;
    bool touch_active = false;
    uint16_t touch_x = 0;           // 0..1280 GamePad touch space
    uint16_t touch_y = 0;           // 0..720
    float gyro_x = 0.0f;
    float gyro_y = 0.0f;
    float gyro_z = 0.0f;
    float accel_x = 0.0f;
    float accel_y = -1.0f;
    float accel_z = 0.0f;
};

// Standard VPAD button bits (public Wii U homebrew ABI)
namespace vpad_btn {
    constexpr uint32_t A      = 0x8000u;
    constexpr uint32_t B      = 0x4000u;
    constexpr uint32_t X      = 0x2000u;
    constexpr uint32_t Y      = 0x1000u;
    constexpr uint32_t LEFT   = 0x0800u;
    constexpr uint32_t RIGHT  = 0x0400u;
    constexpr uint32_t UP     = 0x0200u;
    constexpr uint32_t DOWN   = 0x0100u;
    constexpr uint32_t ZL     = 0x0080u;
    constexpr uint32_t ZR     = 0x0040u;
    constexpr uint32_t L      = 0x0020u;
    constexpr uint32_t R      = 0x0010u;
    constexpr uint32_t PLUS   = 0x0008u;
    constexpr uint32_t MINUS  = 0x0004u;
    constexpr uint32_t HOME   = 0x0002u;
    constexpr uint32_t SYNC   = 0x0001u;
    constexpr uint32_t STICK_R = 0x00020000u;
    constexpr uint32_t STICK_L = 0x00040000u;
} // namespace vpad_btn

struct CafeDiagnosticCounters {
    uint64_t total_hle_calls = 0;
    uint64_t gx2_swaps = 0;
    uint64_t fs_reads = 0;
    std::unordered_map<std::string, uint64_t> missing_imports;
    std::vector<std::string> os_reports;
};

// Clean-room Cafe OS High-Level Emulation (HLE) runtime.
// Bridges recompiled Wii U PowerPC calls to Android/Vulkan/Oboe/WUA services.
class CafeOsRuntime {
public:
    CafeOsRuntime();

    void attach_wua(const WuaArchive* archive) { wua_ = archive; }
    void attach_gx2(Gx2State* gx2) { gx2_ = gx2; }
    void set_save_directory(std::string dir) { save_dir_ = std::move(dir); }
    void set_vpad_input(const VpadInputState& input);

    // Invokes a Cafe OS HLE function by module & symbol name (e.g., "coreinit", "OSReport").
    void call_hle(const std::string& module_name, const std::string& symbol_name,
                  PpcCpuState& ctx, GuestMemory& mem);

    [[nodiscard]] bool is_import_implemented(const std::string& module_name,
                                             const std::string& symbol_name) const;

    void on_unmapped_indirect_call(uint32_t addr, PpcCpuState& ctx, GuestMemory& mem);

    [[nodiscard]] const CafeDiagnosticCounters& diagnostics() const noexcept { return diag_; }

private:
    using HleHandler = std::function<void(PpcCpuState&, GuestMemory&)>;

    struct OpenFileHandle {
        std::vector<uint8_t> data;
        size_t cursor = 0;
    };

    const WuaArchive* wua_ = nullptr;
    Gx2State* gx2_ = nullptr;
    std::string save_dir_;
    VpadInputState vpad_{};
    uint32_t prev_buttons_ = 0;
    CafeDiagnosticCounters diag_{};

    std::unordered_map<std::string, HleHandler> handlers_;
    std::unordered_map<uint32_t, OpenFileHandle> open_files_;
    uint32_t next_fd_ = 1;
    bool proc_ui_running_ = true;

    void register_coreinit();
    void register_vpad();
    void register_gx2();
    void register_sndcore2();
    void register_proc_ui();
    void register_nn_save();
};

} // namespace unative
