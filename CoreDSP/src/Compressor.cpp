#include "PulseDSP/Compressor.hpp"
#include <algorithm>
#include <cmath>

namespace pulsedsp {

namespace {
constexpr float kEpsilon = 1e-9f;

inline float linToDb(float x) noexcept {
    return 20.0f * std::log10(std::max(x, kEpsilon));
}

inline float dbToLin(float db) noexcept {
    return std::pow(10.0f, db * 0.05f);
}
} // namespace

Compressor::Compressor() noexcept {
    params_ = paramsForPreset(preset_);
    updateCoefficients();
}

Compressor::Params Compressor::paramsForPreset(CompressorPreset preset) noexcept {
    switch (preset) {
        case CompressorPreset::RoughRiderPunch:
            return {-22.0f, 6.5f, 4.0f, 65.0f, 4.0f, 5.0f, 0.25f};
        case CompressorPreset::WarmGlue:
            return {-16.0f, 3.0f, 15.0f, 120.0f, 6.0f, 2.5f, 0.10f};
        case CompressorPreset::VocalPress:
            return {-20.0f, 4.5f, 6.0f, 90.0f, 5.0f, 3.5f, 0.05f};
        case CompressorPreset::HeavySmash:
            return {-28.0f, 10.0f, 2.0f, 45.0f, 3.0f, 8.0f, 0.35f};
    }
    return {-22.0f, 6.5f, 4.0f, 65.0f, 4.0f, 5.0f, 0.25f};
}

void Compressor::setSampleRate(double sampleRate) noexcept {
    if (sampleRate > 8000.0 && std::fabs(sampleRate - sampleRate_) > 1.0) {
        sampleRate_ = sampleRate;
        updateCoefficients();
    }
}

void Compressor::setPreset(CompressorPreset preset) noexcept {
    if (preset != preset_) {
        preset_ = preset;
        params_ = paramsForPreset(preset);
        updateCoefficients();
    }
}

void Compressor::reset() noexcept {
    envDb_ = -96.0f;
}

void Compressor::updateCoefficients() noexcept {
    const double sr = std::max(sampleRate_, 8000.0);
    attackCoeff_ = static_cast<float>(std::exp(-1.0 / (0.001 * params_.attackMs * sr)));
    releaseCoeff_ = static_cast<float>(std::exp(-1.0 / (0.001 * params_.releaseMs * sr)));
}

void Compressor::process(float* interleaved, size_t frames) noexcept {
    if (frames == 0) {
        return;
    }

    const float thresh = params_.thresholdDb;
    const float ratio = params_.ratio;
    const float knee = params_.kneeDb;
    const float halfKnee = knee * 0.5f;
    const float invRatioMinusOne = (1.0f / ratio) - 1.0f;
    const float makeupLin = dbToLin(params_.makeupDb);
    const float warmth = params_.warmth;

    for (size_t i = 0; i < frames; ++i) {
        const float l = interleaved[i * 2];
        const float r = interleaved[i * 2 + 1];

        // Stereo-linked peak/RMS blend detector.
        const float peak = std::max(std::fabs(l), std::fabs(r));
        const float rms = std::sqrt(0.5f * (l * l + r * r) + kEpsilon);
        const float detectorLin = 0.65f * peak + 0.35f * rms;
        const float detectorDb = std::max(-96.0f, linToDb(detectorLin));

        // Smooth attack / release in dB domain.
        if (detectorDb > envDb_) {
            envDb_ = attackCoeff_ * envDb_ + (1.0f - attackCoeff_) * detectorDb;
        } else {
            envDb_ = releaseCoeff_ * envDb_ + (1.0f - releaseCoeff_) * detectorDb;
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
            gainReductionDb = invRatioMinusOne * (x * x) / (2.0f * knee);
        }

        const float gain = dbToLin(gainReductionDb) * makeupLin;
        float outL = l * gain;
        float outR = r * gain;

        // Subtle analog-style soft saturation for RoughRider-like warmth.
        if (warmth > 0.001f) {
            const float drive = 1.0f + warmth * 0.9f;
            const float invNorm = 1.0f / std::tanh(drive);
            outL = (1.0f - warmth) * outL + warmth * (std::tanh(outL * drive) * invNorm);
            outR = (1.0f - warmth) * outR + warmth * (std::tanh(outR * drive) * invNorm);
        }

        interleaved[i * 2] = outL;
        interleaved[i * 2 + 1] = outR;
    }
}

} // namespace pulsedsp
