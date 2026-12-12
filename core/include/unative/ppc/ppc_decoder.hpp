#pragma once

#include <cstdint>
#include <string>

namespace unative {

enum class PpcOpcode : uint16_t {
    Unknown = 0,

    // Branches
    B,
    BC,
    BCLR,
    BCCTR,

    // Integer Arithmetic & Logic
    ADDI, ADDIS, ADDIC, ADD, ADDC, ADDE, ADDZE, ADDME,
    SUBF, SUBFC, SUBFE, SUBFZE, SUBFME, SUBFIC, NEG,
    MULLI, MULLW, MULHW, MULHWU, DIVW, DIVWU,
    ORI, ORIS, OR, ORC,
    ANDI_RC, ANDIS_RC, AND, ANDC,
    XORI, XORIS, XOR, NOR, EQV, NAND,
    EXTSB, EXTSH, CNTLZW,

    // Shifts & Rotates
    RLWINM, RLWIMI, RLWNM,
    SLW, SRW, SRAW, SRAWI,

    // Compare & Condition Register
    CMPI, CMP, CMPLI, CMPL,
    CRAND, CRANDC, CREQV, CRNAND, CRNOR, CROR, CRORC, CRXOR,
    MFCR, MTCRF,

    // Loads & Stores
    LBZ, LBZU, LBZX, LBZUX,
    LHZ, LHZU, LHZX, LHZUX, LHA, LHAU, LHAX, LHAUX, LHBRX,
    LWZ, LWZU, LWZX, LWZUX, LWBRX, LMW, LSWI,
    STB, STBU, STBX, STBUX,
    STH, STHU, STHX, STHUX, STHBRX,
    STW, STWU, STWX, STWUX, STWBRX, STMW, STSWI,
    LWARX, STWCX_RC,

    // Floating Point & Paired Singles (Espresso SIMD)
    LFS, LFSU, LFSX, LFSUX, LFD, LFDU, LFDX, LFDUX,
    STFS, STFSU, STFSX, STFSUX, STFD, STFDU, STFDX, STFDUX, STFIWX,
    FADD, FADDS, FSUB, FSUBS, FMUL, FMULS, FDIV, FDIVS,
    FMADD, FMADDS, FMSUB, FMSUBS, FNMADD, FNMADDS, FNMSUB, FNMSUBS,
    FMR, FNEG, FABS, FNABS, FRSP, FCTIWZ, FCMPU, FCMPO, FSEL,
    FRES, FRSQRTE, MFFS, MTFSF, MTFSFI, MTFSB0, MTFSB1,
    PS_ADD, PS_SUB, PS_MUL, PS_DIV, PS_MADD, PS_MSUB, PS_NMADD, PS_NMSUB,
    PS_SUM0, PS_SUM1, PS_MULS0, PS_MULS1, PS_MADDS0, PS_MADDS1,
    PS_SEL, PS_RES, PS_RSQRTE,
    PS_MR, PS_NEG, PS_ABS, PS_NABS,
    PS_MERGE00, PS_MERGE01, PS_MERGE10, PS_MERGE11,
    PS_CMPU0, PS_CMPO0, PS_CMPU1, PS_CMPO1,
    PSQ_L, PSQ_LU, PSQ_ST, PSQ_STU, PSQ_LX, PSQ_LUX, PSQ_STX, PSQ_STUX,

    // SPR & System / Cache / Trap
    MFSPR, MTSPR, MFTB, TW, TWI,
    SC, SYNC, EIEIO, ISYNC, DCBF, DCBST, DCBT, DCBTST, DCBZ, ICBI,
};

struct PpcInsn {
    uint32_t addr = 0;
    uint32_t raw = 0;
    PpcOpcode op = PpcOpcode::Unknown;

    uint8_t rd = 0;    // Also rs for stores/logical, or fd/fs for FP
    uint8_t ra = 0;
    uint8_t rb = 0;
    uint8_t rc_reg = 0; // FP 'C' operand (fmadd)
    uint8_t bo = 0;
    uint8_t bi = 0;
    uint8_t crfd = 0;
    uint8_t sh = 0;
    uint8_t mb = 0;
    uint8_t me = 0;
    uint8_t crm = 0;
    uint8_t gqr_idx = 0;
    uint16_t spr = 0;

    int32_t simm = 0;
    uint32_t uimm = 0;
    uint32_t branch_target = 0;

    bool rc = false;   // Record bit (update CR0)
    bool lk = false;   // Link bit (save LR)
    bool aa = false;   // Absolute address branch
    bool oe = false;   // Overflow enable
    bool w_bit = false; // Paired-singles single-value flag
};

// Decodes a single 32-bit Big-Endian (already byte-swapped to host uint32_t) PowerPC Espresso instruction.
PpcInsn decode_ppc(uint32_t raw, uint32_t addr) noexcept;

// Formats a decoded instruction as readable assembly for logs and diagnostics.
std::string format_ppc_insn(const PpcInsn& insn);

// Returns true if the instruction unconditionally or conditionally terminates a basic block.
[[nodiscard]] bool is_ppc_branch(PpcOpcode op) noexcept;

// Returns true if the instruction is a subroutine call (bl / bcl / bctrl).
[[nodiscard]] bool is_ppc_call(const PpcInsn& insn) noexcept;

// Returns true if the instruction is a return (blr / bclr without link).
[[nodiscard]] bool is_ppc_return(const PpcInsn& insn) noexcept;

} // namespace unative
