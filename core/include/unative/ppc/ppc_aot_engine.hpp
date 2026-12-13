#pragma once

#include <atomic>
#include <cstdint>
#include <functional>
#include <unordered_map>
#include <vector>
#include "unative/ppc/ppc_cfg.hpp"
#include "unative/ppc/ppc_decoder.hpp"
#include "unative/ppc/ppc_state.hpp"
#include "unative/rpx/rpx_loader.hpp"

namespace unative {

class GuestMemory;
class CafeOsRuntime;

struct AotCompilationReport {
    size_t functions_compiled = 0;
    size_t instructions_compiled = 0;
    size_t native_arm64_blocks = 0;
    size_t hle_trampolines = 0;
    size_t unsupported_opcodes = 0;
    double compile_time_ms = 0.0;
    bool used_native_arm64_codegen = false;
};

// On-device Ahead-Of-Time (AOT) compilation & execution engine.
// - Pre-decodes & compiles every RPX/RPL function upfront before gameplay starts.
// - On AArch64 Android/Linux, emits executable ARM64 machine code directly into
//   mprotected code pages for hot integer/ALU/branch blocks, paired with a
//   verified flat-bytecode executor for full PowerPC + Paired Singles coverage.
class PpcAotEngine {
public:
    PpcAotEngine();
    ~PpcAotEngine();

    PpcAotEngine(const PpcAotEngine&) = delete;
    PpcAotEngine& operator=(const PpcAotEngine&) = delete;

    // Compiles all functions in the RPX module ahead of time.
    AotCompilationReport compile_module(const RpxModule& mod, const PpcProgramCfg& cfg);

    // Appends a dynamically loaded .rpl module's imports & compiled functions without resetting main RPX.
    void append_module(const RpxModule& mod, const PpcProgramCfg& cfg);

    // Registers a dynamically resolved import trampoline (used by OSDynLoad_FindExport).
    void register_dynamic_import(uint32_t addr, const std::string& module_name,
                                 const std::string& symbol_name);

    // Executes starting at entry_addr until guest returns to sentinel LR (0xFFFFFFFC), hits max_steps, or stop_flag is set.
    VoidResult execute(uint32_t entry_addr, PpcCpuState& ctx, GuestMemory& mem, CafeOsRuntime& os,
                       uint64_t max_steps = 10'000'000,
                       const std::atomic<bool>* stop_flag = nullptr);

    // Runs a single guest function callback (e.g., AXDeviceFinalMixCallback) synchronously on a dedicated
    // sub-context without altering the cooperative Cafe OS thread table.
    void execute_callback(uint32_t entry_addr, PpcCpuState& sub_ctx, GuestMemory& mem, CafeOsRuntime& os,
                          uint64_t max_steps, const std::atomic<bool>* stop_flag = nullptr);

    [[nodiscard]] const AotCompilationReport& last_report() const noexcept { return report_; }

private:
    struct CompiledFunc {
        uint32_t start_addr = 0;
        uint32_t end_addr = 0;
        std::vector<PpcInsn> insns;
        std::unordered_map<uint32_t, size_t> addr_to_index;
        void* arm64_entry = nullptr; // Native ARM64 JIT/AOT leaf function pointer when available
    };

    struct FlatSegment {
        uint32_t base = 0;
        uint32_t end = 0;
        std::vector<PpcInsn> insns;
        std::vector<uint8_t> flags;        // 0=empty, 1=decoded PpcInsn, 2=native ARM64 basic block
        std::vector<void*> arm64_entries;  // O(1) native ARM64 entry pointer per slot (Android ARM64)
    };

    struct CodeSlab {
        void* ptr = nullptr;
        size_t size = 0;
        size_t used = 0;
    };

    std::vector<CompiledFunc> funcs_;
    std::unordered_map<uint32_t, size_t> func_by_addr_;
    std::unordered_map<uint32_t, RpxImportSymbol> imports_by_addr_;
    // O(1) flat decoded-instruction lookup table for hot main .text execution (avoids per-insn hash/binary search!)
    uint32_t flat_base_ = 0;
    uint32_t flat_end_ = 0;
    std::vector<PpcInsn> flat_insns_;
    std::vector<uint8_t> flat_flags_;       // 0=empty, 1=decoded PpcInsn, 2=native ARM64 basic block
    std::vector<void*> flat_arm64_entries_; // O(1) native ARM64 basic-block entry pointer
    // O(1) flat decoded-instruction segments for dynamically loaded .rpl modules (Unity C# assemblies, MK8 RPLs, etc.)
    std::vector<FlatSegment> rpl_segments_;
    uint32_t min_import_va_ = UINT32_MAX;
    uint32_t max_import_va_ = 0;
    uint32_t null_bctrl_recoveries_ = 0;
    bool in_callback_ = false;
    AotCompilationReport report_;

    // Executable memory slabs for native ARM64 AOT codegen on Android ARM64
    std::vector<CodeSlab> code_slabs_;

    void release_code_slabs();
    void emit_arm64_blocks_for_flat(uint32_t base, uint32_t end,
                                    const std::vector<PpcInsn>& insns,
                                    std::vector<uint8_t>& flags,
                                    std::vector<void*>& arm64_entries,
                                    size_t slab_bytes);
    bool eval_branch_cond(const PpcInsn& in, PpcCpuState& ctx) noexcept;
    void exec_single(const PpcInsn& in, PpcCpuState& ctx, GuestMemory& mem, CafeOsRuntime& os,
                     uint32_t& next_pc, bool& returned);
};

} // namespace unative
