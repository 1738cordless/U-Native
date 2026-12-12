#include "unative/cafe/cafe_os.hpp"
#include "unative/cafe/memory.hpp"
#include "unative/wua/wua_archive.hpp"

#include <algorithm>
#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <cstring>

namespace unative {

CafeOsRuntime::CafeOsRuntime() {
    register_coreinit();
    register_vpad();
    register_gx2();
    register_sndcore2();
    register_proc_ui();
    register_nn_save();
}

void CafeOsRuntime::set_vpad_input(const VpadInputState& input) {
    vpad_ = input;
    vpad_.buttons_triggered = input.buttons_held & ~prev_buttons_;
    vpad_.buttons_released = prev_buttons_ & ~input.buttons_held;
    prev_buttons_ = input.buttons_held;
}

bool CafeOsRuntime::is_import_implemented(const std::string& module_name,
                                          const std::string& symbol_name) const {
    return handlers_.contains(module_name + "::" + symbol_name);
}

void CafeOsRuntime::call_hle(const std::string& module_name, const std::string& symbol_name,
                             PpcCpuState& ctx, GuestMemory& mem) {
    diag_.total_hle_calls++;
    const std::string key = module_name + "::" + symbol_name;
    auto it = handlers_.find(key);
    if (it != handlers_.end()) {
        it->second(ctx, mem);
        return;
    }

    // Track missing import for clean user diagnostics
    auto& count = diag_.missing_imports[key];
    if (count == 0) {
        Logger::warn("CafeOS", "Unimplemented HLE import called: " + key + " (returning 0)");
    }
    count++;
    ctx.gpr[3] = 0;
}

void CafeOsRuntime::on_unmapped_indirect_call(uint32_t addr, PpcCpuState& ctx, GuestMemory& /*mem*/) {
    char buf[32];
    std::snprintf(buf, sizeof(buf), "0x%08X", addr);
    Logger::error("CafeOS", std::string("Unmapped indirect call to ") + buf);
    ctx.halted = true;
}

void CafeOsRuntime::register_coreinit() {
    // OSReport(const char* fmt, ...)
    handlers_["coreinit::OSReport"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        const std::string msg = mem.read_cstring(ctx.gpr[3]);
        diag_.os_reports.push_back(msg);
        Logger::info("OSReport", msg);
        ctx.gpr[3] = static_cast<uint32_t>(msg.size());
    };

    // OSFatal(const char* msg)
    handlers_["coreinit::OSFatal"] = [](PpcCpuState& ctx, GuestMemory& mem) {
        const std::string msg = mem.read_cstring(ctx.gpr[3]);
        Logger::error("OSFatal", msg);
        ctx.halted = true;
    };

    // OSExitThread(int code)
    handlers_["coreinit::OSExitThread"] = [](PpcCpuState& ctx, GuestMemory&) {
        ctx.halted = true;
    };

    // OSGetTime() -> uint64_t ticks in (r3=hi, r4=lo) at 62.15625 MHz Espresso bus/4 clock
    handlers_["coreinit::OSGetTime"] = [](PpcCpuState& ctx, GuestMemory&) {
        const auto ns = std::chrono::duration_cast<std::chrono::nanoseconds>(
                            std::chrono::steady_clock::now().time_since_epoch()).count();
        const uint64_t ticks = static_cast<uint64_t>(ns) / 16ull;
        ctx.gpr[3] = static_cast<uint32_t>(ticks >> 32);
        ctx.gpr[4] = static_cast<uint32_t>(ticks & 0xFFFFFFFFu);
    };
    handlers_["coreinit::OSGetSystemTime"] = handlers_["coreinit::OSGetTime"];

    // MEMAllocFromDefaultHeap(uint32_t size) / MEMAllocFromDefaultHeapEx(uint32_t size, int align)
    handlers_["coreinit::MEMAllocFromDefaultHeap"] = [](PpcCpuState& ctx, GuestMemory& mem) {
        ctx.gpr[3] = mem.alloc_heap(ctx.gpr[3], 16);
    };
    handlers_["coreinit::MEMAllocFromDefaultHeapEx"] = [](PpcCpuState& ctx, GuestMemory& mem) {
        const uint32_t align = ctx.gpr[4] == 0 ? 16u : static_cast<uint32_t>(std::abs(static_cast<int32_t>(ctx.gpr[4])));
        ctx.gpr[3] = mem.alloc_heap(ctx.gpr[3], align);
    };
    handlers_["coreinit::MEMFreeToDefaultHeap"] = [](PpcCpuState& ctx, GuestMemory& mem) {
        mem.free_heap(ctx.gpr[3]);
    };

    // OSBlockMove(void* dst, const void* src, uint32_t size, BOOL flush)
    handlers_["coreinit::OSBlockMove"] = [](PpcCpuState& ctx, GuestMemory& mem) {
        const uint32_t dst = ctx.gpr[3], src = ctx.gpr[4], size = ctx.gpr[5];
        uint8_t* dp = mem.translate(dst, size);
        const uint8_t* sp = mem.translate(src, size);
        if (dp && sp && size > 0) {
            std::memmove(dp, sp, size);
        }
        ctx.gpr[3] = dst;
    };

    // OSBlockSet(void* dst, uint8_t val, uint32_t size)
    handlers_["coreinit::OSBlockSet"] = [](PpcCpuState& ctx, GuestMemory& mem) {
        const uint32_t dst = ctx.gpr[3];
        const uint8_t val = static_cast<uint8_t>(ctx.gpr[4]);
        const uint32_t size = ctx.gpr[5];
        if (uint8_t* dp = mem.translate(dst, size); dp && size > 0) {
            std::memset(dp, val, size);
        }
        ctx.gpr[3] = dst;
    };

    // Filesystem HLE backed directly by the mounted .wua ZArchive (zero extraction needed!)
    handlers_["coreinit::FSInit"] = [](PpcCpuState& ctx, GuestMemory&) { ctx.gpr[3] = 0; };
    handlers_["coreinit::FSAddClient"] = [](PpcCpuState& ctx, GuestMemory&) { ctx.gpr[3] = 0; };
    handlers_["coreinit::FSInitCmdBlock"] = [](PpcCpuState& ctx, GuestMemory&) { ctx.gpr[3] = 0; };

    // FSOpenFile(client, block, path, mode, outHandlePtr, errFlags)
    handlers_["coreinit::FSOpenFile"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        const std::string raw_path = mem.read_cstring(ctx.gpr[5]);
        const uint32_t out_handle_ptr = ctx.gpr[7];

        // Normalize "/vol/content/foo" -> "content/foo"
        std::string virt = raw_path;
        if (virt.rfind("/vol/", 0) == 0) virt = virt.substr(5);
        else if (virt.rfind("vol/", 0) == 0) virt = virt.substr(4);

        if (!wua_) {
            ctx.gpr[3] = static_cast<uint32_t>(-1);
            return;
        }
        auto file_res = wua_->read_virtual_file(virt);
        if (!file_res) {
            ctx.gpr[3] = static_cast<uint32_t>(-6); // FS_STATUS_NOT_FOUND
            return;
        }
        const uint32_t fd = next_fd_++;
        open_files_[fd] = OpenFileHandle{std::move(*file_res.value), 0};
        mem.write32(out_handle_ptr, fd);
        ctx.gpr[3] = 0; // FS_STATUS_OK
    };

    // FSReadFile(client, block, dstBuf, elemSize, count, fd, flags, errFlags)
    handlers_["coreinit::FSReadFile"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        const uint32_t dst_buf = ctx.gpr[5];
        const uint32_t elem_size = ctx.gpr[6];
        const uint32_t count = ctx.gpr[7];
        const uint32_t fd = ctx.gpr[8];

        auto it = open_files_.find(fd);
        if (it == open_files_.end() || elem_size == 0) {
            ctx.gpr[3] = static_cast<uint32_t>(-1);
            return;
        }
        auto& f = it->second;
        const size_t avail = (f.cursor < f.data.size()) ? (f.data.size() - f.cursor) : 0;
        const size_t elems_to_read = std::min<size_t>(count, avail / elem_size);
        const size_t bytes_to_read = elems_to_read * elem_size;
        if (bytes_to_read > 0) {
            if (uint8_t* dp = mem.translate(dst_buf, bytes_to_read)) {
                std::memcpy(dp, f.data.data() + f.cursor, bytes_to_read);
                f.cursor += bytes_to_read;
                diag_.fs_reads++;
            }
        }
        ctx.gpr[3] = static_cast<uint32_t>(elems_to_read);
    };

    handlers_["coreinit::FSCloseFile"] = [this](PpcCpuState& ctx, GuestMemory&) {
        open_files_.erase(ctx.gpr[5]);
        ctx.gpr[3] = 0;
    };
}

void CafeOsRuntime::register_vpad() {
    handlers_["vpad::VPADInit"] = [](PpcCpuState& ctx, GuestMemory&) { ctx.gpr[3] = 0; };

    // VPADRead(chan, VPADStatus* buffers, uint32_t count, VPADReadError* outError)
    handlers_["vpad::VPADRead"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        const uint32_t buf_ptr = ctx.gpr[4];
        const uint32_t count = ctx.gpr[5];
        const uint32_t err_ptr = ctx.gpr[6];
        if (count == 0 || buf_ptr == 0) {
            if (err_ptr) mem.write32(err_ptr, 0);
            ctx.gpr[3] = 0;
            return;
        }
        // Standard VPADStatus prefix layout (hold, trigger, release, lstick x/y, rstick x/y)
        mem.write32(buf_ptr + 0x00, vpad_.buttons_held);
        mem.write32(buf_ptr + 0x04, vpad_.buttons_triggered);
        mem.write32(buf_ptr + 0x08, vpad_.buttons_released);
        mem.write_f32(buf_ptr + 0x0C, vpad_.left_stick_x);
        mem.write_f32(buf_ptr + 0x10, vpad_.left_stick_y);
        mem.write_f32(buf_ptr + 0x14, vpad_.right_stick_x);
        mem.write_f32(buf_ptr + 0x18, vpad_.right_stick_y);
        // Accelerometer & Gyroscope (offsets 0x1C..0x34)
        mem.write_f32(buf_ptr + 0x1C, vpad_.accel_x);
        mem.write_f32(buf_ptr + 0x20, vpad_.accel_y);
        mem.write_f32(buf_ptr + 0x24, vpad_.accel_z);
        mem.write_f32(buf_ptr + 0x34, vpad_.gyro_x);
        mem.write_f32(buf_ptr + 0x38, vpad_.gyro_y);
        mem.write_f32(buf_ptr + 0x3C, vpad_.gyro_z);
        // Touch point (tpNormal at 0x54: x, y, touched, validity)
        mem.write16(buf_ptr + 0x54, vpad_.touch_x);
        mem.write16(buf_ptr + 0x56, vpad_.touch_y);
        mem.write16(buf_ptr + 0x58, vpad_.touch_active ? 1u : 0u);
        mem.write16(buf_ptr + 0x5A, 0u);

        if (err_ptr) mem.write32(err_ptr, 0); // VPAD_READ_SUCCESS
        ctx.gpr[3] = 1; // 1 sample returned
    };
}

void CafeOsRuntime::register_gx2() {
    handlers_["gx2::GX2Init"] = [this](PpcCpuState& ctx, GuestMemory&) {
        if (gx2_) gx2_->init(ctx.gpr[3], 0x400000);
        ctx.gpr[3] = 0;
    };
    handlers_["gx2::GX2Shutdown"] = [this](PpcCpuState& ctx, GuestMemory&) {
        if (gx2_) gx2_->shutdown();
        ctx.gpr[3] = 0;
    };
    handlers_["gx2::GX2ClearColor"] = [this](PpcCpuState& ctx, GuestMemory&) {
        if (gx2_) {
            gx2_->set_clear_color(static_cast<float>(ctx.fpr[1].ps0),
                                  static_cast<float>(ctx.fpr[2].ps0),
                                  static_cast<float>(ctx.fpr[3].ps0),
                                  static_cast<float>(ctx.fpr[4].ps0));
        }
    };
    handlers_["gx2::GX2SetViewport"] = [this](PpcCpuState& ctx, GuestMemory&) {
        if (gx2_) {
            Gx2Viewport vp;
            vp.x      = static_cast<float>(ctx.fpr[1].ps0);
            vp.y      = static_cast<float>(ctx.fpr[2].ps0);
            vp.width  = static_cast<float>(ctx.fpr[3].ps0);
            vp.height = static_cast<float>(ctx.fpr[4].ps0);
            vp.near_z = static_cast<float>(ctx.fpr[5].ps0);
            vp.far_z  = static_cast<float>(ctx.fpr[6].ps0);
            gx2_->set_viewport(vp);
        }
    };
    handlers_["gx2::GX2DrawEx"] = [this](PpcCpuState& ctx, GuestMemory&) {
        if (gx2_) {
            gx2_->draw_ex(static_cast<Gx2PrimitiveMode>(ctx.gpr[3]), ctx.gpr[4], ctx.gpr[5]);
        }
    };
    handlers_["gx2::GX2SwapScanBuffers"] = [this](PpcCpuState&, GuestMemory&) {
        diag_.gx2_swaps++;
        if (gx2_) gx2_->swap_scan_buffers();
    };
    handlers_["gx2::GX2Flush"] = [](PpcCpuState&, GuestMemory&) {};
    handlers_["gx2::GX2WaitForVsync"] = [](PpcCpuState&, GuestMemory&) {};
}

void CafeOsRuntime::register_sndcore2() {
    handlers_["sndcore2::AXInit"] = [](PpcCpuState& ctx, GuestMemory&) { ctx.gpr[3] = 0; };
    handlers_["sndcore2::AXInitWithParams"] = [](PpcCpuState& ctx, GuestMemory&) { ctx.gpr[3] = 0; };
    handlers_["sndcore2::AXQuit"] = [](PpcCpuState& ctx, GuestMemory&) { ctx.gpr[3] = 0; };
    handlers_["sndcore2::AXIsInit"] = [](PpcCpuState& ctx, GuestMemory&) { ctx.gpr[3] = 1; };
}

void CafeOsRuntime::register_proc_ui() {
    handlers_["proc_ui::ProcUIInit"] = [](PpcCpuState&, GuestMemory&) {};
    handlers_["proc_ui::ProcUIProcessMessages"] = [this](PpcCpuState& ctx, GuestMemory&) {
        // 0 = PROCUI_STATUS_IN_FOREGROUND, 3 = PROCUI_STATUS_EXITING
        ctx.gpr[3] = proc_ui_running_ ? 0u : 3u;
    };
    handlers_["proc_ui::ProcUIShutdown"] = [this](PpcCpuState&, GuestMemory&) {
        proc_ui_running_ = false;
    };
}

void CafeOsRuntime::register_nn_save() {
    handlers_["nn_save::SAVEInit"] = [](PpcCpuState& ctx, GuestMemory&) { ctx.gpr[3] = 0; };
    handlers_["nn_save::SAVEShutdown"] = [](PpcCpuState&, GuestMemory&) {};
    handlers_["nn_save::SAVEInitSaveDir"] = [](PpcCpuState& ctx, GuestMemory&) { ctx.gpr[3] = 0; };
}

} // namespace unative
