#include "unative/ppc/ppc_cfg.hpp"
#include "unative/common/endian.hpp"

#include <algorithm>
#include <cctype>
#include <cstdio>

namespace unative {

namespace {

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
    std::vector<const RpxSection*> exec_secs;
    exec_secs.reserve(4);
    for (const auto& sec : mod.sections) {
        if ((sec.flags & SHF_EXECINSTR_ELF) && sec.type == SHT_PROGBITS_ELF && sec.data.size() >= 4) {
            exec_secs.push_back(&sec);
        }
    }
    auto find_exec_fast = [&](uint32_t addr) -> const RpxSection* {
        for (const RpxSection* sec : exec_secs) {
            if (addr >= sec->vaddr && addr < sec->vaddr + sec->data.size()) return sec;
        }
        return nullptr;
    };

    std::vector<uint32_t> seeds;
    seeds.reserve(mod.exports.size() + 16384u);
    std::unordered_map<uint32_t, std::string> named_funcs;
    named_funcs.reserve(mod.exports.size() + 4u);

    if (mod.entry_point != 0) {
        seeds.push_back(mod.entry_point);
        named_funcs[mod.entry_point] = "rpx_entry";
    }

    for (const auto& exp : mod.exports) {
        if (!exp.is_data && exp.vaddr != 0) {
            seeds.push_back(exp.vaddr);
            if (!exp.symbol_name.empty()) {
                named_funcs[exp.vaddr] = sanitize_ident(exp.symbol_name, exp.vaddr);
            }
        }
    }

    // Pass 1: Fast raw-word scan over executable sections for `bl` targets & GHS prologues (zero full decode_ppc overhead!)
    for (const RpxSection* sec : exec_secs) {
        const uint8_t* data = sec->data.data();
        const size_t count = sec->data.size() / 4;
        const uint32_t sec_base = sec->vaddr;
        for (size_t i = 0; i < count; ++i) {
            const uint32_t raw = read_be32(data + i * 4);
            // Primary opcode 18 (B) with LK=1 (bit 0 == 1): direct `bl` call
            if ((raw & 0xFC000001u) == 0x48000001u) {
                const uint32_t addr = sec_base + static_cast<uint32_t>(i * 4);
                int32_t li = static_cast<int32_t>(raw & 0x03FFFFFCu);
                if (li & 0x02000000) li |= static_cast<int32_t>(0xFC000000u);
                const uint32_t target = (raw & 2u) ? static_cast<uint32_t>(li) : (addr + static_cast<uint32_t>(li));
                if (mod.import_by_vaddr.contains(target)) {
                    cfg.stats.import_call_sites++;
                } else if (find_exec_fast(target)) {
                    seeds.push_back(target);
                }
            } else if (raw == 0x7C0802A6u && i + 1 < count) {
                // Green Hills Compiler prologue: `mflr r0` (0x7C0802A6) followed by `stwu r1, -N(r1)` (opcode 37, rs=1, ra=1, simm<0)
                const uint32_t next_raw = read_be32(data + (i + 1) * 4);
                if ((next_raw & 0xFFFF8000u) == 0x94218000u) {
                    seeds.push_back(sec_base + static_cast<uint32_t>(i * 4));
                }
            }
        }
    }

    // Deduplicate & sort seeds in one contiguous pass (10x faster than std::set)
    std::sort(seeds.begin(), seeds.end());
    seeds.erase(std::unique(seeds.begin(), seeds.end()), seeds.end());

    cfg.functions.reserve(seeds.size());
    cfg.func_by_addr.reserve(seeds.size());

    for (size_t s = 0; s < seeds.size(); ++s) {
        const uint32_t start = seeds[s];
        const RpxSection* sec = find_exec_fast(start);
        if (!sec) continue;

        const uint32_t sec_end = sec->vaddr + static_cast<uint32_t>(sec->data.size());
        uint32_t limit = sec_end;
        if (s + 1 < seeds.size() && seeds[s + 1] > start && seeds[s + 1] < limit) {
            limit = seeds[s + 1];
        }

        PpcFunction fn;
        fn.start_addr = start;
        if (auto nit = named_funcs.find(start); nit != named_funcs.end()) {
            fn.name = nit->second;
        } else {
            fn.name = make_func_name(start);
        }
        fn.instructions.reserve(std::min<size_t>((limit - start) >> 2, 256u));

        uint32_t pc = start;
        uint32_t max_internal_target = start;
        const uint8_t* sec_data = sec->data.data();
        const uint32_t sec_vaddr = sec->vaddr;

        while (pc + 4 <= limit) {
            const uint32_t raw = read_be32(sec_data + (pc - sec_vaddr));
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
