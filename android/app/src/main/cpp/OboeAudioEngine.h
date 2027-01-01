#pragma once

#include "MediaCodecDecoder.h"
#include "PulseDSP/DSPPipeline.hpp"
#include <oboe/Oboe.h>

#include <atomic>
#include <condition_variable>
#include <cstdint>
#include <functional>
#include <memory>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

namespace pulsedsp_android {

class OboeAudioEngine : public oboe::AudioStreamDataCallback,
                        public oboe::AudioStreamErrorCallback {
public:
    using TrackFinishedCallback = std::function<void()>;
    using SeekCompletedCallback = std::function<void(double)>;
    using ErrorCallback = std::function<void(const std::string&)>;

    OboeAudioEngine(int32_t audioSessionId, bool useOpenSLES);
    ~OboeAudioEngine() override;

    OboeAudioEngine(const OboeAudioEngine&) = delete;
    OboeAudioEngine& operator=(const OboeAudioEngine&) = delete;

    void setTrackFinishedCallback(TrackFinishedCallback cb);
    void setSeekCompletedCallback(SeekCompletedCallback cb);
    void setErrorCallback(ErrorCallback cb);

    // Transport
    bool loadFd(int fd, int64_t offset, int64_t length, bool autoPlay, double initialPositionSec = 0.0);
    void play();
    void pause();
    void stop();
    void seekToSeconds(double seconds);

    // Power & Audio Backend
    void setBackgroundMode(bool isBackground);
    void setPowerSavingMode(bool enabled);
    void setDeepBufferInBackground(bool enabled);
    void setAudioBackend(bool useOpenSLES);
    void onAudioOutputRouteChanged();
    void setExternalEffectSessionState(bool active, double extraLatencyMs = 0.0);
    double refreshOutputLatency();

    // DSP Controls (thread-safe, lock-free)
    void setSpeed(float speed);
    void setReplayGainDb(float gainDb);
    void setFadeMultiplier(float multiplier);
    void setCompressorBypass(bool bypass);
    void setCompressorPreset(int presetIndex);
    void setCompressorParams(float thresholdDb, float ratio, float attackMs, float releaseMs, float mix);
    void setCompressorOutputGainDb(float gainDb);
    void setCompressorMakeupDb(float makeupDb);
    void setCompressorSidechainHpfHz(float hz);
    float getCompressorGainReductionDb() const;
    void setPeakMeterEnabled(bool enabled);
    float getOutputPeakDb() const;
    void setPostEqOutputGainDb(float gainDb);
    void setEQBypass(bool bypass);
    void setEQBandGain(size_t bandIndex, float gainDb);
    void setGlobalBypass(bool bypass);
    void setLimiterEnabled(bool enabled);
    void setStereoWidth(float width);
    void setBassMonoHz(float hz);
    void setBalanceDb(float db);
    void setCrossfeedLevel(float level);
    void setAutoGainMatch(bool enabled);

    // State & Diagnostics
    bool isPlaying() const;
    double currentPositionSeconds() const;
    double durationSeconds() const;
    double hardwareSampleRate() const;
    double sourceSampleRate() const;
    double actualBufferMs() const;
    double getOutputLatencyMs() const;
    int activeAudioApi() const; // 0 = AAudio, 1 = OpenSL ES

    // Oboe callbacks (STRICTLY REAL-TIME SAFE inside onAudioReady)
    oboe::DataCallbackResult onAudioReady(oboe::AudioStream* oboeStream,
                                          void* audioData,
                                          int32_t numFrames) override;
    void onErrorAfterClose(oboe::AudioStream* oboeStream, oboe::Result error) override;

private:
    struct DecoderCommand {
        enum class Type {
            None,
            LoadFd,
            Seek,
            ReconfigureSampleRate,
            ReconnectStream,
            ReconfigurePowerMode,
            Stop,
            Quit
        };
        Type type{Type::None};
        int fd{-1};
        int64_t offset{0};
        int64_t length{0};
        double seekSeconds{0.0};
        bool autoPlay{false};
    };

    bool openAndStartStreamIfNeeded();
    void closeStream();
    bool reopenStream();
    void quiesceAudioCallback();
    void updateOutputLatency(oboe::AudioStream* stream);
    void decoderThreadMain();
    bool refillRingBuffer(std::vector<float>& scratch, size_t targetFrames);

    pulsedsp::DSPPipeline pipeline_;
    MediaCodecDecoder decoder_;

    std::mutex streamMutex_;
    std::shared_ptr<oboe::AudioStream> stream_;
    int32_t sessionId_{0};
    std::atomic<bool> useOpenSLES_{false};
    std::atomic<bool> isBackground_{false};
    std::atomic<bool> powerSavingMode_{false};
    std::atomic<bool> deepBufferInBackground_{false};
    std::atomic<bool> streamOpenedDeepBuffer_{false};

    std::atomic<bool> isPlaying_{false};
    std::atomic<bool> audioReady_{false};
    std::atomic<bool> inAudioCallback_{false};
    std::atomic<bool> shuttingDown_{false};
    std::atomic<bool> streamNeedsReopen_{false};
    std::atomic<int64_t> lastStreamOpenMs_{0};
    std::atomic<float> playbackRate_{1.0f};
    std::atomic<double> hardwareSampleRate_{48000.0};
    std::atomic<double> sourceSampleRate_{44100.0};
    std::atomic<double> durationSeconds_{0.0};
    std::atomic<double> seekBaseSeconds_{0.0};
    std::atomic<double> consumedFramesAccum_{0.0};
    std::atomic<double> actualBufferMs_{23.0};
    std::atomic<double> smoothedLatencyMs_{0.0};
    std::atomic<double> cachedExternalEffectLatencyMs_{0.0};
    std::atomic<int> activeAudioApi_{0};
    std::atomic<bool> eofReached_{false};
    std::atomic<bool> trackFinishedDispatched_{false};
    std::atomic<float> fadeMultiplier_{1.0f};

    std::thread decoderThread_;
    std::mutex cmdMutex_;
    std::condition_variable cmdCV_;
    DecoderCommand pendingCmd_;
    bool hasPendingCmd_{false};

    std::mutex cbMutex_;
    TrackFinishedCallback onTrackFinished_;
    SeekCompletedCallback onSeekCompleted_;
    ErrorCallback onError_;
};

} // namespace pulsedsp_android
