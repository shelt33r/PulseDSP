#include "PulseDSP/PeakLimiter.hpp"
#include "PulseDSP/DenormalGuard.hpp"
#include <algorithm>
#include <cmath>

namespace pulsedsp {

PeakLimiter::PeakLimiter() noexcept {
    updateTiming();
    reset();
}

void PeakLimiter::setSampleRate(double sampleRate) noexcept {
    if (sampleRate > 8000.0 && std::fabs(sampleRate - sampleRate_) > 1.0) {
        sampleRate_ = sampleRate;
        updateTiming();
        reset();
    }
}

void PeakLimiter::setEnabled(bool enabled) noexcept {
    enabled_ = enabled;
}

void PeakLimiter::reset() noexcept {
    delayLine_.fill(0.0f);
    delayWriteIdx_ = 0;
    gain_ = 1.0f;
    smoothedMix_ = enabled_ ? 1.0f : 0.0f;
    mixInitialized_ = false;
}

void PeakLimiter::updateTiming() noexcept {
    const double sr = std::max(sampleRate_, 8000.0);
    // ~2.5 ms lookahead, clamped to pre-allocated delay line capacity.
    const size_t la = static_cast<size_t>(std::round(0.0025 * sr));
    lookaheadFrames_ = std::clamp<size_t>(la, 16, kMaxLookaheadFrames - 1);
    // ~60 ms release
    releaseCoeff_ = static_cast<float>(std::exp(-1.0 / (0.060 * sr)));
    // ~7 ms smooth enable/disable crossfade
    mixSmoothCoeff_ = static_cast<float>(1.0 - std::exp(-1.0 / (0.007 * sr)));
}

void PeakLimiter::process(float* interleaved, size_t frames) noexcept {
    if (!interleaved || frames == 0) {
        return;
    }

    const float targetMix = enabled_ ? 1.0f : 0.0f;
    if (!mixInitialized_) {
        smoothedMix_ = targetMix;
        mixInitialized_ = true;
    }

    // Zero-CPU bypass when disabled and fully ramped down.
    if (!enabled_ && smoothedMix_ < 1e-4f) {
        smoothedMix_ = 0.0f;
        return;
    }

    ScopedNoDenormals noDenormals;

    const size_t delayLen = lookaheadFrames_;
    const float attackCoeff = 1.0f - (1.0f / static_cast<float>(delayLen));
    if (!std::isfinite(gain_)) {
        gain_ = 1.0f;
    }

    const bool ramping = std::fabs(targetMix - smoothedMix_) > 1e-4f;
    const float smoothC = mixSmoothCoeff_;
    float mix = smoothedMix_;

    for (size_t i = 0; i < frames; ++i) {
        const float rawL = interleaved[i * 2];
        const float rawR = interleaved[i * 2 + 1];
        const float inL = std::isfinite(rawL) ? rawL : 0.0f;
        const float inR = std::isfinite(rawR) ? rawR : 0.0f;

        // Read delayed sample
        size_t readIdx = delayWriteIdx_ + 1;
        if (readIdx >= delayLen) {
            readIdx = 0;
        }
        const float delL = delayLine_[readIdx * 2];
        const float delR = delayLine_[readIdx * 2 + 1];

        // Write incoming sample into delay line
        delayLine_[delayWriteIdx_ * 2] = inL;
        delayLine_[delayWriteIdx_ * 2 + 1] = inR;
        delayWriteIdx_ = readIdx;

        // Lookahead peak detection on incoming sample
        const float peak = std::max(std::fabs(inL), std::fabs(inR));
        const float targetGain = (peak > kCeilingLinear) ? (kCeilingLinear / peak) : 1.0f;

        if (targetGain < gain_) {
            gain_ = std::min(targetGain, gain_ * attackCoeff + targetGain * (1.0f - attackCoeff));
        } else {
            gain_ = releaseCoeff_ * gain_ + (1.0f - releaseCoeff_) * targetGain;
        }

        // Strict safety ceiling at -0.5 dB
        const float outL = std::clamp(delL * gain_, -kCeilingLinear, kCeilingLinear);
        const float outR = std::clamp(delR * gain_, -kCeilingLinear, kCeilingLinear);

        if (ramping) {
            mix += (targetMix - mix) * smoothC;
            interleaved[i * 2] = inL + mix * (outL - inL);
            interleaved[i * 2 + 1] = inR + mix * (outR - inR);
        } else {
            interleaved[i * 2] = outL;
            interleaved[i * 2 + 1] = outR;
        }
    }

    smoothedMix_ = ramping ? mix : targetMix;
    if (!std::isfinite(gain_)) {
        gain_ = 1.0f;
    }
}

} // namespace pulsedsp
