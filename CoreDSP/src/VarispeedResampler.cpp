#include "PulseDSP/VarispeedResampler.hpp"
#include <algorithm>
#include <cmath>
#include <cstring>

namespace pulsedsp {

VarispeedResampler::VarispeedResampler() noexcept {
    reset();
}

void VarispeedResampler::reset() noexcept {
    hist_.fill(0.0f);
    hasHistory_ = false;
    fracPos_ = 0.0;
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

    // Zero-CPU Bypass at 1.00x: direct copy without interpolation math.
    if (std::fabs(clampedRate - 1.0f) < 1e-5f) {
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

    while (framesRemaining > 0) {
        const size_t avail = ring.availableRead();
        if (avail == 0) {
            std::memset(interleavedOut + outProduced * 2, 0, framesRemaining * 2 * sizeof(float));
            break;
        }

        const size_t chunkOut = std::min(framesRemaining, kMaxChunkFrames);
        const double step = static_cast<double>(clampedRate);

        // Maximum source frames needed for this chunk (plus 4-frame interpolation window).
        const size_t maxNeed = static_cast<size_t>(std::ceil(fracPos_ + static_cast<double>(chunkOut) * step)) + 4;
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

        // In `peekScratch_`, index 4 corresponds to the first new frame in `ring` (pos = 0.0).
        // For Hermite4 at base index `idx` (relative to ring start), we need:
        // idx - 1, idx, idx + 1, idx + 2 => scratch indices (idx + 3), (idx + 4), (idx + 5), (idx + 6).
        // Valid as long as idx + 2 < peeked, i.e., idx + 3 <= peeked.
        size_t chunkProduced = 0;
        double pos = fracPos_;

        while (chunkProduced < chunkOut) {
            const int64_t idx = static_cast<int64_t>(std::floor(pos));
            if (idx + 2 >= static_cast<int64_t>(peeked)) {
                break;
            }

            const float t = static_cast<float>(pos - static_cast<double>(idx));
            const size_t sIdx = static_cast<size_t>(idx + 4); // >= 3 when idx >= -1

            const size_t iM1 = (sIdx - 1) * 2;
            const size_t i0  = sIdx * 2;
            const size_t iP1 = (sIdx + 1) * 2;
            const size_t iP2 = (sIdx + 2) * 2;

            const float outL = hermite4(peekScratch_[iM1], peekScratch_[i0], peekScratch_[iP1], peekScratch_[iP2], t);
            const float outR = hermite4(peekScratch_[iM1 + 1], peekScratch_[i0 + 1], peekScratch_[iP1 + 1], peekScratch_[iP2 + 1], t);

            const size_t outIdx = (outProduced + chunkProduced) * 2;
            interleavedOut[outIdx] = outL;
            interleavedOut[outIdx + 1] = outR;

            pos += step;
            ++chunkProduced;
        }

        // Consume integer frames from the ring buffer.
        const int64_t wholeConsumed = std::max<int64_t>(0, static_cast<int64_t>(std::floor(pos)));
        const size_t consumed = std::min(static_cast<size_t>(wholeConsumed), peeked);

        if (consumed > 0) {
            // Update 4-frame history tail from the last 4 frames before the new ring read position.
            // In peekScratch_, the new ring read position is at frame index (4 + consumed).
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
