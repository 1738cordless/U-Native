#pragma once

#include <bit>
#include <cstdint>
#include <cstring>

namespace unative {

[[nodiscard]] inline constexpr uint16_t bswap16(uint16_t v) noexcept {
#if defined(__GNUC__) || defined(__clang__)
    return __builtin_bswap16(v);
#elif defined(_MSC_VER)
    return _byteswap_ushort(v);
#else
    return static_cast<uint16_t>((v << 8) | (v >> 8));
#endif
}

[[nodiscard]] inline constexpr uint32_t bswap32(uint32_t v) noexcept {
#if defined(__GNUC__) || defined(__clang__)
    return __builtin_bswap32(v);
#elif defined(_MSC_VER)
    return _byteswap_ulong(v);
#else
    return ((v & 0x000000FFu) << 24) |
           ((v & 0x0000FF00u) << 8)  |
           ((v & 0x00FF0000u) >> 8)  |
           ((v & 0xFF000000u) >> 24);
#endif
}

[[nodiscard]] inline constexpr uint64_t bswap64(uint64_t v) noexcept {
#if defined(__GNUC__) || defined(__clang__)
    return __builtin_bswap64(v);
#elif defined(_MSC_VER)
    return _byteswap_uint64(v);
#else
    return ((v & 0x00000000000000FFull) << 56) |
           ((v & 0x000000000000FF00ull) << 40) |
           ((v & 0x0000000000FF0000ull) << 24) |
           ((v & 0x00000000FF000000ull) << 8)  |
           ((v & 0x000000FF00000000ull) >> 8)  |
           ((v & 0x0000FF0000000000ull) >> 24) |
           ((v & 0x00FF000000000000ull) >> 40) |
           ((v & 0xFF00000000000000ull) >> 56);
#endif
}

[[nodiscard]] inline uint16_t read_be16(const uint8_t* ptr) noexcept {
    uint16_t raw{};
    std::memcpy(&raw, ptr, sizeof(raw));
    if constexpr (std::endian::native == std::endian::little) {
        return bswap16(raw);
    }
    return raw;
}

[[nodiscard]] inline uint32_t read_be32(const uint8_t* ptr) noexcept {
    uint32_t raw{};
    std::memcpy(&raw, ptr, sizeof(raw));
    if constexpr (std::endian::native == std::endian::little) {
        return bswap32(raw);
    }
    return raw;
}

[[nodiscard]] inline uint64_t read_be64(const uint8_t* ptr) noexcept {
    uint64_t raw{};
    std::memcpy(&raw, ptr, sizeof(raw));
    if constexpr (std::endian::native == std::endian::little) {
        return bswap64(raw);
    }
    return raw;
}

[[nodiscard]] inline float read_be_f32(const uint8_t* ptr) noexcept {
    return std::bit_cast<float>(read_be32(ptr));
}

[[nodiscard]] inline double read_be_f64(const uint8_t* ptr) noexcept {
    return std::bit_cast<double>(read_be64(ptr));
}

inline void write_be16(uint8_t* ptr, uint16_t v) noexcept {
    if constexpr (std::endian::native == std::endian::little) {
        v = bswap16(v);
    }
    std::memcpy(ptr, &v, sizeof(v));
}

inline void write_be32(uint8_t* ptr, uint32_t v) noexcept {
    if constexpr (std::endian::native == std::endian::little) {
        v = bswap32(v);
    }
    std::memcpy(ptr, &v, sizeof(v));
}

inline void write_be64(uint8_t* ptr, uint64_t v) noexcept {
    if constexpr (std::endian::native == std::endian::little) {
        v = bswap64(v);
    }
    std::memcpy(ptr, &v, sizeof(v));
}

inline void write_be_f32(uint8_t* ptr, float v) noexcept {
    write_be32(ptr, std::bit_cast<uint32_t>(v));
}

inline void write_be_f64(uint8_t* ptr, double v) noexcept {
    write_be64(ptr, std::bit_cast<uint64_t>(v));
}

} // namespace unative
