#pragma once

#include <atomic>
#include <cstdint>
#include <string>
#include "unative/audio/audio_backend.hpp"
#include "unative/cafe/cafe_os.hpp"
#include "unative/cafe/memory.hpp"
#include "unative/common/types.hpp"
#include "unative/gx2/gx2_state.hpp"
#include "unative/gx2/vulkan_backend.hpp"
#include "unative/ppc/ppc_aot_engine.hpp"
#include "unative/ppc/ppc_cfg.hpp"
#include "unative/ppc/ppc_state.hpp"
#include "unative/rpx/rpx_loader.hpp"
#include "unative/wua/wua_archive.hpp"

namespace unative {

struct BuildSummary {
    WuaTitleMetadata metadata;
    PpcAnalysisStats analysis;
    AotCompilationReport aot;
    size_t rpx_size_bytes = 0;
    size_t rpx_sections = 0;
    size_t rpx_imports = 0;
};

// High-level orchestrator for loading a .wua game, statically recompiling its RPX/RPL,
// and running it natively on Cafe OS HLE + GX2 Vulkan.
class UNativeSession {
public:
    UNativeSession();
    ~UNativeSession();

    // Opens a .wua archive, parses its RPX, analyzes CFG, and runs Ahead-Of-Time compilation.
    Result<BuildSummary> load_and_compile_wua(const std::string& wua_path);

    // Zero-copy POSIX/Android FD variant (takes ownership of fd).
    Result<BuildSummary> load_and_compile_wua_fd(int fd, const std::string& display_name);

    // Generates a comprehensive diagnostic report (metadata, RPX import audit,
    // unknown opcodes, CPU state, and chronological logs) for sharing/debugging.
    std::string generate_full_diagnostic_report() const;

    // Exports statically lifted C++20 source code for desktop/NDK -O3 compilation.
    Result<std::string> export_lifted_cpp() const;

    // Initializes graphics (ANativeWindow* on Android, nullptr for headless test mode).
    VoidResult attach_graphics(void* native_window, const VulkanConfig& config);

    // Cleanly shuts down Vulkan graphics & AAudio (must be called only after run() has stopped/joined).
    void detach_graphics() {
        audio_.shutdown();
        vulkan_.shutdown();
    }

    // Presents an initial clear frame immediately on startup so the swapchain is never uninitialized.
    void present_initial_frame() {
        if (vulkan_.is_ready()) vulkan_.present_frame(gx2_);
    }

    // Executes the recompiled game entry point.
    VoidResult run(uint64_t max_steps = 10'000'000);

    // Requests clean stop from another thread (e.g. Android lifecycle pause/exit).
    void request_stop();

    void update_input(const VpadInputState& input);
    void resize_graphics(uint32_t width, uint32_t height);

    [[nodiscard]] const WuaArchive& archive() const noexcept { return archive_; }
    [[nodiscard]] const RpxModule& rpx() const noexcept { return rpx_; }
    [[nodiscard]] const PpcProgramCfg& cfg() const noexcept { return cfg_; }
    [[nodiscard]] const GuestMemory& memory() const noexcept { return memory_; }
    [[nodiscard]] const PpcCpuState& cpu() const noexcept { return cpu_; }
    [[nodiscard]] const CafeOsRuntime& cafe_os() const noexcept { return cafe_os_; }
    [[nodiscard]] CafeOsRuntime& cafe_os_mut() noexcept { return cafe_os_; }
    [[nodiscard]] const Gx2State& gx2() const noexcept { return gx2_; }
    [[nodiscard]] Gx2State& gx2_mut() noexcept { return gx2_; }
    [[nodiscard]] const VulkanBackend& vulkan() const noexcept { return vulkan_; }
    [[nodiscard]] const AudioBackend& audio() const noexcept { return audio_; }

private:
    WuaArchive archive_;
    RpxModule rpx_;
    PpcProgramCfg cfg_;
    PpcAotEngine aot_;
    GuestMemory memory_;
    PpcCpuState cpu_;
    Gx2State gx2_;
    VulkanBackend vulkan_;
    AudioBackend audio_;
    CafeOsRuntime cafe_os_;
    uint32_t audio_cb_stack_top_ = 0;
    std::atomic<bool> stop_requested_{false};

    Result<BuildSummary> compile_opened_archive();
};

} // namespace unative
