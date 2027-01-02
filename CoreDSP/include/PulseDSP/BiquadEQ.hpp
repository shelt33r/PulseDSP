#pragma once

#include <array>
#include <cstddef>

namespace pulsedsp {

/// 10-band ISO Graphic/Parametric Biquad Equalizer.
/// Bands: 32, 64, 125, 250, 500, 1k, 2k, 4k, 8k, 16k Hz (-12 dB to +12 dB).
/// Features Zero-CPU Bypass when bypassed or all bands are flat (|gain| < 0.05 dB).
class BiquadEQ {
public:
    static constexpr size_t kNumBands = 10;
    static constexpr std::array<float, kNumBands> kCenterFreqs = {
        32.0f, 64.0f, 125.0f, 250.0f, 500.0f, 1000.0f, 2000.0f, 4000.0f, 8000.0f, 16000.0f
    };

    BiquadEQ() noexcept;

    void setSampleRate(double sampleRate) noexcept;
    void setBypass(bool bypass) noexcept;
    void setBandGain(size_t bandIndex, float gainDb) noexcept;
    void setAllBandGains(const std::array<float, kNumBands>& gainsDb) noexcept;

    bool isFlatOrBypassed() const noexcept;
    void reset() noexcept;

    void process(float* interleaved, size_t frames) noexcept;

private:
    struct Coeffs {
        double b0{1.0}, b1{0.0}, b2{0.0};
        double a1{0.0}, a2{0.0};
    };

    struct State {
        double z1L{0.0}, z2L{0.0};
        double z1R{0.0}, z2R{0.0};
    };

    void updateBandCoeffs(size_t bandIndex) noexcept;
    void updateAllCoeffs() noexcept;

    double sampleRate_{48000.0};
    bool bypass_{false};
    bool allFlat_{true};
    bool bypassInitialized_{false};
    float bypassMix_{1.0f};
    float bypassSmoothCoeff_{0.002971f}; // ~7 ms one-pole @ 48 kHz
    std::array<float, kNumBands> gainsDb_{};
    std::array<Coeffs, kNumBands> coeffs_{};
    std::array<State, kNumBands> state_{};
};

} // namespace pulsedsp
