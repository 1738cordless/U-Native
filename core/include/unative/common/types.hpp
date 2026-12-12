#pragma once

#include <cstdint>
#include <functional>
#include <optional>
#include <string>
#include <utility>
#include <vector>

namespace unative {

enum class LogLevel : uint8_t {
    Debug = 0,
    Info  = 1,
    Warn  = 2,
    Error = 3,
};

using LogCallback = std::function<void(LogLevel level, const std::string& category, const std::string& message)>;

class Logger {
public:
    static void set_callback(LogCallback cb);
    static void log(LogLevel level, const std::string& category, const std::string& message);
    static std::vector<std::string> get_recent_logs(size_t max_lines = 500);
    static void clear_recent_logs();

    static void debug(const std::string& cat, const std::string& msg) { log(LogLevel::Debug, cat, msg); }
    static void info(const std::string& cat, const std::string& msg)  { log(LogLevel::Info,  cat, msg); }
    static void warn(const std::string& cat, const std::string& msg)  { log(LogLevel::Warn,  cat, msg); }
    static void error(const std::string& cat, const std::string& msg) { log(LogLevel::Error, cat, msg); }
};

template <typename T>
struct Result {
    std::optional<T> value;
    std::string error_message;

    static Result<T> ok(T val) {
        return Result<T>{std::move(val), {}};
    }

    static Result<T> err(std::string msg) {
        return Result<T>{std::nullopt, std::move(msg)};
    }

    [[nodiscard]] bool is_ok() const noexcept { return value.has_value(); }
    [[nodiscard]] explicit operator bool() const noexcept { return is_ok(); }
};

struct VoidResult {
    bool ok_flag = true;
    std::string error_message;

    static VoidResult ok() { return VoidResult{true, {}}; }
    static VoidResult err(std::string msg) { return VoidResult{false, std::move(msg)}; }

    [[nodiscard]] bool is_ok() const noexcept { return ok_flag; }
    [[nodiscard]] explicit operator bool() const noexcept { return ok_flag; }
};

} // namespace unative
