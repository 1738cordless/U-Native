#include "unative/cafe/runtime.hpp"

#include <cstdio>
#include <fstream>
#include <iomanip>
#include <iostream>
#include <map>
#include <string>

namespace {

void print_usage() {
    std::cout
        << "U Native CLI v0.10-alpha - Wii U (.wua) Static Recompiler & Diagnostic Tool\n"
        << "Usage:\n"
        << "  unative-cli inspect <game.wua>                 Inspect .wua metadata, RPX imports & PPC coverage\n"
        << "  unative-cli audit   <game.wua>                 Print full unknown (op,xo) & missing Cafe OS imports\n"
        << "  unative-cli lift    <game.wua> <output.cpp>    Statically lift RPX PowerPC code to C++20\n"
        << "  unative-cli run     <game.wua> [max_steps]     Run headless AOT diagnostic execution\n";
}

} // namespace

int main(int argc, char** argv) {
    if (argc < 3) {
        print_usage();
        return 1;
    }

    const std::string cmd = argv[1];
    const std::string wua_path = argv[2];

    unative::UNativeSession session;
    auto build_res = session.load_and_compile_wua(wua_path);
    if (!build_res) {
        std::cerr << "[ERROR] " << build_res.error_message << "\n";
        return 2;
    }

    const auto& s = *build_res.value;
    const double coverage = (s.analysis.total_instructions > 0)
                                ? (100.0 * static_cast<double>(s.analysis.decoded_instructions) /
                                   static_cast<double>(s.analysis.total_instructions))
                                : 100.0;

    std::cout << "=== U Native Build Report ===\n"
              << "Title:        " << s.metadata.title_name << "\n"
              << "Title ID:     " << s.metadata.title_id << " (v" << s.metadata.title_version << ")\n"
              << "Publisher:    " << (s.metadata.publisher.empty() ? "Unknown" : s.metadata.publisher) << "\n"
              << "Update/DLC:   update=" << (s.metadata.has_update ? "yes" : "no")
              << ", dlc=" << (s.metadata.has_dlc ? "yes" : "no") << "\n"
              << "Main RPX:     " << s.metadata.main_rpx_path << " (" << s.rpx_size_bytes << " bytes)\n"
              << "RPX Sections: " << s.rpx_sections << " | Imports: " << s.rpx_imports << "\n"
              << "Functions:    " << s.analysis.function_count << "\n"
              << "Instructions: " << s.analysis.decoded_instructions << "/" << s.analysis.total_instructions
              << " decoded (" << std::fixed << std::setprecision(2) << coverage << "%)\n"
              << "AOT Time:     " << s.aot.compile_time_ms << " ms\n";

    if (cmd == "inspect") {
        std::cout << "\nSections (ALLOC/IMPORT):\n";
        for (const auto& sec : session.rpx().sections) {
            if ((sec.flags & unative::SHF_ALLOC_ELF) || sec.type == unative::SHT_RPL_IMPORTS) {
                char buf[128];
                std::snprintf(buf, sizeof(buf), "  [%2u] %-24s type=0x%08X flags=0x%08X va=0x%08X sz=0x%08X",
                              sec.index, sec.name.c_str(), sec.type, sec.flags, sec.vaddr, sec.size);
                std::cout << buf << "\n";
            }
        }
        std::cout << "\nSample Imports (first 10):\n";
        for (size_t i = 0; i < session.rpx().imports.size() && i < 10; ++i) {
            const auto& imp = session.rpx().imports[i];
            char buf[128];
            std::snprintf(buf, sizeof(buf), "  0x%08X -> %s::%s (data=%d)",
                          imp.stub_vaddr, imp.module_name.c_str(), imp.symbol_name.c_str(), imp.is_data ? 1 : 0);
            std::cout << buf << "\n";
        }
        if (!s.analysis.unknown_primary_opcodes.empty()) {
            std::cout << "\nUnknown Primary Opcodes:\n";
            for (const auto& [op, cnt] : s.analysis.unknown_primary_opcodes) {
                std::cout << "  opcode " << op << ": " << cnt << " occurrences\n";
            }
        }
        return 0;
    }

    if (cmd == "audit") {
        std::map<std::pair<uint32_t, uint32_t>, std::pair<size_t, uint32_t>> unk_xo;
        for (const auto& fn : session.cfg().functions) {
            for (const auto& in : fn.instructions) {
                if (in.op == unative::PpcOpcode::Unknown) {
                    const uint32_t prim = (in.raw >> 26) & 0x3Fu;
                    const uint32_t xo = (in.raw >> 1) & 0x3FFu;
                    auto& e = unk_xo[{prim, xo}];
                    e.first++;
                    if (e.second == 0) e.second = in.raw;
                }
            }
        }
        std::cout << "\nUnknown (primary, xo10) Breakdown:\n";
        for (const auto& [k, v] : unk_xo) {
            char hex[16];
            std::snprintf(hex, sizeof(hex), "0x%08X", v.second);
            std::cout << "  prim=" << k.first << " xo10=" << k.second << " (xo5=" << (k.second & 31)
                      << ") count=" << v.first << " sample=" << hex << "\n";
        }
        std::cout << "\n" << session.generate_full_diagnostic_report() << "\n";
        return 0;
    }

    if (cmd == "disasm") {
        if (argc < 4) {
            std::cerr << "[ERROR] Usage: unative-cli disasm <game.wua> <hex_addr> [count]\n";
            return 1;
        }
        const uint32_t start = static_cast<uint32_t>(std::stoul(argv[3], nullptr, 16));
        const uint32_t count = (argc >= 5) ? static_cast<uint32_t>(std::stoul(argv[4])) : 24u;
        for (uint32_t i = 0; i < count; ++i) {
            const uint32_t va = start + i * 4;
            const uint32_t raw = session.memory().read32(va);
            const auto in = unative::decode_ppc(raw, va);
            char buf[200];
            std::snprintf(buf, sizeof(buf), "  0x%08X: %08X  %s",
                          va, raw, unative::format_ppc_insn(in).c_str());
            std::cout << buf << "\n";
        }
        return 0;
    }

    if (cmd == "lift") {
        if (argc < 4) {
            std::cerr << "[ERROR] Missing output .cpp path\n";
            return 1;
        }
        auto cpp_res = session.export_lifted_cpp();
        if (!cpp_res) {
            std::cerr << "[ERROR] " << cpp_res.error_message << "\n";
            return 3;
        }
        std::ofstream ofs(argv[3], std::ios::binary);
        ofs << *cpp_res.value;
        std::cout << "Wrote lifted C++20 source (" << cpp_res.value->size() << " bytes) to " << argv[3] << "\n";
        return 0;
    }

    if (cmd == "run" || cmd == "trace") {
        uint64_t max_steps = 1'000'000;
        if (argc >= 4) max_steps = std::stoull(argv[3]);
        if (cmd == "trace") {
            session.cafe_os_mut().set_trace_hle(true);
            session.gx2_mut().set_trace_draws(true);
        }
        unative::VulkanConfig vk_cfg{};
        session.attach_graphics(nullptr, vk_cfg);
        auto run_res = session.run(max_steps);
        const auto& diag = session.cafe_os().diagnostics();
        const auto& c = session.cpu();
        char regbuf[160];
        std::snprintf(regbuf, sizeof(regbuf),
                      "PC=0x%08X LR=0x%08X SP=0x%08X r3=0x%08X r4=0x%08X r5=0x%08X",
                      c.pc, c.lr, c.gpr[1], c.gpr[3], c.gpr[4], c.gpr[5]);
        std::cout << "\n=== Execution Summary ===\n"
                  << "Instructions executed: " << c.instructions_executed << "\n"
                  << "CPU State:             " << regbuf << "\n"
                  << "HLE calls:             " << diag.total_hle_calls << "\n"
                  << "GX2 frames swapped:    " << diag.gx2_swaps << "\n"
                  << "GX2 draws / verts:     " << session.gx2().stats().draw_calls << " / "
                  << session.gx2().stats().vertices_submitted << "\n"
                  << "Audio PCM frames:      " << session.audio().frames_submitted()
                  << " (non-silent=" << session.audio().nonzero_frames() << ")\n"
                  << "FS reads from .wua:    " << diag.fs_reads << "\n";
        if (cmd == "trace") {
            const auto tail = session.cafe_os().recent_hle_trace();
            std::cout << "\nLast " << tail.size() << " HLE calls:\n";
            for (const auto& line : tail) {
                std::cout << "  " << line << "\n";
            }
        }
        if (!diag.missing_imports.empty()) {
            std::cout << "Missing Cafe OS imports:\n";
            for (const auto& [sym, cnt] : diag.missing_imports) {
                std::cout << "  - " << sym << " (" << cnt << "x)\n";
            }
        }
        if (!run_res) {
            std::cerr << "[WARN] " << run_res.error_message << "\n";
        }
        return 0;
    }

    print_usage();
    return 1;
}
