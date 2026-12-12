#pragma once

#include <cstdint>
#include <set>
#include <string>
#include <unordered_map>
#include <vector>
#include "unative/ppc/ppc_decoder.hpp"
#include "unative/rpx/rpx_loader.hpp"

namespace unative {

struct PpcFunction {
    uint32_t start_addr = 0;
    uint32_t end_addr = 0;
    std::string name;
    std::vector<PpcInsn> instructions;
    std::set<uint32_t> internal_labels;
    std::set<uint32_t> callees;
    bool has_indirect_branch = false;
};

struct PpcAnalysisStats {
    size_t total_instructions = 0;
    size_t decoded_instructions = 0;
    size_t unknown_instructions = 0;
    size_t function_count = 0;
    size_t import_call_sites = 0;
    std::unordered_map<uint32_t, size_t> unknown_primary_opcodes;
};

struct PpcProgramCfg {
    std::vector<PpcFunction> functions;
    std::unordered_map<uint32_t, size_t> func_by_addr;
    PpcAnalysisStats stats;
};

// Statically analyzes all executable sections of an RPX/RPL module,
// discovering functions via entry point, exports, `bl` targets, and GHS prologues.
PpcProgramCfg analyze_rpx_cfg(const RpxModule& mod);

} // namespace unative
