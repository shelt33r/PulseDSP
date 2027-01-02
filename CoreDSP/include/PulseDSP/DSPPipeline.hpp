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

    void setGlobalBypass(bool bypass) noexcept;
    bool globalBypass() const noexcept { return globalBypass_.load(std::memory_order_relaxed); }

    /// Mid/Side stereo width coefficient: 0.0 = mono, 1.0 = unchanged (zero-CPU bypass), >1.0 = wider (clamped 0.0..2.0).
    void setStereoWidth(float width) noexcept;
    float stereoWidth() const noexcept { return stereoWidth_.load(std::memory_order_relaxed); }

    /// Mono Sub-Bass cutoff in Hz: 0 = off (zero-CPU bypass), 60..200 Hz = Side-channel Butterworth HPF.
    void setBassMonoHz(float hz) noexcept;
    float bassMonoHz() const noexcept { return bassMonoHz_.load(std::memory_order_relaxed); }

    /// Attenuation-only L/R balance in dB: < 0 attenuates Right, > 0 attenuates Left (clamped -6..+6 dB).
    void setBalanceDb(float db) noexcept;
    float balanceDb() const noexcept { return balanceDb_.load(std::memory_order_relaxed); }

    /// Headphone crossfeed amount: 0.0 = off (zero-CPU bypass), 1.0 = full gentle ~0.25 ms / ~700 Hz blend.
    void setCrossfeedLevel(float level) noexcept;
    float crossfeedLevel() const noexcept { return crossfeedLevel_.load(std::memory_order_relaxed); }

    /// A/B Auto Gain Match: when enabled, matches bypassed dry level to processed wet RMS level.
    void setAutoGainMatch(bool enabled) noexcept;
    bool autoGainMatch() const noexcept { return autoGainMatch_.load(std::memory_order_relaxed); }

    // --- Real-time audio thread staged processing ---

    /// Stage 1: Pull from RingBuffer through VarispeedResampler with click-free fade-in.
    size_t renderPreCompressor(float* interleavedOut,
                               size_t frames,
                               double& outSourceFramesConsumed) noexcept;

    /// Stage 2 (Mode A): Run built-in C++ compressor if not bypassed.
    void processBuiltInCompressor(float* interleaved, size_t frames) noexcept;

    /// Stage 3: Apply compressor Output Level (-18..+12 dB), BiquadEQ, and PeakLimiter (-0.5 dB).
    void processPostCompressor(float* interleaved, size_t frames) noexcept;

    /// Optional A/B Auto Gain Match hooks for staged renderers (iOS AURenderCallback / processFull).
    /// Returns true if global bypass handled the block (caller skips compressor/post-compressor).
    bool beginAutoGainMatchBlock(float* interleaved, size_t frames, float& outDrySumSq) noexcept;
    void endAutoGainMatchBlock(const float* interleaved, size_t frames, float drySumSq) noexcept;

    /// Convenience all-in-one pass (Mode A / Android / unit tests).
    size_t processFull(float* interleavedOut,
                       size_t frames,
                       double& outSourceFramesConsumed) noexcept;

private:
    void syncEQParamsRT() noexcept;
    void syncBassMonoCoeffsRT() noexcept;
    void syncCrossfeedCoeffRT() noexcept;

    RingBuffer ring_;
    VarispeedResampler resampler_;
    Compressor compressor_;
    BiquadEQ eq_;
    PeakLimiter limiter_;

    std::atomic<double> sampleRate_{48000.0};
    std::atomic<bool> globalBypass_{false};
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
    std::atomic<float> bassMonoHz_{0.0f};
    std::atomic<bool> bassMonoDirty_{true};
    std::atomic<float> balanceDb_{0.0f};
    std::atomic<float> balanceGainL_{1.0f};
    std::atomic<float> balanceGainR_{1.0f};
    std::atomic<float> crossfeedLevel_{0.0f};
    std::atomic<bool> autoGainMatch_{false};
    std::atomic<bool> peakMeterEnabled_{false};
    std::atomic<float> outputPeakLin_{0.0f};

    // Real-time smoothed output gain, stereo width, balance, crossfeed, bypass & anti-click fade-in.
    float smoothCoeff_{0.002971f}; // ~7 ms one-pole @ 48 kHz
    float smoothedReplayGainLin_{1.0f};
    float smoothedOutputGainLin_{1.0f};
    float smoothedPostEqGainLin_{1.0f};
    float smoothedStereoWidth_{1.0f};
    float smoothedBalL_{1.0f};
    float smoothedBalR_{1.0f};
    float smoothedCrossfeedLevel_{0.0f};
    float smoothedCompMix_{1.0f};
    bool compBypassInitialized_{false};
    size_t fadeInSamplesRemaining_{0};

    // Mono Sub-Bass 2nd-order Butterworth HPF state (Side channel only)
    float bmB0_{1.0f}, bmB1_{0.0f}, bmB2_{0.0f}, bmA1_{0.0f}, bmA2_{0.0f};
    float bmZ1_{0.0f}, bmZ2_{0.0f};

    // Headphone crossfeed (~0.25 ms delay + 1st-order ~700 Hz LPF)
    static constexpr size_t kCrossfeedMaxDelay = 64;
    std::array<float, kCrossfeedMaxDelay> cfDelayL_{};
    std::array<float, kCrossfeedMaxDelay> cfDelayR_{};
    size_t cfWriteIdx_{0};
    size_t cfDelaySamples_{12};
    float cfLpfCoeff_{0.09f};
    float cfLpfStateL_{0.0f};
    float cfLpfStateR_{0.0f};
    double cfCachedSampleRate_{0.0};

    // A/B Auto Gain Match EMA state (RT-thread only)
    float matchedDryGain_{1.0f};
    float smoothedMatchedDryGain_{1.0f};
};

} // namespace pulsedsp
