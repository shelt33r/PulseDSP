#pragma once

#include "PulseDSP/BiquadEQ.hpp"
#include "PulseDSP/Compressor.hpp"
#include "PulseDSP/PeakLimiter.hpp"
#include "PulseDSP/RingBuffer.hpp"
#include "PulseDSP/VarispeedResampler.hpp"
#include <array>
#include <atomic>
#include <cstddef>

namespace pulsedsp {

/// Unified lock-free DSP pipeline:
/// RingBuffer -> VarispeedResampler -> [Compressor Slot: Built-in C++ OR External AUv3]
///   -> Compressor Output Gain -> BiquadEQ -> PeakLimiter (-0.5 dB).
class DSPPipeline {
public:
    DSPPipeline() noexcept;

    RingBuffer& ringBuffer() noexcept { return ring_; }
    const RingBuffer& ringBuffer() const noexcept { return ring_; }

    void setSampleRate(double sampleRate) noexcept;
    double sampleRate() const noexcept { return sampleRate_.load(std::memory_order_relaxed); }

    /// Reset resampler, compressor, EQ, limiter, and fade state (call when muted/seeking).
    void resetDSPState() noexcept;

    // --- Thread-safe parameter setters (called from UI/control thread) ---
    void setSpeed(float speed) noexcept;
    float speed() const noexcept { return speed_.load(std::memory_order_relaxed); }

    /// ReplayGain adjustment in dB applied BEFORE the compressor so every track hits the threshold consistently.
    void setReplayGainDb(float gainDb) noexcept;
    float replayGainDb() const noexcept { return replayGainDb_.load(std::memory_order_relaxed); }

    void setCompressorBypass(bool bypass) noexcept;
    bool compressorBypass() const noexcept { return compressorBypass_.load(std::memory_order_relaxed); }

    void setCompressorPreset(CompressorPreset preset) noexcept;
    CompressorPreset compressorPreset() const noexcept {
        return static_cast<CompressorPreset>(compressorPreset_.load(std::memory_order_relaxed));
    }

    void setCompressorParams(float thresholdDb, float ratio, float attackMs, float releaseMs, float mix) noexcept;
    void setCompressorMakeupDb(float makeupDb) noexcept;
    void setCompressorSidechainHpfHz(float hz) noexcept;
    /// Peak gain reduction of built-in compressor from the last audio block in dB (<= 0.0f).
    float getCompressorGainReductionDb() const noexcept {
        return compressorBypass_.load(std::memory_order_relaxed)
            ? 0.0f
            : compressor_.getGainReductionDb();
    }

    void setCompressorOutputGainDb(float gainDb) noexcept;
    float compressorOutputGainDb() const noexcept { return compressorOutputGainDb_.load(std::memory_order_relaxed); }

    void setPostEqOutputGainDb(float gainDb) noexcept;
    float postEqOutputGainDb() const noexcept { return postEqOutputGainDb_.load(std::memory_order_relaxed); }

    void setEQBypass(bool bypass) noexcept;
    bool eqBypass() const noexcept { return eqBypass_.load(std::memory_order_relaxed); }

    void setEQBandGain(size_t bandIndex, float gainDb) noexcept;
    float eqBandGain(size_t bandIndex) const noexcept;

    void setLimiterEnabled(bool enabled) noexcept;
    bool limiterEnabled() const noexcept { return limiterEnabled_.load(std::memory_order_relaxed); }

    /// On-demand output peak meter (zero-CPU when disabled, default false).
    void setPeakMeterEnabled(bool enabled) noexcept;
    float getOutputPeakDb() const noexcept;

    /// Mid/Side stereo width coefficient: 0.0 = mono, 1.0 = unchanged (zero-CPU bypass), >1.0 = wider (clamped 0.0..2.0).
    void setStereoWidth(float width) noexcept;
    float stereoWidth() const noexcept { return stereoWidth_.load(std::memory_order_relaxed); }

    // --- Real-time audio thread staged processing ---

    /// Stage 1: Pull from RingBuffer through VarispeedResampler with click-free fade-in.
    size_t renderPreCompressor(float* interleavedOut,
                               size_t frames,
                               double& outSourceFramesConsumed) noexcept;

    /// Stage 2 (Mode A): Run built-in C++ compressor if not bypassed.
    void processBuiltInCompressor(float* interleaved, size_t frames) noexcept;

    /// Stage 3: Apply compressor Output Level (-18..+12 dB), BiquadEQ, and PeakLimiter (-0.5 dB).
    void processPostCompressor(float* interleaved, size_t frames) noexcept;

    /// Convenience all-in-one pass (Mode A / Android / unit tests).
    size_t processFull(float* interleavedOut,
                       size_t frames,
                       double& outSourceFramesConsumed) noexcept;

private:
    void syncEQParamsRT() noexcept;

    RingBuffer ring_;
    VarispeedResampler resampler_;
    Compressor compressor_;
    BiquadEQ eq_;
    PeakLimiter limiter_;

    std::atomic<double> sampleRate_{48000.0};
    std::atomic<float> speed_{1.0f};
    std::atomic<float> replayGainDb_{0.0f};
    std::atomic<float> replayGainLin_{1.0f};

    std::atomic<bool> compressorBypass_{false};
    std::atomic<int> compressorPreset_{static_cast<int>(CompressorPreset::RoughRiderPunch)};
    std::atomic<bool> compUseCustom_{false};
    std::atomic<bool> compCustomMakeup_{false};
    std::atomic<bool> compParamsDirty_{false};
    std::atomic<float> compThresholdDb_{-16.0f};
    std::atomic<float> compRatio_{2.0f};
    std::atomic<float> compAttackMs_{50.0f};
    std::atomic<float> compReleaseMs_{80.0f};
    std::atomic<float> compMakeupDb_{4.0f};
    std::atomic<float> compSidechainHpfHz_{160.0f};
    std::atomic<float> compMix_{0.50f};
    std::atomic<float> compressorOutputGainDb_{0.0f};
    std::atomic<float> compressorOutputGainLin_{1.0f};
    std::atomic<float> postEqOutputGainDb_{0.0f};
    std::atomic<float> postEqOutputGainLin_{1.0f};

    std::atomic<bool> eqBypass_{false};
    std::array<std::atomic<float>, BiquadEQ::kNumBands> eqBandGains_{};
    std::atomic<bool> eqDirty_{false};

    std::atomic<bool> limiterEnabled_{false};
    std::atomic<float> stereoWidth_{1.0f};
    std::atomic<bool> peakMeterEnabled_{false};
    std::atomic<float> outputPeakLin_{0.0f};

    // Real-time smoothed output gain, stereo width & anti-click fade-in counter.
    float smoothedReplayGainLin_{1.0f};
    float smoothedOutputGainLin_{1.0f};
    float smoothedPostEqGainLin_{1.0f};
    float smoothedStereoWidth_{1.0f};
    size_t fadeInSamplesRemaining_{0};
};

} // namespace pulsedsp
