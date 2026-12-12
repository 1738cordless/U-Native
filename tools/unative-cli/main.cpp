#include "unative/cafe/runtime.hpp"

#include <cstdio>
#include <fstream>
#include <iomanip>
#include <iostream>
#include <string>

namespace {

void print_usage() {
    std::cout
        << "U Native CLI v0.1.0 - Wii U (.wua) Static Recompiler & Diagnostic Tool\n"
        << "Usage:\n"
        << "  unative-cli inspect <game.wua>                 Inspect .wua metadata, RPX imports & PPC coverage\n"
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
        if (!s.analysis.unknown_primary_opcodes.empty()) {
            std::cout << "\nUnknown Primary Opcodes:\n";
            for (const auto& [op, cnt] : s.analysis.unknown_primary_opcodes) {
                std::cout << "  opcode " << op << ": " << cnt << " occurrences\n";
            }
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

    if (cmd == "run") {
        uint64_t max_steps = 1'000'000;
        if (argc >= 4) max_steps = std::stoull(argv[3]);
        unative::VulkanConfig vk_cfg{};
        session.attach_graphics(nullptr, vk_cfg);
        auto run_res = session.run(max_steps);
        const auto& diag = session.cafe_os().diagnostics();
        std::cout << "\n=== Execution Summary ===\n"
                  << "Instructions executed: " << session.cpu().instructions_executed << "\n"
                  << "HLE calls:             " << diag.total_hle_calls << "\n"
                  << "GX2 frames swapped:    " << diag.gx2_swaps << "\n"
                  << "FS reads from .wua:    " << diag.fs_reads << "\n";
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
