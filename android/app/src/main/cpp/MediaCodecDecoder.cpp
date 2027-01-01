#include "MediaCodecDecoder.h"

// Declarations only — implementations are compiled once in FastLoudnessScanner.cpp via SharedLoudnessScanner.hpp.
#define DR_MP3_NO_STDIO
#define DR_FLAC_NO_STDIO
#define DR_FLAC_NO_OGG
#define DR_WAV_NO_STDIO
#include "dr_mp3.h"
#include "dr_flac.h"
#include "dr_wav.h"

#include <algorithm>
#include <cerrno>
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
constexpr int64_t kDequeueWaitUs = 2000;
constexpr size_t kDrDecodeFrames = 4096;

enum class DrCodecType {
    None,
    Flac,
    Mp3,
    Wav
};

struct FdSliceReader {
    int fd{-1};
    int64_t baseOffset{0};
    int64_t length{0};
    int64_t cursor{0};

    size_t read(void* out, size_t bytesToRead) noexcept {
        if (fd < 0 || !out || bytesToRead == 0) return 0;
        const int64_t remaining = (length > 0) ? (length - cursor) : 0;
        if (remaining <= 0) return 0;
        const size_t want = static_cast<size_t>(std::min<int64_t>(static_cast<int64_t>(bytesToRead), remaining));
        auto* dst = static_cast<uint8_t*>(out);
        size_t total = 0;
        while (total < want) {
            const ssize_t got = ::pread(fd, dst + total, want - total,
                                        static_cast<off_t>(baseOffset + cursor + static_cast<int64_t>(total)));
            if (got > 0) {
                total += static_cast<size_t>(got);
            } else if (got < 0 && errno == EINTR) {
                continue;
            } else {
                break;
            }
        }
        cursor += static_cast<int64_t>(total);
        return total;
    }

    bool seek(int64_t offset, int origin) noexcept {
        if (fd < 0) return false;
        int64_t target = 0;
        if (origin == SEEK_SET) {
            target = offset;
        } else if (origin == SEEK_CUR) {
            target = cursor + offset;
        } else if (origin == SEEK_END) {
            target = length + offset;
        } else {
            return false;
        }
        if (target < 0 || target > length) return false;
        cursor = target;
        return true;
    }

    static size_t onRead(void* pUserData, void* pBufferOut, size_t bytesToRead) noexcept {
        return static_cast<FdSliceReader*>(pUserData)->read(pBufferOut, bytesToRead);
    }

    static drmp3_bool32 onSeekMp3(void* pUserData, int offset, drmp3_seek_origin origin) noexcept {
        const int whence = (origin == DRMP3_SEEK_CUR) ? SEEK_CUR : (origin == DRMP3_SEEK_END ? SEEK_END : SEEK_SET);
        return static_cast<FdSliceReader*>(pUserData)->seek(static_cast<int64_t>(offset), whence) ? DRMP3_TRUE : DRMP3_FALSE;
    }

    static drmp3_bool32 onTellMp3(void* pUserData, drmp3_int64* pCursor) noexcept {
        if (!pCursor) return DRMP3_FALSE;
        *pCursor = static_cast<drmp3_int64>(static_cast<FdSliceReader*>(pUserData)->cursor);
        return DRMP3_TRUE;
    }

    static drflac_bool32 onSeekFlac(void* pUserData, int offset, drflac_seek_origin origin) noexcept {
        const int whence = (origin == DRFLAC_SEEK_CUR) ? SEEK_CUR : (origin == DRFLAC_SEEK_END ? SEEK_END : SEEK_SET);
        return static_cast<FdSliceReader*>(pUserData)->seek(static_cast<int64_t>(offset), whence) ? DRFLAC_TRUE : DRFLAC_FALSE;
    }

    static drflac_bool32 onTellFlac(void* pUserData, drflac_int64* pCursor) noexcept {
        if (!pCursor) return DRFLAC_FALSE;
        *pCursor = static_cast<drflac_int64>(static_cast<FdSliceReader*>(pUserData)->cursor);
        return DRFLAC_TRUE;
    }

    static drwav_bool32 onSeekWav(void* pUserData, int offset, drwav_seek_origin origin) noexcept {
        const int whence = (origin == DRWAV_SEEK_CUR) ? SEEK_CUR : (origin == DRWAV_SEEK_END ? SEEK_END : SEEK_SET);
        return static_cast<FdSliceReader*>(pUserData)->seek(static_cast<int64_t>(offset), whence) ? DRWAV_TRUE : DRWAV_FALSE;
    }

    static drwav_bool32 onTellWav(void* pUserData, drwav_int64* pCursor) noexcept {
        if (!pCursor) return DRWAV_FALSE;
        *pCursor = static_cast<drwav_int64>(static_cast<FdSliceReader*>(pUserData)->cursor);
        return DRWAV_TRUE;
    }
};

} // namespace

struct MediaCodecDecoder::DrStreamState {
    DrCodecType type{DrCodecType::None};
    FdSliceReader reader{};
    drflac* flac{nullptr};
    drmp3 mp3{};
    bool mp3Initialized{false};
    drwav wav{};
    bool wavInitialized{false};
    std::vector<float> decodeBuf;

    ~DrStreamState() {
        if (flac) {
            drflac_close(flac);
            flac = nullptr;
        }
        if (mp3Initialized) {
            drmp3_uninit(&mp3);
            mp3Initialized = false;
        }
        if (wavInitialized) {
            drwav_uninit(&wav);
            wavInitialized = false;
        }
    }
};

MediaCodecDecoder::MediaCodecDecoder() = default;

MediaCodecDecoder::~MediaCodecDecoder() {
    close();
}

void MediaCodecDecoder::closeDr() {
    dr_.reset();
}

void MediaCodecDecoder::close() {
    closeDr();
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

bool MediaCodecDecoder::openDrFd(int fd, int64_t offset, int64_t actualLength) {
    if (fd < 0 || actualLength <= 0) return false;

    uint8_t header[12]{};
    const ssize_t n = ::pread(fd, header, sizeof(header), static_cast<off_t>(offset));
    if (n < 4) return false;

    const bool looksFlac = (header[0] == 'f' && header[1] == 'L' && header[2] == 'a' && header[3] == 'C');
    const bool looksWav = (n >= 12 &&
                           std::memcmp(header, "RIFF", 4) == 0 &&
                           std::memcmp(header + 8, "WAVE", 4) == 0);
    const bool looksMp3 = (header[0] == 'I' && header[1] == 'D' && header[2] == '3') ||
                          (header[0] == 0xFF && (header[1] & 0xE0) == 0xE0 && (header[1] & 0x06) != 0x00);
    if (!looksFlac && !looksWav && !looksMp3) {
        return false;
    }

    auto state = std::make_unique<DrStreamState>();
    state->reader.fd = fd;
    state->reader.baseOffset = offset;
    state->reader.length = actualLength;
    state->reader.cursor = 0;

    if (looksFlac) {
        state->flac = drflac_open(FdSliceReader::onRead,
                                  FdSliceReader::onSeekFlac,
                                  FdSliceReader::onTellFlac,
                                  &state->reader,
                                  nullptr);
        if (!state->flac || state->flac->channels == 0 || state->flac->sampleRate == 0) {
            return false;
        }
        state->type = DrCodecType::Flac;
        sourceSampleRate_ = static_cast<int32_t>(state->flac->sampleRate);
        channelCount_ = static_cast<int32_t>(state->flac->channels);
        durationSeconds_ = state->flac->totalPCMFrameCount > 0
            ? static_cast<double>(state->flac->totalPCMFrameCount) / static_cast<double>(state->flac->sampleRate)
            : 0.0;
        mimeType_ = "audio/flac";
    } else if (looksWav) {
        if (!drwav_init(&state->wav,
                        FdSliceReader::onRead,
                        FdSliceReader::onSeekWav,
                        FdSliceReader::onTellWav,
                        &state->reader,
                        nullptr) ||
            state->wav.channels == 0 || state->wav.sampleRate == 0) {
            return false;
        }
        state->wavInitialized = true;
        state->type = DrCodecType::Wav;
        sourceSampleRate_ = static_cast<int32_t>(state->wav.sampleRate);
        channelCount_ = static_cast<int32_t>(state->wav.channels);
        durationSeconds_ = state->wav.totalPCMFrameCount > 0
            ? static_cast<double>(state->wav.totalPCMFrameCount) / static_cast<double>(state->wav.sampleRate)
            : 0.0;
        mimeType_ = "audio/wav";
    } else {
        if (!drmp3_init(&state->mp3,
                        FdSliceReader::onRead,
                        FdSliceReader::onSeekMp3,
                        FdSliceReader::onTellMp3,
                        nullptr,
                        &state->reader,
                        nullptr) ||
            state->mp3.channels == 0 || state->mp3.sampleRate == 0) {
            return false;
        }
        state->mp3Initialized = true;
        state->type = DrCodecType::Mp3;
        sourceSampleRate_ = static_cast<int32_t>(state->mp3.sampleRate);
        channelCount_ = static_cast<int32_t>(state->mp3.channels);
        if (actualLength <= 64LL * 1024LL * 1024LL) {
            const drmp3_uint64 totalFrames = drmp3_get_pcm_frame_count(&state->mp3);
            drmp3_seek_to_pcm_frame(&state->mp3, 0);
            durationSeconds_ = totalFrames > 0
                ? static_cast<double>(totalFrames) / static_cast<double>(state->mp3.sampleRate)
                : 0.0;
        } else {
            durationSeconds_ = 0.0;
        }
        mimeType_ = "audio/mpeg";
    }

    state->decodeBuf.resize(kDrDecodeFrames * static_cast<size_t>(channelCount_));
    dr_ = std::move(state);
    inputEof_ = false;
    outputEof_ = false;
    clearSourceBuffer();
    resetResampler();
    return true;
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

    // Fast path: in-process dr_libs decoder for FLAC/MP3/WAV (zero Binder IPC, no media.swcodec wakeup).
    if (actualLength > 0 && actualLength < 0x7ffffffffffffffLL && openDrFd(ownedFd_, offset, actualLength)) {
        return true;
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
    if (!isOpen()) {
        return false;
    }
    const double clamped = std::max(0.0, durationSeconds_ > 0.0 ? std::min(seconds, durationSeconds_) : seconds);
    if (dr_) {
        const uint64_t targetFrame = static_cast<uint64_t>(clamped * static_cast<double>(sourceSampleRate_));
        bool ok = false;
        switch (dr_->type) {
            case DrCodecType::Flac:
                ok = drflac_seek_to_pcm_frame(dr_->flac, targetFrame) != DRFLAC_FALSE;
                break;
            case DrCodecType::Mp3:
                ok = drmp3_seek_to_pcm_frame(&dr_->mp3, targetFrame) != DRMP3_FALSE;
                break;
            case DrCodecType::Wav:
                ok = drwav_seek_to_pcm_frame(&dr_->wav, targetFrame) != DRWAV_FALSE;
                break;
            default:
                break;
        }
        clearSourceBuffer();
        resetResampler();
        inputEof_ = false;
        outputEof_ = false;
        return ok;
    }
    if (!extractor_ || !codec_) {
        return false;
    }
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

void MediaCodecDecoder::appendStereoFloatFrames(const float* data, size_t frameCount, int channels) {
    if (!data || frameCount == 0 || channels <= 0) return;
    ensureSourceCapacity(frameCount);

    const size_t cap = srcRingCapacityFrames_;
    size_t writeIdx = srcWriteIdx_;
    float* ring = srcRing_.data();

    if (channels == 2) {
        const size_t firstFrames = std::min(frameCount, cap - writeIdx);
        std::memcpy(ring + writeIdx * 2, data, firstFrames * 2 * sizeof(float));
        const size_t secondFrames = frameCount - firstFrames;
        if (secondFrames > 0) {
            std::memcpy(ring, data + firstFrames * 2, secondFrames * 2 * sizeof(float));
        }
        writeIdx += frameCount;
        if (writeIdx >= cap) writeIdx -= cap;
    } else if (channels == 1) {
        for (size_t f = 0; f < frameCount; ++f) {
            const float mono = data[f];
            ring[writeIdx * 2] = mono;
            ring[writeIdx * 2 + 1] = mono;
            if (++writeIdx == cap) writeIdx = 0;
        }
    } else {
        constexpr float kInvSqrt2 = 0.70710678f;
        const size_t ch = static_cast<size_t>(channels);
        if (channels >= 6) {
            for (size_t f = 0; f < frameCount; ++f) {
                const float* p = data + f * ch;
                ring[writeIdx * 2] = (p[0] + kInvSqrt2 * (p[2] + p[4])) * 0.5f;
                ring[writeIdx * 2 + 1] = (p[1] + kInvSqrt2 * (p[2] + p[5])) * 0.5f;
                if (++writeIdx == cap) writeIdx = 0;
            }
        } else {
            for (size_t f = 0; f < frameCount; ++f) {
                const float* p = data + f * ch;
                ring[writeIdx * 2] = (p[0] + kInvSqrt2 * p[2]) * kInvSqrt2;
                ring[writeIdx * 2 + 1] = (p[1] + kInvSqrt2 * p[2]) * kInvSqrt2;
                if (++writeIdx == cap) writeIdx = 0;
            }
        }
    }

    srcWriteIdx_ = writeIdx;
    srcAvailableFrames_ += frameCount;
}

size_t MediaCodecDecoder::decodeDrChunk(float* outInterleavedStereo, size_t maxOutFrames, bool& reachedEof) {
    reachedEof = false;
    if (!dr_ || !outInterleavedStereo || maxOutFrames == 0) {
        reachedEof = true;
        return 0;
    }

    size_t totalProduced = 0;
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

        uint64_t decoded = 0;
        switch (dr_->type) {
            case DrCodecType::Flac:
                decoded = drflac_read_pcm_frames_f32(dr_->flac, kDrDecodeFrames, dr_->decodeBuf.data());
                break;
            case DrCodecType::Mp3:
                decoded = drmp3_read_pcm_frames_f32(&dr_->mp3, kDrDecodeFrames, dr_->decodeBuf.data());
                break;
            case DrCodecType::Wav:
                decoded = drwav_read_pcm_frames_f32(&dr_->wav, kDrDecodeFrames, dr_->decodeBuf.data());
                break;
            default:
                break;
        }

        if (decoded == 0) {
            outputEof_ = true;
            inputEof_ = true;
            if (srcAvailableFrames_ == 0) {
                reachedEof = true;
                break;
            }
            continue;
        }

        appendStereoFloatFrames(dr_->decodeBuf.data(), static_cast<size_t>(decoded), channelCount_);
    }

    if (outputEof_ && srcAvailableFrames_ == 0) {
        reachedEof = true;
    }
    return totalProduced;
}

size_t MediaCodecDecoder::decodeChunk(float* outInterleavedStereo, size_t maxOutFrames, bool& reachedEof) {
    if (dr_) {
        return decodeDrChunk(outInterleavedStereo, maxOutFrames, reachedEof);
    }
    reachedEof = false;
    if (!codec_ || !extractor_ || !outInterleavedStereo || maxOutFrames == 0) {
        reachedEof = true;
        return 0;
    }

    size_t totalProduced = 0;
    int emptyLoops = 0;
    bool fatalCodecError = false;

    while (totalProduced < maxOutFrames && !fatalCodecError) {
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

        // Batch-feed all immediately available input buffers with zero blocking timeout.
        bool fedInput = false;
        while (!inputEof_) {
            const ssize_t inIdx = AMediaCodec_dequeueInputBuffer(codec_, 0);
            if (inIdx < 0) break;
            fedInput = true;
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

        // Batch-drain all ready output buffers; only block briefly when neither side made progress.
        bool gotOutput = false;
        const int64_t firstOutTimeoutUs = fedInput ? 0 : kDequeueWaitUs;
        for (int drainPass = 0; !outputEof_ && drainPass < 16; ++drainPass) {
            AMediaCodecBufferInfo info{};
            const int64_t outTimeoutUs = (drainPass == 0) ? firstOutTimeoutUs : 0;
            const ssize_t outIdx = AMediaCodec_dequeueOutputBuffer(codec_, &info, outTimeoutUs);
            if (outIdx >= 0) {
                gotOutput = true;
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
                gotOutput = true;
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
                break;
            } else {
                // Unexpected MediaCodec error status: avoid tight spinning in decodeChunk.
                if (++emptyLoops > 24) {
                    fatalCodecError = true;
                }
                break;
            }
        }

        if (!fedInput && !gotOutput && !fatalCodecError) {
            if (++emptyLoops > 24) {
                break;
            }
        } else if (fedInput || gotOutput) {
            emptyLoops = 0;
        }
    }

    if (outputEof_ && srcAvailableFrames_ == 0) {
        reachedEof = true;
    }
    return totalProduced;
}

} // namespace pulsedsp_android
