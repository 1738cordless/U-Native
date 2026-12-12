#include "unative/common/types.hpp"

#include <cstdio>
#include <deque>
#include <mutex>

namespace unative {

namespace {
constexpr size_t MAX_RING_LOGS = 2000;
std::mutex g_log_mutex;
LogCallback g_log_callback;
std::deque<std::string> g_log_ring;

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
    const std::string formatted = std::string("[") + level_str(level) + "][" + category + "] " + message;
    LogCallback cb_copy;
    {
        std::lock_guard<std::mutex> lock(g_log_mutex);
        if (g_log_ring.size() >= MAX_RING_LOGS) {
            g_log_ring.pop_front();
        }
        g_log_ring.push_back(formatted);
        cb_copy = g_log_callback;
    }
    if (cb_copy) {
        cb_copy(level, category, message);
    } else {
        std::fprintf(stderr, "%s\n", formatted.c_str());
    }
}

std::vector<std::string> Logger::get_recent_logs(size_t max_lines) {
    std::lock_guard<std::mutex> lock(g_log_mutex);
    const size_t n = std::min(max_lines, g_log_ring.size());
    const size_t start = g_log_ring.size() - n;
    return std::vector<std::string>(g_log_ring.begin() + static_cast<std::ptrdiff_t>(start), g_log_ring.end());
}

void Logger::clear_recent_logs() {
    std::lock_guard<std::mutex> lock(g_log_mutex);
    g_log_ring.clear();
}

} // namespace unative
