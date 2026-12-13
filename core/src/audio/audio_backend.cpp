#include "unative/audio/audio_backend.hpp"
#include "unative/common/types.hpp"

#include <algorithm>
#include <array>
#include <cstring>

#if defined(__ANDROID__)
#include <aaudio/AAudio.h>
#endif

namespace unative {

#if defined(__ANDROID__)
struct AndroidAudioImpl {
    static constexpr size_t RING_FRAMES = 16384; // ~341 ms @ 48 kHz (power of two)
    static constexpr size_t RING_MASK = RING_FRAMES - 1;

    AAudioStream* stream = nullptr;
    std::array<int16_t, RING_FRAMES * 2> ring{};
    std::atomic<uint64_t> write_pos{0};
    std::atomic<uint64_t> read_pos{0};

    static aaudio_data_callback_result_t data_cb(AAudioStream*, void* user_data, void* audio_data, int32_t num_frames) {
        auto* self = static_cast<AndroidAudioImpl*>(user_data);
        auto* out = static_cast<int16_t*>(audio_data);
        if (!self || !out || num_frames <= 0) return AAUDIO_CALLBACK_RESULT_CONTINUE;

        const uint64_t r = self->read_pos.load(std::memory_order_relaxed);
        const uint64_t w = self->write_pos.load(std::memory_order_acquire);
        const uint64_t avail = (w >= r) ? (w - r) : 0;
        const size_t to_read = static_cast<size_t>(std::min<uint64_t>(avail, static_cast<uint64_t>(num_frames)));

        for (size_t i = 0; i < to_read; ++i) {
            const size_t idx = static_cast<size_t>((r + i) & RING_MASK) * 2;
            out[i * 2 + 0] = self->ring[idx + 0];
            out[i * 2 + 1] = self->ring[idx + 1];
        }
        if (to_read < static_cast<size_t>(num_frames)) {
            std::memset(out + to_read * 2, 0, (static_cast<size_t>(num_frames) - to_read) * 2 * sizeof(int16_t));
        }
        self->read_pos.store(r + to_read, std::memory_order_release);
        return AAUDIO_CALLBACK_RESULT_CONTINUE;
    }
};
#endif

AudioBackend::AudioBackend() = default;

AudioBackend::~AudioBackend() {
    shutdown();
}

bool AudioBackend::initialize(uint32_t sample_rate, uint32_t channels) {
    shutdown();
#if defined(__ANDROID__)
    auto* impl = new AndroidAudioImpl();
    AAudioStreamBuilder* builder = nullptr;
    if (AAudio_createStreamBuilder(&builder) != AAUDIO_OK || !builder) {
        delete impl;
        return false;
    }
    AAudioStreamBuilder_setDirection(builder, AAUDIO_DIRECTION_OUTPUT);
    AAudioStreamBuilder_setFormat(builder, AAUDIO_FORMAT_PCM_I16);
    AAudioStreamBuilder_setChannelCount(builder, static_cast<int32_t>(channels));
    AAudioStreamBuilder_setSampleRate(builder, static_cast<int32_t>(sample_rate));
    AAudioStreamBuilder_setSharingMode(builder, AAUDIO_SHARING_MODE_SHARED);
    AAudioStreamBuilder_setPerformanceMode(builder, AAUDIO_PERFORMANCE_MODE_LOW_LATENCY);
    AAudioStreamBuilder_setDataCallback(builder, AndroidAudioImpl::data_cb, impl);

    aaudio_result_t rc = AAudioStreamBuilder_openStream(builder, &impl->stream);
    AAudioStreamBuilder_delete(builder);
    if (rc != AAUDIO_OK || !impl->stream) {
        Logger::warn("Audio", "AAudioStreamBuilder_openStream failed (" + std::to_string(rc) + ")");
        delete impl;
        return false;
    }
    if (AAudioStream_requestStart(impl->stream) != AAUDIO_OK) {
        AAudioStream_close(impl->stream);
        delete impl;
        return false;
    }
    impl_ = impl;
    active_.store(true, std::memory_order_release);
    Logger::info("Audio", "Initialized Android AAudio low-latency output (" + std::to_string(sample_rate) + " Hz stereo)");
    return true;
#else
    (void)sample_rate;
    (void)channels;
    active_.store(true, std::memory_order_release);
    return true;
#endif
}

void AudioBackend::shutdown() {
    active_.store(false, std::memory_order_release);
#if defined(__ANDROID__)
    if (auto* impl = static_cast<AndroidAudioImpl*>(impl_)) {
        if (impl->stream) {
            AAudioStream_requestStop(impl->stream);
            AAudioStream_close(impl->stream);
            impl->stream = nullptr;
        }
        delete impl;
        impl_ = nullptr;
    }
#endif
}

void AudioBackend::submit_pcm16(const int16_t* interleaved_frames, size_t frame_count) {
    if (!interleaved_frames || frame_count == 0 || !active_.load(std::memory_order_relaxed)) return;

    frames_submitted_.fetch_add(frame_count, std::memory_order_relaxed);
    bool has_signal = false;
    for (size_t i = 0; i < frame_count * 2; i += 8) {
        if (interleaved_frames[i] != 0) {
            has_signal = true;
            break;
        }
    }
    if (has_signal) {
        nonzero_frames_.fetch_add(frame_count, std::memory_order_relaxed);
    }

#if defined(__ANDROID__)
    auto* impl = static_cast<AndroidAudioImpl*>(impl_);
    if (!impl) return;
    const uint64_t r = impl->read_pos.load(std::memory_order_acquire);
    uint64_t w = impl->write_pos.load(std::memory_order_relaxed);
    // Keep ring latency bounded (~200 ms) so audio never drifts far behind visuals
    const uint64_t used = (w >= r) ? (w - r) : 0;
    const size_t free_space = (used < AndroidAudioImpl::RING_FRAMES)
                                  ? static_cast<size_t>(AndroidAudioImpl::RING_FRAMES - used)
                                  : 0;
    const size_t to_write = std::min(frame_count, free_space);
    for (size_t i = 0; i < to_write; ++i) {
        const size_t idx = static_cast<size_t>((w + i) & AndroidAudioImpl::RING_MASK) * 2;
        impl->ring[idx + 0] = interleaved_frames[i * 2 + 0];
        impl->ring[idx + 1] = interleaved_frames[i * 2 + 1];
    }
    impl->write_pos.store(w + to_write, std::memory_order_release);
#endif
}

} // namespace unative
