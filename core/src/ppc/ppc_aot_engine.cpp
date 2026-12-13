#include "unative/ppc/ppc_aot_engine.hpp"
#include "unative/cafe/cafe_os.hpp"
#include "unative/cafe/memory.hpp"
#include "unative/common/endian.hpp"

#include <algorithm>
#include <bit>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstring>

#if defined(__aarch64__) && (defined(__linux__) || defined(__ANDROID__))
#include <sys/mman.h>
#endif

namespace unative {

namespace {

constexpr uint32_t RETURN_SENTINEL_LR = 0xFFFFFFFCu;

inline uint32_t ppc_rotl_mask(uint32_t val, uint8_t sh, uint8_t mb, uint8_t me) noexcept {
    const uint32_t r = std::rotl(val, sh);
    const uint32_t m_start = 0xFFFFFFFFu >> mb;
    const uint32_t m_end = 0xFFFFFFFFu << (31u - me);
    const uint32_t mask = (mb <= me) ? (m_start & m_end) : (m_start | m_end);
    return r & mask;
}

inline uint32_t ppc_mask_only(uint8_t mb, uint8_t me) noexcept {
    const uint32_t m_start = 0xFFFFFFFFu >> mb;
    const uint32_t m_end = 0xFFFFFFFFu << (31u - me);
    return (mb <= me) ? (m_start & m_end) : (m_start | m_end);
}

#if defined(__aarch64__) && (defined(__linux__) || defined(__ANDROID__))
// Clean-room AArch64 AOT Basic-Block Compiler with Inline Fastmem:
// Signature: uint32_t block(PpcCpuState* ctx, uint8_t* const* page_table)
//   X0 = PpcCpuState* ctx
//   X1 = uint8_t* const* page_table (1M-entry 4 KiB fastmem table)
//   W0 (return) = exact number of PowerPC instructions executed before block end or fastmem bailout.
// Uses only AAPCS64 caller-saved scratch registers W9..W13 (X9..X13) -> zero stack frame, zero callee-save overhead!
inline void emit_u32(std::vector<uint32_t>& buf, uint32_t insn) { buf.push_back(insn); }

inline void emit_ldr_ctx32(std::vector<uint32_t>& buf, uint32_t wt, size_t byte_off) {
    // LDR Wt, [X0, #byte_off] (byte_off must be 4-byte aligned, < 16384)
    emit_u32(buf, 0xB9400000u | (static_cast<uint32_t>(byte_off >> 2) << 10) | (0u << 5) | (wt & 31u));
}

inline void emit_str_ctx32(std::vector<uint32_t>& buf, uint32_t wt, size_t byte_off) {
    // STR Wt, [X0, #byte_off]
    emit_u32(buf, 0xB9000000u | (static_cast<uint32_t>(byte_off >> 2) << 10) | (0u << 5) | (wt & 31u));
}

inline void emit_ldr_gpr(std::vector<uint32_t>& buf, uint32_t wt, uint8_t ppc_r) {
    emit_ldr_ctx32(buf, wt, static_cast<size_t>(ppc_r) * 4u);
}

inline void emit_str_gpr(std::vector<uint32_t>& buf, uint32_t wt, uint8_t ppc_r) {
    emit_str_ctx32(buf, wt, static_cast<size_t>(ppc_r) * 4u);
}

inline void emit_ldr_fpr(std::vector<uint32_t>& buf, uint32_t dt, uint8_t ppc_f) {
    // LDR Dt, [X0, #(offsetof(PpcCpuState, fpr) + ppc_f * 16)]
    const size_t off = offsetof(PpcCpuState, fpr) + static_cast<size_t>(ppc_f) * sizeof(PairedSingle);
    emit_u32(buf, 0xFD400000u | (static_cast<uint32_t>(off >> 3) << 10) | (0u << 5) | (dt & 31u));
}

inline void emit_str_fpr(std::vector<uint32_t>& buf, uint32_t dt, uint8_t ppc_f) {
    // STR Dt, [X0, #(offsetof(PpcCpuState, fpr) + ppc_f * 16)]
    const size_t off = offsetof(PpcCpuState, fpr) + static_cast<size_t>(ppc_f) * sizeof(PairedSingle);
    emit_u32(buf, 0xFD000000u | (static_cast<uint32_t>(off >> 3) << 10) | (0u << 5) | (dt & 31u));
}

inline void emit_mov_imm32(std::vector<uint32_t>& buf, uint32_t wt, uint32_t imm) {
    const uint32_t lo = imm & 0xFFFFu;
    const uint32_t hi = (imm >> 16) & 0xFFFFu;
    // MOVZ Wt, #lo
    emit_u32(buf, 0x52800000u | (lo << 5) | (wt & 31u));
    if (hi != 0) {
        // MOVK Wt, #hi, LSL #16
        emit_u32(buf, 0x72A00000u | (hi << 5) | (wt & 31u));
    }
}

inline bool is_arm64_block_supported(const PpcInsn& in) noexcept {
    if (in.rc) return false; // CR0-updating instructions stay on the exact C++ path
    switch (in.op) {
        case PpcOpcode::ADDI:
        case PpcOpcode::ADDIS:
        case PpcOpcode::ADD:
        case PpcOpcode::SUBF:
        case PpcOpcode::MULLW:
        case PpcOpcode::MULLI:
        case PpcOpcode::NEG:
        case PpcOpcode::OR:
        case PpcOpcode::ORC:
        case PpcOpcode::XOR:
        case PpcOpcode::AND:
        case PpcOpcode::ANDC:
        case PpcOpcode::NOR:
        case PpcOpcode::ORI:
        case PpcOpcode::ORIS:
        case PpcOpcode::XORI:
        case PpcOpcode::XORIS:
        case PpcOpcode::EXTSB:
        case PpcOpcode::EXTSH:
        case PpcOpcode::CNTLZW:
        case PpcOpcode::RLWINM:
        case PpcOpcode::MFSPR:
        case PpcOpcode::MTSPR:
            return in.spr == 8u || in.spr == 9u; // LR (8) & CTR (9)
        case PpcOpcode::LWZ:
        case PpcOpcode::LWZU:
        case PpcOpcode::LWZX:
        case PpcOpcode::STW:
        case PpcOpcode::STWU:
        case PpcOpcode::STWX:
        case PpcOpcode::LBZ:
        case PpcOpcode::LBZU:
        case PpcOpcode::LBZX:
        case PpcOpcode::STB:
        case PpcOpcode::STBU:
        case PpcOpcode::STBX:
        case PpcOpcode::LHZ:
        case PpcOpcode::LHZU:
        case PpcOpcode::LHZX:
        case PpcOpcode::LHA:
        case PpcOpcode::LHAU:
        case PpcOpcode::LHAX:
        case PpcOpcode::STH:
        case PpcOpcode::STHU:
        case PpcOpcode::STHX:
        case PpcOpcode::LFS:
        case PpcOpcode::LFSU:
        case PpcOpcode::LFSX:
        case PpcOpcode::STFS:
        case PpcOpcode::STFSU:
        case PpcOpcode::STFSX:
        case PpcOpcode::LFD:
        case PpcOpcode::LFDU:
        case PpcOpcode::LFDX:
        case PpcOpcode::STFD:
        case PpcOpcode::STFDU:
        case PpcOpcode::STFDX:
        case PpcOpcode::FMR:
        case PpcOpcode::FNEG:
        case PpcOpcode::FABS:
        case PpcOpcode::FADD:
        case PpcOpcode::FSUB:
        case PpcOpcode::FMUL:
        case PpcOpcode::FDIV:
        case PpcOpcode::FADDS:
        case PpcOpcode::FSUBS:
        case PpcOpcode::FMULS:
        case PpcOpcode::FDIVS:
        case PpcOpcode::FMADD:
        case PpcOpcode::FMSUB:
        case PpcOpcode::FMADDS:
        case PpcOpcode::FMSUBS:
            return true;
        default:
            return false;
    }
}
#endif

} // namespace

PpcAotEngine::PpcAotEngine() = default;

PpcAotEngine::~PpcAotEngine() {
    release_code_slabs();
}

void PpcAotEngine::release_code_slabs() {
#if defined(__aarch64__) && (defined(__linux__) || defined(__ANDROID__))
    for (auto& slab : code_slabs_) {
        if (slab.ptr) {
            munmap(slab.ptr, slab.size);
        }
    }
#endif
    code_slabs_.clear();
}

void PpcAotEngine::emit_arm64_blocks_for_flat(uint32_t base, uint32_t end,
                                              const std::vector<PpcInsn>& insns,
                                              std::vector<uint8_t>& flags,
                                              std::vector<void*>& arm64_entries,
                                              size_t slab_bytes) {
#if defined(__aarch64__) && (defined(__linux__) || defined(__ANDROID__))
    if (base >= end || insns.empty() || slab_bytes == 0) return;

    void* slab_mem = mmap(nullptr, slab_bytes, PROT_READ | PROT_WRITE,
                          MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
    if (slab_mem == MAP_FAILED) return;

    CodeSlab slab{slab_mem, slab_bytes, 0};
    arm64_entries.assign(insns.size(), nullptr);

    constexpr size_t OFF_LR  = offsetof(PpcCpuState, lr);
    constexpr size_t OFF_CTR = offsetof(PpcCpuState, ctr);
    static_assert((OFF_LR & 3u) == 0 && OFF_LR < 16384u);
    static_assert((OFF_CTR & 3u) == 0 && OFF_CTR < 16384u);

    std::vector<uint32_t> code;
    struct BailPatch {
        size_t br_idx;       // Index of B.HI or CBZ instruction to patch
        uint32_t done_count; // Exact PPC insns completed before this bailing insn
        bool is_cbz;         // true = CBZ X12, false = B.HI
    };
    std::vector<BailPatch> patches;
    code.reserve(512);
    patches.reserve(64);

    const size_t n_slots = insns.size();
    size_t i = 0;
    while (i < n_slots) {
        if (flags[i] != 1u || !is_arm64_block_supported(insns[i])) {
            ++i;
            continue;
        }
        // Scan maximal straight-line run of supported instructions (up to 96 insns per block)
        size_t len = 0;
        while (i + len < n_slots && len < 96u &&
               flags[i + len] == 1u &&
               is_arm64_block_supported(insns[i + len])) {
            ++len;
        }
        if (len < 2u) {
            i += std::max<size_t>(1u, len);
            continue;
        }

        code.clear();
        patches.clear();

        auto emit_fastmem_ea_and_lookup = [&](uint8_t ra, bool indexed, uint8_t rb, int32_t simm,
                                              uint32_t access_size, uint32_t done_count) {
            // Compute 32-bit guest EA into W9
            if (indexed) {
                if (ra == 0) {
                    emit_ldr_gpr(code, 9, rb);
                } else {
                    emit_ldr_gpr(code, 9, ra);
                    emit_ldr_gpr(code, 10, rb);
                    emit_u32(code, 0x0B0A0129u); // ADD W9, W9, W10
                }
            } else {
                if (ra == 0) {
                    emit_mov_imm32(code, 9, static_cast<uint32_t>(simm));
                } else {
                    emit_ldr_gpr(code, 9, ra);
                    if (simm != 0) {
                        emit_mov_imm32(code, 10, static_cast<uint32_t>(simm));
                        emit_u32(code, 0x0B0A0129u); // ADD W9, W9, W10
                    }
                }
            }
            // W10 = W9 >> 12 (page index, upper 32 bits of X10 guaranteed zero)
            emit_u32(code, 0x530C7D2Au); // LSR W10, W9, #12
            // W11 = W9 & 0xFFF (page offset, upper 32 bits of X11 guaranteed zero)
            emit_u32(code, 0x12002D2Bu); // AND W11, W9, #0xFFF
            if (access_size == 8u) {
                // CMP W11, #4088 (0xFF8); B.HI bailout
                emit_u32(code, 0x713FE17Fu);
                patches.push_back({code.size(), done_count, false});
                emit_u32(code, 0x54000008u); // placeholder B.HI
            } else if (access_size == 4u) {
                // CMP W11, #4092 (0xFFC); B.HI bailout
                emit_u32(code, 0x713FF17Fu);
                patches.push_back({code.size(), done_count, false});
                emit_u32(code, 0x54000008u); // placeholder B.HI
            } else if (access_size == 2u) {
                // CMP W11, #4094 (0xFFE); B.HI bailout
                emit_u32(code, 0x713FF97Fu);
                patches.push_back({code.size(), done_count, false});
                emit_u32(code, 0x54000008u); // placeholder B.HI
            }
            // X12 = page_table[X10] -> LDR X12, [X1, X10, LSL #3]
            emit_u32(code, 0xF86A782Cu);
            // CBZ X12, bailout
            patches.push_back({code.size(), done_count, true});
            emit_u32(code, 0xB400000Cu); // placeholder CBZ X12
        };

        for (size_t k = 0; k < len; ++k) {
            const auto& in = insns[i + k];
            const uint32_t done_k = static_cast<uint32_t>(k);
            switch (in.op) {
                case PpcOpcode::ADDI:
                    if (in.ra == 0) {
                        emit_mov_imm32(code, 9, static_cast<uint32_t>(in.simm));
                    } else {
                        emit_ldr_gpr(code, 9, in.ra);
                        if (in.simm != 0) {
                            emit_mov_imm32(code, 10, static_cast<uint32_t>(in.simm));
                            emit_u32(code, 0x0B0A0129u); // ADD W9, W9, W10
                        }
                    }
                    emit_str_gpr(code, 9, in.rd);
                    break;
                case PpcOpcode::ADDIS:
                    if (in.ra == 0) {
                        emit_mov_imm32(code, 9, in.uimm << 16);
                    } else {
                        emit_ldr_gpr(code, 9, in.ra);
                        if (in.uimm != 0) {
                            emit_mov_imm32(code, 10, in.uimm << 16);
                            emit_u32(code, 0x0B0A0129u); // ADD W9, W9, W10
                        }
                    }
                    emit_str_gpr(code, 9, in.rd);
                    break;
                case PpcOpcode::ADD:
                    emit_ldr_gpr(code, 9, in.ra);
                    emit_ldr_gpr(code, 10, in.rb);
                    emit_u32(code, 0x0B0A0129u); // ADD W9, W9, W10
                    emit_str_gpr(code, 9, in.rd);
                    break;
                case PpcOpcode::SUBF:
                    emit_ldr_gpr(code, 9, in.rb);
                    emit_ldr_gpr(code, 10, in.ra);
                    emit_u32(code, 0x4B0A0129u); // SUB W9, W9, W10
                    emit_str_gpr(code, 9, in.rd);
                    break;
                case PpcOpcode::MULLW:
                    emit_ldr_gpr(code, 9, in.ra);
                    emit_ldr_gpr(code, 10, in.rb);
                    emit_u32(code, 0x1B0A7D29u); // MUL W9, W9, W10
                    emit_str_gpr(code, 9, in.rd);
                    break;
                case PpcOpcode::MULLI:
                    emit_ldr_gpr(code, 9, in.ra);
                    emit_mov_imm32(code, 10, static_cast<uint32_t>(in.simm));
                    emit_u32(code, 0x1B0A7D29u); // MUL W9, W9, W10
                    emit_str_gpr(code, 9, in.rd);
                    break;
                case PpcOpcode::NEG:
                    emit_ldr_gpr(code, 9, in.ra);
                    emit_u32(code, 0x4B0903E9u); // NEG W9, W9 (SUB W9, WZR, W9)
                    emit_str_gpr(code, 9, in.rd);
                    break;
                case PpcOpcode::OR:
                    emit_ldr_gpr(code, 9, in.rd);
                    if (in.rd != in.rb) {
                        emit_ldr_gpr(code, 10, in.rb);
                        emit_u32(code, 0x2A0A0129u); // ORR W9, W9, W10
                    }
                    emit_str_gpr(code, 9, in.ra);
                    break;
                case PpcOpcode::ORC:
                    emit_ldr_gpr(code, 9, in.rd);
                    emit_ldr_gpr(code, 10, in.rb);
                    emit_u32(code, 0x2A2A0129u); // ORN W9, W9, W10
                    emit_str_gpr(code, 9, in.ra);
                    break;
                case PpcOpcode::XOR:
                    emit_ldr_gpr(code, 9, in.rd);
                    emit_ldr_gpr(code, 10, in.rb);
                    emit_u32(code, 0x4A0A0129u); // EOR W9, W9, W10
                    emit_str_gpr(code, 9, in.ra);
                    break;
                case PpcOpcode::AND:
                    emit_ldr_gpr(code, 9, in.rd);
                    if (in.rd != in.rb) {
                        emit_ldr_gpr(code, 10, in.rb);
                        emit_u32(code, 0x0A0A0129u); // AND W9, W9, W10
                    }
                    emit_str_gpr(code, 9, in.ra);
                    break;
                case PpcOpcode::ANDC:
                    emit_ldr_gpr(code, 9, in.rd);
                    emit_ldr_gpr(code, 10, in.rb);
                    emit_u32(code, 0x0A2A0129u); // BIC W9, W9, W10
                    emit_str_gpr(code, 9, in.ra);
                    break;
                case PpcOpcode::NOR:
                    emit_ldr_gpr(code, 9, in.rd);
                    if (in.rd != in.rb) {
                        emit_ldr_gpr(code, 10, in.rb);
                        emit_u32(code, 0x2A0A0129u); // ORR W9, W9, W10
                    }
                    emit_u32(code, 0x2A2903E9u); // MVN W9, W9 (ORN W9, WZR, W9)
                    emit_str_gpr(code, 9, in.ra);
                    break;
                case PpcOpcode::ORI:
                    if (!(in.rd == 0 && in.ra == 0 && in.uimm == 0)) {
                        emit_ldr_gpr(code, 9, in.rd);
                        if (in.uimm != 0) {
                            emit_mov_imm32(code, 10, in.uimm);
                            emit_u32(code, 0x2A0A0129u); // ORR W9, W9, W10
                        }
                        emit_str_gpr(code, 9, in.ra);
                    }
                    break;
                case PpcOpcode::ORIS:
                    emit_ldr_gpr(code, 9, in.rd);
                    if (in.uimm != 0) {
                        emit_mov_imm32(code, 10, in.uimm << 16);
                        emit_u32(code, 0x2A0A0129u); // ORR W9, W9, W10
                    }
                    emit_str_gpr(code, 9, in.ra);
                    break;
                case PpcOpcode::XORI:
                    emit_ldr_gpr(code, 9, in.rd);
                    if (in.uimm != 0) {
                        emit_mov_imm32(code, 10, in.uimm);
                        emit_u32(code, 0x4A0A0129u); // EOR W9, W9, W10
                    }
                    emit_str_gpr(code, 9, in.ra);
                    break;
                case PpcOpcode::XORIS:
                    emit_ldr_gpr(code, 9, in.rd);
                    if (in.uimm != 0) {
                        emit_mov_imm32(code, 10, in.uimm << 16);
                        emit_u32(code, 0x4A0A0129u); // EOR W9, W9, W10
                    }
                    emit_str_gpr(code, 9, in.ra);
                    break;
                case PpcOpcode::EXTSB:
                    emit_ldr_gpr(code, 9, in.rd);
                    emit_u32(code, 0x13001D29u); // SXTB W9, W9
                    emit_str_gpr(code, 9, in.ra);
                    break;
                case PpcOpcode::EXTSH:
                    emit_ldr_gpr(code, 9, in.rd);
                    emit_u32(code, 0x13003D29u); // SXTH W9, W9
                    emit_str_gpr(code, 9, in.ra);
                    break;
                case PpcOpcode::CNTLZW:
                    emit_ldr_gpr(code, 9, in.rd);
                    emit_u32(code, 0x5AC01129u); // CLZ W9, W9
                    emit_str_gpr(code, 9, in.ra);
                    break;
                case PpcOpcode::RLWINM: {
                    emit_ldr_gpr(code, 9, in.rd);
                    const uint32_t sh = in.sh & 31u;
                    if (sh != 0u) {
                        const uint32_t ror_amt = 32u - sh;
                        // EXTR W9, W9, W9, #ror_amt  (ROR W9, W9, #ror_amt)
                        emit_u32(code, 0x13890129u | (ror_amt << 10));
                    }
                    const uint32_t mask = ppc_mask_only(in.mb, in.me);
                    if (mask != 0xFFFFFFFFu) {
                        emit_mov_imm32(code, 10, mask);
                        emit_u32(code, 0x0A0A0129u); // AND W9, W9, W10
                    }
                    emit_str_gpr(code, 9, in.ra);
                    break;
                }
                case PpcOpcode::MFSPR:
                    emit_ldr_ctx32(code, 9, (in.spr == 8u) ? OFF_LR : OFF_CTR);
                    emit_str_gpr(code, 9, in.rd);
                    break;
                case PpcOpcode::MTSPR:
                    emit_ldr_gpr(code, 9, in.rd);
                    emit_str_ctx32(code, 9, (in.spr == 8u) ? OFF_LR : OFF_CTR);
                    break;
                case PpcOpcode::LWZ:
                case PpcOpcode::LWZU:
                case PpcOpcode::LWZX:
                    emit_fastmem_ea_and_lookup(in.ra, in.op == PpcOpcode::LWZX, in.rb, in.simm, 4u, done_k);
                    emit_u32(code, 0xB86B698Du); // LDR W13, [X12, X11]
                    emit_u32(code, 0x5AC009ADu); // REV W13, W13
                    emit_str_gpr(code, 13, in.rd);
                    if (in.op == PpcOpcode::LWZU && in.ra != 0) emit_str_gpr(code, 9, in.ra);
                    break;
                case PpcOpcode::STW:
                case PpcOpcode::STWU:
                case PpcOpcode::STWX:
                    emit_fastmem_ea_and_lookup(in.ra, in.op == PpcOpcode::STWX, in.rb, in.simm, 4u, done_k);
                    emit_ldr_gpr(code, 13, in.rd);
                    emit_u32(code, 0x5AC009ADu); // REV W13, W13
                    emit_u32(code, 0xB82B698Du); // STR W13, [X12, X11]
                    if (in.op == PpcOpcode::STWU && in.ra != 0) emit_str_gpr(code, 9, in.ra);
                    break;
                case PpcOpcode::LBZ:
                case PpcOpcode::LBZU:
                case PpcOpcode::LBZX:
                    emit_fastmem_ea_and_lookup(in.ra, in.op == PpcOpcode::LBZX, in.rb, in.simm, 1u, done_k);
                    emit_u32(code, 0x386B698Du); // LDRB W13, [X12, X11]
                    emit_str_gpr(code, 13, in.rd);
                    if (in.op == PpcOpcode::LBZU && in.ra != 0) emit_str_gpr(code, 9, in.ra);
                    break;
                case PpcOpcode::STB:
                case PpcOpcode::STBU:
                case PpcOpcode::STBX:
                    emit_fastmem_ea_and_lookup(in.ra, in.op == PpcOpcode::STBX, in.rb, in.simm, 1u, done_k);
                    emit_ldr_gpr(code, 13, in.rd);
                    emit_u32(code, 0x382B698Du); // STRB W13, [X12, X11]
                    if (in.op == PpcOpcode::STBU && in.ra != 0) emit_str_gpr(code, 9, in.ra);
                    break;
                case PpcOpcode::LHZ:
                case PpcOpcode::LHZU:
                case PpcOpcode::LHZX:
                    emit_fastmem_ea_and_lookup(in.ra, in.op == PpcOpcode::LHZX, in.rb, in.simm, 2u, done_k);
                    emit_u32(code, 0x786B698Du); // LDRH W13, [X12, X11]
                    emit_u32(code, 0x5AC005ADu); // REV16 W13, W13
                    emit_u32(code, 0x53003DADu); // UXTH W13, W13
                    emit_str_gpr(code, 13, in.rd);
                    if (in.op == PpcOpcode::LHZU && in.ra != 0) emit_str_gpr(code, 9, in.ra);
                    break;
                case PpcOpcode::LHA:
                case PpcOpcode::LHAU:
                case PpcOpcode::LHAX:
                    emit_fastmem_ea_and_lookup(in.ra, in.op == PpcOpcode::LHAX, in.rb, in.simm, 2u, done_k);
                    emit_u32(code, 0x786B698Du); // LDRH W13, [X12, X11]
                    emit_u32(code, 0x5AC005ADu); // REV16 W13, W13
                    emit_u32(code, 0x13003DADu); // SXTH W13, W13
                    emit_str_gpr(code, 13, in.rd);
                    if (in.op == PpcOpcode::LHAU && in.ra != 0) emit_str_gpr(code, 9, in.ra);
                    break;
                case PpcOpcode::STH:
                case PpcOpcode::STHU:
                case PpcOpcode::STHX:
                    emit_fastmem_ea_and_lookup(in.ra, in.op == PpcOpcode::STHX, in.rb, in.simm, 2u, done_k);
                    emit_ldr_gpr(code, 13, in.rd);
                    emit_u32(code, 0x5AC005ADu); // REV16 W13, W13
                    emit_u32(code, 0x782B698Du); // STRH W13, [X12, X11]
                    if (in.op == PpcOpcode::STHU && in.ra != 0) emit_str_gpr(code, 9, in.ra);
                    break;
                case PpcOpcode::LFS:
                case PpcOpcode::LFSU:
                case PpcOpcode::LFSX:
                    emit_fastmem_ea_and_lookup(in.ra, in.op == PpcOpcode::LFSX, in.rb, in.simm, 4u, done_k);
                    emit_u32(code, 0xB86B698Du); // LDR W13, [X12, X11]
                    emit_u32(code, 0x5AC009ADu); // REV W13, W13
                    emit_u32(code, 0x1E2701A0u); // FMOV S0, W13
                    emit_u32(code, 0x1E22C000u); // FCVT D0, S0
                    emit_str_fpr(code, 0, in.rd);
                    if (in.op == PpcOpcode::LFSU && in.ra != 0) emit_str_gpr(code, 9, in.ra);
                    break;
                case PpcOpcode::STFS:
                case PpcOpcode::STFSU:
                case PpcOpcode::STFSX:
                    emit_fastmem_ea_and_lookup(in.ra, in.op == PpcOpcode::STFSX, in.rb, in.simm, 4u, done_k);
                    emit_ldr_fpr(code, 0, in.rd);
                    emit_u32(code, 0x1E624000u); // FCVT S0, D0
                    emit_u32(code, 0x1E26000Du); // FMOV W13, S0
                    emit_u32(code, 0x5AC009ADu); // REV W13, W13
                    emit_u32(code, 0xB82B698Du); // STR W13, [X12, X11]
                    if (in.op == PpcOpcode::STFSU && in.ra != 0) emit_str_gpr(code, 9, in.ra);
                    break;
                case PpcOpcode::LFD:
                case PpcOpcode::LFDU:
                case PpcOpcode::LFDX:
                    emit_fastmem_ea_and_lookup(in.ra, in.op == PpcOpcode::LFDX, in.rb, in.simm, 8u, done_k);
                    emit_u32(code, 0xF86B698Du); // LDR X13, [X12, X11]
                    emit_u32(code, 0xDAC00DADu); // REV X13, X13
                    emit_u32(code, 0x9E6701A0u); // FMOV D0, X13
                    emit_str_fpr(code, 0, in.rd);
                    if (in.op == PpcOpcode::LFDU && in.ra != 0) emit_str_gpr(code, 9, in.ra);
                    break;
                case PpcOpcode::STFD:
                case PpcOpcode::STFDU:
                case PpcOpcode::STFDX:
                    emit_fastmem_ea_and_lookup(in.ra, in.op == PpcOpcode::STFDX, in.rb, in.simm, 8u, done_k);
                    emit_ldr_fpr(code, 0, in.rd);
                    emit_u32(code, 0x9E66000Du); // FMOV X13, D0
                    emit_u32(code, 0xDAC00DADu); // REV X13, X13
                    emit_u32(code, 0xF82B698Du); // STR X13, [X12, X11]
                    if (in.op == PpcOpcode::STFDU && in.ra != 0) emit_str_gpr(code, 9, in.ra);
                    break;
                case PpcOpcode::FMR:
                    emit_ldr_fpr(code, 0, in.rb);
                    emit_str_fpr(code, 0, in.rd);
                    break;
                case PpcOpcode::FNEG:
                    emit_ldr_fpr(code, 0, in.rb);
                    emit_u32(code, 0x1E614000u); // FNEG D0, D0
                    emit_str_fpr(code, 0, in.rd);
                    break;
                case PpcOpcode::FABS:
                    emit_ldr_fpr(code, 0, in.rb);
                    emit_u32(code, 0x1E60C000u); // FABS D0, D0
                    emit_str_fpr(code, 0, in.rd);
                    break;
                case PpcOpcode::FADD:
                case PpcOpcode::FADDS:
                    emit_ldr_fpr(code, 0, in.ra);
                    emit_ldr_fpr(code, 1, in.rb);
                    emit_u32(code, 0x1E612800u); // FADD D0, D0, D1
                    if (in.op == PpcOpcode::FADDS) { emit_u32(code, 0x1E624000u); emit_u32(code, 0x1E22C000u); }
                    emit_str_fpr(code, 0, in.rd);
                    break;
                case PpcOpcode::FSUB:
                case PpcOpcode::FSUBS:
                    emit_ldr_fpr(code, 0, in.ra);
                    emit_ldr_fpr(code, 1, in.rb);
                    emit_u32(code, 0x1E613800u); // FSUB D0, D0, D1
                    if (in.op == PpcOpcode::FSUBS) { emit_u32(code, 0x1E624000u); emit_u32(code, 0x1E22C000u); }
                    emit_str_fpr(code, 0, in.rd);
                    break;
                case PpcOpcode::FMUL:
                case PpcOpcode::FMULS:
                    emit_ldr_fpr(code, 0, in.ra);
                    emit_ldr_fpr(code, 1, in.rc_reg);
                    emit_u32(code, 0x1E610800u); // FMUL D0, D0, D1
                    if (in.op == PpcOpcode::FMULS) { emit_u32(code, 0x1E624000u); emit_u32(code, 0x1E22C000u); }
                    emit_str_fpr(code, 0, in.rd);
                    break;
                case PpcOpcode::FDIV:
                case PpcOpcode::FDIVS:
                    emit_ldr_fpr(code, 0, in.ra);
                    emit_ldr_fpr(code, 1, in.rb);
                    emit_u32(code, 0x1E611800u); // FDIV D0, D0, D1
                    if (in.op == PpcOpcode::FDIVS) { emit_u32(code, 0x1E624000u); emit_u32(code, 0x1E22C000u); }
                    emit_str_fpr(code, 0, in.rd);
                    break;
                case PpcOpcode::FMADD:
                case PpcOpcode::FMADDS:
                    emit_ldr_fpr(code, 0, in.ra);
                    emit_ldr_fpr(code, 1, in.rc_reg);
                    emit_ldr_fpr(code, 2, in.rb);
                    emit_u32(code, 0x1F410800u); // FMADD D0, D0, D1, D2
                    if (in.op == PpcOpcode::FMADDS) { emit_u32(code, 0x1E624000u); emit_u32(code, 0x1E22C000u); }
                    emit_str_fpr(code, 0, in.rd);
                    break;
                case PpcOpcode::FMSUB:
                case PpcOpcode::FMSUBS:
                    emit_ldr_fpr(code, 0, in.ra);
                    emit_ldr_fpr(code, 1, in.rc_reg);
                    emit_ldr_fpr(code, 2, in.rb);
                    emit_u32(code, 0x1E614042u); // FNEG D2, D2
                    emit_u32(code, 0x1F410800u); // FMADD D0, D0, D1, D2
                    if (in.op == PpcOpcode::FMSUBS) { emit_u32(code, 0x1E624000u); emit_u32(code, 0x1E22C000u); }
                    emit_str_fpr(code, 0, in.rd);
                    break;
                default:
                    break;
            }
        }

        // Normal block exit: return len in W0
        emit_mov_imm32(code, 0, static_cast<uint32_t>(len));
        emit_u32(code, 0xD65F03C0u); // RET

        // Emit deduplicated bailout stubs for any fastmem checks
        uint32_t last_done = UINT32_MAX;
        size_t last_stub_idx = 0;
        for (const auto& p : patches) {
            size_t stub_idx = last_stub_idx;
            if (p.done_count != last_done) {
                stub_idx = code.size();
                emit_mov_imm32(code, 0, p.done_count);
                emit_u32(code, 0xD65F03C0u); // RET
                last_done = p.done_count;
                last_stub_idx = stub_idx;
            }
            const int32_t rel = static_cast<int32_t>(stub_idx) - static_cast<int32_t>(p.br_idx);
            const uint32_t imm19 = (static_cast<uint32_t>(rel) & 0x7FFFFu) << 5;
            if (p.is_cbz) {
                code[p.br_idx] = 0xB400000Cu | imm19; // CBZ X12, stub
            } else {
                code[p.br_idx] = 0x54000008u | imm19; // B.HI stub
            }
        }

        const size_t bytes = code.size() * sizeof(uint32_t);
        if (slab.used + bytes > slab.size) {
            break; // Slab full; remaining blocks use O(1) flat interpreter
        }

        auto* dst = static_cast<uint8_t*>(slab.ptr) + slab.used;
        std::memcpy(dst, code.data(), bytes);
        slab.used += (bytes + 15u) & ~15u;
        arm64_entries[i] = dst;
        flags[i] = 2u;
        report_.native_arm64_blocks++;
        report_.used_native_arm64_codegen = true;

        i += len;
    }

    if (slab.used > 0) {
        mprotect(slab.ptr, slab.size, PROT_READ | PROT_EXEC);
        __builtin___clear_cache(static_cast<char*>(slab.ptr),
                                static_cast<char*>(slab.ptr) + slab.used);
        code_slabs_.push_back(slab);
    } else {
        munmap(slab.ptr, slab.size);
    }
#else
    (void)base; (void)end; (void)insns; (void)flags; (void)arm64_entries; (void)slab_bytes;
#endif
}

AotCompilationReport PpcAotEngine::compile_module(const RpxModule& mod, const PpcProgramCfg& cfg) {
    const auto t0 = std::chrono::steady_clock::now();
    release_code_slabs();
    funcs_.clear();
    func_by_addr_.clear();
    imports_by_addr_.clear();
    flat_base_ = 0;
    flat_end_ = 0;
    flat_insns_.clear();
    flat_flags_.clear();
    flat_arm64_entries_.clear();
    rpl_segments_.clear();
    min_import_va_ = UINT32_MAX;
    max_import_va_ = 0;
    null_bctrl_recoveries_ = 0;
    report_ = {};

    for (const auto& imp : mod.imports) {
        if (!imp.is_data) {
            imports_by_addr_[imp.stub_vaddr] = imp;
            min_import_va_ = std::min(min_import_va_, imp.stub_vaddr);
            max_import_va_ = std::max(max_import_va_, imp.stub_vaddr);
            if (imp.original_vaddr != 0) {
                imports_by_addr_[imp.original_vaddr] = imp;
                min_import_va_ = std::min(min_import_va_, imp.original_vaddr);
                max_import_va_ = std::max(max_import_va_, imp.original_vaddr);
            }
        }
    }
    report_.hle_trampolines = imports_by_addr_.size();

    uint32_t min_code = UINT32_MAX;
    uint32_t max_code = 0;
    funcs_.reserve(cfg.functions.size());
    for (const auto& src_fn : cfg.functions) {
        CompiledFunc cf;
        cf.start_addr = src_fn.start_addr;
        cf.end_addr = src_fn.end_addr;
        cf.insns = src_fn.instructions;
        for (size_t i = 0; i < cf.insns.size(); ++i) {
            cf.addr_to_index[cf.insns[i].addr] = i;
            if (cf.insns[i].op == PpcOpcode::Unknown) {
                report_.unsupported_opcodes++;
            }
        }
        report_.instructions_compiled += cf.insns.size();

        if (cf.start_addr < cf.end_addr && cf.start_addr >= 0x02000000u && cf.end_addr <= 0x10000000u) {
            min_code = std::min(min_code, cf.start_addr);
            max_code = std::max(max_code, cf.end_addr);
        }

        const size_t idx = funcs_.size();
        func_by_addr_[cf.start_addr] = idx;
        funcs_.push_back(std::move(cf));
    }

    // Build contiguous O(1) flat decoded-instruction table for main .text (up to 64 MiB span)
    if (min_code < max_code && (max_code - min_code) <= (64u * 1024u * 1024u)) {
        flat_base_ = min_code;
        flat_end_ = max_code;
        const size_t n_slots = static_cast<size_t>((flat_end_ - flat_base_) >> 2);
        flat_insns_.resize(n_slots);
        flat_flags_.assign(n_slots, 0u);
        for (const auto& cf : funcs_) {
            for (const auto& in : cf.insns) {
                if (in.addr >= flat_base_ && in.addr < flat_end_) {
                    const size_t slot = static_cast<size_t>((in.addr - flat_base_) >> 2);
                    flat_insns_[slot] = in;
                    flat_flags_[slot] = 1u;
                }
            }
        }
        // Emit native ARM64 basic blocks with inline fastmem + FP (48 MiB slab on Android ARM64)
        emit_arm64_blocks_for_flat(flat_base_, flat_end_, flat_insns_, flat_flags_,
                                   flat_arm64_entries_, 48u * 1024u * 1024u);
    }

    report_.functions_compiled = funcs_.size();
    const auto t1 = std::chrono::steady_clock::now();
    report_.compile_time_ms = std::chrono::duration<double, std::milli>(t1 - t0).count();

    // Keep functions sorted by start_addr for fallback binary search (e.g. dynamically generated code)
    std::sort(funcs_.begin(), funcs_.end(),
              [](const CompiledFunc& a, const CompiledFunc& b) { return a.start_addr < b.start_addr; });
    func_by_addr_.clear();
    for (size_t i = 0; i < funcs_.size(); ++i) {
        func_by_addr_[funcs_[i].start_addr] = i;
    }

    Logger::info("AOT", "Compiled " + std::to_string(report_.functions_compiled) + " functions (" +
                        std::to_string(report_.instructions_compiled) + " insns, " +
                        std::to_string(report_.native_arm64_blocks) + " native ARM64 blocks) in " +
                        std::to_string(report_.compile_time_ms) + " ms");
    return report_;
}

void PpcAotEngine::append_module(const RpxModule& mod, const PpcProgramCfg& cfg) {
    for (const auto& imp : mod.imports) {
        if (!imp.is_data) {
            imports_by_addr_[imp.stub_vaddr] = imp;
            min_import_va_ = std::min(min_import_va_, imp.stub_vaddr);
            max_import_va_ = std::max(max_import_va_, imp.stub_vaddr);
            if (imp.original_vaddr != 0) {
                imports_by_addr_[imp.original_vaddr] = imp;
                min_import_va_ = std::min(min_import_va_, imp.original_vaddr);
                max_import_va_ = std::max(max_import_va_, imp.original_vaddr);
            }
        }
    }
    uint32_t min_code = UINT32_MAX;
    uint32_t max_code = 0;
    const size_t start_idx = funcs_.size();
    funcs_.reserve(funcs_.size() + cfg.functions.size());
    for (const auto& src_fn : cfg.functions) {
        CompiledFunc cf;
        cf.start_addr = src_fn.start_addr;
        cf.end_addr = src_fn.end_addr;
        cf.insns = src_fn.instructions;
        for (size_t i = 0; i < cf.insns.size(); ++i) {
            cf.addr_to_index[cf.insns[i].addr] = i;
        }
        if (cf.start_addr < cf.end_addr) {
            min_code = std::min(min_code, cf.start_addr);
            max_code = std::max(max_code, cf.end_addr);
        }
        funcs_.push_back(std::move(cf));
    }

    // Build an O(1) flat segment for this dynamic .rpl module (eliminates O(log N) binary search in Unity C# / MK8 RPLs!)
    if (min_code < max_code && (max_code - min_code) <= (64u * 1024u * 1024u)) {
        FlatSegment seg;
        seg.base = min_code;
        seg.end = max_code;
        const size_t n_slots = static_cast<size_t>((seg.end - seg.base) >> 2);
        seg.insns.resize(n_slots);
        seg.flags.assign(n_slots, 0u);
        for (size_t fi = start_idx; fi < funcs_.size(); ++fi) {
            for (const auto& in : funcs_[fi].insns) {
                if (in.addr >= seg.base && in.addr < seg.end) {
                    const size_t slot = static_cast<size_t>((in.addr - seg.base) >> 2);
                    seg.insns[slot] = in;
                    seg.flags[slot] = 1u;
                }
            }
        }
        // Emit native ARM64 basic blocks for this RPL too (up to 4 MiB per RPL, capped at 16 slabs total)
        if (code_slabs_.size() < 16u) {
            emit_arm64_blocks_for_flat(seg.base, seg.end, seg.insns, seg.flags,
                                       seg.arm64_entries, 4u * 1024u * 1024u);
        }
        rpl_segments_.push_back(std::move(seg));
    }

    std::sort(funcs_.begin(), funcs_.end(),
              [](const CompiledFunc& a, const CompiledFunc& b) { return a.start_addr < b.start_addr; });
    func_by_addr_.clear();
    for (size_t i = 0; i < funcs_.size(); ++i) {
        func_by_addr_[funcs_[i].start_addr] = i;
    }
}

bool PpcAotEngine::eval_branch_cond(const PpcInsn& in, PpcCpuState& ctx) noexcept {
    bool ctr_ok = true;
    if ((in.bo & 0x04u) == 0) {
        ctx.ctr -= 1;
        ctr_ok = ((in.bo & 0x02u) != 0) ? (ctx.ctr == 0) : (ctx.ctr != 0);
    }
    bool cond_ok = true;
    if ((in.bo & 0x10u) == 0) {
        const uint32_t expected = (in.bo & 0x08u) ? 1u : 0u;
        cond_ok = (ctx.get_cr_bit(in.bi) == expected);
    }
    return ctr_ok && cond_ok;
}

void PpcAotEngine::exec_single(const PpcInsn& in, PpcCpuState& ctx, GuestMemory& mem, CafeOsRuntime& os,
                               uint32_t& next_pc, bool& returned) {
    next_pc = in.addr + 4;
    returned = false;
    auto ra0 = [&](uint8_t r) -> uint32_t { return r == 0 ? 0u : ctx.gpr[r]; };

    switch (in.op) {
        case PpcOpcode::ADDI:
            ctx.gpr[in.rd] = ra0(in.ra) + static_cast<uint32_t>(in.simm);
            break;
        case PpcOpcode::ADDIC: {
            const uint64_t sum = static_cast<uint64_t>(ctx.gpr[in.ra]) + static_cast<uint32_t>(in.simm);
            ctx.gpr[in.rd] = static_cast<uint32_t>(sum);
            ctx.set_carry(sum > 0xFFFFFFFFull);
            if (in.rc) ctx.set_cr0(ctx.gpr[in.rd]);
            break;
        }
        case PpcOpcode::ADDIS:
            ctx.gpr[in.rd] = ra0(in.ra) + (in.uimm << 16);
            break;
        case PpcOpcode::ADD:
            ctx.gpr[in.rd] = ctx.gpr[in.ra] + ctx.gpr[in.rb];
            if (in.rc) ctx.set_cr0(ctx.gpr[in.rd]);
            break;
        case PpcOpcode::ADDC: {
            const uint64_t sum = static_cast<uint64_t>(ctx.gpr[in.ra]) + ctx.gpr[in.rb];
            ctx.gpr[in.rd] = static_cast<uint32_t>(sum);
            ctx.set_carry(sum > 0xFFFFFFFFull);
            if (in.rc) ctx.set_cr0(ctx.gpr[in.rd]);
            break;
        }
        case PpcOpcode::ADDE: {
            const uint64_t sum = static_cast<uint64_t>(ctx.gpr[in.ra]) + ctx.gpr[in.rb] + ctx.carry();
            ctx.gpr[in.rd] = static_cast<uint32_t>(sum);
            ctx.set_carry(sum > 0xFFFFFFFFull);
            if (in.rc) ctx.set_cr0(ctx.gpr[in.rd]);
            break;
        }
        case PpcOpcode::ADDZE: {
            const uint64_t sum = static_cast<uint64_t>(ctx.gpr[in.ra]) + ctx.carry();
            ctx.gpr[in.rd] = static_cast<uint32_t>(sum);
            ctx.set_carry(sum > 0xFFFFFFFFull);
            if (in.rc) ctx.set_cr0(ctx.gpr[in.rd]);
            break;
        }
        case PpcOpcode::ADDME: {
            const uint64_t sum = static_cast<uint64_t>(ctx.gpr[in.ra]) + ctx.carry() + 0xFFFFFFFFull;
            ctx.gpr[in.rd] = static_cast<uint32_t>(sum);
            ctx.set_carry(sum > 0xFFFFFFFFull);
            if (in.rc) ctx.set_cr0(ctx.gpr[in.rd]);
            break;
        }
        case PpcOpcode::SUBF:
            ctx.gpr[in.rd] = ctx.gpr[in.rb] - ctx.gpr[in.ra];
            if (in.rc) ctx.set_cr0(ctx.gpr[in.rd]);
            break;
        case PpcOpcode::SUBFC: {
            const uint64_t res = static_cast<uint64_t>(~ctx.gpr[in.ra]) + ctx.gpr[in.rb] + 1ull;
            ctx.gpr[in.rd] = static_cast<uint32_t>(res);
            ctx.set_carry(res > 0xFFFFFFFFull);
            if (in.rc) ctx.set_cr0(ctx.gpr[in.rd]);
            break;
        }
        case PpcOpcode::SUBFE: {
            const uint64_t res = static_cast<uint64_t>(~ctx.gpr[in.ra]) + ctx.gpr[in.rb] + ctx.carry();
            ctx.gpr[in.rd] = static_cast<uint32_t>(res);
            ctx.set_carry(res > 0xFFFFFFFFull);
            if (in.rc) ctx.set_cr0(ctx.gpr[in.rd]);
            break;
        }
        case PpcOpcode::SUBFZE: {
            const uint64_t res = static_cast<uint64_t>(~ctx.gpr[in.ra]) + ctx.carry();
            ctx.gpr[in.rd] = static_cast<uint32_t>(res);
            ctx.set_carry(res > 0xFFFFFFFFull);
            if (in.rc) ctx.set_cr0(ctx.gpr[in.rd]);
            break;
        }
        case PpcOpcode::SUBFME: {
            const uint64_t res = static_cast<uint64_t>(~ctx.gpr[in.ra]) + ctx.carry() + 0xFFFFFFFFull;
            ctx.gpr[in.rd] = static_cast<uint32_t>(res);
            ctx.set_carry(res > 0xFFFFFFFFull);
            if (in.rc) ctx.set_cr0(ctx.gpr[in.rd]);
            break;
        }
        case PpcOpcode::SUBFIC: {
            const uint64_t res = static_cast<uint64_t>(~ctx.gpr[in.ra]) + static_cast<uint32_t>(in.simm) + 1ull;
            ctx.gpr[in.rd] = static_cast<uint32_t>(res);
            ctx.set_carry(res > 0xFFFFFFFFull);
            break;
        }
        case PpcOpcode::NEG:
            ctx.gpr[in.rd] = static_cast<uint32_t>(-static_cast<int32_t>(ctx.gpr[in.ra]));
            if (in.rc) ctx.set_cr0(ctx.gpr[in.rd]);
            break;
        case PpcOpcode::MULLI:
            ctx.gpr[in.rd] = static_cast<uint32_t>(static_cast<int32_t>(ctx.gpr[in.ra]) * in.simm);
            break;
        case PpcOpcode::MULLW:
            ctx.gpr[in.rd] = static_cast<uint32_t>(static_cast<int32_t>(ctx.gpr[in.ra]) * static_cast<int32_t>(ctx.gpr[in.rb]));
            if (in.rc) ctx.set_cr0(ctx.gpr[in.rd]);
            break;
        case PpcOpcode::MULHW: {
            const int64_t p = static_cast<int64_t>(static_cast<int32_t>(ctx.gpr[in.ra])) *
                              static_cast<int64_t>(static_cast<int32_t>(ctx.gpr[in.rb]));
            ctx.gpr[in.rd] = static_cast<uint32_t>(static_cast<uint64_t>(p) >> 32);
            if (in.rc) ctx.set_cr0(ctx.gpr[in.rd]);
            break;
        }
        case PpcOpcode::MULHWU: {
            const uint64_t p = static_cast<uint64_t>(ctx.gpr[in.ra]) * static_cast<uint64_t>(ctx.gpr[in.rb]);
            ctx.gpr[in.rd] = static_cast<uint32_t>(p >> 32);
            if (in.rc) ctx.set_cr0(ctx.gpr[in.rd]);
            break;
        }
        case PpcOpcode::DIVW: {
            const int32_t a = static_cast<int32_t>(ctx.gpr[in.ra]);
            const int32_t b = static_cast<int32_t>(ctx.gpr[in.rb]);
            ctx.gpr[in.rd] = (b == 0 || (a == INT32_MIN && b == -1)) ? 0u : static_cast<uint32_t>(a / b);
            if (in.rc) ctx.set_cr0(ctx.gpr[in.rd]);
            break;
        }
        case PpcOpcode::DIVWU:
            ctx.gpr[in.rd] = (ctx.gpr[in.rb] == 0) ? 0u : (ctx.gpr[in.ra] / ctx.gpr[in.rb]);
            if (in.rc) ctx.set_cr0(ctx.gpr[in.rd]);
            break;
        case PpcOpcode::ORI:   ctx.gpr[in.ra] = ctx.gpr[in.rd] | in.uimm; break;
        case PpcOpcode::ORIS:  ctx.gpr[in.ra] = ctx.gpr[in.rd] | (in.uimm << 16); break;
        case PpcOpcode::OR:
            ctx.gpr[in.ra] = ctx.gpr[in.rd] | ctx.gpr[in.rb];
            if (in.rc) ctx.set_cr0(ctx.gpr[in.ra]);
            break;
        case PpcOpcode::ORC:
            ctx.gpr[in.ra] = ctx.gpr[in.rd] | ~ctx.gpr[in.rb];
            if (in.rc) ctx.set_cr0(ctx.gpr[in.ra]);
            break;
        case PpcOpcode::XORI:  ctx.gpr[in.ra] = ctx.gpr[in.rd] ^ in.uimm; break;
        case PpcOpcode::XORIS: ctx.gpr[in.ra] = ctx.gpr[in.rd] ^ (in.uimm << 16); break;
        case PpcOpcode::XOR:
            ctx.gpr[in.ra] = ctx.gpr[in.rd] ^ ctx.gpr[in.rb];
            if (in.rc) ctx.set_cr0(ctx.gpr[in.ra]);
            break;
        case PpcOpcode::NOR:
            ctx.gpr[in.ra] = ~(ctx.gpr[in.rd] | ctx.gpr[in.rb]);
            if (in.rc) ctx.set_cr0(ctx.gpr[in.ra]);
            break;
        case PpcOpcode::ANDI_RC:
            ctx.gpr[in.ra] = ctx.gpr[in.rd] & in.uimm;
            ctx.set_cr0(ctx.gpr[in.ra]);
            break;
        case PpcOpcode::ANDIS_RC:
            ctx.gpr[in.ra] = ctx.gpr[in.rd] & (in.uimm << 16);
            ctx.set_cr0(ctx.gpr[in.ra]);
            break;
        case PpcOpcode::AND:
            ctx.gpr[in.ra] = ctx.gpr[in.rd] & ctx.gpr[in.rb];
            if (in.rc) ctx.set_cr0(ctx.gpr[in.ra]);
            break;
        case PpcOpcode::ANDC:
            ctx.gpr[in.ra] = ctx.gpr[in.rd] & ~ctx.gpr[in.rb];
            if (in.rc) ctx.set_cr0(ctx.gpr[in.ra]);
            break;
        case PpcOpcode::EXTSB:
            ctx.gpr[in.ra] = static_cast<uint32_t>(static_cast<int32_t>(static_cast<int8_t>(ctx.gpr[in.rd])));
            if (in.rc) ctx.set_cr0(ctx.gpr[in.ra]);
            break;
        case PpcOpcode::EXTSH:
            ctx.gpr[in.ra] = static_cast<uint32_t>(static_cast<int32_t>(static_cast<int16_t>(ctx.gpr[in.rd])));
            if (in.rc) ctx.set_cr0(ctx.gpr[in.ra]);
            break;
        case PpcOpcode::CNTLZW:
            ctx.gpr[in.ra] = static_cast<uint32_t>(std::countl_zero(ctx.gpr[in.rd]));
            if (in.rc) ctx.set_cr0(ctx.gpr[in.ra]);
            break;
        case PpcOpcode::RLWINM:
            ctx.gpr[in.ra] = ppc_rotl_mask(ctx.gpr[in.rd], in.sh, in.mb, in.me);
            if (in.rc) ctx.set_cr0(ctx.gpr[in.ra]);
            break;
        case PpcOpcode::RLWIMI: {
            const uint32_t mask = ppc_mask_only(in.mb, in.me);
            const uint32_t r = std::rotl(ctx.gpr[in.rd], in.sh);
            ctx.gpr[in.ra] = (r & mask) | (ctx.gpr[in.ra] & ~mask);
            if (in.rc) ctx.set_cr0(ctx.gpr[in.ra]);
            break;
        }
        case PpcOpcode::RLWNM:
            ctx.gpr[in.ra] = ppc_rotl_mask(ctx.gpr[in.rd], static_cast<uint8_t>(ctx.gpr[in.rb] & 31u), in.mb, in.me);
            if (in.rc) ctx.set_cr0(ctx.gpr[in.ra]);
            break;
        case PpcOpcode::SLW: {
            const uint32_t s = ctx.gpr[in.rb] & 0x3Fu;
            ctx.gpr[in.ra] = (s >= 32u) ? 0u : (ctx.gpr[in.rd] << s);
            if (in.rc) ctx.set_cr0(ctx.gpr[in.ra]);
            break;
        }
        case PpcOpcode::SRW: {
            const uint32_t s = ctx.gpr[in.rb] & 0x3Fu;
            ctx.gpr[in.ra] = (s >= 32u) ? 0u : (ctx.gpr[in.rd] >> s);
            if (in.rc) ctx.set_cr0(ctx.gpr[in.ra]);
            break;
        }
        case PpcOpcode::SRAW: {
            const uint32_t s = ctx.gpr[in.rb] & 0x3Fu;
            const int32_t val = static_cast<int32_t>(ctx.gpr[in.rd]);
            if (s >= 32u) {
                ctx.gpr[in.ra] = (val < 0) ? 0xFFFFFFFFu : 0u;
                ctx.set_carry(val < 0);
            } else {
                ctx.gpr[in.ra] = static_cast<uint32_t>(val >> s);
                ctx.set_carry(val < 0 && s > 0 && ((ctx.gpr[in.rd] & ((1u << s) - 1u)) != 0));
            }
            if (in.rc) ctx.set_cr0(ctx.gpr[in.ra]);
            break;
        }
        case PpcOpcode::SRAWI: {
            const int32_t val = static_cast<int32_t>(ctx.gpr[in.rd]);
            ctx.gpr[in.ra] = static_cast<uint32_t>(val >> in.sh);
            ctx.set_carry(val < 0 && in.sh > 0 && ((ctx.gpr[in.rd] & ((1u << in.sh) - 1u)) != 0));
            if (in.rc) ctx.set_cr0(ctx.gpr[in.ra]);
            break;
        }
        case PpcOpcode::CRAND:  ctx.set_cr_bit(in.rd, ctx.get_cr_bit(in.ra) & ctx.get_cr_bit(in.rb)); break;
        case PpcOpcode::CRANDC: ctx.set_cr_bit(in.rd, ctx.get_cr_bit(in.ra) & (ctx.get_cr_bit(in.rb) ^ 1u)); break;
        case PpcOpcode::CROR:   ctx.set_cr_bit(in.rd, ctx.get_cr_bit(in.ra) | ctx.get_cr_bit(in.rb)); break;
        case PpcOpcode::CRORC:  ctx.set_cr_bit(in.rd, ctx.get_cr_bit(in.ra) | (ctx.get_cr_bit(in.rb) ^ 1u)); break;
        case PpcOpcode::CRXOR:  ctx.set_cr_bit(in.rd, ctx.get_cr_bit(in.ra) ^ ctx.get_cr_bit(in.rb)); break;
        case PpcOpcode::CRNAND: ctx.set_cr_bit(in.rd, (ctx.get_cr_bit(in.ra) & ctx.get_cr_bit(in.rb)) ^ 1u); break;
        case PpcOpcode::CRNOR:  ctx.set_cr_bit(in.rd, (ctx.get_cr_bit(in.ra) | ctx.get_cr_bit(in.rb)) ^ 1u); break;
        case PpcOpcode::CREQV:  ctx.set_cr_bit(in.rd, (ctx.get_cr_bit(in.ra) ^ ctx.get_cr_bit(in.rb)) ^ 1u); break;
        case PpcOpcode::EQV:
            ctx.gpr[in.ra] = ~(ctx.gpr[in.rd] ^ ctx.gpr[in.rb]);
            if (in.rc) ctx.set_cr0(ctx.gpr[in.ra]);
            break;
        case PpcOpcode::NAND:
            ctx.gpr[in.ra] = ~(ctx.gpr[in.rd] & ctx.gpr[in.rb]);
            if (in.rc) ctx.set_cr0(ctx.gpr[in.ra]);
            break;
        case PpcOpcode::CMPI:  ctx.set_cr_signed(in.crfd, static_cast<int32_t>(ctx.gpr[in.ra]), in.simm); break;
        case PpcOpcode::CMP:   ctx.set_cr_signed(in.crfd, static_cast<int32_t>(ctx.gpr[in.ra]), static_cast<int32_t>(ctx.gpr[in.rb])); break;
        case PpcOpcode::CMPLI: ctx.set_cr_unsigned(in.crfd, ctx.gpr[in.ra], in.uimm); break;
        case PpcOpcode::CMPL:  ctx.set_cr_unsigned(in.crfd, ctx.gpr[in.ra], ctx.gpr[in.rb]); break;
        case PpcOpcode::MFCR:  ctx.gpr[in.rd] = ctx.cr; break;
        case PpcOpcode::MTCRF:
            for (int i = 0; i < 8; ++i) {
                if (in.crm & (1u << (7 - i))) {
                    const uint32_t shift = static_cast<uint32_t>((7 - i) * 4);
                    ctx.cr = (ctx.cr & ~(0xFu << shift)) | (ctx.gpr[in.rd] & (0xFu << shift));
                }
            }
            break;

        // Loads & Stores
        case PpcOpcode::LBZ:   ctx.gpr[in.rd] = mem.read8(ra0(in.ra) + static_cast<uint32_t>(in.simm)); break;
        case PpcOpcode::LBZU:  { const uint32_t ea = ctx.gpr[in.ra] + static_cast<uint32_t>(in.simm); ctx.gpr[in.rd] = mem.read8(ea); ctx.gpr[in.ra] = ea; break; }
        case PpcOpcode::LBZX:  ctx.gpr[in.rd] = mem.read8(ra0(in.ra) + ctx.gpr[in.rb]); break;
        case PpcOpcode::LBZUX: { const uint32_t ea = ctx.gpr[in.ra] + ctx.gpr[in.rb]; ctx.gpr[in.rd] = mem.read8(ea); ctx.gpr[in.ra] = ea; break; }
        case PpcOpcode::LHZ:   ctx.gpr[in.rd] = mem.read16(ra0(in.ra) + static_cast<uint32_t>(in.simm)); break;
        case PpcOpcode::LHZU:  { const uint32_t ea = ctx.gpr[in.ra] + static_cast<uint32_t>(in.simm); ctx.gpr[in.rd] = mem.read16(ea); ctx.gpr[in.ra] = ea; break; }
        case PpcOpcode::LHZX:  ctx.gpr[in.rd] = mem.read16(ra0(in.ra) + ctx.gpr[in.rb]); break;
        case PpcOpcode::LHZUX: { const uint32_t ea = ctx.gpr[in.ra] + ctx.gpr[in.rb]; ctx.gpr[in.rd] = mem.read16(ea); ctx.gpr[in.ra] = ea; break; }
        case PpcOpcode::LHBRX: ctx.gpr[in.rd] = bswap16(mem.read16(ra0(in.ra) + ctx.gpr[in.rb])); break;
        case PpcOpcode::LHA:   ctx.gpr[in.rd] = static_cast<uint32_t>(static_cast<int32_t>(static_cast<int16_t>(mem.read16(ra0(in.ra) + static_cast<uint32_t>(in.simm))))); break;
        case PpcOpcode::LHAU:  { const uint32_t ea = ctx.gpr[in.ra] + static_cast<uint32_t>(in.simm); ctx.gpr[in.rd] = static_cast<uint32_t>(static_cast<int32_t>(static_cast<int16_t>(mem.read16(ea)))); ctx.gpr[in.ra] = ea; break; }
        case PpcOpcode::LHAX:  ctx.gpr[in.rd] = static_cast<uint32_t>(static_cast<int32_t>(static_cast<int16_t>(mem.read16(ra0(in.ra) + ctx.gpr[in.rb])))); break;
        case PpcOpcode::LHAUX: { const uint32_t ea = ctx.gpr[in.ra] + ctx.gpr[in.rb]; ctx.gpr[in.rd] = static_cast<uint32_t>(static_cast<int32_t>(static_cast<int16_t>(mem.read16(ea)))); ctx.gpr[in.ra] = ea; break; }
        case PpcOpcode::LWZ:   ctx.gpr[in.rd] = mem.read32(ra0(in.ra) + static_cast<uint32_t>(in.simm)); break;
        case PpcOpcode::LWZU:  { const uint32_t ea = ctx.gpr[in.ra] + static_cast<uint32_t>(in.simm); ctx.gpr[in.rd] = mem.read32(ea); ctx.gpr[in.ra] = ea; break; }
        case PpcOpcode::LWZX:  ctx.gpr[in.rd] = mem.read32(ra0(in.ra) + ctx.gpr[in.rb]); break;
        case PpcOpcode::LWZUX: { const uint32_t ea = ctx.gpr[in.ra] + ctx.gpr[in.rb]; ctx.gpr[in.rd] = mem.read32(ea); ctx.gpr[in.ra] = ea; break; }
        case PpcOpcode::LWBRX: ctx.gpr[in.rd] = bswap32(mem.read32(ra0(in.ra) + ctx.gpr[in.rb])); break;
        case PpcOpcode::LMW: {
            uint32_t ea = ra0(in.ra) + static_cast<uint32_t>(in.simm);
            for (uint32_t r = in.rd; r < 32; ++r, ea += 4) ctx.gpr[r] = mem.read32(ea);
            break;
        }
        case PpcOpcode::LSWI: {
            uint32_t ea = ra0(in.ra);
            uint32_t nb = (in.rb == 0) ? 32u : in.rb;
            uint32_t r = in.rd;
            while (nb > 0) {
                uint32_t word = 0;
                for (uint32_t b = 0; b < 4 && nb > 0; ++b, --nb) {
                    word |= static_cast<uint32_t>(mem.read8(ea++)) << (24u - b * 8u);
                }
                ctx.gpr[r] = word;
                r = (r + 1u) & 31u;
            }
            break;
        }
        case PpcOpcode::STB:   mem.write8(ra0(in.ra) + static_cast<uint32_t>(in.simm), static_cast<uint8_t>(ctx.gpr[in.rd])); break;
        case PpcOpcode::STBU:  { const uint32_t ea = ctx.gpr[in.ra] + static_cast<uint32_t>(in.simm); mem.write8(ea, static_cast<uint8_t>(ctx.gpr[in.rd])); ctx.gpr[in.ra] = ea; break; }
        case PpcOpcode::STBX:  mem.write8(ra0(in.ra) + ctx.gpr[in.rb], static_cast<uint8_t>(ctx.gpr[in.rd])); break;
        case PpcOpcode::STBUX: { const uint32_t ea = ctx.gpr[in.ra] + ctx.gpr[in.rb]; mem.write8(ea, static_cast<uint8_t>(ctx.gpr[in.rd])); ctx.gpr[in.ra] = ea; break; }
        case PpcOpcode::STH:   mem.write16(ra0(in.ra) + static_cast<uint32_t>(in.simm), static_cast<uint16_t>(ctx.gpr[in.rd])); break;
        case PpcOpcode::STHU:  { const uint32_t ea = ctx.gpr[in.ra] + static_cast<uint32_t>(in.simm); mem.write16(ea, static_cast<uint16_t>(ctx.gpr[in.rd])); ctx.gpr[in.ra] = ea; break; }
        case PpcOpcode::STHX:  mem.write16(ra0(in.ra) + ctx.gpr[in.rb], static_cast<uint16_t>(ctx.gpr[in.rd])); break;
        case PpcOpcode::STHUX: { const uint32_t ea = ctx.gpr[in.ra] + ctx.gpr[in.rb]; mem.write16(ea, static_cast<uint16_t>(ctx.gpr[in.rd])); ctx.gpr[in.ra] = ea; break; }
        case PpcOpcode::STHBRX: mem.write16(ra0(in.ra) + ctx.gpr[in.rb], bswap16(static_cast<uint16_t>(ctx.gpr[in.rd]))); break;
        case PpcOpcode::STW:   mem.write32(ra0(in.ra) + static_cast<uint32_t>(in.simm), ctx.gpr[in.rd]); break;
        case PpcOpcode::STWU:  { const uint32_t ea = ctx.gpr[in.ra] + static_cast<uint32_t>(in.simm); mem.write32(ea, ctx.gpr[in.rd]); ctx.gpr[in.ra] = ea; break; }
        case PpcOpcode::STWX:  mem.write32(ra0(in.ra) + ctx.gpr[in.rb], ctx.gpr[in.rd]); break;
        case PpcOpcode::STWUX: { const uint32_t ea = ctx.gpr[in.ra] + ctx.gpr[in.rb]; mem.write32(ea, ctx.gpr[in.rd]); ctx.gpr[in.ra] = ea; break; }
        case PpcOpcode::STWBRX: mem.write32(ra0(in.ra) + ctx.gpr[in.rb], bswap32(ctx.gpr[in.rd])); break;
        case PpcOpcode::STMW: {
            uint32_t ea = ra0(in.ra) + static_cast<uint32_t>(in.simm);
            for (uint32_t r = in.rd; r < 32; ++r, ea += 4) mem.write32(ea, ctx.gpr[r]);
            break;
        }
        case PpcOpcode::STSWI: {
            uint32_t ea = ra0(in.ra);
            uint32_t nb = (in.rb == 0) ? 32u : in.rb;
            uint32_t r = in.rd;
            while (nb > 0) {
                const uint32_t word = ctx.gpr[r];
                for (uint32_t b = 0; b < 4 && nb > 0; ++b, --nb) {
                    mem.write8(ea++, static_cast<uint8_t>((word >> (24u - b * 8u)) & 0xFFu));
                }
                r = (r + 1u) & 31u;
            }
            break;
        }
        case PpcOpcode::STFIWX: {
            const uint32_t ea = ra0(in.ra) + ctx.gpr[in.rb];
            const uint64_t bits = std::bit_cast<uint64_t>(ctx.fpr[in.rd].ps0);
            mem.write32(ea, static_cast<uint32_t>(bits & 0xFFFFFFFFu));
            break;
        }
        case PpcOpcode::LWARX: {
            const uint32_t ea = ra0(in.ra) + ctx.gpr[in.rb];
            ctx.gpr[in.rd] = mem.read32(ea);
            ctx.reserve_valid = true;
            ctx.reserve_addr = ea;
            break;
        }
        case PpcOpcode::STWCX_RC: {
            const uint32_t ea = ra0(in.ra) + ctx.gpr[in.rb];
            if (ctx.reserve_valid && ctx.reserve_addr == ea) {
                mem.write32(ea, ctx.gpr[in.rd]);
                ctx.set_cr_field(0, 0x2u | ((ctx.xer >> 31) & 1u));
            } else {
                ctx.set_cr_field(0, (ctx.xer >> 31) & 1u);
            }
            ctx.reserve_valid = false;
            break;
        }

        // Floating point & Paired Singles
        case PpcOpcode::LFS: {
            const float v = mem.read_f32(ra0(in.ra) + static_cast<uint32_t>(in.simm));
            ctx.fpr[in.rd].ps0 = v; ctx.fpr[in.rd].ps1 = v;
            break;
        }
        case PpcOpcode::LFSU: {
            const uint32_t ea = ctx.gpr[in.ra] + static_cast<uint32_t>(in.simm);
            const float v = mem.read_f32(ea);
            ctx.fpr[in.rd].ps0 = v; ctx.fpr[in.rd].ps1 = v;
            ctx.gpr[in.ra] = ea;
            break;
        }
        case PpcOpcode::LFSX: {
            const float v = mem.read_f32(ra0(in.ra) + ctx.gpr[in.rb]);
            ctx.fpr[in.rd].ps0 = v; ctx.fpr[in.rd].ps1 = v;
            break;
        }
        case PpcOpcode::LFSUX: {
            const uint32_t ea = ctx.gpr[in.ra] + ctx.gpr[in.rb];
            const float v = mem.read_f32(ea);
            ctx.fpr[in.rd].ps0 = v; ctx.fpr[in.rd].ps1 = v;
            ctx.gpr[in.ra] = ea;
            break;
        }
        case PpcOpcode::LFD:
            ctx.fpr[in.rd].ps0 = mem.read_f64(ra0(in.ra) + static_cast<uint32_t>(in.simm));
            break;
        case PpcOpcode::LFDU: {
            const uint32_t ea = ctx.gpr[in.ra] + static_cast<uint32_t>(in.simm);
            ctx.fpr[in.rd].ps0 = mem.read_f64(ea);
            ctx.gpr[in.ra] = ea;
            break;
        }
        case PpcOpcode::LFDX:
            ctx.fpr[in.rd].ps0 = mem.read_f64(ra0(in.ra) + ctx.gpr[in.rb]);
            break;
        case PpcOpcode::LFDUX: {
            const uint32_t ea = ctx.gpr[in.ra] + ctx.gpr[in.rb];
            ctx.fpr[in.rd].ps0 = mem.read_f64(ea);
            ctx.gpr[in.ra] = ea;
            break;
        }
        case PpcOpcode::STFS:
            mem.write_f32(ra0(in.ra) + static_cast<uint32_t>(in.simm), static_cast<float>(ctx.fpr[in.rd].ps0));
            break;
        case PpcOpcode::STFSU: {
            const uint32_t ea = ctx.gpr[in.ra] + static_cast<uint32_t>(in.simm);
            mem.write_f32(ea, static_cast<float>(ctx.fpr[in.rd].ps0));
            ctx.gpr[in.ra] = ea;
            break;
        }
        case PpcOpcode::STFSX:
            mem.write_f32(ra0(in.ra) + ctx.gpr[in.rb], static_cast<float>(ctx.fpr[in.rd].ps0));
            break;
        case PpcOpcode::STFSUX: {
            const uint32_t ea = ctx.gpr[in.ra] + ctx.gpr[in.rb];
            mem.write_f32(ea, static_cast<float>(ctx.fpr[in.rd].ps0));
            ctx.gpr[in.ra] = ea;
            break;
        }
        case PpcOpcode::STFD:
            mem.write_f64(ra0(in.ra) + static_cast<uint32_t>(in.simm), ctx.fpr[in.rd].ps0);
            break;
        case PpcOpcode::STFDU: {
            const uint32_t ea = ctx.gpr[in.ra] + static_cast<uint32_t>(in.simm);
            mem.write_f64(ea, ctx.fpr[in.rd].ps0);
            ctx.gpr[in.ra] = ea;
            break;
        }
        case PpcOpcode::STFDX:
            mem.write_f64(ra0(in.ra) + ctx.gpr[in.rb], ctx.fpr[in.rd].ps0);
            break;
        case PpcOpcode::STFDUX: {
            const uint32_t ea = ctx.gpr[in.ra] + ctx.gpr[in.rb];
            mem.write_f64(ea, ctx.fpr[in.rd].ps0);
            ctx.gpr[in.ra] = ea;
            break;
        }
        case PpcOpcode::FADDS: {
            const float v = static_cast<float>(ctx.fpr[in.ra].ps0 + ctx.fpr[in.rb].ps0);
            ctx.fpr[in.rd].ps0 = v; ctx.fpr[in.rd].ps1 = v;
            break;
        }
        case PpcOpcode::FADD:  ctx.fpr[in.rd].ps0 = ctx.fpr[in.ra].ps0 + ctx.fpr[in.rb].ps0; break;
        case PpcOpcode::FSUBS: {
            const float v = static_cast<float>(ctx.fpr[in.ra].ps0 - ctx.fpr[in.rb].ps0);
            ctx.fpr[in.rd].ps0 = v; ctx.fpr[in.rd].ps1 = v;
            break;
        }
        case PpcOpcode::FSUB:  ctx.fpr[in.rd].ps0 = ctx.fpr[in.ra].ps0 - ctx.fpr[in.rb].ps0; break;
        case PpcOpcode::FMULS: {
            const float v = static_cast<float>(ctx.fpr[in.ra].ps0 * ctx.fpr[in.rc_reg].ps0);
            ctx.fpr[in.rd].ps0 = v; ctx.fpr[in.rd].ps1 = v;
            break;
        }
        case PpcOpcode::FMUL:  ctx.fpr[in.rd].ps0 = ctx.fpr[in.ra].ps0 * ctx.fpr[in.rc_reg].ps0; break;
        case PpcOpcode::FDIVS: {
            const float v = static_cast<float>(ctx.fpr[in.ra].ps0 / ctx.fpr[in.rb].ps0);
            ctx.fpr[in.rd].ps0 = v; ctx.fpr[in.rd].ps1 = v;
            break;
        }
        case PpcOpcode::FDIV:  ctx.fpr[in.rd].ps0 = ctx.fpr[in.ra].ps0 / ctx.fpr[in.rb].ps0; break;
        case PpcOpcode::FMADDS: {
            const float v = static_cast<float>(ctx.fpr[in.ra].ps0 * ctx.fpr[in.rc_reg].ps0 + ctx.fpr[in.rb].ps0);
            ctx.fpr[in.rd].ps0 = v; ctx.fpr[in.rd].ps1 = v;
            break;
        }
        case PpcOpcode::FMADD:   ctx.fpr[in.rd].ps0 = ctx.fpr[in.ra].ps0 * ctx.fpr[in.rc_reg].ps0 + ctx.fpr[in.rb].ps0; break;
        case PpcOpcode::FMSUBS: {
            const float v = static_cast<float>(ctx.fpr[in.ra].ps0 * ctx.fpr[in.rc_reg].ps0 - ctx.fpr[in.rb].ps0);
            ctx.fpr[in.rd].ps0 = v; ctx.fpr[in.rd].ps1 = v;
            break;
        }
        case PpcOpcode::FMSUB:   ctx.fpr[in.rd].ps0 = ctx.fpr[in.ra].ps0 * ctx.fpr[in.rc_reg].ps0 - ctx.fpr[in.rb].ps0; break;
        case PpcOpcode::FNMADDS: {
            const float v = -static_cast<float>(ctx.fpr[in.ra].ps0 * ctx.fpr[in.rc_reg].ps0 + ctx.fpr[in.rb].ps0);
            ctx.fpr[in.rd].ps0 = v; ctx.fpr[in.rd].ps1 = v;
            break;
        }
        case PpcOpcode::FNMADD:  ctx.fpr[in.rd].ps0 = -(ctx.fpr[in.ra].ps0 * ctx.fpr[in.rc_reg].ps0 + ctx.fpr[in.rb].ps0); break;
        case PpcOpcode::FNMSUBS: {
            const float v = -static_cast<float>(ctx.fpr[in.ra].ps0 * ctx.fpr[in.rc_reg].ps0 - ctx.fpr[in.rb].ps0);
            ctx.fpr[in.rd].ps0 = v; ctx.fpr[in.rd].ps1 = v;
            break;
        }
        case PpcOpcode::FNMSUB:  ctx.fpr[in.rd].ps0 = -(ctx.fpr[in.ra].ps0 * ctx.fpr[in.rc_reg].ps0 - ctx.fpr[in.rb].ps0); break;
        case PpcOpcode::FMR:     ctx.fpr[in.rd].ps0 = ctx.fpr[in.rb].ps0; break;
        case PpcOpcode::FNEG:    ctx.fpr[in.rd].ps0 = -ctx.fpr[in.rb].ps0; break;
        case PpcOpcode::FABS:    ctx.fpr[in.rd].ps0 = std::fabs(ctx.fpr[in.rb].ps0); break;
        case PpcOpcode::FNABS:   ctx.fpr[in.rd].ps0 = -std::fabs(ctx.fpr[in.rb].ps0); break;
        case PpcOpcode::FRSP: {
            const float v = static_cast<float>(ctx.fpr[in.rb].ps0);
            ctx.fpr[in.rd].ps0 = v; ctx.fpr[in.rd].ps1 = v;
            break;
        }
        case PpcOpcode::FSEL:
            ctx.fpr[in.rd].ps0 = (ctx.fpr[in.ra].ps0 >= 0.0) ? ctx.fpr[in.rc_reg].ps0 : ctx.fpr[in.rb].ps0;
            break;
        case PpcOpcode::FCTIWZ: {
            const double d = ctx.fpr[in.rb].ps0;
            int32_t iv = 0;
            if (std::isnan(d) || d <= -2147483648.0) iv = INT32_MIN;
            else if (d >= 2147483647.0) iv = INT32_MAX;
            else iv = static_cast<int32_t>(d);
            const uint64_t packed = 0xFFF8000000000000ull | static_cast<uint32_t>(iv);
            ctx.fpr[in.rd].ps0 = std::bit_cast<double>(packed);
            break;
        }
        case PpcOpcode::FCMPU:
        case PpcOpcode::FCMPO: {
            const double a = ctx.fpr[in.ra].ps0;
            const double b = ctx.fpr[in.rb].ps0;
            uint32_t bits = 0;
            if (std::isnan(a) || std::isnan(b)) bits = 0x1u;
            else if (a < b) bits = 0x8u;
            else if (a > b) bits = 0x4u;
            else            bits = 0x2u;
            ctx.set_cr_field(in.crfd, bits);
            break;
        }
        case PpcOpcode::PS_MSUB:
            ctx.fpr[in.rd].ps0 = static_cast<float>(ctx.fpr[in.ra].ps0 * ctx.fpr[in.rc_reg].ps0 - ctx.fpr[in.rb].ps0);
            ctx.fpr[in.rd].ps1 = static_cast<float>(ctx.fpr[in.ra].ps1 * ctx.fpr[in.rc_reg].ps1 - ctx.fpr[in.rb].ps1);
            break;
        case PpcOpcode::PS_NMADD:
            ctx.fpr[in.rd].ps0 = -static_cast<float>(ctx.fpr[in.ra].ps0 * ctx.fpr[in.rc_reg].ps0 + ctx.fpr[in.rb].ps0);
            ctx.fpr[in.rd].ps1 = -static_cast<float>(ctx.fpr[in.ra].ps1 * ctx.fpr[in.rc_reg].ps1 + ctx.fpr[in.rb].ps1);
            break;
        case PpcOpcode::PS_NMSUB:
            ctx.fpr[in.rd].ps0 = -static_cast<float>(ctx.fpr[in.ra].ps0 * ctx.fpr[in.rc_reg].ps0 - ctx.fpr[in.rb].ps0);
            ctx.fpr[in.rd].ps1 = -static_cast<float>(ctx.fpr[in.ra].ps1 * ctx.fpr[in.rc_reg].ps1 - ctx.fpr[in.rb].ps1);
            break;
        case PpcOpcode::PSQ_LU: {
            const uint32_t ea = ctx.gpr[in.ra] + static_cast<uint32_t>(in.simm);
            ctx.fpr[in.rd].ps0 = mem.read_f32(ea);
            ctx.fpr[in.rd].ps1 = in.w_bit ? 1.0 : mem.read_f32(ea + 4);
            ctx.gpr[in.ra] = ea;
            break;
        }
        case PpcOpcode::PSQ_STU: {
            const uint32_t ea = ctx.gpr[in.ra] + static_cast<uint32_t>(in.simm);
            mem.write_f32(ea, static_cast<float>(ctx.fpr[in.rd].ps0));
            if (!in.w_bit) mem.write_f32(ea + 4, static_cast<float>(ctx.fpr[in.rd].ps1));
            ctx.gpr[in.ra] = ea;
            break;
        }
        case PpcOpcode::PSQ_LUX: {
            const uint32_t ea = ctx.gpr[in.ra] + ctx.gpr[in.rb];
            ctx.fpr[in.rd].ps0 = mem.read_f32(ea);
            ctx.fpr[in.rd].ps1 = in.w_bit ? 1.0 : mem.read_f32(ea + 4);
            ctx.gpr[in.ra] = ea;
            break;
        }
        case PpcOpcode::PSQ_STUX: {
            const uint32_t ea = ctx.gpr[in.ra] + ctx.gpr[in.rb];
            mem.write_f32(ea, static_cast<float>(ctx.fpr[in.rd].ps0));
            if (!in.w_bit) mem.write_f32(ea + 4, static_cast<float>(ctx.fpr[in.rd].ps1));
            ctx.gpr[in.ra] = ea;
            break;
        }
        case PpcOpcode::PS_CMPU0:
        case PpcOpcode::PS_CMPO0: {
            const double a = ctx.fpr[in.ra].ps0, b = ctx.fpr[in.rb].ps0;
            uint32_t bits = (std::isnan(a) || std::isnan(b)) ? 1u : (a < b ? 8u : (a > b ? 4u : 2u));
            ctx.set_cr_field(in.crfd, bits);
            break;
        }
        case PpcOpcode::PS_CMPU1:
        case PpcOpcode::PS_CMPO1: {
            const double a = ctx.fpr[in.ra].ps1, b = ctx.fpr[in.rb].ps1;
            uint32_t bits = (std::isnan(a) || std::isnan(b)) ? 1u : (a < b ? 8u : (a > b ? 4u : 2u));
            ctx.set_cr_field(in.crfd, bits);
            break;
        }
        case PpcOpcode::MFTB: {
            const uint64_t ticks = ctx.instructions_executed * 4ull;
            ctx.gpr[in.rd] = (in.spr == 269) ? static_cast<uint32_t>(ticks >> 32)
                                             : static_cast<uint32_t>(ticks & 0xFFFFFFFFu);
            break;
        }
        case PpcOpcode::PS_ADD:
            ctx.fpr[in.rd].ps0 = static_cast<float>(ctx.fpr[in.ra].ps0 + ctx.fpr[in.rb].ps0);
            ctx.fpr[in.rd].ps1 = static_cast<float>(ctx.fpr[in.ra].ps1 + ctx.fpr[in.rb].ps1);
            break;
        case PpcOpcode::PS_SUB:
            ctx.fpr[in.rd].ps0 = static_cast<float>(ctx.fpr[in.ra].ps0 - ctx.fpr[in.rb].ps0);
            ctx.fpr[in.rd].ps1 = static_cast<float>(ctx.fpr[in.ra].ps1 - ctx.fpr[in.rb].ps1);
            break;
        case PpcOpcode::PS_MUL:
            ctx.fpr[in.rd].ps0 = static_cast<float>(ctx.fpr[in.ra].ps0 * ctx.fpr[in.rc_reg].ps0);
            ctx.fpr[in.rd].ps1 = static_cast<float>(ctx.fpr[in.ra].ps1 * ctx.fpr[in.rc_reg].ps1);
            break;
        case PpcOpcode::PS_MADD:
            ctx.fpr[in.rd].ps0 = static_cast<float>(ctx.fpr[in.ra].ps0 * ctx.fpr[in.rc_reg].ps0 + ctx.fpr[in.rb].ps0);
            ctx.fpr[in.rd].ps1 = static_cast<float>(ctx.fpr[in.ra].ps1 * ctx.fpr[in.rc_reg].ps1 + ctx.fpr[in.rb].ps1);
            break;
        case PpcOpcode::PS_MERGE00: {
            const double a = ctx.fpr[in.ra].ps0, b = ctx.fpr[in.rb].ps0;
            ctx.fpr[in.rd].ps0 = a; ctx.fpr[in.rd].ps1 = b;
            break;
        }
        case PpcOpcode::PS_MERGE01: {
            const double a = ctx.fpr[in.ra].ps0, b = ctx.fpr[in.rb].ps1;
            ctx.fpr[in.rd].ps0 = a; ctx.fpr[in.rd].ps1 = b;
            break;
        }
        case PpcOpcode::PS_MERGE10: {
            const double a = ctx.fpr[in.ra].ps1, b = ctx.fpr[in.rb].ps0;
            ctx.fpr[in.rd].ps0 = a; ctx.fpr[in.rd].ps1 = b;
            break;
        }
        case PpcOpcode::PS_MERGE11: {
            const double a = ctx.fpr[in.ra].ps1, b = ctx.fpr[in.rb].ps1;
            ctx.fpr[in.rd].ps0 = a; ctx.fpr[in.rd].ps1 = b;
            break;
        }
        case PpcOpcode::PSQ_L: {
            const uint32_t ea = ra0(in.ra) + static_cast<uint32_t>(in.simm);
            ctx.fpr[in.rd].ps0 = mem.read_f32(ea);
            ctx.fpr[in.rd].ps1 = in.w_bit ? 1.0 : mem.read_f32(ea + 4);
            break;
        }
        case PpcOpcode::PSQ_ST: {
            const uint32_t ea = ra0(in.ra) + static_cast<uint32_t>(in.simm);
            mem.write_f32(ea, static_cast<float>(ctx.fpr[in.rd].ps0));
            if (!in.w_bit) mem.write_f32(ea + 4, static_cast<float>(ctx.fpr[in.rd].ps1));
            break;
        }

        // SPR & System
        case PpcOpcode::MFSPR:
            if (in.spr == 8)      ctx.gpr[in.rd] = ctx.lr;
            else if (in.spr == 9) ctx.gpr[in.rd] = ctx.ctr;
            else if (in.spr == 1) ctx.gpr[in.rd] = ctx.xer;
            else if (in.spr >= 912 && in.spr <= 919) ctx.gpr[in.rd] = ctx.gqr[in.spr - 912];
            break;
        case PpcOpcode::MTSPR:
            if (in.spr == 8)      ctx.lr = ctx.gpr[in.rd];
            else if (in.spr == 9) ctx.ctr = ctx.gpr[in.rd];
            else if (in.spr == 1) ctx.xer = ctx.gpr[in.rd];
            else if (in.spr >= 912 && in.spr <= 919) ctx.gqr[in.spr - 912] = ctx.gpr[in.rd];
            break;
        case PpcOpcode::SYNC:
        case PpcOpcode::EIEIO:
        case PpcOpcode::ISYNC:
        case PpcOpcode::DCBF:
        case PpcOpcode::DCBST:
        case PpcOpcode::DCBT:
        case PpcOpcode::DCBTST:
        case PpcOpcode::ICBI:
        case PpcOpcode::TW:
        case PpcOpcode::TWI:
        case PpcOpcode::MTFSF:
        case PpcOpcode::MTFSFI:
        case PpcOpcode::MTFSB0:
        case PpcOpcode::MTFSB1:
            break;
        case PpcOpcode::MFFS:
            ctx.fpr[in.rd].ps0 = std::bit_cast<double>(static_cast<uint64_t>(ctx.fpscr));
            break;
        case PpcOpcode::FRES: {
            const float v = static_cast<float>(1.0 / ctx.fpr[in.rb].ps0);
            ctx.fpr[in.rd].ps0 = v; ctx.fpr[in.rd].ps1 = v;
            break;
        }
        case PpcOpcode::FRSQRTE:
            ctx.fpr[in.rd].ps0 = 1.0 / std::sqrt(ctx.fpr[in.rb].ps0);
            break;
        case PpcOpcode::PS_MULS0: {
            const double c = ctx.fpr[in.rc_reg].ps0;
            ctx.fpr[in.rd].ps0 = static_cast<float>(ctx.fpr[in.ra].ps0 * c);
            ctx.fpr[in.rd].ps1 = static_cast<float>(ctx.fpr[in.ra].ps1 * c);
            break;
        }
        case PpcOpcode::PS_MULS1: {
            const double c = ctx.fpr[in.rc_reg].ps1;
            ctx.fpr[in.rd].ps0 = static_cast<float>(ctx.fpr[in.ra].ps0 * c);
            ctx.fpr[in.rd].ps1 = static_cast<float>(ctx.fpr[in.ra].ps1 * c);
            break;
        }
        case PpcOpcode::PS_MADDS0: {
            const double c = ctx.fpr[in.rc_reg].ps0;
            ctx.fpr[in.rd].ps0 = static_cast<float>(ctx.fpr[in.ra].ps0 * c + ctx.fpr[in.rb].ps0);
            ctx.fpr[in.rd].ps1 = static_cast<float>(ctx.fpr[in.ra].ps1 * c + ctx.fpr[in.rb].ps1);
            break;
        }
        case PpcOpcode::PS_MADDS1: {
            const double c = ctx.fpr[in.rc_reg].ps1;
            ctx.fpr[in.rd].ps0 = static_cast<float>(ctx.fpr[in.ra].ps0 * c + ctx.fpr[in.rb].ps0);
            ctx.fpr[in.rd].ps1 = static_cast<float>(ctx.fpr[in.ra].ps1 * c + ctx.fpr[in.rb].ps1);
            break;
        }
        case PpcOpcode::PS_SUM0:
            ctx.fpr[in.rd].ps0 = static_cast<float>(ctx.fpr[in.ra].ps0 + ctx.fpr[in.rb].ps1);
            ctx.fpr[in.rd].ps1 = static_cast<float>(ctx.fpr[in.rc_reg].ps1);
            break;
        case PpcOpcode::PS_SUM1:
            ctx.fpr[in.rd].ps0 = static_cast<float>(ctx.fpr[in.rc_reg].ps0);
            ctx.fpr[in.rd].ps1 = static_cast<float>(ctx.fpr[in.ra].ps0 + ctx.fpr[in.rb].ps1);
            break;
        case PpcOpcode::PS_DIV:
            ctx.fpr[in.rd].ps0 = static_cast<float>(ctx.fpr[in.ra].ps0 / ctx.fpr[in.rb].ps0);
            ctx.fpr[in.rd].ps1 = static_cast<float>(ctx.fpr[in.ra].ps1 / ctx.fpr[in.rb].ps1);
            break;
        case PpcOpcode::PS_SEL:
            ctx.fpr[in.rd].ps0 = (ctx.fpr[in.ra].ps0 >= 0.0) ? ctx.fpr[in.rc_reg].ps0 : ctx.fpr[in.rb].ps0;
            ctx.fpr[in.rd].ps1 = (ctx.fpr[in.ra].ps1 >= 0.0) ? ctx.fpr[in.rc_reg].ps1 : ctx.fpr[in.rb].ps1;
            break;
        case PpcOpcode::PS_RES:
            ctx.fpr[in.rd].ps0 = static_cast<float>(1.0 / ctx.fpr[in.rb].ps0);
            ctx.fpr[in.rd].ps1 = static_cast<float>(1.0 / ctx.fpr[in.rb].ps1);
            break;
        case PpcOpcode::PS_RSQRTE:
            ctx.fpr[in.rd].ps0 = static_cast<float>(1.0 / std::sqrt(ctx.fpr[in.rb].ps0));
            ctx.fpr[in.rd].ps1 = static_cast<float>(1.0 / std::sqrt(ctx.fpr[in.rb].ps1));
            break;
        case PpcOpcode::PS_MR:
            ctx.fpr[in.rd] = ctx.fpr[in.rb];
            break;
        case PpcOpcode::PS_NEG:
            ctx.fpr[in.rd].ps0 = -ctx.fpr[in.rb].ps0;
            ctx.fpr[in.rd].ps1 = -ctx.fpr[in.rb].ps1;
            break;
        case PpcOpcode::PS_ABS:
            ctx.fpr[in.rd].ps0 = std::fabs(ctx.fpr[in.rb].ps0);
            ctx.fpr[in.rd].ps1 = std::fabs(ctx.fpr[in.rb].ps1);
            break;
        case PpcOpcode::PS_NABS:
            ctx.fpr[in.rd].ps0 = -std::fabs(ctx.fpr[in.rb].ps0);
            ctx.fpr[in.rd].ps1 = -std::fabs(ctx.fpr[in.rb].ps1);
            break;
        case PpcOpcode::PSQ_LX: {
            const uint32_t ea = ra0(in.ra) + ctx.gpr[in.rb];
            ctx.fpr[in.rd].ps0 = mem.read_f32(ea);
            ctx.fpr[in.rd].ps1 = in.w_bit ? 1.0 : mem.read_f32(ea + 4);
            break;
        }
        case PpcOpcode::PSQ_STX: {
            const uint32_t ea = ra0(in.ra) + ctx.gpr[in.rb];
            mem.write_f32(ea, static_cast<float>(ctx.fpr[in.rd].ps0));
            if (!in.w_bit) mem.write_f32(ea + 4, static_cast<float>(ctx.fpr[in.rd].ps1));
            break;
        }
        case PpcOpcode::DCBZ: {
            const uint32_t ea = (ra0(in.ra) + ctx.gpr[in.rb]) & ~31u;
            for (uint32_t i = 0; i < 32; i += 4) mem.write32(ea + i, 0);
            break;
        }

        // Branches
        case PpcOpcode::B:
            if (in.lk) {
                ctx.lr = in.addr + 4;
                if (in.branch_target >= min_import_va_ && in.branch_target <= max_import_va_) {
                    if (auto imp_it = imports_by_addr_.find(in.branch_target); imp_it != imports_by_addr_.end()) {
                        os.call_hle(imp_it->second.module_name, imp_it->second.symbol_name, ctx, mem);
                        next_pc = in.addr + 4;
                        return;
                    }
                }
            }
            next_pc = in.branch_target;
            break;
        case PpcOpcode::BC:
            if (eval_branch_cond(in, ctx)) {
                if (in.lk) ctx.lr = in.addr + 4;
                next_pc = in.branch_target;
            }
            break;
        case PpcOpcode::BCLR:
            if (eval_branch_cond(in, ctx)) {
                const uint32_t target = ctx.lr & ~3u;
                if (in.lk) ctx.lr = in.addr + 4;
                next_pc = target;
                returned = true;
            }
            break;
        case PpcOpcode::BCCTR:
            if (eval_branch_cond(in, ctx)) {
                if (in.lk) ctx.lr = in.addr + 4;
                const uint32_t target = ctx.ctr & ~3u;
                if (target == 0 && in.lk && null_bctrl_recoveries_ < 4096u) {
                    null_bctrl_recoveries_++;
                    if (null_bctrl_recoveries_ <= 8u) {
                        char wbuf[128];
                        std::snprintf(wbuf, sizeof(wbuf),
                                      "Null indirect bctrl at PC=0x%08X (r3=0x%08X, r4=0x%08X) -> returning 0",
                                      in.addr, ctx.gpr[3], ctx.gpr[4]);
                        Logger::warn("AOT", wbuf);
                    }
                    ctx.gpr[3] = 0;
                    next_pc = ctx.lr;
                    return;
                }
                if (auto imp_it = imports_by_addr_.find(target); imp_it != imports_by_addr_.end()) {
                    os.call_hle(imp_it->second.module_name, imp_it->second.symbol_name, ctx, mem);
                    next_pc = ctx.lr;
                    return;
                }
                next_pc = target;
            }
            break;
        default:
            Logger::warn("AOT", "Unhandled PowerPC instruction at 0x" + [&] {
                char buf[16]; std::snprintf(buf, sizeof(buf), "%08X", in.addr); return std::string(buf);
            }() + " raw=0x" + [&] {
                char buf[16]; std::snprintf(buf, sizeof(buf), "%08X", in.raw); return std::string(buf);
            }());
            break;
    }
}

void PpcAotEngine::register_dynamic_import(uint32_t addr, const std::string& module_name,
                                           const std::string& symbol_name) {
    RpxImportSymbol sym;
    sym.module_name = module_name;
    sym.symbol_name = symbol_name;
    sym.stub_vaddr = addr;
    sym.original_vaddr = addr;
    sym.is_data = false;
    imports_by_addr_[addr] = std::move(sym);
    min_import_va_ = std::min(min_import_va_, addr);
    max_import_va_ = std::max(max_import_va_, addr);
}

VoidResult PpcAotEngine::execute(uint32_t entry_addr, PpcCpuState& ctx, GuestMemory& mem, CafeOsRuntime& os,
                                 uint64_t max_steps, const std::atomic<bool>* stop_flag) {
    ctx.pc = entry_addr;
    ctx.lr = RETURN_SENTINEL_LR;
    ctx.halted = false;
    os.init_main_thread(ctx);

    uint64_t steps = 0;
    uint32_t slice_steps = 0;
    const PpcInsn* flat_insns_ptr = flat_insns_.data();
    const uint8_t* flat_flags_ptr = flat_flags_.data();
    void* const* flat_arm64_ptr = flat_arm64_entries_.data();
    uint8_t* const* page_tbl = mem.page_table();
    size_t last_rpl_seg = 0;
    using NativeBlockFn = uint32_t (*)(PpcCpuState*, uint8_t* const*);

    while (steps < max_steps) {
        if ((steps & 4095u) == 0 && stop_flag && stop_flag->load(std::memory_order_relaxed)) {
            ctx.halted = true;
            return VoidResult::ok();
        }
        // Handle thread exit / halt: if a worker thread exits cleanly (not fatal), switch back to another runnable thread!
        if (ctx.halted || ctx.pc == RETURN_SENTINEL_LR) {
            if (!os.has_fatal_error() && os.has_other_runnable_threads() && os.schedule_next_thread(ctx, true, &mem)) {
                slice_steps = 0;
                continue;
            }
            break;
        }

        // Cooperative time-slicing & yield switching between guest Cafe OS threads.
        // MainThread gets 65K insns; worker threads get 65K normally, or 256K when MainThread is pacing in GX2 swaps
        // (so SM3DW's SceneInitThread loads fast during blank VSync frames without starving ASA's MainThread during boot!).
        const uint32_t quantum = (os.active_thread_va() == 0xE0001000u)
            ? 65536u
            : ((os.diagnostics().gx2_swaps > 0) ? 262144u : 16384u);
        if ((slice_steps >= quantum || os.consume_yield_request()) && os.has_other_runnable_threads()) {
            os.schedule_next_thread(ctx, false, &mem);
            slice_steps = 0;
        }

        const uint32_t pc = ctx.pc;

        // Ultra-fast O(1) flat path for main .text instructions (zero hash/binary searches!)
        if (pc >= flat_base_ && pc < flat_end_) [[likely]] {
            const size_t slot = static_cast<size_t>((pc - flat_base_) >> 2);
            const uint8_t flag = flat_flags_ptr[slot];
            if (flag == 1u) [[likely]] {
                uint32_t next_pc = pc + 4;
                bool returned = false;
                exec_single(flat_insns_ptr[slot], ctx, mem, os, next_pc, returned);
                ctx.pc = next_pc;
                ctx.instructions_executed++;
                steps++;
                slice_steps++;
                continue;
            } else if (flag == 2u) {
                auto native_fn = reinterpret_cast<NativeBlockFn>(flat_arm64_ptr[slot]);
                const uint32_t ran = native_fn(&ctx, page_tbl);
                if (ran > 0u) {
                    ctx.pc = pc + (ran << 2);
                    ctx.instructions_executed += ran;
                    steps += ran;
                    slice_steps += ran;
                    continue;
                }
                // Immediate bailout on first instruction (e.g. unmapped/page-crossing fastmem): fall through to exact C++ path
                uint32_t next_pc = pc + 4;
                bool returned = false;
                exec_single(flat_insns_ptr[slot], ctx, mem, os, next_pc, returned);
                ctx.pc = next_pc;
                ctx.instructions_executed++;
                steps++;
                slice_steps++;
                continue;
            }
        }

        // Fast O(1) MRU flat segment lookup for dynamically loaded .rpl modules (Unity C# assemblies, MK8 RPLs, etc.)
        if (!rpl_segments_.empty()) {
            const size_t seg_count = rpl_segments_.size();
            size_t hit_idx = seg_count;
            if (last_rpl_seg < seg_count &&
                pc >= rpl_segments_[last_rpl_seg].base && pc < rpl_segments_[last_rpl_seg].end) {
                hit_idx = last_rpl_seg;
            } else {
                for (size_t si = 0; si < seg_count; ++si) {
                    if (pc >= rpl_segments_[si].base && pc < rpl_segments_[si].end) {
                        hit_idx = si;
                        last_rpl_seg = si;
                        break;
                    }
                }
            }
            if (hit_idx < seg_count) {
                const auto& seg = rpl_segments_[hit_idx];
                const size_t slot = static_cast<size_t>((pc - seg.base) >> 2);
                const uint8_t flag = seg.flags[slot];
                if (flag == 1u) {
                    uint32_t next_pc = pc + 4;
                    bool returned = false;
                    exec_single(seg.insns[slot], ctx, mem, os, next_pc, returned);
                    ctx.pc = next_pc;
                    ctx.instructions_executed++;
                    steps++;
                    slice_steps++;
                    continue;
                } else if (flag == 2u) {
                    auto native_fn = reinterpret_cast<NativeBlockFn>(seg.arm64_entries[slot]);
                    const uint32_t ran = native_fn(&ctx, page_tbl);
                    if (ran > 0u) {
                        ctx.pc = pc + (ran << 2);
                        ctx.instructions_executed += ran;
                        steps += ran;
                        slice_steps += ran;
                        continue;
                    }
                    uint32_t next_pc = pc + 4;
                    bool returned = false;
                    exec_single(seg.insns[slot], ctx, mem, os, next_pc, returned);
                    ctx.pc = next_pc;
                    ctx.instructions_executed++;
                    steps++;
                    slice_steps++;
                    continue;
                }
            }
        }

        // Check Cafe OS import trampoline only when PC falls inside the import VA range
        if (pc >= min_import_va_ && pc <= max_import_va_) {
            if (auto imp_it = imports_by_addr_.find(pc); imp_it != imports_by_addr_.end()) {
                os.call_hle(imp_it->second.module_name, imp_it->second.symbol_name, ctx, mem);
                ctx.pc = ctx.lr;
                steps++;
                slice_steps++;
                continue;
            }
        }

        // Guard against jumping to NULL or unmapped guest memory
        if (pc == 0 || pc < 0x01000000u) {
            char msg[160];
            std::snprintf(msg, sizeof(msg),
                          "Halted: invalid branch target PC=0x%08X (LR=0x%08X, CTR=0x%08X, r3=0x%08X, r4=0x%08X)",
                          pc, ctx.lr, ctx.ctr, ctx.gpr[3], ctx.gpr[4]);
            Logger::error("AOT", msg);
            ctx.halted = true;
            return VoidResult::err(msg);
        }

        // Fallback O(log N) lookup for dynamic RPL modules or dynamically generated guest code
        PpcInsn in{};
        bool found_compiled = false;
        if (!funcs_.empty()) {
            auto it = std::upper_bound(funcs_.begin(), funcs_.end(), pc,
                                       [](uint32_t pc_val, const CompiledFunc& f) { return pc_val < f.start_addr; });
            if (it != funcs_.begin()) {
                --it;
                if (pc >= it->start_addr && pc < it->end_addr) {
                    const size_t direct_idx = static_cast<size_t>((pc - it->start_addr) >> 2);
                    if (direct_idx < it->insns.size() && it->insns[direct_idx].addr == pc) {
                        in = it->insns[direct_idx];
                        found_compiled = true;
                    } else if (auto idx_it = it->addr_to_index.find(pc); idx_it != it->addr_to_index.end()) {
                        in = it->insns[idx_it->second];
                        found_compiled = true;
                    }
                }
            }
        }
        if (!found_compiled) {
            if (!mem.translate(pc, 4)) {
                char msg[160];
                std::snprintf(msg, sizeof(msg),
                              "Halted: unmapped code fetch at PC=0x%08X (LR=0x%08X, CTR=0x%08X, r3=0x%08X)",
                              pc, ctx.lr, ctx.ctr, ctx.gpr[3]);
                Logger::error("AOT", msg);
                ctx.halted = true;
                return VoidResult::err(msg);
            }
            const uint32_t raw = mem.read32(pc);
            in = decode_ppc(raw, pc);
        }

        uint32_t next_pc = pc + 4;
        bool returned = false;
        exec_single(in, ctx, mem, os, next_pc, returned);
        ctx.pc = next_pc;
        ctx.instructions_executed++;
        steps++;
        slice_steps++;
    }

    if (os.has_fatal_error()) {
        return VoidResult::err(os.fatal_error());
    }
    if (steps >= max_steps && !ctx.halted && ctx.pc != RETURN_SENTINEL_LR) {
        return VoidResult::err("Execution reached step budget (" + std::to_string(max_steps) + ")");
    }
    return VoidResult::ok();
}

void PpcAotEngine::execute_callback(uint32_t entry_addr, PpcCpuState& sub_ctx, GuestMemory& mem, CafeOsRuntime& os,
                                    uint64_t max_steps, const std::atomic<bool>* stop_flag) {
    if (in_callback_) return;
    in_callback_ = true;
    sub_ctx.pc = entry_addr;
    sub_ctx.lr = RETURN_SENTINEL_LR;
    sub_ctx.halted = false;
    uint64_t steps = 0;
    const PpcInsn* flat_insns_ptr = flat_insns_.data();
    const uint8_t* flat_flags_ptr = flat_flags_.data();
    while (steps < max_steps && !sub_ctx.halted && sub_ctx.pc != RETURN_SENTINEL_LR) {
        if ((steps & 4095u) == 0 && stop_flag && stop_flag->load(std::memory_order_relaxed)) break;
        const uint32_t pc = sub_ctx.pc;
        if (pc >= flat_base_ && pc < flat_end_) [[likely]] {
            const size_t slot = static_cast<size_t>((pc - flat_base_) >> 2);
            if (flat_flags_ptr[slot] != 0u) [[likely]] {
                uint32_t next_pc = pc + 4;
                bool returned = false;
                exec_single(flat_insns_ptr[slot], sub_ctx, mem, os, next_pc, returned);
                sub_ctx.pc = next_pc;
                steps++;
                continue;
            }
        }
        if (pc >= min_import_va_ && pc <= max_import_va_) {
            if (auto imp_it = imports_by_addr_.find(pc); imp_it != imports_by_addr_.end()) {
                os.call_hle(imp_it->second.module_name, imp_it->second.symbol_name, sub_ctx, mem);
                sub_ctx.pc = sub_ctx.lr;
                steps++;
                continue;
            }
        }
        if (pc == 0 || pc < 0x01000000u) break;
        PpcInsn in{};
        bool found = false;
        for (const auto& seg : rpl_segments_) {
            if (pc >= seg.base && pc < seg.end) {
                const size_t slot = static_cast<size_t>((pc - seg.base) >> 2);
                if (seg.flags[slot] != 0u) {
                    in = seg.insns[slot];
                    found = true;
                }
                break;
            }
        }
        if (!found) {
            if (!mem.translate(pc, 4)) break;
            in = decode_ppc(mem.read32(pc), pc);
        }
        uint32_t next_pc = pc + 4;
        bool returned = false;
        exec_single(in, sub_ctx, mem, os, next_pc, returned);
        sub_ctx.pc = next_pc;
        steps++;
    }
    in_callback_ = false;
}

} // namespace unative
