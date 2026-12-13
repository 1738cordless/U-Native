#include "unative/ppc/ppc_decoder.hpp"

#include <cstdio>

namespace unative {

namespace {

inline int32_t sign_extend(uint32_t val, int bits) noexcept {
    const uint32_t shift = 32u - static_cast<uint32_t>(bits);
    return static_cast<int32_t>(val << shift) >> shift;
}

inline uint16_t decode_spr(uint32_t raw) noexcept {
    const uint32_t lo = (raw >> 16) & 0x1Fu;
    const uint32_t hi = (raw >> 11) & 0x1Fu;
    return static_cast<uint16_t>((hi << 5) | lo);
}

} // namespace

PpcInsn decode_ppc(uint32_t raw, uint32_t addr) noexcept {
    PpcInsn in{};
    in.addr = addr;
    in.raw = raw;

    const uint32_t primary = (raw >> 26) & 0x3Fu;
    in.rd     = static_cast<uint8_t>((raw >> 21) & 0x1Fu);
    in.ra     = static_cast<uint8_t>((raw >> 16) & 0x1Fu);
    in.rb     = static_cast<uint8_t>((raw >> 11) & 0x1Fu);
    in.rc_reg = static_cast<uint8_t>((raw >> 6) & 0x1Fu);
    in.rc     = (raw & 1u) != 0;
    in.lk     = (raw & 1u) != 0;
    in.aa     = (raw & 2u) != 0;
    in.uimm   = raw & 0xFFFFu;
    in.simm   = sign_extend(in.uimm, 16);
    in.crfd   = static_cast<uint8_t>((raw >> 23) & 0x7u);
    in.bo     = in.rd;
    in.bi     = in.ra;

    switch (primary) {
        case 3:  in.op = PpcOpcode::TWI; break;
        case 4: { // Paired Singles SIMD (Espresso)
            const uint32_t xo10 = (raw >> 1) & 0x3FFu;
            const uint32_t xo6  = (raw >> 1) & 0x3Fu;
            const uint32_t xo5  = (raw >> 1) & 0x1Fu;
            if (xo6 == 6 || xo6 == 7 || xo6 == 38 || xo6 == 39) {
                in.w_bit = ((raw >> 10) & 1u) != 0;
                in.gqr_idx = static_cast<uint8_t>((raw >> 7) & 7u);
                if (xo6 == 6)       in.op = PpcOpcode::PSQ_LX;
                else if (xo6 == 7)  in.op = PpcOpcode::PSQ_STX;
                else if (xo6 == 38) in.op = PpcOpcode::PSQ_LUX;
                else                in.op = PpcOpcode::PSQ_STUX;
                break;
            }
            switch (xo5) {
                case 10: in.op = PpcOpcode::PS_SUM0; break;
                case 11: in.op = PpcOpcode::PS_SUM1; break;
                case 12: in.op = PpcOpcode::PS_MULS0; break;
                case 13: in.op = PpcOpcode::PS_MULS1; break;
                case 14: in.op = PpcOpcode::PS_MADDS0; break;
                case 15: in.op = PpcOpcode::PS_MADDS1; break;
                case 18: in.op = PpcOpcode::PS_DIV; break;
                case 20: in.op = PpcOpcode::PS_SUB; break;
                case 21: in.op = PpcOpcode::PS_ADD; break;
                case 23: in.op = PpcOpcode::PS_SEL; break;
                case 24: in.op = PpcOpcode::PS_RES; break;
                case 25: in.op = PpcOpcode::PS_MUL; break;
                case 26: in.op = PpcOpcode::PS_RSQRTE; break;
                case 28: in.op = PpcOpcode::PS_MSUB; break;
                case 29: in.op = PpcOpcode::PS_MADD; break;
                case 30: in.op = PpcOpcode::PS_NMSUB; break;
                case 31: in.op = PpcOpcode::PS_NMADD; break;
                default:
                    switch (xo10) {
                        case 0:   in.op = PpcOpcode::PS_CMPU0; break;
                        case 32:  in.op = PpcOpcode::PS_CMPO0; break;
                        case 40:  in.op = PpcOpcode::PS_NEG; break;
                        case 64:  in.op = PpcOpcode::PS_CMPU1; break;
                        case 72:  in.op = PpcOpcode::PS_MR; break;
                        case 96:  in.op = PpcOpcode::PS_CMPO1; break;
                        case 136: in.op = PpcOpcode::PS_NABS; break;
                        case 264: in.op = PpcOpcode::PS_ABS; break;
                        case 528: in.op = PpcOpcode::PS_MERGE00; break;
                        case 560: in.op = PpcOpcode::PS_MERGE01; break;
                        case 592: in.op = PpcOpcode::PS_MERGE10; break;
                        case 624: in.op = PpcOpcode::PS_MERGE11; break;
                        default:  break;
                    }
                    break;
            }
            break;
        }
        case 7:  in.op = PpcOpcode::MULLI; in.rc = false; break;
        case 8:  in.op = PpcOpcode::SUBFIC; in.rc = false; break;
        case 10: in.op = PpcOpcode::CMPLI; in.rc = false; break;
        case 11: in.op = PpcOpcode::CMPI; in.rc = false; break;
        case 12: in.op = PpcOpcode::ADDIC; in.rc = false; break;
        case 13: in.op = PpcOpcode::ADDIC; in.rc = true; break;
        case 14: in.op = PpcOpcode::ADDI; in.rc = false; break;
        case 15: in.op = PpcOpcode::ADDIS; in.rc = false; break;
        case 16: {
            in.op = PpcOpcode::BC;
            const int32_t bd = sign_extend(raw & 0xFFFCu, 16);
            in.branch_target = in.aa ? static_cast<uint32_t>(bd)
                                     : static_cast<uint32_t>(static_cast<int32_t>(addr) + bd);
            break;
        }
        case 17: in.op = PpcOpcode::SC; break;
        case 18: {
            in.op = PpcOpcode::B;
            const int32_t li = sign_extend(raw & 0x03FFFFFCu, 26);
            in.branch_target = in.aa ? static_cast<uint32_t>(li)
                                     : static_cast<uint32_t>(static_cast<int32_t>(addr) + li);
            break;
        }
        case 19: {
            const uint32_t xo = (raw >> 1) & 0x3FFu;
            switch (xo) {
                case 16:  in.op = PpcOpcode::BCLR; break;
                case 33:  in.op = PpcOpcode::CRNOR; break;
                case 129: in.op = PpcOpcode::CRANDC; break;
                case 150: in.op = PpcOpcode::ISYNC; break;
                case 193: in.op = PpcOpcode::CRXOR; break;
                case 225: in.op = PpcOpcode::CRNAND; break;
                case 257: in.op = PpcOpcode::CRAND; break;
                case 289: in.op = PpcOpcode::CREQV; break;
                case 417: in.op = PpcOpcode::CRORC; break;
                case 449: in.op = PpcOpcode::CROR; break;
                case 528: in.op = PpcOpcode::BCCTR; break;
                default:  break;
            }
            break;
        }
        case 20:
            in.op = PpcOpcode::RLWIMI;
            in.sh = in.rb;
            in.mb = static_cast<uint8_t>((raw >> 6) & 0x1Fu);
            in.me = static_cast<uint8_t>((raw >> 1) & 0x1Fu);
            break;
        case 21:
            in.op = PpcOpcode::RLWINM;
            in.sh = in.rb;
            in.mb = static_cast<uint8_t>((raw >> 6) & 0x1Fu);
            in.me = static_cast<uint8_t>((raw >> 1) & 0x1Fu);
            break;
        case 23:
            in.op = PpcOpcode::RLWNM;
            in.mb = static_cast<uint8_t>((raw >> 6) & 0x1Fu);
            in.me = static_cast<uint8_t>((raw >> 1) & 0x1Fu);
            break;
        case 24: in.op = PpcOpcode::ORI; in.rc = false; break;
        case 25: in.op = PpcOpcode::ORIS; in.rc = false; break;
        case 26: in.op = PpcOpcode::XORI; in.rc = false; break;
        case 27: in.op = PpcOpcode::XORIS; in.rc = false; break;
        case 28: in.op = PpcOpcode::ANDI_RC; in.rc = true; break;
        case 29: in.op = PpcOpcode::ANDIS_RC; in.rc = true; break;
        case 31: {
            const uint32_t xo = (raw >> 1) & 0x3FFu;
            in.oe = (raw & (1u << 10)) != 0;
            switch (xo) {
                case 0:   in.op = PpcOpcode::CMP; break;
                case 4:   in.op = PpcOpcode::TW; break;
                case 8:   case 520: in.op = PpcOpcode::SUBFC; break;
                case 10:  case 522: in.op = PpcOpcode::ADDC; break;
                case 11:  in.op = PpcOpcode::MULHWU; break;
                case 19:  in.op = PpcOpcode::MFCR; break;
                case 20:  in.op = PpcOpcode::LWARX; break;
                case 23:  in.op = PpcOpcode::LWZX; break;
                case 24:  in.op = PpcOpcode::SLW; break;
                case 26:  in.op = PpcOpcode::CNTLZW; break;
                case 28:  in.op = PpcOpcode::AND; break;
                case 32:  in.op = PpcOpcode::CMPL; break;
                case 40:  case 552: in.op = PpcOpcode::SUBF; break;
                case 54:  in.op = PpcOpcode::DCBST; break;
                case 55:  in.op = PpcOpcode::LWZUX; break;
                case 60:  in.op = PpcOpcode::ANDC; break;
                case 75:  in.op = PpcOpcode::MULHW; break;
                case 86:  in.op = PpcOpcode::DCBF; break;
                case 87:  in.op = PpcOpcode::LBZX; break;
                case 104: case 616: in.op = PpcOpcode::NEG; break;
                case 119: in.op = PpcOpcode::LBZUX; break;
                case 124: in.op = PpcOpcode::NOR; break;
                case 136: case 648: in.op = PpcOpcode::SUBFE; break;
                case 138: case 650: in.op = PpcOpcode::ADDE; break;
                case 144:
                    in.op = PpcOpcode::MTCRF;
                    in.crm = static_cast<uint8_t>((raw >> 12) & 0xFFu);
                    break;
                case 150: in.op = PpcOpcode::STWCX_RC; in.rc = true; break;
                case 151: in.op = PpcOpcode::STWX; break;
                case 183: in.op = PpcOpcode::STWUX; break;
                case 200: case 712: in.op = PpcOpcode::SUBFZE; break;
                case 202: case 714: in.op = PpcOpcode::ADDZE; break;
                case 215: in.op = PpcOpcode::STBX; break;
                case 232: case 744: in.op = PpcOpcode::SUBFME; break;
                case 234: case 746: in.op = PpcOpcode::ADDME; break;
                case 235: case 747: in.op = PpcOpcode::MULLW; break;
                case 246: in.op = PpcOpcode::DCBTST; break;
                case 247: in.op = PpcOpcode::STBUX; break;
                case 266: case 778: in.op = PpcOpcode::ADD; break;
                case 278: in.op = PpcOpcode::DCBT; break;
                case 279: in.op = PpcOpcode::LHZX; break;
                case 284: in.op = PpcOpcode::EQV; break;
                case 311: in.op = PpcOpcode::LHZUX; break;
                case 316: in.op = PpcOpcode::XOR; break;
                case 339:
                    in.op = PpcOpcode::MFSPR;
                    in.spr = decode_spr(raw);
                    break;
                case 343: in.op = PpcOpcode::LHAX; break;
                case 371:
                    in.op = PpcOpcode::MFTB;
                    in.spr = decode_spr(raw);
                    break;
                case 375: in.op = PpcOpcode::LHAUX; break;
                case 407: in.op = PpcOpcode::STHX; break;
                case 412: in.op = PpcOpcode::ORC; break;
                case 439: in.op = PpcOpcode::STHUX; break;
                case 444: in.op = PpcOpcode::OR; break;
                case 459: case 971: in.op = PpcOpcode::DIVWU; break;
                case 467:
                    in.op = PpcOpcode::MTSPR;
                    in.spr = decode_spr(raw);
                    break;
                case 476: in.op = PpcOpcode::NAND; break;
                case 491: case 1003: in.op = PpcOpcode::DIVW; break;
                case 534: in.op = PpcOpcode::LWBRX; break;
                case 535: in.op = PpcOpcode::LFSX; break;
                case 536: in.op = PpcOpcode::SRW; break;
                case 567: in.op = PpcOpcode::LFSUX; break;
                case 597: in.op = PpcOpcode::LSWI; break;
                case 598: in.op = PpcOpcode::SYNC; break;
                case 599: in.op = PpcOpcode::LFDX; break;
                case 631: in.op = PpcOpcode::LFDUX; break;
                case 662: in.op = PpcOpcode::STWBRX; break;
                case 663: in.op = PpcOpcode::STFSX; break;
                case 695: in.op = PpcOpcode::STFSUX; break;
                case 725: in.op = PpcOpcode::STSWI; break;
                case 727: in.op = PpcOpcode::STFDX; break;
                case 759: in.op = PpcOpcode::STFDUX; break;
                case 790: in.op = PpcOpcode::LHBRX; break;
                case 792: in.op = PpcOpcode::SRAW; break;
                case 824:
                    in.op = PpcOpcode::SRAWI;
                    in.sh = in.rb;
                    break;
                case 854: in.op = PpcOpcode::EIEIO; break;
                case 918: in.op = PpcOpcode::STHBRX; break;
                case 922: in.op = PpcOpcode::EXTSH; break;
                case 954: in.op = PpcOpcode::EXTSB; break;
                case 982: in.op = PpcOpcode::ICBI; break;
                case 983: in.op = PpcOpcode::STFIWX; break;
                case 1014: in.op = PpcOpcode::DCBZ; break;
                default:
                    break;
            }
            break;
        }
        case 32: in.op = PpcOpcode::LWZ; break;
        case 33: in.op = PpcOpcode::LWZU; break;
        case 34: in.op = PpcOpcode::LBZ; break;
        case 35: in.op = PpcOpcode::LBZU; break;
        case 36: in.op = PpcOpcode::STW; break;
        case 37: in.op = PpcOpcode::STWU; break;
        case 38: in.op = PpcOpcode::STB; break;
        case 39: in.op = PpcOpcode::STBU; break;
        case 40: in.op = PpcOpcode::LHZ; break;
        case 41: in.op = PpcOpcode::LHZU; break;
        case 42: in.op = PpcOpcode::LHA; break;
        case 43: in.op = PpcOpcode::LHAU; break;
        case 44: in.op = PpcOpcode::STH; break;
        case 45: in.op = PpcOpcode::STHU; break;
        case 46: in.op = PpcOpcode::LMW; break;
        case 47: in.op = PpcOpcode::STMW; break;
        case 48: in.op = PpcOpcode::LFS; break;
        case 49: in.op = PpcOpcode::LFSU; break;
        case 50: in.op = PpcOpcode::LFD; break;
        case 51: in.op = PpcOpcode::LFDU; break;
        case 52: in.op = PpcOpcode::STFS; break;
        case 53: in.op = PpcOpcode::STFSU; break;
        case 54: in.op = PpcOpcode::STFD; break;
        case 55: in.op = PpcOpcode::STFDU; break;
        case 56:
            in.op = PpcOpcode::PSQ_L;
            in.w_bit = ((raw >> 15) & 1u) != 0;
            in.gqr_idx = static_cast<uint8_t>((raw >> 12) & 7u);
            in.simm = sign_extend(raw & 0xFFFu, 12);
            break;
        case 57:
            in.op = PpcOpcode::PSQ_LU;
            in.w_bit = ((raw >> 15) & 1u) != 0;
            in.gqr_idx = static_cast<uint8_t>((raw >> 12) & 7u);
            in.simm = sign_extend(raw & 0xFFFu, 12);
            break;
        case 59: {
            const uint32_t xo5 = (raw >> 1) & 0x1Fu;
            switch (xo5) {
                case 18: in.op = PpcOpcode::FDIVS; break;
                case 20: in.op = PpcOpcode::FSUBS; break;
                case 21: in.op = PpcOpcode::FADDS; break;
                case 24: in.op = PpcOpcode::FRES; break;
                case 25: in.op = PpcOpcode::FMULS; break;
                case 28: in.op = PpcOpcode::FMSUBS; break;
                case 29: in.op = PpcOpcode::FMADDS; break;
                case 30: in.op = PpcOpcode::FNMSUBS; break;
                case 31: in.op = PpcOpcode::FNMADDS; break;
                default: break;
            }
            break;
        }
        case 60:
            in.op = PpcOpcode::PSQ_ST;
            in.w_bit = ((raw >> 15) & 1u) != 0;
            in.gqr_idx = static_cast<uint8_t>((raw >> 12) & 7u);
            in.simm = sign_extend(raw & 0xFFFu, 12);
            break;
        case 61:
            in.op = PpcOpcode::PSQ_STU;
            in.w_bit = ((raw >> 15) & 1u) != 0;
            in.gqr_idx = static_cast<uint8_t>((raw >> 12) & 7u);
            in.simm = sign_extend(raw & 0xFFFu, 12);
            break;
        case 63: {
            const uint32_t xo5  = (raw >> 1) & 0x1Fu;
            const uint32_t xo10 = (raw >> 1) & 0x3FFu;
            switch (xo5) {
                case 18: in.op = PpcOpcode::FDIV; break;
                case 20: in.op = PpcOpcode::FSUB; break;
                case 21: in.op = PpcOpcode::FADD; break;
                case 23: in.op = PpcOpcode::FSEL; break;
                case 25: in.op = PpcOpcode::FMUL; break;
                case 26: in.op = PpcOpcode::FRSQRTE; break;
                case 28: in.op = PpcOpcode::FMSUB; break;
                case 29: in.op = PpcOpcode::FMADD; break;
                case 30: in.op = PpcOpcode::FNMSUB; break;
                case 31: in.op = PpcOpcode::FNMADD; break;
                default:
                    switch (xo10) {
                        case 0:   in.op = PpcOpcode::FCMPU; break;
                        case 12:  in.op = PpcOpcode::FRSP; break;
                        case 15:  in.op = PpcOpcode::FCTIWZ; break;
                        case 32:  in.op = PpcOpcode::FCMPO; break;
                        case 38:  in.op = PpcOpcode::MTFSB1; break;
                        case 40:  in.op = PpcOpcode::FNEG; break;
                        case 70:  in.op = PpcOpcode::MTFSB0; break;
                        case 72:  in.op = PpcOpcode::FMR; break;
                        case 134: in.op = PpcOpcode::MTFSFI; break;
                        case 136: in.op = PpcOpcode::FNABS; break;
                        case 264: in.op = PpcOpcode::FABS; break;
                        case 583: in.op = PpcOpcode::MFFS; break;
                        case 711: in.op = PpcOpcode::MTFSF; break;
                        default:  break;
                    }
                    break;
            }
            break;
        }
        default:
            break;
    }

    return in;
}

bool is_ppc_branch(PpcOpcode op) noexcept {
    return op == PpcOpcode::B || op == PpcOpcode::BC ||
           op == PpcOpcode::BCLR || op == PpcOpcode::BCCTR;
}

bool is_ppc_call(const PpcInsn& insn) noexcept {
    return (insn.op == PpcOpcode::B || insn.op == PpcOpcode::BC || insn.op == PpcOpcode::BCCTR) && insn.lk;
}

bool is_ppc_return(const PpcInsn& insn) noexcept {
    return insn.op == PpcOpcode::BCLR && !insn.lk && (insn.bo & 0x14u) == 0x14u;
}

std::string format_ppc_insn(const PpcInsn& in) {
    char buf[96];
    switch (in.op) {
        case PpcOpcode::B:
            std::snprintf(buf, sizeof(buf), "%s 0x%08X", in.lk ? "bl" : "b", in.branch_target);
            break;
        case PpcOpcode::BC:
            std::snprintf(buf, sizeof(buf), "bc %u, %u, 0x%08X", in.bo, in.bi, in.branch_target);
            break;
        case PpcOpcode::BCLR:
            std::snprintf(buf, sizeof(buf), "%s", is_ppc_return(in) ? "blr" : "bclr");
            break;
        case PpcOpcode::BCCTR:
            std::snprintf(buf, sizeof(buf), "%s", in.lk ? "bctrl" : "bctr");
            break;
        case PpcOpcode::ADDI:
            if (in.ra == 0) std::snprintf(buf, sizeof(buf), "li r%u, %d", in.rd, in.simm);
            else            std::snprintf(buf, sizeof(buf), "addi r%u, r%u, %d", in.rd, in.ra, in.simm);
            break;
        case PpcOpcode::ADDIS:
            if (in.ra == 0) std::snprintf(buf, sizeof(buf), "lis r%u, 0x%X", in.rd, in.uimm);
            else            std::snprintf(buf, sizeof(buf), "addis r%u, r%u, 0x%X", in.rd, in.ra, in.uimm);
            break;
        case PpcOpcode::ORI:
            if (in.rd == 0 && in.ra == 0 && in.uimm == 0) std::snprintf(buf, sizeof(buf), "nop");
            else std::snprintf(buf, sizeof(buf), "ori r%u, r%u, 0x%X", in.ra, in.rd, in.uimm);
            break;
        case PpcOpcode::LWZ:
            std::snprintf(buf, sizeof(buf), "lwz r%u, %d(r%u)", in.rd, in.simm, in.ra);
            break;
        case PpcOpcode::STW:
            std::snprintf(buf, sizeof(buf), "stw r%u, %d(r%u)", in.rd, in.simm, in.ra);
            break;
        case PpcOpcode::STWU:
            std::snprintf(buf, sizeof(buf), "stwu r%u, %d(r%u)", in.rd, in.simm, in.ra);
            break;
        case PpcOpcode::MFSPR:
            if (in.spr == 8) std::snprintf(buf, sizeof(buf), "mflr r%u", in.rd);
            else             std::snprintf(buf, sizeof(buf), "mfspr r%u, %u", in.rd, in.spr);
            break;
        case PpcOpcode::MTSPR:
            if (in.spr == 8) std::snprintf(buf, sizeof(buf), "mtlr r%u", in.rd);
            else             std::snprintf(buf, sizeof(buf), "mtspr %u, r%u", in.spr, in.rd);
            break;
        default:
            std::snprintf(buf, sizeof(buf), "op(%u) raw=0x%08X", static_cast<unsigned>(in.op), in.raw);
            break;
    }
    return buf;
}

} // namespace unative
