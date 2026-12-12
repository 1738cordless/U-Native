#pragma once

#include <cstdint>
#include <span>
#include <string>
#include <vector>
#include "unative/common/types.hpp"

namespace unative {

enum class LatteShaderStage : uint8_t {
    Vertex = 0,
    Fragment = 1,
    Geometry = 2,
};

// Parsed structural summary of an AMD R700 / Wii U Latte GPU shader binary.
struct LatteShaderAnalysis {
    uint32_t cf_instructions = 0;
    uint32_t alu_clauses = 0;
    uint32_t tex_clauses = 0;
    uint32_t vtx_clauses = 0;
    uint32_t exports = 0;
    bool has_position_export = false;
    bool has_color_export = false;
    uint32_t max_param_export = 0;
};

struct SpirvModule {
    LatteShaderStage stage = LatteShaderStage::Vertex;
    std::vector<uint32_t> words; // Valid Vulkan 1.0 - 1.3 SPIR-V binary words
    uint64_t source_hash = 0;
    LatteShaderAnalysis analysis{};
};

// Clean-room AMD R700 (Wii U Latte GPU) shader parser & Vulkan SPIR-V binary emitter.
// Decodes R700 Control Flow (CF) clauses and emits valid Vulkan SPIR-V modules directly
// without any runtime glslang/shaderc dependency on Android.
class LatteToSpirvCompiler {
public:
    // Inspects raw AMD R700 Latte GPU bytecode (64-bit CF/ALU/TEX instruction stream).
    static LatteShaderAnalysis analyze_r700(std::span<const uint8_t> latte_bytecode);

    // Translates a Wii U Latte shader bytecode buffer into a valid Vulkan SPIR-V module.
    Result<SpirvModule> compile(std::span<const uint8_t> latte_bytecode, LatteShaderStage stage) const;

    // Generates a verified minimal SPIR-V graphics shader (Vertex: pos/color passthrough; Fragment: color output).
    static SpirvModule create_fullscreen_passthrough(LatteShaderStage stage);
};

} // namespace unative
