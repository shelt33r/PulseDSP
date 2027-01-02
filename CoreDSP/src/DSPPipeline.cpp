#include "PulseDSP/DSPPipeline.hpp"
#include "PulseDSP/DenormalGuard.hpp"
#include <algorithm>
#include <cmath>
#include <cstring>

namespace pulsedsp {

DSPPipeline::DSPPipeline() noexcept {
    for (auto& g : eqBandGains_) {
        g.store(0.0f, std::memory_order_relaxed);
    }
    compParamsDirty_.store(true, std::memory_order_relaxed);
    eqDirty_.store(true, std::memory_order_relaxed);
    resetDSPState();
}

void DSPPipeline::setSampleRate(double sampleRate) noexcept {
    if (std::isfinite(sampleRate) && sampleRate > 8000.0) {
        sampleRate_.store(sampleRate, std::memory_order_relaxed);
        smoothCoeff_ = static_cast<float>(1.0 - std::exp(-1.0 / (0.007 * sampleRate)));
        resampler_.setSampleRate(sampleRate);
        compressor_.setSampleRate(sampleRate);
        eq_.setSampleRate(sampleRate);
        limiter_.setSampleRate(sampleRate);
        bassMonoDirty_.store(true, std::memory_order_release);
    }
}

void DSPPipeline::resetDSPState() noexcept {
    resampler_.reset();
    compressor_.reset();
    eq_.reset();
    limiter_.reset();
    smoothedReplayGainLin_ = replayGainLin_.load(std::memory_order_relaxed);
    smoothedOutputGainLin_ = compressorOutputGainLin_.load(std::memory_order_relaxed);
    smoothedPostEqGainLin_ = postEqOutputGainLin_.load(std::memory_order_relaxed);
    smoothedStereoWidth_ = stereoWidth_.load(std::memory_order_relaxed);
    smoothedBalL_ = balanceGainL_.load(std::memory_order_relaxed);
    smoothedBalR_ = balanceGainR_.load(std::memory_order_relaxed);
    smoothedCrossfeedLevel_ = crossfeedLevel_.load(std::memory_order_relaxed);
    smoothedCompMix_ = compressorBypass_.load(std::memory_order_relaxed) ? 0.0f : 1.0f;
    compBypassInitialized_ = false;
    bmZ1_ = 0.0f;
    bmZ2_ = 0.0f;
    cfDelayL_.fill(0.0f);
    cfDelayR_.fill(0.0f);
    cfWriteIdx_ = 0;
    cfLpfStateL_ = 0.0f;
    cfLpfStateR_ = 0.0f;
    matchedDryGain_ = 1.0f;
    smoothedMatchedDryGain_ = 1.0f;
    outputPeakLin_.store(0.0f, std::memory_order_relaxed);
    fadeInSamplesRemaining_ = 64;
    compParamsDirty_.store(true, std::memory_order_release);
    eqDirty_.store(true, std::memory_order_release);
    bassMonoDirty_.store(true, std::memory_order_release);
}

void DSPPipeline::setSpeed(float speed) noexcept {
    const float safe = std::isfinite(speed) ? speed : 1.0f;
    float clamped = std::clamp(safe, VarispeedResampler::kMinRate, VarispeedResampler::kMaxRate);
    if (std::fabs(clamped - 1.0f) < 0.005f) {
        clamped = 1.0f;
    }
    speed_.store(clamped, std::memory_order_relaxed);
}

void DSPPipeline::setReplayGainDb(float gainDb) noexcept {
    const float safe = std::isfinite(gainDb) ? gainDb : 0.0f;
    float clamped = std::clamp(safe, -24.0f, 24.0f);
    if (std::fabs(clamped) < 0.01f) {
        clamped = 0.0f;
    }
    replayGainDb_.store(clamped, std::memory_order_relaxed);
    replayGainLin_.store(clamped == 0.0f ? 1.0f : std::pow(10.0f, clamped * 0.05f), std::memory_order_relaxed);
}

void DSPPipeline::setCompressorBypass(bool bypass) noexcept {
    compressorBypass_.store(bypass, std::memory_order_relaxed);
}

void DSPPipeline::setCompressorPreset(CompressorPreset preset) noexcept {
    compressorPreset_.store(static_cast<int>(preset), std::memory_order_relaxed);
    compUseCustom_.store(false, std::memory_order_relaxed);
    compCustomMakeup_.store(false, std::memory_order_relaxed);
    compParamsDirty_.store(true, std::memory_order_release);
}

void DSPPipeline::setCompressorParams(float thresholdDb, float ratio, float attackMs, float releaseMs, float mix) noexcept {
    const float safeThresh = std::isfinite(thresholdDb) ? thresholdDb : -16.0f;
    const float safeRatio = std::isfinite(ratio) ? ratio : 2.0f;
    const float safeAttack = std::isfinite(attackMs) ? attackMs : 50.0f;
    const float safeRelease = std::isfinite(releaseMs) ? releaseMs : 80.0f;
    const float safeMix = std::isfinite(mix) ? mix : 0.0f;
    compThresholdDb_.store(std::clamp(safeThresh, -40.0f, 0.0f), std::memory_order_relaxed);
    compRatio_.store(std::clamp(safeRatio, 1.0f, 20.0f), std::memory_order_relaxed);
    compAttackMs_.store(std::clamp(safeAttack, 1.0f, 100.0f), std::memory_order_relaxed);
    compReleaseMs_.store(std::clamp(safeRelease, 10.0f, 500.0f), std::memory_order_relaxed);
    compMix_.store(std::clamp(safeMix, 0.0f, 1.0f), std::memory_order_relaxed);
    compUseCustom_.store(true, std::memory_order_relaxed);
    compParamsDirty_.store(true, std::memory_order_release);
}

void DSPPipeline::setCompressorMakeupDb(float makeupDb) noexcept {
    const float safe = std::isfinite(makeupDb) ? makeupDb : 0.0f;
    compMakeupDb_.store(std::clamp(safe, -12.0f, 24.0f), std::memory_order_relaxed);
    compCustomMakeup_.store(true, std::memory_order_relaxed);
    compParamsDirty_.store(true, std::memory_order_release);
}

void DSPPipeline::setCompressorSidechainHpfHz(float hz) noexcept {
    const float safe = std::isfinite(hz) ? hz : 160.0f;
    compSidechainHpfHz_.store(std::clamp(safe, 20.0f, 500.0f), std::memory_order_relaxed);
    compParamsDirty_.store(true, std::memory_order_release);
}

void DSPPipeline::setCompressorOutputGainDb(float gainDb) noexcept {
    const float safe = std::isfinite(gainDb) ? gainDb : 0.0f;
    const float clamped = std::clamp(safe, -18.0f, 12.0f);
    compressorOutputGainDb_.store(clamped, std::memory_order_relaxed);
    compressorOutputGainLin_.store(std::pow(10.0f, clamped * 0.05f), std::memory_order_relaxed);
}

void DSPPipeline::setPostEqOutputGainDb(float gainDb) noexcept {
    const float safe = std::isfinite(gainDb) ? gainDb : 0.0f;
    const float clamped = std::clamp(safe, -18.0f, 12.0f);
    postEqOutputGainDb_.store(clamped, std::memory_order_relaxed);
    postEqOutputGainLin_.store(std::pow(10.0f, clamped * 0.05f), std::memory_order_relaxed);
}

void DSPPipeline::setEQBypass(bool bypass) noexcept {
    eqBypass_.store(bypass, std::memory_order_relaxed);
    eqDirty_.store(true, std::memory_order_release);
}

void DSPPipeline::setEQBandGain(size_t bandIndex, float gainDb) noexcept {
    if (bandIndex < BiquadEQ::kNumBands) {
        const float safe = std::isfinite(gainDb) ? gainDb : 0.0f;
        eqBandGains_[bandIndex].store(std::clamp(safe, -12.0f, 12.0f), std::memory_order_relaxed);
        eqDirty_.store(true, std::memory_order_release);
    }
}

float DSPPipeline::eqBandGain(size_t bandIndex) const noexcept {
    if (bandIndex < BiquadEQ::kNumBands) {
        return eqBandGains_[bandIndex].load(std::memory_order_relaxed);
    }
    return 0.0f;
}

void DSPPipeline::setLimiterEnabled(bool enabled) noexcept {
    limiterEnabled_.store(enabled, std::memory_order_relaxed);
}

void DSPPipeline::setPeakMeterEnabled(bool enabled) noexcept {
    peakMeterEnabled_.store(enabled, std::memory_order_relaxed);
    if (!enabled) {
        outputPeakLin_.store(0.0f, std::memory_order_relaxed);
    }
}

float DSPPipeline::getOutputPeakDb() const noexcept {
    const float peak = outputPeakLin_.load(std::memory_order_relaxed);
    if (peak <= 1e-5f) {
        return -96.0f;
    }
    return 20.0f * std::log10(peak);
}

void DSPPipeline::setGlobalBypass(bool bypass) noexcept {
    globalBypass_.store(bypass, std::memory_order_relaxed);
}

void DSPPipeline::setStereoWidth(float width) noexcept {
    const float safe = std::isfinite(width) ? width : 1.0f;
    float clamped = std::clamp(safe, 0.0f, 2.0f);
    if (std::fabs(clamped - 1.0f) < 0.005f) {
        clamped = 1.0f;
    }
    stereoWidth_.store(clamped, std::memory_order_relaxed);
}

void DSPPipeline::setBassMonoHz(float hz) noexcept {
    const float safe = std::isfinite(hz) ? hz : 0.0f;
    const float clamped = (safe < 20.0f) ? 0.0f : std::clamp(safe, 60.0f, 200.0f);
    bassMonoHz_.store(clamped, std::memory_order_relaxed);
    bassMonoDirty_.store(true, std::memory_order_release);
}

void DSPPipeline::setBalanceDb(float db) noexcept {
    const float safe = std::isfinite(db) ? db : 0.0f;
    float clamped = std::clamp(safe, -6.0f, 6.0f);
    if (std::fabs(clamped) < 0.05f) {
        clamped = 0.0f;
    }
    balanceDb_.store(clamped, std::memory_order_relaxed);
    // Attenuation-only balance: < 0 attenuates Right, > 0 attenuates Left.
    const float gainL = (clamped > 0.0f) ? std::pow(10.0f, -clamped * 0.05f) : 1.0f;
    const float gainR = (clamped < 0.0f) ? std::pow(10.0f, clamped * 0.05f) : 1.0f;
    balanceGainL_.store(gainL, std::memory_order_relaxed);
    balanceGainR_.store(gainR, std::memory_order_relaxed);
}

void DSPPipeline::setCrossfeedLevel(float level) noexcept {
    const float safe = std::isfinite(level) ? level : 0.0f;
    float clamped = std::clamp(safe, 0.0f, 1.0f);
    if (clamped < 0.005f) {
        clamped = 0.0f;
    }
    crossfeedLevel_.store(clamped, std::memory_order_relaxed);
}

void DSPPipeline::setAutoGainMatch(bool enabled) noexcept {
    autoGainMatch_.store(enabled, std::memory_order_relaxed);
}

void DSPPipeline::syncBassMonoCoeffsRT() noexcept {
    if (!bassMonoDirty_.exchange(false, std::memory_order_acquire)) {
        return;
    }
    const float hz = bassMonoHz_.load(std::memory_order_relaxed);
    if (hz < 20.0f) {
        bmB0_ = 1.0f; bmB1_ = 0.0f; bmB2_ = 0.0f; bmA1_ = 0.0f; bmA2_ = 0.0f;
        bmZ1_ = 0.0f; bmZ2_ = 0.0f;
        return;
    }
    constexpr double kPi = 3.14159265358979323846;
    const double sr = std::max(8000.0, sampleRate_.load(std::memory_order_relaxed));
    const double f0 = std::min(static_cast<double>(hz), sr * 0.40);
    const double w0 = 2.0 * kPi * f0 / sr;
    const double cosw0 = std::cos(w0);
    const double sinw0 = std::sin(w0);
    const double alpha = sinw0 / (2.0 * 0.7071067811865476);
    const double invA0 = 1.0 / (1.0 + alpha);
    bmB0_ = static_cast<float>(((1.0 + cosw0) * 0.5) * invA0);
    bmB1_ = static_cast<float>((-(1.0 + cosw0)) * invA0);
    bmB2_ = bmB0_;
    bmA1_ = static_cast<float>((-2.0 * cosw0) * invA0);
    bmA2_ = static_cast<float>((1.0 - alpha) * invA0);
}

void DSPPipeline::syncCrossfeedCoeffRT() noexcept {
    const double sr = std::max(8000.0, sampleRate_.load(std::memory_order_relaxed));
    if (std::fabs(sr - cfCachedSampleRate_) > 1.0) {
        cfCachedSampleRate_ = sr;
        const size_t d = static_cast<size_t>(std::round(sr * 0.00025)); // ~0.25 ms ITD
        cfDelaySamples_ = std::clamp<size_t>(d, 1, kCrossfeedMaxDelay - 2);
        constexpr double kPi = 3.14159265358979323846;
        cfLpfCoeff_ = static_cast<float>(1.0 - std::exp(-2.0 * kPi * 700.0 / sr));
    }
}

void DSPPipeline::syncEQParamsRT() noexcept {
    if (eqDirty_.exchange(false, std::memory_order_acquire)) {
        eq_.setBypass(eqBypass_.load(std::memory_order_relaxed));
        std::array<float, BiquadEQ::kNumBands> gains{};
        for (size_t i = 0; i < BiquadEQ::kNumBands; ++i) {
            gains[i] = eqBandGains_[i].load(std::memory_order_relaxed);
        }
        eq_.setAllBandGains(gains);
    }
}

size_t DSPPipeline::renderPreCompressor(float* interleavedOut,
                                        size_t frames,
                                        double& outSourceFramesConsumed) noexcept {
    if (!interleavedOut || frames == 0) {
        outSourceFramesConsumed = 0.0;
        return 0;
    }
    ScopedNoDenormals noDenormals;
    const float currentSpeed = speed_.load(std::memory_order_relaxed);
    const size_t produced = resampler_.process(ring_, interleavedOut, frames, currentSpeed, outSourceFramesConsumed);

    if (fadeInSamplesRemaining_ > 0 && produced > 0) {
        const size_t fadeTotal = 64;
        for (size_t i = 0; i < produced && fadeInSamplesRemaining_ > 0; ++i) {
            const float alpha = static_cast<float>(fadeTotal - fadeInSamplesRemaining_ + 1) / static_cast<float>(fadeTotal);
            interleavedOut[i * 2] *= alpha;
            interleavedOut[i * 2 + 1] *= alpha;
            --fadeInSamplesRemaining_;
        }
    }

    // Apply ReplayGain BEFORE the compressor so every track hits the threshold at a consistent level.
    const float targetRgLin = replayGainLin_.load(std::memory_order_relaxed);
    if (produced > 0) {
        if (std::fabs(targetRgLin - smoothedReplayGainLin_) > 1e-4f) {
            const float kSmooth = smoothCoeff_;
            for (size_t i = 0; i < produced; ++i) {
                smoothedReplayGainLin_ += (targetRgLin - smoothedReplayGainLin_) * kSmooth;
                interleavedOut[i * 2] *= smoothedReplayGainLin_;
                interleavedOut[i * 2 + 1] *= smoothedReplayGainLin_;
            }
        } else {
            smoothedReplayGainLin_ = targetRgLin;
            if (std::fabs(targetRgLin - 1.0f) > 1e-4f) {
                const size_t n = produced * 2;
                for (size_t i = 0; i < n; ++i) {
                    interleavedOut[i] *= targetRgLin;
                }
            }
        }
    }

    return produced;
}

void DSPPipeline::processBuiltInCompressor(float* interleaved, size_t frames) noexcept {
    if (!interleaved || frames == 0) {
        return;
    }

    const bool bypassed = compressorBypass_.load(std::memory_order_relaxed);
    const float targetMix = bypassed ? 0.0f : 1.0f;
    if (!compBypassInitialized_) {
        smoothedCompMix_ = targetMix;
        compBypassInitialized_ = true;
    }

    // Zero-CPU bypass when bypassed and fully ramped down.
    if (bypassed && smoothedCompMix_ < 1e-4f) {
        smoothedCompMix_ = 0.0f;
        return;
    }

    ScopedNoDenormals noDenormals;

    if (compParamsDirty_.exchange(false, std::memory_order_acquire)) {
        const auto preset = static_cast<CompressorPreset>(compressorPreset_.load(std::memory_order_relaxed));
        compressor_.setPreset(preset);
        if (compUseCustom_.load(std::memory_order_relaxed)) {
            compressor_.setThresholdDb(compThresholdDb_.load(std::memory_order_relaxed));
            compressor_.setRatio(compRatio_.load(std::memory_order_relaxed));
            compressor_.setAttackMs(compAttackMs_.load(std::memory_order_relaxed));
            compressor_.setReleaseMs(compReleaseMs_.load(std::memory_order_relaxed));
            compressor_.setMix(compMix_.load(std::memory_order_relaxed));
        }
        if (compCustomMakeup_.load(std::memory_order_relaxed)) {
            compressor_.setMakeupDb(compMakeupDb_.load(std::memory_order_relaxed));
        }
        compressor_.setSidechainHpfHz(compSidechainHpfHz_.load(std::memory_order_relaxed));
    }

    const bool ramping = std::fabs(targetMix - smoothedCompMix_) > 1e-4f;
    if (!ramping) {
        smoothedCompMix_ = targetMix;
        compressor_.process(interleaved, frames);
        return;
    }

    // Click-free bypass crossfade using a fixed stack buffer (zero heap allocations).
    constexpr size_t kChunkFrames = 256;
    float dryChunk[kChunkFrames * 2];
    const float kSmooth = smoothCoeff_;
    float mix = smoothedCompMix_;

    for (size_t offset = 0; offset < frames; offset += kChunkFrames) {
        const size_t chunk = std::min(frames - offset, kChunkFrames);
        float* ptr = interleaved + offset * 2;
        std::memcpy(dryChunk, ptr, chunk * 2 * sizeof(float));
        compressor_.process(ptr, chunk);
        for (size_t i = 0; i < chunk; ++i) {
            mix += (targetMix - mix) * kSmooth;
            const float dryL = dryChunk[i * 2];
            const float dryR = dryChunk[i * 2 + 1];
            ptr[i * 2] = dryL + mix * (ptr[i * 2] - dryL);
            ptr[i * 2 + 1] = dryR + mix * (ptr[i * 2 + 1] - dryR);
        }
    }
    smoothedCompMix_ = mix;
}

void DSPPipeline::processPostCompressor(float* interleaved, size_t frames) noexcept {
    if (!interleaved || frames == 0) {
        return;
    }

    ScopedNoDenormals noDenormals;

    // Apply compressor Output Level smoothly (ramps back toward unity when bypassed).
    const float targetLin = compressorBypass_.load(std::memory_order_relaxed)
        ? 1.0f
        : compressorOutputGainLin_.load(std::memory_order_relaxed);
    if (std::fabs(targetLin - smoothedOutputGainLin_) > 1e-4f) {
        const float kSmooth = smoothCoeff_;
        for (size_t i = 0; i < frames; ++i) {
            smoothedOutputGainLin_ += (targetLin - smoothedOutputGainLin_) * kSmooth;
            interleaved[i * 2] *= smoothedOutputGainLin_;
            interleaved[i * 2 + 1] *= smoothedOutputGainLin_;
        }
    } else {
        smoothedOutputGainLin_ = targetLin;
        if (std::fabs(targetLin - 1.0f) > 1e-4f) {
            const size_t n = frames * 2;
            for (size_t i = 0; i < n; ++i) {
                interleaved[i] *= targetLin;
            }
        }
    }

    syncEQParamsRT();
    eq_.process(interleaved, frames);

    const float targetPostEqLin = postEqOutputGainLin_.load(std::memory_order_relaxed);
    const bool postEqRamping = std::fabs(targetPostEqLin - smoothedPostEqGainLin_) > 1e-4f;
    const bool postEqActive = postEqRamping || std::fabs(targetPostEqLin - 1.0f) > 1e-4f;
    const float targetWidth = stereoWidth_.load(std::memory_order_relaxed);
    const bool widthRamping = std::fabs(targetWidth - smoothedStereoWidth_) > 1e-4f;
    const bool widthActive = widthRamping || std::fabs(targetWidth - 1.0f) > 1e-4f;

    if (postEqActive && widthActive) {
        if (!postEqRamping && !widthRamping) {
            smoothedPostEqGainLin_ = targetPostEqLin;
            smoothedStereoWidth_ = targetWidth;
            for (size_t i = 0; i < frames; ++i) {
                const float l = interleaved[i * 2] * targetPostEqLin;
                const float r = interleaved[i * 2 + 1] * targetPostEqLin;
                const float mid = 0.5f * (l + r);
                const float side = 0.5f * (l - r) * targetWidth;
                interleaved[i * 2] = mid + side;
                interleaved[i * 2 + 1] = mid - side;
            }
        } else {
            const float kSmooth = smoothCoeff_;
            for (size_t i = 0; i < frames; ++i) {
                smoothedPostEqGainLin_ += (targetPostEqLin - smoothedPostEqGainLin_) * kSmooth;
                smoothedStereoWidth_ += (targetWidth - smoothedStereoWidth_) * kSmooth;
                const float l = interleaved[i * 2] * smoothedPostEqGainLin_;
                const float r = interleaved[i * 2 + 1] * smoothedPostEqGainLin_;
                const float mid = 0.5f * (l + r);
                const float side = 0.5f * (l - r) * smoothedStereoWidth_;
                interleaved[i * 2] = mid + side;
                interleaved[i * 2 + 1] = mid - side;
            }
        }
    } else if (postEqActive) {
        if (!postEqRamping) {
            smoothedPostEqGainLin_ = targetPostEqLin;
            const size_t n = frames * 2;
            for (size_t i = 0; i < n; ++i) {
                interleaved[i] *= targetPostEqLin;
            }
        } else {
            const float kSmooth = smoothCoeff_;
            for (size_t i = 0; i < frames; ++i) {
                smoothedPostEqGainLin_ += (targetPostEqLin - smoothedPostEqGainLin_) * kSmooth;
                interleaved[i * 2] *= smoothedPostEqGainLin_;
                interleaved[i * 2 + 1] *= smoothedPostEqGainLin_;
            }
        }
        smoothedStereoWidth_ = targetWidth;
    } else if (widthActive) {
        smoothedPostEqGainLin_ = targetPostEqLin;
        if (!widthRamping) {
            smoothedStereoWidth_ = targetWidth;
            for (size_t i = 0; i < frames; ++i) {
                const float l = interleaved[i * 2];
                const float r = interleaved[i * 2 + 1];
                const float mid = 0.5f * (l + r);
                const float side = 0.5f * (l - r) * targetWidth;
                interleaved[i * 2] = mid + side;
                interleaved[i * 2 + 1] = mid - side;
            }
        } else {
            const float kSmooth = smoothCoeff_;
            for (size_t i = 0; i < frames; ++i) {
                smoothedStereoWidth_ += (targetWidth - smoothedStereoWidth_) * kSmooth;
                const float l = interleaved[i * 2];
                const float r = interleaved[i * 2 + 1];
                const float mid = 0.5f * (l + r);
                const float side = 0.5f * (l - r) * smoothedStereoWidth_;
                interleaved[i * 2] = mid + side;
                interleaved[i * 2 + 1] = mid - side;
            }
        }
    } else {
        smoothedPostEqGainLin_ = targetPostEqLin;
        smoothedStereoWidth_ = targetWidth;
    }

    limiter_.setEnabled(limiterEnabled_.load(std::memory_order_relaxed));
    limiter_.process(interleaved, frames);

    // Mono Sub-Bass (2nd-order Butterworth HPF on Side channel only)
    const float bmHz = bassMonoHz_.load(std::memory_order_relaxed);
    if (bmHz >= 20.0f) {
        syncBassMonoCoeffsRT();
        const float b0 = bmB0_, b1 = bmB1_, b2 = bmB2_, a1 = bmA1_, a2 = bmA2_;
        float z1 = bmZ1_, z2 = bmZ2_;
        for (size_t i = 0; i < frames; ++i) {
            const float l = interleaved[i * 2];
            const float r = interleaved[i * 2 + 1];
            const float mid = 0.5f * (l + r);
            const float side = 0.5f * (l - r);
            const float sideOut = b0 * side + z1;
            z1 = b1 * side - a1 * sideOut + z2;
            z2 = b2 * side - a2 * sideOut;
            interleaved[i * 2] = mid + sideOut;
            interleaved[i * 2 + 1] = mid - sideOut;
        }
        if (!std::isfinite(z1) || std::fabs(z1) < 1e-20f) z1 = 0.0f;
        if (!std::isfinite(z2) || std::fabs(z2) < 1e-20f) z2 = 0.0f;
        bmZ1_ = z1;
        bmZ2_ = z2;
    }

    // Headphone Crossfeed (~0.25 ms delay + 1st-order ~700 Hz LPF opposite-channel blend, smoothed)
    const float targetCf = crossfeedLevel_.load(std::memory_order_relaxed);
    const bool cfRamping = std::fabs(targetCf - smoothedCrossfeedLevel_) > 1e-4f;
    if (targetCf >= 0.005f || smoothedCrossfeedLevel_ >= 0.005f) {
        syncCrossfeedCoeffRT();
        const float lpfC = cfLpfCoeff_;
        const size_t dSamp = cfDelaySamples_;
        size_t wIdx = cfWriteIdx_;
        float lpfL = cfLpfStateL_;
        float lpfR = cfLpfStateR_;
        if (cfRamping) {
            const float kSmooth = smoothCoeff_;
            float curCf = smoothedCrossfeedLevel_;
            for (size_t i = 0; i < frames; ++i) {
                curCf += (targetCf - curCf) * kSmooth;
                const float mixAmt = curCf * 0.30f;
                const float invNorm = 1.0f / (1.0f + mixAmt);
                const float l = interleaved[i * 2];
                const float r = interleaved[i * 2 + 1];
                cfDelayL_[wIdx] = l;
                cfDelayR_[wIdx] = r;
                const size_t rIdx = (wIdx + kCrossfeedMaxDelay - dSamp) & (kCrossfeedMaxDelay - 1);
                lpfL += (cfDelayL_[rIdx] - lpfL) * lpfC;
                lpfR += (cfDelayR_[rIdx] - lpfR) * lpfC;
                interleaved[i * 2] = (l + mixAmt * lpfR) * invNorm;
                interleaved[i * 2 + 1] = (r + mixAmt * lpfL) * invNorm;
                wIdx = (wIdx + 1) & (kCrossfeedMaxDelay - 1);
            }
            smoothedCrossfeedLevel_ = curCf;
        } else {
            smoothedCrossfeedLevel_ = targetCf;
            const float mixAmt = targetCf * 0.30f;
            const float invNorm = 1.0f / (1.0f + mixAmt);
            for (size_t i = 0; i < frames; ++i) {
                const float l = interleaved[i * 2];
                const float r = interleaved[i * 2 + 1];
                cfDelayL_[wIdx] = l;
                cfDelayR_[wIdx] = r;
                const size_t rIdx = (wIdx + kCrossfeedMaxDelay - dSamp) & (kCrossfeedMaxDelay - 1);
                lpfL += (cfDelayL_[rIdx] - lpfL) * lpfC;
                lpfR += (cfDelayR_[rIdx] - lpfR) * lpfC;
                interleaved[i * 2] = (l + mixAmt * lpfR) * invNorm;
                interleaved[i * 2 + 1] = (r + mixAmt * lpfL) * invNorm;
                wIdx = (wIdx + 1) & (kCrossfeedMaxDelay - 1);
            }
        }
        if (!std::isfinite(lpfL) || std::fabs(lpfL) < 1e-20f) lpfL = 0.0f;
        if (!std::isfinite(lpfR) || std::fabs(lpfR) < 1e-20f) lpfR = 0.0f;
        cfWriteIdx_ = wIdx;
        cfLpfStateL_ = lpfL;
        cfLpfStateR_ = lpfR;
    } else {
        smoothedCrossfeedLevel_ = 0.0f;
    }

    // L/R Balance (attenuation-only, smoothed)
    const float targetBalL = balanceGainL_.load(std::memory_order_relaxed);
    const float targetBalR = balanceGainR_.load(std::memory_order_relaxed);
    const bool balRamping =
        std::fabs(targetBalL - smoothedBalL_) > 1e-4f ||
        std::fabs(targetBalR - smoothedBalR_) > 1e-4f;
    if (balRamping) {
        const float kSmooth = smoothCoeff_;
        for (size_t i = 0; i < frames; ++i) {
            smoothedBalL_ += (targetBalL - smoothedBalL_) * kSmooth;
            smoothedBalR_ += (targetBalR - smoothedBalR_) * kSmooth;
            interleaved[i * 2] *= smoothedBalL_;
            interleaved[i * 2 + 1] *= smoothedBalR_;
        }
    } else {
        smoothedBalL_ = targetBalL;
        smoothedBalR_ = targetBalR;
        if (std::fabs(targetBalL - 1.0f) > 1e-4f || std::fabs(targetBalR - 1.0f) > 1e-4f) {
            for (size_t i = 0; i < frames; ++i) {
                interleaved[i * 2] *= targetBalL;
                interleaved[i * 2 + 1] *= targetBalR;
            }
        }
    }

    if (peakMeterEnabled_.load(std::memory_order_relaxed)) {
        float blockPeak = 0.0f;
        const size_t totalSamples = frames * 2;
        for (size_t i = 0; i < totalSamples; ++i) {
            const float a = std::fabs(interleaved[i]);
            if (a > blockPeak) blockPeak = a;
        }
        outputPeakLin_.store(blockPeak, std::memory_order_relaxed);
    }
}

bool DSPPipeline::beginAutoGainMatchBlock(float* interleaved, size_t frames, float& outDrySumSq) noexcept {
    outDrySumSq = 0.0f;
    if (!interleaved || frames == 0) {
        return false;
    }
    const bool bypassed = globalBypass_.load(std::memory_order_relaxed);
    if (!autoGainMatch_.load(std::memory_order_relaxed)) {
        matchedDryGain_ = 1.0f;
        smoothedMatchedDryGain_ = 1.0f;
        return bypassed;
    }
    if (bypassed) {
        if (std::fabs(matchedDryGain_ - 1.0f) > 0.01f || std::fabs(smoothedMatchedDryGain_ - 1.0f) > 0.01f) {
            const float kSmooth = smoothCoeff_;
            for (size_t i = 0; i < frames; ++i) {
                smoothedMatchedDryGain_ += (matchedDryGain_ - smoothedMatchedDryGain_) * kSmooth;
                interleaved[i * 2] = std::clamp(interleaved[i * 2] * smoothedMatchedDryGain_, -0.98f, 0.98f);
                interleaved[i * 2 + 1] = std::clamp(interleaved[i * 2 + 1] * smoothedMatchedDryGain_, -0.98f, 0.98f);
            }
        }
        return true;
    }
    float drySumSq = 0.0f;
    const size_t total = frames * 2;
    for (size_t i = 0; i < total; ++i) {
        const float x = interleaved[i];
        drySumSq += x * x;
    }
    outDrySumSq = drySumSq;
    return false;
}

void DSPPipeline::endAutoGainMatchBlock(const float* interleaved, size_t frames, float drySumSq) noexcept {
    if (!interleaved || frames == 0 || drySumSq <= 1e-5f) {
        return;
    }
    if (!autoGainMatch_.load(std::memory_order_relaxed) || globalBypass_.load(std::memory_order_relaxed)) {
        return;
    }
    float wetSumSq = 0.0f;
    const size_t total = frames * 2;
    for (size_t i = 0; i < total; ++i) {
        const float x = interleaved[i];
        wetSumSq += x * x;
    }
    if (wetSumSq > 1e-5f) {
        const float ratio = std::clamp(std::sqrt(wetSumSq / drySumSq), 0.25f, 4.0f);
        matchedDryGain_ += (ratio - matchedDryGain_) * 0.15f;
        smoothedMatchedDryGain_ = matchedDryGain_;
    }
}

size_t DSPPipeline::processFull(float* interleavedOut,
                                size_t frames,
                                double& outSourceFramesConsumed) noexcept {
    if (!interleavedOut || frames == 0) {
        outSourceFramesConsumed = 0.0;
        return 0;
    }
    ScopedNoDenormals noDenormals;
    const size_t produced = renderPreCompressor(interleavedOut, frames, outSourceFramesConsumed);
    if (produced == 0) {
        // Underrun/EOF/idle: the resampler already zero-filled the buffer; skip compressor/EQ/limiter.
        return 0;
    }
    float drySumSq = 0.0f;
    if (beginAutoGainMatchBlock(interleavedOut, frames, drySumSq)) {
        return produced;
    }
    processBuiltInCompressor(interleavedOut, frames);
    processPostCompressor(interleavedOut, frames);
    endAutoGainMatchBlock(interleavedOut, frames, drySumSq);
    return produced;
}

} // namespace pulsedsp
