#pragma once

#include <atomic>
#include <cstddef>

namespace pulsedsp {

enum class CompressorPreset : int {
    RoughRiderPunch = 0,
    WarmGlue = 1,
    VocalPress = 2,
    HeavySmash = 3
};

/// Built-in cross-platform C++17 studio compressor (Mode A).
/// Stereo-linked feed-forward envelope follower with soft knee, attack/release ballistics,
/// subtle analog warmth saturation, and makeup gain.
class Compressor {
public:
    Compressor() noexcept;

    void setSampleRate(double sampleRate) noexcept;
    void setPreset(CompressorPreset preset) noexcept;
    void setThresholdDb(float thresholdDb) noexcept;
    void setRatio(float ratio) noexcept;
    void setAttackMs(float attackMs) noexcept;
    void setReleaseMs(float releaseMs) noexcept;
    void setMakeupDb(float makeupDb) noexcept;
    void setSidechainHpfHz(float hz) noexcept;
    void setMix(float mix) noexcept;
    void reset() noexcept;

    /// Last block peak gain reduction in dB (<= 0.0f). Lock-free, safe to read from UI thread.
    float getGainReductionDb() const noexcept { return gainReductionDb_.load(std::memory_order_relaxed); }

    void process(float* interleaved, size_t frames) noexcept;

private:
    struct Params {
        float thresholdDb;
        float ratio;
        float attackMs;
        float releaseMs;
        float kneeDb;
        float makeupDb;
        float warmth;
        float mix;
    };

    static Params paramsForPreset(CompressorPreset preset) noexcept;
    void updateCoefficients() noexcept;
    void updateAutoMakeup() noexcept;

    double sampleRate_{48000.0};
    CompressorPreset preset_{CompressorPreset::RoughRiderPunch};
    Params params_{};

    float attackCoeff_{0.0f};
    float releaseCoeff_{0.0f};
    float envDb_{-96.0f};

    // 2nd-order Butterworth Sidechain High-Pass Filter state & coeffs
    float sidechainHpfHz_{160.0f};
    float scB0_{1.0f}, scB1_{0.0f}, scB2_{0.0f};
    float scA1_{0.0f}, scA2_{0.0f};
    float scZ1L_{0.0f}, scZ2L_{0.0f};
    float scZ1R_{0.0f}, scZ2R_{0.0f};

    std::atomic<float> gainReductionDb_{0.0f};
};

} // namespace pulsedsp
