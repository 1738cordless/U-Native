#pragma once

#include <cstdint>
#include <functional>
#include <istream>
#include <memory>
#include <string>
#include <unordered_map>
#include <vector>
#include "unative/common/tga.hpp"
#include "unative/common/types.hpp"

class ZArchiveReader;

namespace unative {

struct WuaTitleMetadata {
    std::string title_id;         // 16-char hex, e.g. "00050000101C9400"
    std::string title_name;       // Long English title from meta.xml
    std::string short_name;       // Short title from meta.xml
    std::string publisher;        // Publisher from meta.xml
    std::string product_code;     // e.g. "WUP-P-ALZE"
    uint32_t title_version = 0;   // Highest overlaid version (base or update)
    uint32_t sdk_version = 0;     // Cafe SDK version from meta.xml
    bool has_update = false;
    bool has_dlc = false;
    std::string main_rpx_path;    // Virtual path inside WUA (resolved with update overlay)
    std::vector<std::string> rpl_paths;
};

// Clean-room reader for Wii U Archive (.wua) files built on Exzap's MIT-0 ZArchive.
// Automatically resolves Base (00050000) + Update (0005000e) + DLC (0005000c) overlays.
class WuaArchive {
public:
    WuaArchive();
    ~WuaArchive();

    WuaArchive(const WuaArchive&) = delete;
    WuaArchive& operator=(const WuaArchive&) = delete;
    WuaArchive(WuaArchive&&) noexcept;
    WuaArchive& operator=(WuaArchive&&) noexcept;

    VoidResult open(const std::string& file_path);
    VoidResult open_from_stream(std::unique_ptr<std::istream> stream, const std::string& display_name);
    // Takes ownership of a POSIX file descriptor (ideal for zero-copy Android SAF content:// URIs).
    VoidResult open_from_fd(int fd, const std::string& display_name);
    // Opens an already-unpacked standalone build directory containing code/, content/, meta/.
    VoidResult open_directory(const std::string& dir_path);
    void close();
    [[nodiscard]] bool is_open() const noexcept { return reader_ != nullptr || !dir_root_.empty(); }
    [[nodiscard]] bool is_directory_backed() const noexcept { return !dir_root_.empty(); }
    [[nodiscard]] const std::string& directory_root() const noexcept { return dir_root_; }

    using ExtractProgressFn = std::function<void(
        uint64_t files_done, uint64_t files_total,
        uint64_t bytes_done, uint64_t bytes_total,
        const std::string& current_file)>;

    // Extracts all overlaid base + update + DLC files from an opened .wua into a standalone build directory.
    VoidResult extract_to_directory(const std::string& out_dir, const ExtractProgressFn& on_progress = {}) const;

    [[nodiscard]] const WuaTitleMetadata& metadata() const noexcept { return metadata_; }
    [[nodiscard]] const std::string& source_path() const noexcept { return source_path_; }

    // Reads a file from the overlaid virtual filesystem (checks update root first, then base root).
    // Example relative paths: "code/app.rpx", "content/shader.gsh", "meta/meta.xml"
    Result<std::vector<uint8_t>> read_virtual_file(const std::string& relative_path) const;

    // Reads a raw path inside the ZArchive directly.
    Result<std::vector<uint8_t>> read_raw_file(const std::string& archive_path) const;

    // Checks whether a virtual path exists (overlay-aware).
    [[nodiscard]] bool virtual_file_exists(const std::string& relative_path) const;

    // Returns the byte size of a virtual file without reading its contents into RAM (returns -1 if not found).
    [[nodiscard]] int64_t virtual_file_size(const std::string& relative_path) const;

    // Reads a byte range [offset, offset + count) directly from the virtual file (zero full-file RAM allocation!).
    [[nodiscard]] size_t read_virtual_slice(const std::string& relative_path, uint64_t offset,
                                            size_t count, uint8_t* dst) const;

    // Lists all files under a relative virtual directory (e.g. "code", "content").
    std::vector<std::string> list_virtual_dir(const std::string& relative_dir) const;

    // Reads the main game executable (.rpx) with update overlay applied.
    Result<std::vector<uint8_t>> read_main_rpx() const;

    // Reads and decodes meta/iconTex.tga into RGBA8888 pixels.
    Result<DecodedImageRGBA> read_icon_rgba() const;

private:
    std::unique_ptr<ZArchiveReader> reader_;
    std::string dir_root_;
    std::unordered_map<std::string, std::string> dir_index_; // lowercase rel posix path -> actual disk path
    std::string source_path_;
    std::string base_root_;
    std::string update_root_;
    std::string dlc_root_;
    WuaTitleMetadata metadata_;

    // Streaming FS cache (pimpl keeps WuaArchive movable and avoids re-opening streams / LookUp on every read)
    struct StreamCache;
    mutable std::unique_ptr<StreamCache> stream_cache_;

    VoidResult scan_title_roots();
    void parse_meta_xml();
    void discover_binaries();
};

} // namespace unative
