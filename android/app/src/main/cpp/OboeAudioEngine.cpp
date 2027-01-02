#include "OboeAudioEngine.h"
#include "PulseDSP/DenormalGuard.hpp"
#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstring>
#include <sys/resource.h>
#include <unistd.h>

namespace pulsedsp_android {

namespace {
constexpr size_t kDecodeChunkFrames = 8192;
constexpr size_t kInitialPreloadFrames = 16384; // ~0.34 s @ 48 kHz for fast start
constexpr size_t kLowWatermarkFrames = 96000;   // ~2.0 s @ 48 kHz
constexpr size_t kHighWatermarkFrames = 192000; // ~4.0 s @ 48 kHz
// Power Saving: refill less often, in bigger bursts (fewer decoder wakeups). Wake frequency depends on
// the window (high - low), not on absolute levels: normal = 2 s on both platforms, power save = 3 s
// (96000 -> 240000). Frames are ring-buffer (pre-resampler) frames, drained at hwRate * playbackRate, so
// the time values shrink at higher sample rates / faster playback. Only used by the
// steady-state refill loop; load/seek still start from kInitialPreloadFrames / kHighWatermarkFrames.
constexpr size_t kPowerSaveLowWatermarkFrames = 96000;   // ~2.0 s @ 48 kHz
constexpr size_t kPowerSaveHighWatermarkFrames = 240000; // ~5.0 s @ 48 kHz
// refill loop overshoots target by at most one decode chunk; keep >= 0.25 s margin below capacity.
static_assert(kPowerSaveHighWatermarkFrames + kDecodeChunkFrames + 12000 <= pulsedsp::RingBuffer::kCapacityFrames,
              "power-save high watermark must stay below ring buffer capacity");
static_assert(kPowerSaveLowWatermarkFrames < kPowerSaveHighWatermarkFrames, "low < high");

int32_t computeTargetBufferFrames(oboe::AudioStream* stream, double hwSr, bool isBackground, bool powerSavingMode) {
    const int32_t capacity = std::max(1, stream->getBufferCapacityInFrames());
    const int32_t burst = std::max(128, stream->getFramesPerBurst());
    const int32_t minFrames = std::min(capacity, burst * 2);
    const double targetSec = isBackground
        ? (powerSavingMode ? 0.250 : 0.150)
        : (powerSavingMode ? 0.085 : 0.046);
    const int32_t desired = static_cast<int32_t>(std::round(hwSr * targetSec));
    // Align buffer size to a whole multiple of framesPerBurst for stable callback cadence.
    const int32_t aligned = std::max(burst, ((desired + burst / 2) / burst) * burst);
    return std::clamp(aligned, minFrames, capacity);
}

int64_t steadyNowMs() {
    return std::chrono::duration_cast<std::chrono::milliseconds>(
        std::chrono::steady_clock::now().time_since_epoch()).count();
}
} // namespace

OboeAudioEngine::OboeAudioEngine(int32_t audioSessionId, bool useOpenSLES)
    : sessionId_(audioSessionId), useOpenSLES_(useOpenSLES) {
    pipeline_.setSampleRate(48000.0);
    openAndStartStreamIfNeeded();
    decoderThread_ = std::thread(&OboeAudioEngine::decoderThreadMain, this);
}

OboeAudioEngine::~OboeAudioEngine() {
    shuttingDown_.store(true, std::memory_order_release);
    isPlaying_.store(false, std::memory_order_release);
    audioReady_.store(false, std::memory_order_release);

    {
        std::lock_guard<std::mutex> lock(cmdMutex_);
        if (pendingCmd_.type == DecoderCommand::Type::LoadFd && pendingCmd_.fd >= 0) {
            ::close(pendingCmd_.fd);
            pendingCmd_.fd = -1;
        }
        pendingCmd_ = DecoderCommand{};
        pendingCmd_.type = DecoderCommand::Type::Quit;
        hasPendingCmd_ = true;
    }
    cmdCV_.notify_all();

    if (decoderThread_.joinable()) {
        decoderThread_.join();
    }

    closeStream();
}

void OboeAudioEngine::setTrackFinishedCallback(TrackFinishedCallback cb) {
    std::lock_guard<std::mutex> lock(cbMutex_);
    onTrackFinished_ = std::move(cb);
}

void OboeAudioEngine::setSeekCompletedCallback(SeekCompletedCallback cb) {
    std::lock_guard<std::mutex> lock(cbMutex_);
    onSeekCompleted_ = std::move(cb);
}

void OboeAudioEngine::setErrorCallback(ErrorCallback cb) {
    std::lock_guard<std::mutex> lock(cbMutex_);
    onError_ = std::move(cb);
}

void OboeAudioEngine::updateOutputLatency(oboe::AudioStream* stream) {
    if (!stream || stream->getState() != oboe::StreamState::Started) {
        return;
    }

    const auto latRes = stream->calculateLatencyMillis();
    if (!latRes) {
        // On error (e.g. OpenSL ES unsupported), preserve the last valid cached latency.
        return;
    }

    const double raw = latRes.value();
    if (!std::isfinite(raw) || raw < 0.0 || raw > 1500.0) {
        return;
    }

    const double prev = smoothedLatencyMs_.load(std::memory_order_relaxed);
    double next = raw;
    if (prev > 0.0 && std::fabs(raw - prev) <= 80.0) {
        next = prev * 0.8 + raw * 0.2;
    }
    smoothedLatencyMs_.store(next, std::memory_order_relaxed);
}

double OboeAudioEngine::refreshOutputLatency() {
    std::lock_guard<std::mutex> lock(streamMutex_);
    updateOutputLatency(stream_.get());
    return getOutputLatencyMs();
}

void OboeAudioEngine::setExternalEffectSessionState(bool active, double extraLatencyMs) {
    const double sanitized = active && std::isfinite(extraLatencyMs)
        ? std::clamp(extraLatencyMs, 0.0, 1500.0)
        : 0.0;
    cachedExternalEffectLatencyMs_.store(sanitized, std::memory_order_relaxed);
    refreshOutputLatency();
}

bool OboeAudioEngine::openAndStartStreamIfNeeded() {
    std::shared_ptr<oboe::AudioStream> staleStream;
    {
        std::lock_guard<std::mutex> lock(streamMutex_);
        if (stream_) {
            const oboe::StreamState state = stream_->getState();
            const bool isHealthy =
                (state == oboe::StreamState::Open ||
                 state == oboe::StreamState::Starting ||
                 state == oboe::StreamState::Started ||
                 state == oboe::StreamState::Pausing ||
                 state == oboe::StreamState::Paused);
            if (isHealthy && !streamNeedsReopen_.load(std::memory_order_acquire)) {
                if (isPlaying_.load(std::memory_order_relaxed)) {
                    oboe::StreamState curState = state;
                    if (curState == oboe::StreamState::Pausing) {
                        oboe::StreamState nextState = curState;
                        stream_->waitForStateChange(oboe::StreamState::Pausing, &nextState, 50 * oboe::kNanosPerMillisecond);
                        curState = stream_->getState();
                    }
                    if (curState == oboe::StreamState::Started ||
                        curState == oboe::StreamState::Starting) {
                        updateOutputLatency(stream_.get());
                        return true;
                    }
                    if (curState == oboe::StreamState::Paused ||
                        curState == oboe::StreamState::Open ||
                        curState == oboe::StreamState::Stopped ||
                        curState == oboe::StreamState::Flushed) {
                        if (stream_->requestStart() == oboe::Result::OK) {
                            updateOutputLatency(stream_.get());
                            return true;
                        }
                    }
                } else {
                    return true;
                }
            }
            staleStream = std::move(stream_);
        }
    }
    if (staleStream) {
        staleStream->requestStop();
        staleStream->close();
        staleStream.reset();
    }

    std::lock_guard<std::mutex> lock(streamMutex_);
    if (stream_) {
        return true;
    }

    oboe::AudioStreamBuilder builder;
    builder.setDirection(oboe::Direction::Output)
           ->setFormat(oboe::AudioFormat::Float)
           ->setChannelCount(oboe::ChannelCount::Stereo)
           ->setSharingMode(oboe::SharingMode::Shared) // Critical for AudioFlinger / JamesDSP / ViPER / Dolby
           ->setUsage(oboe::Usage::Media)
           ->setContentType(oboe::ContentType::Music)
           ->setDataCallback(this)
           ->setErrorCallback(this);

    if (sessionId_ > 0) {
        builder.setSessionId(static_cast<oboe::SessionId>(sessionId_));
    }

    builder.setAudioApi(useOpenSLES_.load(std::memory_order_relaxed)
                            ? oboe::AudioApi::OpenSLES
                            : oboe::AudioApi::Unspecified);

    const bool bg = isBackground_.load(std::memory_order_relaxed);
    const bool useDeepBuffer = deepBufferInBackground_.load(std::memory_order_relaxed) &&
                               powerSavingMode_.load(std::memory_order_relaxed) &&
                               !useOpenSLES_.load(std::memory_order_relaxed);
    // Default is PerformanceMode::None so AudioFlinger supports dynamic buffer resizing
    // without reopening the stream. Deep buffer (PowerSaving) is opt-in and kept for the
    // whole session when enabled so screen off/on and foreground transitions never glitch.
    builder.setPerformanceMode(useDeepBuffer ? oboe::PerformanceMode::PowerSaving
                                             : oboe::PerformanceMode::None);
    builder.setBufferCapacityInFrames(16384);

    oboe::Result result = builder.openStream(stream_);
    if (result != oboe::Result::OK || !stream_) {
        // Fallback to Unspecified if OpenSL ES failed on a specific device
        builder.setAudioApi(oboe::AudioApi::Unspecified);
        result = builder.openStream(stream_);
        if (result != oboe::Result::OK || !stream_) {
            stream_.reset();
            return false;
        }
    }

    const double hwSr = stream_->getSampleRate() > 8000 ? static_cast<double>(stream_->getSampleRate()) : 48000.0;
    const int32_t targetFrames = computeTargetBufferFrames(stream_.get(), hwSr, bg, powerSavingMode_.load(std::memory_order_relaxed));
    stream_->setBufferSizeInFrames(targetFrames);

    hardwareSampleRate_.store(hwSr, std::memory_order_relaxed);
    quiesceAudioCallback();
    pipeline_.setSampleRate(hwSr);

    const int32_t bufFrames = stream_->getBufferSizeInFrames();
    actualBufferMs_.store((static_cast<double>(bufFrames) / hwSr) * 1000.0, std::memory_order_relaxed);
    activeAudioApi_.store(stream_->getAudioApi() == oboe::AudioApi::OpenSLES ? 1 : 0, std::memory_order_relaxed);

    streamNeedsReopen_.store(false, std::memory_order_release);
    streamOpenedDeepBuffer_.store(useDeepBuffer, std::memory_order_relaxed);
    lastStreamOpenMs_.store(steadyNowMs(), std::memory_order_relaxed);

    if (isPlaying_.load(std::memory_order_relaxed)) {
        const oboe::Result startRes = stream_->requestStart();
        if (startRes != oboe::Result::OK) {
            auto failed = std::move(stream_);
            failed->close();
            return false;
        }
        updateOutputLatency(stream_.get());
    }
    return true;
}

void OboeAudioEngine::closeStream() {
    std::shared_ptr<oboe::AudioStream> oldStream;
    {
        std::lock_guard<std::mutex> lock(streamMutex_);
        oldStream = std::move(stream_);
    }
    if (oldStream) {
        oldStream->requestStop();
        oldStream->close();
    }
}

bool OboeAudioEngine::reopenStream() {
    streamNeedsReopen_.store(false, std::memory_order_release);
    closeStream();
    for (int attempt = 0; attempt < 5; ++attempt) {
        if (shuttingDown_.load(std::memory_order_acquire)) {
            return false;
        }
        if (openAndStartStreamIfNeeded()) {
            return true;
        }
        std::this_thread::sleep_for(std::chrono::milliseconds(80 * (attempt + 1)));
    }
    return false;
}

void OboeAudioEngine::quiesceAudioCallback() {
    audioReady_.store(false, std::memory_order_seq_cst);
    while (inAudioCallback_.load(std::memory_order_acquire)) {
        std::this_thread::yield();
    }
}

void OboeAudioEngine::onErrorAfterClose(oboe::AudioStream* /*oboeStream*/, oboe::Result error) {
    if (shuttingDown_.load(std::memory_order_acquire) || error == oboe::Result::OK) {
        return;
    }
    streamNeedsReopen_.store(true, std::memory_order_release);
    const double resumePos = currentPositionSeconds();
    {
        std::lock_guard<std::mutex> lock(cmdMutex_);
        if (pendingCmd_.type == DecoderCommand::Type::None ||
            pendingCmd_.type == DecoderCommand::Type::ReconnectStream) {
            pendingCmd_ = DecoderCommand{};
            pendingCmd_.type = DecoderCommand::Type::ReconnectStream;
            pendingCmd_.seekSeconds = resumePos;
            hasPendingCmd_ = true;
        }
    }
    cmdCV_.notify_one();
}

void OboeAudioEngine::onAudioOutputRouteChanged() {
    if (shuttingDown_.load(std::memory_order_acquire)) {
        return;
    }
    bool healthy = false;
    {
        std::lock_guard<std::mutex> lock(streamMutex_);
        if (stream_) {
            const oboe::StreamState st = stream_->getState();
            healthy = (st == oboe::StreamState::Started ||
                       st == oboe::StreamState::Starting ||
                       st == oboe::StreamState::Paused ||
                       st == oboe::StreamState::Open);
        }
    }
    const int64_t ageMs = steadyNowMs() - lastStreamOpenMs_.load(std::memory_order_relaxed);
    if (healthy &&
        !streamNeedsReopen_.load(std::memory_order_acquire) &&
        !useOpenSLES_.load(std::memory_order_relaxed) &&
        ageMs < 350) {
        return;
    }

    streamNeedsReopen_.store(true, std::memory_order_release);
    const double resumePos = currentPositionSeconds();
    {
        std::lock_guard<std::mutex> lock(cmdMutex_);
        if (pendingCmd_.type == DecoderCommand::Type::None ||
            pendingCmd_.type == DecoderCommand::Type::ReconnectStream) {
            pendingCmd_ = DecoderCommand{};
            pendingCmd_.type = DecoderCommand::Type::ReconnectStream;
            pendingCmd_.seekSeconds = resumePos;
            hasPendingCmd_ = true;
        }
    }
    cmdCV_.notify_one();
}

// STRICTLY REAL-TIME SAFE: no new/malloc, no mutex, no JNI, no logging, no disk I/O.
oboe::DataCallbackResult OboeAudioEngine::onAudioReady(oboe::AudioStream* /*oboeStream*/,
                                                       void* audioData,
                                                       int32_t numFrames) {
    float* out = static_cast<float*>(audioData);
    if (!out || numFrames <= 0) {
        return oboe::DataCallbackResult::Continue;
    }

    struct CallbackGuard {
        std::atomic<bool>& flag;
        explicit CallbackGuard(std::atomic<bool>& f) noexcept : flag(f) {
            flag.store(true, std::memory_order_seq_cst);
        }
        ~CallbackGuard() {
            flag.store(false, std::memory_order_release);
        }
    } guard(inAudioCallback_);
    pulsedsp::ScopedNoDenormals noDenormals;

    const size_t frames = static_cast<size_t>(numFrames);

    if (!isPlaying_.load(std::memory_order_seq_cst) ||
        !audioReady_.load(std::memory_order_seq_cst)) {
        std::memset(out, 0, frames * 2 * sizeof(float));
        return oboe::DataCallbackResult::Continue;
    }

    double consumedSourceFrames = 0.0;
    const size_t produced = pipeline_.processFull(out, frames, consumedSourceFrames);

    const float fadeMul = fadeMultiplier_.load(std::memory_order_relaxed);
    if (fadeMul != 1.0f && produced > 0) {
        for (size_t i = 0; i < produced * 2; ++i) {
            out[i] *= fadeMul;
        }
    }

    if (consumedSourceFrames > 0.0) {
        const double prev = consumedFramesAccum_.load(std::memory_order_relaxed);
        consumedFramesAccum_.store(prev + consumedSourceFrames, std::memory_order_relaxed);
    }

    if (produced < frames) {
        std::memset(out + produced * 2, 0, (frames - produced) * 2 * sizeof(float));
    }

    return oboe::DataCallbackResult::Continue;
}

void OboeAudioEngine::decoderThreadMain() {
    // Default nice (0) on purpose: a negative nice makes the scheduler favor big cores for this
    // thread, which costs power. The ring buffer holds 2-4 s of audio, so the decoder tolerates
    // normal scheduling latency; the realtime audio callback thread is managed by Oboe/AAudio.
    ::setpriority(PRIO_PROCESS, 0, 0);
    const auto lowWatermark = [this]() {
        return powerSavingMode_.load(std::memory_order_relaxed) ? kPowerSaveLowWatermarkFrames : kLowWatermarkFrames;
    };
    const auto highWatermark = [this]() {
        return powerSavingMode_.load(std::memory_order_relaxed) ? kPowerSaveHighWatermarkFrames : kHighWatermarkFrames;
    };
    std::vector<float> decodeScratch(kDecodeChunkFrames * 2, 0.0f);
    int consecutiveDecodeStalls = 0;

    while (true) {
        DecoderCommand cmd;
        bool gotCmd = false;

        {
            std::unique_lock<std::mutex> lock(cmdMutex_);
            if (hasPendingCmd_) {
                cmd = pendingCmd_;
                pendingCmd_ = DecoderCommand{};
                hasPendingCmd_ = false;
                gotCmd = true;
            } else {
                const bool eofReached = eofReached_.load(std::memory_order_relaxed);
                const bool eofAndDispatched = eofReached && trackFinishedDispatched_.load(std::memory_order_relaxed);
                const bool isPlaying = isPlaying_.load(std::memory_order_relaxed);
                const size_t avail = pipeline_.ringBuffer().availableRead();
                const bool needMore = decoder_.isOpen() &&
                                      !eofReached &&
                                      (avail < lowWatermark());
                if (!needMore) {
                    if (!isPlaying || !decoder_.isOpen() || eofAndDispatched) {
                        cmdCV_.wait(lock, [this]() {
                            const bool eofDone = eofReached_.load(std::memory_order_relaxed) &&
                                                 trackFinishedDispatched_.load(std::memory_order_relaxed);
                            return hasPendingCmd_ ||
                                   (isPlaying_.load(std::memory_order_relaxed) && decoder_.isOpen() && !eofDone);
                        });
                    } else if (eofReached) {
                        const double hwSr = std::max(8000.0, hardwareSampleRate_.load(std::memory_order_relaxed));
                        const double rate = std::max(0.5, static_cast<double>(playbackRate_.load(std::memory_order_relaxed)));
                        const size_t drainFrames = avail > 256 ? (avail - 256) : 0;
                        const int64_t waitMs = std::clamp<int64_t>(
                            static_cast<int64_t>((drainFrames / (hwSr * rate)) * 1000.0),
                            int64_t{40}, int64_t{1000});
                        cmdCV_.wait_for(lock, std::chrono::milliseconds(waitMs), [this]() {
                            return hasPendingCmd_ || !isPlaying_.load(std::memory_order_relaxed);
                        });
                    } else {
                        const double hwSr = std::max(8000.0, hardwareSampleRate_.load(std::memory_order_relaxed));
                        const double rate = std::max(0.5, static_cast<double>(playbackRate_.load(std::memory_order_relaxed)));
                        const size_t headroom = avail > lowWatermark() ? (avail - lowWatermark()) : 0;
                        const int64_t maxWaitMs = powerSavingMode_.load(std::memory_order_relaxed)
                            ? int64_t{3500}
                            : int64_t{2000};
                        const int64_t waitMs = std::clamp<int64_t>(
                            static_cast<int64_t>((headroom / (hwSr * rate)) * 1000.0),
                            int64_t{150}, maxWaitMs);
                        cmdCV_.wait_for(lock, std::chrono::milliseconds(waitMs), [this]() {
                            return hasPendingCmd_ || !isPlaying_.load(std::memory_order_relaxed);
                        });
                    }
                    if (hasPendingCmd_) {
                        cmd = pendingCmd_;
                        pendingCmd_ = DecoderCommand{};
                        hasPendingCmd_ = false;
                        gotCmd = true;
                    }
                }
            }
        }

        if (gotCmd) {
            if (cmd.type == DecoderCommand::Type::Quit) {
                decoder_.close();
                break;
            } else if (cmd.type == DecoderCommand::Type::Stop) {
                quiesceAudioCallback();
                isPlaying_.store(false, std::memory_order_release);
                decoder_.close();
                pipeline_.ringBuffer().clear();
                pipeline_.resetDSPState();
                consumedFramesAccum_.store(0.0, std::memory_order_relaxed);
                seekBaseSeconds_.store(0.0, std::memory_order_relaxed);
                eofReached_.store(false, std::memory_order_relaxed);
                continue;
            } else if (cmd.type == DecoderCommand::Type::LoadFd) {
                quiesceAudioCallback();
                if (streamNeedsReopen_.exchange(false, std::memory_order_acq_rel)) {
                    reopenStream();
                } else {
                    openAndStartStreamIfNeeded();
                }
                decoder_.close();
                pipeline_.ringBuffer().clear();
                pipeline_.resetDSPState();
                consumedFramesAccum_.store(0.0, std::memory_order_relaxed);
                seekBaseSeconds_.store(std::max(0.0, cmd.seekSeconds), std::memory_order_relaxed);
                eofReached_.store(false, std::memory_order_relaxed);
                trackFinishedDispatched_.store(false, std::memory_order_relaxed);

                const double hwSr = hardwareSampleRate_.load(std::memory_order_relaxed);
                if (decoder_.openFd(cmd.fd, cmd.offset, cmd.length, hwSr)) {
                    const double dur = decoder_.durationSeconds();
                    sourceSampleRate_.store(decoder_.sourceSampleRate(), std::memory_order_relaxed);
                    durationSeconds_.store(dur, std::memory_order_relaxed);

                    double initialPos = 0.0;
                    if (cmd.seekSeconds > 0.0) {
                        initialPos = std::max(0.0, dur > 0.0 ? std::min(cmd.seekSeconds, dur) : cmd.seekSeconds);
                        decoder_.seekToSeconds(initialPos);
                    }
                    seekBaseSeconds_.store(initialPos, std::memory_order_relaxed);

                    refillRingBuffer(decodeScratch, kInitialPreloadFrames);
                    audioReady_.store(true, std::memory_order_release);
                    if (cmd.autoPlay && isPlaying_.load(std::memory_order_acquire)) {
                        openAndStartStreamIfNeeded();
                        refreshOutputLatency();
                    }
                } else {
                    ErrorCallback errCb;
                    {
                        std::lock_guard<std::mutex> lock(cbMutex_);
                        errCb = onError_;
                    }
                    if (errCb) {
                        errCb("AMediaCodec failed to open audio stream");
                    }
                }
                continue;
            } else if (cmd.type == DecoderCommand::Type::Seek) {
                if (decoder_.isOpen()) {
                    quiesceAudioCallback();
                    const double dur = durationSeconds_.load(std::memory_order_relaxed);
                    const double clamped = std::max(0.0, dur > 0.0 ? std::min(cmd.seekSeconds, dur) : cmd.seekSeconds);
                    decoder_.seekToSeconds(clamped);
                    pipeline_.ringBuffer().clear();
                    pipeline_.resetDSPState();
                    consumedFramesAccum_.store(0.0, std::memory_order_relaxed);
                    seekBaseSeconds_.store(clamped, std::memory_order_relaxed);
                    eofReached_.store(false, std::memory_order_relaxed);
                    trackFinishedDispatched_.store(false, std::memory_order_relaxed);

                    refillRingBuffer(decodeScratch, kInitialPreloadFrames);
                    audioReady_.store(true, std::memory_order_release);
                    refreshOutputLatency();

                    SeekCompletedCallback seekCb;
                    {
                        std::lock_guard<std::mutex> lock(cbMutex_);
                        seekCb = onSeekCompleted_;
                    }
                    if (seekCb) {
                        seekCb(clamped);
                    }
                }
                continue;
            } else if (cmd.type == DecoderCommand::Type::ReconfigureSampleRate ||
                       cmd.type == DecoderCommand::Type::ReconnectStream) {
                quiesceAudioCallback();
                if (cmd.type == DecoderCommand::Type::ReconnectStream) {
                    reopenStream();
                }
                pipeline_.ringBuffer().clear();
                pipeline_.resetDSPState();
                const double hwSr = hardwareSampleRate_.load(std::memory_order_relaxed);
                decoder_.setTargetSampleRate(hwSr);

                if (decoder_.isOpen()) {
                    const double dur = durationSeconds_.load(std::memory_order_relaxed);
                    const double clamped = std::max(0.0, dur > 0.0 ? std::min(cmd.seekSeconds, dur) : cmd.seekSeconds);
                    decoder_.seekToSeconds(clamped);
                    consumedFramesAccum_.store(0.0, std::memory_order_relaxed);
                    seekBaseSeconds_.store(clamped, std::memory_order_relaxed);
                    eofReached_.store(false, std::memory_order_relaxed);
                    trackFinishedDispatched_.store(false, std::memory_order_relaxed);

                    refillRingBuffer(decodeScratch, kHighWatermarkFrames);
                }
                audioReady_.store(decoder_.isOpen(), std::memory_order_release);
                refreshOutputLatency();
                continue;
            } else if (cmd.type == DecoderCommand::Type::ReconfigurePowerMode) {
                const double resumePos = currentPositionSeconds();
                quiesceAudioCallback();
                const double prevHwSr = hardwareSampleRate_.load(std::memory_order_relaxed);
                reopenStream();
                const double newHwSr = hardwareSampleRate_.load(std::memory_order_relaxed);
                if (std::fabs(newHwSr - prevHwSr) > 1.0 && decoder_.isOpen()) {
                    pipeline_.ringBuffer().clear();
                    pipeline_.resetDSPState();
                    decoder_.setTargetSampleRate(newHwSr);
                    const double dur = durationSeconds_.load(std::memory_order_relaxed);
                    const double clamped = std::max(0.0, dur > 0.0 ? std::min(resumePos, dur) : resumePos);
                    decoder_.seekToSeconds(clamped);
                    consumedFramesAccum_.store(0.0, std::memory_order_relaxed);
                    seekBaseSeconds_.store(clamped, std::memory_order_relaxed);
                    eofReached_.store(false, std::memory_order_relaxed);
                    trackFinishedDispatched_.store(false, std::memory_order_relaxed);
                    refillRingBuffer(decodeScratch, kHighWatermarkFrames);
                }
                audioReady_.store(decoder_.isOpen(), std::memory_order_release);
                refreshOutputLatency();
                continue;
            }
        }

        if (decoder_.isOpen() && !eofReached_.load(std::memory_order_relaxed)) {
            if (pipeline_.ringBuffer().availableRead() < lowWatermark()) {
                decoder_.setTargetSampleRate(hardwareSampleRate_.load(std::memory_order_relaxed));
                const bool madeProgress = refillRingBuffer(decodeScratch, highWatermark());
                if (madeProgress || eofReached_.load(std::memory_order_relaxed)) {
                    consecutiveDecodeStalls = 0;
                } else if (++consecutiveDecodeStalls >= 60) {
                    // Prevent indefinite wakeups if AMediaCodec stalls permanently without signaling EOS.
                    eofReached_.store(true, std::memory_order_release);
                    consecutiveDecodeStalls = 0;
                } else {
                    std::unique_lock<std::mutex> lock(cmdMutex_);
                    cmdCV_.wait_for(lock, std::chrono::milliseconds(50), [this]() {
                        return hasPendingCmd_ || !isPlaying_.load(std::memory_order_relaxed);
                    });
                }
            }
        } else {
            consecutiveDecodeStalls = 0;
        }

        if (decoder_.isOpen() &&
            eofReached_.load(std::memory_order_acquire) &&
            isPlaying_.load(std::memory_order_relaxed) &&
            pipeline_.ringBuffer().availableRead() < 256 &&
            !trackFinishedDispatched_.exchange(true)) {
            TrackFinishedCallback cb;
            {
                std::lock_guard<std::mutex> lock(cbMutex_);
                cb = onTrackFinished_;
            }
            if (cb) {
                cb();
            }
        }
    }
}

bool OboeAudioEngine::refillRingBuffer(std::vector<float>& scratch, size_t targetFrames) {
    bool madeProgress = false;
    while (pipeline_.ringBuffer().availableRead() < targetFrames &&
           !eofReached_.load(std::memory_order_relaxed)) {
        const size_t space = pipeline_.ringBuffer().availableWrite();
        if (space < 1024) {
            break;
        }
        const size_t toDecode = std::min(kDecodeChunkFrames, space);
        bool reachedEof = false;
        const size_t decoded = decoder_.decodeChunk(scratch.data(), toDecode, reachedEof);
        sourceSampleRate_.store(decoder_.sourceSampleRate(), std::memory_order_relaxed);
        if (decoded > 0) {
            pipeline_.ringBuffer().write(scratch.data(), decoded);
            madeProgress = true;
        }
        if (reachedEof) {
            eofReached_.store(true, std::memory_order_release);
            madeProgress = true;
            break;
        }
        if (decoded == 0) {
            break;
        }
    }
    return madeProgress;
}

bool OboeAudioEngine::loadFd(int fd, int64_t offset, int64_t length, bool autoPlay, double initialPositionSec) {
    if (fd < 0) return false;
    audioReady_.store(false, std::memory_order_release);
    if (autoPlay) {
        isPlaying_.store(true, std::memory_order_release);
    } else {
        isPlaying_.store(false, std::memory_order_release);
    }
    openAndStartStreamIfNeeded();

    {
        std::lock_guard<std::mutex> lock(cmdMutex_);
        if (pendingCmd_.type == DecoderCommand::Type::LoadFd && pendingCmd_.fd >= 0) {
            ::close(pendingCmd_.fd);
        }
        pendingCmd_ = DecoderCommand{};
        pendingCmd_.type = DecoderCommand::Type::LoadFd;
        pendingCmd_.fd = fd;
        pendingCmd_.offset = offset;
        pendingCmd_.length = length;
        pendingCmd_.seekSeconds = std::max(0.0, initialPositionSec);
        pendingCmd_.autoPlay = autoPlay;
        hasPendingCmd_ = true;
    }
    cmdCV_.notify_one();
    return true;
}

void OboeAudioEngine::play() {
    {
        std::lock_guard<std::mutex> lock(cmdMutex_);
        isPlaying_.store(true, std::memory_order_release);
    }
    openAndStartStreamIfNeeded();
    refreshOutputLatency();
    cmdCV_.notify_one();
}

void OboeAudioEngine::pause() {
    isPlaying_.store(false, std::memory_order_release);
    std::lock_guard<std::mutex> lock(streamMutex_);
    if (stream_ &&
        (stream_->getState() == oboe::StreamState::Started ||
         stream_->getState() == oboe::StreamState::Starting)) {
        stream_->requestPause();
    }
}

void OboeAudioEngine::stop() {
    isPlaying_.store(false, std::memory_order_release);
    {
        std::lock_guard<std::mutex> lock(streamMutex_);
        if (stream_ &&
            (stream_->getState() == oboe::StreamState::Started ||
             stream_->getState() == oboe::StreamState::Starting)) {
            stream_->requestPause();
        }
    }
    {
        std::lock_guard<std::mutex> lock(cmdMutex_);
        if (pendingCmd_.type == DecoderCommand::Type::LoadFd && pendingCmd_.fd >= 0) {
            ::close(pendingCmd_.fd);
        }
        pendingCmd_ = DecoderCommand{};
        pendingCmd_.type = DecoderCommand::Type::Stop;
        hasPendingCmd_ = true;
    }
    cmdCV_.notify_one();
}

void OboeAudioEngine::seekToSeconds(double seconds) {
    {
        std::lock_guard<std::mutex> lock(cmdMutex_);
        if (pendingCmd_.type == DecoderCommand::Type::LoadFd && pendingCmd_.fd >= 0) {
            ::close(pendingCmd_.fd);
        }
        pendingCmd_ = DecoderCommand{};
        pendingCmd_.type = DecoderCommand::Type::Seek;
        pendingCmd_.seekSeconds = seconds;
        hasPendingCmd_ = true;
    }
    cmdCV_.notify_one();
}

void OboeAudioEngine::setBackgroundMode(bool isBackground) {
    const bool prev = isBackground_.exchange(isBackground, std::memory_order_relaxed);
    if (prev == isBackground) return;

    // Never reopen the stream on screen off/on or foreground transitions to avoid any audio dropout.
    // PerformanceMode::PowerSaving stays active for the whole session while both opt-in toggles are on;
    // here we only resize the buffer dynamically and refresh output latency.
    std::lock_guard<std::mutex> lock(streamMutex_);
    if (stream_) {
        const double hwSr = hardwareSampleRate_.load(std::memory_order_relaxed);
        const double safeSr = hwSr > 8000.0 ? hwSr : 48000.0;
        const int32_t targetFrames = computeTargetBufferFrames(
            stream_.get(), safeSr, isBackground, powerSavingMode_.load(std::memory_order_relaxed));
        stream_->setBufferSizeInFrames(targetFrames);
        const int32_t bufFrames = stream_->getBufferSizeInFrames();
        actualBufferMs_.store((static_cast<double>(bufFrames) / safeSr) * 1000.0, std::memory_order_relaxed);
        updateOutputLatency(stream_.get());
    }
}

void OboeAudioEngine::setPowerSavingMode(bool enabled) {
    const bool prev = powerSavingMode_.exchange(enabled, std::memory_order_relaxed);
    if (prev == enabled) return;

    const bool wantDeep = deepBufferInBackground_.load(std::memory_order_relaxed) &&
                          enabled &&
                          !useOpenSLES_.load(std::memory_order_relaxed);
    if (wantDeep != streamOpenedDeepBuffer_.load(std::memory_order_relaxed)) {
        const double resumePos = currentPositionSeconds();
        {
            std::lock_guard<std::mutex> lock(cmdMutex_);
            if (pendingCmd_.type == DecoderCommand::Type::LoadFd && pendingCmd_.fd >= 0) {
                ::close(pendingCmd_.fd);
            }
            pendingCmd_ = DecoderCommand{};
            pendingCmd_.type = DecoderCommand::Type::ReconnectStream;
            pendingCmd_.seekSeconds = resumePos;
            hasPendingCmd_ = true;
        }
        cmdCV_.notify_one();
        return;
    }

    const bool bg = isBackground_.load(std::memory_order_relaxed);
    std::lock_guard<std::mutex> lock(streamMutex_);
    if (stream_) {
        const double hwSr = hardwareSampleRate_.load(std::memory_order_relaxed);
        const double safeSr = hwSr > 8000.0 ? hwSr : 48000.0;
        const int32_t targetFrames = computeTargetBufferFrames(stream_.get(), safeSr, bg, enabled);
        stream_->setBufferSizeInFrames(targetFrames);
        const int32_t bufFrames = stream_->getBufferSizeInFrames();
        actualBufferMs_.store((static_cast<double>(bufFrames) / safeSr) * 1000.0, std::memory_order_relaxed);
        updateOutputLatency(stream_.get());
    }
}

void OboeAudioEngine::setDeepBufferInBackground(bool enabled) {
    const bool prev = deepBufferInBackground_.exchange(enabled, std::memory_order_relaxed);
    if (prev == enabled) return;
    if (!powerSavingMode_.load(std::memory_order_relaxed)) return;

    const bool wantDeep = enabled && !useOpenSLES_.load(std::memory_order_relaxed);
    if (wantDeep != streamOpenedDeepBuffer_.load(std::memory_order_relaxed)) {
        const double resumePos = currentPositionSeconds();
        {
            std::lock_guard<std::mutex> lock(cmdMutex_);
            if (pendingCmd_.type == DecoderCommand::Type::LoadFd && pendingCmd_.fd >= 0) {
                ::close(pendingCmd_.fd);
            }
            pendingCmd_ = DecoderCommand{};
            pendingCmd_.type = DecoderCommand::Type::ReconnectStream;
            pendingCmd_.seekSeconds = resumePos;
            hasPendingCmd_ = true;
        }
        cmdCV_.notify_one();
    }
}

void OboeAudioEngine::setAudioBackend(bool useOpenSLES) {
    const bool prev = useOpenSLES_.exchange(useOpenSLES, std::memory_order_relaxed);
    if (prev == useOpenSLES) return;

    const double resumePos = currentPositionSeconds();
    quiesceAudioCallback();
    reopenStream();
    refreshOutputLatency();

    {
        std::lock_guard<std::mutex> lock(cmdMutex_);
        if (pendingCmd_.type == DecoderCommand::Type::LoadFd && pendingCmd_.fd >= 0) {
            ::close(pendingCmd_.fd);
        }
        pendingCmd_ = DecoderCommand{};
        pendingCmd_.type = DecoderCommand::Type::ReconfigureSampleRate;
        pendingCmd_.seekSeconds = resumePos;
        hasPendingCmd_ = true;
    }
    cmdCV_.notify_one();
}

void OboeAudioEngine::setSpeed(float speed) {
    const float safe = std::isfinite(speed) ? speed : 1.0f;
    float cleanRate = std::clamp(safe, pulsedsp::VarispeedResampler::kMinRate, pulsedsp::VarispeedResampler::kMaxRate);
    if (std::fabs(cleanRate - 1.0f) < 0.005f) {
        cleanRate = 1.0f;
    }
    playbackRate_.store(cleanRate, std::memory_order_relaxed);
    pipeline_.setSpeed(cleanRate);
}

void OboeAudioEngine::setCompressorBypass(bool bypass) {
    pipeline_.setCompressorBypass(bypass);
}

void OboeAudioEngine::setCompressorPreset(int presetIndex) {
    pipeline_.setCompressorPreset(static_cast<pulsedsp::CompressorPreset>(presetIndex));
}

void OboeAudioEngine::setCompressorParams(float thresholdDb, float ratio, float attackMs, float releaseMs, float mix) {
    pipeline_.setCompressorParams(thresholdDb, ratio, attackMs, releaseMs, mix);
}

void OboeAudioEngine::setCompressorOutputGainDb(float gainDb) {
    pipeline_.setCompressorOutputGainDb(gainDb);
}

void OboeAudioEngine::setCompressorMakeupDb(float makeupDb) {
    pipeline_.setCompressorMakeupDb(makeupDb);
}

void OboeAudioEngine::setCompressorSidechainHpfHz(float hz) {
    pipeline_.setCompressorSidechainHpfHz(hz);
}

float OboeAudioEngine::getCompressorGainReductionDb() const {
    return pipeline_.getCompressorGainReductionDb();
}

void OboeAudioEngine::setPeakMeterEnabled(bool enabled) {
    pipeline_.setPeakMeterEnabled(enabled);
}

float OboeAudioEngine::getOutputPeakDb() const {
    return pipeline_.getOutputPeakDb();
}

void OboeAudioEngine::setPostEqOutputGainDb(float gainDb) {
    pipeline_.setPostEqOutputGainDb(gainDb);
}

void OboeAudioEngine::setEQBypass(bool bypass) {
    pipeline_.setEQBypass(bypass);
}

void OboeAudioEngine::setEQBandGain(size_t bandIndex, float gainDb) {
    pipeline_.setEQBandGain(bandIndex, gainDb);
}

void OboeAudioEngine::setGlobalBypass(bool bypass) {
    pipeline_.setGlobalBypass(bypass);
}

void OboeAudioEngine::setLimiterEnabled(bool enabled) {
    pipeline_.setLimiterEnabled(enabled);
}

void OboeAudioEngine::setStereoWidth(float width) {
    pipeline_.setStereoWidth(width);
}

void OboeAudioEngine::setBassMonoHz(float hz) {
    pipeline_.setBassMonoHz(hz);
}

void OboeAudioEngine::setBalanceDb(float db) {
    pipeline_.setBalanceDb(db);
}

void OboeAudioEngine::setCrossfeedLevel(float level) {
    pipeline_.setCrossfeedLevel(level);
}

void OboeAudioEngine::setAutoGainMatch(bool enabled) {
    pipeline_.setAutoGainMatch(enabled);
}

void OboeAudioEngine::setReplayGainDb(float gainDb) {
    pipeline_.setReplayGainDb(gainDb);
}

void OboeAudioEngine::setFadeMultiplier(float multiplier) {
    fadeMultiplier_.store(std::clamp(multiplier, 0.0f, 1.0f), std::memory_order_relaxed);
}

bool OboeAudioEngine::isPlaying() const {
    return isPlaying_.load(std::memory_order_relaxed);
}

double OboeAudioEngine::currentPositionSeconds() const {
    const double hwSr = hardwareSampleRate_.load(std::memory_order_relaxed);
    const double base = seekBaseSeconds_.load(std::memory_order_relaxed);
    const double consumed = consumedFramesAccum_.load(std::memory_order_relaxed);
    const double pos = base + (hwSr > 0.0 ? (consumed / hwSr) : 0.0);
    const double dur = durationSeconds_.load(std::memory_order_relaxed);
    return dur > 0.0 ? std::min(pos, dur) : pos;
}

double OboeAudioEngine::durationSeconds() const {
    return durationSeconds_.load(std::memory_order_relaxed);
}

double OboeAudioEngine::hardwareSampleRate() const {
    return hardwareSampleRate_.load(std::memory_order_relaxed);
}

double OboeAudioEngine::sourceSampleRate() const {
    return sourceSampleRate_.load(std::memory_order_relaxed);
}

double OboeAudioEngine::actualBufferMs() const {
    return actualBufferMs_.load(std::memory_order_relaxed);
}

double OboeAudioEngine::getOutputLatencyMs() const {
    return smoothedLatencyMs_.load(std::memory_order_relaxed) +
           cachedExternalEffectLatencyMs_.load(std::memory_order_relaxed);
}

int OboeAudioEngine::activeAudioApi() const {
    return activeAudioApi_.load(std::memory_order_relaxed);
}

} // namespace pulsedsp_android
