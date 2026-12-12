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

struct SpirvModule {
    LatteShaderStage stage = LatteShaderStage::Vertex;
    std::vector<uint32_t> words; // Valid Vulkan 1.3 SPIR-V binary words
    uint64_t source_hash = 0;
};

// Clean-room AMD R700 (Wii U Latte GPU) shader analyzer & SPIR-V binary emitter.
// Generates valid Vulkan 1.3 SPIR-V modules directly (no runtime glslang dependency needed on Android!).
class LatteToSpirvCompiler {
public:
    // Translates a Wii U Latte shader bytecode buffer into Vulkan SPIR-V words.
    Result<SpirvModule> compile(std::span<const uint8_t> latte_bytecode, LatteShaderStage stage) const;

    // Generates a verified minimal passthrough SPIR-V shader (used for swapchain present / clear fallback).
    static SpirvModule create_fullscreen_passthrough(LatteShaderStage stage);
};

} // namespace unative
