#pragma once

#include <string>
#include "unative/ppc/ppc_cfg.hpp"
#include "unative/rpx/rpx_loader.hpp"

namespace unative {

struct CppLiftOptions {
    std::string namespace_name = "recomp_game";
    bool emit_comments = true;
    bool emit_dispatch_table = true;
};

// Statically lifts an analyzed Wii U RPX/RPL module into portable, Clang -O3 optimizable C++20 source.
// Output links directly against libunative_core's Cafe OS HLE runtime and guest memory sandbox.
std::string lift_rpx_to_cpp(const RpxModule& mod, const PpcProgramCfg& cfg, const CppLiftOptions& opts = {});

} // namespace unative
