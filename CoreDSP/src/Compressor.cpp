#include "PulseDSP/Compressor.hpp"
#include "PulseDSP/DenormalGuard.hpp"
#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstring>

namespace pulsedsp {

namespace {
constexpr float kEpsilon = 1e-9f;
constexpr double kPi = 3.14159265358979323846;

// Fast IEEE-754 log2(x) for positive finite x (max error ~2e-4, ~0.001 dB).
inline float fastLog2f(float x) noexcept {
    uint32_t bits = 0;
    std::memcpy(&bits, &x, sizeof(bits));
    const float exp = static_cast<float>(static_cast<int32_t>((bits >> 23) & 0xFFu) - 127);
    bits = (bits & 0x007FFFFFu) | 0x3F800000u;
    float m = 0.0f;
    std::memcpy(&m, &bits, sizeof(m));
    // Cubic Chebyshev fit for log2(m) on [1, 2) (max error ~0.005 dB).
    const float log2m = (((0.15270028f * m - 1.02680491f) * m + 3.01116215f) * m) - 2.13623207f;
    return exp + log2m;
}

// Fast IEEE-754 2^x (max relative error ~2e-4).
inline float fastExp2f(float x) noexcept {
    const float clamped = std::clamp(x, -126.0f, 126.0f);
    const float xi = std::floor(clamped);
    const float f = clamped - xi;
    // Cubic minimax fit for 2^f on [0, 1)
    const float p = ((0.07944154168f * f + 0.22741127776f) * f + 0.69314718056f) * f + 1.0f;
    uint32_t expBits = static_cast<uint32_t>(static_cast<int32_t>(xi) + 127) << 23;
    float scale = 0.0f;
    std::memcpy(&scale, &expBits, sizeof(scale));
    return p * scale;
}

// Fast smooth Padé [3/2] approximation for tanh(x), exact saturation outside [-3, 3].
inline float fastTanhf(float x) noexcept {
    if (x <= -3.0f) return -1.0f;
    if (x >= 3.0f) return 1.0f;
    const float x2 = x * x;
    return x * (27.0f + x2) / (27.0f + 9.0f * x2);
}

// 20*log10(x) = (20 / log2(10)) * log2(x)
inline float linToDb(float x) noexcept {
    return 6.020599913f * fastLog2f(std::max(x, kEpsilon));
}

// 10^(db/20) = 2^(db * log2(10) / 20)
inline float dbToLin(float db) noexcept {
    return fastExp2f(db * 0.166096405f);
}

// Flush values that would decay into the denormal range (slow on many ARM cores) or are non-finite.
inline void flushDenormal(float& v) noexcept {
    if (!std::isfinite(v) || std::fabs(v) < 1e-20f) {
        v = 0.0f;
    }
}
} // namespace

Compressor::Compressor() noexcept {
    params_ = paramsForPreset(preset_);
    updateCoefficients();
}

Compressor::Params Compressor::paramsForPreset(CompressorPreset preset) noexcept {
    switch (preset) {
        case CompressorPreset::RoughRiderPunch:
            return {-16.0f, 2.0f, 50.0f, 80.0f, 5.0f, 4.0f, 0.20f, 0.50f};
        case CompressorPreset::WarmGlue:
            return {-14.0f, 2.5f, 20.0f, 140.0f, 6.0f, 1.5f, 0.12f, 0.80f};
        case CompressorPreset::VocalPress:
            return {-18.0f, 3.5f, 8.0f, 100.0f, 5.0f, 2.5f, 0.08f, 0.90f};
        case CompressorPreset::HeavySmash:
            return {-22.0f, 7.0f, 3.0f, 60.0f, 4.0f, 4.5f, 0.28f, 0.90f};
    }
    return {-16.0f, 2.0f, 50.0f, 80.0f, 5.0f, 4.0f, 0.20f, 0.50f};
}

void Compressor::setSampleRate(double sampleRate) noexcept {
    if (sampleRate > 8000.0 && std::fabs(sampleRate - sampleRate_) > 1.0) {
        sampleRate_ = sampleRate;
        updateCoefficients();
    }
}

void Compressor::setPreset(CompressorPreset preset) noexcept {
    preset_ = preset;
    params_ = paramsForPreset(preset);
    updateCoefficients();
}

void Compressor::setThresholdDb(float thresholdDb) noexcept {
    const float safe = std::isfinite(thresholdDb) ? thresholdDb : -16.0f;
    params_.thresholdDb = std::clamp(safe, -40.0f, 0.0f);
}

void Compressor::setRatio(float ratio) noexcept {
    const float safe = std::isfinite(ratio) ? ratio : 1.0f;
    params_.ratio = std::clamp(safe, 1.0f, 20.0f);
}

void Compressor::setAttackMs(float attackMs) noexcept {
    const float safe = std::isfinite(attackMs) ? attackMs : 50.0f;
    params_.attackMs = std::clamp(safe, 1.0f, 100.0f);
    updateCoefficients();
}

void Compressor::setReleaseMs(float releaseMs) noexcept {
    const float safe = std::isfinite(releaseMs) ? releaseMs : 80.0f;
    params_.releaseMs = std::clamp(safe, 10.0f, 500.0f);
    updateCoefficients();
}

void Compressor::setMakeupDb(float makeupDb) noexcept {
    const float safe = std::isfinite(makeupDb) ? makeupDb : 0.0f;
    params_.makeupDb = std::clamp(safe, -12.0f, 24.0f);
}

void Compressor::setSidechainHpfHz(float hz) noexcept {
    const float safe = std::isfinite(hz) ? hz : 160.0f;
    const float clamped = std::clamp(safe, 20.0f, 500.0f);
    if (std::fabs(clamped - sidechainHpfHz_) > 0.1f) {
        sidechainHpfHz_ = clamped;
        updateCoefficients();
    }
}

void Compressor::setMix(float mix) noexcept {
    const float safe = std::isfinite(mix) ? mix : 0.0f;
    params_.mix = std::clamp(safe, 0.0f, 1.0f);
}

void Compressor::updateAutoMakeup() noexcept {
    const float reductionFactor = 1.0f - (1.0f / std::max(1.0f, params_.ratio));
    params_.makeupDb = std::clamp((-params_.thresholdDb) * reductionFactor * 0.22f, 0.0f, 6.0f);
}

void Compressor::reset() noexcept {
    envDb_ = -96.0f;
    scZ1L_ = 0.0f;
    scZ2L_ = 0.0f;
    scZ1R_ = 0.0f;
    scZ2R_ = 0.0f;
    gainReductionDb_.store(0.0f, std::memory_order_relaxed);
}

void Compressor::updateCoefficients() noexcept {
    const double sr = std::max(sampleRate_, 8000.0);
    attackCoeff_ = static_cast<float>(std::exp(-1.0 / (0.001 * params_.attackMs * sr)));
    releaseCoeff_ = static_cast<float>(std::exp(-1.0 / (0.001 * params_.releaseMs * sr)));

    // 2nd-order Butterworth Sidechain High-Pass Filter
    const double w0 = 2.0 * kPi * static_cast<double>(sidechainHpfHz_) / sr;
    const double cosw0 = std::cos(w0);
    const double sinw0 = std::sin(w0);
    const double alpha = sinw0 / (2.0 * 0.7071067811865476);
    const double a0 = 1.0 + alpha;
    scB0_ = static_cast<float>(((1.0 + cosw0) * 0.5) / a0);
    scB1_ = static_cast<float>((-(1.0 + cosw0)) / a0);
    scB2_ = scB0_;
    scA1_ = static_cast<float>((-2.0 * cosw0) / a0);
    scA2_ = static_cast<float>((1.0 - alpha) / a0);
}

void Compressor::process(float* interleaved, size_t frames) noexcept {
    if (!interleaved || frames == 0) {
        return;
    }

    ScopedNoDenormals noDenormals;

    const float thresh = params_.thresholdDb;
    const float ratio = params_.ratio;
    const float knee = params_.kneeDb;
    const float halfKnee = knee * 0.5f;
    const float invRatioMinusOne = (1.0f / ratio) - 1.0f;
    const float makeupLin = dbToLin(params_.makeupDb);
    const float warmth = params_.warmth;
    const float mix = params_.mix;

    // Loop-invariant saturation constants.
    const bool useWarmth = warmth > 0.001f;
    const float drive = 1.0f + warmth * 0.9f;
    const float invNorm = useWarmth ? 1.0f / fastTanhf(drive) : 1.0f;
    const float dryWarm = 1.0f - warmth;
    const float invTwoKnee = knee > 0.0f ? 1.0f / (2.0f * knee) : 0.0f;

    // Power: at mix == 0 the output equals the input, so skip gain (exp), makeup, tanh and the
    // output writes. The sidechain filter + level detector still run so envDb_ / filter state
    // track the signal exactly as with mix > 0 (no state loss on a 0 -> >0 mix switch).
    const bool wetActive = mix > 0.0f;
    float minGrDb = 0.0f;

    for (size_t i = 0; i < frames; ++i) {
        const float rawL = interleaved[i * 2];
        const float rawR = interleaved[i * 2 + 1];
        const bool lFinite = std::isfinite(rawL);
        const bool rFinite = std::isfinite(rawR);
        const float l = lFinite ? std::clamp(rawL, -1e6f, 1e6f) : 0.0f;
        const float r = rFinite ? std::clamp(rawR, -1e6f, 1e6f) : 0.0f;

        // Sidechain HPF (~110 Hz) so sub-bass does not pump the full mix.
        const float scL = scB0_ * l + scZ1L_;
        scZ1L_ = scB1_ * l - scA1_ * scL + scZ2L_;
        scZ2L_ = scB2_ * l - scA2_ * scL;

        const float scR = scB0_ * r + scZ1R_;
        scZ1R_ = scB1_ * r - scA1_ * scR + scZ2R_;
        scZ2R_ = scB2_ * r - scA2_ * scR;

        // Stereo-linked peak/RMS blend detector on sidechain-filtered signal.
        const float peak = std::max(std::fabs(scL), std::fabs(scR));
        const float rms = std::sqrt(0.5f * (scL * scL + scR * scR) + kEpsilon);
        const float detectorLin = 0.65f * peak + 0.35f * rms;
        const float detectorDb = std::clamp(linToDb(detectorLin), -96.0f, 120.0f);

        if (!std::isfinite(envDb_)) {
            envDb_ = -96.0f;
        }
        // Smooth attack / release in dB domain.
        if (detectorDb > envDb_) {
            envDb_ = attackCoeff_ * envDb_ + (1.0f - attackCoeff_) * detectorDb;
        } else {
            envDb_ = releaseCoeff_ * envDb_ + (1.0f - releaseCoeff_) * detectorDb;
        }

        if ((i & 255u) == 255u) {
            flushDenormal(scZ1L_); flushDenormal(scZ2L_);
            flushDenormal(scZ1R_); flushDenormal(scZ2R_);
        }

        if (!wetActive) {
            if (!lFinite) interleaved[i * 2] = 0.0f;
            if (!rFinite) interleaved[i * 2 + 1] = 0.0f;
            continue;
        }

        // Soft-knee gain computer.
        const float overDb = envDb_ - thresh;
        float gainReductionDb = 0.0f;
        if (overDb <= -halfKnee) {
            gainReductionDb = 0.0f;
        } else if (overDb >= halfKnee) {
            gainReductionDb = overDb * invRatioMinusOne;
        } else {
            const float x = overDb + halfKnee;
            gainReductionDb = invRatioMinusOne * (x * x) * invTwoKnee;
        }

        if (gainReductionDb < minGrDb) {
            minGrDb = gainReductionDb;
        }

        // Skip exp() when no reduction is applied (most of the time below threshold).
        const float gain = (gainReductionDb == 0.0f ? 1.0f : dbToLin(gainReductionDb)) * makeupLin;
        float wetL = l * gain;
        float wetR = r * gain;

        // Subtle analog-style soft saturation for RoughRider-like warmth.
        if (useWarmth) {
            wetL = dryWarm * wetL + warmth * (fastTanhf(wetL * drive) * invNorm);
            wetR = dryWarm * wetR + warmth * (fastTanhf(wetR * drive) * invNorm);
        }

        interleaved[i * 2] = l + mix * (wetL - l);
        interleaved[i * 2 + 1] = r + mix * (wetR - r);
    }

    gainReductionDb_.store(wetActive ? minGrDb : 0.0f, std::memory_order_relaxed);

    flushDenormal(scZ1L_); flushDenormal(scZ2L_);
    flushDenormal(scZ1R_); flushDenormal(scZ2R_);
}

} // namespace pulsedsp
