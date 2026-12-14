#include "unative/audio/audio_backend.hpp"
#include "unative/common/types.hpp"

#include <algorithm>
#include <array>
#include <cmath>
#include <cstring>

#if defined(__ANDROID__)
#include <aaudio/AAudio.h>
#endif

namespace unative {

// ============================================================================
// AxMixer: Clean-room Wii U AX Software Voice Mixer (ADPCM / LPCM16 / LPCM8)
// ============================================================================

AxMixer::AxMixer() {
    reset();
}

void AxMixer::reset() {
    std::lock_guard<std::mutex> lock(mutex_);
    for (size_t i = 0; i < MAX_VOICES; ++i) {
        voices_[i] = AxVoice{};
        voices_[i].index = static_cast<uint32_t>(i);
    }
    master_volume_ = 0x8000u;
}

AxVoice* AxMixer::find_voice_locked(uint32_t guest_va) {
    if (guest_va == 0) return nullptr;
    for (auto& v : voices_) {
        if (v.allocated && v.guest_va == guest_va) return &v;
    }
    return nullptr;
}

const AxVoice* AxMixer::find_voice_locked(uint32_t guest_va) const {
    if (guest_va == 0) return nullptr;
    for (const auto& v : voices_) {
        if (v.allocated && v.guest_va == guest_va) return &v;
    }
    return nullptr;
}

uint32_t AxMixer::acquire_voice(uint32_t guest_va) {
    if (guest_va == 0) return UINT32_MAX;
    std::lock_guard<std::mutex> lock(mutex_);
    if (auto* existing = find_voice_locked(guest_va)) {
        const uint32_t idx = existing->index;
        *existing = AxVoice{};
        existing->allocated = true;
        existing->guest_va = guest_va;
        existing->index = idx;
        return idx;
    }
    for (size_t i = 0; i < MAX_VOICES; ++i) {
        if (!voices_[i].allocated) {
            voices_[i] = AxVoice{};
            voices_[i].allocated = true;
            voices_[i].guest_va = guest_va;
            voices_[i].index = static_cast<uint32_t>(i);
            return static_cast<uint32_t>(i);
        }
    }
    return UINT32_MAX;
}

void AxMixer::free_voice(uint32_t guest_va) {
    std::lock_guard<std::mutex> lock(mutex_);
    if (auto* v = find_voice_locked(guest_va)) {
        const uint32_t idx = v->index;
        *v = AxVoice{};
        v->index = idx;
    }
}

void AxMixer::set_voice_state(uint32_t guest_va, uint32_t state) {
    std::lock_guard<std::mutex> lock(mutex_);
    if (auto* v = find_voice_locked(guest_va)) {
        const uint32_t new_state = (state != 0) ? 1u : 0u;
        if (new_state == 1u && v->state == 0u) {
            v->src_frac = 0.0f;
            v->has_curr_sample = false;
            v->prev_sample = 0;
            v->curr_sample = 0;
        }
        v->state = new_state;
    }
}

bool AxMixer::is_voice_running(uint32_t guest_va) const {
    std::lock_guard<std::mutex> lock(mutex_);
    const auto* v = find_voice_locked(guest_va);
    return v && v->state != 0;
}

void AxMixer::set_voice_offsets(uint32_t guest_va, uint32_t format, uint32_t loop_flag,
                                uint32_t loop_offset, uint32_t end_offset,
                                uint32_t current_offset, uint32_t data_va) {
    std::lock_guard<std::mutex> lock(mutex_);
    if (auto* v = find_voice_locked(guest_va)) {
        v->format = format;
        v->loop_flag = loop_flag;
        v->loop_offset = loop_offset;
        v->end_offset = end_offset;
        v->current_offset = current_offset;
        v->data_va = data_va;
        v->loop_count = 0;
        v->has_curr_sample = false;
        v->src_frac = 0.0f;
    }
}

bool AxMixer::get_voice_offsets(uint32_t guest_va, uint32_t& format, uint32_t& loop_flag,
                                uint32_t& loop_offset, uint32_t& end_offset,
                                uint32_t& current_offset, uint32_t& data_va) const {
    std::lock_guard<std::mutex> lock(mutex_);
    const auto* v = find_voice_locked(guest_va);
    if (!v) return false;
    format = v->format;
    loop_flag = v->loop_flag;
    loop_offset = v->loop_offset;
    end_offset = v->end_offset;
    current_offset = v->current_offset;
    data_va = v->data_va;
    return true;
}

void AxMixer::set_voice_current_offset(uint32_t guest_va, uint32_t offset) {
    std::lock_guard<std::mutex> lock(mutex_);
    if (auto* v = find_voice_locked(guest_va)) {
        v->current_offset = offset;
        v->has_curr_sample = false;
    }
}

void AxMixer::set_voice_end_offset(uint32_t guest_va, uint32_t offset) {
    std::lock_guard<std::mutex> lock(mutex_);
    if (auto* v = find_voice_locked(guest_va)) {
        v->end_offset = offset;
    }
}

void AxMixer::set_voice_loop_offset(uint32_t guest_va, uint32_t offset) {
    std::lock_guard<std::mutex> lock(mutex_);
    if (auto* v = find_voice_locked(guest_va)) {
        v->loop_offset = offset;
    }
}

void AxMixer::set_voice_loop(uint32_t guest_va, uint32_t loop_flag) {
    std::lock_guard<std::mutex> lock(mutex_);
    if (auto* v = find_voice_locked(guest_va)) {
        v->loop_flag = loop_flag;
    }
}

void AxMixer::set_voice_samples_addr(uint32_t guest_va, uint32_t data_va) {
    std::lock_guard<std::mutex> lock(mutex_);
    if (auto* v = find_voice_locked(guest_va)) {
        v->data_va = data_va;
        v->has_curr_sample = false;
    }
}

uint32_t AxMixer::get_voice_current_offset(uint32_t guest_va) const {
    std::lock_guard<std::mutex> lock(mutex_);
    const auto* v = find_voice_locked(guest_va);
    return v ? v->current_offset : 0u;
}

uint32_t AxMixer::get_voice_loop_count(uint32_t guest_va) const {
    std::lock_guard<std::mutex> lock(mutex_);
    const auto* v = find_voice_locked(guest_va);
    return v ? v->loop_count : 0u;
}

void AxMixer::set_voice_src_ratio(uint32_t guest_va, float ratio) {
    std::lock_guard<std::mutex> lock(mutex_);
    if (auto* v = find_voice_locked(guest_va)) {
        if (std::isfinite(ratio) && ratio > 0.0f) {
            v->src_ratio = std::clamp(ratio, 0.01f, 8.0f);
        }
    }
}

void AxMixer::set_voice_ve(uint32_t guest_va, uint16_t volume) {
    std::lock_guard<std::mutex> lock(mutex_);
    if (auto* v = find_voice_locked(guest_va)) {
        v->ve_volume = volume;
    }
}

void AxMixer::set_voice_device_mix(uint32_t guest_va, uint32_t device,
                                   const uint16_t* bus0_vols, size_t num_channels) {
    if (!bus0_vols || num_channels == 0) return;
    std::lock_guard<std::mutex> lock(mutex_);
    auto* v = find_voice_locked(guest_va);
    if (!v) return;
    if (device == 0) {
        const size_t n = std::min<size_t>(num_channels, 6);
        for (size_t i = 0; i < n; ++i) v->tv_mix[i] = bus0_vols[i];
        v->tv_mix_set = true;
    } else if (device == 1) {
        const size_t n = std::min<size_t>(num_channels, 4);
        for (size_t i = 0; i < n; ++i) v->drc_mix[i] = bus0_vols[i];
        v->drc_mix_set = true;
    }
}

void AxMixer::set_voice_adpcm(uint32_t guest_va, const int16_t coefs[8][2],
                              uint16_t gain, uint16_t pred_scale, int16_t yn1, int16_t yn2) {
    std::lock_guard<std::mutex> lock(mutex_);
    if (auto* v = find_voice_locked(guest_va)) {
        if (coefs) {
            std::memcpy(v->adpcm.coefs, coefs, sizeof(v->adpcm.coefs));
        }
        v->adpcm.gain = gain;
        v->adpcm.pred_scale = pred_scale;
        v->adpcm.yn1 = yn1;
        v->adpcm.yn2 = yn2;
    }
}

void AxMixer::set_voice_adpcm_loop(uint32_t guest_va, uint16_t loop_pred_scale,
                                   int16_t loop_yn1, int16_t loop_yn2) {
    std::lock_guard<std::mutex> lock(mutex_);
    if (auto* v = find_voice_locked(guest_va)) {
        v->adpcm.loop_pred_scale = loop_pred_scale;
        v->adpcm.loop_yn1 = loop_yn1;
        v->adpcm.loop_yn2 = loop_yn2;
    }
}

void AxMixer::set_master_volume(uint16_t volume) {
    std::lock_guard<std::mutex> lock(mutex_);
    master_volume_ = volume;
}

uint32_t AxMixer::running_voice_count() const {
    std::lock_guard<std::mutex> lock(mutex_);
    uint32_t count = 0;
    for (const auto& v : voices_) {
        if (v.allocated && v.state != 0) count++;
    }
    return count;
}

void AxMixer::decode_adpcm_block(int16_t* dst_samples, uint32_t num_samples,
                                 const uint8_t* src_adpcm, uint32_t src_nibble_offset,
                                 const int16_t coefs[8][2], int16_t& yn1, int16_t& yn2) {
    if (!dst_samples || !src_adpcm || num_samples == 0) return;
    uint32_t nibble = src_nibble_offset;
    for (uint32_t i = 0; i < num_samples; ++i) {
        if ((nibble & 15u) < 2u) {
            nibble = (nibble & ~15u) + 2u;
        }
        const uint32_t frame_byte = (nibble >> 4) * 8u;
        const uint8_t header = src_adpcm[frame_byte];
        const int32_t scale = 1 << (header & 0x0Fu);
        const uint32_t pred = (header >> 4) & 0x07u;
        const int32_t c1 = coefs[pred][0];
        const int32_t c2 = coefs[pred][1];

        const uint8_t packed = src_adpcm[frame_byte + ((nibble & 15u) >> 1)];
        int32_t s4 = ((nibble & 1u) == 0u) ? ((packed >> 4) & 0x0F) : (packed & 0x0F);
        if (s4 >= 8) s4 -= 16;

        int32_t sample = ((s4 * scale) << 11) + 1024 + (c1 * static_cast<int32_t>(yn1) + c2 * static_cast<int32_t>(yn2));
        sample = std::clamp(sample >> 11, -32768, 32767);
        yn2 = yn1;
        yn1 = static_cast<int16_t>(sample);
        dst_samples[i] = yn1;
        nibble++;
    }
}

bool AxMixer::step_voice_sample(AxVoice& v, GuestMemReadFn read_fn, void* read_user, int16_t& out_sample) {
    if (v.state == 0 || v.data_va == 0 || !read_fn) return false;

    // Handle end-of-buffer / loop wrap
    if (v.current_offset > v.end_offset) {
        if (v.loop_flag != 0 && v.loop_offset <= v.end_offset) {
            v.current_offset = v.loop_offset;
            v.loop_count++;
            if (v.format == AxVoice::FORMAT_ADPCM) {
                v.adpcm.pred_scale = v.adpcm.loop_pred_scale;
                v.adpcm.yn1 = v.adpcm.loop_yn1;
                v.adpcm.yn2 = v.adpcm.loop_yn2;
            }
        } else {
            v.state = 0;
            return false;
        }
    }

    if (v.format == AxVoice::FORMAT_ADPCM) {
        if ((v.current_offset & 15u) < 2u) {
            v.current_offset = (v.current_offset & ~15u) + 2u;
            if (v.current_offset > v.end_offset) {
                if (v.loop_flag != 0 && v.loop_offset <= v.end_offset) {
                    v.current_offset = v.loop_offset;
                    if ((v.current_offset & 15u) < 2u) {
                        v.current_offset = (v.current_offset & ~15u) + 2u;
                    }
                    v.loop_count++;
                    v.adpcm.pred_scale = v.adpcm.loop_pred_scale;
                    v.adpcm.yn1 = v.adpcm.loop_yn1;
                    v.adpcm.yn2 = v.adpcm.loop_yn2;
                } else {
                    v.state = 0;
                    return false;
                }
            }
        }
        const uint32_t frame_addr = v.data_va + (v.current_offset >> 4) * 8u;
        const uint8_t* frame = read_fn(read_user, frame_addr, 8);
        if (!frame) {
            v.state = 0;
            return false;
        }
        const uint8_t header = frame[0];
        v.adpcm.pred_scale = header;
        const int32_t scale = 1 << (header & 0x0Fu);
        const uint32_t pred = (header >> 4) & 0x07u;
        const int32_t c1 = v.adpcm.coefs[pred][0];
        const int32_t c2 = v.adpcm.coefs[pred][1];

        const uint8_t packed = frame[(v.current_offset & 15u) >> 1];
        int32_t s4 = ((v.current_offset & 1u) == 0u) ? ((packed >> 4) & 0x0F) : (packed & 0x0F);
        if (s4 >= 8) s4 -= 16;

        int32_t sample = ((s4 * scale) << 11) + 1024 +
                         (c1 * static_cast<int32_t>(v.adpcm.yn1) + c2 * static_cast<int32_t>(v.adpcm.yn2));
        sample = std::clamp(sample >> 11, -32768, 32767);
        v.adpcm.yn2 = v.adpcm.yn1;
        v.adpcm.yn1 = static_cast<int16_t>(sample);
        out_sample = v.adpcm.yn1;
        v.current_offset++;
        return true;
    }

    if (v.format == AxVoice::FORMAT_LPCM16) {
        const uint32_t sample_addr = v.data_va + v.current_offset * 2u;
        const uint8_t* p = read_fn(read_user, sample_addr, 2);
        if (!p) {
            v.state = 0;
            return false;
        }
        out_sample = static_cast<int16_t>((static_cast<uint16_t>(p[0]) << 8) | p[1]);
        v.current_offset++;
        return true;
    }

    if (v.format == AxVoice::FORMAT_LPCM8) {
        const uint32_t sample_addr = v.data_va + v.current_offset;
        const uint8_t* p = read_fn(read_user, sample_addr, 1);
        if (!p) {
            v.state = 0;
            return false;
        }
        out_sample = static_cast<int16_t>(static_cast<int8_t>(p[0])) << 8;
        v.current_offset++;
        return true;
    }

    // Unsupported format
    v.state = 0;
    return false;
}

void AxMixer::mix_frame(int32_t* out_left, int32_t* out_right, size_t num_samples,
                        GuestMemReadFn read_fn, void* read_user) {
    if (!out_left || !out_right || num_samples == 0 || !read_fn) return;
    std::lock_guard<std::mutex> lock(mutex_);

    const float master_gain = static_cast<float>(master_volume_) / 32768.0f;
    if (master_gain <= 0.0f) return;

    for (auto& v : voices_) {
        if (!v.allocated || v.state == 0 || v.data_va == 0) continue;
        if (v.end_offset == 0 && v.current_offset == 0) {
            v.state = 0;
            continue;
        }

        const float ve_gain = static_cast<float>(v.ve_volume) / 32768.0f;
        float gain_l = 0.0f;
        float gain_r = 0.0f;

        if (v.tv_mix_set) {
            // Stereo downmix from 6-channel TV mix (L, R, C, LFE, SL, SR)
            const float tv_l   = static_cast<float>(v.tv_mix[0]) / 32768.0f;
            const float tv_r   = static_cast<float>(v.tv_mix[1]) / 32768.0f;
            const float tv_c   = static_cast<float>(v.tv_mix[2]) / 32768.0f;
            const float tv_lfe = static_cast<float>(v.tv_mix[3]) / 32768.0f;
            const float tv_sl  = static_cast<float>(v.tv_mix[4]) / 32768.0f;
            const float tv_sr  = static_cast<float>(v.tv_mix[5]) / 32768.0f;
            gain_l = tv_l + 0.707f * tv_c + 0.5f * tv_lfe + 0.707f * tv_sl;
            gain_r = tv_r + 0.707f * tv_c + 0.5f * tv_lfe + 0.707f * tv_sr;
        }
        if (gain_l == 0.0f && gain_r == 0.0f && v.drc_mix_set) {
            gain_l = static_cast<float>(v.drc_mix[0]) / 32768.0f;
            gain_r = static_cast<float>(v.drc_mix[1]) / 32768.0f;
        }
        if (!v.tv_mix_set && !v.drc_mix_set) {
            // Fallback for titles using snd_user::MIX* without explicit AXSetVoiceDeviceMix
            gain_l = 0.707f;
            gain_r = 0.707f;
        }

        const float final_l = gain_l * ve_gain * master_gain;
        const float final_r = gain_r * ve_gain * master_gain;

        // Prime first sample if needed
        if (!v.has_curr_sample) {
            int16_t s = 0;
            if (!step_voice_sample(v, read_fn, read_user, s)) continue;
            v.prev_sample = s;
            v.curr_sample = s;
            v.has_curr_sample = true;
        }

        const float ratio = std::clamp(v.src_ratio, 0.01f, 8.0f);
        const bool audible = (final_l > 0.0001f || final_r > 0.0001f);

        for (size_t i = 0; i < num_samples; ++i) {
            if (v.state == 0) break;

            if (audible) {
                const float interp = (v.src_frac == 0.0f)
                                         ? static_cast<float>(v.curr_sample)
                                         : (static_cast<float>(v.prev_sample) +
                                            (static_cast<float>(v.curr_sample) - static_cast<float>(v.prev_sample)) * v.src_frac);
                out_left[i]  += static_cast<int32_t>(interp * final_l);
                out_right[i] += static_cast<int32_t>(interp * final_r);
            }

            v.src_frac += ratio;
            while (v.src_frac >= 1.0f) {
                v.src_frac -= 1.0f;
                v.prev_sample = v.curr_sample;
                int16_t next_s = 0;
                if (!step_voice_sample(v, read_fn, read_user, next_s)) {
                    break;
                }
                v.curr_sample = next_s;
            }
        }
    }
}

// ============================================================================
// AudioBackend: Android AAudio Low-Latency Output + Desktop Diagnostic Sink
// ============================================================================

#if defined(__ANDROID__)
struct AndroidAudioImpl {
    static constexpr size_t RING_FRAMES = 16384; // ~341 ms @ 48 kHz (power of two)
    static constexpr size_t RING_MASK = RING_FRAMES - 1;
    static constexpr size_t MAX_LATENCY_FRAMES = 9600; // 200 ms cap

    AAudioStream* stream = nullptr;
    std::array<int16_t, RING_FRAMES * 2> ring{};
    std::atomic<uint64_t> write_pos{0};
    std::atomic<uint64_t> read_pos{0};
    std::atomic<bool> needs_restart{false};
    int16_t last_l = 0;
    int16_t last_r = 0;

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
            const int16_t l = self->ring[idx + 0];
            const int16_t rr = self->ring[idx + 1];
            out[i * 2 + 0] = l;
            out[i * 2 + 1] = rr;
            self->last_l = l;
            self->last_r = rr;
        }
        if (to_read < static_cast<size_t>(num_frames)) {
            // Smooth fade-out over up to 32 frames on underrun to avoid audible clicks/pops
            const size_t rem = static_cast<size_t>(num_frames) - to_read;
            const size_t fade = std::min<size_t>(rem, 32);
            for (size_t i = 0; i < fade; ++i) {
                const int32_t scale = static_cast<int32_t>(fade - 1 - i);
                out[(to_read + i) * 2 + 0] = static_cast<int16_t>((static_cast<int32_t>(self->last_l) * scale) / static_cast<int32_t>(fade));
                out[(to_read + i) * 2 + 1] = static_cast<int16_t>((static_cast<int32_t>(self->last_r) * scale) / static_cast<int32_t>(fade));
            }
            self->last_l = 0;
            self->last_r = 0;
            if (rem > fade) {
                std::memset(out + (to_read + fade) * 2, 0, (rem - fade) * 2 * sizeof(int16_t));
            }
        }
        self->read_pos.store(r + to_read, std::memory_order_release);
        return AAUDIO_CALLBACK_RESULT_CONTINUE;
    }

    static void error_cb(AAudioStream*, void* user_data, aaudio_result_t error) {
        auto* self = static_cast<AndroidAudioImpl*>(user_data);
        if (!self) return;
        if (error == AAUDIO_ERROR_DISCONNECTED) {
            self->needs_restart.store(true, std::memory_order_release);
        }
    }
};
#endif

AudioBackend::AudioBackend() = default;

AudioBackend::~AudioBackend() {
    shutdown();
}

bool AudioBackend::initialize(uint32_t sample_rate, uint32_t channels) {
    shutdown();
    sample_rate_ = sample_rate ? sample_rate : 48000;
    channels_ = channels ? channels : 2;
    mixer_.reset();

#if defined(__ANDROID__)
    auto* impl = new AndroidAudioImpl();
    AAudioStreamBuilder* builder = nullptr;
    if (AAudio_createStreamBuilder(&builder) != AAUDIO_OK || !builder) {
        delete impl;
        return false;
    }
    AAudioStreamBuilder_setDirection(builder, AAUDIO_DIRECTION_OUTPUT);
    AAudioStreamBuilder_setFormat(builder, AAUDIO_FORMAT_PCM_I16);
    AAudioStreamBuilder_setChannelCount(builder, static_cast<int32_t>(channels_));
    AAudioStreamBuilder_setSampleRate(builder, static_cast<int32_t>(sample_rate_));
    AAudioStreamBuilder_setSharingMode(builder, AAUDIO_SHARING_MODE_SHARED);
    AAudioStreamBuilder_setPerformanceMode(builder, AAUDIO_PERFORMANCE_MODE_LOW_LATENCY);
    AAudioStreamBuilder_setUsage(builder, AAUDIO_USAGE_GAME);
    AAudioStreamBuilder_setContentType(builder, AAUDIO_CONTENT_TYPE_MUSIC);
    AAudioStreamBuilder_setDataCallback(builder, AndroidAudioImpl::data_cb, impl);
    AAudioStreamBuilder_setErrorCallback(builder, AndroidAudioImpl::error_cb, impl);

    aaudio_result_t rc = AAudioStreamBuilder_openStream(builder, &impl->stream);
    AAudioStreamBuilder_delete(builder);
    if (rc != AAUDIO_OK || !impl->stream) {
        Logger::warn("Audio", "AAudioStreamBuilder_openStream failed (" + std::to_string(rc) + ")");
        delete impl;
        return false;
    }

    const int32_t burst = AAudioStream_getFramesPerBurst(impl->stream);
    if (burst > 0) {
        AAudioStream_setBufferSizeInFrames(impl->stream, burst * 2);
    }
    const int32_t actual_rate = AAudioStream_getSampleRate(impl->stream);
    if (actual_rate > 0) {
        sample_rate_ = static_cast<uint32_t>(actual_rate);
    }

    if (AAudioStream_requestStart(impl->stream) != AAUDIO_OK) {
        AAudioStream_close(impl->stream);
        delete impl;
        return false;
    }
    impl_ = impl;
    active_.store(true, std::memory_order_release);
    Logger::info("Audio", "Initialized Android AAudio low-latency output (" +
                          std::to_string(sample_rate_) + " Hz stereo, burst=" + std::to_string(burst) + ")");
    return true;
#else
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

size_t AudioBackend::queued_frames() const noexcept {
#if defined(__ANDROID__)
    const auto* impl = static_cast<const AndroidAudioImpl*>(impl_);
    if (!impl) return 0;
    const uint64_t r = impl->read_pos.load(std::memory_order_acquire);
    const uint64_t w = impl->write_pos.load(std::memory_order_acquire);
    return (w >= r) ? static_cast<size_t>(w - r) : 0;
#else
    return 0;
#endif
}

void AudioBackend::submit_pcm16(const int16_t* interleaved_frames, size_t frame_count) {
    if (!interleaved_frames || frame_count == 0 || !active_.load(std::memory_order_relaxed)) return;

    frames_submitted_.fetch_add(frame_count, std::memory_order_relaxed);
    bool has_signal = false;
    for (size_t i = 0; i < frame_count * 2; i += 2) {
        if (interleaved_frames[i] != 0 || interleaved_frames[i + 1] != 0) {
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

    // Recover transparently from audio device route change (Bluetooth/HDMI/headphones)
    if (impl->needs_restart.exchange(false, std::memory_order_acq_rel)) {
        Logger::info("Audio", "AAudio device disconnected; restarting output stream");
        const uint32_t rate = sample_rate_;
        const uint32_t ch = channels_;
        if (impl->stream) {
            AAudioStream_requestStop(impl->stream);
            AAudioStream_close(impl->stream);
            impl->stream = nullptr;
        }
        AAudioStreamBuilder* builder = nullptr;
        if (AAudio_createStreamBuilder(&builder) == AAUDIO_OK && builder) {
            AAudioStreamBuilder_setDirection(builder, AAUDIO_DIRECTION_OUTPUT);
            AAudioStreamBuilder_setFormat(builder, AAUDIO_FORMAT_PCM_I16);
            AAudioStreamBuilder_setChannelCount(builder, static_cast<int32_t>(ch));
            AAudioStreamBuilder_setSampleRate(builder, static_cast<int32_t>(rate));
            AAudioStreamBuilder_setSharingMode(builder, AAUDIO_SHARING_MODE_SHARED);
            AAudioStreamBuilder_setPerformanceMode(builder, AAUDIO_PERFORMANCE_MODE_LOW_LATENCY);
            AAudioStreamBuilder_setUsage(builder, AAUDIO_USAGE_GAME);
            AAudioStreamBuilder_setContentType(builder, AAUDIO_CONTENT_TYPE_MUSIC);
            AAudioStreamBuilder_setDataCallback(builder, AndroidAudioImpl::data_cb, impl);
            AAudioStreamBuilder_setErrorCallback(builder, AndroidAudioImpl::error_cb, impl);
            if (AAudioStreamBuilder_openStream(builder, &impl->stream) == AAUDIO_OK && impl->stream) {
                const int32_t burst = AAudioStream_getFramesPerBurst(impl->stream);
                if (burst > 0) AAudioStream_setBufferSizeInFrames(impl->stream, burst * 2);
                AAudioStream_requestStart(impl->stream);
            }
            AAudioStreamBuilder_delete(builder);
        }
    }

    const uint64_t r = impl->read_pos.load(std::memory_order_acquire);
    uint64_t w = impl->write_pos.load(std::memory_order_relaxed);
    // Keep ring latency bounded (~200 ms) so audio never drifts far behind visuals
    const uint64_t used = (w >= r) ? (w - r) : 0;
    const size_t free_space = (used < AndroidAudioImpl::MAX_LATENCY_FRAMES)
                                  ? static_cast<size_t>(AndroidAudioImpl::MAX_LATENCY_FRAMES - used)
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
