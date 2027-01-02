#include "PulseDSP/LoudnessMeter.hpp"
#include "PulseDSP/DenormalGuard.hpp"
#include <algorithm>
#include <cmath>

#if defined(__SSE2__) || defined(_M_X64) || (defined(_M_IX86_FP) && _M_IX86_FP >= 2)
#include <emmintrin.h>
#define PULSEDSP_LM_SSE2 1
#elif defined(__aarch64__)
#include <arm_neon.h>
#define PULSEDSP_LM_NEON64 1
#endif

namespace pulsedsp {

namespace {
constexpr double kPi = 3.14159265358979323846;

double energyToLufs(double meanSquare) noexcept {
    if (meanSquare <= 0.0) return -120.0;
    return -0.691 + 10.0 * std::log10(meanSquare);
}
} // namespace

LoudnessMeter::LoudnessMeter(double sampleRate) noexcept {
    setSampleRate(sampleRate);
    reset();
}

void LoudnessMeter::Biquad::flushDenormals() noexcept {
    auto flush = [](double& v) noexcept {
        if (!std::isfinite(v) || std::fabs(v) < 1e-25) v = 0.0;
    };
    flush(z1L); flush(z2L); flush(z1R); flush(z2R);
}

void LoudnessMeter::setSampleRate(double sampleRate) noexcept {
    sampleRate_ = (std::isfinite(sampleRate) && sampleRate >= 8000.0) ? sampleRate : 48000.0;
    // 100 ms sub-block hop -> 4 sub-blocks = 400 ms gating block (75% overlap).
    const size_t newHop = std::max<size_t>(1, static_cast<size_t>(std::llround(sampleRate_ * 0.1)));
    if (newHop != hopSize_ && framesInHop_ >= newHop) {
        framesInHop_ = 0;
        hopEnergyAccum_ = 0.0;
    }
    hopSize_ = newHop;
    blockSize_ = hopSize_ * 4;
    updateFilterCoeffs();
}

void LoudnessMeter::updateFilterCoeffs() noexcept {
    // ITU-R BS.1770-4 Stage 1: K-weighting high-shelf filter
    // Exact analog-prototype bilinear transform parameters (f0 = 1681.974450955533, G = 3.999843853973347, Q = 0.7071752369554196)
    {
        constexpr double f0 = 1681.974450955533;
        constexpr double G = 3.999843853973347;
        constexpr double Q = 0.7071752369554196;
        const double K = std::tan(kPi * f0 / sampleRate_);
        const double Vh = std::pow(10.0, G / 20.0);
        const double Vb = std::pow(Vh, 0.4996667741545416);
        const double a0 = 1.0 + K / Q + K * K;

        shelf_.b0 = (Vh + Vb * K / Q + K * K) / a0;
        shelf_.b1 = 2.0 * (K * K - Vh) / a0;
        shelf_.b2 = (Vh - Vb * K / Q + K * K) / a0;
        shelf_.a1 = 2.0 * (K * K - 1.0) / a0;
        shelf_.a2 = (1.0 - K / Q + K * K) / a0;
    }

    // ITU-R BS.1770-4 Stage 2: RLB high-pass filter
    // (f0 = 38.13547087602444, Q = 0.5003270373238773)
    {
        constexpr double f0 = 38.13547087602444;
        constexpr double Q = 0.5003270373238773;
        const double K = std::tan(kPi * f0 / sampleRate_);
        const double a0 = 1.0 + K / Q + K * K;

        highpass_.b0 = 1.0 / a0;
        highpass_.b1 = -2.0 / a0;
        highpass_.b2 = 1.0 / a0;
        highpass_.a1 = 2.0 * (K * K - 1.0) / a0;
        highpass_.a2 = (1.0 - K / Q + K * K) / a0;
    }
}

void LoudnessMeter::reset() noexcept {
    shelf_.reset();
    highpass_.reset();
    framesInHop_ = 0;
    hopEnergyAccum_ = 0.0;
    for (double& e : subBlockEnergy_) e = 0.0;
    subBlockWriteIdx_ = 0;
    subBlocksFilled_ = 0;
    blockEnergies_.clear();
    if (blockEnergies_.capacity() < 3600) {
        blockEnergies_.reserve(3600); // ~6 min of 100 ms hops without reallocations
    }
    samplePeak_ = 0.0f;
}

void LoudnessMeter::process(const float* interleavedStereo, size_t frames) noexcept {
    if (!interleavedStereo || frames == 0) return;

    ScopedNoDenormals noDenormals;

    float peak = samplePeak_;
    size_t offset = 0;

    while (offset < frames) {
        const size_t remInHop = (hopSize_ > framesInHop_) ? (hopSize_ - framesInHop_) : hopSize_;
        const size_t chunk = std::min(frames - offset, remInHop);
        const float* ptr = interleavedStereo + offset * 2;
        double energy = hopEnergyAccum_;

#if defined(PULSEDSP_LM_SSE2)
        const __m128d sb0 = _mm_set1_pd(shelf_.b0);
        const __m128d sb1 = _mm_set1_pd(shelf_.b1);
        const __m128d sb2 = _mm_set1_pd(shelf_.b2);
        const __m128d sa1 = _mm_set1_pd(shelf_.a1);
        const __m128d sa2 = _mm_set1_pd(shelf_.a2);
        __m128d sz1 = _mm_set_pd(shelf_.z1R, shelf_.z1L);
        __m128d sz2 = _mm_set_pd(shelf_.z2R, shelf_.z2L);

        const __m128d hb0 = _mm_set1_pd(highpass_.b0);
        const __m128d hb1 = _mm_set1_pd(highpass_.b1);
        const __m128d hb2 = _mm_set1_pd(highpass_.b2);
        const __m128d ha1 = _mm_set1_pd(highpass_.a1);
        const __m128d ha2 = _mm_set1_pd(highpass_.a2);
        __m128d hz1 = _mm_set_pd(highpass_.z1R, highpass_.z1L);
        __m128d hz2 = _mm_set_pd(highpass_.z2R, highpass_.z2L);

        __m128d acc = _mm_setzero_pd();

        for (size_t i = 0; i < chunk; ++i) {
            const float rawL = ptr[i * 2];
            const float rawR = ptr[i * 2 + 1];
            const float fL = std::isfinite(rawL) ? rawL : 0.0f;
            const float fR = std::isfinite(rawR) ? rawR : 0.0f;

            const float absL = std::fabs(fL);
            const float absR = std::fabs(fR);
            if (absL > peak) peak = absL;
            if (absR > peak) peak = absR;

            const __m128d x = _mm_set_pd(static_cast<double>(fR), static_cast<double>(fL));
            const __m128d s = _mm_add_pd(_mm_mul_pd(sb0, x), sz1);
            sz1 = _mm_add_pd(_mm_sub_pd(_mm_mul_pd(sb1, x), _mm_mul_pd(sa1, s)), sz2);
            sz2 = _mm_sub_pd(_mm_mul_pd(sb2, x), _mm_mul_pd(sa2, s));

            const __m128d y = _mm_add_pd(_mm_mul_pd(hb0, s), hz1);
            hz1 = _mm_add_pd(_mm_sub_pd(_mm_mul_pd(hb1, s), _mm_mul_pd(ha1, y)), hz2);
            hz2 = _mm_sub_pd(_mm_mul_pd(hb2, s), _mm_mul_pd(ha2, y));

            acc = _mm_add_pd(acc, _mm_mul_pd(y, y));
        }

        alignas(16) double tmp[2];
        _mm_store_pd(tmp, acc);
        energy += tmp[0] + tmp[1];

        _mm_store_pd(tmp, sz1); shelf_.z1L = tmp[0]; shelf_.z1R = tmp[1];
        _mm_store_pd(tmp, sz2); shelf_.z2L = tmp[0]; shelf_.z2R = tmp[1];
        _mm_store_pd(tmp, hz1); highpass_.z1L = tmp[0]; highpass_.z1R = tmp[1];
        _mm_store_pd(tmp, hz2); highpass_.z2L = tmp[0]; highpass_.z2R = tmp[1];
#elif defined(PULSEDSP_LM_NEON64)
        const float64x2_t sb0 = vdupq_n_f64(shelf_.b0);
        const float64x2_t sb1 = vdupq_n_f64(shelf_.b1);
        const float64x2_t sb2 = vdupq_n_f64(shelf_.b2);
        const float64x2_t sa1 = vdupq_n_f64(shelf_.a1);
        const float64x2_t sa2 = vdupq_n_f64(shelf_.a2);
        float64x2_t sz1 = {shelf_.z1L, shelf_.z1R};
        float64x2_t sz2 = {shelf_.z2L, shelf_.z2R};

        const float64x2_t hb0 = vdupq_n_f64(highpass_.b0);
        const float64x2_t hb1 = vdupq_n_f64(highpass_.b1);
        const float64x2_t hb2 = vdupq_n_f64(highpass_.b2);
        const float64x2_t ha1 = vdupq_n_f64(highpass_.a1);
        const float64x2_t ha2 = vdupq_n_f64(highpass_.a2);
        float64x2_t hz1 = {highpass_.z1L, highpass_.z1R};
        float64x2_t hz2 = {highpass_.z2L, highpass_.z2R};

        float64x2_t acc = vdupq_n_f64(0.0);

        for (size_t i = 0; i < chunk; ++i) {
            const float rawL = ptr[i * 2];
            const float rawR = ptr[i * 2 + 1];
            const float fL = std::isfinite(rawL) ? rawL : 0.0f;
            const float fR = std::isfinite(rawR) ? rawR : 0.0f;

            const float absL = std::fabs(fL);
            const float absR = std::fabs(fR);
            if (absL > peak) peak = absL;
            if (absR > peak) peak = absR;

            const float64x2_t x = {static_cast<double>(fL), static_cast<double>(fR)};
            const float64x2_t s = vmlaq_f64(sz1, sb0, x);
            sz1 = vmlsq_f64(vmlaq_f64(sz2, sb1, x), sa1, s);
            sz2 = vmlsq_f64(vmulq_f64(sb2, x), sa2, s);

            const float64x2_t y = vmlaq_f64(hz1, hb0, s);
            hz1 = vmlsq_f64(vmlaq_f64(hz2, hb1, s), ha1, y);
            hz2 = vmlsq_f64(vmulq_f64(hb2, s), ha2, y);

            acc = vmlaq_f64(acc, y, y);
        }

        energy += vgetq_lane_f64(acc, 0) + vgetq_lane_f64(acc, 1);

        shelf_.z1L = vgetq_lane_f64(sz1, 0); shelf_.z1R = vgetq_lane_f64(sz1, 1);
        shelf_.z2L = vgetq_lane_f64(sz2, 0); shelf_.z2R = vgetq_lane_f64(sz2, 1);
        highpass_.z1L = vgetq_lane_f64(hz1, 0); highpass_.z1R = vgetq_lane_f64(hz1, 1);
        highpass_.z2L = vgetq_lane_f64(hz2, 0); highpass_.z2R = vgetq_lane_f64(hz2, 1);
#else
        for (size_t i = 0; i < chunk; ++i) {
            const float rawL = ptr[i * 2];
            const float rawR = ptr[i * 2 + 1];
            const float fL = std::isfinite(rawL) ? rawL : 0.0f;
            const float fR = std::isfinite(rawR) ? rawR : 0.0f;

            const float absL = std::fabs(fL);
            const float absR = std::fabs(fR);
            if (absL > peak) peak = absL;
            if (absR > peak) peak = absR;

            double sL = 0.0, sR = 0.0;
            double yL = 0.0, yR = 0.0;
            shelf_.processSample(static_cast<double>(fL), static_cast<double>(fR), sL, sR);
            highpass_.processSample(sL, sR, yL, yR);

            energy += yL * yL + yR * yR;
        }
#endif

        hopEnergyAccum_ = energy;
        framesInHop_ += chunk;
        offset += chunk;

        if (framesInHop_ >= hopSize_) {
            const double subMean = hopEnergyAccum_ / static_cast<double>(hopSize_);
            subBlockEnergy_[subBlockWriteIdx_] = subMean;
            subBlockWriteIdx_ = (subBlockWriteIdx_ + 1) & 3;
            if (subBlocksFilled_ < 4) {
                ++subBlocksFilled_;
            }
            if (subBlocksFilled_ == 4) {
                const double blockMean = 0.25 * (
                    subBlockEnergy_[0] +
                    subBlockEnergy_[1] +
                    subBlockEnergy_[2] +
                    subBlockEnergy_[3]
                );
                blockEnergies_.push_back(blockMean);
            }
            framesInHop_ = 0;
            hopEnergyAccum_ = 0.0;
        }
    }

    samplePeak_ = peak;
    shelf_.flushDenormals();
    highpass_.flushDenormals();
}

float LoudnessMeter::integratedLufs() const noexcept {
    if (blockEnergies_.empty()) {
        return kMinValidLufs;
    }

    // Absolute gate: >= -70 LKFS
    const double absThreshold = std::pow(10.0, (kAbsoluteGateLufs + 0.691) / 10.0);
    double absSum = 0.0;
    size_t absCount = 0;
    for (double e : blockEnergies_) {
        if (e > absThreshold) {
            absSum += e;
            ++absCount;
        }
    }
    if (absCount == 0) {
        return kMinValidLufs;
    }

    // Relative gate: >= ungated loudness - 10 LU
    const double ungatedMean = absSum / static_cast<double>(absCount);
    const double relGateLufs = energyToLufs(ungatedMean) + kRelativeGateLu;
    const double relThreshold = std::pow(10.0, (relGateLufs + 0.691) / 10.0);

    double relSum = 0.0;
    size_t relCount = 0;
    for (double e : blockEnergies_) {
        if (e > relThreshold && e > absThreshold) {
            relSum += e;
            ++relCount;
        }
    }
    if (relCount == 0) {
        return kMinValidLufs;
    }

    const double finalLufs = energyToLufs(relSum / static_cast<double>(relCount));
    return static_cast<float>(std::max(static_cast<double>(kMinValidLufs), finalLufs));
}

float LoudnessMeter::computeGainDb(float lufs,
                                   float samplePeak,
                                   float targetLufs,
                                   float preampDb) noexcept {
    if (!std::isfinite(lufs) || lufs <= kMinValidLufs + 1.0f) {
        return 0.0f;
    }
    float gainDb = (targetLufs - lufs) + preampDb;
    // Prevent clipping when applying positive gain based on measured peak.
    if (gainDb > 0.0f && std::isfinite(samplePeak) && samplePeak > 1e-6f) {
        const float maxSafeDb = -20.0f * std::log10(samplePeak);
        if (gainDb > maxSafeDb) {
            gainDb = std::max(0.0f, maxSafeDb);
        }
    }
    return std::clamp(gainDb, -24.0f, 24.0f);
}

} // namespace pulsedsp
