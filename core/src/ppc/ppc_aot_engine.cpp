#include "unative/ppc/ppc_aot_engine.hpp"
#include "unative/cafe/cafe_os.hpp"
#include "unative/cafe/memory.hpp"
#include "unative/common/endian.hpp"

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
// Minimal clean-room AArch64 AOT emitter for pure leaf integer functions:
// Signature: void fn(PpcCpuState* ctx) -> x0 holds &ctx.gpr[0]
// Uses w9, w10 as scratch registers to keep ARM64 ABI callee-saved registers untouched.
inline void emit_u32(std::vector<uint32_t>& buf, uint32_t insn) { buf.push_back(insn); }

inline void emit_ldr_gpr(std::vector<uint32_t>& buf, uint32_t wt, uint8_t ppc_r) {
    // LDR Wt, [X0, #(ppc_r * 4)]
    emit_u32(buf, 0xB9400000u | (static_cast<uint32_t>(ppc_r) << 10) | (0u << 5) | (wt & 31u));
}

inline void emit_str_gpr(std::vector<uint32_t>& buf, uint32_t wt, uint8_t ppc_r) {
    // STR Wt, [X0, #(ppc_r * 4)]
    emit_u32(buf, 0xB9000000u | (static_cast<uint32_t>(ppc_r) << 10) | (0u << 5) | (wt & 31u));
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
#endif

} // namespace

PpcAotEngine::PpcAotEngine() = default;

PpcAotEngine::~PpcAotEngine() {
    release_code_slab();
}

void PpcAotEngine::release_code_slab() {
#if defined(__aarch64__) && (defined(__linux__) || defined(__ANDROID__))
    if (code_slab_) {
        munmap(code_slab_, code_slab_size_);
    }
#endif
    code_slab_ = nullptr;
    code_slab_size_ = 0;
    code_slab_used_ = 0;
}

void PpcAotEngine::try_emit_arm64_leaf(CompiledFunc& fn) {
#if defined(__aarch64__) && (defined(__linux__) || defined(__ANDROID__))
    if (fn.insns.empty() || !is_ppc_return(fn.insns.back())) return;

    // Verify all instructions in this leaf function are supported by the fast native ARM64 emitter
    for (size_t i = 0; i + 1 < fn.insns.size(); ++i) {
        const auto& in = fn.insns[i];
        switch (in.op) {
            case PpcOpcode::ADDI:
            case PpcOpcode::ADDIS:
            case PpcOpcode::ADD:
            case PpcOpcode::SUBF:
            case PpcOpcode::MULLW:
            case PpcOpcode::OR:
            case PpcOpcode::XOR:
            case PpcOpcode::AND:
            case PpcOpcode::ORI:
                if (in.rc) return; // Keep CR-modifying instructions in full path for now
                break;
            default:
                return;
        }
    }

    std::vector<uint32_t> code;
    code.reserve(fn.insns.size() * 4 + 4);

    for (size_t i = 0; i + 1 < fn.insns.size(); ++i) {
        const auto& in = fn.insns[i];
        switch (in.op) {
            case PpcOpcode::ADDI:
                if (in.ra == 0) {
                    emit_mov_imm32(code, 9, static_cast<uint32_t>(in.simm));
                } else {
                    emit_ldr_gpr(code, 9, in.ra);
                    emit_mov_imm32(code, 10, static_cast<uint32_t>(in.simm));
                    emit_u32(code, 0x0B0A0129u); // ADD W9, W9, W10
                }
                emit_str_gpr(code, 9, in.rd);
                break;
            case PpcOpcode::ADDIS:
                if (in.ra == 0) {
                    emit_mov_imm32(code, 9, in.uimm << 16);
                } else {
                    emit_ldr_gpr(code, 9, in.ra);
                    emit_mov_imm32(code, 10, in.uimm << 16);
                    emit_u32(code, 0x0B0A0129u); // ADD W9, W9, W10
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
            case PpcOpcode::OR:
                emit_ldr_gpr(code, 9, in.rd);
                emit_ldr_gpr(code, 10, in.rb);
                emit_u32(code, 0x2A0A0129u); // ORR W9, W9, W10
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
                emit_ldr_gpr(code, 10, in.rb);
                emit_u32(code, 0x0A0A0129u); // AND W9, W9, W10
                emit_str_gpr(code, 9, in.ra);
                break;
            case PpcOpcode::ORI:
                if (!(in.rd == 0 && in.ra == 0 && in.uimm == 0)) {
                    emit_ldr_gpr(code, 9, in.rd);
                    emit_mov_imm32(code, 10, in.uimm);
                    emit_u32(code, 0x2A0A0129u); // ORR W9, W9, W10
                    emit_str_gpr(code, 9, in.ra);
                }
                break;
            default:
                return;
        }
    }
    emit_u32(code, 0xD65F03C0u); // RET

    const size_t bytes = code.size() * sizeof(uint32_t);
    if (!code_slab_) {
        code_slab_size_ = 4u * 1024u * 1024u; // 4 MiB AOT slab
        void* mem = mmap(nullptr, code_slab_size_, PROT_READ | PROT_WRITE,
                         MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
        if (mem == MAP_FAILED) return;
        code_slab_ = mem;
        code_slab_used_ = 0;
    }
    if (code_slab_used_ + bytes > code_slab_size_) return;

    auto* dst = static_cast<uint8_t*>(code_slab_) + code_slab_used_;
    std::memcpy(dst, code.data(), bytes);
    code_slab_used_ += (bytes + 15u) & ~15u;
    fn.arm64_entry = dst;
    report_.native_arm64_blocks++;
    report_.used_native_arm64_codegen = true;
#else
    (void)fn;
#endif
}

AotCompilationReport PpcAotEngine::compile_module(const RpxModule& mod, const PpcProgramCfg& cfg) {
    const auto t0 = std::chrono::steady_clock::now();
    release_code_slab();
    funcs_.clear();
    func_by_addr_.clear();
    imports_by_addr_.clear();
    report_ = {};

    for (const auto& imp : mod.imports) {
        imports_by_addr_[imp.stub_vaddr] = imp;
    }
    report_.hle_trampolines = imports_by_addr_.size();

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
        try_emit_arm64_leaf(cf);

        const size_t idx = funcs_.size();
        func_by_addr_[cf.start_addr] = idx;
        funcs_.push_back(std::move(cf));
    }

#if defined(__aarch64__) && (defined(__linux__) || defined(__ANDROID__))
    if (code_slab_ && code_slab_used_ > 0) {
        mprotect(code_slab_, code_slab_size_, PROT_READ | PROT_EXEC);
        __builtin___clear_cache(static_cast<char*>(code_slab_),
                                static_cast<char*>(code_slab_) + code_slab_used_);
    }
#endif

    report_.functions_compiled = funcs_.size();
    const auto t1 = std::chrono::steady_clock::now();
    report_.compile_time_ms = std::chrono::duration<double, std::milli>(t1 - t0).count();

    Logger::info("AOT", "Compiled " + std::to_string(report_.functions_compiled) + " functions (" +
                        std::to_string(report_.instructions_compiled) + " insns, " +
                        std::to_string(report_.native_arm64_blocks) + " native ARM64 blocks) in " +
                        std::to_string(report_.compile_time_ms) + " ms");
    return report_;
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
            if (in.rc) ctx.set_cr0(ctx.gpr[in.rd]);
            break;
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
        case PpcOpcode::SRAWI: {
            const int32_t val = static_cast<int32_t>(ctx.gpr[in.rd]);
            ctx.gpr[in.ra] = static_cast<uint32_t>(val >> in.sh);
            ctx.set_carry(val < 0 && in.sh > 0 && ((ctx.gpr[in.rd] & ((1u << in.sh) - 1u)) != 0));
            if (in.rc) ctx.set_cr0(ctx.gpr[in.ra]);
            break;
        }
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
        case PpcOpcode::LBZ:  ctx.gpr[in.rd] = mem.read8(ra0(in.ra) + static_cast<uint32_t>(in.simm)); break;
        case PpcOpcode::LBZU: { const uint32_t ea = ctx.gpr[in.ra] + static_cast<uint32_t>(in.simm); ctx.gpr[in.rd] = mem.read8(ea); ctx.gpr[in.ra] = ea; break; }
        case PpcOpcode::LBZX: ctx.gpr[in.rd] = mem.read8(ra0(in.ra) + ctx.gpr[in.rb]); break;
        case PpcOpcode::LHZ:  ctx.gpr[in.rd] = mem.read16(ra0(in.ra) + static_cast<uint32_t>(in.simm)); break;
        case PpcOpcode::LHZX: ctx.gpr[in.rd] = mem.read16(ra0(in.ra) + ctx.gpr[in.rb]); break;
        case PpcOpcode::LHA:  ctx.gpr[in.rd] = static_cast<uint32_t>(static_cast<int32_t>(static_cast<int16_t>(mem.read16(ra0(in.ra) + static_cast<uint32_t>(in.simm))))); break;
        case PpcOpcode::LWZ:  ctx.gpr[in.rd] = mem.read32(ra0(in.ra) + static_cast<uint32_t>(in.simm)); break;
        case PpcOpcode::LWZU: { const uint32_t ea = ctx.gpr[in.ra] + static_cast<uint32_t>(in.simm); ctx.gpr[in.rd] = mem.read32(ea); ctx.gpr[in.ra] = ea; break; }
        case PpcOpcode::LWZX: ctx.gpr[in.rd] = mem.read32(ra0(in.ra) + ctx.gpr[in.rb]); break;
        case PpcOpcode::LWBRX: ctx.gpr[in.rd] = bswap32(mem.read32(ra0(in.ra) + ctx.gpr[in.rb])); break;
        case PpcOpcode::LMW: {
            uint32_t ea = ra0(in.ra) + static_cast<uint32_t>(in.simm);
            for (uint32_t r = in.rd; r < 32; ++r, ea += 4) ctx.gpr[r] = mem.read32(ea);
            break;
        }
        case PpcOpcode::STB:  mem.write8(ra0(in.ra) + static_cast<uint32_t>(in.simm), static_cast<uint8_t>(ctx.gpr[in.rd])); break;
        case PpcOpcode::STBU: { const uint32_t ea = ctx.gpr[in.ra] + static_cast<uint32_t>(in.simm); mem.write8(ea, static_cast<uint8_t>(ctx.gpr[in.rd])); ctx.gpr[in.ra] = ea; break; }
        case PpcOpcode::STBX: mem.write8(ra0(in.ra) + ctx.gpr[in.rb], static_cast<uint8_t>(ctx.gpr[in.rd])); break;
        case PpcOpcode::STH:  mem.write16(ra0(in.ra) + static_cast<uint32_t>(in.simm), static_cast<uint16_t>(ctx.gpr[in.rd])); break;
        case PpcOpcode::STHX: mem.write16(ra0(in.ra) + ctx.gpr[in.rb], static_cast<uint16_t>(ctx.gpr[in.rd])); break;
        case PpcOpcode::STW:  mem.write32(ra0(in.ra) + static_cast<uint32_t>(in.simm), ctx.gpr[in.rd]); break;
        case PpcOpcode::STWU: { const uint32_t ea = ctx.gpr[in.ra] + static_cast<uint32_t>(in.simm); mem.write32(ea, ctx.gpr[in.rd]); ctx.gpr[in.ra] = ea; break; }
        case PpcOpcode::STWX: mem.write32(ra0(in.ra) + ctx.gpr[in.rb], ctx.gpr[in.rd]); break;
        case PpcOpcode::STWBRX: mem.write32(ra0(in.ra) + ctx.gpr[in.rb], bswap32(ctx.gpr[in.rd])); break;
        case PpcOpcode::STMW: {
            uint32_t ea = ra0(in.ra) + static_cast<uint32_t>(in.simm);
            for (uint32_t r = in.rd; r < 32; ++r, ea += 4) mem.write32(ea, ctx.gpr[r]);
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
            ctx.fpr[in.rd].ps0 = v;
            ctx.fpr[in.rd].ps1 = v;
            break;
        }
        case PpcOpcode::LFD:
            ctx.fpr[in.rd].ps0 = mem.read_f64(ra0(in.ra) + static_cast<uint32_t>(in.simm));
            break;
        case PpcOpcode::STFS:
            mem.write_f32(ra0(in.ra) + static_cast<uint32_t>(in.simm), static_cast<float>(ctx.fpr[in.rd].ps0));
            break;
        case PpcOpcode::STFD:
            mem.write_f64(ra0(in.ra) + static_cast<uint32_t>(in.simm), ctx.fpr[in.rd].ps0);
            break;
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
        case PpcOpcode::FMADDS: {
            const float v = static_cast<float>(ctx.fpr[in.ra].ps0 * ctx.fpr[in.rc_reg].ps0 + ctx.fpr[in.rb].ps0);
            ctx.fpr[in.rd].ps0 = v; ctx.fpr[in.rd].ps1 = v;
            break;
        }
        case PpcOpcode::FMR:   ctx.fpr[in.rd].ps0 = ctx.fpr[in.rb].ps0; break;
        case PpcOpcode::FNEG:  ctx.fpr[in.rd].ps0 = -ctx.fpr[in.rb].ps0; break;
        case PpcOpcode::FABS:  ctx.fpr[in.rd].ps0 = std::fabs(ctx.fpr[in.rb].ps0); break;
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
        case PpcOpcode::ICBI:
            break;
        case PpcOpcode::DCBZ: {
            const uint32_t ea = (ra0(in.ra) + ctx.gpr[in.rb]) & ~31u;
            for (uint32_t i = 0; i < 32; i += 4) mem.write32(ea + i, 0);
            break;
        }

        // Branches
        case PpcOpcode::B:
            if (in.lk) {
                ctx.lr = in.addr + 4;
                if (auto imp_it = imports_by_addr_.find(in.branch_target); imp_it != imports_by_addr_.end()) {
                    os.call_hle(imp_it->second.module_name, imp_it->second.symbol_name, ctx, mem);
                    next_pc = in.addr + 4;
                    return;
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
                if (auto imp_it = imports_by_addr_.find(target); imp_it != imports_by_addr_.end()) {
                    os.call_hle(imp_it->second.module_name, imp_it->second.symbol_name, ctx, mem);
                    next_pc = in.addr + 4;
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

VoidResult PpcAotEngine::execute(uint32_t entry_addr, PpcCpuState& ctx, GuestMemory& mem, CafeOsRuntime& os,
                                 uint64_t max_steps) {
    ctx.pc = entry_addr;
    ctx.lr = RETURN_SENTINEL_LR;
    ctx.halted = false;

    uint64_t steps = 0;
    while (!ctx.halted && ctx.pc != RETURN_SENTINEL_LR && steps < max_steps) {
        // Fast path: check if PC is the start of a native ARM64 AOT leaf function
        auto fn_it = func_by_addr_.find(ctx.pc);
        if (fn_it != func_by_addr_.end()) {
            const CompiledFunc& cf = funcs_[fn_it->second];
            if (cf.arm64_entry != nullptr) {
                using NativeLeafFn = void (*)(PpcCpuState*);
                auto native_fn = reinterpret_cast<NativeLeafFn>(cf.arm64_entry);
                native_fn(&ctx);
                ctx.instructions_executed += cf.insns.size();
                steps += cf.insns.size();
                ctx.pc = ctx.lr;
                continue;
            }
        }

        // Check Cafe OS import trampoline directly (e.g., via tail call / indirect jump)
        if (auto imp_it = imports_by_addr_.find(ctx.pc); imp_it != imports_by_addr_.end()) {
            os.call_hle(imp_it->second.module_name, imp_it->second.symbol_name, ctx, mem);
            ctx.pc = ctx.lr;
            continue;
        }

        // Decode from compiled function block if available, else direct from guest memory
        PpcInsn in{};
        bool found_compiled = false;
        for (const auto& cf : funcs_) {
            if (ctx.pc >= cf.start_addr && ctx.pc < cf.end_addr) {
                if (auto idx_it = cf.addr_to_index.find(ctx.pc); idx_it != cf.addr_to_index.end()) {
                    in = cf.insns[idx_it->second];
                    found_compiled = true;
                    break;
                }
            }
        }
        if (!found_compiled) {
            const uint32_t raw = mem.read32(ctx.pc);
            in = decode_ppc(raw, ctx.pc);
        }

        uint32_t next_pc = ctx.pc + 4;
        bool returned = false;
        exec_single(in, ctx, mem, os, next_pc, returned);
        ctx.pc = next_pc;
        ctx.instructions_executed++;
        steps++;
    }

    if (steps >= max_steps && !ctx.halted && ctx.pc != RETURN_SENTINEL_LR) {
        return VoidResult::err("Execution reached step budget (" + std::to_string(max_steps) + ")");
    }
    return VoidResult::ok();
}

} // namespace unative
