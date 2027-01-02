#pragma once

#include <array>
#include <cstddef>

namespace pulsedsp {

/// Lightweight lookahead peak limiter with -0.5 dB ceiling (~0.944060876 linear).
/// Zero heap allocations; uses a fixed pre-allocated lookahead delay line.
class PeakLimiter {
public:
    static constexpr float kCeilingLinear = 0.944060876f; // 10^(-0.5 / 20)
    static constexpr size_t kMaxLookaheadFrames = 512;

    PeakLimiter() noexcept;

    void setSampleRate(double sampleRate) noexcept;
    void setEnabled(bool enabled) noexcept;
    bool isEnabled() const noexcept { return enabled_; }
    void reset() noexcept;

    void process(float* interleaved, size_t frames) noexcept;

private:
    void updateTiming() noexcept;

    double sampleRate_{48000.0};
    bool enabled_{false};
    bool mixInitialized_{false};
    float smoothedMix_{0.0f};
    float mixSmoothCoeff_{0.002971f}; // ~7 ms one-pole @ 48 kHz

    size_t lookaheadFrames_{120}; // ~2.5 ms @ 48 kHz
    size_t delayWriteIdx_{0};
    float releaseCoeff_{0.999f};
    float gain_{1.0f};

    std::array<float, kMaxLookaheadFrames * 2> delayLine_{};
};

} // namespace pulsedsp
