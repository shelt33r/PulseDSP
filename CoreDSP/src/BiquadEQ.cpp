#include "PulseDSP/BiquadEQ.hpp"
#include "PulseDSP/DenormalGuard.hpp"
#include <algorithm>
#include <cmath>
#include <cstring>

#if defined(__SSE2__) || defined(_M_X64) || (defined(_M_IX86_FP) && _M_IX86_FP >= 2)
#include <emmintrin.h>
#define PULSEDSP_EQ_SSE2 1
#elif defined(__aarch64__)
#include <arm_neon.h>
#define PULSEDSP_EQ_NEON64 1
#endif

namespace pulsedsp {

namespace {
constexpr double kPi = 3.14159265358979323846;
} // namespace

BiquadEQ::BiquadEQ() noexcept {
    gainsDb_.fill(0.0f);
    bypassSmoothCoeff_ = static_cast<float>(1.0 - std::exp(-1.0 / (0.007 * sampleRate_)));
    updateAllCoeffs();
}

void BiquadEQ::setSampleRate(double sampleRate) noexcept {
    if (sampleRate > 8000.0 && std::fabs(sampleRate - sampleRate_) > 1.0) {
        sampleRate_ = sampleRate;
        bypassSmoothCoeff_ = static_cast<float>(1.0 - std::exp(-1.0 / (0.007 * sampleRate_)));
        updateAllCoeffs();
        reset();
    }
}

void BiquadEQ::setBypass(bool bypass) noexcept {
    bypass_ = bypass;
}

void BiquadEQ::setBandGain(size_t bandIndex, float gainDb) noexcept {
    if (bandIndex >= kNumBands) {
        return;
    }
    const float safe = std::isfinite(gainDb) ? gainDb : 0.0f;
    const float clamped = std::clamp(safe, -12.0f, 12.0f);
    if (std::fabs(clamped - gainsDb_[bandIndex]) > 1e-4f) {
        gainsDb_[bandIndex] = clamped;
        updateBandCoeffs(bandIndex);
    }

    bool flat = true;
    for (float g : gainsDb_) {
        if (std::fabs(g) >= 0.05f) {
            flat = false;
            break;
        }
    }
    allFlat_ = flat;
}

void BiquadEQ::setAllBandGains(const std::array<float, kNumBands>& gainsDb) noexcept {
    bool flat = true;
    for (size_t i = 0; i < kNumBands; ++i) {
        const float safe = std::isfinite(gainsDb[i]) ? gainsDb[i] : 0.0f;
        const float clamped = std::clamp(safe, -12.0f, 12.0f);
        if (std::fabs(clamped - gainsDb_[i]) > 1e-4f) {
            gainsDb_[i] = clamped;
            updateBandCoeffs(i);
        }
        if (std::fabs(clamped) >= 0.05f) {
            flat = false;
        }
    }
    allFlat_ = flat;
}

bool BiquadEQ::isFlatOrBypassed() const noexcept {
    return bypass_ || allFlat_;
}

void BiquadEQ::reset() noexcept {
    for (auto& s : state_) {
        s = State{};
    }
    bypassMix_ = bypass_ ? 0.0f : 1.0f;
    bypassInitialized_ = false;
}

void BiquadEQ::updateAllCoeffs() noexcept {
    for (size_t i = 0; i < kNumBands; ++i) {
        updateBandCoeffs(i);
    }
}

void BiquadEQ::updateBandCoeffs(size_t bandIndex) noexcept {
    const float gainDb = gainsDb_[bandIndex];
    if (std::fabs(gainDb) < 0.05f) {
        coeffs_[bandIndex] = Coeffs{};
        state_[bandIndex] = State{};
        return;
    }

    const double fs = std::max(sampleRate_, 8000.0);
    const double f0 = std::min(static_cast<double>(kCenterFreqs[bandIndex]), fs * 0.45);
    const double A = std::pow(10.0, static_cast<double>(gainDb) / 40.0);
    const double w0 = 2.0 * kPi * f0 / fs;
    const double cosW0 = std::cos(w0);
    const double sinW0 = std::sin(w0);

    double b0 = 1.0, b1 = 0.0, b2 = 0.0;
    double a0 = 1.0, a1 = 0.0, a2 = 0.0;

    if (bandIndex == 0) {
        // Low-shelf for 32 Hz
        const double S = 0.85;
        const double alpha = sinW0 * 0.5 * std::sqrt((A + 1.0 / A) * (1.0 / S - 1.0) + 2.0);
        const double twoSqrtAAlpha = 2.0 * std::sqrt(A) * alpha;
        b0 = A * ((A + 1.0) - (A - 1.0) * cosW0 + twoSqrtAAlpha);
        b1 = 2.0 * A * ((A - 1.0) - (A + 1.0) * cosW0);
        b2 = A * ((A + 1.0) - (A - 1.0) * cosW0 - twoSqrtAAlpha);
        a0 = (A + 1.0) + (A - 1.0) * cosW0 + twoSqrtAAlpha;
        a1 = -2.0 * ((A - 1.0) + (A + 1.0) * cosW0);
        a2 = (A + 1.0) + (A - 1.0) * cosW0 - twoSqrtAAlpha;
    } else if (bandIndex == kNumBands - 1) {
        // High-shelf for 16 kHz
        const double S = 0.85;
        const double alpha = sinW0 * 0.5 * std::sqrt((A + 1.0 / A) * (1.0 / S - 1.0) + 2.0);
        const double twoSqrtAAlpha = 2.0 * std::sqrt(A) * alpha;
        b0 = A * ((A + 1.0) + (A - 1.0) * cosW0 + twoSqrtAAlpha);
        b1 = -2.0 * A * ((A - 1.0) + (A + 1.0) * cosW0);
        b2 = A * ((A + 1.0) + (A - 1.0) * cosW0 - twoSqrtAAlpha);
        a0 = (A + 1.0) - (A - 1.0) * cosW0 + twoSqrtAAlpha;
        a1 = 2.0 * ((A - 1.0) - (A + 1.0) * cosW0);
        a2 = (A + 1.0) - (A - 1.0) * cosW0 - twoSqrtAAlpha;
    } else {
        // Peaking EQ (Q = 1.414)
        constexpr double Q = 1.41421356237;
        const double alpha = sinW0 / (2.0 * Q);
        b0 = 1.0 + alpha * A;
        b1 = -2.0 * cosW0;
        b2 = 1.0 - alpha * A;
        a0 = 1.0 + alpha / A;
        a1 = -2.0 * cosW0;
        a2 = 1.0 - alpha / A;
    }

    const double invA0 = 1.0 / a0;
    coeffs_[bandIndex].b0 = b0 * invA0;
    coeffs_[bandIndex].b1 = b1 * invA0;
    coeffs_[bandIndex].b2 = b2 * invA0;
    coeffs_[bandIndex].a1 = a1 * invA0;
    coeffs_[bandIndex].a2 = a2 * invA0;
}

void BiquadEQ::process(float* interleaved, size_t frames) noexcept {
    if (!interleaved || frames == 0) {
        return;
    }

    const float targetMix = bypass_ ? 0.0f : 1.0f;
    if (allFlat_) {
        bypassMix_ = targetMix;
        bypassInitialized_ = false;
        return;
    }

    if (!bypassInitialized_) {
        bypassMix_ = targetMix;
        bypassInitialized_ = true;
    }

    if (bypass_ && bypassMix_ < 1e-4f) {
        bypassMix_ = 0.0f;
        return;
    }

    size_t activeBands[kNumBands];
    size_t activeCount = 0;
    for (size_t b = 0; b < kNumBands; ++b) {
        if (std::fabs(gainsDb_[b]) >= 0.05f) {
            activeBands[activeCount++] = b;
        }
    }
    if (activeCount == 0) {
        bypassMix_ = targetMix;
        return;
    }

    ScopedNoDenormals noDenormals;

    auto flush = [](double& v) noexcept {
        if (!std::isfinite(v) || std::fabs(v) < 1e-25) v = 0.0;
    };

    const bool ramping = std::fabs(targetMix - bypassMix_) > 1e-4f;
    const float smoothC = bypassSmoothCoeff_;

    constexpr size_t kChunkFrames = 256;
    float dryChunk[kChunkFrames * 2];

    for (size_t offset = 0; offset < frames; offset += kChunkFrames) {
        const size_t chunk = (frames - offset < kChunkFrames) ? (frames - offset) : kChunkFrames;
        float* ptr = interleaved + offset * 2;

        // Sanitize non-finite input samples once per chunk before cascading bands.
        for (size_t i = 0; i < chunk; ++i) {
            if (!std::isfinite(ptr[i * 2])) ptr[i * 2] = 0.0f;
            if (!std::isfinite(ptr[i * 2 + 1])) ptr[i * 2 + 1] = 0.0f;
        }

        const bool chunkRamping = ramping && std::fabs(targetMix - bypassMix_) > 1e-4f;
        if (chunkRamping) {
            std::memcpy(dryChunk, ptr, chunk * 2 * sizeof(float));
        }

        // Band-outer loop keeps coefficients and stereo filter state in SIMD registers across the chunk.
        for (size_t k = 0; k < activeCount; ++k) {
            const size_t b = activeBands[k];
            const Coeffs c = coeffs_[b];
            double z1L = state_[b].z1L;
            double z2L = state_[b].z2L;
            double z1R = state_[b].z1R;
            double z2R = state_[b].z2R;

#if defined(PULSEDSP_EQ_SSE2)
            const __m128d vb0 = _mm_set1_pd(c.b0);
            const __m128d vb1 = _mm_set1_pd(c.b1);
            const __m128d vb2 = _mm_set1_pd(c.b2);
            const __m128d va1 = _mm_set1_pd(c.a1);
            const __m128d va2 = _mm_set1_pd(c.a2);
            __m128d vz1 = _mm_set_pd(z1R, z1L);
            __m128d vz2 = _mm_set_pd(z2R, z2L);

            for (size_t i = 0; i < chunk; ++i) {
                const __m128 xf = _mm_castsi128_ps(_mm_loadl_epi64(reinterpret_cast<const __m128i*>(ptr + i * 2)));
                const __m128d x = _mm_cvtps_pd(xf);
                const __m128d y = _mm_add_pd(_mm_mul_pd(vb0, x), vz1);
                vz1 = _mm_add_pd(_mm_sub_pd(_mm_mul_pd(vb1, x), _mm_mul_pd(va1, y)), vz2);
                vz2 = _mm_sub_pd(_mm_mul_pd(vb2, x), _mm_mul_pd(va2, y));
                const __m128 yf = _mm_cvtpd_ps(y);
                _mm_storel_epi64(reinterpret_cast<__m128i*>(ptr + i * 2), _mm_castps_si128(yf));
            }

            alignas(16) double tmp1[2];
            alignas(16) double tmp2[2];
            _mm_store_pd(tmp1, vz1);
            _mm_store_pd(tmp2, vz2);
            z1L = tmp1[0];
            z1R = tmp1[1];
            z2L = tmp2[0];
            z2R = tmp2[1];
#elif defined(PULSEDSP_EQ_NEON64)
            const float64x2_t vb0 = vdupq_n_f64(c.b0);
            const float64x2_t vb1 = vdupq_n_f64(c.b1);
            const float64x2_t vb2 = vdupq_n_f64(c.b2);
            const float64x2_t va1 = vdupq_n_f64(c.a1);
            const float64x2_t va2 = vdupq_n_f64(c.a2);
            float64x2_t vz1 = {z1L, z1R};
            float64x2_t vz2 = {z2L, z2R};

            for (size_t i = 0; i < chunk; ++i) {
                const float32x2_t xf = vld1_f32(ptr + i * 2);
                const float64x2_t x = vcvt_f64_f32(xf);
                const float64x2_t y = vmlaq_f64(vz1, vb0, x);
                vz1 = vmlsq_f64(vmlaq_f64(vz2, vb1, x), va1, y);
                vz2 = vmlsq_f64(vmulq_f64(vb2, x), va2, y);
                vst1_f32(ptr + i * 2, vcvt_f32_f64(y));
            }

            z1L = vgetq_lane_f64(vz1, 0);
            z1R = vgetq_lane_f64(vz1, 1);
            z2L = vgetq_lane_f64(vz2, 0);
            z2R = vgetq_lane_f64(vz2, 1);
#else
            for (size_t i = 0; i < chunk; ++i) {
                const double xL = static_cast<double>(ptr[i * 2]);
                const double yL = c.b0 * xL + z1L;
                z1L = c.b1 * xL - c.a1 * yL + z2L;
                z2L = c.b2 * xL - c.a2 * yL;
                ptr[i * 2] = static_cast<float>(yL);

                const double xR = static_cast<double>(ptr[i * 2 + 1]);
                const double yR = c.b0 * xR + z1R;
                z1R = c.b1 * xR - c.a1 * yR + z2R;
                z2R = c.b2 * xR - c.a2 * yR;
                ptr[i * 2 + 1] = static_cast<float>(yR);
            }
#endif

            flush(z1L); flush(z2L); flush(z1R); flush(z2R);
            state_[b].z1L = z1L;
            state_[b].z2L = z2L;
            state_[b].z1R = z1R;
            state_[b].z2R = z2R;
        }

        if (chunkRamping) {
            float mix = bypassMix_;
            for (size_t i = 0; i < chunk; ++i) {
                mix += (targetMix - mix) * smoothC;
                const float dryL = dryChunk[i * 2];
                const float dryR = dryChunk[i * 2 + 1];
                ptr[i * 2] = dryL + mix * (ptr[i * 2] - dryL);
                ptr[i * 2 + 1] = dryR + mix * (ptr[i * 2 + 1] - dryR);
            }
            bypassMix_ = mix;
        }
    }

    if (!ramping) {
        bypassMix_ = targetMix;
    }
}

} // namespace pulsedsp
