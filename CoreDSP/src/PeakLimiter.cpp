#include "PulseDSP/PeakLimiter.hpp"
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
}

void PeakLimiter::updateTiming() noexcept {
    const double sr = std::max(sampleRate_, 8000.0);
    // ~2.5 ms lookahead, clamped to pre-allocated delay line capacity.
    const size_t la = static_cast<size_t>(std::round(0.0025 * sr));
    lookaheadFrames_ = std::clamp<size_t>(la, 16, kMaxLookaheadFrames - 1);
    // ~60 ms release
    releaseCoeff_ = static_cast<float>(std::exp(-1.0 / (0.060 * sr)));
}

void PeakLimiter::process(float* interleaved, size_t frames) noexcept {
    if (!interleaved || !enabled_ || frames == 0) {
        return;
    }

    const size_t delayLen = lookaheadFrames_;
    // Loop-invariant (was a float division per attacking sample).
    const float attackCoeff = 1.0f - (1.0f / static_cast<float>(delayLen));

    for (size_t i = 0; i < frames; ++i) {
        const float rawL = interleaved[i * 2];
        const float rawR = interleaved[i * 2 + 1];
        const float inL = std::isfinite(rawL) ? rawL : 0.0f;
        const float inR = std::isfinite(rawR) ? rawR : 0.0f;

        // Read delayed sample
        // Wrap with a compare instead of an integer modulo per sample.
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
            // Instant/fast attack over lookahead window
            gain_ = std::min(targetGain, gain_ * attackCoeff + targetGain * (1.0f - attackCoeff));
        } else {
            gain_ = releaseCoeff_ * gain_ + (1.0f - releaseCoeff_) * targetGain;
        }
        if (!std::isfinite(gain_)) {
            gain_ = 1.0f;
        }

        float outL = delL * gain_;
        float outR = delR * gain_;

        if (!std::isfinite(outL)) outL = 0.0f;
        if (!std::isfinite(outR)) outR = 0.0f;

        // Strict safety ceiling at -0.5 dB
        outL = std::clamp(outL, -kCeilingLinear, kCeilingLinear);
        outR = std::clamp(outR, -kCeilingLinear, kCeilingLinear);

        interleaved[i * 2] = outL;
        interleaved[i * 2 + 1] = outR;
    }
}

} // namespace pulsedsp
