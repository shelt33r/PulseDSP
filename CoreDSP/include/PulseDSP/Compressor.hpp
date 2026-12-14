#pragma once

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
    void reset() noexcept;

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
    };

    static Params paramsForPreset(CompressorPreset preset) noexcept;
    void updateCoefficients() noexcept;

    double sampleRate_{48000.0};
    CompressorPreset preset_{CompressorPreset::RoughRiderPunch};
    Params params_{};

    float attackCoeff_{0.0f};
    float releaseCoeff_{0.0f};
    float envDb_{-96.0f};
};

} // namespace pulsedsp
