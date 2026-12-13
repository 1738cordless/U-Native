#pragma once

#include <cstdint>
#include <span>
#include <string>
#include <vector>
#include "unative/common/endian.hpp"
#include "unative/common/types.hpp"

namespace unative {

// Clean-room 32-bit Wii U Cafe OS guest virtual address space with O(1) 4 KiB fastmem page table.
// Maps standard Wii U regions (Code/RPX @ 0x02000000, Data @ 0x10000000,
// MEM2 Heap @ 0x18000000, Stack @ 0x4FC00000..0x50000000, MEM1 @ 0xF4000000, FG @ 0xE0000000).
class GuestMemory {
public:
    static constexpr uint32_t CODE_BASE   = 0x02000000u;
    static constexpr uint32_t DATA_BASE   = 0x10000000u;
    static constexpr uint32_t HEAP_BASE   = 0x18000000u;
    static constexpr uint32_t STACK_TOP   = 0x50000000u;
    static constexpr uint32_t STACK_SIZE  = 4u * 1024u * 1024u; // 4 MiB main stack (disjoint from MEM2 heap)
    static constexpr uint32_t PAGE_SHIFT  = 12u;
    static constexpr uint32_t PAGE_SIZE   = 1u << PAGE_SHIFT;   // 4096 bytes
    static constexpr uint32_t PAGE_MASK   = PAGE_SIZE - 1u;
    static constexpr size_t   PAGE_COUNT  = 1u << (32u - PAGE_SHIFT); // 1,048,576 entries (demand-paged)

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

    // Direct 4 KiB fastmem page table pointer for native ARM64 AOT blocks (nullptr = slow-path)
    [[nodiscard]] uint8_t* const* page_table() const noexcept { return page_table_; }

    // Ultra-fast inlined O(1) Big-Endian guest memory accessors (1 array load + bswap on hot path!)
    [[nodiscard]] inline uint8_t read8(uint32_t vaddr) const noexcept {
        if (const uint8_t* p = page_table_[vaddr >> PAGE_SHIFT]) [[likely]] {
            return p[vaddr & PAGE_MASK];
        }
        return read8_slow(vaddr);
    }

    [[nodiscard]] inline uint16_t read16(uint32_t vaddr) const noexcept {
        const uint32_t off = vaddr & PAGE_MASK;
        if (const uint8_t* p = page_table_[vaddr >> PAGE_SHIFT]; p && off <= PAGE_SIZE - 2u) [[likely]] {
            return read_be16(p + off);
        }
        return read16_slow(vaddr);
    }

    [[nodiscard]] inline uint32_t read32(uint32_t vaddr) const noexcept {
        const uint32_t off = vaddr & PAGE_MASK;
        if (const uint8_t* p = page_table_[vaddr >> PAGE_SHIFT]; p && off <= PAGE_SIZE - 4u) [[likely]] {
            return read_be32(p + off);
        }
        return read32_slow(vaddr);
    }

    [[nodiscard]] inline uint64_t read64(uint32_t vaddr) const noexcept {
        const uint32_t off = vaddr & PAGE_MASK;
        if (const uint8_t* p = page_table_[vaddr >> PAGE_SHIFT]; p && off <= PAGE_SIZE - 8u) [[likely]] {
            return read_be64(p + off);
        }
        return read64_slow(vaddr);
    }

    [[nodiscard]] inline float read_f32(uint32_t vaddr) const noexcept {
        const uint32_t off = vaddr & PAGE_MASK;
        if (const uint8_t* p = page_table_[vaddr >> PAGE_SHIFT]; p && off <= PAGE_SIZE - 4u) [[likely]] {
            return read_be_f32(p + off);
        }
        return read_f32_slow(vaddr);
    }

    [[nodiscard]] inline double read_f64(uint32_t vaddr) const noexcept {
        const uint32_t off = vaddr & PAGE_MASK;
        if (const uint8_t* p = page_table_[vaddr >> PAGE_SHIFT]; p && off <= PAGE_SIZE - 8u) [[likely]] {
            return read_be_f64(p + off);
        }
        return read_f64_slow(vaddr);
    }

    inline void write8(uint32_t vaddr, uint8_t v) noexcept {
        if (uint8_t* p = page_table_[vaddr >> PAGE_SHIFT]) [[likely]] {
            p[vaddr & PAGE_MASK] = v;
            return;
        }
        write8_slow(vaddr, v);
    }

    inline void write16(uint32_t vaddr, uint16_t v) noexcept {
        const uint32_t off = vaddr & PAGE_MASK;
        if (uint8_t* p = page_table_[vaddr >> PAGE_SHIFT]; p && off <= PAGE_SIZE - 2u) [[likely]] {
            write_be16(p + off, v);
            return;
        }
        write16_slow(vaddr, v);
    }

    inline void write32(uint32_t vaddr, uint32_t v) noexcept {
        const uint32_t off = vaddr & PAGE_MASK;
        if (uint8_t* p = page_table_[vaddr >> PAGE_SHIFT]; p && off <= PAGE_SIZE - 4u) [[likely]] {
            write_be32(p + off, v);
            return;
        }
        write32_slow(vaddr, v);
    }

    inline void write64(uint32_t vaddr, uint64_t v) noexcept {
        const uint32_t off = vaddr & PAGE_MASK;
        if (uint8_t* p = page_table_[vaddr >> PAGE_SHIFT]; p && off <= PAGE_SIZE - 8u) [[likely]] {
            write_be64(p + off, v);
            return;
        }
        write64_slow(vaddr, v);
    }

    inline void write_f32(uint32_t vaddr, float v) noexcept {
        const uint32_t off = vaddr & PAGE_MASK;
        if (uint8_t* p = page_table_[vaddr >> PAGE_SHIFT]; p && off <= PAGE_SIZE - 4u) [[likely]] {
            write_be_f32(p + off, v);
            return;
        }
        write_f32_slow(vaddr, v);
    }

    inline void write_f64(uint32_t vaddr, double v) noexcept {
        const uint32_t off = vaddr & PAGE_MASK;
        if (uint8_t* p = page_table_[vaddr >> PAGE_SHIFT]; p && off <= PAGE_SIZE - 8u) [[likely]] {
            write_be_f64(p + off, v);
            return;
        }
        write_f64_slow(vaddr, v);
    }

    [[nodiscard]] uint8_t* translate(uint32_t vaddr, size_t len = 1) noexcept;
    [[nodiscard]] const uint8_t* translate(uint32_t vaddr, size_t len = 1) const noexcept;

private:
    [[nodiscard]] uint8_t  read8_slow(uint32_t vaddr) const noexcept;
    [[nodiscard]] uint16_t read16_slow(uint32_t vaddr) const noexcept;
    [[nodiscard]] uint32_t read32_slow(uint32_t vaddr) const noexcept;
    [[nodiscard]] uint64_t read64_slow(uint32_t vaddr) const noexcept;
    [[nodiscard]] float    read_f32_slow(uint32_t vaddr) const noexcept;
    [[nodiscard]] double   read_f64_slow(uint32_t vaddr) const noexcept;

    void write8_slow(uint32_t vaddr, uint8_t v) noexcept;
    void write16_slow(uint32_t vaddr, uint16_t v) noexcept;
    void write32_slow(uint32_t vaddr, uint32_t v) noexcept;
    void write64_slow(uint32_t vaddr, uint64_t v) noexcept;
    void write_f32_slow(uint32_t vaddr, float v) noexcept;
    void write_f64_slow(uint32_t vaddr, double v) noexcept;

    uint8_t** page_table_ = nullptr;
    std::vector<Region> regions_;
    uint32_t heap_cursor_ = HEAP_BASE;
    uint32_t heap_end_ = HEAP_BASE;
};

} // namespace unative
