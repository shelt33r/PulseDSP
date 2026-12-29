#include "PulseDSP/DSPPipeline.hpp"
#include <algorithm>
#include <cmath>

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
        compressor_.setSampleRate(sampleRate);
        eq_.setSampleRate(sampleRate);
        limiter_.setSampleRate(sampleRate);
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
    outputPeakLin_.store(0.0f, std::memory_order_relaxed);
    fadeInSamplesRemaining_ = 64;
    compParamsDirty_.store(true, std::memory_order_release);
    eqDirty_.store(true, std::memory_order_release);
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

void DSPPipeline::setStereoWidth(float width) noexcept {
    const float safe = std::isfinite(width) ? width : 1.0f;
    float clamped = std::clamp(safe, 0.0f, 2.0f);
    if (std::fabs(clamped - 1.0f) < 0.005f) {
        clamped = 1.0f;
    }
    stereoWidth_.store(clamped, std::memory_order_relaxed);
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
        if (std::fabs(targetRgLin - smoothedReplayGainLin_) > 1e-4f || std::fabs(targetRgLin - 1.0f) > 1e-4f) {
            constexpr float kSmooth = 0.005f;
            for (size_t i = 0; i < produced; ++i) {
                smoothedReplayGainLin_ += (targetRgLin - smoothedReplayGainLin_) * kSmooth;
                interleavedOut[i * 2] *= smoothedReplayGainLin_;
                interleavedOut[i * 2 + 1] *= smoothedReplayGainLin_;
            }
        } else {
            smoothedReplayGainLin_ = targetRgLin;
        }
    }

    return produced;
}

void DSPPipeline::processBuiltInCompressor(float* interleaved, size_t frames) noexcept {
    if (!interleaved || compressorBypass_.load(std::memory_order_relaxed) || frames == 0) {
        return;
    }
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
    compressor_.process(interleaved, frames);
}

void DSPPipeline::processPostCompressor(float* interleaved, size_t frames) noexcept {
    if (!interleaved || frames == 0) {
        return;
    }

    // Apply compressor Output Level only when compressor is active (not bypassed).
    if (!compressorBypass_.load(std::memory_order_relaxed)) {
        const float targetLin = compressorOutputGainLin_.load(std::memory_order_relaxed);
        if (std::fabs(targetLin - smoothedOutputGainLin_) > 1e-4f || std::fabs(targetLin - 1.0f) > 1e-4f) {
            constexpr float kSmooth = 0.005f;
            for (size_t i = 0; i < frames; ++i) {
                smoothedOutputGainLin_ += (targetLin - smoothedOutputGainLin_) * kSmooth;
                interleaved[i * 2] *= smoothedOutputGainLin_;
                interleaved[i * 2 + 1] *= smoothedOutputGainLin_;
            }
        } else {
            smoothedOutputGainLin_ = targetLin;
        }
    } else {
        smoothedOutputGainLin_ = compressorOutputGainLin_.load(std::memory_order_relaxed);
    }

    syncEQParamsRT();
    eq_.process(interleaved, frames);

    const float targetPostEqLin = postEqOutputGainLin_.load(std::memory_order_relaxed);
    const bool postEqActive = std::fabs(targetPostEqLin - smoothedPostEqGainLin_) > 1e-4f || std::fabs(targetPostEqLin - 1.0f) > 1e-4f;
    const float targetWidth = stereoWidth_.load(std::memory_order_relaxed);
    const bool widthActive = std::fabs(targetWidth - smoothedStereoWidth_) > 1e-4f || std::fabs(targetWidth - 1.0f) > 1e-4f;

    if (postEqActive && widthActive) {
        constexpr float kSmooth = 0.005f;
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
    } else if (postEqActive) {
        constexpr float kSmooth = 0.005f;
        for (size_t i = 0; i < frames; ++i) {
            smoothedPostEqGainLin_ += (targetPostEqLin - smoothedPostEqGainLin_) * kSmooth;
            interleaved[i * 2] *= smoothedPostEqGainLin_;
            interleaved[i * 2 + 1] *= smoothedPostEqGainLin_;
        }
        smoothedStereoWidth_ = targetWidth;
    } else if (widthActive) {
        smoothedPostEqGainLin_ = targetPostEqLin;
        constexpr float kSmooth = 0.005f;
        for (size_t i = 0; i < frames; ++i) {
            smoothedStereoWidth_ += (targetWidth - smoothedStereoWidth_) * kSmooth;
            const float l = interleaved[i * 2];
            const float r = interleaved[i * 2 + 1];
            const float mid = 0.5f * (l + r);
            const float side = 0.5f * (l - r) * smoothedStereoWidth_;
            interleaved[i * 2] = mid + side;
            interleaved[i * 2 + 1] = mid - side;
        }
    } else {
        smoothedPostEqGainLin_ = targetPostEqLin;
        smoothedStereoWidth_ = targetWidth;
    }

    limiter_.setEnabled(limiterEnabled_.load(std::memory_order_relaxed));
    limiter_.process(interleaved, frames);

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

size_t DSPPipeline::processFull(float* interleavedOut,
                                size_t frames,
                                double& outSourceFramesConsumed) noexcept {
    if (!interleavedOut || frames == 0) {
        outSourceFramesConsumed = 0.0;
        return 0;
    }
    const size_t produced = renderPreCompressor(interleavedOut, frames, outSourceFramesConsumed);
    if (produced == 0) {
        // Underrun/EOF/idle: the resampler already zero-filled the buffer; skip compressor/EQ/limiter.
        return 0;
    }
    processBuiltInCompressor(interleavedOut, frames);
    processPostCompressor(interleavedOut, frames);
    return produced;
}

} // namespace pulsedsp
