#include "unative/cafe/runtime.hpp"
#include "unative/ppc/ppc_lifter_cpp.hpp"

#include <cstdio>
#include <iomanip>
#include <map>
#include <sstream>

namespace unative {

UNativeSession::UNativeSession() {
    cafe_os_.attach_wua(&archive_);
    cafe_os_.attach_gx2(&gx2_);
    cafe_os_.attach_audio(&audio_);
    cafe_os_.set_dynload_registrar([this, next_dyn_tramp = 0x03FC0000u](const std::string& mod, const std::string& sym) mutable -> uint32_t {
        const uint32_t va = next_dyn_tramp;
        next_dyn_tramp += 8;
        aot_.register_dynamic_import(va, mod, sym);
        return va;
    });
    cafe_os_.set_rpl_loader([this](const std::string& mod_name, CafeOsRuntime::RplExportMap& out_exports) -> bool {
        if (!archive_.is_open()) return false;
        // Case-insensitive search for <mod_name>.rpl inside code/
        std::string target_lower = mod_name + ".rpl";
        for (char& c : target_lower) c = static_cast<char>(std::tolower(static_cast<unsigned char>(c)));
        std::string found_path;
        for (const auto& f : archive_.list_virtual_dir("code")) {
            std::string fl = f;
            for (char& c : fl) c = static_cast<char>(std::tolower(static_cast<unsigned char>(c)));
            if (fl == target_lower) {
                found_path = "code/" + f;
                break;
            }
        }
        if (found_path.empty()) return false;

        auto rpl_bytes = archive_.read_virtual_file(found_path);
        if (!rpl_bytes) return false;

        const uint32_t text_rb = next_rpl_text_rebase_;
        const uint32_t data_rb = next_rpl_data_rebase_;
        auto rpl_res = parse_rpx_module(*rpl_bytes.value, found_path, text_rb, data_rb);
        if (!rpl_res) {
            Logger::warn("OSDynLoad", "Failed to parse RPL '" + found_path + "': " + rpl_res.error_message);
            return false;
        }
        next_rpl_text_rebase_ += 0x01000000u; // 16 MiB stride per loaded RPL code
        next_rpl_data_rebase_ += 0x00400000u; // 4 MiB stride per loaded RPL data

        const RpxModule& rpl = *rpl_res.value;
        for (const auto& sec : rpl.sections) {
            if ((sec.flags & SHF_ALLOC_ELF) && sec.vaddr != 0 && sec.size > 0) {
                const bool writable = (sec.flags & SHF_WRITE_ELF) != 0 || sec.type == SHT_RPL_IMPORTS;
                const bool exec = (sec.flags & SHF_EXECINSTR_ELF) != 0;
                memory_.map_region(sec.vaddr, sec.size, writable, exec, rpl.name + ":" + sec.name);
                if (!sec.data.empty()) {
                    memory_.write_bytes(sec.vaddr, sec.data);
                }
            }
        }

        auto rpl_cfg = analyze_rpx_cfg(rpl);
        aot_.append_module(rpl, rpl_cfg);

        for (const auto& exp : rpl.exports) {
            if (!exp.symbol_name.empty() && exp.vaddr != 0) {
                out_exports[exp.symbol_name] = {exp.vaddr, exp.is_data};
            }
        }
        return true;
    });
    cafe_os_.set_guest_call_runner([this](uint32_t fn_va, uint32_t r3, uint32_t r4, uint32_t r5, uint32_t r6) {
        if (!fn_va) return;
        if (!audio_cb_stack_top_) {
            // Dedicated 64 KiB audio callback stack in reserved OS region (0xE00C0000..0xE00D0000)
            audio_cb_stack_top_ = 0xE00CFF80u;
        }
        PpcCpuState sub{};
        sub.gpr[1] = audio_cb_stack_top_;
        sub.gpr[2] = rpx_.file_info.sda2_base;
        sub.gpr[13] = rpx_.file_info.sda_base;
        sub.gpr[3] = r3;
        sub.gpr[4] = r4;
        sub.gpr[5] = r5;
        sub.gpr[6] = r6;
        aot_.execute_callback(fn_va, sub, memory_, cafe_os_, 250'000, &stop_requested_);
    });
    gx2_.set_swap_callback([this](const Gx2State& state) {
        if (vulkan_.is_ready()) {
            vulkan_.present_frame(state);
        }
    });
}

UNativeSession::~UNativeSession() {
    audio_.shutdown();
    vulkan_.shutdown();
}

Result<BuildSummary> UNativeSession::load_and_compile_wua(const std::string& wua_path) {
    auto open_res = archive_.open(wua_path);
    if (!open_res) {
        return Result<BuildSummary>::err(open_res.error_message);
    }
    return compile_opened_archive();
}

Result<BuildSummary> UNativeSession::load_and_compile_wua_fd(int fd, const std::string& display_name) {
    auto open_res = archive_.open_from_fd(fd, display_name);
    if (!open_res) {
        return Result<BuildSummary>::err(open_res.error_message);
    }
    return compile_opened_archive();
}

Result<BuildSummary> UNativeSession::load_and_compile_directory(const std::string& build_dir) {
    auto open_res = archive_.open_directory(build_dir);
    if (!open_res) {
        return Result<BuildSummary>::err(open_res.error_message);
    }
    return compile_opened_archive();
}

Result<BuildSummary> UNativeSession::build_wua_to_directory(
    const std::string& wua_path,
    const std::string& out_dir,
    const BuildProgressCallback& on_progress) {
    auto emit = [&](int stage, float prog, uint64_t fd_done, uint64_t fd_tot,
                    uint64_t b_done, uint64_t b_tot, const std::string& detail) {
        if (on_progress) {
            on_progress(BuildProgressInfo{stage, prog, fd_done, fd_tot, b_done, b_tot, detail});
        }
    };
    emit(0, 0.02f, 0, 0, 0, 0, "Opening .wua archive...");
    auto open_res = archive_.open(wua_path);
    if (!open_res) return Result<BuildSummary>::err(open_res.error_message);

    emit(1, 0.05f, 0, 0, 0, 0, "Unpacking game files to build folder...");
    auto ext_res = archive_.extract_to_directory(
        out_dir,
        [&](uint64_t f_done, uint64_t f_tot, uint64_t b_done, uint64_t b_tot, const std::string& cur) {
            const float frac = (b_tot > 0) ? (static_cast<float>(b_done) / static_cast<float>(b_tot))
                                           : (f_tot > 0 ? static_cast<float>(f_done) / static_cast<float>(f_tot) : 1.0f);
            emit(1, 0.05f + 0.70f * frac, f_done, f_tot, b_done, b_tot, cur);
        });
    if (!ext_res) return Result<BuildSummary>::err(ext_res.error_message);

    emit(2, 0.78f, 0, 0, 0, 0, "Loading standalone package & parsing RPX...");
    auto dir_res = archive_.open_directory(out_dir);
    if (!dir_res) return Result<BuildSummary>::err(dir_res.error_message);

    emit(3, 0.86f, 0, 0, 0, 0, "Building native PowerPC -> ARM64 code...");
    auto build_res = compile_opened_archive();
    if (build_res) {
        emit(4, 1.0f, 0, 0, 0, 0, "Build complete");
    }
    return build_res;
}

Result<BuildSummary> UNativeSession::build_wua_to_directory_fd(
    int fd,
    const std::string& display_name,
    const std::string& out_dir,
    const BuildProgressCallback& on_progress) {
    auto emit = [&](int stage, float prog, uint64_t fd_done, uint64_t fd_tot,
                    uint64_t b_done, uint64_t b_tot, const std::string& detail) {
        if (on_progress) {
            on_progress(BuildProgressInfo{stage, prog, fd_done, fd_tot, b_done, b_tot, detail});
        }
    };
    emit(0, 0.02f, 0, 0, 0, 0, "Opening " + display_name + "...");
    auto open_res = archive_.open_from_fd(fd, display_name);
    if (!open_res) return Result<BuildSummary>::err(open_res.error_message);

    emit(1, 0.05f, 0, 0, 0, 0, "Unpacking game files to build folder...");
    auto ext_res = archive_.extract_to_directory(
        out_dir,
        [&](uint64_t f_done, uint64_t f_tot, uint64_t b_done, uint64_t b_tot, const std::string& cur) {
            const float frac = (b_tot > 0) ? (static_cast<float>(b_done) / static_cast<float>(b_tot))
                                           : (f_tot > 0 ? static_cast<float>(f_done) / static_cast<float>(f_tot) : 1.0f);
            emit(1, 0.05f + 0.70f * frac, f_done, f_tot, b_done, b_tot, cur);
        });
    if (!ext_res) return Result<BuildSummary>::err(ext_res.error_message);

    emit(2, 0.78f, 0, 0, 0, 0, "Loading standalone package & parsing RPX...");
    auto dir_res = archive_.open_directory(out_dir);
    if (!dir_res) return Result<BuildSummary>::err(dir_res.error_message);

    emit(3, 0.86f, 0, 0, 0, 0, "Building native PowerPC -> ARM64 code...");
    auto build_res = compile_opened_archive();
    if (build_res) {
        emit(4, 1.0f, 0, 0, 0, 0, "Build complete");
    }
    return build_res;
}

Result<BuildSummary> UNativeSession::compile_opened_archive() {
    auto rpx_bytes = archive_.read_main_rpx();
    if (!rpx_bytes) {
        return Result<BuildSummary>::err(rpx_bytes.error_message);
    }

    auto mod_res = parse_rpx_module(*rpx_bytes.value, archive_.metadata().main_rpx_path);
    if (!mod_res) {
        return Result<BuildSummary>::err(mod_res.error_message);
    }
    rpx_ = std::move(*mod_res.value);

    // Map all allocatable RPX sections into 32-bit Wii U guest memory
    memory_.reset();
    for (const auto& sec : rpx_.sections) {
        if ((sec.flags & SHF_ALLOC_ELF) && sec.vaddr != 0 && sec.size > 0) {
            const bool writable = (sec.flags & SHF_WRITE_ELF) != 0 || sec.type == SHT_RPL_IMPORTS;
            const bool exec = (sec.flags & SHF_EXECINSTR_ELF) != 0;
            memory_.map_region(sec.vaddr, sec.size, writable, exec, sec.name);
            if (!sec.data.empty()) {
                memory_.write_bytes(sec.vaddr, sec.data);
            }
        }
    }

    // Wire .dimport_* global data/function-pointer slots (e.g. coreinit::MEMAllocFromDefaultHeap)
    // Allocate a clean synthetic HLE trampoline for each data-imported function pointer so indirect calls work!
    uint32_t synth_tramp_va = 0x03F80000u;
    const size_t initial_import_count = rpx_.imports.size();
    for (size_t i = 0; i < initial_import_count; ++i) {
        const auto imp = rpx_.imports[i]; // copy by value before push_back
        if (!imp.is_data) continue;
        if (imp.module_name == "coreinit" &&
            (imp.symbol_name == "MEMAllocFromDefaultHeap" ||
             imp.symbol_name == "MEMAllocFromDefaultHeapEx" ||
             imp.symbol_name == "MEMFreeToDefaultHeap")) {
            RpxImportSymbol fimp;
            fimp.module_name = imp.module_name;
            fimp.symbol_name = imp.symbol_name;
            fimp.stub_vaddr = synth_tramp_va;
            fimp.original_vaddr = synth_tramp_va;
            fimp.is_data = false;
            memory_.write32(imp.stub_vaddr, synth_tramp_va);
            const size_t new_idx = rpx_.imports.size();
            rpx_.imports.push_back(std::move(fimp));
            rpx_.import_by_vaddr[synth_tramp_va] = new_idx;
            synth_tramp_va += 8;
        } else if (imp.module_name == "coreinit" && imp.symbol_name == "__ghs_flock_ptr") {
            const uint32_t lock_buf = memory_.alloc_heap(256, 16);
            memory_.write32(imp.stub_vaddr, lock_buf);
        }
    }

    // Initialize main OSThread struct in guest memory (0xE0001000) for OSGetCurrentThread()
    // Public WUT coreinit/thread.h layout:
    //   +0x000 OSContext (gpr[0..31] at +0x008..+0x084)
    //   +0x320 tag ("tHrD"), +0x324 state (2=RUNNING), +0x394 stackStart (top), +0x398 stackEnd (bottom)
    constexpr uint32_t MAIN_THREAD_VA = 0xE0001000u;
    memory_.write32(MAIN_THREAD_VA + 0x000, 0x4F53436Fu); // "OSCo"
    memory_.write32(MAIN_THREAD_VA + 0x00C, GuestMemory::STACK_TOP - 64); // gpr[1] (SP)
    memory_.write32(MAIN_THREAD_VA + 0x320, 0x74487244u); // "tHrD" tag
    memory_.write8(MAIN_THREAD_VA + 0x324, 2u);           // OS_THREAD_STATE_RUNNING
    memory_.write32(MAIN_THREAD_VA + 0x394, GuestMemory::STACK_TOP);
    memory_.write32(MAIN_THREAD_VA + 0x398, GuestMemory::STACK_TOP - GuestMemory::STACK_SIZE);
    memory_.write32(MAIN_THREAD_VA + 0x5C4, 1); // Core 1 (Wii U main app core)

    cfg_ = analyze_rpx_cfg(rpx_);
    auto aot_report = aot_.compile_module(rpx_, cfg_);

    // Initialize Espresso CPU registers according to Cafe OS ABI
    cpu_ = {};
    cpu_.gpr[1] = GuestMemory::STACK_TOP - 64;     // Stack pointer (16-byte aligned)
    cpu_.gpr[2] = rpx_.file_info.sda2_base;        // Small Data Area 2 (r2)
    cpu_.gpr[13] = rpx_.file_info.sda_base;        // Small Data Area (r13)
    cpu_.pc = rpx_.entry_point;

    BuildSummary summary;
    summary.metadata = archive_.metadata();
    summary.analysis = cfg_.stats;
    summary.aot = aot_report;
    summary.rpx_size_bytes = rpx_bytes.value->size();
    summary.rpx_sections = rpx_.sections.size();
    summary.rpx_imports = rpx_.imports.size();
    return Result<BuildSummary>::ok(std::move(summary));
}

std::string UNativeSession::generate_full_diagnostic_report() const {
    auto hex32 = [](uint32_t v) {
        char b[16];
        std::snprintf(b, sizeof(b), "0x%08X", v);
        return std::string(b);
    };

    const auto& m = archive_.metadata();
    const auto& st = cfg_.stats;
    const auto& aot_r = aot_.last_report();
    const auto& diag = cafe_os_.diagnostics();
    const double cov = (st.total_instructions > 0)
                           ? (100.0 * static_cast<double>(st.decoded_instructions) /
                              static_cast<double>(st.total_instructions))
                           : 100.0;

    std::ostringstream out;
    out << "============================================================\n";
    out << " U NATIVE DIAGNOSTIC REPORT (v0.15-alpha)\n";
    out << "============================================================\n\n";

    out << "[1] TITLE METADATA (.wua)\n";
    out << "  Title Name:   " << (m.title_name.empty() ? "(none)" : m.title_name) << "\n";
    out << "  Title ID:     " << m.title_id << " (v" << m.title_version << ")\n";
    out << "  Product Code: " << m.product_code << " | SDK: " << m.sdk_version << "\n";
    out << "  Publisher:    " << m.publisher << "\n";
    out << "  Overlays:     Update=" << (m.has_update ? "Yes" : "No")
        << " | DLC=" << (m.has_dlc ? "Yes" : "No") << "\n";
    out << "  Main RPX:     " << m.main_rpx_path << "\n";
    out << "  Extra RPLs:   " << m.rpl_paths.size() << "\n";
    for (const auto& rpl : m.rpl_paths) {
        out << "    - " << rpl << "\n";
    }

    out << "\n[2] RPX STRUCTURE & POWERPC AOT ANALYSIS\n";
    out << "  Entry Point:       " << hex32(rpx_.entry_point) << "\n";
    out << "  SDA / SDA2:        " << hex32(rpx_.file_info.sda_base) << " / " << hex32(rpx_.file_info.sda2_base) << "\n";
    out << "  Sections:          " << rpx_.sections.size() << "\n";
    out << "  Functions Found:   " << st.function_count << "\n";
    out << "  PPC Coverage:      " << std::fixed << std::setprecision(2) << cov << "% ("
        << st.decoded_instructions << "/" << st.total_instructions << " decoded, "
        << st.unknown_instructions << " unknown)\n";
    out << "  Native ARM64 AOT:  " << aot_r.native_arm64_blocks << " blocks compiled in "
        << aot_r.compile_time_ms << " ms\n";

    if (!st.unknown_primary_opcodes.empty()) {
        out << "  Unknown Primary Opcodes:\n";
        std::map<uint32_t, size_t> ordered(st.unknown_primary_opcodes.begin(), st.unknown_primary_opcodes.end());
        for (const auto& [op, cnt] : ordered) {
            out << "    - primary_op=" << op << " (" << cnt << " occurrences)\n";
        }
    }

    out << "\n[3] STATIC CAFE OS IMPORT AUDIT (" << rpx_.imports.size() << " total imports)\n";
    std::map<std::string, std::vector<std::string>> impl_by_mod;
    std::map<std::string, std::vector<std::string>> miss_by_mod;
    for (const auto& imp : rpx_.imports) {
        if (cafe_os_.is_import_implemented(imp.module_name, imp.symbol_name)) {
            impl_by_mod[imp.module_name].push_back(imp.symbol_name);
        } else {
            miss_by_mod[imp.module_name].push_back(imp.symbol_name);
        }
    }
    size_t total_impl = 0, total_miss = 0;
    for (const auto& [_, syms] : impl_by_mod) total_impl += syms.size();
    for (const auto& [_, syms] : miss_by_mod) total_miss += syms.size();
    out << "  Implemented: " << total_impl << " | Missing: " << total_miss << "\n";
    for (const auto& [mod_name, syms] : miss_by_mod) {
        out << "  [MISSING] " << mod_name << " (" << syms.size() << " symbols):\n";
        for (size_t i = 0; i < syms.size() && i < 60; ++i) {
            out << "    - " << syms[i] << "\n";
        }
        if (syms.size() > 60) {
            out << "    ... (" << (syms.size() - 60) << " more)\n";
        }
    }

    out << "\n[4] RUNTIME EXECUTION & GPU STATE\n";
    out << "  GPU:               " << vulkan_.device_name() << " (" << vulkan_.driver_info() << ")\n";
    out << "  Instructions Exec: " << cpu_.instructions_executed << "\n";
    out << "  Halted:            " << (cpu_.halted ? "Yes" : "No") << "\n";
    out << "  CPU Regs:          PC=" << hex32(cpu_.pc) << " LR=" << hex32(cpu_.lr)
        << " SP(r1)=" << hex32(cpu_.gpr[1]) << " r3=" << hex32(cpu_.gpr[3])
        << " r4=" << hex32(cpu_.gpr[4]) << " r5=" << hex32(cpu_.gpr[5]) << "\n";
    out << "  HLE Calls:         " << diag.total_hle_calls
        << " | GX2 Frames: " << diag.gx2_swaps
        << " | FPS: " << std::fixed << std::setprecision(1) << vulkan_.current_fps()
        << " | GenFrames: " << vulkan_.generated_frames()
        << " | GX2 Draws: " << gx2_.stats().draw_calls
        << " | Vertices: " << gx2_.stats().vertices_submitted
        << " | Shaders Compiled: " << gx2_.stats().shader_compilations
        << " | Audio PCM Frames: " << audio_.frames_submitted()
        << " (active=" << audio_.nonzero_frames() << ")"
        << " | WUA FS Reads: " << diag.fs_reads << "\n";

    const auto missing_snap = cafe_os_.snapshot_missing_imports();
    if (!missing_snap.empty()) {
        out << "  Runtime Missing Imports Hit:\n";
        for (const auto& [sym, cnt] : missing_snap) {
            out << "    - " << sym << " (" << cnt << "x)\n";
        }
    }
    const auto reports_snap = cafe_os_.snapshot_os_reports();
    if (!reports_snap.empty()) {
        out << "  OSReport Output:\n";
        for (const auto& line : reports_snap) {
            out << "    > " << line << "\n";
        }
    }

    out << "\n[5] CHRONOLOGICAL CORE LOG TAIL\n";
    for (const auto& line : Logger::get_recent_logs(200)) {
        out << "  " << line << "\n";
    }
    out << "============================================================\n";
    return out.str();
}

Result<std::string> UNativeSession::export_lifted_cpp() const {
    if (cfg_.functions.empty()) {
        return Result<std::string>::err("No analyzed RPX module loaded");
    }
    return Result<std::string>::ok(lift_rpx_to_cpp(rpx_, cfg_));
}

VoidResult UNativeSession::attach_graphics(void* native_window, const VulkanConfig& config) {
    audio_.initialize(48000, 2);
    return vulkan_.initialize(native_window, config);
}

VoidResult UNativeSession::run(uint64_t max_steps) {
    if (rpx_.entry_point == 0) {
        return VoidResult::err("No RPX entry point loaded");
    }
    stop_requested_.store(false);

    // Cafe OS loader calls exported __preinit_user(&mem1Heap, &fgHeap, &mem2Heap) before _start.
    // Unity and custom-allocator Wii U titles rely on this to initialize their MEM1/MEM2 pools!
    for (const auto& exp : rpx_.exports) {
        if (exp.symbol_name == "__preinit_user" && !exp.is_data && exp.vaddr != 0) {
            constexpr uint32_t PREINIT_ARGS_VA = 0xE0003000u;
            memory_.write32(PREINIT_ARGS_VA + 0x0, 0xF4000000u); // MEM1 base heap handle
            memory_.write32(PREINIT_ARGS_VA + 0x4, 0xE0004000u); // FG base heap handle
            memory_.write32(PREINIT_ARGS_VA + 0x8, 0x18000000u); // MEM2 base heap handle
            cpu_.gpr[3] = PREINIT_ARGS_VA + 0x0;
            cpu_.gpr[4] = PREINIT_ARGS_VA + 0x4;
            cpu_.gpr[5] = PREINIT_ARGS_VA + 0x8;
            Logger::info("Runtime", "Executing RPX __preinit_user at 0x" + [&] {
                char b[16]; std::snprintf(b, sizeof(b), "%08X", exp.vaddr); return std::string(b);
            }());
            auto pre_res = aot_.execute(exp.vaddr, cpu_, memory_, cafe_os_, 2'000'000, &stop_requested_);
            if (!pre_res) {
                Logger::warn("Runtime", "__preinit_user ended with: " + pre_res.error_message);
            }
            if (stop_requested_.load(std::memory_order_relaxed)) {
                return VoidResult::ok();
            }
            // Reset stack & entry args for main _start
            cpu_.gpr[1] = GuestMemory::STACK_TOP - 64;
            cpu_.gpr[3] = 0;
            cpu_.gpr[4] = 0;
            cpu_.gpr[5] = 0;
            cpu_.halted = false;
            break;
        }
    }

    return aot_.execute(rpx_.entry_point, cpu_, memory_, cafe_os_, max_steps, &stop_requested_);
}

void UNativeSession::request_stop() {
    stop_requested_.store(true);
    cpu_.halted = true;
}

void UNativeSession::update_input(const VpadInputState& input) {
    cafe_os_.set_vpad_input(input);
}

void UNativeSession::resize_graphics(uint32_t width, uint32_t height) {
    vulkan_.resize(width, height);
}

} // namespace unative
