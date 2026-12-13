#pragma once

#include <cstdint>
#include <span>
#include <string>
#include <vector>
#include "unative/common/endian.hpp"
#include "unative/common/types.hpp"

namespace unative {

// Clean-room 32-bit Wii U Cafe OS guest virtual address space.
// Maps standard Wii U regions (Code/RPX @ 0x02000000, Data @ 0x10000000,
// MEM2 Heap @ 0x18000000, Stack @ 0x10000000-downward / 0x20000000).
class GuestMemory {
public:
    static constexpr uint32_t CODE_BASE   = 0x02000000u;
    static constexpr uint32_t DATA_BASE   = 0x10000000u;
    static constexpr uint32_t HEAP_BASE   = 0x18000000u;
    static constexpr uint32_t STACK_TOP   = 0x50000000u;
    static constexpr uint32_t STACK_SIZE  = 4u * 1024u * 1024u; // 4 MiB main stack (disjoint from MEM2 heap)

    struct Region {
        uint32_t vaddr = 0;
        uint8_t* ptr = nullptr;
        size_t size = 0;
        bool writable = true;
        bool executable = false;
        std::string label;
    };

    GuestMemory();
    ~GuestMemory();
    GuestMemory(const GuestMemory&) = delete;
    GuestMemory& operator=(const GuestMemory&) = delete;

    void reset();
    VoidResult map_region(uint32_t vaddr, size_t size, bool writable, bool executable, const std::string& label);
    VoidResult write_bytes(uint32_t vaddr, std::span<const uint8_t> src);
    Result<std::vector<uint8_t>> read_bytes(uint32_t vaddr, size_t size) const;
    std::string read_cstring(uint32_t vaddr, size_t max_len = 4096) const;

    // Heap allocator inside mapped MEM2 region
    uint32_t alloc_heap(uint32_t size, uint32_t align = 16);
    void free_heap(uint32_t vaddr);

    // Fast Big-Endian guest memory accessors
    [[nodiscard]] uint8_t  read8(uint32_t vaddr) const noexcept;
    [[nodiscard]] uint16_t read16(uint32_t vaddr) const noexcept;
    [[nodiscard]] uint32_t read32(uint32_t vaddr) const noexcept;
    [[nodiscard]] uint64_t read64(uint32_t vaddr) const noexcept;
    [[nodiscard]] float    read_f32(uint32_t vaddr) const noexcept;
    [[nodiscard]] double   read_f64(uint32_t vaddr) const noexcept;

    void write8(uint32_t vaddr, uint8_t v) noexcept;
    void write16(uint32_t vaddr, uint16_t v) noexcept;
    void write32(uint32_t vaddr, uint32_t v) noexcept;
    void write64(uint32_t vaddr, uint64_t v) noexcept;
    void write_f32(uint32_t vaddr, float v) noexcept;
    void write_f64(uint32_t vaddr, double v) noexcept;

    [[nodiscard]] uint8_t* translate(uint32_t vaddr, size_t len = 1) noexcept;
    [[nodiscard]] const uint8_t* translate(uint32_t vaddr, size_t len = 1) const noexcept;

private:
    std::vector<Region> regions_;
    uint32_t heap_cursor_ = HEAP_BASE;
    uint32_t heap_end_ = HEAP_BASE;
};

} // namespace unative
