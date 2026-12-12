#include "unative/common/types.hpp"

#include <cstdio>
#include <mutex>

namespace unative {

namespace {
std::mutex g_log_mutex;
LogCallback g_log_callback;

const char* level_str(LogLevel level) {
    switch (level) {
        case LogLevel::Debug: return "DEBUG";
        case LogLevel::Info:  return "INFO";
        case LogLevel::Warn:  return "WARN";
        case LogLevel::Error: return "ERROR";
    }
    return "INFO";
}
} // namespace

void Logger::set_callback(LogCallback cb) {
    std::lock_guard<std::mutex> lock(g_log_mutex);
    g_log_callback = std::move(cb);
}

void Logger::log(LogLevel level, const std::string& category, const std::string& message) {
    LogCallback cb_copy;
    {
        std::lock_guard<std::mutex> lock(g_log_mutex);
        cb_copy = g_log_callback;
    }
    if (cb_copy) {
        cb_copy(level, category, message);
    } else {
        std::fprintf(stderr, "[%s][%s] %s\n", level_str(level), category.c_str(), message.c_str());
    }
}

} // namespace unative
