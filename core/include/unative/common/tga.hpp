#pragma once

#include <cstdint>
#include <span>
#include <vector>
#include "unative/common/types.hpp"

namespace unative {

struct DecodedImageRGBA {
    uint32_t width = 0;
    uint32_t height = 0;
    std::vector<uint8_t> pixels; // Tightly packed RGBA8888
};

// Decodes uncompressed or RLE-compressed 24-bit/32-bit TGA images (such as Wii U meta/iconTex.tga).
Result<DecodedImageRGBA> decode_tga_rgba(std::span<const uint8_t> bytes);

} // namespace unative
