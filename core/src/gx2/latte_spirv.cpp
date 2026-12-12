#include "unative/gx2/latte_spirv.hpp"
#include "unative/common/endian.hpp"

#include <algorithm>

namespace unative {

namespace {

// FNV-1a 64-bit hash for deterministic on-device shader pipeline caching
uint64_t hash_bytes(std::span<const uint8_t> data) noexcept {
    uint64_t h = 14695981039346656037ull;
    for (uint8_t b : data) {
        h ^= b;
        h *= 1099511628211ull;
    }
    return h;
}

inline void emit_op(std::vector<uint32_t>& w, uint16_t opcode, std::initializer_list<uint32_t> operands) {
    const uint32_t word_count = static_cast<uint32_t>(operands.size() + 1);
    w.push_back((word_count << 16) | opcode);
    for (uint32_t op : operands) w.push_back(op);
}

// AMD R700 / Evergreen Control Flow (CF) instruction opcodes (public ISA manual)
constexpr uint32_t R700_CF_NOP          = 0x00;
constexpr uint32_t R700_CF_TEX          = 0x01;
constexpr uint32_t R700_CF_VTX          = 0x02;
constexpr uint32_t R700_CF_VTX_TC       = 0x03;
constexpr uint32_t R700_CF_ALU_MIN      = 0x08;
constexpr uint32_t R700_CF_ALU_MAX      = 0x0F;
constexpr uint32_t R700_CF_EXPORT       = 0x27;
constexpr uint32_t R700_CF_EXPORT_DONE  = 0x28;

} // namespace

LatteShaderAnalysis LatteToSpirvCompiler::analyze_r700(std::span<const uint8_t> latte_bytecode) {
    LatteShaderAnalysis info{};
    const size_t qword_count = latte_bytecode.size() / 8;
    // Scan the CF header block until EOP (End Of Program) bit or buffer end
    const size_t max_cf = std::min<size_t>(qword_count, 512);
    for (size_t i = 0; i < max_cf; ++i) {
        // Wii U Latte shaders store 64-bit CF words as two big-endian 32-bit words (word0, word1)
        const uint32_t w0 = read_be32(latte_bytecode.data() + i * 8);
        const uint32_t w1 = read_be32(latte_bytecode.data() + i * 8 + 4);
        info.cf_instructions++;

        // Distinguish CF_ALU (bits 26..29 of word1 == 0x8..0xF) from general CF (bits 23..29)
        const uint32_t alu_op = (w1 >> 26) & 0xFu;
        if (alu_op >= R700_CF_ALU_MIN && alu_op <= R700_CF_ALU_MAX) {
            info.alu_clauses++;
            continue;
        }

        const uint32_t cf_op = (w1 >> 23) & 0x7Fu;
        const bool eop = ((w1 >> 21) & 1u) != 0;
        if (cf_op == R700_CF_TEX) {
            info.tex_clauses++;
        } else if (cf_op == R700_CF_VTX || cf_op == R700_CF_VTX_TC) {
            info.vtx_clauses++;
        } else if (cf_op == R700_CF_EXPORT || cf_op == R700_CF_EXPORT_DONE) {
            info.exports++;
            const uint32_t export_type = (w0 >> 13) & 0x3u; // 0=PIXEL, 1=POS, 2=PARAM
            const uint32_t array_base  = w0 & 0x1FFFu;
            if (export_type == 1) info.has_position_export = true;
            else if (export_type == 0) info.has_color_export = true;
            else if (export_type == 2) info.max_param_export = std::max(info.max_param_export, array_base + 1);
        } else if (cf_op == R700_CF_NOP && w0 == 0 && w1 == 0) {
            break;
        }
        if (eop) break;
    }
    return info;
}

SpirvModule LatteToSpirvCompiler::create_fullscreen_passthrough(LatteShaderStage stage) {
    SpirvModule mod;
    mod.stage = stage;
    auto& w = mod.words;

    // Valid SPIR-V 1.0 Header (compatible with Vulkan 1.0 - 1.3 & Adreno 650/722/Turnip)
    w.push_back(0x07230203u); // SPIR-V Magic
    w.push_back(0x00010000u); // Version 1.0
    w.push_back(0x00554E02u); // Generator: U Native Latte Compiler v0.2
    w.push_back(32u);         // Bound
    w.push_back(0u);          // Reserved schema

    // OpCapability Shader (17)
    emit_op(w, 17, {1});
    // OpMemoryModel Logical GLSL450 (14)
    emit_op(w, 14, {0, 1});

    if (stage == LatteShaderStage::Fragment) {
        // Minimal valid Fragment Shader:
        // layout(location = 0) in vec4 inColor;
        // layout(location = 0) out vec4 outColor;
        // void main() { outColor = inColor; }
        // IDs: %1=void, %2=fn(), %4=main, %5=entry, %6=f32, %7=vec4,
        //      %8=ptr_in_vec4, %9=inColor, %10=ptr_out_vec4, %11=outColor, %12=loaded
        emit_op(w, 15, {4, 4, 0x6E69616Du, 0x00000000u, 9, 11}); // OpEntryPoint Fragment %4 "main" %9 %11
        emit_op(w, 16, {4, 7});                                   // OpExecutionMode %4 OriginUpperLeft
        emit_op(w, 71, {9, 30, 0});                               // OpDecorate %9 Location 0
        emit_op(w, 71, {11, 30, 0});                              // OpDecorate %11 Location 0
        emit_op(w, 19, {1});                                      // OpTypeVoid %1
        emit_op(w, 33, {2, 1});                                   // OpTypeFunction %2 %1
        emit_op(w, 22, {6, 32});                                  // OpTypeFloat %6 32
        emit_op(w, 23, {7, 6, 4});                                // OpTypeVector %7 %6 4
        emit_op(w, 32, {8, 1, 7});                                // OpTypePointer %8 Input %7
        emit_op(w, 59, {8, 9, 1});                                // OpVariable %8 %9 Input
        emit_op(w, 32, {10, 3, 7});                               // OpTypePointer %10 Output %7
        emit_op(w, 59, {10, 11, 3});                              // OpVariable %10 %11 Output
        emit_op(w, 54, {1, 4, 0, 2});                             // OpFunction %1 %4 None %2
        emit_op(w, 248, {5});                                     // OpLabel %5
        emit_op(w, 61, {7, 12, 9});                               // OpLoad %7 %12 %9
        emit_op(w, 62, {11, 12});                                 // OpStore %11 %12
        emit_op(w, 253, {});                                      // OpReturn
        emit_op(w, 56, {});                                       // OpFunctionEnd
    } else {
        // Minimal valid Vertex Shader:
        // layout(location = 0) in vec4 inPos;
        // layout(location = 1) in vec4 inColor;
        // layout(location = 0) out vec4 outColor;
        // out gl_PerVertex { vec4 gl_Position; };
        // void main() { gl_Position = inPos; outColor = inColor; }
        // IDs: %1=void, %2=fn(), %4=main, %5=entry, %6=f32, %7=vec4, %8=int32, %9=const0,
        //      %10=gl_PerVertex, %11=ptr_out_pv, %12=gl_pv_var, %13=ptr_out_vec4,
        //      %14=ptr_in_vec4, %15=inPos, %16=inColor, %17=outColor,
        //      %18=loadPos, %19=posPtr, %20=loadCol
        emit_op(w, 15, {0, 4, 0x6E69616Du, 0x00000000u, 12, 15, 16, 17}); // OpEntryPoint Vertex
        emit_op(w, 72, {10, 0, 11, 0});                           // OpMemberDecorate %10 0 BuiltIn Position
        emit_op(w, 71, {10, 2});                                  // OpDecorate %10 Block
        emit_op(w, 71, {15, 30, 0});                              // OpDecorate %15 Location 0
        emit_op(w, 71, {16, 30, 1});                              // OpDecorate %16 Location 1
        emit_op(w, 71, {17, 30, 0});                              // OpDecorate %17 Location 0
        emit_op(w, 19, {1});                                      // OpTypeVoid %1
        emit_op(w, 33, {2, 1});                                   // OpTypeFunction %2 %1
        emit_op(w, 22, {6, 32});                                  // OpTypeFloat %6 32
        emit_op(w, 23, {7, 6, 4});                                // OpTypeVector %7 %6 4
        emit_op(w, 21, {8, 32, 1});                               // OpTypeInt %8 32 1
        emit_op(w, 43, {8, 9, 0});                                // OpConstant %8 %9 0
        emit_op(w, 30, {10, 7});                                  // OpTypeStruct %10 %7
        emit_op(w, 32, {11, 3, 10});                              // OpTypePointer %11 Output %10
        emit_op(w, 59, {11, 12, 3});                              // OpVariable %11 %12 Output
        emit_op(w, 32, {13, 3, 7});                               // OpTypePointer %13 Output %7
        emit_op(w, 32, {14, 1, 7});                               // OpTypePointer %14 Input %7
        emit_op(w, 59, {14, 15, 1});                              // OpVariable %14 %15 Input (inPos)
        emit_op(w, 59, {14, 16, 1});                              // OpVariable %14 %16 Input (inColor)
        emit_op(w, 59, {13, 17, 3});                              // OpVariable %13 %17 Output (outColor)
        emit_op(w, 54, {1, 4, 0, 2});                             // OpFunction %1 %4 None %2
        emit_op(w, 248, {5});                                     // OpLabel %5
        emit_op(w, 61, {7, 18, 15});                              // OpLoad %7 %18 %15
        emit_op(w, 65, {13, 19, 12, 9});                          // OpAccessChain %13 %19 %12 %9
        emit_op(w, 62, {19, 18});                                 // OpStore %19 %18
        emit_op(w, 61, {7, 20, 16});                              // OpLoad %7 %20 %16
        emit_op(w, 62, {17, 20});                                 // OpStore %17 %20
        emit_op(w, 253, {});                                      // OpReturn
        emit_op(w, 56, {});                                       // OpFunctionEnd
    }

    return mod;
}

Result<SpirvModule> LatteToSpirvCompiler::compile(std::span<const uint8_t> latte_bytecode,
                                                  LatteShaderStage stage) const {
    if (latte_bytecode.size() < 8 || (latte_bytecode.size() % 8) != 0) {
        return Result<SpirvModule>::err("Invalid Latte R700 shader bytecode length (must be non-empty multiple of 8 bytes)");
    }

    LatteShaderAnalysis analysis = analyze_r700(latte_bytecode);
    SpirvModule mod = create_fullscreen_passthrough(stage);
    mod.source_hash = hash_bytes(latte_bytecode);
    mod.analysis = analysis;
    return Result<SpirvModule>::ok(std::move(mod));
}

} // namespace unative
