#include "unative/wua/wua_archive.hpp"

#include <algorithm>
#include <cctype>
#include <filesystem>
#include <fstream>
#include <map>
#include <mutex>
#include <streambuf>
#include <unordered_set>
#include <zarchive/zarchivereader.h>

#if defined(__unix__) || defined(__ANDROID__) || defined(__APPLE__)
#include <sys/stat.h>
#include <unistd.h>
#endif

namespace unative {

namespace {

std::string to_lower(std::string s) {
    std::transform(s.begin(), s.end(), s.begin(),
                   [](unsigned char c) { return static_cast<char>(std::tolower(c)); });
    return s;
}

bool ends_with_ci(const std::string& str, const std::string& suffix) {
    if (suffix.size() > str.size()) return false;
    return to_lower(str.substr(str.size() - suffix.size())) == to_lower(suffix);
}

std::string extract_xml_tag(const std::string& xml, const std::string& tag) {
    const std::string open_prefix = "<" + tag;
    size_t start = xml.find(open_prefix);
    if (start == std::string::npos) return {};
    size_t open_end = xml.find('>', start + open_prefix.size());
    if (open_end == std::string::npos) return {};
    const std::string close_tag = "</" + tag + ">";
    size_t close_pos = xml.find(close_tag, open_end + 1);
    if (close_pos == std::string::npos) return {};
    return xml.substr(open_end + 1, close_pos - (open_end + 1));
}

uint32_t parse_version_suffix(const std::string& folder_name) {
    auto pos = folder_name.rfind("_v");
    if (pos == std::string::npos) return 0;
    try {
        return static_cast<uint32_t>(std::stoul(folder_name.substr(pos + 2)));
    } catch (...) {
        return 0;
    }
}

#if defined(__unix__) || defined(__ANDROID__) || defined(__APPLE__)
// Zero-copy 64-bit seekable std::istream backed by a POSIX/Android ParcelFileDescriptor.
class PosixFdStreamBuf : public std::streambuf {
public:
    explicit PosixFdStreamBuf(int fd) : fd_(fd) {
        struct stat st{};
        if (fd_ >= 0 && fstat(fd_, &st) == 0) {
            size_ = static_cast<int64_t>(st.st_size);
        }
        buf_.resize(256 * 1024);
        setg(buf_.data(), buf_.data(), buf_.data());
    }

    ~PosixFdStreamBuf() override {
        if (fd_ >= 0) {
            ::close(fd_);
            fd_ = -1;
        }
    }

protected:
    int_type underflow() override {
        if (gptr() < egptr()) return traits_type::to_int_type(*gptr());
        if (fd_ < 0 || pos_ >= size_) return traits_type::eof();

        const ssize_t n = ::pread(fd_, buf_.data(), buf_.size(), static_cast<off_t>(pos_));
        if (n <= 0) return traits_type::eof();
        buf_start_pos_ = pos_;
        pos_ += n;
        setg(buf_.data(), buf_.data(), buf_.data() + n);
        return traits_type::to_int_type(*gptr());
    }

    pos_type seekoff(off_type off, std::ios_base::seekdir way, std::ios_base::openmode which) override {
        if (!(which & std::ios_base::in)) return pos_type(off_type(-1));
        const int64_t cur = buf_start_pos_ + static_cast<int64_t>(gptr() - eback());
        int64_t target = 0;
        if (way == std::ios_base::beg)      target = static_cast<int64_t>(off);
        else if (way == std::ios_base::cur) target = cur + static_cast<int64_t>(off);
        else if (way == std::ios_base::end) target = size_ + static_cast<int64_t>(off);
        else return pos_type(off_type(-1));

        if (target < 0 || target > size_) return pos_type(off_type(-1));
        if (target >= buf_start_pos_ && target <= buf_start_pos_ + static_cast<int64_t>(egptr() - eback())) {
            setg(eback(), eback() + (target - buf_start_pos_), egptr());
        } else {
            pos_ = target;
            buf_start_pos_ = target;
            setg(buf_.data(), buf_.data(), buf_.data());
        }
        return pos_type(static_cast<off_type>(target));
    }

    pos_type seekpos(pos_type sp, std::ios_base::openmode which) override {
        return seekoff(off_type(sp), std::ios_base::beg, which);
    }

private:
    int fd_ = -1;
    int64_t size_ = 0;
    int64_t pos_ = 0;
    int64_t buf_start_pos_ = 0;
    std::vector<char> buf_;
};

class PosixFdIStream : public std::istream {
public:
    explicit PosixFdIStream(int fd) : std::istream(&sb_), sb_(fd) {}
private:
    PosixFdStreamBuf sb_;
};
#endif

} // namespace

struct WuaArchive::StreamCache {
    std::mutex mtx;
    std::string disk_path;
    std::ifstream disk_stream;
    std::unordered_map<std::string, ZArchiveNodeHandle> zarchive_handles;
};

WuaArchive::WuaArchive() = default;
WuaArchive::~WuaArchive() = default;
WuaArchive::WuaArchive(WuaArchive&&) noexcept = default;
WuaArchive& WuaArchive::operator=(WuaArchive&&) noexcept = default;

VoidResult WuaArchive::open(const std::string& file_path) {
    close();
    source_path_ = file_path;

    std::filesystem::path fs_path(file_path);
    ZArchiveReader* raw_reader = ZArchiveReader::OpenFromFile(fs_path);
    if (!raw_reader) {
        return VoidResult::err("Failed to open ZArchive (.wua) file: " + file_path);
    }
    reader_.reset(raw_reader);

    auto scan_res = scan_title_roots();
    if (!scan_res) {
        close();
        return scan_res;
    }

    parse_meta_xml();
    discover_binaries();

    Logger::info("WUA", "Opened '" + metadata_.title_name + "' [" + metadata_.title_id +
                        "] v" + std::to_string(metadata_.title_version) +
                        " (RPX: " + metadata_.main_rpx_path + ")");
    return VoidResult::ok();
}

VoidResult WuaArchive::open_from_stream(std::unique_ptr<std::istream> stream, const std::string& display_name) {
    close();
    source_path_ = display_name;

    if (!stream) {
        return VoidResult::err("Null stream provided for .wua: " + display_name);
    }
    ZArchiveReader* raw_reader = ZArchiveReader::OpenFromStream(std::move(stream));
    if (!raw_reader) {
        return VoidResult::err("Failed to parse ZArchive (.wua) stream: " + display_name);
    }
    reader_.reset(raw_reader);

    auto scan_res = scan_title_roots();
    if (!scan_res) {
        close();
        return scan_res;
    }

    parse_meta_xml();
    discover_binaries();

    Logger::info("WUA", "Opened stream '" + metadata_.title_name + "' [" + metadata_.title_id +
                        "] v" + std::to_string(metadata_.title_version) +
                        " (RPX: " + metadata_.main_rpx_path + ")");
    return VoidResult::ok();
}

VoidResult WuaArchive::open_from_fd(int fd, const std::string& display_name) {
#if defined(__unix__) || defined(__ANDROID__) || defined(__APPLE__)
    if (fd < 0) {
        return VoidResult::err("Invalid file descriptor (< 0) for .wua: " + display_name);
    }
    auto stream = std::make_unique<PosixFdIStream>(fd);
    return open_from_stream(std::move(stream), display_name);
#else
    (void)fd;
    return VoidResult::err("POSIX FD streaming is only supported on Android/Linux/macOS (" + display_name + ")");
#endif
}

VoidResult WuaArchive::open_directory(const std::string& dir_path) {
    close();
    namespace fs = std::filesystem;
    std::error_code ec;
    const fs::path root(dir_path);
    if (!fs::exists(root, ec) || !fs::is_directory(root, ec)) {
        return VoidResult::err("Standalone build directory does not exist: " + dir_path);
    }
    if (!fs::exists(root / "code", ec) || !fs::is_directory(root / "code", ec)) {
        return VoidResult::err("Standalone build directory missing code/ folder: " + dir_path);
    }
    dir_root_ = root.string();
    source_path_ = dir_root_;
    dir_index_.clear();
    // Build a case-insensitive relative-path index so Android Linux ext4/F2FS matches Wii U's case-insensitive FS!
    for (const auto& entry : fs::recursive_directory_iterator(root, fs::directory_options::skip_permission_denied, ec)) {
        if (!entry.is_regular_file(ec)) continue;
        std::error_code rel_ec;
        auto rel = fs::relative(entry.path(), root, rel_ec);
        if (rel_ec) continue;
        std::string rel_posix = rel.generic_string();
        dir_index_[to_lower(rel_posix)] = entry.path().string();
    }
    metadata_.has_dlc = fs::exists(root / "aoc", ec);

    parse_meta_xml();
    // Fallback to unative_package.ok if meta.xml lacked title_id/title_name
    if (metadata_.title_id.empty()) {
        if (auto ok_res = read_virtual_file("unative_package.ok"); ok_res.is_ok()) {
            const std::string ok_txt(ok_res.value->begin(), ok_res.value->end());
            auto parse_kv = [&](const std::string& key) -> std::string {
                const std::string pat = key + "=";
                size_t p = ok_txt.find(pat);
                if (p == std::string::npos) return {};
                p += pat.size();
                size_t e = ok_txt.find_first_of("\r\n", p);
                return (e == std::string::npos) ? ok_txt.substr(p) : ok_txt.substr(p, e - p);
            };
            const std::string tid = parse_kv("title_id");
            const std::string tname = parse_kv("title_name");
            if (!tid.empty()) metadata_.title_id = tid;
            if (metadata_.title_name.empty() && !tname.empty()) {
                metadata_.title_name = tname;
                metadata_.short_name = tname;
            }
        }
    }
    discover_binaries();
    if (metadata_.main_rpx_path.empty()) {
        close();
        return VoidResult::err("No .rpx executable found inside standalone build: " + dir_path);
    }

    Logger::info("WUA", "Opened standalone build '" + metadata_.title_name + "' [" + metadata_.title_id +
                        "] v" + std::to_string(metadata_.title_version) +
                        " (RPX: " + metadata_.main_rpx_path + ")");
    return VoidResult::ok();
}

VoidResult WuaArchive::extract_to_directory(const std::string& out_dir, const ExtractProgressFn& on_progress) const {
    if (!reader_) {
        return VoidResult::err("Cannot extract: no .wua archive is open");
    }
    namespace fs = std::filesystem;
    std::error_code ec;
    const fs::path out_root(out_dir);
    fs::create_directories(out_root, ec);
    if (ec) {
        return VoidResult::err("Failed to create build directory '" + out_dir + "': " + ec.message());
    }

    struct PlannedFile {
        ZArchiveNodeHandle handle = ZARCHIVE_INVALID_NODE;
        uint64_t size = 0;
        std::string rel_out;
    };
    // Map lowercase relative output path -> PlannedFile so update files cleanly overwrite base files.
    std::map<std::string, PlannedFile> plan;

    std::function<void(const std::string&, const std::string&)> collect_tree =
        [&](const std::string& archive_dir, const std::string& out_prefix) {
            const ZArchiveNodeHandle dir = reader_->LookUp(archive_dir, false, true);
            if (dir == ZARCHIVE_INVALID_NODE) return;
            const uint32_t count = reader_->GetDirEntryCount(dir);
            for (uint32_t i = 0; i < count; ++i) {
                ZArchiveReader::DirEntry entry{};
                if (!reader_->GetDirEntry(dir, i, entry)) continue;
                const std::string name(entry.name);
                if (name.empty() || name == "." || name == "..") continue;
                const std::string child_arch =
                    (archive_dir == "/") ? ("/" + name) : (archive_dir + "/" + name);
                const std::string child_out =
                    out_prefix.empty() ? name : (out_prefix + "/" + name);
                if (entry.isDirectory) {
                    collect_tree(child_arch, child_out);
                } else if (entry.isFile) {
                    const ZArchiveNodeHandle fh = reader_->LookUp(child_arch, true, false);
                    if (fh != ZARCHIVE_INVALID_NODE) {
                        plan[to_lower(child_out)] = PlannedFile{fh, reader_->GetFileSize(fh), child_out};
                    }
                }
            }
        };

    // 1. Base game files
    const std::string base_arch = base_root_.empty() ? "/" : ("/" + base_root_);
    collect_tree(base_arch, "");
    // 2. Update overlay overwrites base files cleanly
    if (!update_root_.empty()) {
        collect_tree("/" + update_root_, "");
    }
    // 3. DLC files extracted under aoc/ AND overlaid if needed
    if (!dlc_root_.empty()) {
        collect_tree("/" + dlc_root_, "aoc");
    }

    uint64_t total_files = plan.size();
    uint64_t total_bytes = 0;
    for (const auto& [_, pf] : plan) total_bytes += pf.size;

    uint64_t files_done = 0;
    uint64_t bytes_done = 0;
    constexpr size_t CHUNK_SIZE = 1024 * 1024; // 1 MiB streaming buffer
    std::vector<uint8_t> chunk_buf(CHUNK_SIZE);

    // Remove stale completion marker until extraction succeeds completely
    fs::remove(out_root / "unative_package.ok", ec);

    for (const auto& [_, pf] : plan) {
        const fs::path dst = out_root / fs::path(pf.rel_out);
        fs::create_directories(dst.parent_path(), ec);
        if (ec) {
            return VoidResult::err("Failed to create folder for '" + pf.rel_out + "': " + ec.message());
        }
        std::ofstream ofs(dst, std::ios::binary | std::ios::trunc);
        if (!ofs.is_open()) {
            return VoidResult::err("Failed to open output file for writing: " + dst.string());
        }
        uint64_t offset = 0;
        while (offset < pf.size) {
            const uint64_t to_read = std::min<uint64_t>(CHUNK_SIZE, pf.size - offset);
            const uint64_t got = reader_->ReadFromFile(pf.handle, offset, to_read, chunk_buf.data());
            if (got == 0) {
                return VoidResult::err("Short read extracting '" + pf.rel_out + "' from .wua");
            }
            ofs.write(reinterpret_cast<const char*>(chunk_buf.data()), static_cast<std::streamsize>(got));
            if (!ofs.good()) {
                return VoidResult::err("Disk write error extracting '" + pf.rel_out + "' (check free storage space)");
            }
            offset += got;
            bytes_done += got;
            if (on_progress && (offset == pf.size || (offset % (4 * CHUNK_SIZE)) == 0)) {
                on_progress(files_done, total_files, bytes_done, total_bytes, pf.rel_out);
            }
        }
        ofs.close();
        files_done++;
        if (on_progress) {
            on_progress(files_done, total_files, bytes_done, total_bytes, pf.rel_out);
        }
    }

    // Write completion marker only after all files are safely unpacked
    {
        std::ofstream okf(out_root / "unative_package.ok", std::ios::trunc);
        okf << "title_id=" << metadata_.title_id << "\n"
            << "title_name=" << metadata_.title_name << "\n"
            << "files=" << files_done << "\n"
            << "bytes=" << bytes_done << "\n";
    }
    Logger::info("WUA", "Extracted standalone build (" + std::to_string(files_done) + " files, " +
                        std::to_string(bytes_done / (1024 * 1024)) + " MiB) to " + out_dir);
    return VoidResult::ok();
}

void WuaArchive::close() {
    stream_cache_.reset();
    reader_.reset();
    dir_root_.clear();
    dir_index_.clear();
    source_path_.clear();
    base_root_.clear();
    update_root_.clear();
    dlc_root_.clear();
    metadata_ = {};
}

VoidResult WuaArchive::scan_title_roots() {
    const ZArchiveNodeHandle root = reader_->LookUp("/", false, true);
    if (root == ZARCHIVE_INVALID_NODE) {
        return VoidResult::err("Invalid ZArchive: missing root directory");
    }

    const uint32_t count = reader_->GetDirEntryCount(root);
    uint32_t best_base_ver = 0;
    uint32_t best_upd_ver = 0;

    for (uint32_t i = 0; i < count; ++i) {
        ZArchiveReader::DirEntry entry{};
        if (!reader_->GetDirEntry(root, i, entry) || !entry.isDirectory) {
            continue;
        }
        const std::string name(entry.name);
        const std::string lower = to_lower(name);

        // Standard Wii U title prefixes inside .wua:
        // 00050000 = Base Game, 0005000e = Update Patch, 0005000c = DLC
        if (lower.rfind("00050000", 0) == 0) {
            uint32_t ver = parse_version_suffix(name);
            if (base_root_.empty() || ver >= best_base_ver) {
                base_root_ = name;
                best_base_ver = ver;
                if (name.size() >= 16) {
                    metadata_.title_id = name.substr(0, 16);
                }
            }
        } else if (lower.rfind("0005000e", 0) == 0) {
            uint32_t ver = parse_version_suffix(name);
            if (update_root_.empty() || ver >= best_upd_ver) {
                update_root_ = name;
                best_upd_ver = ver;
                metadata_.has_update = true;
            }
        } else if (lower.rfind("0005000c", 0) == 0) {
            dlc_root_ = name;
            metadata_.has_dlc = true;
        }
    }

    // Fallback: if archive has code/content/meta directly at root (custom/homebrew WUA)
    if (base_root_.empty()) {
        if (reader_->LookUp("/code", false, true) != ZARCHIVE_INVALID_NODE) {
            base_root_ = "";
        } else {
            return VoidResult::err("No Wii U title directory (00050000...) or /code folder found inside .wua");
        }
    }

    metadata_.title_version = metadata_.has_update ? best_upd_ver : best_base_ver;
    return VoidResult::ok();
}

void WuaArchive::parse_meta_xml() {
    auto xml_res = read_virtual_file("meta/meta.xml");
    if (!xml_res) {
        metadata_.title_name = std::filesystem::path(source_path_).stem().string();
        metadata_.short_name = metadata_.title_name;
        return;
    }

    const std::string xml(xml_res.value->begin(), xml_res.value->end());
    std::string tid = extract_xml_tag(xml, "title_id");
    if (!tid.empty()) metadata_.title_id = tid;

    std::string long_en = extract_xml_tag(xml, "longname_en");
    std::string short_en = extract_xml_tag(xml, "shortname_en");
    if (!long_en.empty()) {
        std::replace(long_en.begin(), long_en.end(), '\n', ' ');
        metadata_.title_name = long_en;
    } else if (!short_en.empty()) {
        metadata_.title_name = short_en;
    } else {
        metadata_.title_name = std::filesystem::path(source_path_).stem().string();
    }
    metadata_.short_name = !short_en.empty() ? short_en : metadata_.title_name;
    metadata_.publisher = extract_xml_tag(xml, "publisher_en");
    metadata_.product_code = extract_xml_tag(xml, "product_code");

    const std::string ver_str = extract_xml_tag(xml, "title_version");
    if (!ver_str.empty()) {
        try {
            metadata_.title_version = static_cast<uint32_t>(std::stoul(ver_str, nullptr, 10));
        } catch (...) {}
    }

    const std::string sdk_str = extract_xml_tag(xml, "sdk_version");
    if (!sdk_str.empty()) {
        try {
            metadata_.sdk_version = static_cast<uint32_t>(std::stoul(sdk_str, nullptr, 10));
        } catch (...) {}
    }
}

void WuaArchive::discover_binaries() {
    auto code_files = list_virtual_dir("code");
    for (const auto& f : code_files) {
        if (ends_with_ci(f, ".rpx")) {
            metadata_.main_rpx_path = "code/" + f;
        } else if (ends_with_ci(f, ".rpl")) {
            metadata_.rpl_paths.push_back("code/" + f);
        }
    }
}

Result<std::vector<uint8_t>> WuaArchive::read_raw_file(const std::string& archive_path) const {
    if (!reader_) {
        return Result<std::vector<uint8_t>>::err("WUA archive is not open");
    }
    const ZArchiveNodeHandle handle = reader_->LookUp(archive_path, true, false);
    if (handle == ZARCHIVE_INVALID_NODE) {
        return Result<std::vector<uint8_t>>::err("File not found in WUA: " + archive_path);
    }
    const uint64_t size = reader_->GetFileSize(handle);
    std::vector<uint8_t> data(static_cast<size_t>(size));
    if (size > 0) {
        const uint64_t read_bytes = reader_->ReadFromFile(handle, 0, size, data.data());
        if (read_bytes != size) {
            return Result<std::vector<uint8_t>>::err("Short read from WUA for: " + archive_path);
        }
    }
    return Result<std::vector<uint8_t>>::ok(std::move(data));
}

Result<std::vector<uint8_t>> WuaArchive::read_virtual_file(const std::string& relative_path) const {
    if (!reader_ && dir_root_.empty()) {
        return Result<std::vector<uint8_t>>::err("WUA archive is not open");
    }
    std::string clean = relative_path;
    while (!clean.empty() && (clean.front() == '/' || clean.front() == '\\')) {
        clean.erase(clean.begin());
    }
    std::replace(clean.begin(), clean.end(), '\\', '/');

    if (!dir_root_.empty()) {
        namespace fs = std::filesystem;
        std::error_code ec;
        auto try_read_disk = [&](const fs::path& p) -> Result<std::vector<uint8_t>> {
            if (!fs::exists(p, ec) || !fs::is_regular_file(p, ec)) {
                return Result<std::vector<uint8_t>>::err("not found");
            }
            std::ifstream ifs(p, std::ios::binary | std::ios::ate);
            if (!ifs.is_open()) {
                return Result<std::vector<uint8_t>>::err("Failed to open built file: " + p.string());
            }
            const auto sz = ifs.tellg();
            std::vector<uint8_t> data(sz > 0 ? static_cast<size_t>(sz) : 0);
            if (sz > 0) {
                ifs.seekg(0, std::ios::beg);
                ifs.read(reinterpret_cast<char*>(data.data()), sz);
            }
            return Result<std::vector<uint8_t>>::ok(std::move(data));
        };
        const fs::path root(dir_root_);
        if (auto r = try_read_disk(root / fs::path(clean)); r.is_ok()) return r;
        if (auto r = try_read_disk(root / "aoc" / fs::path(clean)); r.is_ok()) return r;
        // Case-insensitive fallback via dir_index_ (essential on Android ext4/F2FS!)
        const std::string lower_clean = to_lower(clean);
        if (auto it = dir_index_.find(lower_clean); it != dir_index_.end()) {
            if (auto r = try_read_disk(fs::path(it->second)); r.is_ok()) return r;
        }
        if (auto it = dir_index_.find("aoc/" + lower_clean); it != dir_index_.end()) {
            if (auto r = try_read_disk(fs::path(it->second)); r.is_ok()) return r;
        }
        return Result<std::vector<uint8_t>>::err("File not found in built game folder: " + clean);
    }

    // Update overlay takes priority over base files
    if (!update_root_.empty()) {
        const std::string upd_path = "/" + update_root_ + "/" + clean;
        if (reader_->LookUp(upd_path, true, false) != ZARCHIVE_INVALID_NODE) {
            return read_raw_file(upd_path);
        }
    }

    const std::string base_path = base_root_.empty() ? ("/" + clean) : ("/" + base_root_ + "/" + clean);
    if (reader_->LookUp(base_path, true, false) != ZARCHIVE_INVALID_NODE) {
        return read_raw_file(base_path);
    }

    if (!dlc_root_.empty()) {
        const std::string dlc_path = "/" + dlc_root_ + "/" + clean;
        if (reader_->LookUp(dlc_path, true, false) != ZARCHIVE_INVALID_NODE) {
            return read_raw_file(dlc_path);
        }
    }

    return Result<std::vector<uint8_t>>::err("Virtual file not found in WUA: " + clean);
}

bool WuaArchive::virtual_file_exists(const std::string& relative_path) const {
    if (!reader_ && dir_root_.empty()) return false;
    std::string clean = relative_path;
    while (!clean.empty() && (clean.front() == '/' || clean.front() == '\\')) {
        clean.erase(clean.begin());
    }
    std::replace(clean.begin(), clean.end(), '\\', '/');

    if (!dir_root_.empty()) {
        namespace fs = std::filesystem;
        std::error_code ec;
        const fs::path root(dir_root_);
        if (fs::is_regular_file(root / fs::path(clean), ec) ||
            fs::is_regular_file(root / "aoc" / fs::path(clean), ec)) {
            return true;
        }
        const std::string lower_clean = to_lower(clean);
        return dir_index_.contains(lower_clean) || dir_index_.contains("aoc/" + lower_clean);
    }

    if (!update_root_.empty() &&
        reader_->LookUp("/" + update_root_ + "/" + clean, true, false) != ZARCHIVE_INVALID_NODE) {
        return true;
    }
    const std::string base_path = base_root_.empty() ? ("/" + clean) : ("/" + base_root_ + "/" + clean);
    return reader_->LookUp(base_path, true, false) != ZARCHIVE_INVALID_NODE;
}

int64_t WuaArchive::virtual_file_size(const std::string& relative_path) const {
    if (!reader_ && dir_root_.empty()) return -1;
    std::string clean = relative_path;
    while (!clean.empty() && (clean.front() == '/' || clean.front() == '\\')) clean.erase(clean.begin());
    std::replace(clean.begin(), clean.end(), '\\', '/');

    if (!dir_root_.empty()) {
        namespace fs = std::filesystem;
        std::error_code ec;
        auto try_sz = [&](const fs::path& p) -> int64_t {
            if (!fs::exists(p, ec) || !fs::is_regular_file(p, ec)) return -1;
            const auto sz = fs::file_size(p, ec);
            return ec ? -1 : static_cast<int64_t>(sz);
        };
        const fs::path root(dir_root_);
        if (auto s = try_sz(root / fs::path(clean)); s >= 0) return s;
        if (auto s = try_sz(root / "aoc" / fs::path(clean)); s >= 0) return s;
        const std::string lc = to_lower(clean);
        if (auto it = dir_index_.find(lc); it != dir_index_.end()) {
            if (auto s = try_sz(fs::path(it->second)); s >= 0) return s;
        }
        if (auto it = dir_index_.find("aoc/" + lc); it != dir_index_.end()) {
            if (auto s = try_sz(fs::path(it->second)); s >= 0) return s;
        }
        return -1;
    }

    auto try_arch = [&](const std::string& p) -> int64_t {
        const ZArchiveNodeHandle h = reader_->LookUp(p, true, false);
        return (h != ZARCHIVE_INVALID_NODE) ? static_cast<int64_t>(reader_->GetFileSize(h)) : -1;
    };
    if (!update_root_.empty()) {
        if (auto s = try_arch("/" + update_root_ + "/" + clean); s >= 0) return s;
    }
    const std::string base_path = base_root_.empty() ? ("/" + clean) : ("/" + base_root_ + "/" + clean);
    if (auto s = try_arch(base_path); s >= 0) return s;
    if (!dlc_root_.empty()) {
        if (auto s = try_arch("/" + dlc_root_ + "/" + clean); s >= 0) return s;
    }
    return -1;
}

size_t WuaArchive::read_virtual_slice(const std::string& relative_path, uint64_t offset,
                                      size_t count, uint8_t* dst) const {
    if ((!reader_ && dir_root_.empty()) || !dst || count == 0) return 0;
    std::string clean = relative_path;
    while (!clean.empty() && (clean.front() == '/' || clean.front() == '\\')) clean.erase(clean.begin());
    std::replace(clean.begin(), clean.end(), '\\', '/');

    if (!dir_root_.empty()) {
        namespace fs = std::filesystem;
        std::error_code ec;
        if (!stream_cache_) stream_cache_ = std::make_unique<StreamCache>();
        auto try_read = [&](const std::string& path_str) -> size_t {
            std::lock_guard<std::mutex> lock(stream_cache_->mtx);
            if (stream_cache_->disk_path != path_str || !stream_cache_->disk_stream.is_open()) {
                stream_cache_->disk_stream.close();
                stream_cache_->disk_stream.clear();
                stream_cache_->disk_stream.open(fs::path(path_str), std::ios::binary);
                if (!stream_cache_->disk_stream.is_open()) {
                    stream_cache_->disk_path.clear();
                    return 0;
                }
                stream_cache_->disk_path = path_str;
            } else {
                stream_cache_->disk_stream.clear();
            }
            stream_cache_->disk_stream.seekg(static_cast<std::streamoff>(offset), std::ios::beg);
            if (!stream_cache_->disk_stream.good()) return 0;
            stream_cache_->disk_stream.read(reinterpret_cast<char*>(dst), static_cast<std::streamsize>(count));
            return static_cast<size_t>(std::max<std::streamsize>(0, stream_cache_->disk_stream.gcount()));
        };
        const std::string lc = to_lower(clean);
        if (auto it = dir_index_.find(lc); it != dir_index_.end()) return try_read(it->second);
        if (auto it = dir_index_.find("aoc/" + lc); it != dir_index_.end()) return try_read(it->second);
        const fs::path root(dir_root_);
        if (fs::is_regular_file(root / fs::path(clean), ec)) return try_read((root / fs::path(clean)).string());
        if (fs::is_regular_file(root / "aoc" / fs::path(clean), ec)) return try_read((root / "aoc" / fs::path(clean)).string());
        return 0;
    }

    if (!stream_cache_) stream_cache_ = std::make_unique<StreamCache>();
    ZArchiveNodeHandle h = ZARCHIVE_INVALID_NODE;
    {
        std::lock_guard<std::mutex> lock(stream_cache_->mtx);
        if (auto it = stream_cache_->zarchive_handles.find(clean); it != stream_cache_->zarchive_handles.end()) {
            h = it->second;
        } else {
            if (!update_root_.empty()) h = reader_->LookUp("/" + update_root_ + "/" + clean, true, false);
            if (h == ZARCHIVE_INVALID_NODE) {
                const std::string base_path = base_root_.empty() ? ("/" + clean) : ("/" + base_root_ + "/" + clean);
                h = reader_->LookUp(base_path, true, false);
            }
            if (h == ZARCHIVE_INVALID_NODE && !dlc_root_.empty()) {
                h = reader_->LookUp("/" + dlc_root_ + "/" + clean, true, false);
            }
            if (stream_cache_->zarchive_handles.size() < 4096u) {
                stream_cache_->zarchive_handles.emplace(clean, h);
            }
        }
    }
    if (h == ZARCHIVE_INVALID_NODE) return 0;
    return static_cast<size_t>(reader_->ReadFromFile(h, offset, count, dst));
}

std::vector<std::string> WuaArchive::list_virtual_dir(const std::string& relative_dir) const {
    std::vector<std::string> result;
    if (!reader_ && dir_root_.empty()) return result;

    if (!dir_root_.empty()) {
        namespace fs = std::filesystem;
        std::error_code ec;
        const fs::path target = fs::path(dir_root_) / fs::path(relative_dir);
        if (!fs::exists(target, ec) || !fs::is_directory(target, ec)) return result;
        for (const auto& entry : fs::directory_iterator(target, ec)) {
            if (entry.is_regular_file(ec)) {
                result.push_back(entry.path().filename().string());
            }
        }
        std::sort(result.begin(), result.end());
        return result;
    }

    std::unordered_set<std::string> seen;
    auto collect = [&](const std::string& root_prefix) {
        const std::string full = root_prefix.empty() ? ("/" + relative_dir)
                                                     : ("/" + root_prefix + "/" + relative_dir);
        const ZArchiveNodeHandle dir = reader_->LookUp(full, false, true);
        if (dir == ZARCHIVE_INVALID_NODE) return;
        const uint32_t count = reader_->GetDirEntryCount(dir);
        for (uint32_t i = 0; i < count; ++i) {
            ZArchiveReader::DirEntry entry{};
            if (reader_->GetDirEntry(dir, i, entry) && entry.isFile) {
                std::string name(entry.name);
                if (seen.insert(to_lower(name)).second) {
                    result.push_back(std::move(name));
                }
            }
        }
    };

    if (!update_root_.empty()) collect(update_root_);
    collect(base_root_);
    std::sort(result.begin(), result.end());
    return result;
}

Result<std::vector<uint8_t>> WuaArchive::read_main_rpx() const {
    if (metadata_.main_rpx_path.empty()) {
        return Result<std::vector<uint8_t>>::err("No .rpx executable found inside WUA code/ directory");
    }
    return read_virtual_file(metadata_.main_rpx_path);
}

Result<DecodedImageRGBA> WuaArchive::read_icon_rgba() const {
    auto tga = read_virtual_file("meta/iconTex.tga");
    if (!tga) {
        return Result<DecodedImageRGBA>::err(tga.error_message);
    }
    return decode_tga_rgba(*tga.value);
}

} // namespace unative
