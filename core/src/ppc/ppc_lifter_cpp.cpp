#include "unative/ppc/ppc_lifter_cpp.hpp"

#include <cstdio>
#include <sstream>

namespace unative {

namespace {

std::string hex32(uint32_t v) {
    char buf[16];
    std::snprintf(buf, sizeof(buf), "0x%08Xu", v);
    return buf;
}

uint32_t make_ppc_mask(uint8_t mb, uint8_t me) {
    uint32_t mask_start = 0xFFFFFFFFu >> mb;
    uint32_t mask_end = 0xFFFFFFFFu << (31u - me);
    return (mb <= me) ? (mask_start & mask_end) : (mask_start | mask_end);
}

std::string cond_expr(uint8_t bo, uint8_t bi) {
    const bool ctr_ok = (bo & 0x04u) != 0;
    const bool cond_ok = (bo & 0x10u) != 0;
    std::string expr;
    if (!ctr_ok) {
        expr += "(--ctx.ctr ";
        expr += ((bo & 0x02u) != 0) ? "== 0)" : "!= 0)";
    }
    if (!cond_ok) {
        if (!expr.empty()) expr += " && ";
        expr += "(ctx.get_cr_bit(" + std::to_string(bi) + ") == ";
        expr += ((bo & 0x08u) != 0) ? "1u)" : "0u)";
    }
    return expr.empty() ? "true" : expr;
}

void emit_insn(std::ostringstream& out, const PpcInsn& in, const PpcFunction& fn,
               const RpxModule& mod, const PpcProgramCfg& cfg, bool emit_comments) {
    if (emit_comments) {
        out << "    // " << hex32(in.addr) << ": " << format_ppc_insn(in) << "\n";
    }
    auto ra_or_zero = [&](uint8_t ra) -> std::string {
        return (ra == 0) ? "0u" : ("ctx.gpr[" + std::to_string(ra) + "]");
    };
    auto g = [](uint8_t r) -> std::string { return "ctx.gpr[" + std::to_string(r) + "]"; };
    auto f = [](uint8_t r) -> std::string { return "ctx.fpr[" + std::to_string(r) + "]"; };

    switch (in.op) {
        case PpcOpcode::ADDI:
            out << "    " << g(in.rd) << " = " << ra_or_zero(in.ra) << " + static_cast<uint32_t>(" << in.simm << ");\n";
            if (in.rc) out << "    ctx.set_cr0(" << g(in.rd) << ");\n";
            break;
        case PpcOpcode::ADDIS:
            out << "    " << g(in.rd) << " = " << ra_or_zero(in.ra) << " + " << hex32(in.uimm << 16) << ";\n";
            break;
        case PpcOpcode::ADD:
            out << "    " << g(in.rd) << " = " << g(in.ra) << " + " << g(in.rb) << ";\n";
            if (in.rc) out << "    ctx.set_cr0(" << g(in.rd) << ");\n";
            break;
        case PpcOpcode::SUBF:
            out << "    " << g(in.rd) << " = " << g(in.rb) << " - " << g(in.ra) << ";\n";
            if (in.rc) out << "    ctx.set_cr0(" << g(in.rd) << ");\n";
            break;
        case PpcOpcode::MULLI:
            out << "    " << g(in.rd) << " = static_cast<uint32_t>(static_cast<int32_t>(" << g(in.ra) << ") * " << in.simm << ");\n";
            break;
        case PpcOpcode::MULLW:
            out << "    " << g(in.rd) << " = static_cast<uint32_t>(static_cast<int32_t>(" << g(in.ra) << ") * static_cast<int32_t>(" << g(in.rb) << "));\n";
            if (in.rc) out << "    ctx.set_cr0(" << g(in.rd) << ");\n";
            break;
        case PpcOpcode::ORI:
            if (!(in.rd == 0 && in.ra == 0 && in.uimm == 0)) {
                out << "    " << g(in.ra) << " = " << g(in.rd) << " | " << hex32(in.uimm) << ";\n";
            }
            break;
        case PpcOpcode::ORIS:
            out << "    " << g(in.ra) << " = " << g(in.rd) << " | " << hex32(in.uimm << 16) << ";\n";
            break;
        case PpcOpcode::OR:
            out << "    " << g(in.ra) << " = " << g(in.rd) << " | " << g(in.rb) << ";\n";
            if (in.rc) out << "    ctx.set_cr0(" << g(in.ra) << ");\n";
            break;
        case PpcOpcode::XOR:
            out << "    " << g(in.ra) << " = " << g(in.rd) << " ^ " << g(in.rb) << ";\n";
            if (in.rc) out << "    ctx.set_cr0(" << g(in.ra) << ");\n";
            break;
        case PpcOpcode::AND:
            out << "    " << g(in.ra) << " = " << g(in.rd) << " & " << g(in.rb) << ";\n";
            if (in.rc) out << "    ctx.set_cr0(" << g(in.ra) << ");\n";
            break;
        case PpcOpcode::ANDI_RC:
            out << "    " << g(in.ra) << " = " << g(in.rd) << " & " << hex32(in.uimm) << "; ctx.set_cr0(" << g(in.ra) << ");\n";
            break;
        case PpcOpcode::RLWINM: {
            const uint32_t mask = make_ppc_mask(in.mb, in.me);
            out << "    " << g(in.ra) << " = std::rotl(" << g(in.rd) << ", " << static_cast<int>(in.sh)
                << ") & " << hex32(mask) << ";\n";
            if (in.rc) out << "    ctx.set_cr0(" << g(in.ra) << ");\n";
            break;
        }
        case PpcOpcode::CMPI:
            out << "    ctx.set_cr_signed(" << static_cast<int>(in.crfd) << ", static_cast<int32_t>(" << g(in.ra) << "), " << in.simm << ");\n";
            break;
        case PpcOpcode::CMP:
            out << "    ctx.set_cr_signed(" << static_cast<int>(in.crfd) << ", static_cast<int32_t>(" << g(in.ra) << "), static_cast<int32_t>(" << g(in.rb) << "));\n";
            break;
        case PpcOpcode::CMPLI:
            out << "    ctx.set_cr_unsigned(" << static_cast<int>(in.crfd) << ", " << g(in.ra) << ", " << hex32(in.uimm) << ");\n";
            break;
        case PpcOpcode::CMPL:
            out << "    ctx.set_cr_unsigned(" << static_cast<int>(in.crfd) << ", " << g(in.ra) << ", " << g(in.rb) << ");\n";
            break;
        case PpcOpcode::LWZ:
            out << "    " << g(in.rd) << " = mem.read32(" << ra_or_zero(in.ra) << " + static_cast<uint32_t>(" << in.simm << "));\n";
            break;
        case PpcOpcode::LBZ:
            out << "    " << g(in.rd) << " = mem.read8(" << ra_or_zero(in.ra) << " + static_cast<uint32_t>(" << in.simm << "));\n";
            break;
        case PpcOpcode::LHZ:
            out << "    " << g(in.rd) << " = mem.read16(" << ra_or_zero(in.ra) << " + static_cast<uint32_t>(" << in.simm << "));\n";
            break;
        case PpcOpcode::STW:
            out << "    mem.write32(" << ra_or_zero(in.ra) << " + static_cast<uint32_t>(" << in.simm << "), " << g(in.rd) << ");\n";
            break;
        case PpcOpcode::STWU:
            out << "    { uint32_t ea = " << g(in.ra) << " + static_cast<uint32_t>(" << in.simm
                << "); mem.write32(ea, " << g(in.rd) << "); " << g(in.ra) << " = ea; }\n";
            break;
        case PpcOpcode::STB:
            out << "    mem.write8(" << ra_or_zero(in.ra) << " + static_cast<uint32_t>(" << in.simm << "), static_cast<uint8_t>(" << g(in.rd) << "));\n";
            break;
        case PpcOpcode::STH:
            out << "    mem.write16(" << ra_or_zero(in.ra) << " + static_cast<uint32_t>(" << in.simm << "), static_cast<uint16_t>(" << g(in.rd) << "));\n";
            break;
        case PpcOpcode::LFS:
            out << "    { float v = mem.read_f32(" << ra_or_zero(in.ra) << " + static_cast<uint32_t>(" << in.simm
                << ")); " << f(in.rd) << ".ps0 = v; " << f(in.rd) << ".ps1 = v; }\n";
            break;
        case PpcOpcode::STFS:
            out << "    mem.write_f32(" << ra_or_zero(in.ra) << " + static_cast<uint32_t>(" << in.simm
                << "), static_cast<float>(" << f(in.rd) << ".ps0));\n";
            break;
        case PpcOpcode::FADDS:
            out << "    { float v = static_cast<float>(" << f(in.ra) << ".ps0 + " << f(in.rb) << ".ps0); "
                << f(in.rd) << ".ps0 = v; " << f(in.rd) << ".ps1 = v; }\n";
            break;
        case PpcOpcode::PS_ADD:
            out << "    " << f(in.rd) << ".ps0 = static_cast<float>(" << f(in.ra) << ".ps0 + " << f(in.rb) << ".ps0); "
                << f(in.rd) << ".ps1 = static_cast<float>(" << f(in.ra) << ".ps1 + " << f(in.rb) << ".ps1);\n";
            break;
        case PpcOpcode::PS_MUL:
            out << "    " << f(in.rd) << ".ps0 = static_cast<float>(" << f(in.ra) << ".ps0 * " << f(in.rc_reg) << ".ps0); "
                << f(in.rd) << ".ps1 = static_cast<float>(" << f(in.ra) << ".ps1 * " << f(in.rc_reg) << ".ps1);\n";
            break;
        case PpcOpcode::MFSPR:
            if (in.spr == 8)      out << "    " << g(in.rd) << " = ctx.lr;\n";
            else if (in.spr == 9) out << "    " << g(in.rd) << " = ctx.ctr;\n";
            else if (in.spr == 1) out << "    " << g(in.rd) << " = ctx.xer;\n";
            break;
        case PpcOpcode::MTSPR:
            if (in.spr == 8)      out << "    ctx.lr = " << g(in.rd) << ";\n";
            else if (in.spr == 9) out << "    ctx.ctr = " << g(in.rd) << ";\n";
            else if (in.spr == 1) out << "    ctx.xer = " << g(in.rd) << ";\n";
            break;
        case PpcOpcode::B:
            if (in.lk) {
                out << "    ctx.lr = " << hex32(in.addr + 4) << ";\n";
                auto imp_it = mod.import_by_vaddr.find(in.branch_target);
                if (imp_it != mod.import_by_vaddr.end()) {
                    const auto& imp = mod.imports[imp_it->second];
                    out << "    os.call_hle(\"" << imp.module_name << "\", \"" << imp.symbol_name << "\", ctx, mem);\n";
                } else if (auto fn_it = cfg.func_by_addr.find(in.branch_target); fn_it != cfg.func_by_addr.end()) {
                    out << "    " << cfg.functions[fn_it->second].name << "(ctx, mem, os);\n";
                } else {
                    out << "    dispatch_indirect(" << hex32(in.branch_target) << ", ctx, mem, os);\n";
                }
            } else if (fn.internal_labels.contains(in.branch_target)) {
                char lbl[32];
                std::snprintf(lbl, sizeof(lbl), "L_%08X", in.branch_target);
                out << "    goto " << lbl << ";\n";
            } else {
                out << "    dispatch_indirect(" << hex32(in.branch_target) << ", ctx, mem, os); return;\n";
            }
            break;
        case PpcOpcode::BC:
            if (fn.internal_labels.contains(in.branch_target)) {
                char lbl[32];
                std::snprintf(lbl, sizeof(lbl), "L_%08X", in.branch_target);
                out << "    if (" << cond_expr(in.bo, in.bi) << ") goto " << lbl << ";\n";
            } else {
                out << "    if (" << cond_expr(in.bo, in.bi) << ") { dispatch_indirect("
                    << hex32(in.branch_target) << ", ctx, mem, os); return; }\n";
            }
            break;
        case PpcOpcode::BCLR:
            if (is_ppc_return(in)) {
                out << "    return;\n";
            } else {
                out << "    if (" << cond_expr(in.bo, in.bi) << ") return;\n";
            }
            break;
        case PpcOpcode::BCCTR:
            if (in.lk) {
                out << "    if (" << cond_expr(in.bo, in.bi) << ") { ctx.lr = " << hex32(in.addr + 4)
                    << "; dispatch_indirect(ctx.ctr, ctx, mem, os); }\n";
            } else {
                out << "    if (" << cond_expr(in.bo, in.bi) << ") { dispatch_indirect(ctx.ctr, ctx, mem, os); return; }\n";
            }
            break;
        default:
            out << "    // [fallback] unhandled opcode " << static_cast<int>(in.op) << " raw=" << hex32(in.raw) << "\n";
            break;
    }
}

} // namespace

std::string lift_rpx_to_cpp(const RpxModule& mod, const PpcProgramCfg& cfg, const CppLiftOptions& opts) {
    std::ostringstream out;
    out << "// Auto-generated by U Native Static Recompiler (PowerPC Espresso -> C++20)\n";
    out << "// Source module: " << mod.name << " | Functions: " << cfg.functions.size() << "\n";
    out << "#include <bit>\n";
    out << "#include <cstdint>\n";
    out << "#include \"unative/ppc/ppc_state.hpp\"\n";
    out << "#include \"unative/cafe/memory.hpp\"\n";
    out << "#include \"unative/cafe/cafe_os.hpp\"\n\n";
    out << "namespace " << opts.namespace_name << " {\n\n";
    out << "using namespace unative;\n\n";

    // Forward declarations
    out << "void dispatch_indirect(uint32_t addr, PpcCpuState& ctx, GuestMemory& mem, CafeOsRuntime& os);\n";
    for (const auto& fn : cfg.functions) {
        out << "void " << fn.name << "(PpcCpuState& ctx, GuestMemory& mem, CafeOsRuntime& os);\n";
    }
    out << "\n";

    // Function bodies
    for (const auto& fn : cfg.functions) {
        out << "void " << fn.name << "(PpcCpuState& ctx, GuestMemory& mem, CafeOsRuntime& os) {\n";
        for (const auto& in : fn.instructions) {
            if (fn.internal_labels.contains(in.addr)) {
                char lbl[32];
                std::snprintf(lbl, sizeof(lbl), "L_%08X", in.addr);
                out << lbl << ":\n";
            }
            emit_insn(out, in, fn, mod, cfg, opts.emit_comments);
        }
        out << "}\n\n";
    }

    if (opts.emit_dispatch_table) {
        out << "void dispatch_indirect(uint32_t addr, PpcCpuState& ctx, GuestMemory& mem, CafeOsRuntime& os) {\n";
        out << "    switch (addr) {\n";
        for (const auto& fn : cfg.functions) {
            out << "        case " << hex32(fn.start_addr) << ": " << fn.name << "(ctx, mem, os); return;\n";
        }
        out << "        default:\n";
        out << "            os.on_unmapped_indirect_call(addr, ctx, mem);\n";
        out << "            return;\n";
        out << "    }\n";
        out << "}\n\n";
    }

    out << "} // namespace " << opts.namespace_name << "\n";
    return out.str();
}

} // namespace unative
