#pragma once

#include <array>
#include <atomic>
#include <cstddef>
#include <cstdint>
#include <mutex>

namespace unative {

// Clean-room Wii U AX DSP-ADPCM state for a single voice.
struct AxVoiceAdpcmState {
    int16_t coefs[8][2]{};
    uint16_t gain = 0;
    uint16_t pred_scale = 0;
    int16_t yn1 = 0;
    int16_t yn2 = 0;
    uint16_t loop_pred_scale = 0;
    int16_t loop_yn1 = 0;
    int16_t loop_yn2 = 0;
};

// Clean-room Wii U AX voice descriptor (supports DSP-ADPCM, LPCM16 BE, and LPCM8).
struct AxVoice {
    static constexpr uint32_t FORMAT_ADPCM  = 0u;
    static constexpr uint32_t FORMAT_LPCM16 = 10u;
    static constexpr uint32_t FORMAT_LPCM8  = 25u;

    bool allocated = false;
    uint32_t guest_va = 0;       // Guest AXVoice* address
    uint32_t index = 0;
    uint32_t state = 0;          // 0 = stopped, 1 = playing
    uint32_t format = FORMAT_LPCM16;
    uint32_t data_va = 0;        // Guest base pointer to sample buffer
    uint32_t loop_flag = 0;      // 0 = one-shot, 1 = looping
    uint32_t loop_offset = 0;    // Samples (PCM) or nibbles (ADPCM)
    uint32_t end_offset = 0;     // Inclusive end offset
    uint32_t current_offset = 0; // Current playback offset
    uint32_t loop_count = 0;
    float src_ratio = 1.0f;      // source_rate / 48000.0f
    float src_frac = 0.0f;       // Fractional resampling phase [0, 1)
    int16_t prev_sample = 0;
    int16_t curr_sample = 0;
    bool has_curr_sample = false;
    uint16_t ve_volume = 0x8000u; // 0..0x8000 (1.0)
    uint16_t tv_mix[6]{};         // L, R, C, LFE, SL, SR (0..0x8000)
    uint16_t drc_mix[4]{};        // L, R, ... (0..0x8000)
    bool tv_mix_set = false;
    bool drc_mix_set = false;
    AxVoiceAdpcmState adpcm{};
};

// Clean-room Wii U AX software voice mixer (96 voices, 48 kHz stereo output).
class AxMixer {
public:
    static constexpr size_t MAX_VOICES = 96;
    static constexpr uint32_t SAMPLES_PER_3MS = 144; // 48000 Hz * 3 ms

    using GuestMemReadFn = const uint8_t* (*)(void* user, uint32_t vaddr, size_t size);

    AxMixer();

    void reset();

    uint32_t acquire_voice(uint32_t guest_va);
    void free_voice(uint32_t guest_va);

    void set_voice_state(uint32_t guest_va, uint32_t state);
    [[nodiscard]] bool is_voice_running(uint32_t guest_va) const;

    void set_voice_offsets(uint32_t guest_va, uint32_t format, uint32_t loop_flag,
                           uint32_t loop_offset, uint32_t end_offset,
                           uint32_t current_offset, uint32_t data_va);
    bool get_voice_offsets(uint32_t guest_va, uint32_t& format, uint32_t& loop_flag,
                           uint32_t& loop_offset, uint32_t& end_offset,
                           uint32_t& current_offset, uint32_t& data_va) const;

    void set_voice_current_offset(uint32_t guest_va, uint32_t offset);
    void set_voice_end_offset(uint32_t guest_va, uint32_t offset);
    void set_voice_loop_offset(uint32_t guest_va, uint32_t offset);
    void set_voice_loop(uint32_t guest_va, uint32_t loop_flag);
    void set_voice_samples_addr(uint32_t guest_va, uint32_t data_va);
    [[nodiscard]] uint32_t get_voice_current_offset(uint32_t guest_va) const;
    [[nodiscard]] uint32_t get_voice_loop_count(uint32_t guest_va) const;

    void set_voice_src_ratio(uint32_t guest_va, float ratio);
    void set_voice_ve(uint32_t guest_va, uint16_t volume);
    void set_voice_device_mix(uint32_t guest_va, uint32_t device,
                              const uint16_t* bus0_vols, size_t num_channels);
    void set_voice_adpcm(uint32_t guest_va, const int16_t coefs[8][2],
                         uint16_t gain, uint16_t pred_scale, int16_t yn1, int16_t yn2);
    void set_voice_adpcm_loop(uint32_t guest_va, uint16_t loop_pred_scale,
                              int16_t loop_yn1, int16_t loop_yn2);

    void set_master_volume(uint16_t volume);
    [[nodiscard]] uint32_t running_voice_count() const;

    // Mixes all running AX voices into int32_t channel buffers (additive or zero-initialized by caller).
    // Advances voice offsets, handles looping, and stops finished one-shot voices.
    void mix_frame(int32_t* out_left, int32_t* out_right, size_t num_samples,
                   GuestMemReadFn read_fn, void* read_user);

    // Decodes Nintendo 4-bit DSP-ADPCM samples directly (for AXDecodeAdpcmData HLE).
    static void decode_adpcm_block(int16_t* dst_samples, uint32_t num_samples,
                                   const uint8_t* src_adpcm, uint32_t src_nibble_offset,
                                   const int16_t coefs[8][2], int16_t& yn1, int16_t& yn2);

private:
    AxVoice* find_voice_locked(uint32_t guest_va);
    const AxVoice* find_voice_locked(uint32_t guest_va) const;
    static bool step_voice_sample(AxVoice& v, GuestMemReadFn read_fn, void* read_user, int16_t& out_sample);

    mutable std::mutex mutex_;
    std::array<AxVoice, MAX_VOICES> voices_{};
    uint16_t master_volume_ = 0x8000u;
};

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

    [[nodiscard]] AxMixer& mixer() noexcept { return mixer_; }
    [[nodiscard]] const AxMixer& mixer() const noexcept { return mixer_; }

    [[nodiscard]] bool is_active() const noexcept { return active_.load(std::memory_order_relaxed); }
    [[nodiscard]] uint64_t frames_submitted() const noexcept { return frames_submitted_.load(std::memory_order_relaxed); }
    [[nodiscard]] uint64_t nonzero_frames() const noexcept { return nonzero_frames_.load(std::memory_order_relaxed); }
    [[nodiscard]] uint32_t sample_rate() const noexcept { return sample_rate_; }
    [[nodiscard]] size_t queued_frames() const noexcept;

private:
    std::atomic<bool> active_{false};
    std::atomic<uint64_t> frames_submitted_{0};
    std::atomic<uint64_t> nonzero_frames_{0};
    uint32_t sample_rate_ = 48000;
    uint32_t channels_ = 2;
    AxMixer mixer_{};
    [[maybe_unused]] void* impl_ = nullptr;
};

} // namespace unative
