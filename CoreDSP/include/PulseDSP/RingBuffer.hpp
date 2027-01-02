#pragma once

#include <algorithm>
#include <array>
#include <atomic>
#include <cstddef>
#include <cstdint>
#include <cstring>

namespace pulsedsp {

/// Lock-free single-producer single-consumer (SPSC) stereo float ring buffer.
/// Capacity is a power of two (262144 frames ~= 5.46s @ 48kHz, ~5.94s @ 44.1kHz).
class RingBuffer {
public:
    static constexpr size_t kCapacityFrames = 262144;
    static constexpr size_t kMask = kCapacityFrames - 1;
    static constexpr size_t kChannels = 2;

    RingBuffer() noexcept = default;

    RingBuffer(const RingBuffer&) = delete;
    RingBuffer& operator=(const RingBuffer&) = delete;

    size_t capacityFrames() const noexcept { return kCapacityFrames; }

    /// Number of stereo frames currently available to read (consumer-safe).
    size_t availableRead() const noexcept {
        const uint64_t w = writePos_.load(std::memory_order_acquire);
        const uint64_t r = readPos_.load(std::memory_order_acquire);
        return static_cast<size_t>(w - r);
    }

    /// Number of stereo frames currently available to write (producer-safe).
    size_t availableWrite() const noexcept {
        const uint64_t w = writePos_.load(std::memory_order_acquire);
        const uint64_t r = readPos_.load(std::memory_order_acquire);
        return kCapacityFrames - static_cast<size_t>(w - r);
    }

    /// Producer: write up to `frames` interleaved stereo samples. Returns frames written.
    size_t write(const float* src, size_t frames) noexcept {
        if (!src || frames == 0) {
            return 0;
        }
        const uint64_t w = writePos_.load(std::memory_order_relaxed);
        const uint64_t r = readPos_.load(std::memory_order_acquire);
        const size_t avail = kCapacityFrames - static_cast<size_t>(w - r);
        const size_t toWrite = std::min(frames, avail);
        if (toWrite == 0) {
            return 0;
        }

        const size_t startIdx = static_cast<size_t>(w & kMask);
        const size_t firstPart = std::min(toWrite, kCapacityFrames - startIdx);
        const size_t secondPart = toWrite - firstPart;

        std::memcpy(&buffer_[startIdx * kChannels], src, firstPart * kChannels * sizeof(float));
        if (secondPart > 0) {
            std::memcpy(&buffer_[0], src + firstPart * kChannels, secondPart * kChannels * sizeof(float));
        }

        writePos_.store(w + toWrite, std::memory_order_release);
        return toWrite;
    }

    /// Consumer: peek `frames` interleaved stereo samples without advancing readPos.
    size_t peek(float* dst, size_t frames) const noexcept {
        if (!dst || frames == 0) {
            return 0;
        }
        const uint64_t w = writePos_.load(std::memory_order_acquire);
        const uint64_t r = readPos_.load(std::memory_order_relaxed);
        const size_t avail = static_cast<size_t>(w - r);
        const size_t toRead = std::min(frames, avail);
        if (toRead == 0) {
            return 0;
        }

        const size_t startIdx = static_cast<size_t>(r & kMask);
        const size_t firstPart = std::min(toRead, kCapacityFrames - startIdx);
        const size_t secondPart = toRead - firstPart;

        std::memcpy(dst, &buffer_[startIdx * kChannels], firstPart * kChannels * sizeof(float));
        if (secondPart > 0) {
            std::memcpy(dst + firstPart * kChannels, &buffer_[0], secondPart * kChannels * sizeof(float));
        }
        return toRead;
    }

    /// Consumer: advance readPos by up to `frames` frames. Returns frames discarded.
    size_t discard(size_t frames) noexcept {
        const uint64_t w = writePos_.load(std::memory_order_acquire);
        const uint64_t r = readPos_.load(std::memory_order_relaxed);
        const size_t avail = static_cast<size_t>(w - r);
        const size_t toDiscard = std::min(frames, avail);
        readPos_.store(r + toDiscard, std::memory_order_release);
        return toDiscard;
    }

    /// Consumer: read `frames` interleaved stereo samples and advance readPos in a single pass.
    size_t read(float* dst, size_t frames) noexcept {
        if (!dst || frames == 0) {
            return 0;
        }
        const uint64_t w = writePos_.load(std::memory_order_acquire);
        const uint64_t r = readPos_.load(std::memory_order_relaxed);
        const size_t avail = static_cast<size_t>(w - r);
        const size_t toRead = std::min(frames, avail);
        if (toRead == 0) {
            return 0;
        }

        const size_t startIdx = static_cast<size_t>(r & kMask);
        const size_t firstPart = std::min(toRead, kCapacityFrames - startIdx);
        const size_t secondPart = toRead - firstPart;

        std::memcpy(dst, &buffer_[startIdx * kChannels], firstPart * kChannels * sizeof(float));
        if (secondPart > 0) {
            std::memcpy(dst + firstPart * kChannels, &buffer_[0], secondPart * kChannels * sizeof(float));
        }

        readPos_.store(r + toRead, std::memory_order_release);
        return toRead;
    }

    /// Reset buffer indices. Only call when producer & consumer are quiescent (muted/paused).
    void clear() noexcept {
        readPos_.store(0, std::memory_order_release);
        writePos_.store(0, std::memory_order_release);
    }

private:
    alignas(64) std::atomic<uint64_t> writePos_{0};
    alignas(64) std::atomic<uint64_t> readPos_{0};
    alignas(64) std::array<float, kCapacityFrames * kChannels> buffer_{};
};

} // namespace pulsedsp
