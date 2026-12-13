#include "unative/cafe/memory.hpp"

#include <cstdio>
#include <cstring>
#if defined(_WIN32)
#define WIN32_LEAN_AND_MEAN
#include <windows.h>
#else
#include <sys/mman.h>
#endif

namespace unative {

namespace {
uint8_t* alloc_virtual_zeroed(size_t size) {
    if (size == 0) return nullptr;
#if defined(_WIN32)
    return static_cast<uint8_t*>(VirtualAlloc(nullptr, size, MEM_RESERVE | MEM_COMMIT, PAGE_READWRITE));
#else
    void* p = mmap(nullptr, size, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
    return (p == MAP_FAILED) ? nullptr : static_cast<uint8_t*>(p);
#endif
}

void free_virtual(uint8_t* ptr, size_t size) {
    if (!ptr || size == 0) return;
#if defined(_WIN32)
    VirtualFree(ptr, 0, MEM_RELEASE);
#else
    munmap(ptr, size);
#endif
}
} // namespace

GuestMemory::GuestMemory() {
    reset();
}

GuestMemory::~GuestMemory() {
    for (auto& r : regions_) {
        free_virtual(r.ptr, r.size);
        r.ptr = nullptr;
        r.size = 0;
    }
    regions_.clear();
}

void GuestMemory::reset() {
    for (auto& r : regions_) {
        free_virtual(r.ptr, r.size);
    }
    regions_.clear();
    // Demand-paged virtual regions (0 physical RAM used until touched by game!):
    //   768 MiB MEM2 (0x18000000..0x48000000), 4 MiB Main Stack (0x4FC00000..0x50000000),
    //   32 MiB MEM1 (0xF4000000..0xF6000000), 64 MiB OS/FG Bucket (0xE0000000..0xE4000000).
    constexpr uint32_t DEFAULT_HEAP_SIZE = 768u * 1024u * 1024u;
    map_region(HEAP_BASE, DEFAULT_HEAP_SIZE, true, false, "MEM2_HEAP");
    map_region(STACK_TOP - STACK_SIZE, STACK_SIZE, true, false, "MAIN_STACK");
    map_region(0xF4000000u, 32u * 1024u * 1024u, true, false, "MEM1_MEM");
    map_region(0xE0000000u, 64u * 1024u * 1024u, true, false, "CAFE_OS_FG_BUCKET");
    heap_cursor_ = HEAP_BASE;
    heap_end_ = HEAP_BASE + DEFAULT_HEAP_SIZE;
}

VoidResult GuestMemory::map_region(uint32_t vaddr, size_t size, bool writable, bool executable,
                                   const std::string& label) {
    if (size == 0) return VoidResult::ok();
    uint8_t* ptr = alloc_virtual_zeroed(size);
    if (!ptr) {
        return VoidResult::err("Virtual allocation failed for region " + label);
    }
    Region reg;
    reg.vaddr = vaddr;
    reg.ptr = ptr;
    reg.size = size;
    reg.writable = writable;
    reg.executable = executable;
    reg.label = label;
    regions_.push_back(std::move(reg));
    return VoidResult::ok();
}

uint8_t* GuestMemory::translate(uint32_t vaddr, size_t len) noexcept {
    for (auto& r : regions_) {
        if (vaddr >= r.vaddr &&
            static_cast<uint64_t>(vaddr - r.vaddr) + len <= r.size) {
            return r.ptr + (vaddr - r.vaddr);
        }
    }
    return nullptr;
}

const uint8_t* GuestMemory::translate(uint32_t vaddr, size_t len) const noexcept {
    for (const auto& r : regions_) {
        if (vaddr >= r.vaddr &&
            static_cast<uint64_t>(vaddr - r.vaddr) + len <= r.size) {
            return r.ptr + (vaddr - r.vaddr);
        }
    }
    return nullptr;
}

VoidResult GuestMemory::write_bytes(uint32_t vaddr, std::span<const uint8_t> src) {
    if (src.empty()) return VoidResult::ok();
    uint8_t* dst = translate(vaddr, src.size());
    if (!dst) {
        return VoidResult::err("Unmapped guest write at 0x" + [&] {
            char buf[16]; std::snprintf(buf, sizeof(buf), "%08X", vaddr); return std::string(buf);
        }());
    }
    std::memcpy(dst, src.data(), src.size());
    return VoidResult::ok();
}

Result<std::vector<uint8_t>> GuestMemory::read_bytes(uint32_t vaddr, size_t size) const {
    if (size == 0) return Result<std::vector<uint8_t>>::ok({});
    const uint8_t* src = translate(vaddr, size);
    if (!src) {
        return Result<std::vector<uint8_t>>::err("Unmapped guest read");
    }
    return Result<std::vector<uint8_t>>::ok(std::vector<uint8_t>(src, src + size));
}

std::string GuestMemory::read_cstring(uint32_t vaddr, size_t max_len) const {
    std::string out;
    out.reserve(64);
    for (size_t i = 0; i < max_len; ++i) {
        const uint8_t* p = translate(vaddr + static_cast<uint32_t>(i), 1);
        if (!p || *p == 0) break;
        out.push_back(static_cast<char>(*p));
    }
    return out;
}

uint32_t GuestMemory::alloc_heap(uint32_t size, uint32_t align) {
    if (align == 0) align = 16;
    const uint32_t aligned = (heap_cursor_ + (align - 1u)) & ~(align - 1u);
    if (static_cast<uint64_t>(aligned) + size > heap_end_) {
        return 0;
    }
    heap_cursor_ = aligned + size;
    return aligned;
}

void GuestMemory::free_heap(uint32_t /*vaddr*/) {
    // Arena allocator for fast deterministic MVP execution; upgrade to segregated free-list for full titles.
}

uint8_t GuestMemory::read8(uint32_t vaddr) const noexcept {
    const uint8_t* p = translate(vaddr, 1);
    return p ? *p : 0;
}

uint16_t GuestMemory::read16(uint32_t vaddr) const noexcept {
    const uint8_t* p = translate(vaddr, 2);
    return p ? read_be16(p) : 0;
}

uint32_t GuestMemory::read32(uint32_t vaddr) const noexcept {
    const uint8_t* p = translate(vaddr, 4);
    return p ? read_be32(p) : 0;
}

uint64_t GuestMemory::read64(uint32_t vaddr) const noexcept {
    const uint8_t* p = translate(vaddr, 8);
    return p ? read_be64(p) : 0;
}

float GuestMemory::read_f32(uint32_t vaddr) const noexcept {
    const uint8_t* p = translate(vaddr, 4);
    return p ? read_be_f32(p) : 0.0f;
}

double GuestMemory::read_f64(uint32_t vaddr) const noexcept {
    const uint8_t* p = translate(vaddr, 8);
    return p ? read_be_f64(p) : 0.0;
}

void GuestMemory::write8(uint32_t vaddr, uint8_t v) noexcept {
    if (uint8_t* p = translate(vaddr, 1)) *p = v;
}

void GuestMemory::write16(uint32_t vaddr, uint16_t v) noexcept {
    if (uint8_t* p = translate(vaddr, 2)) write_be16(p, v);
}

void GuestMemory::write32(uint32_t vaddr, uint32_t v) noexcept {
    if (uint8_t* p = translate(vaddr, 4)) write_be32(p, v);
}

void GuestMemory::write64(uint32_t vaddr, uint64_t v) noexcept {
    if (uint8_t* p = translate(vaddr, 8)) write_be64(p, v);
}

void GuestMemory::write_f32(uint32_t vaddr, float v) noexcept {
    if (uint8_t* p = translate(vaddr, 4)) write_be_f32(p, v);
}

void GuestMemory::write_f64(uint32_t vaddr, double v) noexcept {
    if (uint8_t* p = translate(vaddr, 8)) write_be_f64(p, v);
}

} // namespace unative
