#pragma once

#include <atomic>
#include <cstdint>
#include <functional>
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

struct BuildProgressInfo {
    int stage_index = 0;         // 0=Open, 1=Unpack, 2=Analyze, 3=Build, 4=Save
    float progress = 0.0f;       // 0.0 .. 1.0
    uint64_t files_done = 0;
    uint64_t files_total = 0;
    uint64_t bytes_done = 0;
    uint64_t bytes_total = 0;
    std::string detail;
};

using BuildProgressCallback = std::function<void(const BuildProgressInfo&)>;

// High-level orchestrator for loading a .wua game or standalone built folder,
// statically recompiling its RPX/RPL, and running it natively on Cafe OS HLE + GX2 Vulkan.
class UNativeSession {
public:
    UNativeSession();
    ~UNativeSession();

    // Opens a .wua archive, parses its RPX, analyzes CFG, and runs Ahead-Of-Time compilation.
    Result<BuildSummary> load_and_compile_wua(const std::string& wua_path);

    // Zero-copy POSIX/Android FD variant (takes ownership of fd).
    Result<BuildSummary> load_and_compile_wua_fd(int fd, const std::string& display_name);

    // Loads & compiles a standalone built game directory (fast native POSIX I/O, no .wua needed).
    Result<BuildSummary> load_and_compile_directory(const std::string& build_dir);

    // Full standalone build: unpacks overlaid Base+Update+DLC from .wua into out_dir with live progress,
    // then parses & compiles the standalone directory.
    Result<BuildSummary> build_wua_to_directory(
        const std::string& wua_path,
        const std::string& out_dir,
        const BuildProgressCallback& on_progress = {});

    // Android SAF FD variant of standalone build (takes ownership of fd).
    Result<BuildSummary> build_wua_to_directory_fd(
        int fd,
        const std::string& display_name,
        const std::string& out_dir,
        const BuildProgressCallback& on_progress = {});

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
    uint32_t next_rpl_text_rebase_ = 0x04000000u;
    uint32_t next_rpl_data_rebase_ = 0x03000000u;
    std::atomic<bool> stop_requested_{false};

    Result<BuildSummary> compile_opened_archive();
};

} // namespace unative
