#include "unative/ppc/ppc_cfg.hpp"
#include "unative/common/endian.hpp"

#include <algorithm>
#include <cctype>
#include <cstdio>

namespace unative {

namespace {

bool find_exec_section(const RpxModule& mod, uint32_t addr, const RpxSection** out_sec) {
    for (const auto& sec : mod.sections) {
        if ((sec.flags & SHF_EXECINSTR_ELF) && sec.type == SHT_PROGBITS_ELF && !sec.data.empty()) {
            if (addr >= sec.vaddr && addr < sec.vaddr + sec.data.size()) {
                *out_sec = &sec;
                return true;
            }
        }
    }
    return false;
}

std::string make_func_name(uint32_t addr) {
    char buf[32];
    std::snprintf(buf, sizeof(buf), "sub_%08X", addr);
    return buf;
}

std::string sanitize_ident(const std::string& raw, uint32_t fallback_addr) {
    if (raw.empty()) return make_func_name(fallback_addr);
    std::string out;
    out.reserve(raw.size() + 4);
    if (!(std::isalpha(static_cast<unsigned char>(raw[0])) || raw[0] == '_')) {
        out.push_back('_');
    }
    for (unsigned char c : raw) {
        out.push_back((std::isalnum(c) || c == '_') ? static_cast<char>(c) : '_');
    }
    return out;
}

} // namespace

PpcProgramCfg analyze_rpx_cfg(const RpxModule& mod) {
    PpcProgramCfg cfg;
    std::set<uint32_t> seeds;
    std::unordered_map<uint32_t, std::string> named_funcs;

    if (mod.entry_point != 0) {
        seeds.insert(mod.entry_point);
        named_funcs[mod.entry_point] = "rpx_entry";
    }

    for (const auto& exp : mod.exports) {
        if (!exp.is_data && exp.vaddr != 0) {
            seeds.insert(exp.vaddr);
            if (!exp.symbol_name.empty()) {
                named_funcs[exp.vaddr] = sanitize_ident(exp.symbol_name, exp.vaddr);
            }
        }
    }

    // Pass 1: Linear scan over all executable sections for `bl` targets and GHS prologues (`mflr r0` + `stwu r1`)
    for (const auto& sec : mod.sections) {
        if (!(sec.flags & SHF_EXECINSTR_ELF) || sec.type != SHT_PROGBITS_ELF || sec.data.size() < 4) {
            continue;
        }
        const size_t count = sec.data.size() / 4;
        for (size_t i = 0; i < count; ++i) {
            const uint32_t addr = sec.vaddr + static_cast<uint32_t>(i * 4);
            const uint32_t raw = read_be32(&sec.data[i * 4]);
            const PpcInsn in = decode_ppc(raw, addr);

            if (in.op == PpcOpcode::B && in.lk) {
                if (mod.import_by_vaddr.contains(in.branch_target)) {
                    cfg.stats.import_call_sites++;
                } else {
                    const RpxSection* target_sec = nullptr;
                    if (find_exec_section(mod, in.branch_target, &target_sec)) {
                        seeds.insert(in.branch_target);
                    }
                }
            }

            // Detect common Green Hills Compiler prologue: mflr r0 (0x7C0802A6) followed by stwu r1, -N(r1)
            if (raw == 0x7C0802A6u && i + 1 < count) {
                const uint32_t next_raw = read_be32(&sec.data[(i + 1) * 4]);
                const PpcInsn next = decode_ppc(next_raw, addr + 4);
                if (next.op == PpcOpcode::STWU && next.rd == 1 && next.ra == 1 && next.simm < 0) {
                    seeds.insert(addr);
                }
            }
        }
    }

    // Convert sorted seeds into bounded functions
    std::vector<uint32_t> sorted_seeds(seeds.begin(), seeds.end());
    for (size_t s = 0; s < sorted_seeds.size(); ++s) {
        const uint32_t start = sorted_seeds[s];
        const RpxSection* sec = nullptr;
        if (!find_exec_section(mod, start, &sec)) continue;

        const uint32_t sec_end = sec->vaddr + static_cast<uint32_t>(sec->data.size());
        uint32_t limit = sec_end;
        if (s + 1 < sorted_seeds.size() && sorted_seeds[s + 1] > start && sorted_seeds[s + 1] < limit) {
            limit = sorted_seeds[s + 1];
        }

        PpcFunction fn;
        fn.start_addr = start;
        fn.name = named_funcs.contains(start) ? named_funcs[start] : make_func_name(start);

        uint32_t pc = start;
        uint32_t max_internal_target = start;

        while (pc + 4 <= limit) {
            const uint32_t raw = read_be32(&sec->data[pc - sec->vaddr]);
            const PpcInsn in = decode_ppc(raw, pc);
            fn.instructions.push_back(in);

            cfg.stats.total_instructions++;
            if (in.op == PpcOpcode::Unknown) {
                cfg.stats.unknown_instructions++;
                cfg.stats.unknown_primary_opcodes[(raw >> 26) & 0x3Fu]++;
            } else {
                cfg.stats.decoded_instructions++;
            }

            if (in.op == PpcOpcode::BC || (in.op == PpcOpcode::B && !in.lk)) {
                if (in.branch_target >= start && in.branch_target < limit) {
                    fn.internal_labels.insert(in.branch_target);
                    if (in.branch_target > max_internal_target) {
                        max_internal_target = in.branch_target;
                    }
                }
            } else if (in.op == PpcOpcode::B && in.lk) {
                fn.callees.insert(in.branch_target);
            } else if (in.op == PpcOpcode::BCCTR) {
                fn.has_indirect_branch = true;
            }

            pc += 4;
            if (is_ppc_return(in) && pc > max_internal_target) {
                break;
            }
        }

        fn.end_addr = pc;
        const size_t idx = cfg.functions.size();
        cfg.func_by_addr[fn.start_addr] = idx;
        cfg.functions.push_back(std::move(fn));
    }

    cfg.stats.function_count = cfg.functions.size();
    return cfg;
}

} // namespace unative
