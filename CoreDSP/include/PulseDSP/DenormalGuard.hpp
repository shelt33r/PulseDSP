#pragma once

#include <cstdint>

#if defined(__SSE__) || defined(_M_X64) || (defined(_M_IX86_FP) && _M_IX86_FP >= 1)
#include <xmmintrin.h>
#define PULSEDSP_DENORMAL_SSE 1
#elif defined(__aarch64__)
#define PULSEDSP_DENORMAL_AARCH64 1
#elif defined(__arm__) && (defined(__ARM_NEON) || defined(__VFP_FP__))
#define PULSEDSP_DENORMAL_ARM32 1
#endif

namespace pulsedsp {

/// RAII hardware Flush-To-Zero (FTZ) / Denormals-Are-Zero (DAZ) guard.
/// Prevents 10x-100x CPU spikes from subnormal numbers in recursive IIR filters
/// on x86/x64 (MXCSR) and ARM/AArch64 (FPCR/FPSCR). Strictly real-time safe.
class ScopedNoDenormals {
public:
    ScopedNoDenormals() noexcept {
#if defined(PULSEDSP_DENORMAL_SSE)
        prev_ = _mm_getcsr();
        // Bit 15: Flush-to-Zero (FTZ), Bit 6: Denormals-Are-Zero (DAZ)
        _mm_setcsr(prev_ | 0x8040u);
#elif defined(PULSEDSP_DENORMAL_AARCH64)
        asm volatile("mrs %0, fpcr" : "=r"(prev_));
        const uint64_t next = prev_ | (1ULL << 24); // FZ bit
        if (next != prev_) {
            asm volatile("msr fpcr, %0" : : "r"(next));
        }
#elif defined(PULSEDSP_DENORMAL_ARM32)
        asm volatile("vmrs %0, fpscr" : "=r"(prev_));
        const uint32_t next = prev_ | (1u << 24); // FZ bit
        if (next != prev_) {
            asm volatile("vmsr fpscr, %0" : : "r"(next));
        }
#endif
    }

    ~ScopedNoDenormals() noexcept {
#if defined(PULSEDSP_DENORMAL_SSE)
        _mm_setcsr(prev_);
#elif defined(PULSEDSP_DENORMAL_AARCH64)
        if ((prev_ & (1ULL << 24)) == 0) {
            asm volatile("msr fpcr, %0" : : "r"(prev_));
        }
#elif defined(PULSEDSP_DENORMAL_ARM32)
        if ((prev_ & (1u << 24)) == 0) {
            asm volatile("vmsr fpscr, %0" : : "r"(prev_));
        }
#endif
    }

    ScopedNoDenormals(const ScopedNoDenormals&) = delete;
    ScopedNoDenormals& operator=(const ScopedNoDenormals&) = delete;

private:
#if defined(PULSEDSP_DENORMAL_SSE)
    unsigned int prev_{0};
#elif defined(PULSEDSP_DENORMAL_AARCH64)
    uint64_t prev_{0};
#elif defined(PULSEDSP_DENORMAL_ARM32)
    uint32_t prev_{0};
#endif
};

} // namespace pulsedsp
