#include "unative/cafe/cafe_os.hpp"
#include "unative/audio/audio_backend.hpp"
#include "unative/cafe/memory.hpp"
#include "unative/wua/wua_archive.hpp"

#include <algorithm>
#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <ctime>
#include <filesystem>
#include <fstream>
#include <zlib.h>

namespace unative {

namespace {
constexpr uint32_t MAIN_THREAD_VA   = 0xE0001000u;
constexpr uint32_t SYSTEM_INFO_VA   = 0xE0002000u;
constexpr uint32_t FG_HEAP_HANDLE   = 0xE0004000u;
constexpr uint32_t FLOCK_TABLE_VA   = 0xE0008000u;
constexpr uint32_t TLS_ARENA_VA     = 0xE0010000u;
constexpr uint32_t MEM1_HEAP_HANDLE = 0xF4000000u;
constexpr uint32_t MEM2_HEAP_HANDLE = 0x18000000u;
constexpr uint32_t MEM2_EXT_HANDLE  = 0x51000000u;

uint64_t parse_hex_u64(const std::string& hex) {
    try {
        return std::stoull(hex, nullptr, 16);
    } catch (...) {
        return 0;
    }
}

std::string strip_rpl_suffix(std::string mod) {
    // Normalize e.g. "coreinit.rpl" -> "coreinit", "erreula.rpl" -> "erreula"
    for (char& c : mod) {
        if (c >= 'A' && c <= 'Z') c = static_cast<char>(c - 'A' + 'a');
    }
    if (mod.size() > 4 && mod.substr(mod.size() - 4) == ".rpl") {
        mod.resize(mod.size() - 4);
    }
    return mod;
}

// Formats a Cafe OS printf-style string using PowerPC EABI varargs (r4..r10, f1..f8).
std::string format_guest_printf(const std::string& fmt, const PpcCpuState& ctx,
                                const GuestMemory& mem, uint32_t first_gpr = 4) {
    std::string out;
    out.reserve(fmt.size() + 32);
    uint32_t gpr_idx = first_gpr;
    uint32_t fpr_idx = 1;

    auto next_u32 = [&]() -> uint32_t {
        if (gpr_idx <= 10) return ctx.gpr[gpr_idx++];
        return 0;
    };
    auto next_f64 = [&]() -> double {
        if (fpr_idx <= 8) return ctx.fpr[fpr_idx++].ps0;
        return 0.0;
    };

    for (size_t i = 0; i < fmt.size(); ++i) {
        if (fmt[i] != '%' || i + 1 >= fmt.size()) {
            out.push_back(fmt[i]);
            continue;
        }
        if (fmt[i + 1] == '%') {
            out.push_back('%');
            ++i;
            continue;
        }
        size_t j = i + 1;
        while (j < fmt.size() && (fmt[j] == '-' || fmt[j] == '+' || fmt[j] == ' ' ||
                                  fmt[j] == '#' || fmt[j] == '0')) ++j;
        while (j < fmt.size() && (fmt[j] >= '0' && fmt[j] <= '9')) ++j;
        if (j < fmt.size() && fmt[j] == '.') {
            ++j;
            while (j < fmt.size() && (fmt[j] >= '0' && fmt[j] <= '9')) ++j;
        }
        bool is_ll = false;
        if (j < fmt.size() && (fmt[j] == 'l' || fmt[j] == 'h' || fmt[j] == 'z')) {
            if (fmt[j] == 'l' && j + 1 < fmt.size() && fmt[j + 1] == 'l') {
                is_ll = true;
                j += 2;
            } else {
                ++j;
            }
        }
        if (j >= fmt.size()) break;
        const char spec = fmt[j];
        const std::string sub = fmt.substr(i, j - i + 1);
        char buf[128]{};
        switch (spec) {
            case 'd':
            case 'i': {
                if (is_ll) {
                    if (gpr_idx & 1u) gpr_idx++;
                    uint64_t hi = next_u32();
                    uint64_t lo = next_u32();
                    std::snprintf(buf, sizeof(buf), "%lld",
                                  static_cast<long long>((hi << 32) | lo));
                } else {
                    std::snprintf(buf, sizeof(buf), sub.c_str(), static_cast<int32_t>(next_u32()));
                }
                out += buf;
                break;
            }
            case 'u':
            case 'x':
            case 'X':
            case 'p': {
                if (is_ll) {
                    if (gpr_idx & 1u) gpr_idx++;
                    uint64_t hi = next_u32();
                    uint64_t lo = next_u32();
                    std::snprintf(buf, sizeof(buf), (spec == 'u') ? "%llu" : "%llx",
                                  static_cast<unsigned long long>((hi << 32) | lo));
                } else if (spec == 'p') {
                    std::snprintf(buf, sizeof(buf), "0x%08X", next_u32());
                } else {
                    std::snprintf(buf, sizeof(buf), sub.c_str(), next_u32());
                }
                out += buf;
                break;
            }
            case 'f':
            case 'F':
            case 'e':
            case 'g': {
                std::snprintf(buf, sizeof(buf), sub.c_str(), next_f64());
                out += buf;
                break;
            }
            case 's': {
                const uint32_t ptr = next_u32();
                out += ptr ? mem.read_cstring(ptr, 256) : "(null)";
                break;
            }
            case 'c': {
                out.push_back(static_cast<char>(next_u32() & 0xFFu));
                break;
            }
            default:
                out += sub;
                break;
        }
        i = j;
    }
    // Strip trailing newlines for tidy logger lines
    while (!out.empty() && (out.back() == '\n' || out.back() == '\r')) out.pop_back();
    return out;
}

uint32_t gx2_format_bpp(uint32_t fmt) {
    const uint32_t base = fmt & 0x3Fu;
    switch (base) {
        case 0x01: return 1; // R8
        case 0x05:
        case 0x07:
        case 0x08:
        case 0x0A:
        case 0x0B: return 2; // 16-bit formats (R5G6B5, R8G8, D16)
        case 0x1A:
        case 0x19:
        case 0x0E:
        case 0x11: return 4; // 32-bit formats (RGBA8, D24S8, D32F, R32F)
        case 0x1F:
        case 0x1D: return 8; // 64-bit formats (RGBA16F, RG32F)
        case 0x22:
        case 0x23: return 16; // 128-bit formats (RGBA32F)
        default:   return 4;
    }
}
uint32_t gx2_calc_surface_bytes(uint32_t pitch, uint32_t aligned_h, uint32_t d, uint32_t fmt) {
    const uint32_t base = fmt & 0x3Fu;
    uint64_t bytes = 0;
    if (base == 0x31u || base == 0x34u) {
        // BC1 / BC4: 8 bytes per 4x4 block
        bytes = static_cast<uint64_t>((pitch + 3u) / 4u) * ((aligned_h + 3u) / 4u) * 8ull * d;
    } else if (base == 0x32u || base == 0x33u || base == 0x35u) {
        // BC2 / BC3 / BC5: 16 bytes per 4x4 block
        bytes = static_cast<uint64_t>((pitch + 3u) / 4u) * ((aligned_h + 3u) / 4u) * 16ull * d;
    } else {
        bytes = static_cast<uint64_t>(pitch) * aligned_h * d * gx2_format_bpp(fmt);
    }
    if (bytes < 4096ull) bytes = 4096ull;
    if (bytes > 0xFFFFFFFFull) bytes = 0xFFFFFFFFull;
    return static_cast<uint32_t>(bytes);
}
} // namespace

CafeOsRuntime::CafeOsRuntime() {
    heaps_[MEM1_HEAP_HANDLE] = GuestHeap{0xF4000040u, 0xF6000000u, 0xF4000040u, 0xF6000000u, {}, {}, {}, {}};
    heaps_[MEM2_HEAP_HANDLE] = GuestHeap{0x18010000u, 0x4F000000u, 0x18010000u, 0x4F000000u, {}, {}, {}, {}};
    heaps_[MEM2_EXT_HANDLE]  = GuestHeap{0x51000040u, 0x61000000u, 0x51000040u, 0x61000000u, {}, {}, {}, {}};
    heaps_[FG_HEAP_HANDLE]   = GuestHeap{0xE0100000u, 0xE4000000u, 0xE0100000u, 0xE4000000u, {}, {}, {}, {}};
    base_heap_handles_[0] = MEM1_HEAP_HANDLE;
    base_heap_handles_[1] = MEM2_HEAP_HANDLE;
    base_heap_handles_[8] = FG_HEAP_HANDLE;
    register_coreinit();
    register_vpad();
    register_gx2();
    register_sndcore2();
    register_proc_ui();
    register_nn_save();
}

CafeOsRuntime::GuestHeap& CafeOsRuntime::get_or_init_heap(uint32_t handle) {
    auto it = heaps_.find(handle);
    if (it != heaps_.end()) return it->second;
    // Fallback to MEM2 default heap if an unregistered handle is passed
    return heaps_[MEM2_HEAP_HANDLE];
}

uint32_t CafeOsRuntime::heap_alloc(uint32_t handle, uint32_t size, int32_t align_signed) {
    if (size == 0) size = 4;
    size = (size + 3u) & ~3u;
    auto& h = get_or_init_heap(handle);
    uint32_t align = (align_signed == 0) ? 16u : static_cast<uint32_t>(std::abs(align_signed));
    if (align < 4) align = 4;
    // Ensure power-of-two alignment
    uint32_t p2 = 4;
    while (p2 < align && p2 < 0x100000u) p2 <<= 1;
    align = p2;

    // 1. Try reusing a coalesced freed block first via O(log N) best-fit lookup!
    if (!h.free_by_size.empty()) {
        int checks = 0;
        for (auto sit = h.free_by_size.lower_bound({size, 0u});
             sit != h.free_by_size.end() && checks < 16; ++sit, ++checks) {
            const uint32_t b_start = sit->second;
            const uint32_t b_size  = sit->first;
            const uint32_t b_end   = b_start + b_size;
            const uint32_t aligned = (b_start + (align - 1u)) & ~(align - 1u);
            if (aligned >= b_start && static_cast<uint64_t>(aligned) + size <= b_end) {
                const uint32_t alloc_end = aligned + size;
                h.free_by_size.erase(sit);
                h.free_blocks.erase(b_start);
                if (aligned > b_start) {
                    const uint32_t lead = aligned - b_start;
                    h.free_blocks[b_start] = lead;
                    h.free_by_size.emplace(lead, b_start);
                }
                if (b_end > alloc_end) {
                    const uint32_t trail = b_end - alloc_end;
                    h.free_blocks[alloc_end] = trail;
                    h.free_by_size.emplace(trail, alloc_end);
                }
                h.alloc_sizes[aligned] = size;
                return aligned;
            }
        }
    }

    if (align_signed < 0) {
        if (h.top < size || h.top - size < h.bot) {
            if (handle == MEM2_HEAP_HANDLE) return heap_alloc(MEM2_EXT_HANDLE, size, align_signed);
            char b[128];
            std::snprintf(b, sizeof(b), "OOM (top) handle=0x%X size=0x%X align=%d avail=0x%X", handle, size, align_signed, h.top > h.bot ? (h.top - h.bot) : 0);
            Logger::warn("Heap", b);
            return 0;
        }
        const uint32_t addr = (h.top - size) & ~(align - 1u);
        if (addr < h.bot) {
            if (handle == MEM2_HEAP_HANDLE) return heap_alloc(MEM2_EXT_HANDLE, size, align_signed);
            return 0;
        }
        const uint32_t real_sz = h.top - addr;
        h.top = addr;
        h.alloc_sizes[addr] = real_sz;
        return addr;
    }
    const uint32_t aligned = (h.bot + (align - 1u)) & ~(align - 1u);
    if (aligned < h.bot || static_cast<uint64_t>(aligned) + size > h.top) {
        if (handle == MEM2_HEAP_HANDLE) return heap_alloc(MEM2_EXT_HANDLE, size, align_signed);
        char b[128];
        std::snprintf(b, sizeof(b), "OOM (bot) handle=0x%X size=0x%X align=%d avail=0x%X", handle, size, align_signed, h.top > h.bot ? (h.top - h.bot) : 0);
        Logger::warn("Heap", b);
        return 0;
    }
    if (aligned > h.bot) {
        const uint32_t gap = aligned - h.bot;
        h.free_blocks[h.bot] = gap;
        h.free_by_size.emplace(gap, h.bot);
    }
    h.bot = aligned + size;
    h.alloc_sizes[aligned] = size;
    return aligned;
}

void CafeOsRuntime::heap_free(uint32_t handle, uint32_t ptr) {
    if (!ptr) return;
    auto& h = get_or_init_heap(handle);
    auto sz_it = h.alloc_sizes.find(ptr);
    if (sz_it == h.alloc_sizes.end()) return;
    uint32_t start = ptr;
    uint32_t size = sz_it->second;
    h.alloc_sizes.erase(sz_it);

    // Coalesce with adjacent free blocks
    auto next = h.free_blocks.lower_bound(start);
    if (next != h.free_blocks.end() && start + size == next->first) {
        size += next->second;
        h.free_by_size.erase({next->second, next->first});
        next = h.free_blocks.erase(next);
    }
    if (next != h.free_blocks.begin()) {
        auto prev = std::prev(next);
        if (prev->first + prev->second == start) {
            start = prev->first;
            size += prev->second;
            h.free_by_size.erase({prev->second, prev->first});
            h.free_blocks.erase(prev);
        }
    }
    // Reclaim frontier directly into bot / top when possible
    if (start + size == h.bot) {
        h.bot = start;
    } else if (start == h.top) {
        h.top = start + size;
    } else {
        h.free_blocks[start] = size;
        h.free_by_size.emplace(size, start);
    }
}

void CafeOsRuntime::heap_free_any(uint32_t ptr) {
    if (!ptr) return;
    for (auto& [handle, h] : heaps_) {
        if (h.alloc_sizes.contains(ptr)) {
            heap_free(handle, ptr);
            return;
        }
    }
}

uint32_t CafeOsRuntime::heap_block_size(uint32_t handle, uint32_t ptr) {
    if (!ptr) return 0;
    auto& h = get_or_init_heap(handle);
    if (auto it = h.alloc_sizes.find(ptr); it != h.alloc_sizes.end()) return it->second;
    return 4096u;
}

uint32_t CafeOsRuntime::heap_block_size_any(uint32_t ptr) {
    if (!ptr) return 0;
    for (const auto& [handle, h] : heaps_) {
        if (auto it = h.alloc_sizes.find(ptr); it != h.alloc_sizes.end()) return it->second;
    }
    return 4096u;
}

uint32_t CafeOsRuntime::heap_resize(uint32_t handle, uint32_t ptr, uint32_t new_size) {
    if (!ptr) return 0;
    auto& h = get_or_init_heap(handle);
    auto it = h.alloc_sizes.find(ptr);
    if (it == h.alloc_sizes.end()) return new_size;
    const uint32_t old_size = it->second;
    const uint32_t aligned_new = (new_size == 0) ? 4u : ((new_size + 3u) & ~3u);
    if (aligned_new == old_size) return aligned_new;
    if (aligned_new < old_size) {
        // Shrink block and return trailing space to the heap (critical for sead::ExpHeap::adjust() in MK8/SM3DW!)
        uint32_t tail_start = ptr + aligned_new;
        uint32_t tail_size = old_size - aligned_new;
        it->second = aligned_new;
        auto next = h.free_blocks.lower_bound(tail_start);
        if (next != h.free_blocks.end() && tail_start + tail_size == next->first) {
            tail_size += next->second;
            h.free_by_size.erase({next->second, next->first});
            h.free_blocks.erase(next);
        }
        if (tail_start + tail_size == h.bot) {
            h.bot = tail_start;
        } else {
            h.free_blocks[tail_start] = tail_size;
            h.free_by_size.emplace(tail_size, tail_start);
        }
        return aligned_new;
    }
    // Grow in-place if possible
    const uint32_t delta = aligned_new - old_size;
    const uint32_t old_end = ptr + old_size;
    if (old_end == h.bot && static_cast<uint64_t>(h.bot) + delta <= h.top) {
        h.bot += delta;
        it->second = aligned_new;
        return aligned_new;
    }
    auto next = h.free_blocks.find(old_end);
    if (next != h.free_blocks.end() && next->second >= delta) {
        const uint32_t rem = next->second - delta;
        h.free_by_size.erase({next->second, next->first});
        h.free_blocks.erase(next);
        if (rem > 0) {
            h.free_blocks[old_end + delta] = rem;
            h.free_by_size.emplace(rem, old_end + delta);
        }
        it->second = aligned_new;
        return aligned_new;
    }
    return 0; // Cannot grow in-place
}

uint32_t CafeOsRuntime::heap_allocatable(uint32_t handle, uint32_t align) {
    auto& h = get_or_init_heap(handle);
    if (align < 4) align = 16;
    uint32_t p2 = 4;
    while (p2 < align && p2 < 0x100000u) p2 <<= 1;
    uint32_t best = 0;
    const uint32_t aligned = (h.bot + (p2 - 1u)) & ~(p2 - 1u);
    if (aligned < h.top) {
        const uint32_t gap = h.top - aligned;
        // Reserve 48 MiB headroom on MEM2 base heap so OSAllocFromSystem / Mono / erreula / LCAlloc
        // still succeed after a game allocates the entire reported MEM2 size into its root sub-heap!
        const uint32_t reserve = (handle == MEM2_HEAP_HANDLE && gap > 0x6000000u) ? 0x3000000u : 0x10000u;
        best = (gap > reserve) ? ((gap - reserve) & ~0xFFFu) : gap;
    }
    if (!h.free_by_size.empty()) {
        const auto [sz, addr] = *h.free_by_size.rbegin();
        const uint32_t a = (addr + (p2 - 1u)) & ~(p2 - 1u);
        if (a >= addr && a < addr + sz) {
            best = std::max(best, (addr + sz) - a);
        }
    }
    return best;
}

void CafeOsRuntime::set_vpad_input(const VpadInputState& input) {
    std::lock_guard<std::mutex> lock(input_mutex_);
    // Synthesize Wii U VPAD stick-emulation button bits so menus & games reading stick-as-dpad work seamlessly
    uint32_t held = input.buttons_held;
    if (input.left_stick_x < -0.5f)  held |= 0x40000000u; // VPAD_STICK_L_EMULATION_LEFT
    if (input.left_stick_x >  0.5f)  held |= 0x20000000u; // VPAD_STICK_L_EMULATION_RIGHT
    if (input.left_stick_y >  0.5f)  held |= 0x10000000u; // VPAD_STICK_L_EMULATION_UP
    if (input.left_stick_y < -0.5f)  held |= 0x08000000u; // VPAD_STICK_L_EMULATION_DOWN
    if (input.right_stick_x < -0.5f) held |= 0x04000000u; // VPAD_STICK_R_EMULATION_LEFT
    if (input.right_stick_x >  0.5f) held |= 0x02000000u; // VPAD_STICK_R_EMULATION_RIGHT
    if (input.right_stick_y >  0.5f) held |= 0x01000000u; // VPAD_STICK_R_EMULATION_UP
    if (input.right_stick_y < -0.5f) held |= 0x00800000u; // VPAD_STICK_R_EMULATION_DOWN

    // Accumulate rising/falling edges so quick taps between frames are NEVER lost, and VPADRead consumes them once
    const uint32_t acc_trig = vpad_.buttons_triggered | (held & ~prev_buttons_);
    const uint32_t acc_rel  = vpad_.buttons_released  | (prev_buttons_ & ~held);
    vpad_ = input;
    vpad_.buttons_held = held;
    vpad_.buttons_triggered = acc_trig;
    vpad_.buttons_released = acc_rel;
    prev_buttons_ = held;
}

bool CafeOsRuntime::has_fatal_error() const {
    std::lock_guard<std::mutex> lock(diag_mutex_);
    return !fatal_error_.empty();
}

std::string CafeOsRuntime::fatal_error() const {
    std::lock_guard<std::mutex> lock(diag_mutex_);
    return fatal_error_;
}

std::string CafeOsRuntime::last_os_report() const {
    std::lock_guard<std::mutex> lock(diag_mutex_);
    return diag_.os_reports.empty() ? std::string{} : diag_.os_reports.back();
}

std::vector<std::string> CafeOsRuntime::snapshot_os_reports() const {
    std::lock_guard<std::mutex> lock(diag_mutex_);
    return diag_.os_reports;
}

std::unordered_map<std::string, uint64_t> CafeOsRuntime::snapshot_missing_imports() const {
    std::lock_guard<std::mutex> lock(diag_mutex_);
    return diag_.missing_imports;
}

std::vector<std::string> CafeOsRuntime::recent_hle_trace() const {
    return std::vector<std::string>(hle_trace_tail_.begin(), hle_trace_tail_.end());
}

std::vector<std::string> CafeOsRuntime::debug_thread_states() const {
    std::vector<std::string> out;
    static const char* kWaitNames[] = {"None", "MsgQueue", "Event", "Sema", "Cond", "ThreadExit", "Mutex", "FastMutex"};
    for (size_t i = 0; i < threads_.size(); ++i) {
        const auto& t = threads_[i];
        char b[224];
        const char* wn = kWaitNames[static_cast<size_t>(t.wait_kind) < 8 ? static_cast<size_t>(t.wait_kind) : 0];
        std::snprintf(b, sizeof(b), "[%zu] va=0x%08X '%s' prio=%d run=%d term=%d wait=%s(0x%X) PC=0x%08X LR=0x%08X",
                      i, t.thread_va, t.name.c_str(), t.priority, t.runnable ? 1 : 0, t.terminated ? 1 : 0,
                      wn, t.wait_obj, t.ctx.pc, t.ctx.lr);
        out.emplace_back(b);
    }
    return out;
}

std::shared_ptr<const std::vector<uint8_t>> CafeOsRuntime::load_virtual_file_cached(
    const std::string& raw_path, std::string* out_virt) {
    std::string virt = raw_path;
    if (virt.rfind("/vol/", 0) == 0) virt = virt.substr(5);
    else if (virt.rfind("vol/", 0) == 0) virt = virt.substr(4);
    if (out_virt) *out_virt = virt;
    if (!wua_ || virt.empty()) return nullptr;

    if (auto it = file_cache_.find(virt); it != file_cache_.end()) {
        return it->second;
    }
    auto file_res = wua_->read_virtual_file(virt);
    if (!file_res) {
        file_cache_[virt] = nullptr; // Negative cache avoids repeated ZArchive scans
        return nullptr;
    }
    auto sp = std::make_shared<std::vector<uint8_t>>(std::move(*file_res.value));
    file_cache_[virt] = sp;
    return sp;
}

int64_t CafeOsRuntime::stat_virtual_file_size(const std::string& raw_path) const {
    std::string virt = raw_path;
    if (virt.rfind("/vol/", 0) == 0) virt = virt.substr(5);
    else if (virt.rfind("vol/", 0) == 0) virt = virt.substr(4);
    if (!wua_ || virt.empty()) return -1;
    if (auto it = file_cache_.find(virt); it != file_cache_.end()) {
        return it->second ? static_cast<int64_t>(it->second->size()) : -1;
    }
    return wua_->virtual_file_size(virt);
}

bool CafeOsRuntime::open_virtual_handle(const std::string& raw_path, OpenFileHandle& out_handle, std::string* out_virt) {
    std::string virt = raw_path;
    if (virt.rfind("/vol/", 0) == 0) virt = virt.substr(5);
    else if (virt.rfind("vol/", 0) == 0) virt = virt.substr(4);
    if (out_virt) *out_virt = virt;
    if (!wua_ || virt.empty()) return false;

    const int64_t fsz = stat_virtual_file_size(raw_path);
    if (fsz < 0) return false;

    // Stream large assets (> 16 MiB, e.g. ASA's 673 MiB resources.assets) directly from disk/.wua with 0 MiB RAM overhead!
    constexpr int64_t STREAM_THRESHOLD = 16ll * 1024ll * 1024ll;
    if (fsz > STREAM_THRESHOLD) {
        out_handle.data.reset();
        out_handle.stream_virt_path = virt;
        out_handle.total_size = static_cast<size_t>(fsz);
        out_handle.cursor = 0;
        return true;
    }
    auto data = load_virtual_file_cached(raw_path, out_virt);
    if (!data) return false;
    out_handle.data = std::move(data);
    out_handle.stream_virt_path.clear();
    out_handle.total_size = out_handle.data->size();
    out_handle.cursor = 0;
    return true;
}

size_t CafeOsRuntime::read_from_handle(OpenFileHandle& f, size_t offset, size_t bytes, uint8_t* dst) {
    if (!dst || bytes == 0 || offset >= f.total_size) return 0;
    const size_t to_read = std::min(bytes, f.total_size - offset);
    if (f.is_host_save) {
        if (offset >= f.save_buf.size()) return 0;
        const size_t n = std::min(to_read, f.save_buf.size() - offset);
        std::memcpy(dst, f.save_buf.data() + offset, n);
        return n;
    }
    if (f.data) {
        std::memcpy(dst, f.data->data() + offset, to_read);
        return to_read;
    }
    if (!f.stream_virt_path.empty() && wua_) {
        return wua_->read_virtual_slice(f.stream_virt_path, offset, to_read, dst);
    }
    return 0;
}

std::string CafeOsRuntime::resolve_host_save_path(const std::string& raw_path, int slot_no) const {
    if (save_dir_.empty()) return {};
    std::string p = raw_path;
    for (char& c : p) if (c == '\\') c = '/';

    std::string lower = p;
    for (char& c : lower) if (c >= 'A' && c <= 'Z') c = static_cast<char>(c - 'A' + 'a');

    bool is_save_path = (slot_no >= 0);
    if (lower.rfind("/vol/save/", 0) == 0) {
        p = p.substr(10);
        is_save_path = true;
    } else if (lower == "/vol/save") {
        p.clear();
        is_save_path = true;
    } else if (lower.rfind("vol/save/", 0) == 0) {
        p = p.substr(9);
        is_save_path = true;
    } else if (lower.rfind("save:/", 0) == 0) {
        p = p.substr(6);
        is_save_path = true;
    } else if (lower.rfind("/$save/", 0) == 0) {
        p = p.substr(7);
        is_save_path = true;
    }
    if (!is_save_path) return {};

    namespace fs = std::filesystem;
    fs::path base(save_dir_);
    if (slot_no >= 0) {
        base /= (slot_no == 255) ? "common" : ("user_" + std::to_string(slot_no));
    }
    // Strip leading slashes and reject any '..' traversal components
    fs::path rel;
    size_t start = 0;
    while (start < p.size()) {
        while (start < p.size() && p[start] == '/') ++start;
        if (start >= p.size()) break;
        size_t end = p.find('/', start);
        if (end == std::string::npos) end = p.size();
        const std::string seg = p.substr(start, end - start);
        if (!seg.empty() && seg != "." && seg != "..") {
            rel /= seg;
        }
        start = end + 1;
    }
    return (base / rel).string();
}

bool CafeOsRuntime::open_host_save_handle(const std::string& host_path, const std::string& mode,
                                          OpenFileHandle& out_handle) const {
    if (host_path.empty()) return false;
    namespace fs = std::filesystem;
    std::error_code ec;
    const bool wants_write = (mode.find('w') != std::string::npos);
    const bool wants_append = (mode.find('a') != std::string::npos);
    const bool wants_plus = (mode.find('+') != std::string::npos);
    const bool create_if_missing = wants_write || wants_append;

    const bool exists = fs::is_regular_file(host_path, ec);
    if (!exists && !create_if_missing) {
        return false;
    }

    out_handle = OpenFileHandle{};
    out_handle.is_host_save = true;
    out_handle.host_save_path = host_path;
    out_handle.writable = wants_write || wants_append || wants_plus;

    if (exists && !wants_write) {
        std::ifstream in(host_path, std::ios::binary | std::ios::ate);
        if (!in.is_open()) return false;
        const std::streamoff sz = in.tellg();
        if (sz > 0) {
            out_handle.save_buf.resize(static_cast<size_t>(sz));
            in.seekg(0, std::ios::beg);
            in.read(reinterpret_cast<char*>(out_handle.save_buf.data()), sz);
        }
        out_handle.total_size = out_handle.save_buf.size();
        out_handle.cursor = wants_append ? out_handle.total_size : 0;
    } else {
        fs::path hp(host_path);
        if (hp.has_parent_path()) {
            fs::create_directories(hp.parent_path(), ec);
        }
        out_handle.save_buf.clear();
        out_handle.total_size = 0;
        out_handle.cursor = 0;
    }
    return true;
}

bool CafeOsRuntime::flush_host_save_handle(const OpenFileHandle& f) const {
    if (!f.is_host_save || f.host_save_path.empty()) return false;
    std::ofstream out(f.host_save_path, std::ios::binary | std::ios::trunc);
    if (!out.is_open()) {
        namespace fs = std::filesystem;
        std::error_code ec;
        fs::path hp(f.host_save_path);
        if (hp.has_parent_path()) fs::create_directories(hp.parent_path(), ec);
        out.open(f.host_save_path, std::ios::binary | std::ios::trunc);
        if (!out.is_open()) return false;
    }
    if (!f.save_buf.empty()) {
        out.write(reinterpret_cast<const char*>(f.save_buf.data()),
                  static_cast<std::streamsize>(f.save_buf.size()));
    }
    out.flush();
    return out.good();
}

size_t CafeOsRuntime::write_to_handle(OpenFileHandle& f, size_t offset, const uint8_t* src, size_t bytes) {
    if (!f.is_host_save || !src || bytes == 0) return 0;
    const size_t end = offset + bytes;
    if (end > f.save_buf.size()) {
        f.save_buf.resize(end, 0u);
    }
    std::memcpy(f.save_buf.data() + offset, src, bytes);
    f.total_size = f.save_buf.size();
    return bytes;
}

void CafeOsRuntime::complete_fs_async(const PpcCpuState& caller_ctx, GuestMemory& mem, uint32_t client_va,
                                      uint32_t block_va, uint32_t async_va, int32_t status) {
    if (!async_va) return;
    const uint32_t user_cb = mem.read32(async_va + 0x00);
    const uint32_t user_ctx = mem.read32(async_va + 0x04);
    const uint32_t io_queue = mem.read32(async_va + 0x08);
    if (user_cb != 0) {
        GuestThread* slot = nullptr;
        for (auto& existing : threads_) {
            if (existing.terminated && existing.name == "FSAsyncCb" && existing.thread_va != 0) {
                slot = &existing;
                break;
            }
        }
        const uint32_t cb_stack = slot ? slot->thread_va : heap_alloc(FG_HEAP_HANDLE, 64u * 1024u, 16);
        if (cb_stack) {
            GuestThread cb_t;
            cb_t.thread_va = cb_stack;
            cb_t.runnable = true;
            cb_t.terminated = false;
            cb_t.name = "FSAsyncCb";
            cb_t.ctx.pc = user_cb;
            cb_t.ctx.lr = 0xFFFFFFFCu;
            cb_t.ctx.gpr[1] = (cb_stack + 64u * 1024u - 64u) & ~15u;
            cb_t.ctx.gpr[2] = caller_ctx.gpr[2];
            cb_t.ctx.gpr[13] = caller_ctx.gpr[13];
            cb_t.ctx.gpr[3] = client_va;
            cb_t.ctx.gpr[4] = block_va;
            cb_t.ctx.gpr[5] = static_cast<uint32_t>(status);
            cb_t.ctx.gpr[6] = user_ctx;
            if (slot) *slot = std::move(cb_t);
            else threads_.push_back(std::move(cb_t));
            yield_requested_ = true;
        }
        return;
    }
    if (io_queue != 0) {
        const uint32_t res_va = heap_alloc(FG_HEAP_HANDLE, 64, 16);
        if (res_va) {
            mem.write32(res_va + 0x00, user_cb);
            mem.write32(res_va + 0x04, user_ctx);
            mem.write32(res_va + 0x08, io_queue);
            mem.write32(res_va + 0x0C, client_va);
            mem.write32(res_va + 0x10, block_va);
            mem.write32(res_va + 0x14, static_cast<uint32_t>(status));
            std::array<uint32_t, 4> msg{res_va, 0, 0, 10u /* FS_MESSAGE */};
            for (auto& t : threads_) {
                if (t.wait_kind == GuestThread::WaitKind::MessageQueue && t.wait_obj == io_queue) {
                    if (t.wait_aux) {
                        for (uint32_t i = 0; i < 4; ++i) mem.write32(t.wait_aux + i * 4, msg[i]);
                    }
                    t.ctx.gpr[3] = 1;
                    t.wait_kind = GuestThread::WaitKind::None;
                    t.runnable = true;
                    yield_requested_ = true;
                    return;
                }
            }
            msg_queues_[io_queue].push_back(msg);
            yield_requested_ = true;
        }
    }
}

bool CafeOsRuntime::is_import_implemented(const std::string& module_name,
                                          const std::string& symbol_name) const {
    return handlers_.contains(module_name + "::" + symbol_name);
}

const CafeOsRuntime::HleHandler* CafeOsRuntime::resolve_hle_handler(const std::string& module_name,
                                                                    const std::string& symbol_name) const {
    auto it = handlers_.find(module_name + "::" + symbol_name);
    return (it != handlers_.end()) ? &it->second : nullptr;
}

void CafeOsRuntime::call_hle(const std::string& module_name, const std::string& symbol_name,
                             PpcCpuState& ctx, GuestMemory& mem) {
    diag_.total_hle_calls++;
    const std::string key = module_name + "::" + symbol_name;
    if (profile_hle_) {
        hle_call_counts_[key]++;
    }
    const uint32_t a3 = ctx.gpr[3], a4 = ctx.gpr[4], a5 = ctx.gpr[5];
    auto it = handlers_.find(key);
    if (it != handlers_.end()) {
        it->second(ctx, mem);
        if (trace_hle_) {
            char b[192];
            std::snprintf(b, sizeof(b), "#%llu [T=0x%X LR=0x%X] %s(0x%X, 0x%X, 0x%X) -> 0x%X",
                          static_cast<unsigned long long>(diag_.total_hle_calls),
                          active_thread_va_, ctx.lr,
                          key.c_str(), a3, a4, a5, ctx.gpr[3]);
            if (hle_trace_tail_.size() >= 100) hle_trace_tail_.pop_front();
            hle_trace_tail_.emplace_back(b);
        }
        return;
    }

    bool first_hit = false;
    {
        std::lock_guard<std::mutex> lock(diag_mutex_);
        auto& count = diag_.missing_imports[key];
        first_hit = (count == 0);
        count++;
    }
    if (first_hit) {
        Logger::warn("CafeOS", "Unimplemented HLE import called: " + key +
                               (symbol_name.rfind("__ct__", 0) == 0 ? " (returning this)" : " (returning 0)"));
    }
    // GHS PowerPC C++ constructors (__ct__*) return `this` in r3; returning 0 breaks callers!
    if (symbol_name.rfind("__ct__", 0) != 0) {
        ctx.gpr[3] = 0;
    }
}

void CafeOsRuntime::on_unmapped_indirect_call(uint32_t addr, PpcCpuState& ctx, GuestMemory& /*mem*/) {
    char buf[32];
    std::snprintf(buf, sizeof(buf), "0x%08X", addr);
    Logger::error("CafeOS", std::string("Unmapped indirect call to ") + buf);
    ctx.halted = true;
}

void CafeOsRuntime::init_main_thread(const PpcCpuState& main_ctx) {
    {
        std::lock_guard<std::mutex> lock(diag_mutex_);
        fatal_error_.clear();
    }
    threads_.clear();
    GuestThread main_t;
    main_t.thread_va = MAIN_THREAD_VA;
    main_t.ctx = main_ctx;
    main_t.runnable = true;
    main_t.terminated = false;
    main_t.priority = 16;
    main_t.name = "MainThread";
    threads_.push_back(std::move(main_t));
    active_thread_idx_ = 0;
    active_thread_va_ = MAIN_THREAD_VA;
    yield_requested_ = false;
}

bool CafeOsRuntime::has_other_runnable_threads() const noexcept {
    for (size_t i = 0; i < threads_.size(); ++i) {
        if (i != active_thread_idx_ && threads_[i].runnable && !threads_[i].terminated) {
            return true;
        }
    }
    return false;
}

bool CafeOsRuntime::consume_yield_request() noexcept {
    const bool r = yield_requested_;
    yield_requested_ = false;
    return r;
}

bool CafeOsRuntime::schedule_next_thread(PpcCpuState& active_ctx, bool current_exited, GuestMemory* mem) {
    if (threads_.empty()) return false;
    auto& cur = threads_[active_thread_idx_];
    cur.ctx = active_ctx;
    if (current_exited) {
        cur.terminated = true;
        cur.runnable = false;
        cur.exit_code = active_ctx.gpr[3];
        // Wake any threads waiting in OSJoinThread on this thread
        for (auto& t : threads_) {
            if (t.wait_kind == GuestThread::WaitKind::ThreadExit && t.wait_obj == cur.thread_va) {
                t.wait_kind = GuestThread::WaitKind::None;
                t.runnable = true;
            }
        }
    }
    // Keep guest OSThread::context.gpr[0..31] and OSThread::state (+0x324) synced in RAM (required by Boehm GC!)
    if (mem && cur.thread_va != 0) {
        for (uint32_t r = 0; r < 32; ++r) {
            mem->write32(cur.thread_va + 0x008u + r * 4u, cur.ctx.gpr[r]);
        }
        mem->write8(cur.thread_va + 0x324u, current_exited ? 8u : (cur.runnable ? 1u : 4u));
    }

    // Cafe OS priority rule: never run priority-31 (GC stop-the-world parked) threads while any higher-priority thread is runnable!
    bool has_non_parked = false;
    for (const auto& t : threads_) {
        if (t.runnable && !t.terminated && t.priority < 31) {
            has_non_parked = true;
            break;
        }
    }

    // Deadlock guard: if any thread has waited > 32 quanta on a mutex whose holder is stuck spinning,
    // break the deadlock cleanly and throttle the stuck holder so MainThread keeps running smoothly!
    for (auto& t : threads_) {
        if (!t.terminated && !t.runnable && t.wait_kind == GuestThread::WaitKind::Mutex) {
            t.wait_ticks++;
            if (t.wait_ticks >= 32u && mem) {
                const uint32_t m = t.wait_obj;
                const uint32_t old_owner = mem->read32(m + 0x1C);
                for (auto& ot : threads_) {
                    if (ot.thread_va == old_owner && ot.thread_va != t.thread_va && !ot.terminated) {
                        ot.sleep_quanta = 64u;
                    }
                }
                mem->write32(m + 0x1C, t.thread_va);
                mem->write32(m + 0x20, 1u);
                t.wait_kind = GuestThread::WaitKind::None;
                t.wait_ticks = 0;
                t.runnable = true;
            }
        }
    }

    const size_t n = threads_.size();
    // Pass 1: pick a runnable, non-sleeping thread (skipping prio>=31 parked GC threads when others can run)
    for (size_t step = 1; step <= n; ++step) {
        const size_t idx = (active_thread_idx_ + step) % n;
        auto& cand = threads_[idx];
        if (!cand.runnable || cand.terminated) continue;
        if (has_non_parked && cand.priority >= 31) continue;
        if (cand.sleep_quanta > 0) {
            cand.sleep_quanta--;
            continue;
        }
        if (idx == active_thread_idx_ && !current_exited) {
            if (mem && cand.thread_va != 0) mem->write8(cand.thread_va + 0x324u, 2u);
            return false;
        }
        active_thread_idx_ = idx;
        active_thread_va_ = cand.thread_va;
        active_ctx = cand.ctx;
        active_ctx.halted = false;
        if (mem && cand.thread_va != 0) mem->write8(cand.thread_va + 0x324u, 2u);
        return true;
    }
    // Pass 2: if every runnable thread was sleeping, wake the first runnable one immediately
    for (size_t step = 1; step <= n; ++step) {
        const size_t idx = (active_thread_idx_ + step) % n;
        auto& cand = threads_[idx];
        if (!cand.runnable || cand.terminated) continue;
        if (has_non_parked && cand.priority >= 31) continue;
        cand.sleep_quanta = 0;
        if (idx == active_thread_idx_ && !current_exited) {
            if (mem && cand.thread_va != 0) mem->write8(cand.thread_va + 0x324u, 2u);
            return false;
        }
        active_thread_idx_ = idx;
        active_thread_va_ = cand.thread_va;
        active_ctx = cand.ctx;
        active_ctx.halted = false;
        if (mem && cand.thread_va != 0) mem->write8(cand.thread_va + 0x324u, 2u);
        return true;
    }
    return false;
}

void CafeOsRuntime::register_coreinit() {
    auto noop_zero = [](PpcCpuState& ctx, GuestMemory&) { ctx.gpr[3] = 0; };
    auto noop_one  = [](PpcCpuState& ctx, GuestMemory&) { ctx.gpr[3] = 1; };
    auto noop_void = [](PpcCpuState&, GuestMemory&) {};

    // Logging & fatal
    handlers_["coreinit::OSReport"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        const std::string raw = mem.read_cstring(ctx.gpr[3], 512);
        const std::string formatted = format_guest_printf(raw, ctx, mem, 4);
        {
            std::lock_guard<std::mutex> lock(diag_mutex_);
            if (diag_.os_reports.size() < 512) diag_.os_reports.push_back(formatted);
        }
        Logger::info("OSReport", formatted);
        ctx.gpr[3] = static_cast<uint32_t>(formatted.size());
    };
    handlers_["coreinit::OSReportWarn"] = handlers_["coreinit::OSReport"];
    handlers_["coreinit::OSReportVerbose"] = handlers_["coreinit::OSReport"];
    handlers_["coreinit::OSVReport"] = handlers_["coreinit::OSReport"];
    handlers_["coreinit::COSWarn"] = handlers_["coreinit::OSReport"];
    handlers_["coreinit::IMIsAPDEnabledBySysSettings"] = noop_zero;
    handlers_["coreinit::IMGetTimeBeforeAPD"] = [](PpcCpuState& ctx, GuestMemory& mem) {
        if (ctx.gpr[3]) mem.write32(ctx.gpr[3], 3600u);
        ctx.gpr[3] = 0;
    };
    handlers_["coreinit::OSFatal"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        const std::string msg = mem.read_cstring(ctx.gpr[3], 512);
        {
            std::lock_guard<std::mutex> lock(diag_mutex_);
            fatal_error_ = "OSFatal: " + msg;
        }
        Logger::error("OSFatal", msg);
        ctx.halted = true;
    };
    handlers_["coreinit::OSPanic"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        const std::string file = mem.read_cstring(ctx.gpr[3], 256);
        const uint32_t line = ctx.gpr[4];
        const std::string fmt = mem.read_cstring(ctx.gpr[5], 512);
        const std::string msg = format_guest_printf(fmt, ctx, mem, 6);
        const std::string full = file + ":" + std::to_string(line) + (msg.empty() ? "" : (" " + msg));
        {
            std::lock_guard<std::mutex> lock(diag_mutex_);
            fatal_error_ = "OSPanic: " + full;
        }
        Logger::error("OSPanic", full);
        ctx.halted = true;
    };
    handlers_["coreinit::OSConsoleWrite"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        const uint32_t ptr = ctx.gpr[3];
        const uint32_t len = std::min<uint32_t>(ctx.gpr[4], 1024u);
        if (ptr && len > 0) {
            std::string s;
            s.reserve(len);
            for (uint32_t i = 0; i < len; ++i) {
                char c = static_cast<char>(mem.read8(ptr + i));
                if (c == '\0') break;
                if (c == '\r') continue;
                s.push_back(c);
            }
            while (!s.empty() && s.back() == '\n') s.pop_back();
            if (!s.empty()) {
                Logger::info("OSConsole", s);
                std::lock_guard<std::mutex> lock(diag_mutex_);
                if (diag_.os_reports.size() < 512) diag_.os_reports.push_back(s);
            }
        }
    };
    handlers_["coreinit::exit"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        const int32_t code = static_cast<int32_t>(ctx.gpr[3]);
        {
            std::lock_guard<std::mutex> lock(diag_mutex_);
            if (fatal_error_.empty()) {
                fatal_error_ = "Game exited with status " + std::to_string(code);
            }
        }
        std::string bt;
        uint32_t sp = ctx.gpr[1];
        for (int depth = 0; depth < 12 && sp >= 0x10000000u && (sp & 3u) == 0; ++depth) {
            const uint32_t next_sp = mem.read32(sp);
            const uint32_t lr = mem.read32(next_sp + 4);
            char b[24];
            std::snprintf(b, sizeof(b), "%s0x%08X", depth ? " <- " : "", lr);
            bt += b;
            if (next_sp <= sp || next_sp - sp > 0x100000u) break;
            sp = next_sp;
        }
        Logger::warn("CafeOS", "Guest called coreinit::exit(" + std::to_string(code) + ") BT: " + bt);
        ctx.halted = true;
    };
    handlers_["coreinit::_Exit"] = handlers_["coreinit::exit"];

    // Standard C memory primitives exported by coreinit
    handlers_["coreinit::memset"] = [](PpcCpuState& ctx, GuestMemory& mem) {
        const uint32_t dst = ctx.gpr[3];
        const uint8_t val = static_cast<uint8_t>(ctx.gpr[4] & 0xFFu);
        const uint32_t size = ctx.gpr[5];
        if (dst != 0 && size > 0 && size <= 0x20000000u) {
            if (uint8_t* dp = mem.translate(dst, size)) {
                std::memset(dp, val, size);
            } else {
                for (uint32_t i = 0; i < size; ++i) mem.write8(dst + i, val);
            }
        }
        ctx.gpr[3] = dst;
    };
    handlers_["coreinit::memcpy"] = [](PpcCpuState& ctx, GuestMemory& mem) {
        const uint32_t dst = ctx.gpr[3];
        const uint32_t src = ctx.gpr[4];
        const uint32_t size = ctx.gpr[5];
        if (dst != 0 && src != 0 && size > 0 && size <= 0x20000000u) {
            uint8_t* dp = mem.translate(dst, size);
            const uint8_t* sp = mem.translate(src, size);
            if (dp && sp) {
                std::memmove(dp, sp, size);
            } else {
                for (uint32_t i = 0; i < size; ++i) mem.write8(dst + i, mem.read8(src + i));
            }
        }
        ctx.gpr[3] = dst;
    };
    handlers_["coreinit::memmove"] = handlers_["coreinit::memcpy"];
    handlers_["coreinit::OSBlockMove"] = handlers_["coreinit::memcpy"];
    handlers_["coreinit::OSBlockSet"] = handlers_["coreinit::memset"];
    handlers_["coreinit::DCZeroRange"] = [](PpcCpuState& ctx, GuestMemory& mem) {
        const uint32_t dst = ctx.gpr[3];
        const uint32_t size = ctx.gpr[4];
        if (dst != 0 && size > 0 && size <= 0x20000000u) {
            if (uint8_t* dp = mem.translate(dst, size)) {
                std::memset(dp, 0, size);
            } else {
                for (uint32_t i = 0; i < size; ++i) mem.write8(dst + i, 0);
            }
        }
    };

    // Threads, Cores, GHS C++ runtime & Synchronization
    handlers_["coreinit::OSGetCurrentThread"] = [this](PpcCpuState& ctx, GuestMemory&) { ctx.gpr[3] = active_thread_va_; };
    handlers_["coreinit::OSGetDefaultThread"] = [](PpcCpuState& ctx, GuestMemory&) { ctx.gpr[3] = MAIN_THREAD_VA; };
    handlers_["coreinit::OSGetSystemMessageQueue"] = [](PpcCpuState& ctx, GuestMemory&) { ctx.gpr[3] = 0xE0003800u; };
    handlers_["coreinit::OSBlockThreadsOnExit"] = noop_void;
    handlers_["coreinit::OSIsHomeButtonMenuEnabled"] = noop_one;
    handlers_["coreinit::OSEnableHomeButtonMenu"] = noop_one;
    handlers_["coreinit::OSGetCoreId"]        = [this](PpcCpuState& ctx, GuestMemory&) {
        ctx.gpr[3] = (active_thread_idx_ < threads_.size()) ? threads_[active_thread_idx_].core_id : 1u;
    };
    handlers_["coreinit::OSGetCoreCount"]     = [](PpcCpuState& ctx, GuestMemory&) { ctx.gpr[3] = 3; };
    handlers_["coreinit::OSIsMainCore"]       = [this](PpcCpuState& ctx, GuestMemory&) {
        const uint32_t cid = (active_thread_idx_ < threads_.size()) ? threads_[active_thread_idx_].core_id : 1u;
        ctx.gpr[3] = (cid == 1u) ? 1u : 0u;
    };
    handlers_["coreinit::OSGetStackPointer"]  = [](PpcCpuState& ctx, GuestMemory&) { ctx.gpr[3] = ctx.gpr[1]; };
    handlers_["coreinit::OSIsDebuggerInitialized"] = noop_zero;
    handlers_["coreinit::OSIsDebuggerPresent"]     = noop_zero;
    handlers_["coreinit::OSExitThread"]       = [this](PpcCpuState& ctx, GuestMemory&) {
        if (active_thread_idx_ < threads_.size()) {
            threads_[active_thread_idx_].exit_code = ctx.gpr[3];
        }
        ctx.halted = true;
    };
    handlers_["coreinit::OSYieldThread"]      = [this](PpcCpuState&, GuestMemory&) { yield_requested_ = true; };
    handlers_["coreinit::OSSleepTicks"]       = [this](PpcCpuState& ctx, GuestMemory&) {
        if (active_thread_idx_ < threads_.size() && has_other_runnable_threads()) {
            const uint64_t ticks = (static_cast<uint64_t>(ctx.gpr[3]) << 32) | ctx.gpr[4];
            // Scale sleep skips cleanly (1ms ~= 62,156 ticks) so idle polling threads don't starve MainThread
            const uint32_t skips = (ticks >= 500000ull) ? 8u : ((ticks >= 50000ull) ? 4u : 2u);
            threads_[active_thread_idx_].sleep_quanta = skips;
        }
        yield_requested_ = true;
    };
    handlers_["coreinit::OSSetThreadName"]    = [this](PpcCpuState& ctx, GuestMemory& mem) {
        const uint32_t tva = ctx.gpr[3];
        const std::string tname = ctx.gpr[4] ? mem.read_cstring(ctx.gpr[4], 64) : "";
        for (auto& t : threads_) {
            if (t.thread_va == tva) { t.name = tname; break; }
        }
    };
    handlers_["coreinit::OSGetThreadName"]    = [](PpcCpuState& ctx, GuestMemory&) { ctx.gpr[3] = 0; };
    handlers_["coreinit::OSSetThreadPriority"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        const uint32_t tva = ctx.gpr[3];
        const int32_t prio = static_cast<int32_t>(ctx.gpr[4]);
        for (auto& t : threads_) {
            if (t.thread_va == tva) {
                t.priority = prio;
                if (t.thread_va != 0 && t.thread_va != active_thread_va_) {
                    for (uint32_t r = 0; r < 32; ++r) {
                        mem.write32(t.thread_va + 0x008u + r * 4u, t.ctx.gpr[r]);
                    }
                }
                break;
            }
        }
        ctx.gpr[3] = 1;
    };
    handlers_["coreinit::OSGetThreadPriority"] = [this](PpcCpuState& ctx, GuestMemory&) {
        const uint32_t tva = ctx.gpr[3];
        for (const auto& t : threads_) {
            if (t.thread_va == tva) { ctx.gpr[3] = static_cast<uint32_t>(t.priority); return; }
        }
        ctx.gpr[3] = 16;
    };
    handlers_["coreinit::OSSetThreadAffinity"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        const uint32_t tva = ctx.gpr[3];
        const uint32_t aff = ctx.gpr[4] & 7u;
        const uint32_t cid = (aff == 1u) ? 0u : ((aff == 4u) ? 2u : 1u);
        for (auto& t : threads_) {
            if (t.thread_va == tva) {
                t.core_id = cid;
                if (tva) mem.write32(tva + 0x5C4u, cid);
                break;
            }
        }
        ctx.gpr[3] = 1;
    };
    handlers_["coreinit::OSGetThreadAffinity"] = [this](PpcCpuState& ctx, GuestMemory&) {
        const uint32_t tva = ctx.gpr[3];
        for (const auto& t : threads_) {
            if (t.thread_va == tva) {
                ctx.gpr[3] = (t.core_id <= 2u) ? (1u << t.core_id) : 7u;
                return;
            }
        }
        ctx.gpr[3] = 7u;
    };
    handlers_["coreinit::OSSetExceptionCallback"] = noop_zero;
    handlers_["coreinit::OSSetExceptionCallbackEx"] = noop_zero;
    handlers_["coreinit::OSGetAvailPhysAddrRange"] = [](PpcCpuState& ctx, GuestMemory& mem) {
        if (ctx.gpr[3]) mem.write32(ctx.gpr[3], 0x38000000u);
        if (ctx.gpr[4]) mem.write32(ctx.gpr[4], 64u * 1024u * 1024u);
    };
    handlers_["coreinit::OSAllocVirtAddr"] = [this](PpcCpuState& ctx, GuestMemory&) {
        ctx.gpr[3] = heap_alloc(MEM2_HEAP_HANDLE, ctx.gpr[4], ctx.gpr[5] ? static_cast<int32_t>(ctx.gpr[5]) : 4096);
    };
    handlers_["coreinit::OSFreeVirtAddr"] = noop_one;
    handlers_["coreinit::OSMapMemory"] = noop_one;
    handlers_["coreinit::OSUnmapMemory"] = noop_one;
    handlers_["coreinit::OSSetThreadCleanupCallback"] = noop_zero;
    handlers_["coreinit::OSSetThreadDeallocator"] = noop_zero;
    handlers_["coreinit::OSCreateThread"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        const uint32_t thread_va = ctx.gpr[3];
        const uint32_t entry_va  = ctx.gpr[4];
        const uint32_t int_arg   = ctx.gpr[5];
        const uint32_t ptr_arg   = ctx.gpr[6];
        const uint32_t stack_top = ctx.gpr[7];
        const uint32_t stack_sz  = ctx.gpr[8];
        const int32_t  prio      = static_cast<int32_t>(ctx.gpr[9]);
        const uint32_t attrib    = ctx.gpr[10] & 7u; // Bit 0=Core0, Bit 1=Core1, Bit 2=Core2
        const uint32_t core_id   = (attrib == 1u) ? 0u : ((attrib == 4u) ? 2u : 1u);
        if (!thread_va || !entry_va) { ctx.gpr[3] = 0; return; }

        // Real Cafe OS OSCreateThread zero-initializes the entire OSThread struct (0x6A0 bytes),
        // including specific[0..15] (+0x57C..+0x5BC) so OSGetThreadSpecific() returns NULL on new threads!
        if (uint8_t* tp = mem.translate(thread_va, 0x6A0u)) {
            std::memset(tp, 0, 0x6A0u);
        }

        // Initialize OSThread header fields matching public WUT coreinit/thread.h layout:
        //   +0x000 OSContext (gpr[0..31] at +0x008..+0x084)
        //   +0x320 tag ("tHrD"), +0x324 state (1=READY), +0x394 stackStart (top), +0x398 stackEnd (bottom)
        const uint32_t init_sp = (stack_top > 64) ? ((stack_top - 64) & ~15u) : (GuestMemory::STACK_TOP - 0x10000u);
        mem.write32(thread_va + 0x000, 0x4F53436Fu); // "OSCo"
        mem.write32(thread_va + 0x00C, init_sp);     // context.gpr[1] (SP)
        mem.write32(thread_va + 0x320, 0x74487244u); // "tHrD"
        mem.write8(thread_va + 0x324, 1u);           // OS_THREAD_STATE_READY
        mem.write32(thread_va + 0x394, stack_top);
        mem.write32(thread_va + 0x398, stack_top - stack_sz);
        mem.write32(thread_va + 0x5C4, core_id);

        GuestThread gt;
        gt.thread_va = thread_va;
        gt.priority = prio;
        gt.core_id = core_id;
        gt.runnable = false; // Starts suspended until OSResumeThread()
        gt.terminated = false;
        gt.ctx.pc = entry_va;
        gt.ctx.lr = 0xFFFFFFFCu;
        gt.ctx.gpr[1] = init_sp;
        gt.ctx.gpr[2] = ctx.gpr[2];
        gt.ctx.gpr[13] = ctx.gpr[13];
        gt.ctx.gpr[3] = int_arg;
        gt.ctx.gpr[4] = ptr_arg;

        bool replaced = false;
        for (auto& existing : threads_) {
            if (existing.thread_va == thread_va) {
                existing = std::move(gt);
                replaced = true;
                break;
            }
        }
        if (!replaced) threads_.push_back(std::move(gt));
        ctx.gpr[3] = 1;
    };
    handlers_["coreinit::OSResumeThread"] = [this](PpcCpuState& ctx, GuestMemory&) {
        const uint32_t tva = ctx.gpr[3];
        for (auto& t : threads_) {
            if (t.thread_va == tva) {
                t.runnable = true;
                yield_requested_ = true;
                break;
            }
        }
        ctx.gpr[3] = 1;
    };
    handlers_["coreinit::OSSuspendThread"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        const uint32_t tva = ctx.gpr[3];
        for (auto& t : threads_) {
            if (t.thread_va == tva) {
                t.runnable = false;
                // Sync thread's saved GPRs into guest OSThread::context (+0x008..+0x084) so Boehm GC can scan registers & SP!
                if (t.thread_va != 0) {
                    const PpcCpuState& st = (t.thread_va == active_thread_va_) ? ctx : t.ctx;
                    for (uint32_t r = 0; r < 32; ++r) {
                        mem.write32(t.thread_va + 0x008u + r * 4u, st.gpr[r]);
                    }
                    mem.write8(t.thread_va + 0x324u, 4u); // OS_THREAD_STATE_WAITING
                }
                break;
            }
        }
        ctx.gpr[3] = 0;
    };
    handlers_["coreinit::OSDetachThread"] = noop_void;
    handlers_["coreinit::OSIsThreadTerminated"] = [this](PpcCpuState& ctx, GuestMemory&) {
        const uint32_t tva = ctx.gpr[3];
        for (const auto& t : threads_) {
            if (t.thread_va == tva) { ctx.gpr[3] = t.terminated ? 1u : 0u; return; }
        }
        ctx.gpr[3] = 1;
    };
    handlers_["coreinit::OSJoinThread"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        const uint32_t tva = ctx.gpr[3];
        const uint32_t out_val = ctx.gpr[4];
        for (const auto& t : threads_) {
            if (t.thread_va == tva) {
                if (t.terminated) {
                    if (out_val) mem.write32(out_val, t.exit_code);
                    ctx.gpr[3] = 1;
                    return;
                }
                if (has_other_runnable_threads() && active_thread_idx_ < threads_.size()) {
                    auto& cur = threads_[active_thread_idx_];
                    cur.wait_kind = GuestThread::WaitKind::ThreadExit;
                    cur.wait_obj = tva;
                    cur.wait_aux = out_val;
                    cur.runnable = false;
                    yield_requested_ = true;
                }
                ctx.gpr[3] = 1;
                return;
            }
        }
        ctx.gpr[3] = 1;
    };
    handlers_["coreinit::OSSetThreadSpecific"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        const uint32_t idx = ctx.gpr[3] & 15u;
        mem.write32(active_thread_va_ + 0x57Cu + idx * 4u, ctx.gpr[4]);
    };
    handlers_["coreinit::OSGetThreadSpecific"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        const uint32_t idx = ctx.gpr[3] & 15u;
        ctx.gpr[3] = mem.read32(active_thread_va_ + 0x57Cu + idx * 4u);
    };
    handlers_["coreinit::__OSGetTLS"] = [this](PpcCpuState& ctx, GuestMemory&) { ctx.gpr[3] = active_thread_va_ + 0x500; };
    handlers_["coreinit::__tls_get_addr"] = [](PpcCpuState& ctx, GuestMemory& mem) {
        // r3 points to { uint32_t module_index; uint32_t offset; }
        const uint32_t mod_idx = mem.read32(ctx.gpr[3]) & 0x3Fu;
        const uint32_t offset  = mem.read32(ctx.gpr[3] + 4) & 0x3FFFu;
        ctx.gpr[3] = TLS_ARENA_VA + mod_idx * 0x4000u + offset;
    };
    handlers_["coreinit::__ghsLock"]          = noop_void;
    handlers_["coreinit::__ghsUnlock"]        = noop_void;
    handlers_["coreinit::__ghs_mtx_init"]     = noop_void;
    handlers_["coreinit::__ghs_mtx_lock"]     = noop_void;
    handlers_["coreinit::__ghs_mtx_unlock"]   = noop_void;
    handlers_["coreinit::__ghs_mtx_dst"]      = noop_void;
    handlers_["coreinit::__ghs_flock_create"] = noop_void;
    handlers_["coreinit::__ghs_flock_destroy"] = noop_void;
    handlers_["coreinit::__ghs_flock_file"]   = noop_void;
    handlers_["coreinit::__ghs_funlock_file"] = noop_void;
    handlers_["coreinit::__ghs_flock_ptr"]    = [](PpcCpuState& ctx, GuestMemory&) {
        const uint32_t idx = ctx.gpr[3] & 0xFFu;
        ctx.gpr[3] = FLOCK_TABLE_VA + idx * 32u;
    };
    handlers_["coreinit::__gh_set_errno"] = [](PpcCpuState& ctx, GuestMemory& mem) {
        mem.write32(MAIN_THREAD_VA + 0x560, ctx.gpr[3]);
    };
    handlers_["coreinit::__gh_get_errno"] = [](PpcCpuState& ctx, GuestMemory& mem) {
        ctx.gpr[3] = mem.read32(MAIN_THREAD_VA + 0x560);
    };
    handlers_["coreinit::__gh_errno_ptr"] = [](PpcCpuState& ctx, GuestMemory&) {
        ctx.gpr[3] = MAIN_THREAD_VA + 0x560;
    };
    handlers_["coreinit::__ghs_at_exit"] = noop_zero;
    handlers_["coreinit::__cxa_atexit"]  = noop_zero;

    // Real OSMutex struct layout (+0x00 tag="mUtX", +0x04 name, +0x1C owner, +0x20 count)
    handlers_["coreinit::OSInitMutex"] = [](PpcCpuState& ctx, GuestMemory& mem) {
        const uint32_t m = ctx.gpr[3];
        if (!m) return;
        if (uint8_t* p = mem.translate(m, 0x2C)) std::memset(p, 0, 0x2C);
        mem.write32(m + 0x00, 0x6D557458u); // "mUtX"
    };
    handlers_["coreinit::OSInitMutexEx"] = [](PpcCpuState& ctx, GuestMemory& mem) {
        const uint32_t m = ctx.gpr[3];
        if (!m) return;
        if (uint8_t* p = mem.translate(m, 0x2C)) std::memset(p, 0, 0x2C);
        mem.write32(m + 0x00, 0x6D557458u);
        mem.write32(m + 0x04, ctx.gpr[4]);
    };
    handlers_["coreinit::OSLockMutex"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        const uint32_t m = ctx.gpr[3];
        if (!m) return;
        const uint32_t owner = mem.read32(m + 0x1C);
        int32_t cnt = static_cast<int32_t>(mem.read32(m + 0x20));
        if (owner == 0 || cnt <= 0) {
            mem.write32(m + 0x1C, active_thread_va_);
            mem.write32(m + 0x20, 1u);
        } else if (owner == active_thread_va_) {
            mem.write32(m + 0x20, static_cast<uint32_t>(cnt + 1));
        } else {
            // Real mutual exclusion: block until the owning thread calls OSUnlockMutex!
            bool owner_alive = false;
            for (const auto& t : threads_) {
                if (t.thread_va == owner && !t.terminated) { owner_alive = true; break; }
            }
            if (owner_alive && has_other_runnable_threads() && active_thread_idx_ < threads_.size()) {
                auto& cur = threads_[active_thread_idx_];
                cur.wait_kind = GuestThread::WaitKind::Mutex;
                cur.wait_obj = m;
                cur.wait_ticks = 0;
                cur.runnable = false;
                yield_requested_ = true;
            } else {
                mem.write32(m + 0x1C, active_thread_va_);
                mem.write32(m + 0x20, 1u);
            }
        }
    };
    handlers_["coreinit::OSUnlockMutex"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        const uint32_t m = ctx.gpr[3];
        if (!m) return;
        const uint32_t owner = mem.read32(m + 0x1C);
        int32_t cnt = static_cast<int32_t>(mem.read32(m + 0x20));
        if (owner == active_thread_va_ && cnt > 1) {
            mem.write32(m + 0x20, static_cast<uint32_t>(cnt - 1));
            return;
        }
        // Hand mutex directly to the first waiting thread (prevents race corruption in Mono/sead!)
        for (auto& t : threads_) {
            if (t.wait_kind == GuestThread::WaitKind::Mutex && t.wait_obj == m) {
                t.wait_kind = GuestThread::WaitKind::None;
                t.runnable = true;
                mem.write32(m + 0x1C, t.thread_va);
                mem.write32(m + 0x20, 1u);
                return;
            }
        }
        mem.write32(m + 0x1C, 0u);
        mem.write32(m + 0x20, 0u);
    };
    handlers_["coreinit::OSTryLockMutex"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        const uint32_t m = ctx.gpr[3];
        if (!m) { ctx.gpr[3] = 0; return; }
        const uint32_t owner = mem.read32(m + 0x1C);
        int32_t cnt = static_cast<int32_t>(mem.read32(m + 0x20));
        if (owner == 0 || cnt <= 0) {
            mem.write32(m + 0x1C, active_thread_va_);
            mem.write32(m + 0x20, 1u);
            ctx.gpr[3] = 1;
        } else if (owner == active_thread_va_) {
            mem.write32(m + 0x20, static_cast<uint32_t>(cnt + 1));
            ctx.gpr[3] = 1;
        } else {
            ctx.gpr[3] = 0;
        }
    };
    handlers_["coreinit::OSFastMutex_Init"] = [this](PpcCpuState& ctx, GuestMemory&) {
        if (ctx.gpr[3]) fast_mutexes_[ctx.gpr[3]] = {0u, 0};
    };
    handlers_["coreinit::OSFastMutex_Lock"] = [this](PpcCpuState& ctx, GuestMemory&) {
        const uint32_t m = ctx.gpr[3];
        if (!m) return;
        auto& fm = fast_mutexes_[m];
        if (fm.first == 0 || fm.second <= 0) {
            fm.first = active_thread_va_;
            fm.second = 1;
        } else if (fm.first == active_thread_va_) {
            fm.second++;
        } else if (has_other_runnable_threads() && active_thread_idx_ < threads_.size()) {
            auto& cur = threads_[active_thread_idx_];
            cur.wait_kind = GuestThread::WaitKind::FastMutex;
            cur.wait_obj = m;
            cur.runnable = false;
            yield_requested_ = true;
        } else {
            fm.first = active_thread_va_;
            fm.second = 1;
        }
    };
    handlers_["coreinit::OSFastMutex_Unlock"] = [this](PpcCpuState& ctx, GuestMemory&) {
        const uint32_t m = ctx.gpr[3];
        if (!m) return;
        auto& fm = fast_mutexes_[m];
        if (fm.first == active_thread_va_ && fm.second > 1) {
            fm.second--;
            return;
        }
        for (auto& t : threads_) {
            if (t.wait_kind == GuestThread::WaitKind::FastMutex && t.wait_obj == m) {
                t.wait_kind = GuestThread::WaitKind::None;
                t.runnable = true;
                fm.first = t.thread_va;
                fm.second = 1;
                return;
            }
        }
        fm.first = 0;
        fm.second = 0;
    };
    handlers_["coreinit::OSFastMutex_TryLock"] = [this](PpcCpuState& ctx, GuestMemory&) {
        const uint32_t m = ctx.gpr[3];
        if (!m) { ctx.gpr[3] = 0; return; }
        auto& fm = fast_mutexes_[m];
        if (fm.first == 0 || fm.second <= 0) {
            fm.first = active_thread_va_;
            fm.second = 1;
            ctx.gpr[3] = 1;
        } else if (fm.first == active_thread_va_) {
            fm.second++;
            ctx.gpr[3] = 1;
        } else {
            ctx.gpr[3] = 0;
        }
    };
    handlers_["coreinit::OSInitSpinLock"] = noop_void;
    handlers_["coreinit::OSAcquireSpinLock"] = noop_one;
    handlers_["coreinit::OSReleaseSpinLock"] = noop_one;
    handlers_["coreinit::OSUninterruptibleSpinLock_Acquire"] = noop_one;
    handlers_["coreinit::OSUninterruptibleSpinLock_Release"] = noop_one;
    handlers_["coreinit::OSDisableInterrupts"] = noop_one;
    handlers_["coreinit::OSEnableInterrupts"]  = noop_one;
    handlers_["coreinit::OSRestoreInterrupts"] = noop_one;
    handlers_["coreinit::OSInitSemaphore"] = [this](PpcCpuState& ctx, GuestMemory&) {
        semaphores_[ctx.gpr[3]] = static_cast<int32_t>(ctx.gpr[4]);
    };
    handlers_["coreinit::OSInitSemaphoreEx"] = handlers_["coreinit::OSInitSemaphore"];
    handlers_["coreinit::OSWaitSemaphore"] = [this](PpcCpuState& ctx, GuestMemory&) {
        const uint32_t sem_va = ctx.gpr[3];
        auto& s = semaphores_[sem_va];
        const int32_t prev = s;
        if (s > 0) {
            --s;
            ctx.gpr[3] = static_cast<uint32_t>(prev);
            return;
        }
        if (has_other_runnable_threads() && active_thread_idx_ < threads_.size()) {
            auto& cur = threads_[active_thread_idx_];
            cur.wait_kind = GuestThread::WaitKind::Semaphore;
            cur.wait_obj = sem_va;
            cur.runnable = false;
            yield_requested_ = true;
        }
        ctx.gpr[3] = 0;
    };
    handlers_["coreinit::OSTryWaitSemaphore"] = [this](PpcCpuState& ctx, GuestMemory&) {
        auto& s = semaphores_[ctx.gpr[3]];
        const int32_t prev = s;
        if (s > 0) --s;
        ctx.gpr[3] = static_cast<uint32_t>(prev);
    };
    handlers_["coreinit::OSSignalSemaphore"] = [this](PpcCpuState& ctx, GuestMemory&) {
        const uint32_t sem_va = ctx.gpr[3];
        auto& s = semaphores_[sem_va];
        const int32_t prev = s;
        for (auto& t : threads_) {
            if (t.wait_kind == GuestThread::WaitKind::Semaphore && t.wait_obj == sem_va) {
                t.wait_kind = GuestThread::WaitKind::None;
                t.runnable = true;
                t.ctx.gpr[3] = 1;
                ctx.gpr[3] = static_cast<uint32_t>(prev);
                return;
            }
        }
        ++s;
        ctx.gpr[3] = static_cast<uint32_t>(prev);
    };
    handlers_["coreinit::OSInitEvent"] = [this](PpcCpuState& ctx, GuestMemory&) {
        // OSInitEvent(OSEvent* ev, BOOL value, OSEventMode mode: 0=manual, 1=auto)
        events_[ctx.gpr[3]] = {ctx.gpr[4] != 0, ctx.gpr[5] == 1};
    };
    handlers_["coreinit::OSInitEventEx"] = handlers_["coreinit::OSInitEvent"];
    handlers_["coreinit::OSSignalEvent"] = [this](PpcCpuState& ctx, GuestMemory&) {
        const uint32_t ev_va = ctx.gpr[3];
        auto& ev = events_[ev_va];
        bool woke_any = false;
        for (auto& t : threads_) {
            if (t.wait_kind == GuestThread::WaitKind::Event && t.wait_obj == ev_va) {
                t.wait_kind = GuestThread::WaitKind::None;
                t.runnable = true;
                woke_any = true;
                if (ev.second) break; // Auto-reset wakes one waiter
            }
        }
        ev.first = !(ev.second && woke_any);
    };
    handlers_["coreinit::OSSignalEventAll"] = [this](PpcCpuState& ctx, GuestMemory&) {
        const uint32_t ev_va = ctx.gpr[3];
        auto& ev = events_[ev_va];
        bool woke_any = false;
        for (auto& t : threads_) {
            if (t.wait_kind == GuestThread::WaitKind::Event && t.wait_obj == ev_va) {
                t.wait_kind = GuestThread::WaitKind::None;
                t.runnable = true;
                woke_any = true;
            }
        }
        ev.first = !(ev.second && woke_any);
    };
    handlers_["coreinit::OSResetEvent"] = [this](PpcCpuState& ctx, GuestMemory&) {
        events_[ctx.gpr[3]].first = false;
    };
    handlers_["coreinit::OSWaitEvent"] = [this](PpcCpuState& ctx, GuestMemory&) {
        const uint32_t ev_va = ctx.gpr[3];
        auto& ev = events_[ev_va];
        if (ev.first) {
            if (ev.second) ev.first = false;
            return;
        }
        if (has_other_runnable_threads() && active_thread_idx_ < threads_.size()) {
            auto& cur = threads_[active_thread_idx_];
            cur.wait_kind = GuestThread::WaitKind::Event;
            cur.wait_obj = ev_va;
            cur.runnable = false;
            yield_requested_ = true;
        }
    };
    handlers_["coreinit::OSInitCond"]          = noop_void;
    handlers_["coreinit::OSInitCondEx"]        = noop_void;
    handlers_["coreinit::OSSignalCond"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        const uint32_t cond_va = ctx.gpr[3];
        for (auto& t : threads_) {
            if (t.wait_kind == GuestThread::WaitKind::Cond && t.wait_obj == cond_va) {
                const uint32_t m = t.wait_aux;
                t.wait_aux = 0;
                if (m) {
                    const uint32_t owner = mem.read32(m + 0x1C);
                    const int32_t cnt = static_cast<int32_t>(mem.read32(m + 0x20));
                    if (owner != 0 && owner != t.thread_va && cnt > 0) {
                        t.wait_kind = GuestThread::WaitKind::Mutex;
                        t.wait_obj = m;
                        continue;
                    }
                    mem.write32(m + 0x1C, t.thread_va);
                    mem.write32(m + 0x20, 1u);
                }
                t.wait_kind = GuestThread::WaitKind::None;
                t.runnable = true;
            }
        }
        yield_requested_ = true;
    };
    handlers_["coreinit::OSWaitCond"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        const uint32_t cond_va = ctx.gpr[3];
        const uint32_t m = ctx.gpr[4];
        if (has_other_runnable_threads() && active_thread_idx_ < threads_.size()) {
            // Release associated mutex while waiting on condition variable
            if (m && mem.read32(m + 0x1C) == active_thread_va_) {
                bool handed = false;
                for (auto& t : threads_) {
                    if (t.wait_kind == GuestThread::WaitKind::Mutex && t.wait_obj == m) {
                        t.wait_kind = GuestThread::WaitKind::None;
                        t.runnable = true;
                        mem.write32(m + 0x1C, t.thread_va);
                        mem.write32(m + 0x20, 1u);
                        handed = true;
                        break;
                    }
                }
                if (!handed) {
                    mem.write32(m + 0x1C, 0u);
                    mem.write32(m + 0x20, 0u);
                }
            }
            auto& cur = threads_[active_thread_idx_];
            cur.wait_kind = GuestThread::WaitKind::Cond;
            cur.wait_obj = cond_va;
            cur.wait_aux = m;
            cur.runnable = false;
            yield_requested_ = true;
        }
    };
    handlers_["coreinit::OSInitMessageQueue"]  = [this](PpcCpuState& ctx, GuestMemory&) {
        msg_queues_[ctx.gpr[3]].clear();
    };
    handlers_["coreinit::OSInitMessageQueueEx"] = handlers_["coreinit::OSInitMessageQueue"];
    handlers_["coreinit::OSSendMessage"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        const uint32_t q_va = ctx.gpr[3], msg_va = ctx.gpr[4];
        std::array<uint32_t, 4> m{};
        for (uint32_t i = 0; i < 4; ++i) m[i] = mem.read32(msg_va + i * 4);
        // Direct handoff if a thread is already blocked in OSReceiveMessage(q_va, ..., BLOCKING)
        for (auto& t : threads_) {
            if (t.wait_kind == GuestThread::WaitKind::MessageQueue && t.wait_obj == q_va) {
                if (t.wait_aux) {
                    for (uint32_t i = 0; i < 4; ++i) mem.write32(t.wait_aux + i * 4, m[i]);
                }
                t.ctx.gpr[3] = 1;
                t.wait_kind = GuestThread::WaitKind::None;
                t.runnable = true;
                yield_requested_ = true;
                ctx.gpr[3] = 1;
                return;
            }
        }
        msg_queues_[q_va].push_back(m);
        yield_requested_ = true;
        ctx.gpr[3] = 1;
    };
    handlers_["coreinit::OSReceiveMessage"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        const uint32_t q_va = ctx.gpr[3], msg_va = ctx.gpr[4], flags = ctx.gpr[5];
        auto& q = msg_queues_[q_va];
        if (!q.empty()) {
            const auto m = q.front();
            q.pop_front();
            if (msg_va) {
                for (uint32_t i = 0; i < 4; ++i) mem.write32(msg_va + i * 4, m[i]);
            }
            ctx.gpr[3] = 1;
            return;
        }
        // OS_MESSAGE_FLAGS_BLOCKING (bit 0): park this thread until OSSendMessage delivers a message!
        if ((flags & 1u) && has_other_runnable_threads() && active_thread_idx_ < threads_.size()) {
            auto& cur = threads_[active_thread_idx_];
            cur.wait_kind = GuestThread::WaitKind::MessageQueue;
            cur.wait_obj = q_va;
            cur.wait_aux = msg_va;
            cur.runnable = false;
            yield_requested_ = true;
        }
        ctx.gpr[3] = 0;
    };

    // Clocks, System Info, Hardware & Title ID
    handlers_["coreinit::OSGetTime"] = [this](PpcCpuState& ctx, GuestMemory&) {
        const auto ns = std::chrono::duration_cast<std::chrono::nanoseconds>(
                            std::chrono::steady_clock::now().time_since_epoch()).count();
        uint64_t ticks = static_cast<uint64_t>(ns) / 16ull;
        if (virtual_clock_) {
            ticks += diag_.gx2_swaps * 1035937ull; // +16.67ms per frame in headless dumpframe mode
        }
        ctx.gpr[3] = static_cast<uint32_t>(ticks >> 32);
        ctx.gpr[4] = static_cast<uint32_t>(ticks & 0xFFFFFFFFu);
    };
    handlers_["coreinit::OSGetSystemTime"] = handlers_["coreinit::OSGetTime"];
    handlers_["coreinit::OSGetTick"] = [this](PpcCpuState& ctx, GuestMemory&) {
        const auto ns = std::chrono::duration_cast<std::chrono::nanoseconds>(
                            std::chrono::steady_clock::now().time_since_epoch()).count();
        uint64_t ticks = static_cast<uint64_t>(ns) / 16ull;
        if (virtual_clock_) {
            ticks += diag_.gx2_swaps * 1035937ull;
        }
        ctx.gpr[3] = static_cast<uint32_t>(ticks & 0xFFFFFFFFu);
    };
    handlers_["coreinit::OSGetSystemTick"] = handlers_["coreinit::OSGetTick"];
    handlers_["coreinit::OSTicksToCalendarTime"] = [](PpcCpuState& ctx, GuestMemory& mem) {
        const uint32_t out_ptr = ctx.gpr[5]; // (r3,r4)=ticks, r5=OSCalendarTime*
        if (out_ptr != 0) {
            const std::time_t now = std::time(nullptr);
            std::tm tm_val{};
#if defined(_WIN32)
            gmtime_s(&tm_val, &now);
#else
            gmtime_r(&now, &tm_val);
#endif
            mem.write32(out_ptr + 0x00, static_cast<uint32_t>(tm_val.tm_sec));
            mem.write32(out_ptr + 0x04, static_cast<uint32_t>(tm_val.tm_min));
            mem.write32(out_ptr + 0x08, static_cast<uint32_t>(tm_val.tm_hour));
            mem.write32(out_ptr + 0x0C, static_cast<uint32_t>(tm_val.tm_mday));
            mem.write32(out_ptr + 0x10, static_cast<uint32_t>(tm_val.tm_mon));
            mem.write32(out_ptr + 0x14, static_cast<uint32_t>(tm_val.tm_year + 1900));
            mem.write32(out_ptr + 0x18, static_cast<uint32_t>(tm_val.tm_wday));
            mem.write32(out_ptr + 0x1C, static_cast<uint32_t>(tm_val.tm_yday));
            mem.write32(out_ptr + 0x20, 0);
            mem.write32(out_ptr + 0x24, 0);
        }
    };
    handlers_["coreinit::OSGetSystemInfo"] = [](PpcCpuState& ctx, GuestMemory& mem) {
        mem.write32(SYSTEM_INFO_VA + 0x00, 248625000u); // Bus clock 248.625 MHz
        mem.write32(SYSTEM_INFO_VA + 0x04, 1243125000u); // Core clock 1.243 GHz
        mem.write64(SYSTEM_INFO_VA + 0x08, 0);
        mem.write32(SYSTEM_INFO_VA + 0x10, 0x00000100u); // L2 size
        ctx.gpr[3] = SYSTEM_INFO_VA;
    };
    handlers_["coreinit::OSGetTitleID"] = [this](PpcCpuState& ctx, GuestMemory&) {
        const uint64_t tid = wua_ ? parse_hex_u64(wua_->metadata().title_id) : 0x0005000010000000ull;
        ctx.gpr[3] = static_cast<uint32_t>(tid >> 32);
        ctx.gpr[4] = static_cast<uint32_t>(tid & 0xFFFFFFFFu);
    };
    handlers_["coreinit::OSGetMemBound"] = [](PpcCpuState& ctx, GuestMemory& mem) {
        const uint32_t type = ctx.gpr[3];
        const uint32_t out_addr = ctx.gpr[4];
        const uint32_t out_size = ctx.gpr[5];
        if (type == 1) { // OS_MEM1
            if (out_addr) mem.write32(out_addr, 0xF4000000u);
            if (out_size) mem.write32(out_size, 32u * 1024u * 1024u);
        } else { // OS_MEM2
            if (out_addr) mem.write32(out_addr, GuestMemory::HEAP_BASE);
            if (out_size) mem.write32(out_size, 880u * 1024u * 1024u);
        }
        ctx.gpr[3] = 0;
    };
    handlers_["coreinit::bspGetHardwareVersion"] = [](PpcCpuState& ctx, GuestMemory& mem) {
        if (ctx.gpr[3]) mem.write32(ctx.gpr[3], 0x21100020u); // Retail Wii U Cafe Latte
        ctx.gpr[3] = 0;
    };
    handlers_["coreinit::OSReadRegister16"] = noop_zero;
    handlers_["coreinit::__OSReadRegister32Ex"] = noop_zero;
    handlers_["coreinit::__OSWriteRegister32Ex"] = noop_void;
    handlers_["coreinit::OSEnforceInorderIO"] = noop_void;
    handlers_["coreinit::OSDriver_Register"] = noop_zero;
    handlers_["coreinit::OSDriver_Deregister"] = noop_zero;

    // MCP & UC (System Config / Production Settings)
    handlers_["coreinit::MCP_Open"] = [](PpcCpuState& ctx, GuestMemory&) { ctx.gpr[3] = 1; };
    handlers_["coreinit::MCP_Close"] = noop_zero;
    handlers_["coreinit::MCP_GetSysProdSettings"] = [](PpcCpuState& ctx, GuestMemory& mem) {
        const uint32_t out_ptr = ctx.gpr[4];
        if (out_ptr) {
            if (uint8_t* p = mem.translate(out_ptr, 0x46)) std::memset(p, 0, 0x46);
            mem.write32(out_ptr + 0x00, 2); // product_area = USA
            mem.write32(out_ptr + 0x04, 2); // game_region = USA
            mem.write8(out_ptr + 0x2F, 1);  // eula_version
        }
        ctx.gpr[3] = 0;
    };
    handlers_["coreinit::MCP_GetOwnTitleInfo"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        const uint32_t out_ptr = ctx.gpr[4];
        if (out_ptr) {
            const uint64_t tid = wua_ ? parse_hex_u64(wua_->metadata().title_id) : 0x0005000010000000ull;
            mem.write64(out_ptr + 0x00, tid);
        }
        ctx.gpr[3] = 0;
    };
    handlers_["coreinit::UCOpen"] = [](PpcCpuState& ctx, GuestMemory&) { ctx.gpr[3] = 1; };
    handlers_["coreinit::UCClose"] = noop_zero;
    handlers_["coreinit::UCReadSysConfig"] = [](PpcCpuState& ctx, GuestMemory& mem) {
        // r3=handle, r4=count, r5=UCSysConfig* array (0x60 bytes each)
        const uint32_t count = ctx.gpr[4];
        const uint32_t arr = ctx.gpr[5];
        for (uint32_t i = 0; i < count && i < 64; ++i) {
            const uint32_t entry = arr + i * 0x54u;
            mem.write32(entry + 0x4C, 0); // error = OK
        }
        ctx.gpr[3] = 0;
    };

    // Memory & Heap APIs (real per-heap Cafe OS arena allocator for MEM1/MEM2/FG + user heaps)
    handlers_["coreinit::MEMAllocFromDefaultHeap"] = [this](PpcCpuState& ctx, GuestMemory&) {
        ctx.gpr[3] = heap_alloc(MEM2_HEAP_HANDLE, ctx.gpr[3], 16);
    };
    handlers_["coreinit::MEMAllocFromDefaultHeapEx"] = [this](PpcCpuState& ctx, GuestMemory&) {
        ctx.gpr[3] = heap_alloc(MEM2_HEAP_HANDLE, ctx.gpr[3], static_cast<int32_t>(ctx.gpr[4]));
    };
    handlers_["coreinit::MEMFreeToDefaultHeap"] = [this](PpcCpuState& ctx, GuestMemory&) {
        heap_free_any(ctx.gpr[3]);
    };
    handlers_["coreinit::MEMGetBaseHeapHandle"] = [this](PpcCpuState& ctx, GuestMemory&) {
        const uint32_t arena = ctx.gpr[3];
        if (auto it = base_heap_handles_.find(arena); it != base_heap_handles_.end()) {
            ctx.gpr[3] = it->second;
        } else if (arena == 0) {
            ctx.gpr[3] = MEM1_HEAP_HANDLE;
        } else if (arena == 1) {
            ctx.gpr[3] = MEM2_HEAP_HANDLE;
        } else {
            ctx.gpr[3] = FG_HEAP_HANDLE;
        }
    };
    handlers_["coreinit::MEMSetBaseHeapHandle"] = [this](PpcCpuState& ctx, GuestMemory&) {
        const uint32_t arena = ctx.gpr[3];
        const uint32_t prev = base_heap_handles_.contains(arena) ? base_heap_handles_[arena]
                              : (arena == 0 ? MEM1_HEAP_HANDLE : (arena == 1 ? MEM2_HEAP_HANDLE : FG_HEAP_HANDLE));
        if (ctx.gpr[4]) base_heap_handles_[arena] = ctx.gpr[4];
        ctx.gpr[3] = prev;
    };
    handlers_["coreinit::MEMCreateExpHeapEx"] = [this](PpcCpuState& ctx, GuestMemory&) {
        const uint32_t start = ctx.gpr[3], size = ctx.gpr[4];
        if (start && size > 0x60) {
            heaps_[start] = GuestHeap{start + 0x60u, start + size, start + 0x60u, start + size, {}, {}, {}, {}};
        }
        ctx.gpr[3] = start;
    };
    handlers_["coreinit::MEMCreateFrmHeapEx"] = handlers_["coreinit::MEMCreateExpHeapEx"];
    handlers_["coreinit::MEMCreateUnitHeapEx"] = handlers_["coreinit::MEMCreateExpHeapEx"];
    handlers_["coreinit::MEMInitBlockHeap"] = [this](PpcCpuState& ctx, GuestMemory&) {
        const uint32_t heap = ctx.gpr[3], start = ctx.gpr[4], end = ctx.gpr[5];
        if (heap && end > start) {
            heaps_[heap] = GuestHeap{start, end, start, end, {}, {}, {}, {}};
        }
        ctx.gpr[3] = heap;
    };
    handlers_["coreinit::MEMDestroyExpHeap"] = [this](PpcCpuState& ctx, GuestMemory&) {
        heaps_.erase(ctx.gpr[3]);
        ctx.gpr[3] = 0;
    };
    handlers_["coreinit::MEMDestroyFrmHeap"]   = handlers_["coreinit::MEMDestroyExpHeap"];
    handlers_["coreinit::MEMDestroyBlockHeap"] = handlers_["coreinit::MEMDestroyExpHeap"];
    handlers_["coreinit::MEMAllocFromExpHeapEx"] = [this](PpcCpuState& ctx, GuestMemory&) {
        ctx.gpr[3] = heap_alloc(ctx.gpr[3], ctx.gpr[4], static_cast<int32_t>(ctx.gpr[5]));
    };
    handlers_["coreinit::MEMAllocFromFrmHeapEx"]   = handlers_["coreinit::MEMAllocFromExpHeapEx"];
    handlers_["coreinit::MEMAllocFromBlockHeapEx"] = handlers_["coreinit::MEMAllocFromExpHeapEx"];
    handlers_["coreinit::MEMAllocFromUnitHeap"]    = [this](PpcCpuState& ctx, GuestMemory&) {
        ctx.gpr[3] = heap_alloc(ctx.gpr[3], 256, 16);
    };
    handlers_["coreinit::MEMFreeToExpHeap"] = [this](PpcCpuState& ctx, GuestMemory&) {
        heap_free(ctx.gpr[3], ctx.gpr[4]);
    };
    handlers_["coreinit::MEMFreeToFrmHeap"] = [this](PpcCpuState& ctx, GuestMemory&) {
        auto& h = get_or_init_heap(ctx.gpr[3]);
        const uint32_t mode = ctx.gpr[4];
        if (mode & 1u) {
            h.bot = h.start;
            h.free_blocks.clear();
            h.free_by_size.clear();
            h.alloc_sizes.clear();
        }
        if (mode & 2u) h.top = h.end;
    };
    handlers_["coreinit::MEMFreeToBlockHeap"] = [this](PpcCpuState& ctx, GuestMemory&) {
        heap_free(ctx.gpr[3], ctx.gpr[4]);
    };
    handlers_["coreinit::MEMFreeToUnitHeap"] = [this](PpcCpuState& ctx, GuestMemory&) {
        heap_free(ctx.gpr[3], ctx.gpr[4]);
    };
    handlers_["coreinit::MEMRecordStateForFrmHeap"] = [this](PpcCpuState& ctx, GuestMemory&) {
        auto& h = get_or_init_heap(ctx.gpr[3]);
        h.states[ctx.gpr[4]] = {h.bot, h.top};
        ctx.gpr[3] = 1;
    };
    handlers_["coreinit::MEMFreeByStateToFrmHeap"] = [this](PpcCpuState& ctx, GuestMemory&) {
        auto& h = get_or_init_heap(ctx.gpr[3]);
        if (auto it = h.states.find(ctx.gpr[4]); it != h.states.end()) {
            h.bot = it->second.first;
            h.top = it->second.second;
            ctx.gpr[3] = 1;
        } else {
            ctx.gpr[3] = 0;
        }
    };
    handlers_["coreinit::MEMAdjustFrmHeap"] = [this](PpcCpuState& ctx, GuestMemory&) {
        const uint32_t handle = ctx.gpr[3];
        auto& h = get_or_init_heap(handle);
        h.end = h.bot;
        h.top = h.bot;
        ctx.gpr[3] = (h.bot >= handle) ? (h.bot - handle) : (h.bot - h.start);
    };
    handlers_["coreinit::MEMAdjustExpHeap"] = [this](PpcCpuState& ctx, GuestMemory&) {
        const uint32_t handle = ctx.gpr[3];
        auto& h = get_or_init_heap(handle);
        // Reclaim any trailing free blocks right at h.bot before computing adjusted heap size
        while (!h.free_blocks.empty()) {
            auto last = std::prev(h.free_blocks.end());
            if (last->first + last->second == h.bot) {
                h.bot = last->first;
                h.free_by_size.erase({last->second, last->first});
                h.free_blocks.erase(last);
            } else {
                break;
            }
        }
        const uint32_t new_end = std::max(h.bot, h.start);
        h.end = new_end;
        h.top = new_end;
        ctx.gpr[3] = (new_end >= handle) ? (new_end - handle) : (new_end - h.start);
    };
    handlers_["coreinit::MEMGetAllocatableSizeForExpHeapEx"] = [this](PpcCpuState& ctx, GuestMemory&) {
        const uint32_t align = ctx.gpr[4] ? static_cast<uint32_t>(std::abs(static_cast<int32_t>(ctx.gpr[4]))) : 16u;
        ctx.gpr[3] = heap_allocatable(ctx.gpr[3], align);
    };
    handlers_["coreinit::MEMGetTotalFreeSizeForExpHeap"] = [this](PpcCpuState& ctx, GuestMemory&) {
        ctx.gpr[3] = heap_allocatable(ctx.gpr[3], 16);
    };
    handlers_["coreinit::MEMGetAllocatableSizeForFrmHeapEx"]   = handlers_["coreinit::MEMGetAllocatableSizeForExpHeapEx"];
    handlers_["coreinit::MEMGetAllocatableSizeForBlockHeapEx"] = handlers_["coreinit::MEMGetAllocatableSizeForExpHeapEx"];
    handlers_["coreinit::MEMGetTotalFreeSizeForBlockHeap"]     = handlers_["coreinit::MEMGetTotalFreeSizeForExpHeap"];
    handlers_["coreinit::MEMGetSizeForMBlockExpHeap"] = [this](PpcCpuState& ctx, GuestMemory&) {
        ctx.gpr[3] = heap_block_size_any(ctx.gpr[3]);
    };
    handlers_["coreinit::MEMResizeForMBlockExpHeap"] = [this](PpcCpuState& ctx, GuestMemory&) {
        ctx.gpr[3] = heap_resize(ctx.gpr[3], ctx.gpr[4], ctx.gpr[5]);
    };
    handlers_["coreinit::MEMSetGroupIDForExpHeap"]             = noop_zero;
    handlers_["coreinit::MEMGetGroupIDForExpHeap"]             = noop_zero;
    handlers_["coreinit::MEMCheckExpHeap"]                     = noop_one;
    handlers_["coreinit::MEMCheckForMBlockExpHeap"]            = noop_one;
    handlers_["coreinit::OSAllocFromSystem"] = [this](PpcCpuState& ctx, GuestMemory&) {
        ctx.gpr[3] = heap_alloc(MEM2_HEAP_HANDLE, ctx.gpr[3], ctx.gpr[4] ? static_cast<int32_t>(ctx.gpr[4]) : 16);
    };
    handlers_["coreinit::OSFreeToSystem"] = [this](PpcCpuState& ctx, GuestMemory&) {
        heap_free_any(ctx.gpr[3]);
    };
    handlers_["coreinit::MEMInitAllocatorForExpHeap"] = [](PpcCpuState& ctx, GuestMemory& mem) {
        const uint32_t alloc_va = ctx.gpr[3], heap_va = ctx.gpr[4], align = ctx.gpr[5];
        if (alloc_va) {
            mem.write32(alloc_va + 0, 0);
            mem.write32(alloc_va + 4, heap_va);
            mem.write32(alloc_va + 8, align ? align : 16u);
            mem.write32(alloc_va + 12, 0);
        }
    };
    handlers_["coreinit::MEMAllocFromAllocator"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        const uint32_t alloc_va = ctx.gpr[3], size = ctx.gpr[4];
        const uint32_t heap_va = alloc_va ? mem.read32(alloc_va + 4) : MEM2_HEAP_HANDLE;
        const int32_t align = alloc_va ? static_cast<int32_t>(mem.read32(alloc_va + 8)) : 16;
        ctx.gpr[3] = heap_alloc(heap_va ? heap_va : MEM2_HEAP_HANDLE, size, align ? align : 16);
    };
    handlers_["coreinit::MEMFreeToAllocator"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        const uint32_t alloc_va = ctx.gpr[3], ptr = ctx.gpr[4];
        const uint32_t heap_va = alloc_va ? mem.read32(alloc_va + 4) : MEM2_HEAP_HANDLE;
        heap_free(heap_va ? heap_va : MEM2_HEAP_HANDLE, ptr);
    };
    // Locked Cache DMA (used by Mario Kart 8 / Nintendo physics & audio DSP)
    handlers_["coreinit::LCAlloc"] = [this](PpcCpuState& ctx, GuestMemory&) {
        ctx.gpr[3] = heap_alloc(MEM2_HEAP_HANDLE, ctx.gpr[3] ? ctx.gpr[3] : 0x4000u, 64);
    };
    handlers_["coreinit::LCDealloc"] = [this](PpcCpuState& ctx, GuestMemory&) {
        heap_free(MEM2_HEAP_HANDLE, ctx.gpr[3]);
    };
    handlers_["coreinit::LCEnableDMA"]  = noop_one;
    handlers_["coreinit::LCDisableDMA"] = noop_void;
    handlers_["coreinit::LCIsDMAEnabled"] = noop_one;
    handlers_["coreinit::LCGetUnallocated"] = [](PpcCpuState& ctx, GuestMemory&) { ctx.gpr[3] = 0x4000u; };
    handlers_["coreinit::LCWaitDMAQueue"] = noop_void;
    handlers_["coreinit::LCLoadDMABlocks"] = [](PpcCpuState& ctx, GuestMemory& mem) {
        const uint32_t dst = ctx.gpr[3], src = ctx.gpr[4], blocks = ctx.gpr[5];
        const uint32_t bytes = (blocks == 0 ? 128u : blocks) * 32u;
        if (const uint8_t* sp = mem.translate(src, bytes)) {
            if (uint8_t* dp = mem.translate(dst, bytes)) std::memcpy(dp, sp, bytes);
        }
        ctx.gpr[3] = 0;
    };
    handlers_["coreinit::LCStoreDMABlocks"] = handlers_["coreinit::LCLoadDMABlocks"];
    // Shared System Data (e.g. Wii U standard font buffer required by Mario Kart 8 & Nintendo UI)
    handlers_["coreinit::OSGetSharedData"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        const uint32_t out_ptr_va = ctx.gpr[5];
        const uint32_t out_sz_va  = ctx.gpr[6];
        constexpr uint32_t SHARED_SZ = 0x40000u; // 256 KiB placeholder buffer
        const uint32_t buf = heap_alloc(FG_HEAP_HANDLE, SHARED_SZ, 64);
        if (buf) {
            if (uint8_t* p = mem.translate(buf, SHARED_SZ)) std::memset(p, 0, SHARED_SZ);
        }
        if (out_ptr_va) mem.write32(out_ptr_va, buf);
        if (out_sz_va)  mem.write32(out_sz_va, buf ? SHARED_SZ : 0u);
        ctx.gpr[3] = buf ? 1u : 0u;
    };
    handlers_["coreinit::OSWaitEventWithTimeout"] = [this](PpcCpuState& ctx, GuestMemory&) {
        const uint32_t ev_va = ctx.gpr[3];
        auto it = events_.find(ev_va);
        if (it != events_.end() && it->second.first) {
            if (it->second.second) it->second.first = false;
            ctx.gpr[3] = 1;
            return;
        }
        yield_requested_ = true;
        ctx.gpr[3] = 0; // timed out cleanly without deadlocking
    };
    handlers_["coreinit::OSInitRendezvous"] = [](PpcCpuState& ctx, GuestMemory& mem) {
        const uint32_t rv = ctx.gpr[3];
        if (rv) {
            mem.write32(rv + 0x0, 0u);
            mem.write32(rv + 0x4, 0u);
            mem.write32(rv + 0x8, 0u);
            mem.write32(rv + 0xC, 0u);
        }
    };
    auto wait_rendezvous_fn = [this](PpcCpuState& ctx, GuestMemory& mem) {
        const uint32_t rv = ctx.gpr[3];
        const uint32_t need = ctx.gpr[4] & 7u;
        if (!rv || need == 0u) { ctx.gpr[3] = 1; return; }
        const uint32_t cid = (active_thread_idx_ < threads_.size()) ? threads_[active_thread_idx_].core_id : 1u;
        if (cid < 3u) mem.write32(rv + cid * 4u, 1u);
        uint32_t arrived = 0u;
        for (uint32_t c = 0; c < 3u; ++c) {
            if (mem.read32(rv + c * 4u) != 0u) arrived |= (1u << c);
        }
        // Wake any other threads waiting on this rendezvous whose core mask is now satisfied.
        for (auto& t : threads_) {
            if (t.wait_kind == GuestThread::WaitKind::Rendezvous && t.wait_obj == rv &&
                (arrived & t.wait_aux) == t.wait_aux) {
                t.wait_kind = GuestThread::WaitKind::None;
                t.runnable = true;
                t.ctx.gpr[3] = 1u;
            }
        }
        if ((arrived & need) == need) {
            ctx.gpr[3] = 1u;
            return;
        }
        if (has_other_runnable_threads() && active_thread_idx_ < threads_.size()) {
            auto& cur = threads_[active_thread_idx_];
            cur.wait_kind = GuestThread::WaitKind::Rendezvous;
            cur.wait_obj = rv;
            cur.wait_aux = need;
            cur.runnable = false;
            yield_requested_ = true;
            ctx.gpr[3] = 1u;
            return;
        }
        ctx.gpr[3] = 1u;
    };
    handlers_["coreinit::OSWaitRendezvous"] = wait_rendezvous_fn;
    handlers_["coreinit::OSWaitRendezvousWithTimeout"] = wait_rendezvous_fn;
    handlers_["coreinit::OSGetSecurityLevel"] = noop_zero;
    handlers_["coreinit::OSGetScreenCapturePermission"] = noop_one;
    handlers_["coreinit::OSSetScreenCapturePermission"] = noop_one;
    handlers_["coreinit::FSGetVolumeState"] = noop_one; // FS_VOLSTATE_READY = 1
    handlers_["coreinit::FSGetCwd"] = [](PpcCpuState& ctx, GuestMemory& mem) {
        const uint32_t buf = ctx.gpr[5], sz = ctx.gpr[6];
        if (buf && sz >= 2) {
            mem.write8(buf, '/');
            mem.write8(buf + 1, 0);
        }
        ctx.gpr[3] = 0;
    };
    handlers_["coreinit::DCFlushRange"] = noop_void;
    handlers_["coreinit::DCFlushRangeNoSync"] = noop_void;
    handlers_["coreinit::DCInvalidateRange"] = noop_void;
    handlers_["coreinit::DCStoreRange"] = noop_void;
    handlers_["coreinit::DCStoreRangeNoSync"] = noop_void;
    handlers_["coreinit::ICInvalidateRange"] = noop_void;
    handlers_["coreinit::OSMemoryBarrier"] = noop_void;

    // Dynamic loading (OSDynLoad) with live HLE trampoline registration
    handlers_["coreinit::OSDynLoad_SetAllocator"] = [this](PpcCpuState& ctx, GuestMemory&) {
        dynload_alloc_fn_ = ctx.gpr[3];
        dynload_free_fn_ = ctx.gpr[4];
        ctx.gpr[3] = 0;
    };
    handlers_["coreinit::OSDynLoad_GetAllocator"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        if (ctx.gpr[3]) mem.write32(ctx.gpr[3], dynload_alloc_fn_);
        if (ctx.gpr[4]) mem.write32(ctx.gpr[4], dynload_free_fn_);
        ctx.gpr[3] = 0;
    };
    handlers_["coreinit::OSDynLoad_SetTLSAllocator"] = [this](PpcCpuState& ctx, GuestMemory&) {
        dynload_tls_alloc_fn_ = ctx.gpr[3];
        dynload_tls_free_fn_ = ctx.gpr[4];
        ctx.gpr[3] = 0;
    };
    handlers_["coreinit::OSDynLoad_GetTLSAllocator"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        if (ctx.gpr[3]) mem.write32(ctx.gpr[3], dynload_tls_alloc_fn_);
        if (ctx.gpr[4]) mem.write32(ctx.gpr[4], dynload_tls_free_fn_);
        ctx.gpr[3] = 0;
    };
    handlers_["coreinit::OSDynLoad_Acquire"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        const std::string raw_mod = mem.read_cstring(ctx.gpr[3], 128);
        if (raw_mod.empty()) {
            char eb[160];
            std::snprintf(eb, sizeof(eb), "OSDynLoad_Acquire empty name! r3=0x%08X r4=0x%08X LR=0x%08X", ctx.gpr[3], ctx.gpr[4], ctx.lr);
            Logger::warn("OSDynLoad", eb);
        }
        const std::string mod = strip_rpl_suffix(raw_mod);
        if (auto existing = dynload_handle_by_name_.find(mod); existing != dynload_handle_by_name_.end()) {
            if (ctx.gpr[4]) mem.write32(ctx.gpr[4], existing->second);
            ctx.gpr[3] = 0;
            return;
        }
        const uint32_t handle = next_dynload_handle_++;
        dynload_handles_[handle] = mod;
        dynload_handle_by_name_[mod] = handle;

        RplExportMap rpl_exports;
        bool loaded_real_rpl = false;
        if (rpl_loader_ && rpl_loader_(mod, rpl_exports)) {
            loaded_real_rpl = true;
            dynload_rpl_exports_[handle] = std::move(rpl_exports);
        }

        if (ctx.gpr[4]) mem.write32(ctx.gpr[4], handle);
        Logger::info("OSDynLoad", std::string(loaded_real_rpl ? "Loaded real RPL '" : "Acquired module '") +
                                  mod + "' -> handle=0x" + [&] {
            char b[16]; std::snprintf(b, sizeof(b), "%08X", handle); return std::string(b);
        }() + (loaded_real_rpl ? (" (" + std::to_string(dynload_rpl_exports_[handle].size()) + " exports)") : ""));
        ctx.gpr[3] = 0;
    };
    handlers_["coreinit::OSDynLoad_FindExport"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        const uint32_t handle = ctx.gpr[3];
        const uint32_t is_data = ctx.gpr[4];
        const std::string sym = mem.read_cstring(ctx.gpr[5], 128);
        const uint32_t out_ptr = ctx.gpr[6];
        std::string mod = "dynload";
        if (auto it = dynload_handles_.find(handle); it != dynload_handles_.end()) {
            mod = it->second;
        }
        // Check real loaded game RPL exports first (e.g. Unity's mscorlib_dll.rpl, UnityEngine_dll.rpl!)
        if (auto rit = dynload_rpl_exports_.find(handle); rit != dynload_rpl_exports_.end()) {
            if (auto eit = rit->second.find(sym); eit != rit->second.end()) {
                if (out_ptr) mem.write32(out_ptr, eit->second.first);
                ctx.gpr[3] = 0;
                return;
            }
            if (out_ptr) mem.write32(out_ptr, 0);
            ctx.gpr[3] = static_cast<uint32_t>(-1);
            return;
        }
        if (is_data) {
            const uint32_t data_va = mem.alloc_heap(64, 16);
            if (out_ptr) mem.write32(out_ptr, data_va);
            ctx.gpr[3] = 0;
            return;
        }
        if (dynload_registrar_) {
            const uint32_t tramp_va = dynload_registrar_(mod, sym);
            if (out_ptr) mem.write32(out_ptr, tramp_va);
            ctx.gpr[3] = 0;
            return;
        }
        if (out_ptr) mem.write32(out_ptr, 0);
        ctx.gpr[3] = static_cast<uint32_t>(-1);
    };
    handlers_["coreinit::OSDynLoad_Release"] = noop_void;

    // Filesystem HLE backed directly by the mounted .wua ZArchive
    handlers_["coreinit::FSInit"] = noop_zero;
    handlers_["coreinit::FSShutdown"] = noop_void;
    handlers_["coreinit::FSAddClient"] = noop_zero;
    handlers_["coreinit::FSAddClientEx"] = noop_zero;
    handlers_["coreinit::FSDelClient"] = noop_zero;
    handlers_["coreinit::FSInitCmdBlock"] = noop_zero;
    handlers_["coreinit::FSSetStateChangeNotification"] = noop_void;

    handlers_["coreinit::FSOpenFile"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        const std::string raw_path = mem.read_cstring(ctx.gpr[5]);
        const std::string mode = ctx.gpr[6] ? mem.read_cstring(ctx.gpr[6]) : "r";
        const uint32_t out_handle_ptr = ctx.gpr[7];
        std::string virt;
        OpenFileHandle h;
        const std::string host_save = resolve_host_save_path(raw_path, -1);
        if (!host_save.empty()) {
            if (!open_host_save_handle(host_save, mode, h)) {
                ctx.gpr[3] = static_cast<uint32_t>(-6); // FS_STATUS_NOT_FOUND
                return;
            }
            const uint32_t fd = next_fd_++;
            const size_t fsize = h.total_size;
            open_files_[fd] = std::move(h);
            if (out_handle_ptr) mem.write32(out_handle_ptr, fd);
            Logger::info("SAVE", "FSOpenFile '" + raw_path + "' (mode=" + mode + ", " +
                                 std::to_string(fsize) + " bytes) -> fd=" + std::to_string(fd));
            ctx.gpr[3] = 0;
            return;
        }
        if (!open_virtual_handle(raw_path, h, &virt)) {
            ctx.gpr[3] = static_cast<uint32_t>(-6); // FS_STATUS_NOT_FOUND
            return;
        }
        const uint32_t fd = next_fd_++;
        const size_t fsize = h.total_size;
        open_files_[fd] = std::move(h);
        if (out_handle_ptr) mem.write32(out_handle_ptr, fd);
        if (fd <= 40 || (fd % 20 == 0)) {
            Logger::info("FS", "Opened '" + virt + "' (" + std::to_string(fsize) + " bytes) -> fd=" + std::to_string(fd));
        }
        ctx.gpr[3] = 0;
    };

    handlers_["coreinit::FSGetStat"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        const std::string raw_path = mem.read_cstring(ctx.gpr[5]);
        const uint32_t stat_ptr = ctx.gpr[6];
        const std::string host_save = resolve_host_save_path(raw_path, -1);
        if (!host_save.empty()) {
            namespace fs = std::filesystem;
            std::error_code ec;
            if (fs::is_directory(host_save, ec)) {
                if (stat_ptr) {
                    mem.write32(stat_ptr + 0x00, 0x80000000u); // FS_STAT_DIRECTORY
                    mem.write32(stat_ptr + 0x10, 0u);
                }
                ctx.gpr[3] = 0;
                return;
            }
            if (fs::is_regular_file(host_save, ec)) {
                const auto fsz = fs::file_size(host_save, ec);
                if (stat_ptr) {
                    mem.write32(stat_ptr + 0x00, 0u);
                    mem.write32(stat_ptr + 0x10, static_cast<uint32_t>(fsz));
                }
                ctx.gpr[3] = 0;
                return;
            }
            ctx.gpr[3] = static_cast<uint32_t>(-6);
            return;
        }
        const int64_t fsz = stat_virtual_file_size(raw_path);
        if (fsz < 0) { ctx.gpr[3] = static_cast<uint32_t>(-6); return; }
        if (stat_ptr) {
            mem.write32(stat_ptr + 0x00, 0); // flags (file)
            mem.write32(stat_ptr + 0x10, static_cast<uint32_t>(fsz));
        }
        ctx.gpr[3] = 0;
    };

    handlers_["coreinit::FSGetStatFile"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        const uint32_t fd = ctx.gpr[5];
        const uint32_t stat_ptr = ctx.gpr[6];
        auto it = open_files_.find(fd);
        if (it == open_files_.end() || !it->second.valid()) { ctx.gpr[3] = static_cast<uint32_t>(-1); return; }
        if (stat_ptr) {
            mem.write32(stat_ptr + 0x00, 0);
            mem.write32(stat_ptr + 0x10, static_cast<uint32_t>(it->second.total_size));
        }
        ctx.gpr[3] = 0;
    };

    handlers_["coreinit::FSReadFile"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        const uint32_t dst_buf = ctx.gpr[5];
        const uint32_t elem_size = ctx.gpr[6];
        const uint32_t count = ctx.gpr[7];
        const uint32_t fd = ctx.gpr[8];

        auto it = open_files_.find(fd);
        if (it == open_files_.end() || !it->second.valid() || elem_size == 0) {
            ctx.gpr[3] = static_cast<uint32_t>(-1);
            return;
        }
        auto& f = it->second;
        const size_t avail = (f.cursor < f.total_size) ? (f.total_size - f.cursor) : 0;
        const size_t elems_to_read = std::min<size_t>(count, avail / elem_size);
        const size_t bytes_to_read = elems_to_read * elem_size;
        if (bytes_to_read > 0) {
            if (uint8_t* dp = mem.translate(dst_buf, bytes_to_read)) {
                const size_t got = read_from_handle(f, f.cursor, bytes_to_read, dp);
                f.cursor += got;
                diag_.fs_reads++;
                ctx.gpr[3] = static_cast<uint32_t>(got / elem_size);
                return;
            }
        }
        ctx.gpr[3] = static_cast<uint32_t>(elems_to_read);
    };

    handlers_["coreinit::FSReadFileWithPos"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        // FSReadFileWithPos(client, block, buf, size, count, pos, fd, unk1, flags)
        const uint32_t dst_buf = ctx.gpr[5], elem_size = ctx.gpr[6], count = ctx.gpr[7];
        const uint32_t pos = ctx.gpr[8], fd = ctx.gpr[9];
        auto it = open_files_.find(fd);
        if (it == open_files_.end() || !it->second.valid() || elem_size == 0) {
            ctx.gpr[3] = static_cast<uint32_t>(-1);
            return;
        }
        auto& f = it->second;
        const size_t start = std::min<size_t>(pos, f.total_size);
        const size_t avail = f.total_size - start;
        const size_t elems = std::min<size_t>(count, avail / elem_size);
        const size_t bytes = elems * elem_size;
        if (bytes > 0) {
            if (uint8_t* dp = mem.translate(dst_buf, bytes)) {
                const size_t got = read_from_handle(f, start, bytes, dp);
                diag_.fs_reads++;
                ctx.gpr[3] = static_cast<uint32_t>(got / elem_size);
                return;
            }
        }
        ctx.gpr[3] = static_cast<uint32_t>(elems);
    };

    handlers_["coreinit::FSSetPosFile"] = [this](PpcCpuState& ctx, GuestMemory&) {
        auto it = open_files_.find(ctx.gpr[5]);
        if (it == open_files_.end() || !it->second.valid()) { ctx.gpr[3] = static_cast<uint32_t>(-1); return; }
        it->second.cursor = std::min<size_t>(ctx.gpr[6], it->second.total_size);
        ctx.gpr[3] = 0;
    };

    handlers_["coreinit::FSGetPosFile"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        auto it = open_files_.find(ctx.gpr[5]);
        if (it == open_files_.end() || !it->second.valid()) { ctx.gpr[3] = static_cast<uint32_t>(-1); return; }
        if (ctx.gpr[6]) mem.write32(ctx.gpr[6], static_cast<uint32_t>(it->second.cursor));
        ctx.gpr[3] = 0;
    };

    handlers_["coreinit::FSIsEof"] = [this](PpcCpuState& ctx, GuestMemory&) {
        auto it = open_files_.find(ctx.gpr[5]);
        if (it == open_files_.end() || !it->second.valid()) { ctx.gpr[3] = static_cast<uint32_t>(-1); return; }
        ctx.gpr[3] = (it->second.cursor >= it->second.total_size) ? static_cast<uint32_t>(-5) : 0u;
    };
    handlers_["coreinit::FSSetCmdPriority"] = noop_zero;
    handlers_["coreinit::FSGetLastErrorCodeForViewer"] = noop_zero;
    handlers_["coreinit::FSGetLastError"] = noop_zero;
    handlers_["coreinit::OSInitThreadQueue"] = noop_void;
    handlers_["coreinit::OSCreateAlarm"] = noop_void;
    handlers_["coreinit::OSSetAlarm"] = noop_one;
    handlers_["coreinit::OSSetAlarmUserData"] = noop_void;
    handlers_["coreinit::OSGetAlarmUserData"] = noop_zero;
    handlers_["coreinit::OSSetPeriodicAlarm"] = noop_one;
    handlers_["coreinit::OSCancelAlarm"] = noop_void;
    handlers_["coreinit::OSCancelAlarms"] = noop_void;
    handlers_["coreinit::OSCoherencyBarrier"] = noop_void;
    handlers_["coreinit::OSSavesDone_ReadyToRelease"] = noop_void;
    handlers_["coreinit::OSEnableForegroundExit"] = noop_void;
    handlers_["coreinit::OSWriteRegister16"] = noop_void;

    handlers_["coreinit::FSCloseFile"] = [this](PpcCpuState& ctx, GuestMemory&) {
        auto it = open_files_.find(ctx.gpr[5]);
        if (it != open_files_.end()) {
            if (it->second.is_host_save && it->second.writable) {
                flush_host_save_handle(it->second);
            }
            open_files_.erase(it);
        }
        ctx.gpr[3] = 0;
    };
    handlers_["coreinit::FSWriteFile"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        // FSWriteFile(client, block, buf, size, count, fd, unk1, flags)
        const uint32_t src_buf = ctx.gpr[5], elem_size = ctx.gpr[6], count = ctx.gpr[7], fd = ctx.gpr[8];
        auto it = open_files_.find(fd);
        if (it == open_files_.end() || !it->second.valid() || elem_size == 0) {
            ctx.gpr[3] = count;
            return;
        }
        auto& f = it->second;
        const size_t bytes = static_cast<size_t>(elem_size) * static_cast<size_t>(count);
        if (f.is_host_save && bytes > 0) {
            if (const uint8_t* sp = mem.translate(src_buf, bytes)) {
                const size_t wrote = write_to_handle(f, f.cursor, sp, bytes);
                f.cursor += wrote;
                ctx.gpr[3] = static_cast<uint32_t>(wrote / elem_size);
                return;
            }
        }
        ctx.gpr[3] = count;
    };
    handlers_["coreinit::FSWriteFileWithPos"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        // FSWriteFileWithPos(client, block, buf, size, count, pos, fd, unk1, flags)
        const uint32_t src_buf = ctx.gpr[5], elem_size = ctx.gpr[6], count = ctx.gpr[7];
        const uint32_t pos = ctx.gpr[8], fd = ctx.gpr[9];
        auto it = open_files_.find(fd);
        if (it == open_files_.end() || !it->second.valid() || elem_size == 0) {
            ctx.gpr[3] = count;
            return;
        }
        auto& f = it->second;
        const size_t bytes = static_cast<size_t>(elem_size) * static_cast<size_t>(count);
        if (f.is_host_save && bytes > 0) {
            if (const uint8_t* sp = mem.translate(src_buf, bytes)) {
                const size_t wrote = write_to_handle(f, pos, sp, bytes);
                ctx.gpr[3] = static_cast<uint32_t>(wrote / elem_size);
                return;
            }
        }
        ctx.gpr[3] = count;
    };
    handlers_["coreinit::FSTruncateFile"] = [this](PpcCpuState& ctx, GuestMemory&) {
        auto it = open_files_.find(ctx.gpr[5]);
        if (it != open_files_.end() && it->second.is_host_save) {
            it->second.save_buf.resize(it->second.cursor, 0u);
            it->second.total_size = it->second.save_buf.size();
            flush_host_save_handle(it->second);
        }
        ctx.gpr[3] = 0;
    };
    handlers_["coreinit::FSFlushFile"] = [this](PpcCpuState& ctx, GuestMemory&) {
        auto it = open_files_.find(ctx.gpr[5]);
        if (it != open_files_.end() && it->second.is_host_save) {
            flush_host_save_handle(it->second);
        }
        ctx.gpr[3] = 0;
    };
    handlers_["coreinit::FSFlushQuota"] = noop_zero;
    handlers_["coreinit::FSMakeDir"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        const std::string raw_path = mem.read_cstring(ctx.gpr[5]);
        const std::string host_save = resolve_host_save_path(raw_path, -1);
        if (!host_save.empty()) {
            std::error_code ec;
            std::filesystem::create_directories(host_save, ec);
        }
        ctx.gpr[3] = 0;
    };
    handlers_["coreinit::FSRemove"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        const std::string raw_path = mem.read_cstring(ctx.gpr[5]);
        const std::string host_save = resolve_host_save_path(raw_path, -1);
        if (!host_save.empty()) {
            std::error_code ec;
            std::filesystem::remove_all(host_save, ec);
        }
        ctx.gpr[3] = 0;
    };
    handlers_["coreinit::FSOpenDir"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        const std::string raw_path = mem.read_cstring(ctx.gpr[5]);
        const uint32_t out_handle_ptr = ctx.gpr[6];
        const std::string host_save = resolve_host_save_path(raw_path, -1);
        if (!host_save.empty()) {
            namespace fs = std::filesystem;
            std::error_code ec;
            if (!fs::is_directory(host_save, ec)) {
                ctx.gpr[3] = static_cast<uint32_t>(-6);
                return;
            }
            OpenDirHandle dh;
            for (const auto& entry : fs::directory_iterator(host_save, ec)) {
                OpenDirHandle::Entry e;
                e.name = entry.path().filename().string();
                e.is_dir = entry.is_directory(ec);
                e.size = e.is_dir ? 0u : static_cast<uint32_t>(entry.file_size(ec));
                dh.entries.push_back(std::move(e));
            }
            const uint32_t fd = next_fd_++;
            open_dirs_[fd] = std::move(dh);
            if (out_handle_ptr) mem.write32(out_handle_ptr, fd);
            ctx.gpr[3] = 0;
            return;
        }
        ctx.gpr[3] = static_cast<uint32_t>(-6); // FS_STATUS_NOT_FOUND
    };
    handlers_["coreinit::FSReadDir"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        const uint32_t fd = ctx.gpr[5];
        const uint32_t out_entry_ptr = ctx.gpr[6];
        auto it = open_dirs_.find(fd);
        if (it == open_dirs_.end() || it->second.index >= it->second.entries.size()) {
            ctx.gpr[3] = static_cast<uint32_t>(-5); // FS_STATUS_END
            return;
        }
        const auto& e = it->second.entries[it->second.index++];
        if (out_entry_ptr) {
            // FSDirectoryEntry: FSStat (0x64 bytes) followed by char name[256]
            if (uint8_t* p = mem.translate(out_entry_ptr, 0x64u + 256u)) {
                std::memset(p, 0, 0x64u + 256u);
            }
            mem.write32(out_entry_ptr + 0x00, e.is_dir ? 0x80000000u : 0u);
            mem.write32(out_entry_ptr + 0x10, e.size);
            const size_t n = std::min<size_t>(e.name.size(), 255u);
            for (size_t i = 0; i < n; ++i) {
                mem.write8(out_entry_ptr + 0x64u + static_cast<uint32_t>(i), static_cast<uint8_t>(e.name[i]));
            }
            mem.write8(out_entry_ptr + 0x64u + static_cast<uint32_t>(n), 0u);
        }
        ctx.gpr[3] = 0;
    };
    handlers_["coreinit::FSCloseDir"] = [this](PpcCpuState& ctx, GuestMemory&) {
        open_dirs_.erase(ctx.gpr[5]);
        ctx.gpr[3] = 0;
    };

    // Async FS helpers (complete immediately via member complete_fs_async)
    handlers_["coreinit::FSGetAsyncResult"] = [](PpcCpuState& ctx, GuestMemory& mem) {
        ctx.gpr[3] = ctx.gpr[3] ? mem.read32(ctx.gpr[3]) : 0;
    };
    handlers_["coreinit::FSOpenFileAsync"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        const uint32_t client_va = ctx.gpr[3], block_va = ctx.gpr[4];
        const std::string raw_path = mem.read_cstring(ctx.gpr[5]);
        const std::string mode = ctx.gpr[6] ? mem.read_cstring(ctx.gpr[6]) : "r";
        const uint32_t out_handle_ptr = ctx.gpr[7];
        const uint32_t async_va = ctx.gpr[9];
        std::string virt;
        int32_t status = -6;
        OpenFileHandle h;
        const std::string host_save = resolve_host_save_path(raw_path, -1);
        if (!host_save.empty()) {
            if (open_host_save_handle(host_save, mode, h)) {
                const uint32_t fd = next_fd_++;
                open_files_[fd] = std::move(h);
                if (out_handle_ptr) mem.write32(out_handle_ptr, fd);
                status = 0;
            }
            complete_fs_async(ctx, mem, client_va, block_va, async_va, status);
            ctx.gpr[3] = 0;
            return;
        }
        if (open_virtual_handle(raw_path, h, &virt)) {
            const uint32_t fd = next_fd_++;
            const size_t fsize = h.total_size;
            const bool streamed = !h.stream_virt_path.empty();
            open_files_[fd] = std::move(h);
            if (out_handle_ptr) mem.write32(out_handle_ptr, fd);
            Logger::info("FS", "OpenedAsync '" + virt + "' (" + std::to_string(fsize) + " bytes" +
                               (streamed ? ", streamed" : "") + ") -> fd=" + std::to_string(fd));
            status = 0;
        }
        complete_fs_async(ctx, mem, client_va, block_va, async_va, status);
        ctx.gpr[3] = 0;
    };
    handlers_["coreinit::FSWriteFileAsync"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        // FSWriteFileAsync(client, block, buf, size, count, fd, unk1, flags, asyncData[sp+8])
        const uint32_t client_va = ctx.gpr[3], block_va = ctx.gpr[4];
        const uint32_t src_buf = ctx.gpr[5], elem_size = ctx.gpr[6], count = ctx.gpr[7], fd = ctx.gpr[8];
        const uint32_t async_va = mem.read32(ctx.gpr[1] + 8);
        int32_t status = static_cast<int32_t>(count);
        auto it = open_files_.find(fd);
        if (it != open_files_.end() && it->second.is_host_save && elem_size > 0) {
            const size_t bytes = static_cast<size_t>(elem_size) * static_cast<size_t>(count);
            if (bytes > 0) {
                if (const uint8_t* sp = mem.translate(src_buf, bytes)) {
                    const size_t wrote = write_to_handle(it->second, it->second.cursor, sp, bytes);
                    it->second.cursor += wrote;
                    status = static_cast<int32_t>(wrote / elem_size);
                }
            }
        }
        complete_fs_async(ctx, mem, client_va, block_va, async_va, status);
        ctx.gpr[3] = 0;
    };
    handlers_["coreinit::FSWriteFileWithPosAsync"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        const uint32_t client_va = ctx.gpr[3], block_va = ctx.gpr[4];
        const uint32_t src_buf = ctx.gpr[5], elem_size = ctx.gpr[6], count = ctx.gpr[7];
        const uint32_t pos = ctx.gpr[8], fd = ctx.gpr[9];
        const uint32_t async_va = mem.read32(ctx.gpr[1] + 12);
        int32_t status = static_cast<int32_t>(count);
        auto it = open_files_.find(fd);
        if (it != open_files_.end() && it->second.is_host_save && elem_size > 0) {
            const size_t bytes = static_cast<size_t>(elem_size) * static_cast<size_t>(count);
            if (bytes > 0) {
                if (const uint8_t* sp = mem.translate(src_buf, bytes)) {
                    const size_t wrote = write_to_handle(it->second, pos, sp, bytes);
                    status = static_cast<int32_t>(wrote / elem_size);
                }
            }
        }
        complete_fs_async(ctx, mem, client_va, block_va, async_va, status);
        ctx.gpr[3] = 0;
    };
    handlers_["coreinit::FSFlushFileAsync"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        auto it = open_files_.find(ctx.gpr[5]);
        if (it != open_files_.end() && it->second.is_host_save) flush_host_save_handle(it->second);
        complete_fs_async(ctx, mem, ctx.gpr[3], ctx.gpr[4], ctx.gpr[7], 0);
        ctx.gpr[3] = 0;
    };
    handlers_["coreinit::FSTruncateFileAsync"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        auto it = open_files_.find(ctx.gpr[5]);
        if (it != open_files_.end() && it->second.is_host_save) {
            it->second.save_buf.resize(it->second.cursor, 0u);
            it->second.total_size = it->second.save_buf.size();
            flush_host_save_handle(it->second);
        }
        complete_fs_async(ctx, mem, ctx.gpr[3], ctx.gpr[4], ctx.gpr[7], 0);
        ctx.gpr[3] = 0;
    };
    handlers_["coreinit::FSFlushQuotaAsync"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        complete_fs_async(ctx, mem, ctx.gpr[3], ctx.gpr[4], ctx.gpr[7], 0);
        ctx.gpr[3] = 0;
    };
    handlers_["coreinit::FSMakeDirAsync"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        const std::string raw_path = mem.read_cstring(ctx.gpr[5]);
        const std::string host_save = resolve_host_save_path(raw_path, -1);
        if (!host_save.empty()) {
            std::error_code ec;
            std::filesystem::create_directories(host_save, ec);
        }
        complete_fs_async(ctx, mem, ctx.gpr[3], ctx.gpr[4], ctx.gpr[7], 0);
        ctx.gpr[3] = 0;
    };
    handlers_["coreinit::FSRemoveAsync"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        const std::string raw_path = mem.read_cstring(ctx.gpr[5]);
        const std::string host_save = resolve_host_save_path(raw_path, -1);
        if (!host_save.empty()) {
            std::error_code ec;
            std::filesystem::remove_all(host_save, ec);
        }
        complete_fs_async(ctx, mem, ctx.gpr[3], ctx.gpr[4], ctx.gpr[7], 0);
        ctx.gpr[3] = 0;
    };
    handlers_["coreinit::FSReadFileAsync"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        // FSReadFileAsync(client, block, buf, size, count, fd, unk1, flags, asyncData[sp+8])
        const uint32_t client_va = ctx.gpr[3], block_va = ctx.gpr[4];
        const uint32_t dst_buf = ctx.gpr[5], elem_size = ctx.gpr[6], count = ctx.gpr[7], fd = ctx.gpr[8];
        const uint32_t async_va = mem.read32(ctx.gpr[1] + 8); // 9th arg on PPC EABI stack!
        int32_t status = -1;
        auto it = open_files_.find(fd);
        if (it != open_files_.end() && it->second.valid() && elem_size > 0) {
            auto& f = it->second;
            const size_t avail = (f.cursor < f.total_size) ? (f.total_size - f.cursor) : 0;
            const size_t elems = std::min<size_t>(count, avail / elem_size);
            const size_t bytes = elems * elem_size;
            if (bytes > 0) {
                if (uint8_t* dp = mem.translate(dst_buf, bytes)) {
                    const size_t got = read_from_handle(f, f.cursor, bytes, dp);
                    f.cursor += got;
                    diag_.fs_reads++;
                    status = static_cast<int32_t>(got / elem_size);
                } else {
                    status = 0;
                }
            } else {
                status = 0;
            }
        }
        complete_fs_async(ctx, mem, client_va, block_va, async_va, status);
        ctx.gpr[3] = 0;
    };
    handlers_["coreinit::FSReadFileWithPosAsync"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        // FSReadFileWithPosAsync(client, block, buf, size, count, pos, fd, unk1, flags[sp+8], asyncData[sp+12])
        const uint32_t client_va = ctx.gpr[3], block_va = ctx.gpr[4];
        const uint32_t dst_buf = ctx.gpr[5], elem_size = ctx.gpr[6], count = ctx.gpr[7];
        const uint32_t pos = ctx.gpr[8], fd = ctx.gpr[9];
        const uint32_t async_va = mem.read32(ctx.gpr[1] + 12);
        int32_t status = -1;
        auto it = open_files_.find(fd);
        if (it != open_files_.end() && it->second.valid() && elem_size > 0) {
            auto& f = it->second;
            const size_t start = std::min<size_t>(pos, f.total_size);
            const size_t avail = f.total_size - start;
            const size_t elems = std::min<size_t>(count, avail / elem_size);
            const size_t bytes = elems * elem_size;
            if (bytes > 0) {
                if (uint8_t* dp = mem.translate(dst_buf, bytes)) {
                    const size_t got = read_from_handle(f, start, bytes, dp);
                    diag_.fs_reads++;
                    status = static_cast<int32_t>(got / elem_size);
                } else {
                    status = 0;
                }
            } else {
                status = 0;
            }
        }
        complete_fs_async(ctx, mem, client_va, block_va, async_va, status);
        ctx.gpr[3] = 0;
    };
    handlers_["coreinit::FSCloseFileAsync"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        auto it = open_files_.find(ctx.gpr[5]);
        if (it != open_files_.end()) {
            if (it->second.is_host_save && it->second.writable) flush_host_save_handle(it->second);
            open_files_.erase(it);
        }
        complete_fs_async(ctx, mem, ctx.gpr[3], ctx.gpr[4], ctx.gpr[7], 0);
        ctx.gpr[3] = 0;
    };
    handlers_["coreinit::FSGetStatAsync"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        const std::string raw_path = mem.read_cstring(ctx.gpr[5]);
        const uint32_t stat_ptr = ctx.gpr[6];
        int32_t status = -6;
        const std::string host_save = resolve_host_save_path(raw_path, -1);
        if (!host_save.empty()) {
            namespace fs = std::filesystem;
            std::error_code ec;
            if (fs::is_directory(host_save, ec)) {
                if (stat_ptr) { mem.write32(stat_ptr + 0x00, 0x80000000u); mem.write32(stat_ptr + 0x10, 0u); }
                status = 0;
            } else if (fs::is_regular_file(host_save, ec)) {
                if (stat_ptr) { mem.write32(stat_ptr + 0x00, 0u); mem.write32(stat_ptr + 0x10, static_cast<uint32_t>(fs::file_size(host_save, ec))); }
                status = 0;
            }
        } else {
            const int64_t fsz = stat_virtual_file_size(raw_path);
            if (fsz >= 0) {
                if (stat_ptr) {
                    mem.write32(stat_ptr + 0x00, 0);
                    mem.write32(stat_ptr + 0x10, static_cast<uint32_t>(fsz));
                }
                status = 0;
            }
        }
        complete_fs_async(ctx, mem, ctx.gpr[3], ctx.gpr[4], ctx.gpr[8], status);
        ctx.gpr[3] = 0;
    };
    handlers_["coreinit::FSGetStatFileAsync"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        // FSGetStatFileAsync(client, block, fd, outStat, flags, asyncData) -> r3..r8
        const uint32_t fd = ctx.gpr[5];
        const uint32_t stat_ptr = ctx.gpr[6];
        int32_t status = -1;
        auto it = open_files_.find(fd);
        if (it != open_files_.end() && it->second.valid()) {
            if (stat_ptr) {
                mem.write32(stat_ptr + 0x00, 0);
                mem.write32(stat_ptr + 0x10, static_cast<uint32_t>(it->second.total_size));
            }
            status = 0;
        }
        complete_fs_async(ctx, mem, ctx.gpr[3], ctx.gpr[4], ctx.gpr[8], status);
        ctx.gpr[3] = 0;
    };
    handlers_["coreinit::FSSetPosFileAsync"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        // FSSetPosFileAsync(client, block, fd, pos, flags, asyncData)
        auto it = open_files_.find(ctx.gpr[5]);
        int32_t status = -1;
        if (it != open_files_.end() && it->second.valid()) {
            it->second.cursor = std::min<size_t>(ctx.gpr[6], it->second.total_size);
            status = 0;
        }
        complete_fs_async(ctx, mem, ctx.gpr[3], ctx.gpr[4], ctx.gpr[8], status);
        ctx.gpr[3] = 0;
    };
    handlers_["coreinit::FSGetPosFileAsync"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        auto it = open_files_.find(ctx.gpr[5]);
        int32_t status = -1;
        if (it != open_files_.end() && it->second.valid()) {
            if (ctx.gpr[6]) mem.write32(ctx.gpr[6], static_cast<uint32_t>(it->second.cursor));
            status = 0;
        }
        complete_fs_async(ctx, mem, ctx.gpr[3], ctx.gpr[4], ctx.gpr[8], status);
        ctx.gpr[3] = 0;
    };

    // Real zlib125 HLE forwarding directly to our linked zlib (used by BADLAND .pvr.gz, MK8, SM3DW!)
    handlers_["zlib125::crc32"] = [](PpcCpuState& ctx, GuestMemory& mem) {
        const uLong crc = ctx.gpr[3];
        const uint32_t buf_va = ctx.gpr[4];
        const uint32_t len = ctx.gpr[5];
        const uint8_t* p = buf_va ? mem.translate(buf_va, len) : nullptr;
        ctx.gpr[3] = static_cast<uint32_t>(::crc32(crc, p, len));
    };
    handlers_["zlib125::adler32"] = [](PpcCpuState& ctx, GuestMemory& mem) {
        const uLong ad = ctx.gpr[3];
        const uint32_t buf_va = ctx.gpr[4];
        const uint32_t len = ctx.gpr[5];
        const uint8_t* p = buf_va ? mem.translate(buf_va, len) : nullptr;
        ctx.gpr[3] = static_cast<uint32_t>(::adler32(ad, p, len));
    };
    handlers_["zlib125::compressBound"] = [](PpcCpuState& ctx, GuestMemory&) {
        ctx.gpr[3] = static_cast<uint32_t>(::compressBound(ctx.gpr[3]));
    };
    handlers_["zlib125::compress"] = [](PpcCpuState& ctx, GuestMemory& mem) {
        const uint32_t dst_va = ctx.gpr[3], dst_len_va = ctx.gpr[4];
        const uint32_t src_va = ctx.gpr[5], src_len = ctx.gpr[6];
        uLongf dst_len = mem.read32(dst_len_va);
        uint8_t* dp = mem.translate(dst_va, dst_len);
        const uint8_t* sp = mem.translate(src_va, src_len);
        if (!dp || !sp) { ctx.gpr[3] = static_cast<uint32_t>(Z_MEM_ERROR); return; }
        int rc = ::compress(dp, &dst_len, sp, src_len);
        mem.write32(dst_len_va, static_cast<uint32_t>(dst_len));
        ctx.gpr[3] = static_cast<uint32_t>(rc);
    };
    handlers_["zlib125::compress2"] = [](PpcCpuState& ctx, GuestMemory& mem) {
        const uint32_t dst_va = ctx.gpr[3], dst_len_va = ctx.gpr[4];
        const uint32_t src_va = ctx.gpr[5], src_len = ctx.gpr[6];
        const int level = static_cast<int>(static_cast<int32_t>(ctx.gpr[7]));
        uLongf dst_len = mem.read32(dst_len_va);
        uint8_t* dp = mem.translate(dst_va, dst_len);
        const uint8_t* sp = mem.translate(src_va, src_len);
        if (!dp || !sp) { ctx.gpr[3] = static_cast<uint32_t>(Z_MEM_ERROR); return; }
        int rc = ::compress2(dp, &dst_len, sp, src_len, level);
        mem.write32(dst_len_va, static_cast<uint32_t>(dst_len));
        ctx.gpr[3] = static_cast<uint32_t>(rc);
    };
    handlers_["zlib125::uncompress"] = [](PpcCpuState& ctx, GuestMemory& mem) {
        const uint32_t dst_va = ctx.gpr[3], dst_len_va = ctx.gpr[4];
        const uint32_t src_va = ctx.gpr[5], src_len = ctx.gpr[6];
        uLongf dst_len = mem.read32(dst_len_va);
        uint8_t* dp = mem.translate(dst_va, dst_len);
        const uint8_t* sp = mem.translate(src_va, src_len);
        if (!dp || !sp) { ctx.gpr[3] = static_cast<uint32_t>(Z_MEM_ERROR); return; }
        int rc = ::uncompress(dp, &dst_len, sp, src_len);
        mem.write32(dst_len_va, static_cast<uint32_t>(dst_len));
        ctx.gpr[3] = static_cast<uint32_t>(rc);
    };
    auto init_inflate_stream = [this](uint32_t strm_va, int window_bits, GuestMemory& mem) -> int {
        if (!strm_va) return Z_STREAM_ERROR;
        auto zs = std::shared_ptr<z_stream>(new z_stream{}, [](z_stream* p) {
            ::inflateEnd(p);
            delete p;
        });
        const int rc = ::inflateInit2(zs.get(), window_bits);
        if (rc == Z_OK) {
            zlib_inflate_streams_[strm_va] = zs;
            mem.write32(strm_va + 0x08, 0); // total_in
            mem.write32(strm_va + 0x14, 0); // total_out
            mem.write32(strm_va + 0x18, 0); // msg
            mem.write32(strm_va + 0x1C, 0x5A4C4942u); // non-null state sentinel
            mem.write32(strm_va + 0x30, static_cast<uint32_t>(zs->adler));
        }
        return rc;
    };
    handlers_["zlib125::inflateInit_"] = [init_inflate_stream](PpcCpuState& ctx, GuestMemory& mem) {
        ctx.gpr[3] = static_cast<uint32_t>(init_inflate_stream(ctx.gpr[3], MAX_WBITS, mem));
    };
    handlers_["zlib125::inflateInit2_"] = [init_inflate_stream](PpcCpuState& ctx, GuestMemory& mem) {
        const int wbits = static_cast<int>(static_cast<int32_t>(ctx.gpr[4]));
        ctx.gpr[3] = static_cast<uint32_t>(init_inflate_stream(ctx.gpr[3], wbits, mem));
    };
    handlers_["zlib125::inflate"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        const uint32_t strm_va = ctx.gpr[3];
        const int flush = static_cast<int>(static_cast<int32_t>(ctx.gpr[4]));
        auto it = zlib_inflate_streams_.find(strm_va);
        if (it == zlib_inflate_streams_.end()) { ctx.gpr[3] = static_cast<uint32_t>(Z_STREAM_ERROR); return; }
        auto* zs = static_cast<z_stream*>(it->second.get());
        const uint32_t in_va  = mem.read32(strm_va + 0x00);
        const uint32_t in_av  = mem.read32(strm_va + 0x04);
        const uint32_t out_va = mem.read32(strm_va + 0x0C);
        const uint32_t out_av = mem.read32(strm_va + 0x10);
        uint8_t* in_p  = (in_va && in_av) ? mem.translate(in_va, in_av) : nullptr;
        uint8_t* out_p = (out_va && out_av) ? mem.translate(out_va, out_av) : nullptr;
        zs->next_in = in_p;
        zs->avail_in = in_p ? in_av : 0u;
        zs->next_out = out_p;
        zs->avail_out = out_p ? out_av : 0u;
        const int rc = ::inflate(zs, flush);
        const uint32_t consumed = (in_p ? in_av : 0u) - zs->avail_in;
        const uint32_t produced = (out_p ? out_av : 0u) - zs->avail_out;
        mem.write32(strm_va + 0x00, in_va + consumed);
        mem.write32(strm_va + 0x04, zs->avail_in);
        mem.write32(strm_va + 0x08, static_cast<uint32_t>(zs->total_in));
        mem.write32(strm_va + 0x0C, out_va + produced);
        mem.write32(strm_va + 0x10, zs->avail_out);
        mem.write32(strm_va + 0x14, static_cast<uint32_t>(zs->total_out));
        mem.write32(strm_va + 0x30, static_cast<uint32_t>(zs->adler));
        ctx.gpr[3] = static_cast<uint32_t>(rc);
    };
    handlers_["zlib125::inflateReset"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        const uint32_t strm_va = ctx.gpr[3];
        auto it = zlib_inflate_streams_.find(strm_va);
        if (it == zlib_inflate_streams_.end()) { ctx.gpr[3] = static_cast<uint32_t>(Z_STREAM_ERROR); return; }
        auto* zs = static_cast<z_stream*>(it->second.get());
        const int rc = ::inflateReset(zs);
        mem.write32(strm_va + 0x08, 0);
        mem.write32(strm_va + 0x14, 0);
        ctx.gpr[3] = static_cast<uint32_t>(rc);
    };
    handlers_["zlib125::inflateEnd"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        const uint32_t strm_va = ctx.gpr[3];
        zlib_inflate_streams_.erase(strm_va);
        if (strm_va) mem.write32(strm_va + 0x1C, 0);
        ctx.gpr[3] = static_cast<uint32_t>(Z_OK);
    };
    auto init_deflate_stream = [this](uint32_t strm_va, int level, int method, int wbits, int mem_level, int strat, GuestMemory& mem) -> int {
        if (!strm_va) return Z_STREAM_ERROR;
        auto zs = std::shared_ptr<z_stream>(new z_stream{}, [](z_stream* p) {
            ::deflateEnd(p);
            delete p;
        });
        const int rc = ::deflateInit2(zs.get(), level, method, wbits, mem_level, strat);
        if (rc == Z_OK) {
            zlib_deflate_streams_[strm_va] = zs;
            mem.write32(strm_va + 0x08, 0);
            mem.write32(strm_va + 0x14, 0);
            mem.write32(strm_va + 0x18, 0);
            mem.write32(strm_va + 0x1C, 0x5A4C4943u);
        }
        return rc;
    };
    handlers_["zlib125::deflateInit_"] = [init_deflate_stream](PpcCpuState& ctx, GuestMemory& mem) {
        const int level = static_cast<int>(static_cast<int32_t>(ctx.gpr[4]));
        ctx.gpr[3] = static_cast<uint32_t>(init_deflate_stream(ctx.gpr[3], level, Z_DEFLATED, MAX_WBITS, 8, Z_DEFAULT_STRATEGY, mem));
    };
    handlers_["zlib125::deflateInit2_"] = [init_deflate_stream](PpcCpuState& ctx, GuestMemory& mem) {
        ctx.gpr[3] = static_cast<uint32_t>(init_deflate_stream(
            ctx.gpr[3], static_cast<int>(static_cast<int32_t>(ctx.gpr[4])),
            static_cast<int>(static_cast<int32_t>(ctx.gpr[5])),
            static_cast<int>(static_cast<int32_t>(ctx.gpr[6])),
            static_cast<int>(static_cast<int32_t>(ctx.gpr[7])),
            static_cast<int>(static_cast<int32_t>(ctx.gpr[8])), mem));
    };
    handlers_["zlib125::deflate"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        const uint32_t strm_va = ctx.gpr[3];
        const int flush = static_cast<int>(static_cast<int32_t>(ctx.gpr[4]));
        auto it = zlib_deflate_streams_.find(strm_va);
        if (it == zlib_deflate_streams_.end()) { ctx.gpr[3] = static_cast<uint32_t>(Z_STREAM_ERROR); return; }
        auto* zs = static_cast<z_stream*>(it->second.get());
        const uint32_t in_va  = mem.read32(strm_va + 0x00);
        const uint32_t in_av  = mem.read32(strm_va + 0x04);
        const uint32_t out_va = mem.read32(strm_va + 0x0C);
        const uint32_t out_av = mem.read32(strm_va + 0x10);
        uint8_t* in_p  = (in_va && in_av) ? mem.translate(in_va, in_av) : nullptr;
        uint8_t* out_p = (out_va && out_av) ? mem.translate(out_va, out_av) : nullptr;
        zs->next_in = in_p;
        zs->avail_in = in_p ? in_av : 0u;
        zs->next_out = out_p;
        zs->avail_out = out_p ? out_av : 0u;
        const int rc = ::deflate(zs, flush);
        const uint32_t consumed = (in_p ? in_av : 0u) - zs->avail_in;
        const uint32_t produced = (out_p ? out_av : 0u) - zs->avail_out;
        mem.write32(strm_va + 0x00, in_va + consumed);
        mem.write32(strm_va + 0x04, zs->avail_in);
        mem.write32(strm_va + 0x08, static_cast<uint32_t>(zs->total_in));
        mem.write32(strm_va + 0x0C, out_va + produced);
        mem.write32(strm_va + 0x10, zs->avail_out);
        mem.write32(strm_va + 0x14, static_cast<uint32_t>(zs->total_out));
        mem.write32(strm_va + 0x30, static_cast<uint32_t>(zs->adler));
        ctx.gpr[3] = static_cast<uint32_t>(rc);
    };
    handlers_["zlib125::deflateEnd"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        const uint32_t strm_va = ctx.gpr[3];
        zlib_deflate_streams_.erase(strm_va);
        if (strm_va) mem.write32(strm_va + 0x1C, 0);
        ctx.gpr[3] = static_cast<uint32_t>(Z_OK);
    };
}

void CafeOsRuntime::register_vpad() {
    handlers_["vpad::VPADInit"] = [](PpcCpuState& ctx, GuestMemory&) { ctx.gpr[3] = 0; };
    handlers_["vpad::VPADShutdown"] = [](PpcCpuState&, GuestMemory&) {};
    handlers_["vpad::VPADGetLcdMode"] = [](PpcCpuState& ctx, GuestMemory& mem) {
        if (ctx.gpr[4]) mem.write32(ctx.gpr[4], 1);
        ctx.gpr[3] = 0;
    };
    handlers_["vpad::VPADSetLcdMode"] = [](PpcCpuState& ctx, GuestMemory&) { ctx.gpr[3] = 0; };
    handlers_["vpad::VPADSetButtonProcMode"] = [](PpcCpuState&, GuestMemory&) {};
    handlers_["vpad::VPADSetBtnRepeat"] = [](PpcCpuState&, GuestMemory&) {};
    handlers_["vpad::VPADSetCrossStickEmulationParamsL"] = [](PpcCpuState&, GuestMemory&) {};
    handlers_["vpad::VPADSetCrossStickEmulationParamsR"] = [](PpcCpuState&, GuestMemory&) {};
    handlers_["vpad::VPADGetTPCalibratedPointEx"] = [](PpcCpuState& ctx, GuestMemory& mem) {
        // r3=chan, r4=screenSize, r5=outCalibrated*, r6=inRaw* (VPADTouchData is 8 bytes: x, y, touched, validity)
        const uint32_t dst = ctx.gpr[5], src = ctx.gpr[6];
        if (dst && src) {
            for (uint32_t i = 0; i < 8; i += 2) mem.write16(dst + i, mem.read16(src + i));
        }
    };
    handlers_["vpad::VPADGetTPCalibratedPoint"] = [](PpcCpuState& ctx, GuestMemory& mem) {
        const uint32_t dst = ctx.gpr[4], src = ctx.gpr[5];
        if (dst && src) {
            for (uint32_t i = 0; i < 8; i += 2) mem.write16(dst + i, mem.read16(src + i));
        }
    };

    handlers_["vpad::VPADRead"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        const uint32_t chan = ctx.gpr[3];
        const uint32_t buf_ptr = ctx.gpr[4];
        const uint32_t count = ctx.gpr[5];
        const uint32_t err_ptr = ctx.gpr[6];
        if (chan != 0) {
            if (err_ptr) mem.write32(err_ptr, static_cast<uint32_t>(-4)); // VPAD_READ_INVALID_CONTROLLER
            ctx.gpr[3] = 0;
            return;
        }
        if (count == 0 || buf_ptr == 0) {
            if (err_ptr) mem.write32(err_ptr, 0);
            ctx.gpr[3] = 0;
            return;
        }
        VpadInputState snap{};
        {
            std::lock_guard<std::mutex> lock(input_mutex_);
            snap = vpad_;
            vpad_.buttons_triggered = 0;
            vpad_.buttons_released = 0;
        }
        if (uint8_t* p = mem.translate(buf_ptr, 0xAC)) {
            std::memset(p, 0, 0xAC);
        }
        mem.write32(buf_ptr + 0x00, snap.buttons_held);
        mem.write32(buf_ptr + 0x04, snap.buttons_triggered);
        mem.write32(buf_ptr + 0x08, snap.buttons_released);
        mem.write_f32(buf_ptr + 0x0C, snap.left_stick_x);
        mem.write_f32(buf_ptr + 0x10, snap.left_stick_y);
        mem.write_f32(buf_ptr + 0x14, snap.right_stick_x);
        mem.write_f32(buf_ptr + 0x18, snap.right_stick_y);
        mem.write_f32(buf_ptr + 0x1C, snap.accel_x);
        mem.write_f32(buf_ptr + 0x20, snap.accel_y);
        mem.write_f32(buf_ptr + 0x24, snap.accel_z);
        mem.write_f32(buf_ptr + 0x34, snap.gyro_x);
        mem.write_f32(buf_ptr + 0x38, snap.gyro_y);
        mem.write_f32(buf_ptr + 0x3C, snap.gyro_z);
        // Write normal + filtered touch points (tpNormal +0x52, tpFiltered1 +0x5A, tpFiltered2 +0x62, 8 bytes each)
        for (uint32_t tp_off : {0x52u, 0x5Au, 0x62u}) {
            mem.write16(buf_ptr + tp_off + 0, snap.touch_x);
            mem.write16(buf_ptr + tp_off + 2, snap.touch_y);
            mem.write16(buf_ptr + tp_off + 4, snap.touch_active ? 1u : 0u);
            mem.write16(buf_ptr + tp_off + 6, 0u); // validity = VALID
        }
        mem.write8(buf_ptr + 0x94, 6u); // Full battery (VPAD_BATTERY_LEVEL_6)

        if (err_ptr) mem.write32(err_ptr, 0);
        ctx.gpr[3] = 1;
    };

    // padscore (Wii Remote / Pro Controller) safe stubs
    handlers_["padscore::WPADInit"] = [](PpcCpuState&, GuestMemory&) {};
    handlers_["padscore::WPADShutdown"] = [](PpcCpuState&, GuestMemory&) {};
    handlers_["padscore::WPADGetStatus"] = [](PpcCpuState& ctx, GuestMemory&) { ctx.gpr[3] = 3; /* WPAD_STATUS_ENABLED */ };
    handlers_["padscore::WPADProbe"] = [](PpcCpuState& ctx, GuestMemory&) { ctx.gpr[3] = static_cast<uint32_t>(-2); /* NO_CONTROLLER */ };
    handlers_["padscore::WPADRead"] = [](PpcCpuState& ctx, GuestMemory& mem) {
        if (ctx.gpr[4]) {
            if (uint8_t* p = mem.translate(ctx.gpr[4], 64)) std::memset(p, 0, 64);
        }
    };
    handlers_["padscore::WPADEnableWBC"] = [](PpcCpuState&, GuestMemory&) {};
    handlers_["padscore::WPADDisconnect"] = [](PpcCpuState&, GuestMemory&) {};
    handlers_["padscore::KPADReset"] = [](PpcCpuState&, GuestMemory&) {};
    handlers_["padscore::KPADSetConnectCallback"] = [](PpcCpuState& ctx, GuestMemory&) { ctx.gpr[3] = 0; };
    handlers_["padscore::KPADInit"] = [](PpcCpuState&, GuestMemory&) {};
    handlers_["padscore::KPADInitEx"] = [](PpcCpuState&, GuestMemory&) {};
    handlers_["padscore::WPADEnableURCC"] = [](PpcCpuState&, GuestMemory&) {};
    handlers_["padscore::KPADRead"] = [](PpcCpuState& ctx, GuestMemory&) {
        ctx.gpr[3] = 0;
    };
    handlers_["padscore::KPADReadEx"] = [](PpcCpuState& ctx, GuestMemory& mem) {
        if (ctx.gpr[6]) mem.write32(ctx.gpr[6], static_cast<uint32_t>(-2));
        ctx.gpr[3] = 0;
    };
    handlers_["padscore::KPADGetUnifiedWpadStatus"] = [](PpcCpuState& ctx, GuestMemory&) { ctx.gpr[3] = 0; };
    handlers_["padscore::KPADSetButtonProcMode"] = [](PpcCpuState&, GuestMemory&) {};
    handlers_["padscore::KPADGetMplsWorkSize"] = [](PpcCpuState& ctx, GuestMemory&) { ctx.gpr[3] = 0x1000u; };
    handlers_["padscore::KPADSetMplsWorkarea"] = [](PpcCpuState&, GuestMemory&) {};
    handlers_["padscore::WPADSetAcceptConnection"] = [](PpcCpuState&, GuestMemory&) {};
    handlers_["padscore::WPADControlMotor"] = [](PpcCpuState&, GuestMemory&) {};
    handlers_["vpad::VPADControlMotor"] = [](PpcCpuState& ctx, GuestMemory&) { ctx.gpr[3] = 0; };
    handlers_["vpad::VPADStopMotor"] = [](PpcCpuState&, GuestMemory&) {};
    handlers_["erreula::ErrEulaSetVersion__3RplFi"] = [](PpcCpuState&, GuestMemory&) {};
    handlers_["erreula::ErrEulaCreate__3RplFPUcQ3_2nn7erreula10RegionTypeQ3_2nn7erreula8LangTypeP8FSClient"] =
        [](PpcCpuState& ctx, GuestMemory&) { ctx.gpr[3] = 1; };
    handlers_["erreula::ErrEulaPlayAppearSE__3RplFb"] = [](PpcCpuState&, GuestMemory&) {};
    handlers_["erreula::ErrEulaGetStateErrorViewer__3RplFv"] = [](PpcCpuState& ctx, GuestMemory&) { ctx.gpr[3] = 0; };
    handlers_["erreula::ErrEulaIsDecideSelectButtonError__3RplFv"] = [](PpcCpuState& ctx, GuestMemory&) { ctx.gpr[3] = 0; };
    handlers_["erreula::ErrEulaIsAppearHomeNixSign__3RplFv"] = [](PpcCpuState& ctx, GuestMemory&) { ctx.gpr[3] = 0; };
}

void CafeOsRuntime::register_gx2() {
    auto noop = [](PpcCpuState&, GuestMemory&) {};
    auto one  = [](PpcCpuState& ctx, GuestMemory&) { ctx.gpr[3] = 1; };

    handlers_["gx2::GX2Init"] = [this](PpcCpuState& ctx, GuestMemory&) {
        if (gx2_) gx2_->init(ctx.gpr[3], 0x400000);
        ctx.gpr[3] = 0;
    };
    handlers_["gx2::GX2Shutdown"] = [this](PpcCpuState& ctx, GuestMemory&) {
        if (gx2_) gx2_->shutdown();
        ctx.gpr[3] = 0;
    };
    handlers_["gx2::GX2TempGetGPUVersion"] = [](PpcCpuState& ctx, GuestMemory&) { ctx.gpr[3] = 2; /* Latte A2X */ };
    handlers_["gx2::GX2CalcTVSize"] = [](PpcCpuState& ctx, GuestMemory& mem) {
        if (ctx.gpr[6]) mem.write32(ctx.gpr[6], 1280u * 720u * 4u);
        if (ctx.gpr[7]) mem.write32(ctx.gpr[7], 0);
    };
    handlers_["gx2::GX2CalcDRCSize"] = [](PpcCpuState& ctx, GuestMemory& mem) {
        if (ctx.gpr[6]) mem.write32(ctx.gpr[6], 854u * 480u * 4u);
        if (ctx.gpr[7]) mem.write32(ctx.gpr[7], 0);
    };
    handlers_["gx2::GX2CalcSurfaceSizeAndAlignment"] = [](PpcCpuState& ctx, GuestMemory& mem) {
        const uint32_t surf_va = ctx.gpr[3];
        if (!surf_va) return;
        const uint32_t w = std::max(1u, mem.read32(surf_va + 0x04));
        const uint32_t h = std::max(1u, mem.read32(surf_va + 0x08));
        const uint32_t d = std::max(1u, mem.read32(surf_va + 0x0C));
        const uint32_t fmt = mem.read32(surf_va + 0x14);
        const uint32_t pitch = (w + 63u) & ~63u;
        const uint32_t aligned_h = (h + 15u) & ~15u;
        const uint32_t img_size = gx2_calc_surface_bytes(pitch, aligned_h, d, fmt);
        mem.write32(surf_va + 0x20, img_size);  // imageSize
        mem.write32(surf_va + 0x28, 0);         // mipmapSize
        mem.write32(surf_va + 0x38, 0x1000u);   // alignment
        mem.write32(surf_va + 0x3C, pitch);     // pitch
    };
    handlers_["gx2::GX2InitColorBufferRegs"] = noop;
    handlers_["gx2::GX2InitDepthBufferRegs"] = noop;
    handlers_["gx2::GX2SetSurfaceSwizzle"] = [](PpcCpuState& ctx, GuestMemory& mem) {
        if (ctx.gpr[3]) mem.write32(ctx.gpr[3] + 0x34, ctx.gpr[4]);
    };
    handlers_["gx2::GX2SetDRCConnectCallback"] = noop;
    handlers_["gx2::GX2CalcDepthBufferHiZInfo"] = [](PpcCpuState& ctx, GuestMemory& mem) {
        if (ctx.gpr[4]) mem.write32(ctx.gpr[4], 0x10000u);
        if (ctx.gpr[5]) mem.write32(ctx.gpr[5], 0x1000u);
    };
    handlers_["gx2::GX2InitTextureRegs"]     = noop;
    handlers_["gx2::GX2InitSampler"] = [](PpcCpuState& ctx, GuestMemory& mem) {
        // GX2InitSampler(GX2Sampler* sampler, GX2TexClampMode clampMode, GX2TexXYFilterMode filterMode)
        if (ctx.gpr[3]) {
            const uint32_t c = ctx.gpr[4] & 7u;
            const uint32_t f = ctx.gpr[5] & 3u;
            const uint32_t w0 = c | (c << 3) | (c << 6) | (f << 16) | 0x80000000u;
            mem.write32(ctx.gpr[3] + 0x00, w0);
            mem.write32(ctx.gpr[3] + 0x04, 0u);
            mem.write32(ctx.gpr[3] + 0x08, 0u);
        }
    };
    handlers_["gx2::GX2InitSamplerXYFilter"] = noop;
    handlers_["gx2::GX2InitSamplerZMFilter"] = noop;
    handlers_["gx2::GX2InitSamplerClamping"] = [](PpcCpuState& ctx, GuestMemory& mem) {
        // GX2InitSamplerClamping(GX2Sampler* sampler, clampX, clampY, clampZ)
        if (ctx.gpr[3]) {
            const uint32_t old = mem.read32(ctx.gpr[3] + 0x00);
            const uint32_t cx = ctx.gpr[4] & 7u;
            const uint32_t cy = ctx.gpr[5] & 7u;
            const uint32_t cz = ctx.gpr[6] & 7u;
            const uint32_t w0 = (old & ~0x1FFu) | cx | (cy << 3) | (cz << 6) | 0x80000000u;
            mem.write32(ctx.gpr[3] + 0x00, w0);
        }
    };
    handlers_["gx2::GX2InitSamplerLOD"]      = noop;
    handlers_["gx2::GX2InitSamplerDepthCompare"] = noop;
    handlers_["gx2::GX2InitSamplerBorderType"]   = noop;
    handlers_["gx2::GX2CopySurface"] = [](PpcCpuState& ctx, GuestMemory& mem) {
        // GX2CopySurface(GX2Surface* src, uint32_t srcMip, uint32_t srcSlice, GX2Surface* dst, uint32_t dstMip, uint32_t dstSlice)
        const uint32_t src_va = ctx.gpr[3], src_mip = ctx.gpr[4];
        const uint32_t dst_va = ctx.gpr[6], dst_mip = ctx.gpr[7];
        if (!src_va || !dst_va || src_mip != 0 || dst_mip != 0) return;
        const uint32_t src_img = mem.read32(src_va + 0x24);
        const uint32_t dst_img = mem.read32(dst_va + 0x24);
        const uint32_t src_sz  = mem.read32(src_va + 0x20);
        const uint32_t dst_sz  = mem.read32(dst_va + 0x20);
        const uint32_t copy_sz = std::min(src_sz, dst_sz);
        if (src_img && dst_img && copy_sz > 0 && copy_sz <= 32u * 1024u * 1024u) {
            const uint8_t* sp = mem.translate(src_img, copy_sz);
            uint8_t* dp = mem.translate(dst_img, copy_sz);
            if (sp && dp) {
                std::memmove(dp, sp, copy_sz);
                // Preserve source layout metadata so Gx2State decodes copied linear/tiled textures accurately
                mem.write32(dst_va + 0x30, mem.read32(src_va + 0x30)); // tileMode
                mem.write32(dst_va + 0x34, mem.read32(src_va + 0x34)); // swizzle
                mem.write32(dst_va + 0x3C, mem.read32(src_va + 0x3C)); // pitch
            }
        }
    };
    handlers_["gx2::GX2CalcGeometryShaderInputRingBufferSize"]  = [](PpcCpuState& ctx, GuestMemory&) { ctx.gpr[3] = 0x10000u; };
    handlers_["gx2::GX2CalcGeometryShaderOutputRingBufferSize"] = [](PpcCpuState& ctx, GuestMemory&) { ctx.gpr[3] = 0x10000u; };
    handlers_["gx2::GX2GetContextStateDisplayList"] = [](PpcCpuState& ctx, GuestMemory& mem) {
        if (ctx.gpr[4]) mem.write32(ctx.gpr[4], ctx.gpr[3]);
        if (ctx.gpr[5]) mem.write32(ctx.gpr[5], 0x1000u);
    };
    handlers_["gx2::GX2BeginDisplayListEx"] = [this](PpcCpuState& ctx, GuestMemory&) {
        if (gx2_) gx2_->begin_display_list(ctx.gpr[3], ctx.gpr[4]);
    };
    handlers_["gx2::GX2BeginDisplayList"] = handlers_["gx2::GX2BeginDisplayListEx"];
    handlers_["gx2::GX2EndDisplayList"] = [this](PpcCpuState& ctx, GuestMemory&) {
        ctx.gpr[3] = gx2_ ? gx2_->end_display_list(ctx.gpr[3]) : 64u;
    };
    handlers_["gx2::GX2DirectCallDisplayList"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        if (gx2_) gx2_->call_display_list(mem, ctx.gpr[3]);
    };
    handlers_["gx2::GX2CallDisplayList"] = handlers_["gx2::GX2DirectCallDisplayList"];
    handlers_["gx2::GX2GetDisplayListWriteStatus"] = [this](PpcCpuState& ctx, GuestMemory&) {
        ctx.gpr[3] = (gx2_ && gx2_->is_recording_display_list()) ? 1u : 0u;
    };
    handlers_["gx2::GX2GetCurrentDisplayList"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        const uint32_t va = gx2_ ? gx2_->current_display_list_va() : 0u;
        const uint32_t sz = gx2_ ? gx2_->current_display_list_size() : 0u;
        if (ctx.gpr[3]) mem.write32(ctx.gpr[3], va);
        if (ctx.gpr[4]) mem.write32(ctx.gpr[4], sz);
        ctx.gpr[3] = va ? 1u : 0u;
    };
    handlers_["gx2::GX2SetClearDepthStencil"] = noop;
    handlers_["gx2::GX2SetDefaultState"] = noop;
    handlers_["gx2::GX2SetVertexTexture"] = noop;
    handlers_["gx2::GX2SetVertexSampler"] = noop;
    handlers_["gx2::GX2SetGeometryTexture"] = noop;
    handlers_["gx2::GX2SetGeometrySampler"] = noop;
    handlers_["gx2::GX2GPUTimeToCPUTime"] = [](PpcCpuState&, GuestMemory&) {
        // 1:1 tick conversion for clean monotonic profiling timers in SM3DW & MK8
    };
    handlers_["gx2::GX2GetSurfaceMipPitch"] = [](PpcCpuState& ctx, GuestMemory& mem) {
        const uint32_t surf_va = ctx.gpr[3];
        const uint32_t mip = ctx.gpr[4];
        const uint32_t base_pitch = surf_va ? std::max(64u, mem.read32(surf_va + 0x3C)) : 64u;
        ctx.gpr[3] = std::max(64u, base_pitch >> mip);
    };
    handlers_["gx2::GX2GetLastSubmittedTimeStamp"] = [this](PpcCpuState& ctx, GuestMemory&) {
        const uint64_t ts = gx2_ ? (gx2_->stats().frame_count + 1u) : 1u;
        ctx.gpr[3] = static_cast<uint32_t>(ts >> 32);
        ctx.gpr[4] = static_cast<uint32_t>(ts & 0xFFFFFFFFu);
    };
    handlers_["gx2::GX2GetRetiredTimeStamp"] = handlers_["gx2::GX2GetLastSubmittedTimeStamp"];
    handlers_["gx2::GX2InitBlendControlReg"] = [](PpcCpuState& ctx, GuestMemory& mem) {
        // GX2InitBlendControlReg(reg, target, colorSrc, colorDst, colorComb, ...)
        if (ctx.gpr[3]) {
            const uint32_t packed = ((ctx.gpr[4] & 0xFFu) << 24) | ((ctx.gpr[7] & 0xFFu) << 16) |
                                    ((ctx.gpr[6] & 0xFFu) << 8)  | (ctx.gpr[5] & 0xFFu);
            mem.write32(ctx.gpr[3], packed);
        }
    };
    handlers_["gx2::GX2InitTargetChannelMasksReg"] = noop;
    handlers_["gx2::GX2InitDepthStencilControlReg"] = noop;
    handlers_["gx2::GX2InitPolygonControlReg"] = noop;
    handlers_["gx2::GX2InitPolygonOffsetReg"] = noop;
    handlers_["gx2::GX2SetBlendControlReg"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        if (gx2_ && ctx.gpr[3]) {
            const uint32_t packed = mem.read32(ctx.gpr[3]);
            const uint32_t target = (packed >> 24) & 0xFFu;
            const uint32_t comb   = (packed >> 16) & 0xFFu;
            const uint32_t dst    = (packed >> 8)  & 0xFFu;
            if (target == 0u) {
                gx2_->set_additive_blend(dst == 1u && comb == 0u);
            }
        }
    };
    handlers_["gx2::GX2SetDepthStencilControlReg"] = noop;
    handlers_["gx2::GX2SetPolygonOffsetReg"] = noop;
    handlers_["gx2::GX2SetTargetChannelMasksReg"] = noop;
    handlers_["gx2::GX2SetAlphaTestReg"] = noop;
    handlers_["gx2::GX2SetColorControlReg"] = noop;
    handlers_["gx2::GX2SetStencilMaskReg"] = noop;
    handlers_["gx2::GX2SetBlendConstantColorReg"] = noop;
    handlers_["gx2::GX2SetPrimitiveRestartIndex"] = noop;
    handlers_["gx2::GX2SetTessellation"] = noop;
    handlers_["gx2::GX2SetMinTessellationLevel"] = noop;
    handlers_["gx2::GX2SetMaxTessellationLevel"] = noop;
    handlers_["gx2::GX2SetStreamOutEnable"] = noop;
    handlers_["gx2::GX2SetPolygonControlReg"] = noop;
    handlers_["gx2::GX2GetVertexShaderGPRs"] = [](PpcCpuState& ctx, GuestMemory&) { ctx.gpr[3] = 16u; };
    handlers_["gx2::GX2GetPixelShaderGPRs"]  = [](PpcCpuState& ctx, GuestMemory&) { ctx.gpr[3] = 16u; };
    handlers_["gx2::GX2GetVertexShaderStackEntries"] = [](PpcCpuState& ctx, GuestMemory&) { ctx.gpr[3] = 4u; };
    handlers_["gx2::GX2GetPixelShaderStackEntries"]  = [](PpcCpuState& ctx, GuestMemory&) { ctx.gpr[3] = 4u; };
    handlers_["gx2::GX2GetGeometryShaderGPRs"]       = [](PpcCpuState& ctx, GuestMemory&) { ctx.gpr[3] = 16u; };
    handlers_["gx2::GX2GetGeometryShaderStackEntries"] = [](PpcCpuState& ctx, GuestMemory&) { ctx.gpr[3] = 4u; };
    handlers_["gx2::GX2SetGeometryShader"]           = noop;
    handlers_["gx2::GX2SetGeometryShaderInputRingBuffer"]  = noop;
    handlers_["gx2::GX2SetGeometryShaderOutputRingBuffer"] = noop;
    handlers_["gx2::GX2InitDepthBufferHiZEnable"] = noop;
    handlers_["gx2::GX2DebugTagUserString"]   = noop;
    handlers_["gx2::GX2DebugTagUserStringVA"] = noop;
    handlers_["gx2::GX2GetSwapInterval"]      = [](PpcCpuState& ctx, GuestMemory&) { ctx.gpr[3] = 1; };
    handlers_["gx2::GX2SetColorBuffer"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        if (gx2_ && ctx.gpr[3]) {
            const uint32_t va = ctx.gpr[3];
            Gx2RenderTargetInfo rt;
            rt.width    = mem.read32(va + 0x04);
            rt.height   = mem.read32(va + 0x08);
            rt.format   = mem.read32(va + 0x14);
            rt.image_va = mem.read32(va + 0x24);
            rt.pitch    = mem.read32(va + 0x3C);
            gx2_->set_color_buffer(rt);
        }
    };
    handlers_["gx2::GX2SetDepthBuffer"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        if (gx2_ && ctx.gpr[3]) {
            const uint32_t va = ctx.gpr[3];
            Gx2RenderTargetInfo rt;
            rt.width    = mem.read32(va + 0x04);
            rt.height   = mem.read32(va + 0x08);
            rt.format   = mem.read32(va + 0x14);
            rt.image_va = mem.read32(va + 0x24);
            rt.pitch    = mem.read32(va + 0x3C);
            gx2_->set_depth_buffer(rt);
        }
    };
    handlers_["gx2::GX2SetScissor"] = [this](PpcCpuState& ctx, GuestMemory&) {
        if (gx2_) {
            gx2_->set_scissor(Gx2Scissor{ctx.gpr[3], ctx.gpr[4], ctx.gpr[5], ctx.gpr[6]});
        }
    };
    handlers_["gx2::GX2SetDepthOnlyControl"] = noop;
    handlers_["gx2::GX2SetDepthStencilControl"] = noop;
    handlers_["gx2::GX2SetStencilMask"]      = noop;
    handlers_["gx2::GX2SetBlendControl"] = [this](PpcCpuState& ctx, GuestMemory&) {
        // GX2SetBlendControl(target, colorSrc, colorDst, colorComb, ...)
        if (gx2_ && ctx.gpr[3] == 0u) {
            const uint32_t color_dst  = ctx.gpr[5];
            const uint32_t color_comb = ctx.gpr[6];
            gx2_->set_additive_blend(color_dst == 1u && color_comb == 0u);
        }
    };
    handlers_["gx2::GX2SetBlendConstantColor"] = noop;
    handlers_["gx2::GX2SetAlphaToMask"]      = noop;
    handlers_["gx2::GX2SetColorControl"]     = noop;
    handlers_["gx2::GX2SetCullOnlyControl"]  = noop;
    handlers_["gx2::GX2SetPolygonControl"]   = noop;
    handlers_["gx2::GX2SetPolygonOffset"]    = noop;
    handlers_["gx2::GX2SetLineWidth"]        = noop;
    handlers_["gx2::GX2SetPointSize"]        = noop;
    handlers_["gx2::GX2SetPointLimits"]      = noop;
    handlers_["gx2::GX2SetAlphaTest"]        = noop;
    handlers_["gx2::GX2SetTargetChannelMasks"] = [this](PpcCpuState& ctx, GuestMemory&) {
        if (gx2_) gx2_->set_color_write_enabled((ctx.gpr[3] & 0xFu) != 0u);
    };
    handlers_["gx2::GX2SetShaderModeEx"]     = noop;
    handlers_["gx2::GX2SetVertexShader"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        if (gx2_ && ctx.gpr[3]) {
            const uint32_t sz = mem.read32(ctx.gpr[3] + 0xD0);
            const uint32_t prog = mem.read32(ctx.gpr[3] + 0xD4);
            if (prog && sz >= 8 && sz <= 0x100000u) {
                if (const uint8_t* p = mem.translate(prog, sz)) {
                    gx2_->bind_vertex_shader_va(prog, std::span<const uint8_t>(p, sz));
                }
            }
        }
    };
    handlers_["gx2::GX2SetPixelShader"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        if (gx2_ && ctx.gpr[3]) {
            const uint32_t sz = mem.read32(ctx.gpr[3] + 0xA4);
            const uint32_t prog = mem.read32(ctx.gpr[3] + 0xA8);
            if (prog && sz >= 8 && sz <= 0x100000u) {
                if (const uint8_t* p = mem.translate(prog, sz)) {
                    gx2_->bind_pixel_shader_va(prog, std::span<const uint8_t>(p, sz));
                }
            }
        }
    };
    handlers_["gx2::GX2SetFetchShader"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        if (gx2_ && ctx.gpr[3]) {
            const uint32_t prog_va = mem.read32(ctx.gpr[3] + 0x08);
            gx2_->set_fetch_shader(prog_va ? prog_va : ctx.gpr[3]);
        }
    };
    handlers_["gx2::GX2InitFetchShaderEx"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        // GX2InitFetchShaderEx(GX2FetchShader* fs, uint8_t* buf, uint32_t attribCount, GX2AttribStream* attribs, ...)
        const uint32_t fs_va = ctx.gpr[3], buf_va = ctx.gpr[4];
        const uint32_t count = std::min<uint32_t>(ctx.gpr[5], 16u);
        const uint32_t attribs_va = ctx.gpr[6];
        if (trace_hle_) {
            char b[160];
            std::snprintf(b, sizeof(b), "GX2InitFetchShaderEx(fs=0x%X, buf=0x%X, cnt=%u, attribs=0x%X)", fs_va, buf_va, count, attribs_va);
            Logger::info("GX2Trace", b);
        }
        if (fs_va) {
            mem.write32(fs_va + 0x04, count * 16u + 16u); // size
            mem.write32(fs_va + 0x08, buf_va);            // program
            mem.write32(fs_va + 0x0C, count);             // attribCount
        }
        if (gx2_ && (buf_va || fs_va) && attribs_va && count > 0) {
            std::vector<Gx2AttribStreamInfo> streams;
            streams.reserve(count);
            for (uint32_t i = 0; i < count; ++i) {
                const uint32_t a = attribs_va + i * 32u;
                Gx2AttribStreamInfo s;
                s.location    = mem.read32(a + 0x00);
                s.buffer      = mem.read32(a + 0x04);
                s.offset      = mem.read32(a + 0x08);
                s.format      = mem.read32(a + 0x0C);
                s.endian_swap = mem.read32(a + 0x1C);
                streams.push_back(s);
            }
            gx2_->register_fetch_shader(buf_va ? buf_va : fs_va, std::move(streams));
        }
    };
    handlers_["gx2::GX2CalcFetchShaderSizeEx"] = [](PpcCpuState& ctx, GuestMemory&) {
        ctx.gpr[3] = std::max(64u, ctx.gpr[3] * 16u + 32u);
    };
    handlers_["gx2::GX2SetAttribBuffer"] = [this](PpcCpuState& ctx, GuestMemory&) {
        if (trace_hle_ && gx2_ && gx2_->stats().draw_calls < 4) {
            char b[160];
            std::snprintf(b, sizeof(b), "GX2SetAttribBuffer(slot=%u, sz=0x%X, stride=%u, buf=0x%X)", ctx.gpr[3], ctx.gpr[4], ctx.gpr[5], ctx.gpr[6]);
            Logger::info("GX2Trace", b);
        }
        if (gx2_) {
            gx2_->set_attrib_buffer(ctx.gpr[3], ctx.gpr[6], ctx.gpr[4], ctx.gpr[5]);
        }
    };
    handlers_["gx2::GX2SetVertexUniformReg"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        if (gx2_ && ctx.gpr[5]) {
            const uint32_t offset = ctx.gpr[3];
            const uint32_t count = std::min<uint32_t>(ctx.gpr[4], 256u);
            const uint32_t ptr = ctx.gpr[5];
            float vals[256];
            if (const uint8_t* raw = mem.translate(ptr, count * 4u)) [[likely]] {
                for (uint32_t i = 0; i < count; ++i) {
                    const uint32_t be = static_cast<uint32_t>(raw[i * 4 + 0]) << 24 |
                                        static_cast<uint32_t>(raw[i * 4 + 1]) << 16 |
                                        static_cast<uint32_t>(raw[i * 4 + 2]) << 8 |
                                        static_cast<uint32_t>(raw[i * 4 + 3]);
                    std::memcpy(&vals[i], &be, 4);
                }
            } else {
                for (uint32_t i = 0; i < count; ++i) vals[i] = mem.read_f32(ptr + i * 4);
            }
            gx2_->set_vertex_uniform_reg(offset, std::span<const float>(vals, count));
        }
    };
    handlers_["gx2::GX2SetPixelUniformReg"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        if (gx2_ && ctx.gpr[5]) {
            const uint32_t offset = ctx.gpr[3];
            const uint32_t count = std::min<uint32_t>(ctx.gpr[4], 256u);
            const uint32_t ptr = ctx.gpr[5];
            float vals[256];
            if (const uint8_t* raw = mem.translate(ptr, count * 4u)) [[likely]] {
                for (uint32_t i = 0; i < count; ++i) {
                    const uint32_t be = static_cast<uint32_t>(raw[i * 4 + 0]) << 24 |
                                        static_cast<uint32_t>(raw[i * 4 + 1]) << 16 |
                                        static_cast<uint32_t>(raw[i * 4 + 2]) << 8 |
                                        static_cast<uint32_t>(raw[i * 4 + 3]);
                    std::memcpy(&vals[i], &be, 4);
                }
            } else {
                for (uint32_t i = 0; i < count; ++i) vals[i] = mem.read_f32(ptr + i * 4);
            }
            gx2_->set_pixel_uniform_reg(offset, std::span<const float>(vals, count));
        }
    };
    handlers_["gx2::GX2SetVertexUniformBlock"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        if (gx2_ && ctx.gpr[5] && ctx.gpr[4] >= 4) {
            const uint32_t loc = ctx.gpr[3];
            const uint32_t sz = std::min<uint32_t>(ctx.gpr[4], 1024u);
            const uint32_t ptr = ctx.gpr[5];
            const uint32_t cnt = sz / 4u;
            if (loc == 0 || loc == 1) {
                float vals[256];
                if (const uint8_t* raw = mem.translate(ptr, cnt * 4u)) [[likely]] {
                    for (uint32_t i = 0; i < cnt; ++i) {
                        const uint32_t be = static_cast<uint32_t>(raw[i * 4 + 0]) << 24 |
                                            static_cast<uint32_t>(raw[i * 4 + 1]) << 16 |
                                            static_cast<uint32_t>(raw[i * 4 + 2]) << 8 |
                                            static_cast<uint32_t>(raw[i * 4 + 3]);
                        std::memcpy(&vals[i], &be, 4);
                    }
                } else {
                    for (uint32_t i = 0; i < cnt; ++i) vals[i] = mem.read_f32(ptr + i * 4);
                }
                gx2_->set_vertex_uniform_reg(loc * 64u, std::span<const float>(vals, cnt));
            }
        }
    };
    handlers_["gx2::GX2SetPixelUniformBlock"] = noop;
    handlers_["gx2::GX2SetPixelTexture"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        if (gx2_) gx2_->set_pixel_texture(mem, ctx.gpr[4], ctx.gpr[3]);
    };
    handlers_["gx2::GX2SetPixelSampler"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        if (gx2_) gx2_->set_pixel_sampler(mem, ctx.gpr[4], ctx.gpr[3]);
    };

    // GX2R Resource Buffer APIs (real guest-RAM allocation + lock/unlock)
    handlers_["gx2::GX2RSetAllocator"] = [this](PpcCpuState& ctx, GuestMemory&) {
        gx2r_alloc_fn_ = ctx.gpr[3];
        gx2r_free_fn_ = ctx.gpr[4];
    };
    handlers_["gx2::GX2RCreateBuffer"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        const uint32_t buf_va = ctx.gpr[3];
        if (!buf_va) { ctx.gpr[3] = 0; return; }
        const uint32_t flags     = mem.read32(buf_va + 0x00);
        const uint32_t elem_size = std::max(1u, mem.read32(buf_va + 0x04));
        const uint32_t elem_cnt  = std::max(1u, mem.read32(buf_va + 0x08));
        const uint32_t total     = std::min<uint32_t>(elem_size * elem_cnt, 16u * 1024u * 1024u);
        const uint32_t data_va   = heap_alloc(MEM2_HEAP_HANDLE, total, 256);
        mem.write32(buf_va + 0x0C, data_va);
        if (trace_hle_) {
            char b[160];
            std::snprintf(b, sizeof(b), "GX2RCreateBuffer(buf=0x%X, flags=0x%X, esz=%u, ecnt=%u) -> data=0x%X", buf_va, flags, elem_size, elem_cnt, data_va);
            Logger::info("GX2Trace", b);
        }
        ctx.gpr[3] = data_va ? 1u : 0u;
    };
    handlers_["gx2::GX2RCreateBufferUserMemory"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        const uint32_t buf_va = ctx.gpr[3];
        const uint32_t user_ptr = ctx.gpr[4];
        if (buf_va) mem.write32(buf_va + 0x0C, user_ptr);
        if (trace_hle_) {
            char b[160];
            std::snprintf(b, sizeof(b), "GX2RCreateBufferUserMemory(buf=0x%X, userPtr=0x%X)", buf_va, user_ptr);
            Logger::info("GX2Trace", b);
        }
        ctx.gpr[3] = 1;
    };
    handlers_["gx2::GX2RDestroyBufferEx"] = [](PpcCpuState& ctx, GuestMemory& mem) {
        if (ctx.gpr[3]) mem.write32(ctx.gpr[3] + 0x0C, 0);
    };
    handlers_["gx2::GX2RLockBufferEx"] = [](PpcCpuState& ctx, GuestMemory& mem) {
        const uint32_t buf_va = ctx.gpr[3];
        ctx.gpr[3] = buf_va ? mem.read32(buf_va + 0x0C) : 0;
    };
    handlers_["gx2::GX2RUnlockBufferEx"] = noop;
    handlers_["gx2::GX2RBufferExists"] = [](PpcCpuState& ctx, GuestMemory& mem) {
        const uint32_t buf_va = ctx.gpr[3];
        ctx.gpr[3] = (buf_va && mem.read32(buf_va + 0x0C) != 0) ? 1u : 0u;
    };
    handlers_["gx2::GX2RSetAttributeBuffer"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        // GX2RSetAttributeBuffer(GX2RBuffer* buf, uint32_t index, uint32_t stride, uint32_t offset)
        if (gx2_ && ctx.gpr[3]) {
            const uint32_t buf_va = ctx.gpr[3];
            const uint32_t elem_sz = mem.read32(buf_va + 0x04);
            const uint32_t elem_cnt = mem.read32(buf_va + 0x08);
            const uint32_t data_va = mem.read32(buf_va + 0x0C);
            const uint32_t offset = ctx.gpr[6];
            if (trace_hle_ && gx2_->stats().draw_calls < 4) {
                char b[192];
                std::snprintf(b, sizeof(b), "GX2RSetAttributeBuffer(buf=0x%X [f=0x%X esz=%u ecnt=%u data=0x%X], idx=%u, stride=%u, off=0x%X)",
                              buf_va, mem.read32(buf_va), elem_sz, elem_cnt, data_va, ctx.gpr[4], ctx.gpr[5], offset);
                Logger::info("GX2Trace", b);
            }
            gx2_->set_attrib_buffer(ctx.gpr[4], data_va + offset, elem_sz * elem_cnt, ctx.gpr[5]);
        }
    };
    handlers_["gx2::GX2RInvalidateBuffer"]   = noop;
    handlers_["gx2::GX2RCreateSurface"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        const uint32_t surf_va = ctx.gpr[3];
        if (!surf_va) { ctx.gpr[3] = 0; return; }
        const uint32_t w = std::max(1u, mem.read32(surf_va + 0x04));
        const uint32_t h = std::max(1u, mem.read32(surf_va + 0x08));
        const uint32_t d = std::max(1u, mem.read32(surf_va + 0x0C));
        const uint32_t fmt = mem.read32(surf_va + 0x14);
        const uint32_t pitch = (w + 63u) & ~63u;
        const uint32_t aligned_h = (h + 15u) & ~15u;
        const uint32_t img_size = std::min<uint32_t>(gx2_calc_surface_bytes(pitch, aligned_h, d, fmt), 64u * 1024u * 1024u);
        const uint32_t data_va = heap_alloc(MEM2_HEAP_HANDLE, img_size, 4096);
        mem.write32(surf_va + 0x20, img_size);
        mem.write32(surf_va + 0x24, data_va);
        mem.write32(surf_va + 0x28, 0);
        mem.write32(surf_va + 0x38, 0x1000u);
        mem.write32(surf_va + 0x3C, pitch);
        ctx.gpr[3] = data_va ? 1u : 0u;
    };
    handlers_["gx2::GX2RDestroySurfaceEx"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        if (ctx.gpr[3]) {
            const uint32_t data_va = mem.read32(ctx.gpr[3] + 0x24);
            if (data_va) heap_free(MEM2_HEAP_HANDLE, data_va);
            mem.write32(ctx.gpr[3] + 0x24, 0);
        }
    };
    handlers_["gx2::GX2RLockSurfaceEx"] = [](PpcCpuState& ctx, GuestMemory& mem) {
        const uint32_t surf_va = ctx.gpr[3];
        ctx.gpr[3] = surf_va ? mem.read32(surf_va + 0x24) : 0;
    };
    handlers_["gx2::GX2RUnlockSurfaceEx"] = noop;
    handlers_["gx2::GX2RInvalidateSurface"] = noop;

    handlers_["gx2::GX2GetSystemTVScanMode"] = [](PpcCpuState& ctx, GuestMemory&) { ctx.gpr[3] = 4; /* 720p */ };
    handlers_["gx2::GX2GetSystemTVAspectRatio"] = [](PpcCpuState& ctx, GuestMemory&) { ctx.gpr[3] = 1; /* 16:9 */ };
    handlers_["gx2::GX2GetSystemDRCMode"] = [](PpcCpuState& ctx, GuestMemory&) { ctx.gpr[3] = 1; /* Single DRC */ };
    handlers_["gx2::GX2GetSurfaceFormatBits"] = [](PpcCpuState& ctx, GuestMemory&) {
        const uint32_t fmt_base = ctx.gpr[3] & 0x3Fu;
        uint32_t bits = 32u;
        if (fmt_base == 0x31u || fmt_base == 0x34u) bits = 4u;        // BC1 / BC4 (4 bpp)
        else if (fmt_base == 0x32u || fmt_base == 0x33u || fmt_base == 0x35u || fmt_base == 0x01u) bits = 8u; // BC2/BC3/BC5/R8
        else if (fmt_base == 0x05u || fmt_base == 0x07u || fmt_base == 0x08u || fmt_base == 0x0Au || fmt_base == 0x0Bu) bits = 16u;
        else if (fmt_base == 0x1Fu || fmt_base == 0x1Du) bits = 64u;
        else if (fmt_base == 0x22u || fmt_base == 0x23u) bits = 128u;
        ctx.gpr[3] = bits;
    };
    handlers_["gx2::GX2GetSurfaceFormatBitsPerElement"] = handlers_["gx2::GX2GetSurfaceFormatBits"];
    handlers_["gx2::GX2CalcColorBufferAuxInfo"] = [](PpcCpuState& ctx, GuestMemory& mem) {
        if (ctx.gpr[4]) mem.write32(ctx.gpr[4], 0x1000u);
        if (ctx.gpr[5]) mem.write32(ctx.gpr[5], 0x1000u);
    };
    handlers_["gx2::GX2CopySurfaceEx"] = handlers_["gx2::GX2CopySurface"];
    handlers_["gx2::GX2ResolveAAColorBuffer"] = noop;
    handlers_["gx2::GX2ExpandDepthBuffer"] = noop;
    handlers_["gx2::GX2ConvertDepthBufferToTextureSurface"] = noop;
    handlers_["gx2::GX2SetRasterizerClipControl"] = noop;
    handlers_["gx2::GX2GetGPUTimeout"] = [](PpcCpuState& ctx, GuestMemory&) { ctx.gpr[3] = 10000u; };
    handlers_["gx2::GX2GetMiscParam"] = [](PpcCpuState& ctx, GuestMemory& mem) {
        if (ctx.gpr[4]) mem.write32(ctx.gpr[4], 0u);
        ctx.gpr[3] = 1u;
    };
    handlers_["gx2::GX2SetMiscParam"] = one;
    handlers_["gx2::GX2PrintGPUStatus"] = noop;
    handlers_["gx2::GX2SetStreamOutBuffer"] = noop;
    handlers_["gx2::GX2SetStreamOutContext"] = noop;
    handlers_["gx2::GX2SaveStreamOutContext"] = noop;
    // DMAE hardware memory copy engine (used by Unity / Affordable Space Adventures for GPU uploads!)
    handlers_["dmae::DMAECopyMem"] = [](PpcCpuState& ctx, GuestMemory& mem) {
        // DMAECopyMem(void* dst, const void* src, uint32_t numWords, DMAESwapMode swapMode)
        const uint32_t dst_va = ctx.gpr[3];
        const uint32_t src_va = ctx.gpr[4];
        const uint32_t words  = ctx.gpr[5];
        const uint32_t swap   = ctx.gpr[6];
        const uint32_t bytes  = words * 4u;
        if (dst_va && src_va && bytes > 0 && bytes <= 64u * 1024u * 1024u) {
            uint8_t* dst = mem.translate(dst_va, bytes);
            const uint8_t* src = mem.translate(src_va, bytes);
            if (dst && src) {
                if (swap == 1u) { // 16-bit swap
                    for (uint32_t i = 0; i + 1 < bytes; i += 2) {
                        dst[i] = src[i + 1]; dst[i + 1] = src[i];
                    }
                } else if (swap == 2u) { // 32-bit swap
                    for (uint32_t i = 0; i + 3 < bytes; i += 4) {
                        dst[i] = src[i + 3]; dst[i + 1] = src[i + 2];
                        dst[i + 2] = src[i + 1]; dst[i + 3] = src[i];
                    }
                } else {
                    std::memmove(dst, src, bytes);
                }
            }
        }
        static uint64_t dmae_ts = 1;
        const uint64_t ts = dmae_ts++;
        ctx.gpr[3] = static_cast<uint32_t>(ts >> 32);
        ctx.gpr[4] = static_cast<uint32_t>(ts & 0xFFFFFFFFu);
    };
    handlers_["dmae::DMAEWaitDone"] = one;
    handlers_["dmae::DMAEFillMem"] = [](PpcCpuState& ctx, GuestMemory& mem) {
        const uint32_t dst_va = ctx.gpr[3], val = ctx.gpr[4], words = ctx.gpr[5];
        for (uint32_t i = 0; i < words && i < 16u * 1024u * 1024u; ++i) {
            mem.write32(dst_va + i * 4u, val);
        }
        ctx.gpr[3] = 0; ctx.gpr[4] = 1;
    };
    handlers_["gx2::GX2SetTVBuffer"] = noop;
    handlers_["gx2::GX2SetDRCBuffer"] = noop;
    handlers_["gx2::GX2SetTVEnable"] = noop;
    handlers_["gx2::GX2SetDRCEnable"] = noop;
    handlers_["gx2::GX2SetTVScale"] = noop;
    handlers_["gx2::GX2SetDRCScale"] = noop;
    handlers_["gx2::GX2SetContextState"] = noop;
    handlers_["gx2::GX2SetupContextStateEx"] = noop;
    handlers_["gx2::GX2SetSwapInterval"] = noop;
    handlers_["gx2::GX2GetSwapStatus"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        if (ctx.gpr[3]) mem.write32(ctx.gpr[3], static_cast<uint32_t>(diag_.gx2_swaps));
        if (ctx.gpr[4]) mem.write32(ctx.gpr[4], static_cast<uint32_t>(diag_.gx2_swaps));
    };
    handlers_["gx2::GX2ClearColor"] = [this](PpcCpuState& ctx, GuestMemory&) {
        if (gx2_) {
            gx2_->set_clear_color(static_cast<float>(ctx.fpr[1].ps0),
                                  static_cast<float>(ctx.fpr[2].ps0),
                                  static_cast<float>(ctx.fpr[3].ps0),
                                  static_cast<float>(ctx.fpr[4].ps0));
        }
    };
    handlers_["gx2::GX2ClearDepthStencilEx"] = noop;
    handlers_["gx2::GX2ClearBuffersEx"] = [this](PpcCpuState& ctx, GuestMemory&) {
        if (gx2_) {
            gx2_->set_clear_color(static_cast<float>(ctx.fpr[1].ps0),
                                  static_cast<float>(ctx.fpr[2].ps0),
                                  static_cast<float>(ctx.fpr[3].ps0),
                                  static_cast<float>(ctx.fpr[4].ps0));
        }
    };
    handlers_["gx2::GX2SetViewport"] = [this](PpcCpuState& ctx, GuestMemory&) {
        if (gx2_) {
            Gx2Viewport vp;
            vp.x      = static_cast<float>(ctx.fpr[1].ps0);
            vp.y      = static_cast<float>(ctx.fpr[2].ps0);
            vp.width  = static_cast<float>(ctx.fpr[3].ps0);
            vp.height = static_cast<float>(ctx.fpr[4].ps0);
            vp.near_z = static_cast<float>(ctx.fpr[5].ps0);
            vp.far_z  = static_cast<float>(ctx.fpr[6].ps0);
            gx2_->set_viewport(vp);
        }
    };
    handlers_["gx2::GX2DrawEx"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        if (gx2_) {
            gx2_->submit_draw(mem, static_cast<Gx2PrimitiveMode>(ctx.gpr[3]), ctx.gpr[4], ctx.gpr[5], false, 0, 0);
        }
    };
    handlers_["gx2::GX2DrawIndexedEx"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        if (gx2_) {
            // GX2DrawIndexedEx(mode, count, indexType, indices, offset, numInstances)
            gx2_->submit_draw(mem, static_cast<Gx2PrimitiveMode>(ctx.gpr[3]), ctx.gpr[4], ctx.gpr[7],
                              true, ctx.gpr[5], ctx.gpr[6]);
        }
    };
    handlers_["gx2::GX2SwapScanBuffers"] = [this](PpcCpuState&, GuestMemory& mem) {
        diag_.gx2_swaps++;
        if (gx2_) gx2_->swap_scan_buffers();
        // Pump Wii U AX voices + app frame callback + final mix callback at exact 48 kHz (800 samples / 60 Hz frame)
        if (audio_ && audio_->is_active() && !in_audio_callback_ &&
            (ax_tv_final_mix_cb_ != 0 || ax_app_frame_cb_ != 0 || ax_frame_cb_ != 0 ||
             audio_->mixer().running_voice_count() > 0)) {
            in_audio_callback_ = true;
            if (ax_tv_final_mix_cb_ != 0 && !ax_mix_struct_va_) {
                ax_mix_struct_va_ = heap_alloc(FG_HEAP_HANDLE, 32, 16);
                ax_ch_ptrs_va_    = heap_alloc(FG_HEAP_HANDLE, 32, 16);
                ax_ch_bufs_va_    = heap_alloc(FG_HEAP_HANDLE, 6 * 144 * 4, 64);
                if (ax_mix_struct_va_ && ax_ch_ptrs_va_ && ax_ch_bufs_va_) {
                    for (uint32_t ch = 0; ch < 6; ++ch) {
                        mem.write32(ax_ch_ptrs_va_ + ch * 4, ax_ch_bufs_va_ + ch * 144 * 4);
                    }
                    // WUT AXDeviceFinalMixData layout: +0x00 data**, +0x04 numSamples, +0x06 channels, +0x08 channelsOut
                    mem.write32(ax_mix_struct_va_ + 0x00, ax_ch_ptrs_va_);
                    mem.write16(ax_mix_struct_va_ + 0x04, 144); // numSamples (3ms @ 48kHz)
                    mem.write16(ax_mix_struct_va_ + 0x06, 2);   // channels
                    mem.write16(ax_mix_struct_va_ + 0x08, 2);   // channelsOut
                    mem.write16(ax_mix_struct_va_ + 0x0A, 0);   // pad
                }
            }
            auto read_guest = [](void* user, uint32_t vaddr, size_t size) -> const uint8_t* {
                return static_cast<GuestMemory*>(user)->translate(vaddr, size);
            };
            int32_t mix_l[144];
            int32_t mix_r[144];
            int16_t stereo[144 * 2];
            ax_sample_accum_ += 800u;
            while (ax_sample_accum_ >= 144u) {
                ax_sample_accum_ -= 144u;
                if (guest_call_runner_) {
                    if (ax_app_frame_cb_ != 0) {
                        guest_call_runner_(ax_app_frame_cb_, 0, 0, 0, 0);
                    }
                    if (ax_frame_cb_ != 0 && ax_frame_cb_ != ax_app_frame_cb_) {
                        guest_call_runner_(ax_frame_cb_, 0, 0, 0, 0);
                    }
                }
                std::memset(mix_l, 0, sizeof(mix_l));
                std::memset(mix_r, 0, sizeof(mix_r));
                audio_->mixer().mix_frame(mix_l, mix_r, 144, read_guest, &mem);
                if (ax_tv_final_mix_cb_ != 0 && guest_call_runner_ &&
                    ax_mix_struct_va_ && ax_ch_ptrs_va_ && ax_ch_bufs_va_) {
                    const uint32_t ch0 = ax_ch_bufs_va_;
                    const uint32_t ch1 = ax_ch_bufs_va_ + 144u * 4u;
                    for (uint32_t i = 0; i < 144u; ++i) {
                        mem.write32(ch0 + i * 4u, static_cast<uint32_t>(mix_l[i]));
                        mem.write32(ch1 + i * 4u, static_cast<uint32_t>(mix_r[i]));
                    }
                    mem.write16(ax_mix_struct_va_ + 0x04, 144); // numSamples
                    mem.write16(ax_mix_struct_va_ + 0x06, 2);   // channels
                    mem.write16(ax_mix_struct_va_ + 0x08, 2);   // channelsOut
                    guest_call_runner_(ax_tv_final_mix_cb_, ax_mix_struct_va_, 0, 0, 0);
                    for (uint32_t i = 0; i < 144u; ++i) {
                        mix_l[i] = static_cast<int32_t>(mem.read32(ch0 + i * 4u));
                        mix_r[i] = static_cast<int32_t>(mem.read32(ch1 + i * 4u));
                    }
                }
                for (uint32_t i = 0; i < 144u; ++i) {
                    stereo[i * 2 + 0] = static_cast<int16_t>(std::clamp(mix_l[i], -32768, 32767));
                    stereo[i * 2 + 1] = static_cast<int16_t>(std::clamp(mix_r[i], -32768, 32767));
                }
                audio_->submit_pcm16(stereo, 144);
            }
            in_audio_callback_ = false;
        }
    };
    handlers_["gx2::GX2CopyColorBufferToScanBuffer"] = noop;
    handlers_["gx2::GX2Flush"] = noop;
    handlers_["gx2::GX2DrawDone"] = noop;
    handlers_["gx2::GX2WaitForVsync"] = [this](PpcCpuState&, GuestMemory&) {
        if (has_other_runnable_threads()) yield_requested_ = true;
    };
    handlers_["gx2::GX2WaitForFlip"] = one;
    handlers_["gx2::GX2Invalidate"] = [this](PpcCpuState& ctx, GuestMemory&) {
        if (gx2_) {
            const uint32_t mode = ctx.gpr[3];
            // Only bump texture validation epoch on GX2_INVALIDATE_MODE_TEXTURE (0x02) or ALL (0).
            // Do NOT trigger on 0x40 (GX2_INVALIDATE_MODE_CPU) — BADLAND flushes vertex buffers with 0x41 20x/frame!
            if (mode == 0u || (mode & 0x02u) != 0u) {
                gx2_->invalidate_textures();
            }
        }
    };
    handlers_["gx2::GX2SampleTopGPUCycle"] = [](PpcCpuState& ctx, GuestMemory& mem) {
        if (ctx.gpr[3]) mem.write64(ctx.gpr[3], 1000000ull);
    };
    handlers_["gx2::GX2SampleBottomGPUCycle"] = [](PpcCpuState& ctx, GuestMemory& mem) {
        if (ctx.gpr[3]) mem.write64(ctx.gpr[3], 1000000ull);
    };
}

void CafeOsRuntime::register_sndcore2() {
    auto zero = [](PpcCpuState& ctx, GuestMemory&) { ctx.gpr[3] = 0; };
    auto one  = [](PpcCpuState& ctx, GuestMemory&) { ctx.gpr[3] = 1; };
    for (const char* mod : {"sndcore2", "snd_core"}) {
        const std::string m(mod);
        handlers_[m + "::AXInit"] = zero;
        handlers_[m + "::AXInitWithParams"] = zero;
        handlers_[m + "::AXQuit"] = zero;
        handlers_[m + "::AXIsInit"] = one;
        handlers_[m + "::AXGetInputSamplesPerSec"] = [](PpcCpuState& ctx, GuestMemory&) { ctx.gpr[3] = 48000; };
        handlers_[m + "::AXRegisterFrameCallback"] = [this](PpcCpuState& ctx, GuestMemory&) {
            const uint32_t prev = ax_frame_cb_;
            ax_frame_cb_ = ctx.gpr[3];
            ctx.gpr[3] = prev;
        };
        handlers_[m + "::AXRegisterCallback"] = handlers_[m + "::AXRegisterFrameCallback"];
        handlers_[m + "::AXRegisterAppFrameCallback"] = [this](PpcCpuState& ctx, GuestMemory&) {
            ax_app_frame_cb_ = ctx.gpr[3];
            ctx.gpr[3] = 0;
        };
        handlers_[m + "::AXDeregisterAppFrameCallback"] = [this](PpcCpuState& ctx, GuestMemory&) {
            ax_app_frame_cb_ = 0;
            ctx.gpr[3] = 0;
        };
        handlers_[m + "::AXRegisterAuxCallback"] = zero;
        handlers_[m + "::AXGetAuxCallback"] = zero;
        handlers_[m + "::AXSetAuxReturnVolume"] = zero;
        handlers_[m + "::AXInitProfile"] = zero;
        handlers_[m + "::AXGetSwapProfile"] = zero;
        handlers_[m + "::AXSetPpcLoadLimit"] = zero;
        handlers_[m + "::AXSetDeviceLinearUpsampler"] = zero;
        handlers_[m + "::AXSetDeviceCompressor"] = zero;
        handlers_[m + "::AXSetDRCVSLC"] = zero;
        handlers_[m + "::AXSetDRCVSSpeakerPosition"] = zero;
        handlers_[m + "::AXSetDRCVSSurroundDepth"] = zero;
        handlers_[m + "::AXSetDRCVSDownmixBalance"] = zero;
        handlers_[m + "::AXSetDRCVSSurroundLevelGain"] = zero;
        handlers_[m + "::AXSetDRCVSOutputGain"] = zero;
        handlers_[m + "::AXSetMasterVolume"] = [this](PpcCpuState& ctx, GuestMemory&) {
            if (audio_) audio_->mixer().set_master_volume(static_cast<uint16_t>(ctx.gpr[3]));
            ctx.gpr[3] = 0;
        };
        handlers_[m + "::AXSetMode"] = zero;
        handlers_[m + "::AXRegisterDeviceFinalMixCallback"] = [this](PpcCpuState& ctx, GuestMemory&) {
            const uint32_t dev = ctx.gpr[3];
            const uint32_t cb = ctx.gpr[4];
            if (dev == 0) ax_tv_final_mix_cb_ = cb;
            else if (dev == 1) ax_drc_final_mix_cb_ = cb;
            ctx.gpr[3] = 0;
        };
        handlers_[m + "::AXGetDeviceFinalMixCallback"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
            const uint32_t dev = ctx.gpr[3];
            if (ctx.gpr[4]) mem.write32(ctx.gpr[4], (dev == 0) ? ax_tv_final_mix_cb_ : ax_drc_final_mix_cb_);
            ctx.gpr[3] = 0;
        };
        handlers_[m + "::AXRegisterExceedCallback"] = zero;
        auto acquire_voice_fn = [this](PpcCpuState& ctx, GuestMemory& mem) {
            const uint32_t voice_va = heap_alloc(FG_HEAP_HANDLE, 256, 16);
            if (voice_va) {
                const uint32_t idx = audio_ ? audio_->mixer().acquire_voice(voice_va) : 0u;
                mem.write32(voice_va + 0x00, idx);
                mem.write32(voice_va + 0x04, 0u); // state = stopped
            }
            ctx.gpr[3] = voice_va;
        };
        handlers_[m + "::AXAcquireVoice"] = acquire_voice_fn;
        handlers_[m + "::AXAcquireVoiceEx"] = acquire_voice_fn;
        handlers_[m + "::AXFreeVoice"] = [this](PpcCpuState& ctx, GuestMemory&) {
            if (audio_ && ctx.gpr[3]) audio_->mixer().free_voice(ctx.gpr[3]);
        };
        handlers_[m + "::AXSetMaxVoices"] = zero;
        handlers_[m + "::AXSetDefaultMixerSelect"] = zero;
        handlers_[m + "::AXGetDeviceMode"] = [](PpcCpuState& ctx, GuestMemory& mem) {
            if (ctx.gpr[4]) mem.write32(ctx.gpr[4], 0u); // Stereo
            ctx.gpr[3] = 0;
        };
        handlers_[m + "::AXSetDeviceRemixMatrix"] = zero;
        handlers_[m + "::AXSetDeviceUpsampleStage"] = zero;
        handlers_[m + "::AXGetDeviceUpsampleStage"] = zero;
        handlers_[m + "::AXSetDeviceVolume"] = zero;
        handlers_[m + "::AXSetDRCVSMode"] = zero;
        handlers_[m + "::AXGetDRCVSMode"] = zero;
        handlers_[m + "::AXVoiceBegin"] = [](PpcCpuState&, GuestMemory&) {};
        handlers_[m + "::AXVoiceEnd"] = [](PpcCpuState&, GuestMemory&) {};
        handlers_[m + "::AXSetVoiceState"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
            const uint32_t v = ctx.gpr[3];
            const uint32_t st = ctx.gpr[4];
            if (audio_ && v) audio_->mixer().set_voice_state(v, st);
            if (v) mem.write32(v + 0x04, st ? 1u : 0u);
        };
        handlers_[m + "::AXSetVoiceVe"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
            const uint32_t v = ctx.gpr[3];
            const uint32_t ve = ctx.gpr[4];
            if (audio_ && v && ve) audio_->mixer().set_voice_ve(v, mem.read16(ve + 0x00));
        };
        handlers_[m + "::AXSetVoiceOffsets"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
            const uint32_t v = ctx.gpr[3];
            const uint32_t off = ctx.gpr[4];
            if (audio_ && v && off) {
                audio_->mixer().set_voice_offsets(
                    v,
                    mem.read16(off + 0x00), // dataType (uint16_t)
                    mem.read16(off + 0x02), // loopingEnabled (uint16_t)
                    mem.read32(off + 0x04), // loopOffset
                    mem.read32(off + 0x08), // endOffset
                    mem.read32(off + 0x0C), // currentOffset
                    mem.read32(off + 0x10)  // data
                );
            }
        };
        handlers_[m + "::AXGetVoiceOffsets"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
            const uint32_t v = ctx.gpr[3];
            const uint32_t out = ctx.gpr[4];
            if (out) {
                uint32_t fmt = 0, loop_flag = 0, loop_off = 0, end_off = 0, cur_off = 0, data_va = 0;
                if (audio_ && v && audio_->mixer().get_voice_offsets(v, fmt, loop_flag, loop_off, end_off, cur_off, data_va)) {
                    mem.write16(out + 0x00, static_cast<uint16_t>(fmt));
                    mem.write16(out + 0x02, static_cast<uint16_t>(loop_flag));
                    mem.write32(out + 0x04, loop_off);
                    mem.write32(out + 0x08, end_off);
                    mem.write32(out + 0x0C, cur_off);
                    mem.write32(out + 0x10, data_va);
                } else if (uint8_t* p = mem.translate(out, 20)) {
                    std::memset(p, 0, 20);
                }
            }
        };
        handlers_[m + "::AXSetVoiceCurrentOffset"] = [this](PpcCpuState& ctx, GuestMemory&) {
            if (audio_ && ctx.gpr[3]) audio_->mixer().set_voice_current_offset(ctx.gpr[3], ctx.gpr[4]);
        };
        handlers_[m + "::AXSetVoiceEndOffset"] = [this](PpcCpuState& ctx, GuestMemory&) {
            if (audio_ && ctx.gpr[3]) audio_->mixer().set_voice_end_offset(ctx.gpr[3], ctx.gpr[4]);
        };
        handlers_[m + "::AXSetVoiceEndOffsetEx"] = [this](PpcCpuState& ctx, GuestMemory&) {
            if (audio_ && ctx.gpr[3]) {
                audio_->mixer().set_voice_end_offset(ctx.gpr[3], ctx.gpr[4]);
                if (ctx.gpr[5]) audio_->mixer().set_voice_samples_addr(ctx.gpr[3], ctx.gpr[5]);
            }
        };
        handlers_[m + "::AXSetVoiceLoopOffsetEx"] = [this](PpcCpuState& ctx, GuestMemory&) {
            if (audio_ && ctx.gpr[3]) {
                audio_->mixer().set_voice_loop_offset(ctx.gpr[3], ctx.gpr[4]);
                if (ctx.gpr[5]) audio_->mixer().set_voice_samples_addr(ctx.gpr[3], ctx.gpr[5]);
            }
        };
        handlers_[m + "::AXSetVoiceSamplesAddr"] = [this](PpcCpuState& ctx, GuestMemory&) {
            if (audio_ && ctx.gpr[3]) audio_->mixer().set_voice_samples_addr(ctx.gpr[3], ctx.gpr[4]);
        };
        handlers_[m + "::AXGetVoiceCurrentOffsetEx"] = [this](PpcCpuState& ctx, GuestMemory&) {
            ctx.gpr[3] = (audio_ && ctx.gpr[3]) ? audio_->mixer().get_voice_current_offset(ctx.gpr[3]) : 0u;
        };
        handlers_[m + "::AXGetVoiceLoopCount"] = [this](PpcCpuState& ctx, GuestMemory&) {
            ctx.gpr[3] = (audio_ && ctx.gpr[3]) ? audio_->mixer().get_voice_loop_count(ctx.gpr[3]) : 0u;
        };
        handlers_[m + "::AXSetVoiceSrc"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
            const uint32_t v = ctx.gpr[3];
            const uint32_t s = ctx.gpr[4];
            if (audio_ && v && s) {
                const float ratio = static_cast<float>(mem.read32(s + 0x00)) / 65536.0f;
                audio_->mixer().set_voice_src_ratio(v, ratio);
            }
        };
        handlers_[m + "::AXSetVoiceSrcRatio"] = [this](PpcCpuState& ctx, GuestMemory&) {
            if (audio_ && ctx.gpr[3]) {
                audio_->mixer().set_voice_src_ratio(ctx.gpr[3], static_cast<float>(ctx.fpr[1].ps0));
            }
            ctx.gpr[3] = 0;
        };
        handlers_[m + "::AXSetVoiceSrcType"] = [](PpcCpuState&, GuestMemory&) {};
        handlers_[m + "::AXSetVoiceDeviceMix"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
            const uint32_t v = ctx.gpr[3];
            const uint32_t dev = ctx.gpr[4];
            const uint32_t mix = ctx.gpr[6];
            if (audio_ && v && mix) {
                const size_t nch = (dev == 0) ? 6u : 4u;
                uint16_t vols[6]{};
                for (size_t ch = 0; ch < nch; ++ch) {
                    vols[ch] = mem.read16(mix + static_cast<uint32_t>(ch) * 16u);
                }
                audio_->mixer().set_voice_device_mix(v, dev, vols, nch);
            }
            ctx.gpr[3] = 0;
        };
        handlers_[m + "::AXSetVoiceAdpcm"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
            const uint32_t v = ctx.gpr[3];
            const uint32_t a = ctx.gpr[4];
            if (audio_ && v && a) {
                int16_t coefs[8][2]{};
                for (int i = 0; i < 8; ++i) {
                    coefs[i][0] = static_cast<int16_t>(mem.read16(a + static_cast<uint32_t>(i * 4)));
                    coefs[i][1] = static_cast<int16_t>(mem.read16(a + static_cast<uint32_t>(i * 4 + 2)));
                }
                const uint16_t gain = mem.read16(a + 0x20);
                const uint16_t pred_scale = mem.read16(a + 0x22);
                const int16_t yn1 = static_cast<int16_t>(mem.read16(a + 0x24));
                const int16_t yn2 = static_cast<int16_t>(mem.read16(a + 0x26));
                audio_->mixer().set_voice_adpcm(v, coefs, gain, pred_scale, yn1, yn2);
            }
        };
        handlers_[m + "::AXSetVoiceAdpcmLoop"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
            const uint32_t v = ctx.gpr[3];
            const uint32_t l = ctx.gpr[4];
            if (audio_ && v && l) {
                const uint16_t lps = mem.read16(l + 0x00);
                const int16_t lyn1 = static_cast<int16_t>(mem.read16(l + 0x02));
                const int16_t lyn2 = static_cast<int16_t>(mem.read16(l + 0x04));
                audio_->mixer().set_voice_adpcm_loop(v, lps, lyn1, lyn2);
            }
        };
        handlers_[m + "::AXSetVoiceLoop"] = [this](PpcCpuState& ctx, GuestMemory&) {
            if (audio_ && ctx.gpr[3]) audio_->mixer().set_voice_loop(ctx.gpr[3], ctx.gpr[4]);
        };
        handlers_[m + "::AXSetVoiceType"] = [](PpcCpuState&, GuestMemory&) {};
        handlers_[m + "::AXSetVoicePriority"] = [](PpcCpuState&, GuestMemory&) {};
        handlers_[m + "::AXSetVoiceMixerSelect"] = zero;
        handlers_[m + "::AXSetVoiceLpf"] = [](PpcCpuState&, GuestMemory&) {};
        handlers_[m + "::AXSetVoiceLpfCoefs"] = [](PpcCpuState&, GuestMemory&) {};
        handlers_[m + "::AXComputeLpfCoefs"] = [](PpcCpuState&, GuestMemory&) {};
        handlers_[m + "::AXSetVoiceBiquad"] = [](PpcCpuState&, GuestMemory&) {};
        handlers_[m + "::AXSetVoiceBiquadCoefs"] = [](PpcCpuState&, GuestMemory&) {};
        handlers_[m + "::AXSetVoiceRmtOn"] = [](PpcCpuState&, GuestMemory&) {};
        handlers_[m + "::AXSetVoiceRmtIIR"] = [](PpcCpuState&, GuestMemory&) {};
        handlers_[m + "::AXSetVoiceRmtIIRCoefs"] = [](PpcCpuState&, GuestMemory&) {};
        handlers_[m + "::AXRmtAdvancePtr"] = [](PpcCpuState&, GuestMemory&) {};
        handlers_[m + "::AXRmtGetSamples"] = zero;
        handlers_[m + "::AXRmtGetSamplesLeft"] = zero;
        handlers_[m + "::DRCVS_Process"] = zero;
        handlers_[m + "::DRCVS_SetOutputMode"] = zero;
        handlers_[m + "::AXDecodeAdpcmData"] = [](PpcCpuState& ctx, GuestMemory& mem) {
            // AXDecodeAdpcmData(int16_t* dst, uint32_t numSamples, const uint8_t* src, uint32_t srcOff, AXVoiceAdpcm* adpcm)
            const uint32_t dst_va = ctx.gpr[3];
            const uint32_t num_samples = ctx.gpr[4];
            const uint32_t src_va = ctx.gpr[5];
            const uint32_t src_off = ctx.gpr[6];
            const uint32_t adpcm_va = ctx.gpr[7];
            if (!dst_va || !src_va || !adpcm_va || num_samples == 0) return;
            const size_t src_bytes = static_cast<size_t>((src_off + num_samples * 2u) / 2u + 16u);
            const uint8_t* src_ptr = mem.translate(src_va, src_bytes);
            if (!src_ptr) return;
            int16_t coefs[8][2]{};
            for (int i = 0; i < 8; ++i) {
                coefs[i][0] = static_cast<int16_t>(mem.read16(adpcm_va + static_cast<uint32_t>(i * 4)));
                coefs[i][1] = static_cast<int16_t>(mem.read16(adpcm_va + static_cast<uint32_t>(i * 4 + 2)));
            }
            int16_t yn1 = static_cast<int16_t>(mem.read16(adpcm_va + 0x24));
            int16_t yn2 = static_cast<int16_t>(mem.read16(adpcm_va + 0x26));
            std::vector<int16_t> tmp(num_samples, 0);
            AxMixer::decode_adpcm_block(tmp.data(), num_samples, src_ptr, src_off, coefs, yn1, yn2);
            for (uint32_t i = 0; i < num_samples; ++i) {
                mem.write16(dst_va + i * 2u, static_cast<uint16_t>(tmp[i]));
            }
            mem.write16(adpcm_va + 0x24, static_cast<uint16_t>(yn1));
            mem.write16(adpcm_va + 0x26, static_cast<uint16_t>(yn2));
        };
        handlers_[m + "::AXIsVoiceRunning"] = [this](PpcCpuState& ctx, GuestMemory&) {
            ctx.gpr[3] = (audio_ && ctx.gpr[3] && audio_->mixer().is_voice_running(ctx.gpr[3])) ? 1u : 0u;
        };
        handlers_[m + "::AXUserBegin"] = [](PpcCpuState&, GuestMemory&) {};
        handlers_[m + "::AXUserEnd"] = [](PpcCpuState&, GuestMemory&) {};
        handlers_[m + "::AXUserIsProtected"] = zero;
    }
    handlers_["snd_user::AXFXSetHooks"] = [](PpcCpuState&, GuestMemory&) {};
    handlers_["snd_user::MIXInit"] = zero;
    handlers_["snd_user::MIXSetDeviceSoundMode"] = zero;
    handlers_["snd_user::MIXSetSoundMode"] = zero;
    handlers_["snd_user::MIXAssignChannel"] = zero;
    handlers_["snd_user::MIXReleaseChannel"] = zero;
    handlers_["snd_user::MIXInitInputControl"] = zero;
    handlers_["snd_user::MIXInitDeviceControl"] = zero;
    handlers_["snd_user::MIXSetDeviceFader"] = zero;
    handlers_["snd_user::MIXSetDeviceAux"] = zero;
    handlers_["snd_user::MIXSetInput"] = zero;
    handlers_["snd_user::MIXUpdateSettings"] = zero;
    handlers_["coreinit::OSIsAddressRangeDCValid"] = [](PpcCpuState& ctx, GuestMemory&) {
        const uint32_t addr = ctx.gpr[3];
        ctx.gpr[3] = (addr >= 0x02000000u && addr < 0xF8000000u) ? 1u : 0u;
    };
    handlers_["mic::MICUninit"] = zero;
    handlers_["nn_fp::ResultToErrorCode__Q2_2nn2fpFRCQ2_2nn6Result"] = zero;
    handlers_["nn_fp::ResultToErrorCode__Q2_2nn2fpFQ2_2nn6Result"] = zero;
    handlers_["nn_boss::Initialize__Q2_2nn4bossFv"] = zero;
    handlers_["nn_boss::Finalize__Q2_2nn4bossFv"] = zero;
    handlers_["nn_boss::Set__Q3_2nn4boss17PlayReportSettingFPCcUi"] = zero;
}

void CafeOsRuntime::register_proc_ui() {
    handlers_["proc_ui::ProcUIInit"] = [](PpcCpuState&, GuestMemory&) {};
    handlers_["proc_ui::ProcUIInitEx"] = [](PpcCpuState&, GuestMemory&) {};
    handlers_["proc_ui::ProcUIRegisterCallback"] = [](PpcCpuState&, GuestMemory&) {};
    handlers_["proc_ui::ProcUIProcessMessages"] = [this](PpcCpuState& ctx, GuestMemory&) {
        ctx.gpr[3] = proc_ui_running_ ? 0u : 3u;
    };
    handlers_["proc_ui::ProcUISubProcessMessages"] = handlers_["proc_ui::ProcUIProcessMessages"];
    handlers_["proc_ui::ProcUIShutdown"] = [this](PpcCpuState&, GuestMemory&) {
        proc_ui_running_ = false;
    };
    handlers_["sysapp::SYSCheckTitleExists"] = [](PpcCpuState& ctx, GuestMemory&) { ctx.gpr[3] = 1; };
    handlers_["sysapp::_SYSGetSystemApplicationTitleId"] = [](PpcCpuState& ctx, GuestMemory&) {
        ctx.gpr[3] = 0x00050010u;
        ctx.gpr[4] = 0x10040100u;
    };
    handlers_["sysapp::SYSLaunchMenu"] = [this](PpcCpuState&, GuestMemory&) { proc_ui_running_ = false; };
}

void CafeOsRuntime::register_nn_save() {
    auto zero = [](PpcCpuState& ctx, GuestMemory&) { ctx.gpr[3] = 0; };
    auto one  = [](PpcCpuState& ctx, GuestMemory&) { ctx.gpr[3] = 1; };
    handlers_["nn_save::SAVEInit"] = zero;
    handlers_["nn_save::SAVEShutdown"] = [](PpcCpuState&, GuestMemory&) {};
    handlers_["nn_save::SAVEInitSaveDir"] = [this](PpcCpuState& ctx, GuestMemory&) {
        const int slot = static_cast<int>(ctx.gpr[3] & 0xFFu);
        const std::string dir = resolve_host_save_path("", slot);
        if (!dir.empty()) {
            std::error_code ec;
            std::filesystem::create_directories(dir, ec);
            Logger::info("SAVE", "Initialized save directory: " + dir);
        }
        ctx.gpr[3] = 0;
    };
    handlers_["nn_save::SAVEGetSharedDataTitlePath"] = zero;
    handlers_["nn_save::SAVEGetSharedSaveDataPath"] = zero;

    auto do_save_open = [this](GuestMemory& mem, int slot, const std::string& path,
                               const std::string& mode, uint32_t out_handle_ptr) -> int32_t {
        const std::string host_path = resolve_host_save_path(path, slot);
        if (host_path.empty()) return -6;
        OpenFileHandle h;
        if (!open_host_save_handle(host_path, mode, h)) return -6;
        const uint32_t fd = next_fd_++;
        const size_t fsize = h.total_size;
        open_files_[fd] = std::move(h);
        if (out_handle_ptr) mem.write32(out_handle_ptr, fd);
        Logger::info("SAVE", "SAVEOpenFile slot=" + std::to_string(slot) + " '" + path +
                             "' (mode=" + mode + ", " + std::to_string(fsize) + " bytes) -> fd=" + std::to_string(fd));
        return 0;
    };

    handlers_["nn_save::SAVEOpenFile"] = [do_save_open](PpcCpuState& ctx, GuestMemory& mem) {
        // SAVEOpenFile(client, block, slotNo, path, mode, outHandle, flags)
        const int slot = static_cast<int>(ctx.gpr[5] & 0xFFu);
        const std::string path = mem.read_cstring(ctx.gpr[6]);
        const std::string mode = ctx.gpr[7] ? mem.read_cstring(ctx.gpr[7]) : "r";
        const uint32_t out_handle_ptr = ctx.gpr[8];
        ctx.gpr[3] = static_cast<uint32_t>(do_save_open(mem, slot, path, mode, out_handle_ptr));
    };
    handlers_["nn_save::SAVEOpenFileAsync"] = [this, do_save_open](PpcCpuState& ctx, GuestMemory& mem) {
        // SAVEOpenFileAsync(client, block, slotNo, path, mode, outHandle, flags, asyncData) -> r3..r10
        const uint32_t client_va = ctx.gpr[3], block_va = ctx.gpr[4];
        const int slot = static_cast<int>(ctx.gpr[5] & 0xFFu);
        const std::string path = mem.read_cstring(ctx.gpr[6]);
        const std::string mode = ctx.gpr[7] ? mem.read_cstring(ctx.gpr[7]) : "r";
        const uint32_t out_handle_ptr = ctx.gpr[8];
        const uint32_t async_va = ctx.gpr[10];
        const int32_t status = do_save_open(mem, slot, path, mode, out_handle_ptr);
        complete_fs_async(ctx, mem, client_va, block_va, async_va, status);
        ctx.gpr[3] = 0;
    };

    auto do_save_stat = [this](GuestMemory& mem, int slot, const std::string& path, uint32_t stat_ptr) -> int32_t {
        const std::string host_path = resolve_host_save_path(path, slot);
        if (host_path.empty()) return -6;
        namespace fs = std::filesystem;
        std::error_code ec;
        if (fs::is_directory(host_path, ec)) {
            if (stat_ptr) { mem.write32(stat_ptr + 0x00, 0x80000000u); mem.write32(stat_ptr + 0x10, 0u); }
            return 0;
        }
        if (fs::is_regular_file(host_path, ec)) {
            if (stat_ptr) {
                mem.write32(stat_ptr + 0x00, 0u);
                mem.write32(stat_ptr + 0x10, static_cast<uint32_t>(fs::file_size(host_path, ec)));
            }
            return 0;
        }
        return -6;
    };

    handlers_["nn_save::SAVEGetStat"] = [do_save_stat](PpcCpuState& ctx, GuestMemory& mem) {
        // SAVEGetStat(client, block, slotNo, path, outStat, flags)
        const int slot = static_cast<int>(ctx.gpr[5] & 0xFFu);
        const std::string path = mem.read_cstring(ctx.gpr[6]);
        ctx.gpr[3] = static_cast<uint32_t>(do_save_stat(mem, slot, path, ctx.gpr[7]));
    };
    handlers_["nn_save::SAVEGetStatAsync"] = [this, do_save_stat](PpcCpuState& ctx, GuestMemory& mem) {
        // SAVEGetStatAsync(client, block, slotNo, path, outStat, flags, asyncData) -> r3..r9
        const int slot = static_cast<int>(ctx.gpr[5] & 0xFFu);
        const std::string path = mem.read_cstring(ctx.gpr[6]);
        const int32_t status = do_save_stat(mem, slot, path, ctx.gpr[7]);
        complete_fs_async(ctx, mem, ctx.gpr[3], ctx.gpr[4], ctx.gpr[9], status);
        ctx.gpr[3] = 0;
    };
    handlers_["nn_save::SAVEMakeDir"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        const int slot = static_cast<int>(ctx.gpr[5] & 0xFFu);
        const std::string path = mem.read_cstring(ctx.gpr[6]);
        const std::string host_path = resolve_host_save_path(path, slot);
        if (!host_path.empty()) {
            std::error_code ec;
            std::filesystem::create_directories(host_path, ec);
        }
        ctx.gpr[3] = 0;
    };
    handlers_["nn_save::SAVEMakeDirAsync"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        const int slot = static_cast<int>(ctx.gpr[5] & 0xFFu);
        const std::string path = mem.read_cstring(ctx.gpr[6]);
        const std::string host_path = resolve_host_save_path(path, slot);
        if (!host_path.empty()) {
            std::error_code ec;
            std::filesystem::create_directories(host_path, ec);
        }
        complete_fs_async(ctx, mem, ctx.gpr[3], ctx.gpr[4], ctx.gpr[8], 0);
        ctx.gpr[3] = 0;
    };
    handlers_["nn_save::SAVEOpenDir"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        // SAVEOpenDir(client, block, slotNo, path, outHandle, flags)
        const int slot = static_cast<int>(ctx.gpr[5] & 0xFFu);
        const std::string path = mem.read_cstring(ctx.gpr[6]);
        const uint32_t out_handle_ptr = ctx.gpr[7];
        const std::string host_path = resolve_host_save_path(path, slot);
        namespace fs = std::filesystem;
        std::error_code ec;
        if (host_path.empty() || !fs::is_directory(host_path, ec)) {
            ctx.gpr[3] = static_cast<uint32_t>(-6);
            return;
        }
        OpenDirHandle dh;
        for (const auto& entry : fs::directory_iterator(host_path, ec)) {
            OpenDirHandle::Entry e;
            e.name = entry.path().filename().string();
            e.is_dir = entry.is_directory(ec);
            e.size = e.is_dir ? 0u : static_cast<uint32_t>(entry.file_size(ec));
            dh.entries.push_back(std::move(e));
        }
        const uint32_t fd = next_fd_++;
        open_dirs_[fd] = std::move(dh);
        if (out_handle_ptr) mem.write32(out_handle_ptr, fd);
        ctx.gpr[3] = 0;
    };
    handlers_["nn_save::SAVEOpenDirAsync"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        const int slot = static_cast<int>(ctx.gpr[5] & 0xFFu);
        const std::string path = mem.read_cstring(ctx.gpr[6]);
        const uint32_t out_handle_ptr = ctx.gpr[7];
        const std::string host_path = resolve_host_save_path(path, slot);
        namespace fs = std::filesystem;
        std::error_code ec;
        int32_t status = -6;
        if (!host_path.empty() && fs::is_directory(host_path, ec)) {
            OpenDirHandle dh;
            for (const auto& entry : fs::directory_iterator(host_path, ec)) {
                OpenDirHandle::Entry e;
                e.name = entry.path().filename().string();
                e.is_dir = entry.is_directory(ec);
                e.size = e.is_dir ? 0u : static_cast<uint32_t>(entry.file_size(ec));
                dh.entries.push_back(std::move(e));
            }
            const uint32_t fd = next_fd_++;
            open_dirs_[fd] = std::move(dh);
            if (out_handle_ptr) mem.write32(out_handle_ptr, fd);
            status = 0;
        }
        complete_fs_async(ctx, mem, ctx.gpr[3], ctx.gpr[4], ctx.gpr[9], status);
        ctx.gpr[3] = 0;
    };
    handlers_["nn_save::SAVECloseDir"] = [this](PpcCpuState& ctx, GuestMemory&) {
        open_dirs_.erase(ctx.gpr[5]);
        ctx.gpr[3] = 0;
    };
    handlers_["nn_save::SAVEGetFreeSpaceSize"] = [](PpcCpuState& ctx, GuestMemory& mem) {
        // SAVEGetFreeSpaceSize(client, block, slot, outFreeSize64, flags)
        if (ctx.gpr[6]) mem.write64(ctx.gpr[6], 64ull * 1024ull * 1024ull);
        ctx.gpr[3] = 0;
    };
    handlers_["nn_save::SAVEGetFreeSpaceSizeAsync"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        if (ctx.gpr[6]) mem.write64(ctx.gpr[6], 64ull * 1024ull * 1024ull);
        complete_fs_async(ctx, mem, ctx.gpr[3], ctx.gpr[4], ctx.gpr[8], 0);
        ctx.gpr[3] = 0;
    };
    handlers_["nn_save::SAVEFlushQuota"] = [this](PpcCpuState& ctx, GuestMemory&) {
        for (const auto& [fd, f] : open_files_) {
            if (f.is_host_save && f.writable) flush_host_save_handle(f);
        }
        ctx.gpr[3] = 0;
    };
    handlers_["nn_save::SAVEFlushQuotaAsync"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        for (const auto& [fd, f] : open_files_) {
            if (f.is_host_save && f.writable) flush_host_save_handle(f);
        }
        complete_fs_async(ctx, mem, ctx.gpr[3], ctx.gpr[4], ctx.gpr[7], 0);
        ctx.gpr[3] = 0;
    };
    handlers_["nn_save::SAVERemove"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        const int slot = static_cast<int>(ctx.gpr[5] & 0xFFu);
        const std::string path = mem.read_cstring(ctx.gpr[6]);
        const std::string host_path = resolve_host_save_path(path, slot);
        if (!host_path.empty()) {
            std::error_code ec;
            std::filesystem::remove_all(host_path, ec);
        }
        ctx.gpr[3] = 0;
    };
    handlers_["nn_save::SAVERemoveAsync"] = [this](PpcCpuState& ctx, GuestMemory& mem) {
        const int slot = static_cast<int>(ctx.gpr[5] & 0xFFu);
        const std::string path = mem.read_cstring(ctx.gpr[6]);
        const std::string host_path = resolve_host_save_path(path, slot);
        if (!host_path.empty()) {
            std::error_code ec;
            std::filesystem::remove_all(host_path, ec);
        }
        complete_fs_async(ctx, mem, ctx.gpr[3], ctx.gpr[4], ctx.gpr[8], 0);
        ctx.gpr[3] = 0;
    };
    handlers_["nn_act::Initialize__Q2_2nn3actFv"] = zero;
    handlers_["nn_act::Finalize__Q2_2nn3actFv"] = zero;
    handlers_["nn_act::GetErrorCode__Q2_2nn3actFRCQ2_2nn6Result"] = zero;
    handlers_["nn_act::GetNumOfAccounts__Q2_2nn3actFv"] = one;
    handlers_["nn_act::GetSlotNo__Q2_2nn3actFv"] = one;
    handlers_["nn_act::IsSlotOccupied__Q2_2nn3actFUc"] = one;
    handlers_["nn_act::IsNetworkAccount__Q2_2nn3actFv"] = zero;
    handlers_["nn_act::IsNetworkAccountEx__Q2_2nn3actFUc"] = zero;
    handlers_["nn_act::GetPersistentId__Q2_2nn3actFv"] = [](PpcCpuState& ctx, GuestMemory&) { ctx.gpr[3] = 0x80000001u; };
    handlers_["nn_act::GetPrincipalId__Q2_2nn3actFv"]  = [](PpcCpuState& ctx, GuestMemory&) { ctx.gpr[3] = 0x10000001u; };
    handlers_["nn_act::GetPrincipalIdEx__Q2_2nn3actFPUiUc"] = [](PpcCpuState& ctx, GuestMemory& mem) {
        if (ctx.gpr[3]) mem.write32(ctx.gpr[3], 0x10000001u);
        ctx.gpr[3] = 0;
    };
    handlers_["nn_act::GetSimpleAddressIdEx__Q2_2nn3actFPUiUc"] = [](PpcCpuState& ctx, GuestMemory& mem) {
        if (ctx.gpr[3]) mem.write32(ctx.gpr[3], 0x00000001u);
        ctx.gpr[3] = 0;
    };
    handlers_["nn_act::GetTransferableIdEx__Q2_2nn3actFPULUiUc"] = [](PpcCpuState& ctx, GuestMemory& mem) {
        if (ctx.gpr[3]) mem.write64(ctx.gpr[3], 0x0000000000000001ull);
        ctx.gpr[3] = 0;
    };
    handlers_["nn_act::GetMiiEx__Q2_2nn3actFP12FFLStoreDataUc"] = [](PpcCpuState& ctx, GuestMemory& mem) {
        if (ctx.gpr[3]) { if (uint8_t* p = mem.translate(ctx.gpr[3], 96)) std::memset(p, 0, 96); }
        ctx.gpr[3] = 0;
    };
    handlers_["nn_act::GetUuid__Q2_2nn3actFP7ACTUuid"] = [](PpcCpuState& ctx, GuestMemory& mem) {
        if (ctx.gpr[3]) {
            for (uint32_t i = 0; i < 16; ++i) mem.write8(ctx.gpr[3] + i, static_cast<uint8_t>(0x10 + i));
        }
        ctx.gpr[3] = 0;
    };
    handlers_["nn_act::GetUuidEx__Q2_2nn3actFP7ACTUuidUc"] = handlers_["nn_act::GetUuid__Q2_2nn3actFP7ACTUuid"];
    handlers_["nn_act::GetAccountId__Q2_2nn3actFPc"] = [](PpcCpuState& ctx, GuestMemory& mem) {
        if (ctx.gpr[3]) mem.write8(ctx.gpr[3], 0);
        ctx.gpr[3] = 0;
    };
    handlers_["nn_act::GetMiiName__Q2_2nn3actFPw"] = [](PpcCpuState& ctx, GuestMemory& mem) {
        if (ctx.gpr[3]) {
            const char16_t name[] = u"UNative";
            for (uint32_t i = 0; i < 8; ++i) mem.write16(ctx.gpr[3] + i * 2, static_cast<uint16_t>(name[i]));
        }
        ctx.gpr[3] = 0;
    };
    handlers_["nn_ac::Initialize__Q2_2nn2acFv"] = zero;
    handlers_["nn_ac::Finalize__Q2_2nn2acFv"] = zero;
    handlers_["nn_ac::Connect__Q2_2nn2acFv"] = [](PpcCpuState& ctx, GuestMemory&) { ctx.gpr[3] = static_cast<uint32_t>(-1); /* offline */ };
    handlers_["nn_ac::ConnectAsync__Q2_2nn2acFv"] = zero; // Async accepted; GetConnectStatus reports Offline (0)
    handlers_["nn_ac::Close__Q2_2nn2acFv"] = zero;
    handlers_["nn_ac::GetStatus__Q2_2nn2acFPQ3_2nn2ac6Status"] = [](PpcCpuState& ctx, GuestMemory& mem) {
        if (ctx.gpr[3]) mem.write32(ctx.gpr[3], 0); // Offline
        ctx.gpr[3] = 0;
    };
    handlers_["nn_ac::GetLastErrorCode__Q2_2nn2acFPUi"] = [](PpcCpuState& ctx, GuestMemory& mem) {
        if (ctx.gpr[3]) mem.write32(ctx.gpr[3], 0);
        ctx.gpr[3] = 0;
    };
    handlers_["nn_ac::IsApplicationConnected__Q2_2nn2acFPb"] = [](PpcCpuState& ctx, GuestMemory& mem) {
        if (ctx.gpr[3]) mem.write8(ctx.gpr[3], 0);
        ctx.gpr[3] = 0;
    };
    handlers_["nn_fp::Initialize__Q2_2nn2fpFv"] = zero;
    handlers_["nn_fp::Finalize__Q2_2nn2fpFv"]   = zero;
    handlers_["nn_fp::IsInitialized__Q2_2nn2fpFv"] = one;
    handlers_["nsysnet::socket_lib_init"]   = zero;
    handlers_["nsysnet::socket_lib_finish"] = zero;
    handlers_["nsysnet::NSSLInit"]          = zero;
    handlers_["nsysnet::NSSLCreateContext"] = one;
    handlers_["nlibcurl::curl_global_init"] = zero;
    handlers_["nlibcurl::curl_version_info"] = zero;
    handlers_["nsyskbd::KBDInit"]           = zero;
    handlers_["nsyskbd::KBDInitRegionUS"]   = zero;
    handlers_["nn_ac::GetConnectStatus__Q2_2nn2acFPQ3_2nn2ac6Status"] = [](PpcCpuState& ctx, GuestMemory& mem) {
        if (ctx.gpr[3]) mem.write32(ctx.gpr[3], 0); // Offline
        ctx.gpr[3] = 0;
    };
    handlers_["vpadbase::VPADBASEGetHeadphoneStatus"] = zero;
    handlers_["padscore::KPADDisableDPD"]   = zero;
    handlers_["mic::MICInit"]               = zero;
    handlers_["nn_aoc::AOC_Initialize"]     = zero;
    handlers_["nn_aoc::AOC_DebugRealDeviceAccess"] = zero;
    handlers_["nn_aoc::AOC_CalculateWorkBufferSize"] = [](PpcCpuState& ctx, GuestMemory&) {
        ctx.gpr[3] = 0x1000u;
    };
    handlers_["nn_aoc::AOC_ListTitle"] = [](PpcCpuState& ctx, GuestMemory& mem) {
        // AOC_ListTitle(uint32_t* numTitles, AOC_Title* titles, uint32_t maxTitles, void* workBuf, uint32_t workBufSize)
        if (ctx.gpr[3]) mem.write32(ctx.gpr[3], 0u);
        ctx.gpr[3] = 0;
    };
    handlers_["nn_aoc::AOC_OpenTitle"]      = [](PpcCpuState& ctx, GuestMemory&) { ctx.gpr[3] = static_cast<uint32_t>(-1); };
    handlers_["nn_aoc::AOC_CloseTitle"]     = zero;
    handlers_["nn_aoc::AOC_GetErrorCode"]   = zero;
    handlers_["nn_aoc::AOC_GetPurchaseInfo"] = [](PpcCpuState& ctx, GuestMemory&) { ctx.gpr[3] = static_cast<uint32_t>(-1); };
}

} // namespace unative
