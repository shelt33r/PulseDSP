#include "PulseDSP/VarispeedResampler.hpp"
#include <algorithm>
#include <cmath>
#include <cstring>

#if defined(__ARM_NEON) || defined(__aarch64__)
#include <arm_neon.h>
#define PULSEDSP_RS_NEON 1
#elif defined(__SSE__) || defined(_M_X64)
#include <emmintrin.h>
#define PULSEDSP_RS_SSE 1
#endif

namespace pulsedsp {

VarispeedResampler::VarispeedResampler() noexcept {
    rateSmoothCoeff_ = static_cast<float>(1.0 - std::exp(-1.0 / (0.007 * sampleRate_)));
    reset();
}

void VarispeedResampler::setSampleRate(double sampleRate) noexcept {
    if (std::isfinite(sampleRate) && sampleRate > 8000.0 && std::fabs(sampleRate - sampleRate_) > 1.0) {
        sampleRate_ = sampleRate;
        rateSmoothCoeff_ = static_cast<float>(1.0 - std::exp(-1.0 / (0.007 * sampleRate_)));
    }
}

void VarispeedResampler::reset() noexcept {
    hist_.fill(0.0f);
    hasHistory_ = false;
    fracPos_ = 0.0;
    smoothedRate_ = 1.0f;
    rateInitialized_ = false;
}

float VarispeedResampler::hermite4(float xm1, float x0, float x1, float x2, float t) noexcept {
    const float c0 = x0;
    const float c1 = 0.5f * (x1 - xm1);
    const float c2 = xm1 - 2.5f * x0 + 2.0f * x1 - 0.5f * x2;
    const float c3 = 0.5f * (x2 - xm1) + 1.5f * (x0 - x1);
    return ((c3 * t + c2) * t + c1) * t + c0;
}

size_t VarispeedResampler::process(RingBuffer& ring,
                                   float* interleavedOut,
                                   size_t outFrames,
                                   float rate,
                                   double& outSourceFramesConsumed) noexcept {
    outSourceFramesConsumed = 0.0;
    if (!interleavedOut || outFrames == 0) {
        return 0;
    }

    const float safeRate = std::isfinite(rate) ? rate : 1.0f;
    const float clampedRate = std::clamp(safeRate, kMinRate, kMaxRate);

    if (!rateInitialized_) {
        smoothedRate_ = clampedRate;
        rateInitialized_ = true;
    }

    // Zero-CPU Bypass at steady 1.00x: direct copy without interpolation math.
    if (std::fabs(clampedRate - 1.0f) < 1e-5f && std::fabs(smoothedRate_ - 1.0f) < 1e-5f) {
        smoothedRate_ = 1.0f;
        const size_t readFrames = ring.read(interleavedOut, outFrames);
        if (readFrames < outFrames) {
            std::memset(interleavedOut + readFrames * 2, 0, (outFrames - readFrames) * 2 * sizeof(float));
        }

        // Keep 4-frame history tail updated so switching off 1.00x is click-free.
        if (readFrames >= 4) {
            std::memcpy(hist_.data(), interleavedOut + (readFrames - 4) * 2, 4 * 2 * sizeof(float));
            hasHistory_ = true;
        } else if (readFrames > 0) {
            const size_t keep = 4 - readFrames;
            std::memmove(hist_.data(), hist_.data() + readFrames * 2, keep * 2 * sizeof(float));
            std::memcpy(hist_.data() + keep * 2, interleavedOut, readFrames * 2 * sizeof(float));
            hasHistory_ = true;
        }

        const double prevFrac = fracPos_;
        fracPos_ = 0.0;
        outSourceFramesConsumed = std::max(0.0, static_cast<double>(readFrames) - prevFrac);
        return readFrames;
    }

    size_t outProduced = 0;
    size_t framesRemaining = outFrames;
    const bool smoothingRate = std::fabs(clampedRate - smoothedRate_) > 1e-5f;
    const float smoothC = rateSmoothCoeff_;

    while (framesRemaining > 0) {
        const size_t avail = ring.availableRead();
        if (avail == 0) {
            std::memset(interleavedOut + outProduced * 2, 0, framesRemaining * 2 * sizeof(float));
            break;
        }

        const size_t chunkOut = std::min(framesRemaining, kMaxChunkFrames);
        const double maxStep = static_cast<double>(std::max(clampedRate, smoothedRate_));

        // Maximum source frames needed for this chunk (plus 4-frame interpolation window).
        const size_t maxNeed = static_cast<size_t>(std::ceil(fracPos_ + static_cast<double>(chunkOut) * maxStep)) + 4;
        const size_t toPeek = std::min(avail, std::min(maxNeed, peekScratch_.size() / 2 - 4));
        if (toPeek == 0) {
            std::memset(interleavedOut + outProduced * 2, 0, framesRemaining * 2 * sizeof(float));
            break;
        }

        // Assemble [4 history frames] + [toPeek ring frames] in peekScratch_ so indices >= 0 are valid.
        if (!hasHistory_) {
            hist_.fill(0.0f);
            hasHistory_ = true;
        }
        std::memcpy(peekScratch_.data(), hist_.data(), 4 * 2 * sizeof(float));
        const size_t peeked = ring.peek(peekScratch_.data() + 4 * 2, toPeek);
        if (peeked == 0) {
            std::memset(interleavedOut + outProduced * 2, 0, framesRemaining * 2 * sizeof(float));
            break;
        }

        size_t chunkProduced = 0;
        double pos = fracPos_;
        float curRate = smoothedRate_;
        const double fixedStep = static_cast<double>(clampedRate);

#if defined(PULSEDSP_RS_NEON)
        const float32x2_t vHalf = vdup_n_f32(0.5f);
        const float32x2_t vOneHalf = vdup_n_f32(1.5f);
        const float32x2_t vTwo = vdup_n_f32(2.0f);
        const float32x2_t vTwoHalf = vdup_n_f32(2.5f);
#elif defined(PULSEDSP_RS_SSE)
        const __m128 vHalf = _mm_set1_ps(0.5f);
        const __m128 vOneHalf = _mm_set1_ps(1.5f);
        const __m128 vTwo = _mm_set1_ps(2.0f);
        const __m128 vTwoHalf = _mm_set1_ps(2.5f);
#endif

        while (chunkProduced < chunkOut) {
            const int64_t idx = static_cast<int64_t>(std::floor(pos));
            if (idx + 2 >= static_cast<int64_t>(peeked)) {
                break;
            }

            const float t = static_cast<float>(pos - static_cast<double>(idx));
            const size_t sIdx = static_cast<size_t>(idx + 4); // >= 3 when idx >= -1

            const float* pM1 = peekScratch_.data() + (sIdx - 1) * 2;
            const float* p0  = peekScratch_.data() + sIdx * 2;
            const float* pP1 = peekScratch_.data() + (sIdx + 1) * 2;
            const float* pP2 = peekScratch_.data() + (sIdx + 2) * 2;
            float* outPtr = interleavedOut + (outProduced + chunkProduced) * 2;

#if defined(PULSEDSP_RS_NEON)
            const float32x2_t xm1 = vld1_f32(pM1);
            const float32x2_t x0  = vld1_f32(p0);
            const float32x2_t x1  = vld1_f32(pP1);
            const float32x2_t x2  = vld1_f32(pP2);
            const float32x2_t vt  = vdup_n_f32(t);
            const float32x2_t c1 = vmul_f32(vHalf, vsub_f32(x1, xm1));
            const float32x2_t c2 = vsub_f32(vmla_f32(vmls_f32(xm1, vTwoHalf, x0), vTwo, x1), vmul_f32(vHalf, x2));
            const float32x2_t c3 = vmla_f32(vmul_f32(vHalf, vsub_f32(x2, xm1)), vOneHalf, vsub_f32(x0, x1));
            const float32x2_t res = vmla_f32(x0, vmla_f32(c1, vmla_f32(c2, c3, vt), vt), vt);
            vst1_f32(outPtr, res);
#elif defined(PULSEDSP_RS_SSE)
            const __m128 xm1 = _mm_castsi128_ps(_mm_loadl_epi64(reinterpret_cast<const __m128i*>(pM1)));
            const __m128 x0  = _mm_castsi128_ps(_mm_loadl_epi64(reinterpret_cast<const __m128i*>(p0)));
            const __m128 x1  = _mm_castsi128_ps(_mm_loadl_epi64(reinterpret_cast<const __m128i*>(pP1)));
            const __m128 x2  = _mm_castsi128_ps(_mm_loadl_epi64(reinterpret_cast<const __m128i*>(pP2)));
            const __m128 vt  = _mm_set1_ps(t);
            const __m128 c1 = _mm_mul_ps(vHalf, _mm_sub_ps(x1, xm1));
            const __m128 c2 = _mm_sub_ps(_mm_add_ps(_mm_sub_ps(xm1, _mm_mul_ps(vTwoHalf, x0)), _mm_mul_ps(vTwo, x1)), _mm_mul_ps(vHalf, x2));
            const __m128 c3 = _mm_add_ps(_mm_mul_ps(vHalf, _mm_sub_ps(x2, xm1)), _mm_mul_ps(vOneHalf, _mm_sub_ps(x0, x1)));
            const __m128 res = _mm_add_ps(_mm_mul_ps(_mm_add_ps(_mm_mul_ps(_mm_add_ps(_mm_mul_ps(c3, vt), c2), vt), c1), vt), x0);
            _mm_storel_epi64(reinterpret_cast<__m128i*>(outPtr), _mm_castps_si128(res));
#else
            outPtr[0] = hermite4(pM1[0], p0[0], pP1[0], pP2[0], t);
            outPtr[1] = hermite4(pM1[1], p0[1], pP1[1], pP2[1], t);
#endif

            if (smoothingRate) {
                curRate += (clampedRate - curRate) * smoothC;
                pos += static_cast<double>(curRate);
            } else {
                pos += fixedStep;
            }
            ++chunkProduced;
        }

        smoothedRate_ = smoothingRate ? curRate : clampedRate;

        // Consume integer frames from the ring buffer.
        const int64_t wholeConsumed = std::max<int64_t>(0, static_cast<int64_t>(std::floor(pos)));
        const size_t consumed = std::min(static_cast<size_t>(wholeConsumed), peeked);

        if (consumed > 0) {
            const size_t histStartFrame = 4 + consumed - 4; // == consumed
            std::memcpy(hist_.data(), peekScratch_.data() + histStartFrame * 2, 4 * 2 * sizeof(float));
            ring.discard(consumed);
        }

        const double prevFrac = fracPos_;
        fracPos_ = pos - static_cast<double>(consumed);
        outSourceFramesConsumed += static_cast<double>(consumed) + (fracPos_ - prevFrac);

        outProduced += chunkProduced;
        framesRemaining -= chunkProduced;

        if (chunkProduced == 0) {
            // Not enough lookahead frames in ring buffer right now (EOF/underrun).
            std::memset(interleavedOut + outProduced * 2, 0, framesRemaining * 2 * sizeof(float));
            break;
        }
    }

    return outProduced;
}

} // namespace pulsedsp
