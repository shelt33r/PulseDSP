#include "MediaCodecDecoder.h"
#include <algorithm>
#include <cmath>
#include <cstring>
#include <sys/stat.h>
#include <unistd.h>

namespace pulsedsp_android {

namespace {
constexpr int32_t kPcmEncoding8Bit = 3;
constexpr int32_t kPcmEncoding16Bit = 2;
constexpr int32_t kPcmEncodingFloat = 4;
constexpr int32_t kPcmEncoding24BitPacked = 21;
constexpr int32_t kPcmEncoding32Bit = 22;
constexpr int64_t kDequeueTimeoutUs = 1000;
} // namespace

MediaCodecDecoder::~MediaCodecDecoder() {
    close();
}

void MediaCodecDecoder::close() {
    if (codec_) {
        AMediaCodec_stop(codec_);
        AMediaCodec_delete(codec_);
        codec_ = nullptr;
    }
    if (extractor_) {
        AMediaExtractor_delete(extractor_);
        extractor_ = nullptr;
    }
    if (ownedFd_ >= 0) {
        ::close(ownedFd_);
        ownedFd_ = -1;
    }
    clearSourceBuffer();
    inputEof_ = false;
    outputEof_ = false;
    resetResampler();
}

void MediaCodecDecoder::clearSourceBuffer() {
    srcReadIdx_ = 0;
    srcWriteIdx_ = 0;
    srcAvailableFrames_ = 0;
}

void MediaCodecDecoder::ensureSourceCapacity(size_t extraFrames) {
    constexpr size_t kInitialCapacityFrames = 32768;
    const size_t required = srcAvailableFrames_ + extraFrames;
    if (srcRingCapacityFrames_ == 0) {
        const size_t newCap = std::max(kInitialCapacityFrames, required);
        srcRing_.assign(newCap * 2, 0.0f);
        srcRingCapacityFrames_ = newCap;
        srcReadIdx_ = 0;
        srcWriteIdx_ = 0;
        srcAvailableFrames_ = 0;
        return;
    }
    if (required <= srcRingCapacityFrames_) {
        return;
    }

    size_t newCap = srcRingCapacityFrames_;
    while (newCap < required) {
        newCap *= 2;
    }
    std::vector<float> newRing(newCap * 2, 0.0f);
    if (srcAvailableFrames_ > 0) {
        const size_t firstFrames = std::min(srcAvailableFrames_, srcRingCapacityFrames_ - srcReadIdx_);
        std::memcpy(newRing.data(),
                    srcRing_.data() + srcReadIdx_ * 2,
                    firstFrames * 2 * sizeof(float));
        const size_t secondFrames = srcAvailableFrames_ - firstFrames;
        if (secondFrames > 0) {
            std::memcpy(newRing.data() + firstFrames * 2,
                        srcRing_.data(),
                        secondFrames * 2 * sizeof(float));
        }
    }
    srcRing_.swap(newRing);
    srcRingCapacityFrames_ = newCap;
    srcReadIdx_ = 0;
    srcWriteIdx_ = srcAvailableFrames_;
}

void MediaCodecDecoder::resetResampler() {
    hist_.fill(0.0f);
    hasHistory_ = false;
    fracPos_ = 0.0;
}

void MediaCodecDecoder::setTargetSampleRate(double targetSampleRate) {
    if (targetSampleRate > 8000.0 && std::fabs(targetSampleRate - targetSampleRate_) > 1.0) {
        targetSampleRate_ = targetSampleRate;
        resetResampler();
    }
}

bool MediaCodecDecoder::openFd(int fd, int64_t offset, int64_t length, double targetSampleRate) {
    close();
    if (fd < 0) {
        return false;
    }
    ownedFd_ = fd;
    targetSampleRate_ = targetSampleRate > 8000.0 ? targetSampleRate : 48000.0;

    int64_t actualLength = length;
    if (actualLength <= 0) {
        struct stat st {};
        if (::fstat(ownedFd_, &st) == 0 && st.st_size > offset) {
            actualLength = static_cast<int64_t>(st.st_size) - offset;
        } else {
            actualLength = 0x7ffffffffffffffLL;
        }
    }

    extractor_ = AMediaExtractor_new();
    if (!extractor_) {
        close();
        return false;
    }

    media_status_t status = AMediaExtractor_setDataSourceFd(extractor_, ownedFd_, offset, actualLength);
    if (status != AMEDIA_OK) {
        close();
        return false;
    }

    const size_t numTracks = AMediaExtractor_getTrackCount(extractor_);
    int audioTrackIndex = -1;
    AMediaFormat* selectedFormat = nullptr;

    for (size_t i = 0; i < numTracks; ++i) {
        AMediaFormat* fmt = AMediaExtractor_getTrackFormat(extractor_, i);
        if (!fmt) continue;
        const char* mime = nullptr;
        if (AMediaFormat_getString(fmt, AMEDIAFORMAT_KEY_MIME, &mime) && mime != nullptr) {
            if (std::strncmp(mime, "audio/", 6) == 0) {
                audioTrackIndex = static_cast<int>(i);
                selectedFormat = fmt;
                mimeType_ = mime;
                break;
            }
        }
        AMediaFormat_delete(fmt);
    }

    if (audioTrackIndex < 0 || !selectedFormat) {
        close();
        return false;
    }

    AMediaExtractor_selectTrack(extractor_, static_cast<size_t>(audioTrackIndex));

    int32_t sr = 44100;
    if (AMediaFormat_getInt32(selectedFormat, AMEDIAFORMAT_KEY_SAMPLE_RATE, &sr) && sr > 0) {
        sourceSampleRate_ = sr;
    } else {
        sourceSampleRate_ = 44100;
    }

    int32_t ch = 2;
    if (AMediaFormat_getInt32(selectedFormat, AMEDIAFORMAT_KEY_CHANNEL_COUNT, &ch) && ch > 0) {
        channelCount_ = ch;
    } else {
        channelCount_ = 2;
    }

    int64_t durUs = 0;
    if (AMediaFormat_getInt64(selectedFormat, AMEDIAFORMAT_KEY_DURATION, &durUs) && durUs > 0) {
        durationSeconds_ = static_cast<double>(durUs) / 1000000.0;
    } else {
        durationSeconds_ = 0.0;
    }

    int32_t enc = kPcmEncoding16Bit;
    if (AMediaFormat_getInt32(selectedFormat, "pcm-encoding", &enc)) {
        pcmEncoding_ = enc;
    } else {
        pcmEncoding_ = kPcmEncoding16Bit;
    }

    codec_ = AMediaCodec_createDecoderByType(mimeType_.c_str());
    if (!codec_) {
        AMediaFormat_delete(selectedFormat);
        close();
        return false;
    }

    status = AMediaCodec_configure(codec_, selectedFormat, nullptr, nullptr, 0);
    AMediaFormat_delete(selectedFormat);
    if (status != AMEDIA_OK) {
        close();
        return false;
    }

    if (AMediaCodec_start(codec_) != AMEDIA_OK) {
        close();
        return false;
    }

    inputEof_ = false;
    outputEof_ = false;
    clearSourceBuffer();
    resetResampler();
    return true;
}

bool MediaCodecDecoder::seekToSeconds(double seconds) {
    if (!extractor_ || !codec_) {
        return false;
    }
    const double clamped = std::max(0.0, durationSeconds_ > 0.0 ? std::min(seconds, durationSeconds_) : seconds);
    const int64_t targetUs = static_cast<int64_t>(clamped * 1000000.0);

    const media_status_t seekStatus = AMediaExtractor_seekTo(extractor_, targetUs, AMEDIAEXTRACTOR_SEEK_CLOSEST_SYNC);
    AMediaCodec_flush(codec_);

    inputEof_ = false;
    outputEof_ = false;
    clearSourceBuffer();
    resetResampler();
    return seekStatus == AMEDIA_OK;
}

void MediaCodecDecoder::convertPcmToStereoFloat(const uint8_t* data, size_t byteCount) {
    if (!data || byteCount == 0 || channelCount_ <= 0 || channelCount_ > 32) return;

    const int ch = channelCount_;
    size_t bytesPerSample = 0;
    switch (pcmEncoding_) {
        case kPcmEncodingFloat:
        case kPcmEncoding32Bit:
            bytesPerSample = 4;
            break;
        case kPcmEncoding24BitPacked:
            bytesPerSample = 3;
            break;
        case kPcmEncoding16Bit:
            bytesPerSample = 2;
            break;
        case kPcmEncoding8Bit:
            bytesPerSample = 1;
            break;
        default:
            return; // Unknown PCM encoding: avoid decoding garbage as 16-bit.
    }

    const size_t frameStride = bytesPerSample * static_cast<size_t>(ch);
    const size_t frameCount = byteCount / frameStride;
    if (frameCount == 0) return;

    ensureSourceCapacity(frameCount);

    const size_t cap = srcRingCapacityFrames_;
    size_t writeIdx = srcWriteIdx_;
    float* ring = srcRing_.data();
    constexpr float kInvSqrt2 = 0.70710678f;
    constexpr float kInvInt32 = 1.0f / 2147483648.0f;
    constexpr float kInvInt24 = 1.0f / 8388608.0f;
    constexpr float kInvInt16 = 1.0f / 32768.0f;
    constexpr float kInvInt8 = 1.0f / 128.0f;

    auto convertLoop = [&](auto readSample) {
        if (ch == 2) {
            for (size_t f = 0; f < frameCount; ++f) {
                const uint8_t* framePtr = data + f * frameStride;
                ring[writeIdx * 2] = readSample(framePtr);
                ring[writeIdx * 2 + 1] = readSample(framePtr + bytesPerSample);
                if (++writeIdx == cap) writeIdx = 0;
            }
        } else if (ch == 1) {
            for (size_t f = 0; f < frameCount; ++f) {
                const float mono = readSample(data + f * frameStride);
                ring[writeIdx * 2] = mono;
                ring[writeIdx * 2 + 1] = mono;
                if (++writeIdx == cap) writeIdx = 0;
            }
        } else if (ch >= 6) {
            // ITU-R BS.775 stereo downmix: FL/FR + 0.7071*FC + 0.7071*BL/BR
            for (size_t f = 0; f < frameCount; ++f) {
                const uint8_t* framePtr = data + f * frameStride;
                const float fl = readSample(framePtr);
                const float fr = readSample(framePtr + bytesPerSample);
                const float fc = readSample(framePtr + bytesPerSample * 2);
                const float bl = readSample(framePtr + bytesPerSample * 4);
                const float br = readSample(framePtr + bytesPerSample * 5);
                ring[writeIdx * 2] = (fl + kInvSqrt2 * (fc + bl)) * 0.5f;
                ring[writeIdx * 2 + 1] = (fr + kInvSqrt2 * (fc + br)) * 0.5f;
                if (++writeIdx == cap) writeIdx = 0;
            }
        } else {
            // 3..5 channels: FL/FR + 0.7071*FC
            for (size_t f = 0; f < frameCount; ++f) {
                const uint8_t* framePtr = data + f * frameStride;
                const float fl = readSample(framePtr);
                const float fr = readSample(framePtr + bytesPerSample);
                const float fc = readSample(framePtr + bytesPerSample * 2);
                ring[writeIdx * 2] = (fl + kInvSqrt2 * fc) * kInvSqrt2;
                ring[writeIdx * 2 + 1] = (fr + kInvSqrt2 * fc) * kInvSqrt2;
                if (++writeIdx == cap) writeIdx = 0;
            }
        }
    };

    switch (pcmEncoding_) {
        case kPcmEncoding16Bit:
            convertLoop([](const uint8_t* ptr) -> float {
                int16_t v = 0;
                std::memcpy(&v, ptr, sizeof(int16_t));
                return static_cast<float>(v) * kInvInt16;
            });
            break;
        case kPcmEncodingFloat:
            convertLoop([](const uint8_t* ptr) -> float {
                float v = 0.0f;
                std::memcpy(&v, ptr, sizeof(float));
                return std::isfinite(v) ? std::clamp(v, -1.0f, 1.0f) : 0.0f;
            });
            break;
        case kPcmEncoding24BitPacked:
            convertLoop([](const uint8_t* ptr) -> float {
                const int32_t v = (static_cast<int32_t>(ptr[0])) |
                                  (static_cast<int32_t>(ptr[1]) << 8) |
                                  (static_cast<int32_t>(static_cast<int8_t>(ptr[2])) << 16);
                return static_cast<float>(v) * kInvInt24;
            });
            break;
        case kPcmEncoding32Bit:
            convertLoop([](const uint8_t* ptr) -> float {
                int32_t v = 0;
                std::memcpy(&v, ptr, sizeof(int32_t));
                return static_cast<float>(v) * kInvInt32;
            });
            break;
        case kPcmEncoding8Bit:
            convertLoop([](const uint8_t* ptr) -> float {
                return (static_cast<float>(ptr[0]) - 128.0f) * kInvInt8;
            });
            break;
        default:
            return;
    }
    srcWriteIdx_ = writeIdx;
    srcAvailableFrames_ += frameCount;
}

float MediaCodecDecoder::hermite4(float xm1, float x0, float x1, float x2, float t) {
    const float c0 = x0;
    const float c1 = 0.5f * (x1 - xm1);
    const float c2 = xm1 - 2.5f * x0 + 2.0f * x1 - 0.5f * x2;
    const float c3 = 0.5f * (x2 - xm1) + 1.5f * (x0 - x1);
    return ((c3 * t + c2) * t + c1) * t + c0;
}

size_t MediaCodecDecoder::resampleSourceBuffer(float* outInterleavedStereo, size_t maxOutFrames) {
    if (srcAvailableFrames_ == 0 || maxOutFrames == 0 || srcRingCapacityFrames_ == 0) {
        return 0;
    }

    const size_t cap = srcRingCapacityFrames_;
    const double srcSr = static_cast<double>(sourceSampleRate_);
    const double dstSr = targetSampleRate_;

    // Fast 1:1 copy when sample rates match
    if (std::fabs(srcSr - dstSr) < 1.0) {
        const size_t count = std::min(srcAvailableFrames_, maxOutFrames);
        const size_t firstFrames = std::min(count, cap - srcReadIdx_);
        std::memcpy(outInterleavedStereo,
                    srcRing_.data() + srcReadIdx_ * 2,
                    firstFrames * 2 * sizeof(float));
        const size_t secondFrames = count - firstFrames;
        if (secondFrames > 0) {
            std::memcpy(outInterleavedStereo + firstFrames * 2,
                        srcRing_.data(),
                        secondFrames * 2 * sizeof(float));
        }
        srcReadIdx_ += count;
        if (srcReadIdx_ >= cap) {
            srcReadIdx_ -= cap;
        }
        srcAvailableFrames_ -= count;
        return count;
    }

    // Seed 4-frame history on first pass
    if (!hasHistory_) {
        if (srcAvailableFrames_ < 4) {
            return 0;
        }
        for (size_t i = 0; i < 4; ++i) {
            hist_[i * 2] = srcRing_[srcReadIdx_ * 2];
            hist_[i * 2 + 1] = srcRing_[srcReadIdx_ * 2 + 1];
            if (++srcReadIdx_ == cap) {
                srcReadIdx_ = 0;
            }
        }
        srcAvailableFrames_ -= 4;
        hasHistory_ = true;
        fracPos_ = 0.0;
    }

    const double step = srcSr / dstSr;
    size_t produced = 0;

    while (produced < maxOutFrames) {
        while (fracPos_ >= 1.0) {
            if (srcAvailableFrames_ == 0) {
                return produced;
            }
            // Shift history left by 1 stereo frame
            for (int i = 0; i < 3; ++i) {
                hist_[i * 2] = hist_[(i + 1) * 2];
                hist_[i * 2 + 1] = hist_[(i + 1) * 2 + 1];
            }
            hist_[6] = srcRing_[srcReadIdx_ * 2];
            hist_[7] = srcRing_[srcReadIdx_ * 2 + 1];
            if (++srcReadIdx_ == cap) {
                srcReadIdx_ = 0;
            }
            --srcAvailableFrames_;
            fracPos_ -= 1.0;
        }

        const float t = static_cast<float>(fracPos_);
        outInterleavedStereo[produced * 2] =
            hermite4(hist_[0], hist_[2], hist_[4], hist_[6], t);
        outInterleavedStereo[produced * 2 + 1] =
            hermite4(hist_[1], hist_[3], hist_[5], hist_[7], t);
        ++produced;
        fracPos_ += step;
    }

    return produced;
}

size_t MediaCodecDecoder::decodeChunk(float* outInterleavedStereo, size_t maxOutFrames, bool& reachedEof) {
    reachedEof = false;
    if (!codec_ || !extractor_ || !outInterleavedStereo || maxOutFrames == 0) {
        reachedEof = true;
        return 0;
    }

    size_t totalProduced = 0;
    int emptyLoops = 0;

    while (totalProduced < maxOutFrames) {
        const size_t resampled = resampleSourceBuffer(
            outInterleavedStereo + totalProduced * 2,
            maxOutFrames - totalProduced
        );
        totalProduced += resampled;
        if (totalProduced >= maxOutFrames) {
            break;
        }

        if (outputEof_) {
            reachedEof = (srcAvailableFrames_ == 0);
            break;
        }

        // Feed input buffer if available
        if (!inputEof_) {
            const ssize_t inIdx = AMediaCodec_dequeueInputBuffer(codec_, kDequeueTimeoutUs);
            if (inIdx >= 0) {
                size_t bufSize = 0;
                uint8_t* buf = AMediaCodec_getInputBuffer(codec_, static_cast<size_t>(inIdx), &bufSize);
                if (buf && bufSize > 0) {
                    const ssize_t sampleSize = AMediaExtractor_readSampleData(extractor_, buf, bufSize);
                    if (sampleSize < 0) {
                        AMediaCodec_queueInputBuffer(codec_, static_cast<size_t>(inIdx), 0, 0, 0,
                                                     AMEDIACODEC_BUFFER_FLAG_END_OF_STREAM);
                        inputEof_ = true;
                    } else {
                        const int64_t ptsUs = AMediaExtractor_getSampleTime(extractor_);
                        AMediaCodec_queueInputBuffer(codec_, static_cast<size_t>(inIdx), 0,
                                                     static_cast<size_t>(sampleSize),
                                                     ptsUs >= 0 ? static_cast<uint64_t>(ptsUs) : 0ULL,
                                                     0);
                        AMediaExtractor_advance(extractor_);
                    }
                }
            }
        }

        // Drain decoded output buffer
        AMediaCodecBufferInfo info{};
        const ssize_t outIdx = AMediaCodec_dequeueOutputBuffer(codec_, &info, kDequeueTimeoutUs);
        if (outIdx >= 0) {
            if (info.size > 0) {
                size_t outSize = 0;
                uint8_t* outBuf = AMediaCodec_getOutputBuffer(codec_, static_cast<size_t>(outIdx), &outSize);
                if (outBuf) {
                    const size_t validOffset = static_cast<size_t>(std::max<int32_t>(0, info.offset));
                    const size_t validSize = std::min(static_cast<size_t>(info.size),
                                                      outSize > validOffset ? outSize - validOffset : 0);
                    convertPcmToStereoFloat(outBuf + validOffset, validSize);
                }
            }
            AMediaCodec_releaseOutputBuffer(codec_, static_cast<size_t>(outIdx), false);

            if ((info.flags & AMEDIACODEC_BUFFER_FLAG_END_OF_STREAM) != 0) {
                outputEof_ = true;
            }
            emptyLoops = 0;
        } else if (outIdx == AMEDIACODEC_INFO_OUTPUT_FORMAT_CHANGED) {
            AMediaFormat* fmt = AMediaCodec_getOutputFormat(codec_);
            if (fmt) {
                int32_t sr = sourceSampleRate_;
                if (AMediaFormat_getInt32(fmt, AMEDIAFORMAT_KEY_SAMPLE_RATE, &sr) && sr > 0) {
                    if (sr != sourceSampleRate_) {
                        sourceSampleRate_ = sr;
                        clearSourceBuffer();
                        resetResampler();
                    }
                }
                int32_t ch = channelCount_;
                if (AMediaFormat_getInt32(fmt, AMEDIAFORMAT_KEY_CHANNEL_COUNT, &ch) && ch > 0) {
                    channelCount_ = ch;
                }
                int32_t enc = pcmEncoding_;
                if (AMediaFormat_getInt32(fmt, "pcm-encoding", &enc)) {
                    pcmEncoding_ = enc;
                }
                AMediaFormat_delete(fmt);
            }
            emptyLoops = 0;
        } else if (outIdx == AMEDIACODEC_INFO_TRY_AGAIN_LATER) {
            if (++emptyLoops > 24) {
                break;
            }
        }
    }

    if (outputEof_ && srcAvailableFrames_ == 0) {
        reachedEof = true;
    }
    return totalProduced;
}

} // namespace pulsedsp_android
