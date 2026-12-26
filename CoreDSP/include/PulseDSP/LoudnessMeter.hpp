#pragma once

#include <cstddef>
#include <vector>

namespace pulsedsp {

/// Standalone, zero-dependency ITU-R BS.1770-4 / EBU R128 integrated loudness meter.
/// Designed for background (non-realtime) analysis of interleaved stereo Float32 PCM.
class LoudnessMeter {
public:
    static constexpr double kTargetLufs = -18.0;
    static constexpr double kAbsoluteGateLufs = -70.0;
    static constexpr double kRelativeGateLu = -10.0;
    static constexpr float kMinValidLufs = -100.0f;

    explicit LoudnessMeter(double sampleRate = 48000.0) noexcept;

    void setSampleRate(double sampleRate) noexcept;
    double sampleRate() const noexcept { return sampleRate_; }

    void reset() noexcept;

    /// Feed interleaved stereo Float32 frames (2 * frames floats).
    void process(const float* interleavedStereo, size_t frames) noexcept;

    /// Returns integrated gated loudness in LUFS, or -100.0f if no audio passed the absolute gate.
    float integratedLufs() const noexcept;

    /// Returns max absolute sample peak observed (linear, >= 0.0f).
    float samplePeak() const noexcept { return samplePeak_; }

    /// Computes ReplayGain adjustment in dB to hit targetLufs + preampDb, clamping positive gain by samplePeak to prevent clipping.
    static float computeGainDb(float lufs,
                               float samplePeak,
                               float targetLufs = static_cast<float>(kTargetLufs),
                               float preampDb = 0.0f) noexcept;

private:
    struct Biquad {
        double b0{1.0}, b1{0.0}, b2{0.0};
        double a1{0.0}, a2{0.0};
        double z1L{0.0}, z2L{0.0};
        double z1R{0.0}, z2R{0.0};

        void reset() noexcept {
            z1L = z2L = z1R = z2R = 0.0;
        }

        void flushDenormals() noexcept;

        void processSample(double inL, double inR, double& outL, double& outR) noexcept {
            outL = b0 * inL + z1L;
            z1L = b1 * inL - a1 * outL + z2L;
            z2L = b2 * inL - a2 * outL;

            outR = b0 * inR + z1R;
            z1R = b1 * inR - a1 * outR + z2R;
            z2R = b2 * inR - a2 * outR;
        }
    };

    void updateFilterCoeffs() noexcept;

    double sampleRate_{48000.0};
    Biquad shelf_;
    Biquad highpass_;

    size_t blockSize_{19200};   // 400 ms
    size_t hopSize_{4800};      // 100 ms (75% overlap)
    size_t framesInHop_{0};
    double hopEnergyAccum_{0.0};

    // Ring of the last 4 sub-block (100 ms) mean energies to form 400 ms overlapping blocks.
    double subBlockEnergy_[4]{0.0, 0.0, 0.0, 0.0};
    size_t subBlockWriteIdx_{0};
    size_t subBlocksFilled_{0};

    std::vector<double> blockEnergies_;
    float samplePeak_{0.0f};
};

} // namespace pulsedsp
