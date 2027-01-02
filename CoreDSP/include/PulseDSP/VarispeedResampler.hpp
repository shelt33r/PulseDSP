#pragma once

#include "PulseDSP/RingBuffer.hpp"
#include <array>
#include <cstddef>

namespace pulsedsp {

/// Pure C++17 stereo varispeed resampler (0.50x - 2.00x) using 4-point Cubic Hermite
/// (Catmull-Rom) interpolation.
/// Preserves fractional phase and 4 boundary frames across render callbacks.
/// Features Zero-CPU Bypass when rate == 1.00x.
class VarispeedResampler {
public:
    static constexpr float kMinRate = 0.50f;
    static constexpr float kMaxRate = 2.00f;
    static constexpr size_t kMaxChunkFrames = 512;

    VarispeedResampler() noexcept;

    void setSampleRate(double sampleRate) noexcept;
    void reset() noexcept;

    /// Render `outFrames` stereo interleaved frames from `ring` at `rate`.
    /// `outSourceFramesConsumed` receives the exact fractional number of source frames consumed.
    /// Returns the number of output frames written (remainder is zero-filled on underrun).
    size_t process(RingBuffer& ring,
                   float* interleavedOut,
                   size_t outFrames,
                   float rate,
                   double& outSourceFramesConsumed) noexcept;

private:
    static float hermite4(float xm1, float x0, float x1, float x2, float t) noexcept;

    double sampleRate_{48000.0};
    float rateSmoothCoeff_{0.002971f}; // ~7 ms one-pole @ 48 kHz
    float smoothedRate_{1.0f};
    bool rateInitialized_{false};

    // 4-frame stereo history tail from the previous callback for seamless boundary interpolation.
    std::array<float, 4 * 2> hist_{};
    bool hasHistory_{false};
    double fracPos_{0.0};

    // Pre-allocated scratch buffer for chunked ring peeks (no RT allocations).
    std::array<float, (kMaxChunkFrames * 2 + 16) * 2> peekScratch_{};
};

} // namespace pulsedsp
