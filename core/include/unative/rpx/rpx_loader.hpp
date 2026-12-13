#pragma once

#include <cstdint>
#include <span>
#include <string>
#include <unordered_map>
#include <vector>
#include "unative/common/types.hpp"

namespace unative {

// Wii U Cafe OS ELF extensions (clean-room public ABI definitions)
constexpr uint16_t EM_PPC_WIIU          = 20;
constexpr uint32_t SHT_RPL_EXPORTS      = 0x80000001u;
constexpr uint32_t SHT_RPL_IMPORTS      = 0x80000002u;
constexpr uint32_t SHT_RPL_CRCS         = 0x80000003u;
constexpr uint32_t SHT_RPL_FILEINFO     = 0x80000004u;
constexpr uint32_t SHF_RPL_ZLIB         = 0x08000000u;

// Standard ELF section flags/types used in RPX/RPL
constexpr uint32_t SHT_NULL_ELF         = 0;
constexpr uint32_t SHT_PROGBITS_ELF     = 1;
constexpr uint32_t SHT_SYMTAB_ELF       = 2;
constexpr uint32_t SHT_STRTAB_ELF       = 3;
constexpr uint32_t SHT_RELA_ELF         = 4;
constexpr uint32_t SHT_NOBITS_ELF       = 8;

constexpr uint32_t SHF_WRITE_ELF        = 0x1;
constexpr uint32_t SHF_ALLOC_ELF        = 0x2;
constexpr uint32_t SHF_EXECINSTR_ELF    = 0x4;

struct RpxSection {
    uint32_t index = 0;
    std::string name;
    uint32_t type = 0;
    uint32_t flags = 0;
    uint32_t vaddr = 0;
    uint32_t size = 0;
    uint32_t link = 0;
    uint32_t info = 0;
    uint32_t align = 0;
    uint32_t entsize = 0;
    bool was_compressed = false;
    std::vector<uint8_t> data;
};

struct RpxImportSymbol {
    std::string module_name;   // e.g., "coreinit", "gx2", "vpad"
    std::string symbol_name;   // e.g., "OSReport", "GX2SwapScanBuffers"
    uint32_t original_vaddr = 0; // Original ELF symbol value (often 0xC000xxxx)
    uint32_t stub_vaddr = 0;   // Relocated trampoline address within ±32 MiB of .text
    bool is_data = false;
};

struct RpxExportSymbol {
    std::string symbol_name;
    uint32_t vaddr = 0;
    bool is_data = false;
};

struct RpxFileInfo {
    uint32_t version = 0;
    uint32_t text_size = 0;
    uint32_t text_align = 0;
    uint32_t data_size = 0;
    uint32_t data_align = 0;
    uint32_t load_size = 0;
    uint32_t load_align = 0;
    uint32_t temp_size = 0;
    uint32_t tramp_adjust = 0;
    uint32_t sda_base = 0;
    uint32_t sda2_base = 0;
    uint32_t stack_size = 0;
    uint32_t flags = 0;
    bool is_rpx = true;
};

struct RpxModule {
    std::string name;
    uint32_t entry_point = 0;
    RpxFileInfo file_info;
    std::vector<RpxSection> sections;
    std::vector<RpxImportSymbol> imports;
    std::vector<RpxExportSymbol> exports;
    std::unordered_map<uint32_t, size_t> import_by_vaddr; // vaddr -> index in imports
};

// Parses a raw Wii U .rpx or .rpl binary, decompressing SHF_RPL_ZLIB sections
// and resolving SHT_RPL_IMPORTS / SHT_RPL_EXPORTS / SHT_RPL_FILEINFO / SHT_RELA.
// Optional text_rebase / data_rebase shifts .rpl sections into non-overlapping guest VA ranges.
Result<RpxModule> parse_rpx_module(std::span<const uint8_t> raw_bytes,
                                   const std::string& module_name = "main.rpx",
                                   uint32_t text_rebase = 0,
                                   uint32_t data_rebase = 0);

} // namespace unative
