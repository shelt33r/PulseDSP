#import "PulseAudioEngine.h"
#import "AUv3LifecycleGuard.h"
#import "PulseDSP/DSPPipeline.hpp"

#import <Accelerate/Accelerate.h>
#import <AudioUnit/AudioUnit.h>
#import <algorithm>
#import <atomic>
#import <cmath>
#import <condition_variable>
#import <cstddef>
#import <cstring>
#import <mutex>
#import <thread>
#import <vector>

namespace {
constexpr UInt32 kMaxFramesPerSlice = 16384;
constexpr size_t kDecodeChunkFrames = 16384;
constexpr size_t kLowWatermarkFrames = 72000;   // ~1.5 s @ 48 kHz
constexpr size_t kHighWatermarkFrames = 168000; // ~3.5 s @ 48 kHz
// Power Saving: refill less often, in bigger bursts (fewer decoder wakeups). Wake frequency depends on
// the window (high - low), not on absolute levels: normal = 2 s on both platforms, power save = 3 s
// (96000 -> 240000). Frames are ring-buffer (pre-resampler) frames, drained at hwRate * playbackRate, so
// the time values shrink at higher sample rates / faster playback. Only used by the
// steady-state refill loop; load/seek keep prefilling to kHighWatermarkFrames before playback.
constexpr size_t kPowerSaveLowWatermarkFrames = 96000;   // ~2.0 s @ 48 kHz
constexpr size_t kPowerSaveHighWatermarkFrames = 240000; // ~5.0 s @ 48 kHz
// refill overshoots target by at most one decode chunk; stay below ring capacity (262144 frames).
static_assert(kPowerSaveHighWatermarkFrames + kDecodeChunkFrames < pulsedsp::RingBuffer::kCapacityFrames,
              "power-save high watermark must stay below ring buffer capacity");
static_assert(kPowerSaveLowWatermarkFrames < kPowerSaveHighWatermarkFrames, "low < high");

NSString *FormatLabelFromAudioFileType(AudioFormatID fmtID, NSString *ext) {
    NSString *lower = ext.lowercaseString;
    if ([lower isEqualToString:@"flac"] || fmtID == kAudioFormatFLAC) return @"FLAC";
    if ([lower isEqualToString:@"mp3"] || fmtID == kAudioFormatMPEGLayer3) return @"MP3";
    if ([lower isEqualToString:@"m4a"]) return @"M4A";
    if ([lower isEqualToString:@"aac"] || fmtID == kAudioFormatMPEG4AAC) return @"AAC";
    if ([lower isEqualToString:@"alac"] || fmtID == kAudioFormatAppleLossless) return @"ALAC";
    if ([lower isEqualToString:@"wav"] || fmtID == kAudioFormatLinearPCM) return @"WAV";
    if ([lower isEqualToString:@"aiff"] || [lower isEqualToString:@"aif"]) return @"AIFF";
    return ext.length > 0 ? ext.uppercaseString : @"PCM";
}

struct DecoderCommand {
    enum class Type {
        None,
        Load,
        Seek,
        ReconfigureSampleRate,
        Stop,
        Quit
    };
    Type type{Type::None};
    NSURL *url{nil};
    double seekSeconds{0.0};
    double sampleRate{0.0};
    bool autoPlay{false};
};
} // namespace

@interface PulseAudioEngine () {
    pulsedsp::DSPPipeline _pipeline;

    AudioComponentInstance _remoteIO;
    BOOL _remoteIOStarted;
    std::mutex _remoteIOMutex;
    std::atomic<uint64_t> _pauseGeneration;
    std::atomic<bool> _powerSavingMode;
    std::atomic<bool> _shuttingDown;
    BOOL _isBackgroundMode;
    BOOL _audioSessionActive;

    // Pre-allocated real-time scratch buffers (never resized in AURenderCallback)
    std::vector<float> _rtInterleaved;
    std::vector<float> _rtLeft;
    std::vector<float> _rtRight;
    AURenderPullInputBlock _rtPullBlock;
    UInt32 _rtPullFrames;

    // Atomic playback & DSP state read by AURenderCallback
    std::atomic<bool> _isPlaying;
    std::atomic<bool> _audioReady;
    std::atomic<bool> _inRenderCallback;
    std::atomic<double> _sourceSampleRate;
    std::atomic<double> _hardwareSampleRate;
    std::atomic<int64_t> _totalSourceFrames;
    std::atomic<double> _consumedFramesAccum;
    std::atomic<double> _seekBaseSeconds;
    std::atomic<double> _durationSeconds;
    std::atomic<bool> _eofReached;
    std::atomic<bool> _trackFinishedDispatched;
    std::atomic<float> _fadeMultiplier;

    // AUv3 RoughRider3 lifecycle & real-time state
    AUv3LifecycleGuard *_auv3Guard;
    pulsedsp_ios::AUv3RTState *_rtState;
    std::atomic<int> _requestedCompMode; // 0 = BuiltIn, 1 = AUv3
    std::atomic<bool> _compressorBypass;
    std::atomic<bool> _globalBypass;

    // Background decoder thread & command synchronization
    std::thread _decoderThread;
    std::mutex _cmdMutex;
    std::condition_variable _cmdCV;
    DecoderCommand _pendingCmd;
    bool _hasPendingCmd;
    ExtAudioFileRef _extFile;
    NSURL *_currentURL;
    int64_t _decoderFileFramePos;
}

@property (nonatomic, readwrite) double actualIOBufferMs;
@property (nonatomic, copy, readwrite) NSString *sourceFormatLabel;
@property (nonatomic, readwrite) PulseAUv3Status auv3Status;

- (void)decoderThreadMain;

@end

static OSStatus PulseAudioEngineRenderRT(PulseAudioEngine * __unsafe_unretained engine,
                                         UInt32 inNumberFrames,
                                         const AudioTimeStamp *inTimeStamp,
                                         AudioBufferList *ioData);

static OSStatus PulseRemoteIORenderCallback(void *inRefCon,
                                            AudioUnitRenderActionFlags *ioActionFlags,
                                            const AudioTimeStamp *inTimeStamp,
                                            UInt32 inBusNumber,
                                            UInt32 inNumberFrames,
                                            AudioBufferList *ioData) {
    (void)ioActionFlags;
    (void)inBusNumber;
    __unsafe_unretained PulseAudioEngine *engine = (__bridge PulseAudioEngine *)inRefCon;
    return PulseAudioEngineRenderRT(engine, inNumberFrames, inTimeStamp, ioData);
}

@implementation PulseAudioEngine

- (instancetype)init {
    self = [super init];
    if (self) {
        _rtInterleaved.assign(kMaxFramesPerSlice * 2, 0.0f);
        _rtLeft.assign(kMaxFramesPerSlice, 0.0f);
        _rtRight.assign(kMaxFramesPerSlice, 0.0f);
        _rtPullFrames = 0;
        {
            // Capture raw pointers only (no self capture -> no retain cycle, zero per-callback allocation).
            float *const inL = _rtLeft.data();
            float *const inR = _rtRight.data();
            UInt32 *const pullFramesPtr = &_rtPullFrames;
            _rtPullBlock = [^OSStatus(AudioUnitRenderActionFlags *actionFlags,
                                      const AudioTimeStamp *timestamp,
                                      AUAudioFrameCount frameCount,
                                      NSInteger inputBusNumber,
                                      AudioBufferList *inputData) {
                (void)actionFlags;
                (void)timestamp;
                (void)inputBusNumber;
                if (!inputData || inputData->mNumberBuffers < 2) return noErr;
                const UInt32 n = std::min<UInt32>(frameCount, *pullFramesPtr);
                if (inputData->mBuffers[0].mData) {
                    std::memcpy(inputData->mBuffers[0].mData, inL, n * sizeof(float));
                }
                if (inputData->mBuffers[1].mData) {
                    std::memcpy(inputData->mBuffers[1].mData, inR, n * sizeof(float));
                }
                return noErr;
            } copy];
        }

        _isPlaying.store(false);
        _audioReady.store(false);
        _inRenderCallback.store(false);
        _sourceSampleRate.store(44100.0);
        _hardwareSampleRate.store(48000.0);
        _totalSourceFrames.store(0);
        _consumedFramesAccum.store(0.0);
        _seekBaseSeconds.store(0.0);
        _durationSeconds.store(0.0);
        _eofReached.store(false);
        _trackFinishedDispatched.store(false);
        _fadeMultiplier.store(1.0f);

        _requestedCompMode.store(PulseCompressorModeAUv3);
        _compressorBypass.store(false);
        _globalBypass.store(false);
        _pauseGeneration.store(0);
        _powerSavingMode.store(false);
        _shuttingDown.store(false);
        _isBackgroundMode = NO;
        _audioSessionActive = NO;
        _hasPendingCmd = false;
        _extFile = nullptr;
        _decoderFileFramePos = 0;

        _sourceFormatLabel = @"PCM";
        _auv3Status = PulseAUv3StatusNotChecked;

        [self setupAudioSession];
        [self setupRemoteIO];
        [self setupAUv3Guard];
        [self startDecoderThread];
    }
    return self;
}

- (void)dealloc {
    [self shutdown];
}

- (void)shutdown {
    _shuttingDown.store(true, std::memory_order_release);
    [[NSNotificationCenter defaultCenter] removeObserver:self];

    {
        std::lock_guard<std::mutex> lock(_cmdMutex);
        _pendingCmd.type = DecoderCommand::Type::Quit;
        _hasPendingCmd = true;
    }
    _cmdCV.notify_all();
    if (_decoderThread.joinable()) {
        _decoderThread.join();
    }

    if (_remoteIO) {
        std::lock_guard<std::mutex> ioLock(_remoteIOMutex);
        if (_remoteIOStarted) {
            AudioOutputUnitStop(_remoteIO);
            _remoteIOStarted = NO;
        }
        AudioUnitUninitialize(_remoteIO);
        AudioComponentInstanceDispose(_remoteIO);
        _remoteIO = nullptr;
    }

    if (_auv3Guard) {
        [_auv3Guard shutdown];
        _auv3Guard = nil;
        _rtState = nullptr;
    }
}

#pragma mark - Audio Session & RemoteIO

- (NSTimeInterval)targetIOBufferDurationForBackground:(BOOL)isBackground {
    const BOOL powerSave = _powerSavingMode.load(std::memory_order_relaxed);
    if (isBackground) {
        return powerSave ? 0.250 : 0.150;
    }
    return powerSave ? 0.085 : 0.046;
}

- (void)activateAudioSession {
    AVAudioSession *session = [AVAudioSession sharedInstance];
    NSError *err = nil;
    [session setCategory:AVAudioSessionCategoryPlayback
                    mode:AVAudioSessionModeDefault
                 options:0
                   error:&err];
    [session setPreferredIOBufferDuration:[self targetIOBufferDurationForBackground:_isBackgroundMode]
                                    error:&err];
    if ([session setActive:YES error:&err]) {
        _audioSessionActive = YES;
    }
}

- (void)deactivateAudioSessionIfIdle {
    if (_isPlaying.load(std::memory_order_relaxed)) return;
    std::lock_guard<std::mutex> ioLock(_remoteIOMutex);
    if (_remoteIO && _remoteIOStarted) {
        AudioOutputUnitStop(_remoteIO);
        _remoteIOStarted = NO;
    }
    if (_audioSessionActive) {
        NSError *err = nil;
        [[AVAudioSession sharedInstance] setActive:NO
                                       withOptions:AVAudioSessionSetActiveOptionNotifyOthersOnDeactivation
                                             error:&err];
        _audioSessionActive = NO;
    }
}

- (void)setupAudioSession {
    AVAudioSession *session = [AVAudioSession sharedInstance];
    NSError *err = nil;
    [session setCategory:AVAudioSessionCategoryPlayback
                    mode:AVAudioSessionModeDefault
                 options:0
                   error:&err];
    [session setPreferredIOBufferDuration:[self targetIOBufferDurationForBackground:NO] error:&err];

    double sr = session.sampleRate > 8000.0 ? session.sampleRate : 48000.0;
    _hardwareSampleRate.store(sr);
    _pipeline.setSampleRate(sr);
    self.actualIOBufferMs = session.IOBufferDuration * 1000.0;
}

- (void)setupRemoteIO {
    AudioComponentDescription desc{};
    desc.componentType = kAudioUnitType_Output;
    desc.componentSubType = kAudioUnitSubType_RemoteIO;
    desc.componentManufacturer = kAudioUnitManufacturer_Apple;

    AudioComponent comp = AudioComponentFindNext(nullptr, &desc);
    if (!comp) return;

    OSStatus status = AudioComponentInstanceNew(comp, &_remoteIO);
    if (status != noErr || !_remoteIO) return;

    UInt32 enableOutput = 1;
    AudioUnitSetProperty(_remoteIO,
                         kAudioOutputUnitProperty_EnableIO,
                         kAudioUnitScope_Output,
                         0,
                         &enableOutput,
                         sizeof(enableOutput));

    const double sr = _hardwareSampleRate.load();
    AudioStreamBasicDescription streamFormat{};
    streamFormat.mSampleRate = sr;
    streamFormat.mFormatID = kAudioFormatLinearPCM;
    streamFormat.mFormatFlags = kAudioFormatFlagsNativeFloatPacked | kAudioFormatFlagIsNonInterleaved;
    streamFormat.mBytesPerPacket = sizeof(float);
    streamFormat.mFramesPerPacket = 1;
    streamFormat.mBytesPerFrame = sizeof(float);
    streamFormat.mChannelsPerFrame = 2;
    streamFormat.mBitsPerChannel = 32;

    AudioUnitSetProperty(_remoteIO,
                         kAudioUnitProperty_StreamFormat,
                         kAudioUnitScope_Input,
                         0,
                         &streamFormat,
                         sizeof(streamFormat));

    UInt32 maxFrames = kMaxFramesPerSlice;
    AudioUnitSetProperty(_remoteIO,
                         kAudioUnitProperty_MaximumFramesPerSlice,
                         kAudioUnitScope_Global,
                         0,
                         &maxFrames,
                         sizeof(maxFrames));

    AURenderCallbackStruct cb{};
    cb.inputProc = PulseRemoteIORenderCallback;
    cb.inputProcRefCon = (__bridge void *)self;
    AudioUnitSetProperty(_remoteIO,
                         kAudioUnitProperty_SetRenderCallback,
                         kAudioUnitScope_Input,
                         0,
                         &cb,
                         sizeof(cb));

    AudioUnitInitialize(_remoteIO);
}

- (void)setupAUv3Guard {
    const double initialSr = _hardwareSampleRate.load();
    _auv3Guard = [[AUv3LifecycleGuard alloc] initWithInitialSampleRate:initialSr
                                                      maxFramesPerSlice:kMaxFramesPerSlice];
    _rtState = [_auv3Guard rtState];

    __weak PulseAudioEngine *weakSelf = self;
    _auv3Guard.onStateUpdated = ^(NSInteger status, AUAudioUnit * _Nullable audioUnit, AURenderBlock _Nullable renderBlock) {
        (void)audioUnit;
        (void)renderBlock;
        dispatch_async(dispatch_get_main_queue(), ^{
            __strong PulseAudioEngine *strongSelf = weakSelf;
            if (!strongSelf) return;
            strongSelf.auv3Status = static_cast<PulseAUv3Status>(status);
        });
    };

    _auv3Guard.onInterruptionBegan = ^{
        __strong PulseAudioEngine *strongSelf = weakSelf;
        if (!strongSelf) return;
        [strongSelf pause];
        dispatch_async(dispatch_get_main_queue(), ^{
            if (strongSelf.onPlaybackStateChanged) {
                strongSelf.onPlaybackStateChanged(NO);
            }
        });
    };

    _auv3Guard.onInterruptionEnded = ^(BOOL shouldResume) {
        __strong PulseAudioEngine *strongSelf = weakSelf;
        if (!strongSelf) return;
        if (shouldResume) {
            [strongSelf play];
            dispatch_async(dispatch_get_main_queue(), ^{
                if (strongSelf.onPlaybackStateChanged) {
                    strongSelf.onPlaybackStateChanged(YES);
                }
            });
        }
    };

    _auv3Guard.onRouteChanged = ^(AVAudioSessionRouteChangeReason reason, double sampleRate, double ioBufferMs) {
        __strong PulseAudioEngine *strongSelf = weakSelf;
        if (!strongSelf) return;

        if (reason == AVAudioSessionRouteChangeReasonOldDeviceUnavailable) {
            [strongSelf pause];
            dispatch_async(dispatch_get_main_queue(), ^{
                if (strongSelf.onRoutePaused) strongSelf.onRoutePaused();
                if (strongSelf.onPlaybackStateChanged) strongSelf.onPlaybackStateChanged(NO);
            });
        }

        dispatch_async(dispatch_get_main_queue(), ^{
            __strong PulseAudioEngine *mainSelf = weakSelf;
            if (!mainSelf) return;
            if (ioBufferMs > 0.0) {
                mainSelf.actualIOBufferMs = ioBufferMs;
            }
            if (sampleRate > 8000.0 && std::fabs(sampleRate - mainSelf->_hardwareSampleRate.load()) > 1.0) {
                [mainSelf updateRemoteIOSampleRate:sampleRate];
            }
        });
    };
}

- (void)updateRemoteIOSampleRate:(double)sampleRate {
    if (sampleRate <= 8000.0) return;

    const double oldSr = _hardwareSampleRate.load(std::memory_order_relaxed);
    const double base = _seekBaseSeconds.load(std::memory_order_relaxed);
    const double consumed = _consumedFramesAccum.load(std::memory_order_relaxed);
    const double dur = _durationSeconds.load(std::memory_order_relaxed);
    double currentPos = base + (oldSr > 0.0 ? (consumed / oldSr) : 0.0);
    if (dur > 0.0) {
        currentPos = std::clamp(currentPos, 0.0, dur);
    }

    // Silence callback briefly while RemoteIO and ExtAudioFile switch to the new sample rate.
    _audioReady.store(false, std::memory_order_release);

    if (_remoteIO) {
        [self activateAudioSession];
        std::lock_guard<std::mutex> ioLock(_remoteIOMutex);
        const BOOL wasStarted = _remoteIOStarted;
        if (wasStarted) {
            AudioOutputUnitStop(_remoteIO);
            _remoteIOStarted = NO;
        }
        AudioUnitUninitialize(_remoteIO);

        _hardwareSampleRate.store(sampleRate, std::memory_order_relaxed);
        _pipeline.setSampleRate(sampleRate);

        AudioStreamBasicDescription streamFormat{};
        streamFormat.mSampleRate = sampleRate;
        streamFormat.mFormatID = kAudioFormatLinearPCM;
        streamFormat.mFormatFlags = kAudioFormatFlagsNativeFloatPacked | kAudioFormatFlagIsNonInterleaved;
        streamFormat.mBytesPerPacket = sizeof(float);
        streamFormat.mFramesPerPacket = 1;
        streamFormat.mBytesPerFrame = sizeof(float);
        streamFormat.mChannelsPerFrame = 2;
        streamFormat.mBitsPerChannel = 32;

        AudioUnitSetProperty(_remoteIO,
                             kAudioUnitProperty_StreamFormat,
                             kAudioUnitScope_Input,
                             0,
                             &streamFormat,
                             sizeof(streamFormat));
        AudioUnitInitialize(_remoteIO);

        if (wasStarted) {
            if (AudioOutputUnitStart(_remoteIO) == noErr) {
                _remoteIOStarted = YES;
            }
        }
    } else {
        _hardwareSampleRate.store(sampleRate, std::memory_order_relaxed);
        _pipeline.setSampleRate(sampleRate);
    }

    bool shouldNotify = false;
    {
        std::lock_guard<std::mutex> lock(_cmdMutex);
        if (_hasPendingCmd) {
            if (_pendingCmd.type == DecoderCommand::Type::Seek ||
                _pendingCmd.type == DecoderCommand::Type::ReconfigureSampleRate) {
                // Preserve pending target seek position and apply the latest sample rate.
                _pendingCmd.type = DecoderCommand::Type::ReconfigureSampleRate;
                _pendingCmd.sampleRate = sampleRate;
                shouldNotify = true;
            }
            // If Load/Stop/Quit is already pending, it will pick up the updated _hardwareSampleRate.
        } else {
            _consumedFramesAccum.store(0.0, std::memory_order_relaxed);
            _seekBaseSeconds.store(currentPos, std::memory_order_relaxed);
            _pendingCmd.type = DecoderCommand::Type::ReconfigureSampleRate;
            _pendingCmd.seekSeconds = currentPos;
            _pendingCmd.sampleRate = sampleRate;
            _hasPendingCmd = true;
            shouldNotify = true;
        }
    }
    if (shouldNotify) {
        _cmdCV.notify_one();
    }
}

- (void)updateBufferDurationForBackground:(BOOL)isBackground {
    _isBackgroundMode = isBackground;
    AVAudioSession *session = [AVAudioSession sharedInstance];
    NSError *err = nil;
    NSTimeInterval target = [self targetIOBufferDurationForBackground:isBackground];
    [session setPreferredIOBufferDuration:target error:&err];

    double actualSr = session.sampleRate > 8000.0 ? session.sampleRate : _hardwareSampleRate.load();
    if (std::fabs(actualSr - _hardwareSampleRate.load()) > 1.0) {
        [self updateRemoteIOSampleRate:actualSr];
        [_auv3Guard reconfigureForSampleRate:actualSr];
    }
    self.actualIOBufferMs = session.IOBufferDuration * 1000.0;

    if (isBackground) {
        if (!_isPlaying.load(std::memory_order_relaxed)) {
            [self deactivateAudioSessionIfIdle];
        }
    } else {
        [_auv3Guard handleAppDidBecomeActiveWithSampleRate:actualSr];
    }
}

- (void)setPowerSavingMode:(BOOL)enabled {
    const bool prev = _powerSavingMode.exchange(enabled ? true : false, std::memory_order_relaxed);
    if (prev == static_cast<bool>(enabled)) return;
    [self updateBufferDurationForBackground:_isBackgroundMode];
}

#pragma mark - Real-Time Render Callback (NO locks, NO malloc, NO ObjC, NO I/O)

- (void)quiesceRenderCallback {
    _audioReady.store(false, std::memory_order_seq_cst);
    while (_inRenderCallback.load(std::memory_order_acquire)) {
        std::this_thread::yield();
    }
}

static OSStatus PulseAudioEngineRenderRT(PulseAudioEngine * __unsafe_unretained engine,
                                         UInt32 inNumberFrames,
                                         const AudioTimeStamp *inTimeStamp,
                                         AudioBufferList *ioData) {
    if (!engine || !ioData || ioData->mNumberBuffers < 2) {
        return noErr;
    }

    float *outL = static_cast<float *>(ioData->mBuffers[0].mData);
    float *outR = static_cast<float *>(ioData->mBuffers[1].mData);
    if (!outL || !outR) {
        return noErr;
    }

    struct CallbackGuard {
        std::atomic<bool>& flag;
        explicit CallbackGuard(std::atomic<bool>& f) noexcept : flag(f) {
            flag.store(true, std::memory_order_seq_cst);
        }
        ~CallbackGuard() {
            flag.store(false, std::memory_order_release);
        }
    } guard(engine->_inRenderCallback);

    const UInt32 capL = ioData->mBuffers[0].mDataByteSize / sizeof(float);
    const UInt32 capR = ioData->mBuffers[1].mDataByteSize / sizeof(float);
    const UInt32 safeTailFrames = std::min<UInt32>(inNumberFrames, std::min<UInt32>(capL, capR));
    const UInt32 frames = std::min<UInt32>(safeTailFrames, kMaxFramesPerSlice);
    if (frames == 0) {
        return noErr;
    }

    if (!engine->_isPlaying.load(std::memory_order_acquire) ||
        !engine->_audioReady.load(std::memory_order_acquire)) {
        if (safeTailFrames > 0) {
            std::memset(outL, 0, safeTailFrames * sizeof(float));
            std::memset(outR, 0, safeTailFrames * sizeof(float));
        }
        return noErr;
    }

    double consumedSourceFrames = 0.0;
    const size_t produced = engine->_pipeline.renderPreCompressor(engine->_rtInterleaved.data(), frames, consumedSourceFrames);

    if (consumedSourceFrames > 0.0) {
        double prev = engine->_consumedFramesAccum.load(std::memory_order_relaxed);
        engine->_consumedFramesAccum.store(prev + consumedSourceFrames, std::memory_order_relaxed);
    }

    if (produced == 0 && engine->_eofReached.load(std::memory_order_acquire)) {
        std::memset(outL, 0, frames * sizeof(float));
        std::memset(outR, 0, frames * sizeof(float));
        return noErr;
    }

    float drySumSq = 0.0f;
    const bool gainMatchBypassed = engine->_pipeline.beginAutoGainMatchBlock(engine->_rtInterleaved.data(), frames, drySumSq);

    if (!gainMatchBypassed) {
        pulsedsp_ios::AUv3RTState *rt = engine->_rtState;
        const bool wantAUv3 = (engine->_requestedCompMode.load(std::memory_order_relaxed) == PulseCompressorModeAUv3);
        const bool fallbackActive = (rt == nullptr) || rt->useFallbackCompressor.load(std::memory_order_acquire);
        const bool canTryAUv3 = (rt != nullptr) &&
                                wantAUv3 &&
                                !fallbackActive &&
                                (engine->_rtPullBlock != nil) &&
                                !engine->_pipeline.compressorBypass();

        bool usedAUv3 = false;
        if (canTryAUv3) {
            struct AUv3RenderGuard {
                std::atomic<uint32_t>& counter;
                explicit AUv3RenderGuard(std::atomic<uint32_t>& c) noexcept : counter(c) {
                    counter.fetch_add(1, std::memory_order_seq_cst);
                }
                ~AUv3RenderGuard() {
                    counter.fetch_sub(1, std::memory_order_release);
                }
            } renderGuard(rt->activeRenderCalls);

            const bool auReady = rt->auReady.load(std::memory_order_seq_cst);
            const void *rawBlockPtr = auReady ? rt->activeRenderBlockPtr.load(std::memory_order_acquire) : nullptr;
            __unsafe_unretained AURenderBlock activeBlock = (__bridge AURenderBlock)rawBlockPtr;

            if (activeBlock != nil) {
                usedAUv3 = true;
                // De-interleave into pre-allocated L/R buffers via vDSP SIMD
                DSPSplitComplex splitIn{ engine->_rtLeft.data(), engine->_rtRight.data() };
                vDSP_ctoz(reinterpret_cast<const DSPComplex *>(engine->_rtInterleaved.data()),
                          2,
                          &splitIn,
                          1,
                          frames);

                struct StereoAudioBufferList {
                    UInt32 mNumberBuffers;
                    AudioBuffer mBuffers[2];
                };
                static_assert(offsetof(StereoAudioBufferList, mBuffers) == offsetof(AudioBufferList, mBuffers),
                              "StereoAudioBufferList layout must match AudioBufferList");
                StereoAudioBufferList stereoOut{};
                stereoOut.mNumberBuffers = 2;
                stereoOut.mBuffers[0].mNumberChannels = 1;
                stereoOut.mBuffers[0].mDataByteSize = frames * sizeof(float);
                stereoOut.mBuffers[0].mData = outL;
                stereoOut.mBuffers[1].mNumberChannels = 1;
                stereoOut.mBuffers[1].mDataByteSize = frames * sizeof(float);
                stereoOut.mBuffers[1].mData = outR;

                engine->_rtPullFrames = frames;
                AudioUnitRenderActionFlags flags = 0;
                OSStatus auErr = activeBlock(&flags, inTimeStamp, frames, 0, reinterpret_cast<AudioBufferList *>(&stereoOut), engine->_rtPullBlock);
                if (auErr == noErr) {
                    rt->auFailureCount.store(0, std::memory_order_relaxed);
                    rt->auCleanRenderCount.fetch_add(1, std::memory_order_relaxed);
                    // Re-interleave AUv3 output back to _rtInterleaved via vDSP SIMD
                    DSPSplitComplex splitAuOut{ outL, outR };
                    vDSP_ztoc(&splitAuOut,
                              1,
                              reinterpret_cast<DSPComplex *>(engine->_rtInterleaved.data()),
                              2,
                              frames);
                } else {
                    // Immediate zero-glitch fallback for this buffer, plus async restart after 3 consecutive failures
                    engine->_pipeline.processBuiltInCompressor(engine->_rtInterleaved.data(), frames);
                    const uint32_t failures = rt->auFailureCount.fetch_add(1, std::memory_order_relaxed) + 1;
                    if (failures >= 3) {
                        rt->useFallbackCompressor.store(true, std::memory_order_release);
                        if (!rt->restartRequested.exchange(true, std::memory_order_acq_rel) && rt->restartTrigger != nullptr) {
                            dispatch_source_merge_data(rt->restartTrigger, 1);
                        }
                    }
                }
            }
        }
        if (!usedAUv3) {
            engine->_pipeline.processBuiltInCompressor(engine->_rtInterleaved.data(), frames);
        }

        engine->_pipeline.processPostCompressor(engine->_rtInterleaved.data(), frames);
        engine->_pipeline.endAutoGainMatchBlock(engine->_rtInterleaved.data(), frames, drySumSq);
    }

    const float fadeMul = engine->_fadeMultiplier.load(std::memory_order_relaxed);
    // De-interleave final DSP output to RemoteIO non-interleaved buffers via vDSP SIMD.
    DSPSplitComplex splitFinal{ outL, outR };
    vDSP_ctoz(reinterpret_cast<const DSPComplex *>(engine->_rtInterleaved.data()),
              2,
              &splitFinal,
              1,
              frames);
    if (fadeMul != 1.0f) {
        vDSP_vsmul(outL, 1, &fadeMul, outL, 1, frames);
        vDSP_vsmul(outR, 1, &fadeMul, outR, 1, frames);
    }
    if (safeTailFrames > frames) {
        const UInt32 rem = safeTailFrames - frames;
        std::memset(outL + frames, 0, rem * sizeof(float));
        std::memset(outR + frames, 0, rem * sizeof(float));
    }

    return noErr;
}

#pragma mark - Background Decoder Thread (ExtAudioFile)

- (void)startDecoderThread {
    __unsafe_unretained PulseAudioEngine *engine = self;
    _decoderThread = std::thread([engine]() {
        @autoreleasepool {
            [engine decoderThreadMain];
        }
    });
}

- (void)decoderThreadMain {
    std::atomic<bool> *powerSavePtr = &_powerSavingMode;
    const auto lowWatermark = [powerSavePtr]() {
        return powerSavePtr->load(std::memory_order_relaxed) ? kPowerSaveLowWatermarkFrames : kLowWatermarkFrames;
    };
    const auto highWatermark = [powerSavePtr]() {
        return powerSavePtr->load(std::memory_order_relaxed) ? kPowerSaveHighWatermarkFrames : kHighWatermarkFrames;
    };
    std::vector<float> decodeScratch(kDecodeChunkFrames * 2, 0.0f);

    while (true) {
        @autoreleasepool {
            DecoderCommand cmd;
            bool gotCmd = false;

            {
                std::unique_lock<std::mutex> lock(_cmdMutex);
                if (_hasPendingCmd) {
                    cmd = _pendingCmd;
                    _pendingCmd = DecoderCommand{};
                    _hasPendingCmd = false;
                    gotCmd = true;
                } else {
                    const bool eofReached = _eofReached.load(std::memory_order_relaxed);
                    const bool eofAndDispatched = eofReached && _trackFinishedDispatched.load(std::memory_order_relaxed);
                    const bool isPlaying = _isPlaying.load(std::memory_order_relaxed);
                    const size_t avail = _pipeline.ringBuffer().availableRead();
                    const bool needMoreData = (_extFile != nullptr) &&
                                              !eofReached &&
                                              (avail < lowWatermark());
                    if (!needMoreData) {
                        bool *hasPendingPtr = &_hasPendingCmd;
                        std::atomic<bool> *isPlayingPtr = &_isPlaying;
                        std::atomic<bool> *eofReachedPtr = &_eofReached;
                        std::atomic<bool> *trackFinishedPtr = &_trackFinishedDispatched;
                        ExtAudioFileRef *extFilePtr = &_extFile;

                        auto wakePred = [hasPendingPtr, isPlayingPtr, eofReachedPtr, trackFinishedPtr, extFilePtr]() {
                            const bool eofDone = eofReachedPtr->load(std::memory_order_relaxed) &&
                                                 trackFinishedPtr->load(std::memory_order_relaxed);
                            return *hasPendingPtr ||
                                   (isPlayingPtr->load(std::memory_order_relaxed) && (*extFilePtr != nullptr) && !eofDone);
                        };
                        auto playOrCmdPred = [hasPendingPtr, isPlayingPtr]() {
                            return *hasPendingPtr || !isPlayingPtr->load(std::memory_order_relaxed);
                        };

                        if (!isPlaying || _extFile == nullptr || eofAndDispatched) {
                            _cmdCV.wait(lock, wakePred);
                        } else if (eofReached) {
                            const double hwSr = std::max(8000.0, _hardwareSampleRate.load(std::memory_order_relaxed));
                            const double rate = std::max(0.5, static_cast<double>(_pipeline.speed()));
                            const size_t drainFrames = avail > 256 ? (avail - 256) : 0;
                            const int64_t waitMs = std::clamp<int64_t>(
                                static_cast<int64_t>((drainFrames / (hwSr * rate)) * 1000.0),
                                40, 1000);
                            _cmdCV.wait_for(lock, std::chrono::milliseconds(waitMs), playOrCmdPred);
                        } else {
                            const double hwSr = std::max(8000.0, _hardwareSampleRate.load(std::memory_order_relaxed));
                            const double rate = std::max(0.5, static_cast<double>(_pipeline.speed()));
                            const size_t headroom = avail > lowWatermark() ? (avail - lowWatermark()) : 0;
                            const int64_t maxWaitMs = powerSavePtr->load(std::memory_order_relaxed) ? 3500 : 2000;
                            const int64_t waitMs = std::clamp<int64_t>(
                                static_cast<int64_t>((headroom / (hwSr * rate)) * 1000.0),
                                150, maxWaitMs);
                            _cmdCV.wait_for(lock, std::chrono::milliseconds(waitMs), playOrCmdPred);
                        }
                        if (_hasPendingCmd) {
                            cmd = _pendingCmd;
                            _pendingCmd = DecoderCommand{};
                            _hasPendingCmd = false;
                            gotCmd = true;
                        }
                    }
                }
            }

            if (gotCmd) {
                if (cmd.type == DecoderCommand::Type::Quit) {
                    if (_extFile) {
                        ExtAudioFileDispose(_extFile);
                        _extFile = nullptr;
                    }
                    _currentURL = nil;
                    break;
                } else if (cmd.type == DecoderCommand::Type::Stop) {
                    [self quiesceRenderCallback];
                    _isPlaying.store(false, std::memory_order_release);
                    if (_extFile) {
                        ExtAudioFileDispose(_extFile);
                        _extFile = nullptr;
                    }
                    _currentURL = nil;
                    _pipeline.ringBuffer().clear();
                    _pipeline.resetDSPState();
                    _consumedFramesAccum.store(0.0);
                    _seekBaseSeconds.store(0.0);
                    _eofReached.store(false);
                    continue;
                } else if (cmd.type == DecoderCommand::Type::Load) {
                    [self quiesceRenderCallback];
                    if (_extFile) {
                        ExtAudioFileDispose(_extFile);
                        _extFile = nullptr;
                    }
                    _pipeline.ringBuffer().clear();
                    _pipeline.resetDSPState();
                    _consumedFramesAccum.store(0.0);
                    _seekBaseSeconds.store(std::max(0.0, cmd.seekSeconds));
                    _eofReached.store(false);
                    _trackFinishedDispatched.store(false);
        _fadeMultiplier.store(1.0f);
                    _decoderFileFramePos = 0;

                    ExtAudioFileRef openedFile = nullptr;
                    OSStatus err = ExtAudioFileOpenURL((__bridge CFURLRef)cmd.url, &openedFile);
                    if (err == noErr && openedFile) {
                        AudioStreamBasicDescription fileFmt{};
                        UInt32 propSize = sizeof(fileFmt);
                        ExtAudioFileGetProperty(openedFile, kExtAudioFileProperty_FileDataFormat, &propSize, &fileFmt);

                        SInt64 fileFrames = 0;
                        propSize = sizeof(fileFrames);
                        ExtAudioFileGetProperty(openedFile, kExtAudioFileProperty_FileLengthFrames, &propSize, &fileFrames);

                        const double srcSr = fileFmt.mSampleRate > 0 ? fileFmt.mSampleRate : 44100.0;
                        const double hwSr = _hardwareSampleRate.load();
                        const double duration = (fileFrames > 0 && srcSr > 0) ? (static_cast<double>(fileFrames) / srcSr) : 0.0;

                        _sourceSampleRate.store(srcSr);
                        _totalSourceFrames.store(fileFrames);
                        _durationSeconds.store(duration);

                        NSString *label = FormatLabelFromAudioFileType(fileFmt.mFormatID, cmd.url.pathExtension);
                        if (!_shuttingDown.load(std::memory_order_acquire)) {
                            __weak PulseAudioEngine *weakSelf = self;
                            dispatch_async(dispatch_get_main_queue(), ^{
                                PulseAudioEngine *strongSelf = weakSelf;
                                if (strongSelf) {
                                    strongSelf.sourceFormatLabel = label;
                                }
                            });
                        }

                        // Request hardware sample rate matching to avoid software 44.1 -> 48 kHz SRC on CPU.
                        if (srcSr >= 44100.0 && std::fabs(srcSr - hwSr) > 1.0) {
                            dispatch_async(dispatch_get_main_queue(), ^{
                                NSError *srErr = nil;
                                [[AVAudioSession sharedInstance] setPreferredSampleRate:srcSr error:&srErr];
                            });
                        }

                        // Configure ExtAudioFile client format to interleaved stereo Float32 at hardware sample rate
                        AudioStreamBasicDescription clientFmt{};
                        clientFmt.mSampleRate = hwSr;
                        clientFmt.mFormatID = kAudioFormatLinearPCM;
                        clientFmt.mFormatFlags = kAudioFormatFlagsNativeFloatPacked;
                        clientFmt.mBytesPerPacket = sizeof(float) * 2;
                        clientFmt.mFramesPerPacket = 1;
                        clientFmt.mBytesPerFrame = sizeof(float) * 2;
                        clientFmt.mChannelsPerFrame = 2;
                        clientFmt.mBitsPerChannel = 32;

                        OSStatus setFmtErr = ExtAudioFileSetProperty(openedFile,
                                                                     kExtAudioFileProperty_ClientDataFormat,
                                                                     sizeof(clientFmt),
                                                                     &clientFmt);
                        if (setFmtErr != noErr) {
                            ExtAudioFileDispose(openedFile);
                            continue;
                        }
                        _extFile = openedFile;
                        _currentURL = cmd.url;

                        double initialPos = 0.0;
                        if (cmd.seekSeconds > 0.0) {
                            initialPos = std::clamp(cmd.seekSeconds, 0.0, std::max(0.0, duration));
                            const SInt64 targetFileFrame = static_cast<SInt64>(initialPos * srcSr);
                            ExtAudioFileSeek(_extFile, targetFileFrame);
                        }
                        _seekBaseSeconds.store(initialPos);

                        // Prefill ring buffer before marking ready
                        [self refillRingBufferWithScratch:decodeScratch targetFrames:kHighWatermarkFrames];
                        _audioReady.store(true, std::memory_order_release);
                        if (cmd.autoPlay) {
                            _isPlaying.store(true, std::memory_order_release);
                        }
                    }
                    continue;
                } else if (cmd.type == DecoderCommand::Type::Seek) {
                    if (_extFile) {
                        [self quiesceRenderCallback];
                        const double srcSr = _sourceSampleRate.load();
                        const double duration = _durationSeconds.load();
                        const double clampedSec = std::clamp(cmd.seekSeconds, 0.0, std::max(0.0, duration));
                        const SInt64 targetFileFrame = static_cast<SInt64>(clampedSec * srcSr);

                        ExtAudioFileSeek(_extFile, targetFileFrame);
                        _pipeline.ringBuffer().clear();
                        _pipeline.resetDSPState();
                        _consumedFramesAccum.store(0.0);
                        _seekBaseSeconds.store(clampedSec);
                        _eofReached.store(false);
                        _trackFinishedDispatched.store(false);
        _fadeMultiplier.store(1.0f);

                        [self refillRingBufferWithScratch:decodeScratch targetFrames:kHighWatermarkFrames];
                        _audioReady.store(true, std::memory_order_release);
                    }
                    continue;
                } else if (cmd.type == DecoderCommand::Type::ReconfigureSampleRate) {
                    if (_extFile) {
                        [self quiesceRenderCallback];
                        const double newHwSr = cmd.sampleRate > 8000.0
                            ? cmd.sampleRate
                            : _hardwareSampleRate.load(std::memory_order_relaxed);
                        const double srcSr = _sourceSampleRate.load(std::memory_order_relaxed);
                        const double duration = _durationSeconds.load(std::memory_order_relaxed);
                        const double clampedSec = std::clamp(cmd.seekSeconds, 0.0, std::max(0.0, duration));

                        AudioStreamBasicDescription clientFmt{};
                        clientFmt.mSampleRate = newHwSr;
                        clientFmt.mFormatID = kAudioFormatLinearPCM;
                        clientFmt.mFormatFlags = kAudioFormatFlagsNativeFloatPacked;
                        clientFmt.mBytesPerPacket = sizeof(float) * 2;
                        clientFmt.mFramesPerPacket = 1;
                        clientFmt.mBytesPerFrame = sizeof(float) * 2;
                        clientFmt.mChannelsPerFrame = 2;
                        clientFmt.mBitsPerChannel = 32;

                        OSStatus setErr = ExtAudioFileSetProperty(_extFile,
                                                                  kExtAudioFileProperty_ClientDataFormat,
                                                                  sizeof(clientFmt),
                                                                  &clientFmt);
                        if (setErr != noErr && _currentURL) {
                            ExtAudioFileDispose(_extFile);
                            _extFile = nullptr;
                            ExtAudioFileRef reopened = nullptr;
                            if (ExtAudioFileOpenURL((__bridge CFURLRef)_currentURL, &reopened) == noErr && reopened) {
                                ExtAudioFileSetProperty(reopened,
                                                        kExtAudioFileProperty_ClientDataFormat,
                                                        sizeof(clientFmt),
                                                        &clientFmt);
                                _extFile = reopened;
                            }
                        }

                        if (_extFile) {
                            const SInt64 targetFileFrame = static_cast<SInt64>(clampedSec * srcSr);
                            ExtAudioFileSeek(_extFile, targetFileFrame);

                            _pipeline.ringBuffer().clear();
                            _pipeline.resetDSPState();
                            _consumedFramesAccum.store(0.0, std::memory_order_relaxed);
                            _seekBaseSeconds.store(clampedSec, std::memory_order_relaxed);
                            _eofReached.store(false, std::memory_order_relaxed);
                            _trackFinishedDispatched.store(false, std::memory_order_relaxed);

                            [self refillRingBufferWithScratch:decodeScratch targetFrames:kHighWatermarkFrames];
                            _audioReady.store(true, std::memory_order_release);
                        }
                    }
                    continue;
                }
            }

            // Periodic refill when below low watermark
            if (_extFile && !_eofReached.load(std::memory_order_relaxed)) {
                if (_pipeline.ringBuffer().availableRead() < lowWatermark()) {
                    [self refillRingBufferWithScratch:decodeScratch targetFrames:highWatermark()];
                }
            }

            // Detect end of track when EOF reached and ring buffer is drained
            if (_extFile &&
                _eofReached.load(std::memory_order_acquire) &&
                _isPlaying.load(std::memory_order_relaxed) &&
                _pipeline.ringBuffer().availableRead() < 256 &&
                !_trackFinishedDispatched.exchange(true)) {
                if (!_shuttingDown.load(std::memory_order_acquire)) {
                    __weak PulseAudioEngine *weakSelf = self;
                    dispatch_async(dispatch_get_main_queue(), ^{
                        PulseAudioEngine *strongSelf = weakSelf;
                        if (strongSelf && strongSelf.onTrackFinished) {
                            strongSelf.onTrackFinished();
                        }
                    });
                }
            }
        }
    }
}

- (void)refillRingBufferWithScratch:(std::vector<float> &)scratch targetFrames:(size_t)targetFrames {
    if (!_extFile) return;

    int consecutiveReadErrors = 0;
    while (_pipeline.ringBuffer().availableRead() < targetFrames && !_eofReached.load(std::memory_order_relaxed)) {
        const size_t space = _pipeline.ringBuffer().availableWrite();
        if (space < kDecodeChunkFrames) break;

        UInt32 framesToRead = static_cast<UInt32>(std::min(kDecodeChunkFrames, space));
        AudioBufferList abl{};
        abl.mNumberBuffers = 1;
        abl.mBuffers[0].mNumberChannels = 2;
        abl.mBuffers[0].mDataByteSize = framesToRead * sizeof(float) * 2;
        abl.mBuffers[0].mData = scratch.data();

        OSStatus err = ExtAudioFileRead(_extFile, &framesToRead, &abl);
        if (err != noErr) {
            if (++consecutiveReadErrors >= 3) {
                _eofReached.store(true, std::memory_order_release);
                break;
            }
            continue;
        }
        consecutiveReadErrors = 0;
        if (framesToRead == 0) {
            _eofReached.store(true, std::memory_order_release);
            break;
        }
        _pipeline.ringBuffer().write(scratch.data(), framesToRead);
    }
}

#pragma mark - Transport Controls

- (void)ensureRemoteIOStarted {
    [self activateAudioSession];

    std::lock_guard<std::mutex> ioLock(_remoteIOMutex);
    if (_remoteIO && !_remoteIOStarted) {
        if (AudioOutputUnitStart(_remoteIO) == noErr) {
            _remoteIOStarted = YES;
        }
    }
}

- (BOOL)loadURL:(NSURL *)url startPlaying:(BOOL)autoPlay error:(NSError **)error {
    return [self loadURL:url initialPositionSeconds:0.0 startPlaying:autoPlay error:error];
}

- (BOOL)loadURL:(NSURL *)url
initialPositionSeconds:(double)initialPositionSeconds
   startPlaying:(BOOL)autoPlay
          error:(NSError **)error {
    if (!url || ![[NSFileManager defaultManager] fileExistsAtPath:url.path]) {
        if (error) {
            *error = [NSError errorWithDomain:@"PulseAudioEngine"
                                         code:-1
                                     userInfo:@{NSLocalizedDescriptionKey: @"Audio file not found"}];
        }
        return NO;
    }

    _pauseGeneration.fetch_add(1, std::memory_order_relaxed);
    if (autoPlay) {
        [self ensureRemoteIOStarted];
    }

    {
        std::lock_guard<std::mutex> lock(_cmdMutex);
        _pendingCmd.type = DecoderCommand::Type::Load;
        _pendingCmd.url = url;
        _pendingCmd.seekSeconds = std::max(0.0, initialPositionSeconds);
        _pendingCmd.autoPlay = autoPlay;
        _hasPendingCmd = true;
    }
    _cmdCV.notify_one();
    return YES;
}

- (void)play {
    _pauseGeneration.fetch_add(1, std::memory_order_relaxed);
    [self ensureRemoteIOStarted];
    {
        std::lock_guard<std::mutex> lock(_cmdMutex);
        _isPlaying.store(true, std::memory_order_release);
    }
    _cmdCV.notify_one();
}

- (void)pause {
    _isPlaying.store(false, std::memory_order_release);
    const uint64_t gen = _pauseGeneration.fetch_add(1, std::memory_order_relaxed) + 1;
    __weak PulseAudioEngine *weakSelf = self;
    dispatch_after(dispatch_time(DISPATCH_TIME_NOW, (int64_t)(1.5 * NSEC_PER_SEC)), dispatch_get_main_queue(), ^{
        __strong PulseAudioEngine *strongSelf = weakSelf;
        if (!strongSelf) return;
        if (strongSelf->_pauseGeneration.load(std::memory_order_relaxed) != gen ||
            strongSelf->_isPlaying.load(std::memory_order_relaxed)) {
            return;
        }
        std::lock_guard<std::mutex> ioLock(strongSelf->_remoteIOMutex);
        if (strongSelf->_remoteIO && strongSelf->_remoteIOStarted &&
            !strongSelf->_isPlaying.load(std::memory_order_relaxed)) {
            AudioOutputUnitStop(strongSelf->_remoteIO);
            strongSelf->_remoteIOStarted = NO;
        }
    });
    dispatch_after(dispatch_time(DISPATCH_TIME_NOW, (int64_t)(6.0 * NSEC_PER_SEC)), dispatch_get_main_queue(), ^{
        __strong PulseAudioEngine *strongSelf = weakSelf;
        if (!strongSelf) return;
        if (strongSelf->_pauseGeneration.load(std::memory_order_relaxed) != gen ||
            strongSelf->_isPlaying.load(std::memory_order_relaxed)) {
            return;
        }
        [strongSelf deactivateAudioSessionIfIdle];
    });
}

- (void)stop {
    _isPlaying.store(false, std::memory_order_release);
    _pauseGeneration.fetch_add(1, std::memory_order_relaxed);
    [self deactivateAudioSessionIfIdle];
    {
        std::lock_guard<std::mutex> lock(_cmdMutex);
        _pendingCmd.type = DecoderCommand::Type::Stop;
        _hasPendingCmd = true;
    }
    _cmdCV.notify_one();
}

- (void)seekToSeconds:(double)seconds {
    {
        std::lock_guard<std::mutex> lock(_cmdMutex);
        _pendingCmd.type = DecoderCommand::Type::Seek;
        _pendingCmd.seekSeconds = seconds;
        _hasPendingCmd = true;
    }
    _cmdCV.notify_one();
}

#pragma mark - Properties

- (BOOL)isPlaying {
    return _isPlaying.load(std::memory_order_relaxed);
}

- (double)currentPositionSeconds {
    const double hwSr = _hardwareSampleRate.load(std::memory_order_relaxed);
    const double base = _seekBaseSeconds.load(std::memory_order_relaxed);
    const double consumed = _consumedFramesAccum.load(std::memory_order_relaxed);
    const double pos = base + (hwSr > 0 ? (consumed / hwSr) : 0.0);
    const double dur = _durationSeconds.load(std::memory_order_relaxed);
    return dur > 0 ? std::min(pos, dur) : pos;
}

- (double)durationSeconds {
    return _durationSeconds.load(std::memory_order_relaxed);
}

- (double)hardwareSampleRate {
    return _hardwareSampleRate.load(std::memory_order_relaxed);
}

- (double)sourceSampleRate {
    return _sourceSampleRate.load(std::memory_order_relaxed);
}

- (AUAudioUnit *)auv3AudioUnit {
    return _auv3Guard ? _auv3Guard.audioUnit : nil;
}

- (BOOL)isUsingAUv3Compressor {
    if (_requestedCompMode.load(std::memory_order_relaxed) != PulseCompressorModeAUv3) {
        return NO;
    }
    if (!_rtState) return NO;
    return _rtState->auReady.load(std::memory_order_relaxed) &&
           !_rtState->useFallbackCompressor.load(std::memory_order_relaxed);
}

- (BOOL)isUsingFallbackCompressor {
    if (!_rtState) return YES;
    return _rtState->useFallbackCompressor.load(std::memory_order_relaxed) ||
           !_rtState->auReady.load(std::memory_order_relaxed);
}

#pragma mark - DSP Parameter Setters

- (void)setSpeed:(float)speed {
    _pipeline.setSpeed(speed);
}

- (void)setReplayGainDb:(float)gainDb {
    _pipeline.setReplayGainDb(gainDb);
}

- (void)setFadeMultiplier:(float)multiplier {
    _fadeMultiplier.store(std::clamp(multiplier, 0.0f, 1.0f), std::memory_order_relaxed);
}

- (void)syncAUv3DesiredState {
    if (!_auv3Guard) return;
    const BOOL desired = (_requestedCompMode.load(std::memory_order_relaxed) == PulseCompressorModeAUv3) &&
                         !_compressorBypass.load(std::memory_order_relaxed) &&
                         !_globalBypass.load(std::memory_order_relaxed);
    [_auv3Guard setDesired:desired];
}

- (void)setCompressorMode:(PulseCompressorMode)mode {
    _requestedCompMode.store((int)mode, std::memory_order_relaxed);
    [self syncAUv3DesiredState];
}

- (void)setCompressorPreset:(NSInteger)presetIndex {
    _pipeline.setCompressorPreset(static_cast<pulsedsp::CompressorPreset>(presetIndex));
}

- (void)setCompressorThresholdDb:(float)thresholdDb
                           ratio:(float)ratio
                        attackMs:(float)attackMs
                       releaseMs:(float)releaseMs
                             mix:(float)mix {
    _pipeline.setCompressorParams(thresholdDb, ratio, attackMs, releaseMs, mix);
}

- (void)setCompressorBypass:(BOOL)bypass {
    _compressorBypass.store(bypass != NO, std::memory_order_relaxed);
    _pipeline.setCompressorBypass(bypass);
    [self syncAUv3DesiredState];
}

- (void)setCompressorOutputGainDb:(float)gainDb {
    _pipeline.setCompressorOutputGainDb(gainDb);
}

- (void)setCompressorMakeupDb:(float)makeupDb {
    _pipeline.setCompressorMakeupDb(makeupDb);
}

- (void)setCompressorSidechainHpfHz:(float)hz {
    _pipeline.setCompressorSidechainHpfHz(hz);
}

- (float)compressorGainReductionDb {
    return _pipeline.getCompressorGainReductionDb();
}

- (void)setPeakMeterEnabled:(BOOL)enabled {
    _pipeline.setPeakMeterEnabled(enabled != NO);
}

- (float)outputPeakDb {
    return _pipeline.getOutputPeakDb();
}

- (void)setPostEqOutputGainDb:(float)gainDb {
    _pipeline.setPostEqOutputGainDb(gainDb);
}

- (void)setEQBypass:(BOOL)bypass {
    _pipeline.setEQBypass(bypass);
}

- (void)setEQBand:(NSInteger)bandIndex gainDb:(float)gainDb {
    if (bandIndex >= 0) {
        _pipeline.setEQBandGain(static_cast<size_t>(bandIndex), gainDb);
    }
}

- (void)setGlobalBypass:(BOOL)bypass {
    _globalBypass.store(bypass != NO, std::memory_order_relaxed);
    _pipeline.setGlobalBypass(bypass);
    [self syncAUv3DesiredState];
}

- (void)setLimiterEnabled:(BOOL)enabled {
    _pipeline.setLimiterEnabled(enabled);
}

- (void)setStereoWidth:(float)width {
    _pipeline.setStereoWidth(width);
}

- (void)setBassMonoHz:(float)hz {
    _pipeline.setBassMonoHz(hz);
}

- (void)setBalanceDb:(float)db {
    _pipeline.setBalanceDb(db);
}

- (void)setCrossfeedLevel:(float)level {
    _pipeline.setCrossfeedLevel(level);
}

- (void)setAutoGainMatch:(BOOL)enabled {
    _pipeline.setAutoGainMatch(enabled);
}

#pragma mark - AUv3 RoughRider3 Hosting (Out-of-Process via AUv3LifecycleGuard)

- (void)refreshAUv3AvailabilityWithCompletion:(void (^)(PulseAUv3Status))completion {
    if (!_auv3Guard) {
        dispatch_async(dispatch_get_main_queue(), ^{
            self.auv3Status = PulseAUv3StatusNotChecked;
            if (completion) completion(PulseAUv3StatusNotChecked);
        });
        return;
    }

    __weak PulseAudioEngine *weakSelf = self;
    [_auv3Guard checkAvailabilityWithoutInstantiating:^(NSInteger status) {
        dispatch_async(dispatch_get_main_queue(), ^{
            __strong PulseAudioEngine *strongSelf = weakSelf;
            PulseAUv3Status typedStatus = static_cast<PulseAUv3Status>(status);
            if (strongSelf) {
                strongSelf.auv3Status = typedStatus;
            }
            if (completion) {
                completion(typedStatus);
            }
        });
    }];
}

- (void)saveAUv3StateSnapshot {
    [_auv3Guard captureFullStateSnapshot];
}

@end
