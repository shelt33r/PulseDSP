#import "PulseAudioEngine.h"
#import "PulseDSP/DSPPipeline.hpp"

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
        Stop,
        Quit
    };
    Type type{Type::None};
    NSURL *url{nil};
    double seekSeconds{0.0};
    bool autoPlay{false};
};
} // namespace

@interface PulseAudioEngine () {
    pulsedsp::DSPPipeline _pipeline;

    AudioComponentInstance _remoteIO;
    BOOL _remoteIOStarted;

    // Pre-allocated real-time scratch buffers (never resized in AURenderCallback)
    std::vector<float> _rtInterleaved;
    std::vector<float> _rtLeft;
    std::vector<float> _rtRight;

    // Atomic playback & DSP state read by AURenderCallback
    std::atomic<bool> _isPlaying;
    std::atomic<bool> _audioReady;
    std::atomic<double> _sourceSampleRate;
    std::atomic<double> _hardwareSampleRate;
    std::atomic<int64_t> _totalSourceFrames;
    std::atomic<double> _consumedFramesAccum;
    std::atomic<double> _seekBaseSeconds;
    std::atomic<double> _durationSeconds;
    std::atomic<bool> _eofReached;
    std::atomic<bool> _trackFinishedDispatched;

    // AUv3 RoughRider3 real-time state
    AUAudioUnit *_auv3Unit;
    AURenderBlock _auv3RenderBlock;
    std::atomic<bool> _auv3Ready;
    std::atomic<int> _requestedCompMode; // 0 = BuiltIn, 1 = AUv3

    // Background decoder thread & command synchronization
    std::thread _decoderThread;
    std::mutex _cmdMutex;
    std::condition_variable _cmdCV;
    DecoderCommand _pendingCmd;
    bool _hasPendingCmd;
    ExtAudioFileRef _extFile;
    int64_t _decoderFileFramePos;
}

@property (nonatomic, readwrite) double actualIOBufferMs;
@property (nonatomic, copy, readwrite) NSString *sourceFormatLabel;
@property (nonatomic, readwrite) PulseAUv3Status auv3Status;

- (OSStatus)renderFrames:(UInt32)inNumberFrames
              timeStamp:(const AudioTimeStamp *)inTimeStamp
                 ioData:(AudioBufferList *)ioData;
- (void)decoderThreadMain;

@end

static OSStatus PulseRemoteIORenderCallback(void *inRefCon,
                                            AudioUnitRenderActionFlags *ioActionFlags,
                                            const AudioTimeStamp *inTimeStamp,
                                            UInt32 inBusNumber,
                                            UInt32 inNumberFrames,
                                            AudioBufferList *ioData) {
    (void)ioActionFlags;
    (void)inBusNumber;
    PulseAudioEngine *engine = (__bridge PulseAudioEngine *)inRefCon;
    return [engine renderFrames:inNumberFrames timeStamp:inTimeStamp ioData:ioData];
}

@implementation PulseAudioEngine

- (instancetype)init {
    self = [super init];
    if (self) {
        _rtInterleaved.assign(kMaxFramesPerSlice * 2, 0.0f);
        _rtLeft.assign(kMaxFramesPerSlice, 0.0f);
        _rtRight.assign(kMaxFramesPerSlice, 0.0f);

        _isPlaying.store(false);
        _audioReady.store(false);
        _sourceSampleRate.store(44100.0);
        _hardwareSampleRate.store(48000.0);
        _totalSourceFrames.store(0);
        _consumedFramesAccum.store(0.0);
        _seekBaseSeconds.store(0.0);
        _durationSeconds.store(0.0);
        _eofReached.store(false);
        _trackFinishedDispatched.store(false);

        _auv3Ready.store(false);
        _requestedCompMode.store(PulseCompressorModeAUv3);
        _hasPendingCmd = false;
        _extFile = nullptr;
        _decoderFileFramePos = 0;

        _sourceFormatLabel = @"PCM";
        _auv3Status = PulseAUv3StatusNotChecked;

        [self setupAudioSession];
        [self setupRemoteIO];
        [self startDecoderThread];
        [self refreshAUv3AvailabilityWithCompletion:nil];
    }
    return self;
}

- (void)dealloc {
    [self shutdown];
}

- (void)shutdown {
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
        if (_remoteIOStarted) {
            AudioOutputUnitStop(_remoteIO);
            _remoteIOStarted = NO;
        }
        AudioUnitUninitialize(_remoteIO);
        AudioComponentInstanceDispose(_remoteIO);
        _remoteIO = nullptr;
    }

    if (_auv3Unit) {
        [_auv3Unit deallocateRenderResources];
        _auv3Unit = nil;
        _auv3RenderBlock = nil;
        _auv3Ready.store(false);
    }
}

#pragma mark - Audio Session & RemoteIO

- (void)setupAudioSession {
    AVAudioSession *session = [AVAudioSession sharedInstance];
    NSError *err = nil;
    [session setCategory:AVAudioSessionCategoryPlayback mode:AVAudioSessionModeDefault options:0 error:&err];
    [session setPreferredIOBufferDuration:0.023 error:&err];
    [session setActive:YES error:&err];

    double sr = session.sampleRate > 8000.0 ? session.sampleRate : 48000.0;
    _hardwareSampleRate.store(sr);
    _pipeline.setSampleRate(sr);
    self.actualIOBufferMs = session.IOBufferDuration * 1000.0;

    NSNotificationCenter *nc = [NSNotificationCenter defaultCenter];
    [nc addObserver:self
           selector:@selector(handleInterruption:)
               name:AVAudioSessionInterruptionNotification
             object:session];
    [nc addObserver:self
           selector:@selector(handleRouteChange:)
               name:AVAudioSessionRouteChangeNotification
             object:session];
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

- (void)updateBufferDurationForBackground:(BOOL)isBackground {
    AVAudioSession *session = [AVAudioSession sharedInstance];
    NSError *err = nil;
    NSTimeInterval target = isBackground ? 0.150 : 0.023;
    [session setPreferredIOBufferDuration:target error:&err];

    double actualSr = session.sampleRate > 8000.0 ? session.sampleRate : _hardwareSampleRate.load();
    if (std::fabs(actualSr - _hardwareSampleRate.load()) > 1.0) {
        _hardwareSampleRate.store(actualSr);
        _pipeline.setSampleRate(actualSr);
    }
    self.actualIOBufferMs = session.IOBufferDuration * 1000.0;
}

- (void)handleInterruption:(NSNotification *)note {
    NSDictionary *info = note.userInfo;
    AVAudioSessionInterruptionType type = (AVAudioSessionInterruptionType)[info[AVAudioSessionInterruptionTypeKey] unsignedIntegerValue];
    if (type == AVAudioSessionInterruptionTypeBegan) {
        [self pause];
        if (self.onPlaybackStateChanged) {
            dispatch_async(dispatch_get_main_queue(), ^{
                if (self.onPlaybackStateChanged) self.onPlaybackStateChanged(NO);
            });
        }
    } else if (type == AVAudioSessionInterruptionTypeEnded) {
        NSUInteger options = [info[AVAudioSessionInterruptionOptionKey] unsignedIntegerValue];
        if (options & AVAudioSessionInterruptionOptionShouldResume) {
            [self play];
            if (self.onPlaybackStateChanged) {
                dispatch_async(dispatch_get_main_queue(), ^{
                    if (self.onPlaybackStateChanged) self.onPlaybackStateChanged(YES);
                });
            }
        }
    }
}

- (void)handleRouteChange:(NSNotification *)note {
    NSDictionary *info = note.userInfo;
    AVAudioSessionRouteChangeReason reason = (AVAudioSessionRouteChangeReason)[info[AVAudioSessionRouteChangeReasonKey] unsignedIntegerValue];
    if (reason == AVAudioSessionRouteChangeReasonOldDeviceUnavailable) {
        [self pause];
        dispatch_async(dispatch_get_main_queue(), ^{
            if (self.onRoutePaused) self.onRoutePaused();
            if (self.onPlaybackStateChanged) self.onPlaybackStateChanged(NO);
        });
    }
}

#pragma mark - Real-Time Render Callback (NO locks, NO malloc, NO ObjC, NO I/O)

- (OSStatus)renderFrames:(UInt32)inNumberFrames
              timeStamp:(const AudioTimeStamp *)inTimeStamp
                 ioData:(AudioBufferList *)ioData {
    if (!ioData || ioData->mNumberBuffers < 2) {
        return noErr;
    }

    float *outL = static_cast<float *>(ioData->mBuffers[0].mData);
    float *outR = static_cast<float *>(ioData->mBuffers[1].mData);
    if (!outL || !outR) {
        return noErr;
    }

    const UInt32 frames = std::min<UInt32>(inNumberFrames, kMaxFramesPerSlice);

    if (!_isPlaying.load(std::memory_order_relaxed) ||
        !_audioReady.load(std::memory_order_acquire)) {
        std::memset(outL, 0, frames * sizeof(float));
        std::memset(outR, 0, frames * sizeof(float));
        return noErr;
    }

    double consumedSourceFrames = 0.0;
    const size_t produced = _pipeline.renderPreCompressor(_rtInterleaved.data(), frames, consumedSourceFrames);

    if (consumedSourceFrames > 0.0) {
        double prev = _consumedFramesAccum.load(std::memory_order_relaxed);
        _consumedFramesAccum.store(prev + consumedSourceFrames, std::memory_order_relaxed);
    }

    if (produced == 0 && _eofReached.load(std::memory_order_acquire)) {
        std::memset(outL, 0, frames * sizeof(float));
        std::memset(outR, 0, frames * sizeof(float));
        return noErr;
    }

    const bool wantAUv3 = (_requestedCompMode.load(std::memory_order_relaxed) == PulseCompressorModeAUv3);
    const bool useAUv3 = wantAUv3 &&
                         _auv3Ready.load(std::memory_order_acquire) &&
                         (_auv3RenderBlock != nil) &&
                         !_pipeline.compressorBypass();

    if (useAUv3) {
        // De-interleave into pre-allocated L/R buffers
        for (UInt32 i = 0; i < frames; ++i) {
            _rtLeft[i] = _rtInterleaved[i * 2];
            _rtRight[i] = _rtInterleaved[i * 2 + 1];
        }

        float *inL = _rtLeft.data();
        float *inR = _rtRight.data();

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

        AURenderPullInputBlock pullBlock = ^OSStatus(AudioUnitRenderActionFlags *actionFlags,
                                                     const AudioTimeStamp *timestamp,
                                                     AUAudioFrameCount frameCount,
                                                     NSInteger inputBusNumber,
                                                     AudioBufferList *inputData) {
            (void)actionFlags;
            (void)timestamp;
            (void)inputBusNumber;
            if (!inputData || inputData->mNumberBuffers < 2) return noErr;
            const UInt32 n = std::min<UInt32>(frameCount, frames);
            if (inputData->mBuffers[0].mData) {
                std::memcpy(inputData->mBuffers[0].mData, inL, n * sizeof(float));
            }
            if (inputData->mBuffers[1].mData) {
                std::memcpy(inputData->mBuffers[1].mData, inR, n * sizeof(float));
            }
            return noErr;
        };

        AudioUnitRenderActionFlags flags = 0;
        OSStatus auErr = _auv3RenderBlock(&flags, inTimeStamp, frames, 0, reinterpret_cast<AudioBufferList *>(&stereoOut), pullBlock);
        if (auErr == noErr) {
            // Re-interleave AUv3 output back to _rtInterleaved
            for (UInt32 i = 0; i < frames; ++i) {
                _rtInterleaved[i * 2] = outL[i];
                _rtInterleaved[i * 2 + 1] = outR[i];
            }
        } else {
            _pipeline.processBuiltInCompressor(_rtInterleaved.data(), frames);
        }
    } else {
        _pipeline.processBuiltInCompressor(_rtInterleaved.data(), frames);
    }

    _pipeline.processPostCompressor(_rtInterleaved.data(), frames);

    // De-interleave final DSP output to RemoteIO non-interleaved buffers
    for (UInt32 i = 0; i < frames; ++i) {
        outL[i] = _rtInterleaved[i * 2];
        outR[i] = _rtInterleaved[i * 2 + 1];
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
                    const bool needMoreData = (_extFile != nullptr) &&
                                              !_eofReached.load(std::memory_order_relaxed) &&
                                              (_pipeline.ringBuffer().availableRead() < kLowWatermarkFrames);
                    if (!needMoreData) {
                        bool *hasPendingPtr = &_hasPendingCmd;
                        _cmdCV.wait_for(lock, std::chrono::milliseconds(250), [hasPendingPtr]() {
                            return *hasPendingPtr;
                        });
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
                    break;
                } else if (cmd.type == DecoderCommand::Type::Stop) {
                    _audioReady.store(false, std::memory_order_release);
                    _isPlaying.store(false, std::memory_order_release);
                    if (_extFile) {
                        ExtAudioFileDispose(_extFile);
                        _extFile = nullptr;
                    }
                    _pipeline.ringBuffer().clear();
                    _pipeline.resetDSPState();
                    _consumedFramesAccum.store(0.0);
                    _seekBaseSeconds.store(0.0);
                    _eofReached.store(false);
                    continue;
                } else if (cmd.type == DecoderCommand::Type::Load) {
                    _audioReady.store(false, std::memory_order_release);
                    if (_extFile) {
                        ExtAudioFileDispose(_extFile);
                        _extFile = nullptr;
                    }
                    _pipeline.ringBuffer().clear();
                    _pipeline.resetDSPState();
                    _consumedFramesAccum.store(0.0);
                    _seekBaseSeconds.store(0.0);
                    _eofReached.store(false);
                    _trackFinishedDispatched.store(false);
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
                        dispatch_async(dispatch_get_main_queue(), ^{
                            self.sourceFormatLabel = label;
                        });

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

                        ExtAudioFileSetProperty(openedFile,
                                                kExtAudioFileProperty_ClientDataFormat,
                                                sizeof(clientFmt),
                                                &clientFmt);
                        _extFile = openedFile;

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
                        _audioReady.store(false, std::memory_order_release);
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

                        [self refillRingBufferWithScratch:decodeScratch targetFrames:kHighWatermarkFrames];
                        _audioReady.store(true, std::memory_order_release);
                    }
                    continue;
                }
            }

            // Periodic refill when below low watermark
            if (_extFile && !_eofReached.load(std::memory_order_relaxed)) {
                if (_pipeline.ringBuffer().availableRead() < kLowWatermarkFrames) {
                    [self refillRingBufferWithScratch:decodeScratch targetFrames:kHighWatermarkFrames];
                }
            }

            // Detect end of track when EOF reached and ring buffer is drained
            if (_extFile &&
                _eofReached.load(std::memory_order_acquire) &&
                _isPlaying.load(std::memory_order_relaxed) &&
                _pipeline.ringBuffer().availableRead() < 256 &&
                !_trackFinishedDispatched.exchange(true)) {
                dispatch_async(dispatch_get_main_queue(), ^{
                    if (self.onTrackFinished) {
                        self.onTrackFinished();
                    }
                });
            }
        }
    }
}

- (void)refillRingBufferWithScratch:(std::vector<float> &)scratch targetFrames:(size_t)targetFrames {
    if (!_extFile) return;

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
        if (err != noErr || framesToRead == 0) {
            _eofReached.store(true, std::memory_order_release);
            break;
        }
        _pipeline.ringBuffer().write(scratch.data(), framesToRead);
    }
}

#pragma mark - Transport Controls

- (BOOL)loadURL:(NSURL *)url startPlaying:(BOOL)autoPlay error:(NSError **)error {
    if (!url || ![[NSFileManager defaultManager] fileExistsAtPath:url.path]) {
        if (error) {
            *error = [NSError errorWithDomain:@"PulseAudioEngine"
                                         code:-1
                                     userInfo:@{NSLocalizedDescriptionKey: @"Audio file not found"}];
        }
        return NO;
    }

    if (_remoteIO && !_remoteIOStarted) {
        OSStatus startErr = AudioOutputUnitStart(_remoteIO);
        if (startErr == noErr) {
            _remoteIOStarted = YES;
        }
    }

    {
        std::lock_guard<std::mutex> lock(_cmdMutex);
        _pendingCmd.type = DecoderCommand::Type::Load;
        _pendingCmd.url = url;
        _pendingCmd.autoPlay = autoPlay;
        _hasPendingCmd = true;
    }
    _cmdCV.notify_one();
    return YES;
}

- (void)play {
    if (_remoteIO && !_remoteIOStarted) {
        if (AudioOutputUnitStart(_remoteIO) == noErr) {
            _remoteIOStarted = YES;
        }
    }
    _isPlaying.store(true, std::memory_order_release);
    _cmdCV.notify_one();
}

- (void)pause {
    _isPlaying.store(false, std::memory_order_release);
}

- (void)stop {
    _isPlaying.store(false, std::memory_order_release);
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
    return _auv3Unit;
}

- (BOOL)isUsingAUv3Compressor {
    return (_requestedCompMode.load(std::memory_order_relaxed) == PulseCompressorModeAUv3) &&
           _auv3Ready.load(std::memory_order_relaxed);
}

#pragma mark - DSP Parameter Setters

- (void)setSpeed:(float)speed {
    _pipeline.setSpeed(speed);
}

- (void)setCompressorMode:(PulseCompressorMode)mode {
    _requestedCompMode.store((int)mode, std::memory_order_relaxed);
    if (mode == PulseCompressorModeAUv3 && !_auv3Ready.load()) {
        [self refreshAUv3AvailabilityWithCompletion:nil];
    }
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
    _pipeline.setCompressorBypass(bypass);
}

- (void)setCompressorOutputGainDb:(float)gainDb {
    _pipeline.setCompressorOutputGainDb(gainDb);
}

- (void)setEQBypass:(BOOL)bypass {
    _pipeline.setEQBypass(bypass);
}

- (void)setEQBand:(NSInteger)bandIndex gainDb:(float)gainDb {
    if (bandIndex >= 0) {
        _pipeline.setEQBandGain(static_cast<size_t>(bandIndex), gainDb);
    }
}

- (void)setLimiterEnabled:(BOOL)enabled {
    _pipeline.setLimiterEnabled(enabled);
}

#pragma mark - AUv3 RoughRider3 Hosting (In-Process)

- (void)refreshAUv3AvailabilityWithCompletion:(void (^)(PulseAUv3Status))completion {
    if (_auv3Ready.load() && _auv3Unit != nil) {
        self.auv3Status = PulseAUv3StatusAvailable;
        if (completion) completion(PulseAUv3StatusAvailable);
        return;
    }

    AudioComponentDescription searchDesc{};
    searchDesc.componentType = kAudioUnitType_Effect;
    searchDesc.componentSubType = 0;
    searchDesc.componentManufacturer = 0;
    searchDesc.componentFlags = 0;
    searchDesc.componentFlagsMask = 0;

    NSArray<AVAudioUnitComponent *> *components = [[AVAudioUnitComponentManager sharedAudioUnitComponentManager] componentsMatchingDescription:searchDesc];
    AVAudioUnitComponent *found = nil;

    for (AVAudioUnitComponent *comp in components) {
        NSString *name = comp.name.lowercaseString;
        NSString *mfg = comp.manufacturerName.lowercaseString;
        if ([name containsString:@"roughrider"] || ([mfg containsString:@"audio damage"] && [name containsString:@"rough"])) {
            found = comp;
            break;
        }
    }

    if (!found) {
        dispatch_async(dispatch_get_main_queue(), ^{
            self.auv3Status = PulseAUv3StatusNotInstalled;
            if (completion) completion(PulseAUv3StatusNotInstalled);
        });
        return;
    }

    AudioComponentDescription targetDesc = found.audioComponentDescription;
    [AUAudioUnit instantiateWithComponentDescription:targetDesc
                                             options:kAudioComponentInstantiation_LoadOutOfProcess
                                   completionHandler:^(AUAudioUnit * _Nullable audioUnit, NSError * _Nullable error) {
        if (error || !audioUnit) {
            dispatch_async(dispatch_get_main_queue(), ^{
                self.auv3Status = PulseAUv3StatusLoadFailed;
                if (completion) completion(PulseAUv3StatusLoadFailed);
            });
            return;
        }

        const double sr = self->_hardwareSampleRate.load();
        AVAudioFormat *stereoFormat = [[AVAudioFormat alloc] initStandardFormatWithSampleRate:sr channels:2];
        NSError *fmtErr = nil;
        if (audioUnit.inputBusses.count > 0) {
            [audioUnit.inputBusses[0] setFormat:stereoFormat error:&fmtErr];
        }
        if (audioUnit.outputBusses.count > 0) {
            [audioUnit.outputBusses[0] setFormat:stereoFormat error:&fmtErr];
        }
        audioUnit.maximumFramesToRender = kMaxFramesPerSlice;

        NSError *allocErr = nil;
        BOOL ok = [audioUnit allocateRenderResourcesAndReturnError:&allocErr];
        if (!ok || allocErr) {
            dispatch_async(dispatch_get_main_queue(), ^{
                self.auv3Status = PulseAUv3StatusLoadFailed;
                if (completion) completion(PulseAUv3StatusLoadFailed);
            });
            return;
        }

        self->_auv3Unit = audioUnit;
        self->_auv3RenderBlock = audioUnit.renderBlock;
        self->_auv3Ready.store(self->_auv3RenderBlock != nil, std::memory_order_release);

        dispatch_async(dispatch_get_main_queue(), ^{
            self.auv3Status = self->_auv3Ready.load() ? PulseAUv3StatusAvailable : PulseAUv3StatusLoadFailed;
            if (completion) completion(self.auv3Status);
        });
    }];
}

@end
