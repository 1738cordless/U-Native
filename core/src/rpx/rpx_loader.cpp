#include "unative/rpx/rpx_loader.hpp"
#include "unative/common/endian.hpp"

#include <cstdio>
#include <cstring>
#include <zlib.h>

namespace unative {

namespace {

Result<std::vector<uint8_t>> decompress_rpl_section(std::span<const uint8_t> compressed) {
    if (compressed.size() < 4) {
        return Result<std::vector<uint8_t>>::err("SHF_RPL_ZLIB section too small (< 4 bytes)");
    }
    // Wii U RPX/RPL compressed sections begin with a 4-byte big-endian uncompressed size
    const uint32_t uncompressed_size = read_be32(compressed.data());
    if (uncompressed_size == 0) {
        return Result<std::vector<uint8_t>>::ok({});
    }
    if (uncompressed_size > 256u * 1024u * 1024u) {
        return Result<std::vector<uint8_t>>::err("Unreasonable RPX decompressed section size");
    }

    std::vector<uint8_t> out(uncompressed_size);
    uLongf dest_len = uncompressed_size;
    int rc = uncompress(out.data(), &dest_len,
                        compressed.data() + 4,
                        static_cast<uLong>(compressed.size() - 4));
    if (rc != Z_OK) {
        return Result<std::vector<uint8_t>>::err("zlib uncompress failed with code " + std::to_string(rc));
    }
    out.resize(dest_len);
    return Result<std::vector<uint8_t>>::ok(std::move(out));
}

std::string read_cstr_safe(const std::vector<uint8_t>& buf, uint32_t offset) {
    if (offset >= buf.size()) return {};
    size_t end = offset;
    while (end < buf.size() && buf[end] != 0) {
        ++end;
    }
    return std::string(reinterpret_cast<const char*>(buf.data() + offset), end - offset);
}

void parse_file_info_section(const RpxSection& sec, RpxFileInfo& info) {
    if (sec.data.size() < 52) return;
    const uint8_t* p = sec.data.data();
    info.version      = read_be32(p + 0);
    info.text_size    = read_be32(p + 4);
    info.text_align   = read_be32(p + 8);
    info.data_size    = read_be32(p + 12);
    info.data_align   = read_be32(p + 16);
    info.load_size    = read_be32(p + 20);
    info.load_align   = read_be32(p + 24);
    info.temp_size    = read_be32(p + 28);
    info.tramp_adjust = read_be32(p + 32);
    info.sda_base     = read_be32(p + 36);
    info.sda2_base    = read_be32(p + 40);
    info.stack_size   = read_be32(p + 44);
    if (sec.data.size() >= 60) {
        info.flags = read_be32(p + 56);
    }
    info.is_rpx = (info.flags & 0x2u) != 0; // RPX flag bit in Cafe OS file info
}

} // namespace

Result<RpxModule> parse_rpx_module(std::span<const uint8_t> raw_bytes,
                                   const std::string& module_name,
                                   uint32_t text_rebase,
                                   uint32_t data_rebase) {
    auto rebase_va = [&](uint32_t va) -> uint32_t {
        if (va >= 0x02000000u && va < 0x10000000u) return va + text_rebase;
        if (va >= 0x10000000u && va < 0xC0000000u) return va + data_rebase;
        return va;
    };
    if (raw_bytes.size() < 52) {
        return Result<RpxModule>::err("RPX binary smaller than 52-byte ELF32 header");
    }
    if (raw_bytes[0] != 0x7F || raw_bytes[1] != 'E' || raw_bytes[2] != 'L' || raw_bytes[3] != 'F') {
        return Result<RpxModule>::err("Invalid RPX/RPL magic (expected \\x7FELF)");
    }
    if (raw_bytes[4] != 1 || raw_bytes[5] != 2) {
        return Result<RpxModule>::err("RPX must be 32-bit Big-Endian ELF (ELFCLASS32 / ELFDATA2MSB)");
    }

    const uint16_t e_machine   = read_be16(&raw_bytes[18]);
    const uint32_t e_entry     = read_be32(&raw_bytes[24]);
    const uint32_t e_shoff     = read_be32(&raw_bytes[32]);
    const uint16_t e_shentsize = read_be16(&raw_bytes[46]);
    const uint16_t e_shnum     = read_be16(&raw_bytes[48]);
    const uint16_t e_shstrndx  = read_be16(&raw_bytes[50]);

    if (e_machine != EM_PPC_WIIU) {
        return Result<RpxModule>::err("Unsupported ELF machine type (expected EM_PPC = 20, got " +
                                      std::to_string(e_machine) + ")");
    }
    if (e_shentsize < 40 || e_shnum == 0 ||
        static_cast<uint64_t>(e_shoff) + static_cast<uint64_t>(e_shentsize) * e_shnum > raw_bytes.size()) {
        return Result<RpxModule>::err("ELF section header table out of bounds");
    }

    RpxModule mod;
    mod.name = module_name;
    mod.entry_point = e_entry ? rebase_va(e_entry) : 0u;
    mod.sections.resize(e_shnum);

    // 1. Load & decompress all sections
    for (uint16_t i = 0; i < e_shnum; ++i) {
        const uint8_t* sh = &raw_bytes[e_shoff + static_cast<size_t>(i) * e_shentsize];
        RpxSection& sec = mod.sections[i];
        sec.index   = i;
        sec.type    = read_be32(sh + 4);
        sec.flags   = read_be32(sh + 8);
        const uint32_t raw_vaddr = read_be32(sh + 12);
        sec.vaddr   = raw_vaddr ? rebase_va(raw_vaddr) : 0u;
        const uint32_t sh_offset = read_be32(sh + 16);
        const uint32_t sh_size   = read_be32(sh + 20);
        sec.link    = read_be32(sh + 24);
        sec.info    = read_be32(sh + 28);
        sec.align   = read_be32(sh + 32);
        sec.entsize = read_be32(sh + 36);

        if (sec.type == SHT_NULL_ELF || sec.type == SHT_NOBITS_ELF || sh_size == 0) {
            sec.size = sh_size;
            continue;
        }
        if (static_cast<uint64_t>(sh_offset) + sh_size > raw_bytes.size()) {
            return Result<RpxModule>::err("Section " + std::to_string(i) + " extends past end of file");
        }

        std::span<const uint8_t> sec_raw(&raw_bytes[sh_offset], sh_size);
        if (sec.flags & SHF_RPL_ZLIB) {
            auto dec = decompress_rpl_section(sec_raw);
            if (!dec) {
                return Result<RpxModule>::err("Failed to inflate section " + std::to_string(i) + ": " + dec.error_message);
            }
            sec.was_compressed = true;
            sec.data = std::move(*dec.value);
            sec.size = static_cast<uint32_t>(sec.data.size());
        } else {
            sec.data.assign(sec_raw.begin(), sec_raw.end());
            sec.size = sh_size;
        }
    }

    // 2. Assign section names from shstrtab
    if (e_shstrndx < mod.sections.size()) {
        const auto& shstr = mod.sections[e_shstrndx].data;
        for (uint16_t i = 0; i < e_shnum; ++i) {
            const uint8_t* sh = &raw_bytes[e_shoff + static_cast<size_t>(i) * e_shentsize];
            const uint32_t name_off = read_be32(sh + 0);
            mod.sections[i].name = read_cstr_safe(shstr, name_off);
        }
    }

    // 3. Locate symbol table & string table for resolving import/export names
    const RpxSection* symtab_sec = nullptr;
    const RpxSection* strtab_sec = nullptr;
    for (const auto& sec : mod.sections) {
        if (sec.type == SHT_SYMTAB_ELF) {
            symtab_sec = &sec;
            if (sec.link < mod.sections.size()) {
                strtab_sec = &mod.sections[sec.link];
            }
            break;
        }
    }

    // 4. Compute safe trampoline base right after highest executable section (within ±32 MiB for R_PPC_REL24!)
    uint32_t max_exec_end = 0x02000000u;
    for (const auto& sec : mod.sections) {
        if ((sec.flags & SHF_EXECINSTR_ELF) && sec.type == SHT_PROGBITS_ELF && sec.vaddr != 0) {
            const uint32_t end = sec.vaddr + sec.size;
            if (end > max_exec_end) max_exec_end = end;
        }
    }
    uint32_t next_trampoline_va = (max_exec_end + 0xFFFFu) & ~0xFFFFu;
    std::unordered_map<uint32_t, uint32_t> import_remap; // original st_value (0xC000xxxx) -> trampoline_va

    // 5. Parse SHT_RPL_FILEINFO, SHT_RPL_EXPORTS, and SHT_RPL_IMPORTS
    for (const auto& sec : mod.sections) {
        if (sec.type == SHT_RPL_FILEINFO) {
            parse_file_info_section(sec, mod.file_info);
        } else if (sec.type == SHT_RPL_EXPORTS && sec.data.size() >= 8) {
            const uint32_t count = read_be32(sec.data.data() + 0);
            const bool is_data = (sec.flags & SHF_EXECINSTR_ELF) == 0;
            for (uint32_t i = 0; i < count; ++i) {
                const size_t off = 8 + static_cast<size_t>(i) * 8;
                if (off + 8 > sec.data.size()) break;
                const uint32_t addr = read_be32(sec.data.data() + off);
                const uint32_t name_off = read_be32(sec.data.data() + off + 4) & 0x7FFFFFFFu;
                RpxExportSymbol exp;
                exp.vaddr = addr ? rebase_va(addr) : 0u;
                exp.symbol_name = read_cstr_safe(sec.data, name_off);
                exp.is_data = is_data;
                mod.exports.push_back(std::move(exp));
            }
        } else if (sec.type == SHT_RPL_IMPORTS && sec.data.size() >= 8) {
            // Header: uint32 count, uint32 crc, followed by null-terminated library name
            std::string lib_name = read_cstr_safe(sec.data, 8);
            if (lib_name.empty()) {
                auto pos = sec.name.find('_');
                lib_name = (pos != std::string::npos) ? sec.name.substr(pos + 1) : sec.name;
            }
            const bool is_data = (sec.flags & SHF_EXECINSTR_ELF) == 0;

            if (symtab_sec && strtab_sec && symtab_sec->entsize >= 16) {
                const size_t num_syms = symtab_sec->data.size() / symtab_sec->entsize;
                for (size_t s = 0; s < num_syms; ++s) {
                    const uint8_t* sym = symtab_sec->data.data() + s * symtab_sec->entsize;
                    const uint32_t st_name  = read_be32(sym + 0);
                    const uint32_t st_value = read_be32(sym + 4);
                    const uint16_t st_shndx = read_be16(sym + 14);
                    if (st_shndx == sec.index && st_name != 0) {
                        const std::string sym_name = read_cstr_safe(strtab_sec->data, st_name);
                        // Skip synthetic section-label symbols like ".fimport_coreinit"
                        if (sym_name.rfind(".fimport_", 0) == 0 || sym_name.rfind(".dimport_", 0) == 0) {
                            continue;
                        }
                        RpxImportSymbol imp;
                        imp.module_name = lib_name;
                        imp.symbol_name = sym_name;
                        imp.original_vaddr = st_value;
                        imp.is_data = is_data;
                        if (!is_data && st_value >= 0xC0000000u) {
                            imp.stub_vaddr = next_trampoline_va;
                            next_trampoline_va += 8;
                            import_remap[st_value] = imp.stub_vaddr;
                        } else {
                            imp.stub_vaddr = st_value;
                        }
                        const size_t idx = mod.imports.size();
                        mod.imports.push_back(std::move(imp));
                        mod.import_by_vaddr[mod.imports[idx].stub_vaddr] = idx;
                        mod.import_by_vaddr[st_value] = idx;
                    }
                }
            }
        }
    }

    // 6. Apply SHT_RELA relocations against loaded section data (remapping 0xC000xxxx imports -> trampolines!)
    if (symtab_sec && symtab_sec->entsize >= 16) {
        const size_t num_syms = symtab_sec->data.size() / symtab_sec->entsize;
        for (const auto& rela_sec : mod.sections) {
            if (rela_sec.type != SHT_RELA_ELF || rela_sec.info >= mod.sections.size()) continue;
            RpxSection& target = mod.sections[rela_sec.info];
            if (target.data.empty()) continue;

            const size_t entry_size = (rela_sec.entsize >= 12) ? rela_sec.entsize : 12;
            const size_t num_relas = rela_sec.data.size() / entry_size;
            for (size_t r = 0; r < num_relas; ++r) {
                const uint8_t* re = rela_sec.data.data() + r * entry_size;
                const uint32_t r_offset = read_be32(re + 0);
                const uint32_t r_info   = read_be32(re + 4);
                const int32_t  r_addend = static_cast<int32_t>(read_be32(re + 8));

                const uint32_t sym_idx  = r_info >> 8;
                const uint8_t  rel_type = static_cast<uint8_t>(r_info & 0xFFu);
                const uint32_t r_off_rebased = rebase_va(r_offset);
                if (sym_idx >= num_syms || r_off_rebased < target.vaddr) continue;

                const uint32_t local_off = r_off_rebased - target.vaddr;
                if (local_off + 4 > target.data.size()) continue;

                const uint8_t* sym = symtab_sec->data.data() + sym_idx * symtab_sec->entsize;
                uint32_t sym_val = read_be32(sym + 4);
                if (auto rm = import_remap.find(sym_val); rm != import_remap.end()) {
                    sym_val = rm->second;
                } else if (sym_val != 0) {
                    sym_val = rebase_va(sym_val);
                }
                const uint32_t S = sym_val;
                const int32_t  A = r_addend;
                const uint32_t P = r_off_rebased;
                const uint32_t val = static_cast<uint32_t>(static_cast<int32_t>(S) + A);

                switch (rel_type) {
                    case 1: // R_PPC_ADDR32
                        write_be32(&target.data[local_off], val);
                        break;
                    case 4: // R_PPC_ADDR16_LO
                        write_be16(&target.data[local_off], static_cast<uint16_t>(val & 0xFFFFu));
                        break;
                    case 5: // R_PPC_ADDR16_HI
                        write_be16(&target.data[local_off], static_cast<uint16_t>((val >> 16) & 0xFFFFu));
                        break;
                    case 6: // R_PPC_ADDR16_HA
                        write_be16(&target.data[local_off], static_cast<uint16_t>(((val + 0x8000u) >> 16) & 0xFFFFu));
                        break;
                    case 10: { // R_PPC_REL24
                        const int32_t delta = static_cast<int32_t>(val - P);
                        uint32_t insn = read_be32(&target.data[local_off]);
                        insn = (insn & 0xFC000003u) | (static_cast<uint32_t>(delta) & 0x03FFFFFCu);
                        write_be32(&target.data[local_off], insn);
                        break;
                    }
                    case 109: // R_PPC_EMB_SDA21 (r2 / r13 small data relocation)
                        // Handled via SDA base registers set at startup
                        break;
                    case 251: { // R_PPC_GHS_REL16_HA
                        const uint32_t rel = val - P;
                        write_be16(&target.data[local_off], static_cast<uint16_t>(((rel + 0x8000u) >> 16) & 0xFFFFu));
                        break;
                    }
                    case 253: { // R_PPC_GHS_REL16_LO
                        const uint32_t rel = val - P;
                        write_be16(&target.data[local_off], static_cast<uint16_t>(rel & 0xFFFFu));
                        break;
                    }
                    default:
                        break;
                }
            }
        }
    }

    Logger::info("RPX", "Parsed '" + mod.name + "': entry=0x" +
                        [&] {
                            char buf[16];
                            std::snprintf(buf, sizeof(buf), "%08X", mod.entry_point);
                            return std::string(buf);
                        }() +
                        ", sections=" + std::to_string(mod.sections.size()) +
                        ", imports=" + std::to_string(mod.imports.size()) +
                        ", exports=" + std::to_string(mod.exports.size()));

    return Result<RpxModule>::ok(std::move(mod));
}

} // namespace unative
