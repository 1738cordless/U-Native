#include "unative/common/tga.hpp"

#include <algorithm>
#include <cstring>

namespace unative {

Result<DecodedImageRGBA> decode_tga_rgba(std::span<const uint8_t> bytes) {
    if (bytes.size() < 18) {
        return Result<DecodedImageRGBA>::err("TGA buffer too small (< 18 bytes)");
    }

    const uint8_t id_length = bytes[0];
    const uint8_t color_map_type = bytes[1];
    const uint8_t image_type = bytes[2];
    const uint16_t width = static_cast<uint16_t>(bytes[12] | (bytes[13] << 8));
    const uint16_t height = static_cast<uint16_t>(bytes[14] | (bytes[15] << 8));
    const uint8_t bpp = bytes[16];
    const uint8_t descriptor = bytes[17];

    if (color_map_type != 0) {
        return Result<DecodedImageRGBA>::err("Color-mapped TGA images are not supported");
    }
    if (image_type != 2 && image_type != 10) {
        return Result<DecodedImageRGBA>::err("Unsupported TGA image type (expected uncompressed or RLE true-color)");
    }
    if (bpp != 24 && bpp != 32) {
        return Result<DecodedImageRGBA>::err("Unsupported TGA bit depth (expected 24 or 32 bpp)");
    }
    if (width == 0 || height == 0 || width > 4096 || height > 4096) {
        return Result<DecodedImageRGBA>::err("Invalid TGA dimensions");
    }

    const size_t bytes_per_pixel = bpp / 8;
    const size_t pixel_count = static_cast<size_t>(width) * static_cast<size_t>(height);
    size_t offset = 18 + id_length;
    if (offset > bytes.size()) {
        return Result<DecodedImageRGBA>::err("TGA header ID extends past buffer");
    }

    std::vector<uint8_t> raw_rgba(pixel_count * 4);
    auto write_pixel = [&](size_t idx, const uint8_t* src) {
        raw_rgba[idx * 4 + 0] = src[2]; // R (TGA stores BGR/BGRA)
        raw_rgba[idx * 4 + 1] = src[1]; // G
        raw_rgba[idx * 4 + 2] = src[0]; // B
        raw_rgba[idx * 4 + 3] = (bytes_per_pixel == 4) ? src[3] : 255;
    };

    if (image_type == 2) {
        if (offset + pixel_count * bytes_per_pixel > bytes.size()) {
            return Result<DecodedImageRGBA>::err("Truncated uncompressed TGA pixel data");
        }
        for (size_t i = 0; i < pixel_count; ++i) {
            write_pixel(i, &bytes[offset + i * bytes_per_pixel]);
        }
    } else {
        size_t px = 0;
        while (px < pixel_count) {
            if (offset >= bytes.size()) {
                return Result<DecodedImageRGBA>::err("Truncated RLE TGA packet header");
            }
            const uint8_t header = bytes[offset++];
            const size_t count = static_cast<size_t>(header & 0x7F) + 1;
            if (px + count > pixel_count) {
                return Result<DecodedImageRGBA>::err("RLE TGA packet overflows image dimensions");
            }
            if (header & 0x80) {
                if (offset + bytes_per_pixel > bytes.size()) {
                    return Result<DecodedImageRGBA>::err("Truncated RLE TGA run pixel");
                }
                const uint8_t* src = &bytes[offset];
                offset += bytes_per_pixel;
                for (size_t i = 0; i < count; ++i) {
                    write_pixel(px++, src);
                }
            } else {
                if (offset + count * bytes_per_pixel > bytes.size()) {
                    return Result<DecodedImageRGBA>::err("Truncated RLE TGA literal run");
                }
                for (size_t i = 0; i < count; ++i) {
                    write_pixel(px++, &bytes[offset]);
                    offset += bytes_per_pixel;
                }
            }
        }
    }

    // Bit 5 of descriptor = origin in upper-left (1) vs lower-left (0)
    const bool top_left_origin = (descriptor & 0x20) != 0;
    if (!top_left_origin) {
        const size_t row_bytes = static_cast<size_t>(width) * 4;
        std::vector<uint8_t> tmp(row_bytes);
        for (uint32_t y = 0; y < height / 2; ++y) {
            uint8_t* top_row = &raw_rgba[y * row_bytes];
            uint8_t* bot_row = &raw_rgba[(height - 1 - y) * row_bytes];
            std::memcpy(tmp.data(), top_row, row_bytes);
            std::memcpy(top_row, bot_row, row_bytes);
            std::memcpy(bot_row, tmp.data(), row_bytes);
        }
    }

    DecodedImageRGBA img;
    img.width = width;
    img.height = height;
    img.pixels = std::move(raw_rgba);
    return Result<DecodedImageRGBA>::ok(std::move(img));
}

} // namespace unative
