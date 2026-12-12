#pragma once

#include <array>
#include <cstdint>

namespace unative {

struct PairedSingle {
    double ps0 = 0.0;
    double ps1 = 0.0;
};

// Architectural state of a single IBM PowerPC 750CL (Wii U Espresso) hardware thread.
struct alignas(64) PpcCpuState {
    std::array<uint32_t, 32> gpr{};
    std::array<PairedSingle, 32> fpr{};
    uint32_t cr = 0;      // 8 x 4-bit condition register fields (CR0..CR7)
    uint32_t lr = 0;      // Link Register
    uint32_t ctr = 0;     // Count Register
    uint32_t xer = 0;     // Fixed-Point Exception Register (SO=31, OV=30, CA=29)
    uint32_t fpscr = 0;   // Floating-Point Status & Control Register
    uint32_t pc = 0;      // Current Program Counter (32-bit guest VA)
    std::array<uint32_t, 8> gqr{}; // Paired-singles quantization registers

    // Atomic reservation state for lwarx / stwcx.
    bool reserve_valid = false;
    uint32_t reserve_addr = 0;

    // Runtime control flags
    bool halted = false;
    uint64_t instructions_executed = 0;

    inline void set_cr_field(uint32_t field, uint32_t bits) noexcept {
        const uint32_t shift = (7u - (field & 7u)) * 4u;
        cr = (cr & ~(0xFu << shift)) | ((bits & 0xFu) << shift);
    }

    [[nodiscard]] inline uint32_t get_cr_bit(uint32_t bit) const noexcept {
        return (cr >> (31u - (bit & 31u))) & 1u;
    }

    inline void set_cr_bit(uint32_t bit, uint32_t val) noexcept {
        const uint32_t shift = 31u - (bit & 31u);
        cr = (cr & ~(1u << shift)) | ((val & 1u) << shift);
    }

    inline void set_cr_signed(uint32_t field, int32_t a, int32_t b) noexcept {
        uint32_t bits = (xer >> 31) & 1u; // SO
        if (a < b)      bits |= 0x8u;     // LT
        else if (a > b) bits |= 0x4u;     // GT
        else            bits |= 0x2u;     // EQ
        set_cr_field(field, bits);
    }

    inline void set_cr_unsigned(uint32_t field, uint32_t a, uint32_t b) noexcept {
        uint32_t bits = (xer >> 31) & 1u; // SO
        if (a < b)      bits |= 0x8u;     // LT
        else if (a > b) bits |= 0x4u;     // GT
        else            bits |= 0x2u;     // EQ
        set_cr_field(field, bits);
    }

    inline void set_cr0(uint32_t result) noexcept {
        set_cr_signed(0, static_cast<int32_t>(result), 0);
    }

    inline void set_carry(bool c) noexcept {
        if (c) xer |= (1u << 29);
        else   xer &= ~(1u << 29);
    }

    [[nodiscard]] inline uint32_t carry() const noexcept {
        return (xer >> 29) & 1u;
    }
};

} // namespace unative
