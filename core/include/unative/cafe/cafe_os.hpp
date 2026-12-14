#pragma once

#include <array>
#include <cstdint>
#include <deque>
#include <functional>
#include <map>
#include <memory>
#include <mutex>
#include <set>
#include <string>
#include <unordered_map>
#include <vector>
#include "unative/common/types.hpp"
#include "unative/gx2/gx2_state.hpp"
#include "unative/ppc/ppc_state.hpp"

namespace unative {

class AudioBackend;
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
    void attach_audio(AudioBackend* audio) { audio_ = audio; }
    void set_trace_hle(bool enable) { trace_hle_ = enable; }
    void set_profile_hle(bool enable) { profile_hle_ = enable; }
    void set_virtual_clock(bool enable) { virtual_clock_ = enable; }
    [[nodiscard]] const std::unordered_map<std::string, uint64_t>& hle_call_counts() const noexcept { return hle_call_counts_; }
    using DynLoadRegistrar = std::function<uint32_t(const std::string& module_name, const std::string& symbol_name)>;
    using RplExportMap = std::unordered_map<std::string, std::pair<uint32_t, bool>>; // sym -> {vaddr, is_data}
    using RplLoaderFn = std::function<bool(const std::string& module_name, RplExportMap& out_exports)>;
    using GuestCallRunner = std::function<void(uint32_t fn_va, uint32_t r3, uint32_t r4, uint32_t r5, uint32_t r6)>;
    void set_dynload_registrar(DynLoadRegistrar reg) { dynload_registrar_ = std::move(reg); }
    void set_rpl_loader(RplLoaderFn loader) { rpl_loader_ = std::move(loader); }
    void set_guest_call_runner(GuestCallRunner runner) { guest_call_runner_ = std::move(runner); }
    void set_save_directory(std::string dir) { save_dir_ = std::move(dir); }
    void set_vpad_input(const VpadInputState& input);

    using HleHandler = std::function<void(PpcCpuState&, GuestMemory&)>;

    // Invokes a Cafe OS HLE function by module & symbol name (e.g., "coreinit", "OSReport").
    void call_hle(const std::string& module_name, const std::string& symbol_name,
                  PpcCpuState& ctx, GuestMemory& mem);

    // Resolves a stable pointer to an implemented HLE handler once at bind time for zero-alloc O(1) calls.
    [[nodiscard]] const HleHandler* resolve_hle_handler(const std::string& module_name,
                                                        const std::string& symbol_name) const;

    // Fast-path O(1) invocation when handler was pre-resolved (zero std::string allocs, zero hash lookup!).
    inline void call_hle_resolved(const HleHandler* handler, const std::string& module_name,
                                  const std::string& symbol_name, PpcCpuState& ctx, GuestMemory& mem) {
        if (handler && !trace_hle_ && !profile_hle_) [[likely]] {
            diag_.total_hle_calls++;
            (*handler)(ctx, mem);
            return;
        }
        call_hle(module_name, symbol_name, ctx, mem);
    }

    [[nodiscard]] bool is_import_implemented(const std::string& module_name,
                                             const std::string& symbol_name) const;

    void on_unmapped_indirect_call(uint32_t addr, PpcCpuState& ctx, GuestMemory& mem);

    // Cooperative Cafe OS guest thread scheduler hooks (called by PpcAotEngine)
    void init_main_thread(const PpcCpuState& main_ctx);
    [[nodiscard]] bool has_other_runnable_threads() const noexcept;
    [[nodiscard]] bool consume_yield_request() noexcept;
    // Returns true if switched to another runnable thread; false if current thread stays active.
    bool schedule_next_thread(PpcCpuState& active_ctx, bool current_exited = false, GuestMemory* mem = nullptr);
    [[nodiscard]] uint32_t active_thread_va() const noexcept { return active_thread_va_; }

    [[nodiscard]] const CafeDiagnosticCounters& diagnostics() const noexcept { return diag_; }
    [[nodiscard]] bool has_fatal_error() const;
    [[nodiscard]] std::string fatal_error() const;
    [[nodiscard]] std::string last_os_report() const;
    [[nodiscard]] std::vector<std::string> snapshot_os_reports() const;
    [[nodiscard]] std::unordered_map<std::string, uint64_t> snapshot_missing_imports() const;
    [[nodiscard]] std::vector<std::string> recent_hle_trace() const;
    [[nodiscard]] std::vector<std::string> debug_thread_states() const;

private:
    struct OpenFileHandle {
        std::shared_ptr<const std::vector<uint8_t>> data; // populated for small files (<= 16 MiB)
        std::string stream_virt_path;                     // populated for large streaming files (> 16 MiB)
        std::string host_save_path;                       // host filesystem path for persistent save files
        std::vector<uint8_t> save_buf;                    // live buffer synced to host_save_path on write/flush/close
        bool is_host_save = false;
        bool writable = false;
        size_t total_size = 0;
        size_t cursor = 0;
        [[nodiscard]] bool valid() const noexcept { return is_host_save || data != nullptr || !stream_virt_path.empty(); }
    };

    struct OpenDirHandle {
        struct Entry {
            std::string name;
            bool is_dir = false;
            uint32_t size = 0;
        };
        std::vector<Entry> entries;
        size_t index = 0;
    };

    struct GuestHeap {
        uint32_t start = 0;
        uint32_t end = 0;
        uint32_t bot = 0;
        uint32_t top = 0;
        std::unordered_map<uint32_t, std::pair<uint32_t, uint32_t>> states;
        std::unordered_map<uint32_t, uint32_t> alloc_sizes; // ptr -> allocated bytes
        std::map<uint32_t, uint32_t> free_blocks;           // addr -> free size (coalesced)
        std::set<std::pair<uint32_t, uint32_t>> free_by_size; // {size, addr} for O(log N) reuse
    };

    struct GuestThread {
        enum class WaitKind : uint8_t { None, MessageQueue, Event, Semaphore, Cond, ThreadExit, Mutex, FastMutex, Rendezvous };
        uint32_t thread_va = 0;
        PpcCpuState ctx{};
        bool runnable = false;
        bool terminated = false;
        uint32_t exit_code = 0;
        int32_t priority = 16;
        uint32_t core_id = 1; // 0, 1 (main), or 2 from OSCreateThread affinity attributes
        uint32_t sleep_quanta = 0; // Remaining scheduler skips from OSSleepTicks
        std::string name;
        WaitKind wait_kind = WaitKind::None;
        uint32_t wait_obj = 0;
        uint32_t wait_aux = 0; // msg_va for MessageQueue, out_val_va for ThreadExit, mutex_va for Cond
        uint32_t wait_ticks = 0; // Quanta waited on a mutex (prevents runaway thread deadlock)
    };

    const WuaArchive* wua_ = nullptr;
    Gx2State* gx2_ = nullptr;
    AudioBackend* audio_ = nullptr;
    DynLoadRegistrar dynload_registrar_;
    RplLoaderFn rpl_loader_;
    GuestCallRunner guest_call_runner_;
    uint32_t ax_tv_final_mix_cb_ = 0;
    uint32_t ax_drc_final_mix_cb_ = 0;
    uint32_t ax_frame_cb_ = 0;
    uint32_t ax_app_frame_cb_ = 0;
    uint32_t ax_mix_struct_va_ = 0;
    uint32_t ax_ch_ptrs_va_ = 0;
    uint32_t ax_ch_bufs_va_ = 0;
    uint32_t ax_sample_accum_ = 0;
    bool in_audio_callback_ = false;
    std::string save_dir_;
    VpadInputState vpad_{};
    uint32_t prev_buttons_ = 0;
    CafeDiagnosticCounters diag_{};
    mutable std::mutex diag_mutex_;
    mutable std::mutex input_mutex_;
    std::string fatal_error_;

    std::unordered_map<std::string, HleHandler> handlers_;
    std::unordered_map<std::string, std::shared_ptr<const std::vector<uint8_t>>> file_cache_;
    std::unordered_map<uint32_t, OpenFileHandle> open_files_;
    std::unordered_map<uint32_t, OpenDirHandle> open_dirs_;
    std::deque<std::string> hle_trace_tail_;
    std::unordered_map<uint32_t, std::string> dynload_handles_;
    std::unordered_map<uint32_t, RplExportMap> dynload_rpl_exports_;
    std::unordered_map<std::string, uint32_t> dynload_handle_by_name_;
    std::unordered_map<uint32_t, GuestHeap> heaps_;
    std::unordered_map<uint32_t, uint32_t> base_heap_handles_;
    std::vector<GuestThread> threads_;
    size_t active_thread_idx_ = 0;
    uint32_t active_thread_va_ = 0xE0001000u;
    bool yield_requested_ = false;
    std::unordered_map<uint32_t, std::deque<std::array<uint32_t, 4>>> msg_queues_;
    std::unordered_map<uint32_t, std::pair<bool, bool>> events_; // {signaled, auto_reset}
    std::unordered_map<uint32_t, int32_t> semaphores_;
    std::unordered_map<uint32_t, std::pair<uint32_t, int32_t>> fast_mutexes_; // {owner_va, lock_count}
    std::unordered_map<uint32_t, std::shared_ptr<void>> zlib_inflate_streams_;
    std::unordered_map<uint32_t, std::shared_ptr<void>> zlib_deflate_streams_;

    GuestHeap& get_or_init_heap(uint32_t handle);
    uint32_t heap_alloc(uint32_t handle, uint32_t size, int32_t align_signed);
    uint32_t heap_resize(uint32_t handle, uint32_t ptr, uint32_t new_size);
    void heap_free(uint32_t handle, uint32_t ptr);
    void heap_free_any(uint32_t ptr);
    uint32_t heap_block_size(uint32_t handle, uint32_t ptr);
    uint32_t heap_block_size_any(uint32_t ptr);
    uint32_t heap_allocatable(uint32_t handle, uint32_t align);
    std::shared_ptr<const std::vector<uint8_t>> load_virtual_file_cached(const std::string& raw_path, std::string* out_virt = nullptr);
    bool open_virtual_handle(const std::string& raw_path, OpenFileHandle& out_handle, std::string* out_virt = nullptr);
    int64_t stat_virtual_file_size(const std::string& raw_path) const;
    size_t read_from_handle(OpenFileHandle& f, size_t offset, size_t bytes, uint8_t* dst);
    std::string resolve_host_save_path(const std::string& raw_path, int slot_no = -1) const;
    bool open_host_save_handle(const std::string& host_path, const std::string& mode, OpenFileHandle& out_handle) const;
    bool flush_host_save_handle(const OpenFileHandle& f) const;
    size_t write_to_handle(OpenFileHandle& f, size_t offset, const uint8_t* src, size_t bytes);
    void complete_fs_async(const PpcCpuState& caller_ctx, GuestMemory& mem, uint32_t client_va,
                           uint32_t block_va, uint32_t async_va, int32_t status);
    uint32_t next_fd_ = 1;
    uint32_t next_dynload_handle_ = 0xDEAD0001u;
    uint32_t gx2r_alloc_fn_ = 0;
    uint32_t gx2r_free_fn_ = 0;
    uint32_t dynload_alloc_fn_ = 0;
    uint32_t dynload_free_fn_ = 0;
    uint32_t dynload_tls_alloc_fn_ = 0;
    uint32_t dynload_tls_free_fn_ = 0;
    bool proc_ui_running_ = true;
    bool trace_hle_ = false;
    bool profile_hle_ = false;
    bool virtual_clock_ = false;
    std::unordered_map<std::string, uint64_t> hle_call_counts_;

    void register_coreinit();
    void register_vpad();
    void register_gx2();
    void register_sndcore2();
    void register_proc_ui();
    void register_nn_save();
};

} // namespace unative
