#pragma once

#include <atomic>
#include <cstddef>
#include <cstdint>

namespace unative {

// Clean-room low-latency stereo PCM16 audio output backend.
// Uses Android AAudio (<aaudio/AAudio.h>) on Android ARM64 and a lightweight diagnostic sink on desktop.
class AudioBackend {
public:
    AudioBackend();
    ~AudioBackend();

    AudioBackend(const AudioBackend&) = delete;
    AudioBackend& operator=(const AudioBackend&) = delete;

    bool initialize(uint32_t sample_rate = 48000, uint32_t channels = 2);
    void shutdown();

    // Appends interleaved stereo signed 16-bit PCM frames to the lock-free playback ring buffer.
    void submit_pcm16(const int16_t* interleaved_frames, size_t frame_count);

    [[nodiscard]] bool is_active() const noexcept { return active_.load(std::memory_order_relaxed); }
    [[nodiscard]] uint64_t frames_submitted() const noexcept { return frames_submitted_.load(std::memory_order_relaxed); }
    [[nodiscard]] uint64_t nonzero_frames() const noexcept { return nonzero_frames_.load(std::memory_order_relaxed); }

private:
    std::atomic<bool> active_{false};
    std::atomic<uint64_t> frames_submitted_{0};
    std::atomic<uint64_t> nonzero_frames_{0};
    [[maybe_unused]] void* impl_ = nullptr;
};

} // namespace unative
