#pragma once

#include <media/NdkMediaCodec.h>
#include <media/NdkMediaExtractor.h>
#include <array>
#include <cstddef>
#include <cstdint>
#include <memory>
#include <string>
#include <vector>

namespace pulsedsp_android {

class MediaCodecDecoder {
public:
    MediaCodecDecoder();
    ~MediaCodecDecoder();

    MediaCodecDecoder(const MediaCodecDecoder&) = delete;
    MediaCodecDecoder& operator=(const MediaCodecDecoder&) = delete;

    /// Takes ownership of `fd` and opens it with in-process dr_libs (FLAC/MP3/WAV)
    /// when possible, falling back to AMediaExtractor + AMediaCodec otherwise.
    bool openFd(int fd, int64_t offset, int64_t length, double targetSampleRate);
    void close();

    void setTargetSampleRate(double targetSampleRate);
    bool seekToSeconds(double seconds);

    /// Decodes up to `maxOutFrames` stereo Float32 frames at `targetSampleRate`.
    /// Sets `reachedEof` to true when all input & output frames are exhausted.
    size_t decodeChunk(float* outInterleavedStereo, size_t maxOutFrames, bool& reachedEof);

    bool isOpen() const { return dr_ != nullptr || codec_ != nullptr; }
    double sourceSampleRate() const { return static_cast<double>(sourceSampleRate_); }
    double durationSeconds() const { return durationSeconds_; }
    const std::string& mimeType() const { return mimeType_; }

private:
    struct DrStreamState;

    bool openDrFd(int fd, int64_t offset, int64_t length);
    void closeDr();
    size_t decodeDrChunk(float* outInterleavedStereo, size_t maxOutFrames, bool& reachedEof);
    void appendStereoFloatFrames(const float* data, size_t frameCount, int channels);
    void convertPcmToStereoFloat(const uint8_t* data, size_t byteCount);
    void clearSourceBuffer();
    void ensureSourceCapacity(size_t extraFrames);
    void resetResampler();
    static float hermite4(float xm1, float x0, float x1, float x2, float t);
    size_t resampleSourceBuffer(float* outInterleavedStereo, size_t maxOutFrames);

    int ownedFd_{-1};
    std::unique_ptr<DrStreamState> dr_;
    AMediaExtractor* extractor_{nullptr};
    AMediaCodec* codec_{nullptr};

    int32_t sourceSampleRate_{44100};
    int32_t channelCount_{2};
    int32_t pcmEncoding_{2}; // ENCODING_PCM_16BIT
    double targetSampleRate_{48000.0};
    double durationSeconds_{0.0};
    std::string mimeType_;

    bool inputEof_{false};
    bool outputEof_{false};

    // Pre-allocated circular decoded stereo float buffer at sourceSampleRate_
    std::vector<float> srcRing_;
    size_t srcRingCapacityFrames_{0};
    size_t srcReadIdx_{0};
    size_t srcWriteIdx_{0};
    size_t srcAvailableFrames_{0};

    // Stateful 4-point Hermite resampler history for sourceSampleRate_ -> targetSampleRate_
    std::array<float, 4 * 2> hist_{};
    bool hasHistory_{false};
    double fracPos_{0.0};
};

} // namespace pulsedsp_android
