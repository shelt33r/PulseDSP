#import "AUv3LifecycleGuard.h"
#import "PulseAudioEngine.h"

#import <UIKit/UIKit.h>
#import <algorithm>
#import <chrono>
#import <cmath>
#import <cstring>
#import <thread>
#import <unistd.h>
#import <vector>

namespace {
constexpr uint32_t kMaxConsecutiveRestartFailures = 3;
constexpr UInt32 kProbeRenderFrames = 256;
constexpr int kProbeRenderBlockCount = 3;
} // namespace

@interface AUv3LifecycleGuard () {
    pulsedsp_ios::AUv3RTState _rtState;
    dispatch_queue_t _controlQueue;
    dispatch_source_t _restartSource;

    AUAudioUnit *_activeUnit;
    AURenderBlock _activeRenderBlock;
    NSDictionary<NSString *, id> *_savedFullState;
    AUParameterObserverToken _parameterObserverToken;

    double _sampleRate;
    UInt32 _maxFramesPerSlice;
    BOOL _isShuttingDown;
    BOOL _isInstantiating;
    BOOL _isDesired;
    uint32_t _consecutiveRestartFailures;
}

@property (nonatomic, readwrite) NSInteger status;

@end

@implementation AUv3LifecycleGuard

- (instancetype)initWithInitialSampleRate:(double)sampleRate
                       maxFramesPerSlice:(UInt32)maxFrames {
    self = [super init];
    if (self) {
        _sampleRate = sampleRate > 8000.0 ? sampleRate : 48000.0;
        _maxFramesPerSlice = maxFrames > 0 ? maxFrames : 16384;
        _status = PulseAUv3StatusNotChecked;
        _isShuttingDown = NO;
        _isInstantiating = NO;
        _isDesired = NO;
        _consecutiveRestartFailures = 0;

        NSData *persisted = [[NSUserDefaults standardUserDefaults] dataForKey:@"PulseDSP.RoughRider3.FullState.v1"];
        if (persisted) {
            id plist = [NSPropertyListSerialization propertyListWithData:persisted
                                                                 options:NSPropertyListImmutable
                                                                  format:nil
                                                                   error:nil];
            if ([plist isKindOfClass:[NSDictionary class]] && [(NSDictionary *)plist count] > 0) {
                _savedFullState = [(NSDictionary *)plist copy];
            }
        }

        _controlQueue = dispatch_queue_create("dev.shelt33r.PulseDSP.auv3Control", DISPATCH_QUEUE_SERIAL);
        _restartSource = dispatch_source_create(DISPATCH_SOURCE_TYPE_DATA_OR, 0, 0, _controlQueue);
        _rtState.restartTrigger = _restartSource;

        __weak AUv3LifecycleGuard *weakSelf = self;
        dispatch_source_set_event_handler(_restartSource, ^{
            AUv3LifecycleGuard *strongSelf = weakSelf;
            if (!strongSelf) return;
            [strongSelf handleAsyncRestartRequestOnControlQueue];
        });
        dispatch_resume(_restartSource);

        [self registerNotifications];
    }
    return self;
}

- (void)dealloc {
    [self shutdown];
}

- (pulsedsp_ios::AUv3RTState *)rtState {
    return &_rtState;
}

- (AUAudioUnit *)audioUnit {
    __block AUAudioUnit *unit = nil;
    if (_controlQueue && !_isShuttingDown) {
        dispatch_sync(_controlQueue, ^{
            unit = self->_activeUnit;
        });
    }
    return unit;
}

- (AURenderBlock)renderBlock {
    return _activeRenderBlock;
}

- (void)shutdown {
    if (_isShuttingDown) return;
    _isShuttingDown = YES;

    [[NSNotificationCenter defaultCenter] removeObserver:self];

    _rtState.auReady.store(false, std::memory_order_release);
    _rtState.activeRenderBlockPtr.store(nullptr, std::memory_order_release);
    _rtState.useFallbackCompressor.store(true, std::memory_order_release);
    _rtState.restartTrigger = nullptr;

    if (_restartSource) {
        dispatch_source_cancel(_restartSource);
        _restartSource = nil;
    }

    if (_controlQueue) {
        dispatch_sync(_controlQueue, ^{
            [self teardownActiveUnitLocked];
        });
    }
}

#pragma mark - Notifications

- (void)registerNotifications {
    NSNotificationCenter *nc = [NSNotificationCenter defaultCenter];
    AVAudioSession *session = [AVAudioSession sharedInstance];

    [nc addObserver:self
           selector:@selector(handleAudioSessionInterruption:)
               name:AVAudioSessionInterruptionNotification
             object:session];

    [nc addObserver:self
           selector:@selector(handleAudioSessionRouteChange:)
               name:AVAudioSessionRouteChangeNotification
             object:session];

    [nc addObserver:self
           selector:@selector(handleComponentInstanceInvalidation:)
               name:(__bridge NSString *)kAudioComponentInstanceInvalidationNotification
             object:nil];

    [nc addObserver:self
           selector:@selector(handleAppWillBackground:)
               name:UIApplicationDidEnterBackgroundNotification
             object:nil];
}

- (void)handleAppWillBackground:(NSNotification *)note {
    (void)note;
    [self captureFullStateSnapshot];
}

- (void)handleAudioSessionInterruption:(NSNotification *)note {
    if (_isShuttingDown) return;
    NSDictionary *info = note.userInfo;
    AVAudioSessionInterruptionType type =
        (AVAudioSessionInterruptionType)[info[AVAudioSessionInterruptionTypeKey] unsignedIntegerValue];

    if (type == AVAudioSessionInterruptionTypeBegan) {
        [self captureFullStateSnapshot];
        if (self.onInterruptionBegan) {
            self.onInterruptionBegan();
        }
    } else if (type == AVAudioSessionInterruptionTypeEnded) {
        NSUInteger options = [info[AVAudioSessionInterruptionOptionKey] unsignedIntegerValue];
        const BOOL shouldResume = (options & AVAudioSessionInterruptionOptionShouldResume) != 0;

        AVAudioSession *session = [AVAudioSession sharedInstance];
        NSError *err = nil;
        [session setCategory:AVAudioSessionCategoryPlayback
                        mode:AVAudioSessionModeDefault
                     options:0
                       error:&err];
        [session setActive:YES error:&err];

        const double sr = session.sampleRate > 8000.0 ? session.sampleRate : _sampleRate;
        dispatch_async(_controlQueue, ^{
            if (self->_isShuttingDown || !self->_isDesired) return;
            if (self->_activeUnit) {
                [self reconfigureUnitOnControlQueueWithSampleRate:sr];
            } else {
                self->_consecutiveRestartFailures = 0;
                [self instantiateRoughRiderOnControlQueueWithCompletion:nil];
            }
        });

        if (self.onInterruptionEnded) {
            self.onInterruptionEnded(shouldResume);
        }
    }
}

- (void)handleAudioSessionRouteChange:(NSNotification *)note {
    if (_isShuttingDown) return;
    NSDictionary *info = note.userInfo;
    AVAudioSessionRouteChangeReason reason =
        (AVAudioSessionRouteChangeReason)[info[AVAudioSessionRouteChangeReasonKey] unsignedIntegerValue];

    AVAudioSession *session = [AVAudioSession sharedInstance];
    const double newSr = session.sampleRate > 8000.0 ? session.sampleRate : _sampleRate;
    const double newBufferMs = session.IOBufferDuration * 1000.0;

    if (self.onRouteChanged) {
        self.onRouteChanged(reason, newSr, newBufferMs);
    }

    const BOOL shouldReconfigure =
        (std::fabs(newSr - _sampleRate) > 1.0) ||
        (reason == AVAudioSessionRouteChangeReasonNewDeviceAvailable) ||
        (reason == AVAudioSessionRouteChangeReasonOldDeviceUnavailable) ||
        (reason == AVAudioSessionRouteChangeReasonOverride) ||
        (reason == AVAudioSessionRouteChangeReasonRouteConfigurationChange);

    if (shouldReconfigure) {
        // Reallocate render resources on sample-rate / buffer / BT route changes
        [self reconfigureForSampleRate:newSr];
    }
}

- (void)handleComponentInstanceInvalidation:(NSNotification *)note {
    if (_isShuttingDown) return;
    id invalidatedObj = note.object;

    // Immediately switch audio to built-in C++ compressor before touching controlQueue
    _rtState.auReady.store(false, std::memory_order_release);
    _rtState.activeRenderBlockPtr.store(nullptr, std::memory_order_release);
    _rtState.useFallbackCompressor.store(true, std::memory_order_release);

    dispatch_async(_controlQueue, ^{
        if (self->_isShuttingDown) return;
        if (invalidatedObj && self->_activeUnit && invalidatedObj != self->_activeUnit) {
            return;
        }
        [self teardownActiveUnitLocked];
        if (!self->_isDesired) {
            return;
        }
        [self publishStatusOnMain:PulseAUv3StatusLoadFailed unit:nil renderBlock:nil];
        self->_consecutiveRestartFailures = 0;
        [self instantiateRoughRiderOnControlQueueWithCompletion:nil];
    });
}

#pragma mark - Public Control Methods

- (void)refreshOrInstantiateWithCompletion:(void (^)(NSInteger))completion {
    if (_isShuttingDown) {
        if (completion) completion(PulseAUv3StatusLoadFailed);
        return;
    }
    dispatch_async(_controlQueue, ^{
        if (self->_isShuttingDown) {
            if (completion) {
                dispatch_async(dispatch_get_main_queue(), ^{ completion(PulseAUv3StatusLoadFailed); });
            }
            return;
        }
        if (self->_activeUnit && self->_rtState.auReady.load(std::memory_order_acquire) &&
            !self->_rtState.useFallbackCompressor.load(std::memory_order_acquire)) {
            [self publishStatusOnMain:PulseAUv3StatusAvailable
                                 unit:self->_activeUnit
                          renderBlock:self->_activeRenderBlock];
            if (completion) {
                dispatch_async(dispatch_get_main_queue(), ^{ completion(PulseAUv3StatusAvailable); });
            }
            return;
        }
        self->_consecutiveRestartFailures = 0;
        [self instantiateRoughRiderOnControlQueueWithCompletion:completion];
    });
}

- (void)setDesired:(BOOL)desired {
    if (_isShuttingDown || !_controlQueue) return;
    dispatch_async(_controlQueue, ^{
        if (self->_isShuttingDown || self->_isDesired == desired) return;
        self->_isDesired = desired;
        if (!desired) {
            [self captureFullStateLocked];
            [self teardownActiveUnitLocked];
            self->_rtState.useFallbackCompressor.store(true, std::memory_order_release);
            return;
        }
        if (!self->_activeUnit || !self->_rtState.auReady.load(std::memory_order_acquire)) {
            self->_consecutiveRestartFailures = 0;
            [self instantiateRoughRiderOnControlQueueWithCompletion:nil];
        }
    });
}

- (void)checkAvailabilityWithoutInstantiating:(void (^)(NSInteger))completion {
    if (_isShuttingDown || !_controlQueue) {
        if (completion) completion(PulseAUv3StatusLoadFailed);
        return;
    }
    dispatch_async(_controlQueue, ^{
        if (self->_isShuttingDown) {
            if (completion) {
                dispatch_async(dispatch_get_main_queue(), ^{ completion(PulseAUv3StatusLoadFailed); });
            }
            return;
        }
        if (self->_isDesired) {
            if (self->_activeUnit && self->_rtState.auReady.load(std::memory_order_acquire) &&
                !self->_rtState.useFallbackCompressor.load(std::memory_order_acquire)) {
                [self publishStatusOnMain:PulseAUv3StatusAvailable
                                     unit:self->_activeUnit
                              renderBlock:self->_activeRenderBlock];
                if (completion) {
                    dispatch_async(dispatch_get_main_queue(), ^{ completion(PulseAUv3StatusAvailable); });
                }
                return;
            }
            self->_consecutiveRestartFailures = 0;
            [self instantiateRoughRiderOnControlQueueWithCompletion:completion];
            return;
        }

        AudioComponentDescription searchDesc{};
        searchDesc.componentType = kAudioUnitType_Effect;
        searchDesc.componentSubType = 0;
        searchDesc.componentManufacturer = 0;
        searchDesc.componentFlags = 0;
        searchDesc.componentFlagsMask = 0;

        NSArray<AVAudioUnitComponent *> *components =
            [[AVAudioUnitComponentManager sharedAudioUnitComponentManager] componentsMatchingDescription:searchDesc];
        BOOL found = NO;
        for (AVAudioUnitComponent *comp in components) {
            NSString *name = comp.name.lowercaseString;
            NSString *mfg = comp.manufacturerName.lowercaseString;
            if ([name containsString:@"roughrider"] ||
                ([mfg containsString:@"audio damage"] && [name containsString:@"rough"])) {
                found = YES;
                break;
            }
        }
        NSInteger status = found ? PulseAUv3StatusAvailable : PulseAUv3StatusNotInstalled;
        [self publishStatusOnMain:status unit:nil renderBlock:nil];
        if (completion) {
            dispatch_async(dispatch_get_main_queue(), ^{ completion(status); });
        }
    });
}

- (void)captureFullStateSnapshot {
    if (_isShuttingDown || !_controlQueue) return;
    dispatch_async(_controlQueue, ^{
        [self captureFullStateLocked];
    });
}

- (void)handleAppDidBecomeActiveWithSampleRate:(double)sampleRate {
    if (_isShuttingDown || !_controlQueue) return;
    dispatch_async(_controlQueue, ^{
        if (self->_isShuttingDown) return;
        if (sampleRate > 8000.0) {
            self->_sampleRate = sampleRate;
        }
        if (!self->_isDesired) return;
        if (!self->_activeUnit || self->_rtState.useFallbackCompressor.load(std::memory_order_acquire)) {
            self->_consecutiveRestartFailures = 0;
            [self instantiateRoughRiderOnControlQueueWithCompletion:nil];
        }
    });
}

- (void)reconfigureForSampleRate:(double)sampleRate {
    if (_isShuttingDown || !_controlQueue) return;
    dispatch_async(_controlQueue, ^{
        if (self->_isShuttingDown) return;
        const double targetSr = sampleRate > 8000.0 ? sampleRate : self->_sampleRate;
        [self reconfigureUnitOnControlQueueWithSampleRate:targetSr];
    });
}

#pragma mark - Control Queue Internals

- (void)handleAsyncRestartRequestOnControlQueue {
    _rtState.restartRequested.store(false, std::memory_order_release);
    if (_isShuttingDown || !_isDesired) return;

    if (_consecutiveRestartFailures >= kMaxConsecutiveRestartFailures) {
        // XPC process keeps failing: stay safely on built-in C++ compressor until next foreground/route/manual retry.
        _rtState.auReady.store(false, std::memory_order_release);
        _rtState.useFallbackCompressor.store(true, std::memory_order_release);
        [self teardownActiveUnitLocked];
        [self publishStatusOnMain:PulseAUv3StatusLoadFailed unit:nil renderBlock:nil];
        return;
    }

    [self captureFullStateLocked];
    [self teardownActiveUnitLocked];
    [self instantiateRoughRiderOnControlQueueWithCompletion:nil];
}

- (void)captureFullStateLocked {
    if (!_activeUnit) return;
    @try {
        NSDictionary<NSString *, id> *state = _activeUnit.fullState;
        if (state && state.count > 0) {
            _savedFullState = [state copy];
            NSData *plistData = [NSPropertyListSerialization dataWithPropertyList:_savedFullState
                                                                         format:NSPropertyListBinaryFormat_v1_0
                                                                        options:0
                                                                          error:nil];
            if (plistData) {
                [[NSUserDefaults standardUserDefaults] setObject:plistData forKey:@"PulseDSP.RoughRider3.FullState.v1"];
            }
        }
    } @catch (NSException * /*ex*/) {
        // Ignore if XPC extension is already dead
    }
}

/// Seeds RoughRider3's AUParameterTree on initial load to match PulseDSP's default C++
/// compressor preset (Threshold -16 dB, Ratio 2:1, Attack 50 ms, Release 80 ms,
/// Makeup +4.0 dB, SC HPF 160 Hz, Mix 50%) while preserving user edits via _savedFullState.
- (void)applyDefaultCompressorParametersToUnit:(AUAudioUnit *)unit {
    AUParameterTree *tree = unit.parameterTree;
    if (!tree) return;

    auto clampVal = [](AUValue v, AUValue lo, AUValue hi) -> AUValue {
        return std::min(hi, std::max(lo, v));
    };

    auto setTarget = [&](AUParameter *param, AUValue plainVal, AUValue normalizedFallback) {
        const AUValue minV = param.minValue;
        const AUValue maxV = param.maxValue;
        if (maxV <= minV) return;

        // Если параметр задан в нормализованной шкале 0..1
        if (minV >= -0.001f && maxV <= 1.001f) {
            const AUValue v = clampVal(normalizedFallback, minV, maxV);
            [param setValue:v originator:nil];
            return;
        }

        // Если параметр принимает реальные единицы (мс, Гц, дБ, %, ratio)
        const AUValue v = clampVal(plainVal, minV, maxV);
        [param setValue:v originator:nil];
    };

    for (AUParameter *param in tree.allParameters) {
        NSString *name = (param.displayName ?: @"").lowercaseString;
        NSString *ident = (param.identifier ?: @"").lowercaseString;
        const AUValue minV = param.minValue;
        const AUValue maxV = param.maxValue;
        if (maxV <= minV) continue;

        if ([name containsString:@"sens"] || [ident containsString:@"sens"] ||
            [name containsString:@"thresh"] || [ident containsString:@"thresh"]) {
			setTarget(param, -24.0f, 0.60f);
        } else if ([name containsString:@"ratio"] || [ident containsString:@"ratio"]) {
            setTarget(param, 2.0f, 0.25f);
        } else if ([name containsString:@"attack"] || [ident containsString:@"attack"]) {
            if (param.unit == kAudioUnitParameterUnit_Seconds || maxV <= 2.0f) {
                setTarget(param, 0.050f, 0.50f);
            } else {
                setTarget(param, 50.0f, 0.50f);
            }
        } else if ([name containsString:@"release"] || [ident containsString:@"release"]) {
            if (param.unit == kAudioUnitParameterUnit_Seconds || maxV <= 2.0f) {
                setTarget(param, 0.080f, (80.0f - 10.0f) / 990.0f);
            } else {
                setTarget(param, 80.0f, (80.0f - 10.0f) / 990.0f);
            }
        } else if ([name containsString:@"makeup"] || [ident containsString:@"makeup"]) {
            setTarget(param, 4.0f, 4.0f / 30.0f);
        } else if ([name containsString:@"mix"] || [ident containsString:@"mix"]) {
            setTarget(param, 50.0f, 0.50f);
        } else if ([name containsString:@"hpf"] || [ident containsString:@"hpf"] ||
                   [name containsString:@"highpass"] || [ident containsString:@"highpass"] ||
                   [name containsString:@"sidechain"] || [ident containsString:@"sidechain"]) {
            setTarget(param, 160.0f, (160.0f - 20.0f) / 230.0f);
        }
    }
}


- (void)attachParameterObserverLocked:(AUAudioUnit *)unit {
    [self detachParameterObserverLocked];
    if (!unit || !unit.parameterTree) return;

    __weak AUv3LifecycleGuard *weakSelf = self;
    _parameterObserverToken = [unit.parameterTree tokenByAddingParameterObserver:^(AUParameterAddress address, AUValue value) {
        (void)address;
        (void)value;
        AUv3LifecycleGuard *strongSelf = weakSelf;
        if (!strongSelf || strongSelf->_isShuttingDown) return;
        dispatch_async(strongSelf->_controlQueue, ^{
            [strongSelf captureFullStateLocked];
        });
    }];
}

- (void)detachParameterObserverLocked {
    if (_activeUnit && _activeUnit.parameterTree && _parameterObserverToken) {
        @try {
            [_activeUnit.parameterTree removeParameterObserver:_parameterObserverToken];
        } @catch (NSException * /*ex*/) {
        }
    }
    _parameterObserverToken = nullptr;
}

- (void)waitForInFlightRenderCallsLocked {
    const auto deadline = std::chrono::steady_clock::now() + std::chrono::milliseconds(200);
    while (_rtState.activeRenderCalls.load(std::memory_order_acquire) != 0) {
        if (std::chrono::steady_clock::now() >= deadline) {
            break;
        }
        std::this_thread::yield();
    }
}

- (void)teardownActiveUnitLocked {
    _rtState.auReady.store(false, std::memory_order_seq_cst);
    _rtState.activeRenderBlockPtr.store(nullptr, std::memory_order_seq_cst);
    [self waitForInFlightRenderCallsLocked];
    [self detachParameterObserverLocked];

    AUAudioUnit *oldUnit = _activeUnit;
    AURenderBlock oldBlock = _activeRenderBlock;
    _activeUnit = nil;
    _activeRenderBlock = nil;

    if (oldUnit) {
        (void)oldBlock;
        @try {
            [oldUnit deallocateRenderResources];
        } @catch (NSException * /*ex*/) {
        }
    }
}

- (void)reconfigureUnitOnControlQueueWithSampleRate:(double)newSr {
    _sampleRate = newSr > 8000.0 ? newSr : _sampleRate;
    if (!_activeUnit) {
        if (_isDesired && _rtState.useFallbackCompressor.load(std::memory_order_acquire)) {
            _consecutiveRestartFailures = 0;

        NSData *persisted = [[NSUserDefaults standardUserDefaults] dataForKey:@"PulseDSP.RoughRider3.FullState.v1"];
        if (persisted) {
            id plist = [NSPropertyListSerialization propertyListWithData:persisted
                                                                 options:NSPropertyListImmutable
                                                                  format:nil
                                                                   error:nil];
            if ([plist isKindOfClass:[NSDictionary class]] && [(NSDictionary *)plist count] > 0) {
                _savedFullState = [(NSDictionary *)plist copy];
            }
        }
            [self instantiateRoughRiderOnControlQueueWithCompletion:nil];
        }
        return;
    }

    // Pause AUv3 usage during deallocate -> format -> allocate so RT thread stays on CoreDSP C++
    _rtState.auReady.store(false, std::memory_order_seq_cst);
    _rtState.activeRenderBlockPtr.store(nullptr, std::memory_order_seq_cst);
    // Wait for any in-flight AURenderCallback invocation to exit before deallocating render resources.
    [self waitForInFlightRenderCallsLocked];
    [self captureFullStateLocked];

    AUAudioUnit *unit = _activeUnit;
    @try {
        [unit deallocateRenderResources];
    } @catch (NSException * /*ex*/) {
        [self teardownActiveUnitLocked];
        _rtState.useFallbackCompressor.store(true, std::memory_order_release);
        [self instantiateRoughRiderOnControlQueueWithCompletion:nil];
        return;
    }

    AVAudioFormat *stereoFormat = [[AVAudioFormat alloc] initStandardFormatWithSampleRate:_sampleRate channels:2];
    NSError *fmtErr = nil;
    if (unit.inputBusses.count > 0) {
        [unit.inputBusses[0] setFormat:stereoFormat error:&fmtErr];
    }
    if (unit.outputBusses.count > 0) {
        [unit.outputBusses[0] setFormat:stereoFormat error:&fmtErr];
    }
    unit.maximumFramesToRender = _maxFramesPerSlice;

    if (_savedFullState) {
        @try {
            unit.fullState = _savedFullState;
        } @catch (NSException * /*ex*/) {
        }
    }

    NSError *allocErr = nil;
    BOOL ok = [unit allocateRenderResourcesAndReturnError:&allocErr];
    AURenderBlock block = nil;
    if (ok) {
        block = unit.renderBlock;
    }

    if (!ok || allocErr || !block || ![self probeCleanRenderBlocksForBlock:block]) {
        _rtState.useFallbackCompressor.store(true, std::memory_order_release);
        [self teardownActiveUnitLocked];
        [self publishStatusOnMain:PulseAUv3StatusLoadFailed unit:nil renderBlock:nil];
        [self instantiateRoughRiderOnControlQueueWithCompletion:nil];
        return;
    }

    _activeRenderBlock = block;
    _rtState.activeRenderBlockPtr.store((__bridge const void *)block, std::memory_order_release);
    _rtState.auFailureCount.store(0, std::memory_order_release);
    _rtState.auCleanRenderCount.store(kProbeRenderBlockCount, std::memory_order_release);
    _rtState.auReady.store(true, std::memory_order_release);
    _rtState.useFallbackCompressor.store(false, std::memory_order_release);
    [self publishStatusOnMain:PulseAUv3StatusAvailable unit:unit renderBlock:block];
}

- (void)instantiateRoughRiderOnControlQueueWithCompletion:(nullable void (^)(NSInteger))completion {
    if (_isInstantiating || _isShuttingDown) {
        if (completion) {
            NSInteger cur = self.status;
            dispatch_async(dispatch_get_main_queue(), ^{ completion(cur); });
        }
        return;
    }

    AudioComponentDescription searchDesc{};
    searchDesc.componentType = kAudioUnitType_Effect;
    searchDesc.componentSubType = 0;
    searchDesc.componentManufacturer = 0;
    searchDesc.componentFlags = 0;
    searchDesc.componentFlagsMask = 0;

    NSArray<AVAudioUnitComponent *> *components =
        [[AVAudioUnitComponentManager sharedAudioUnitComponentManager] componentsMatchingDescription:searchDesc];
    AVAudioUnitComponent *found = nil;

    for (AVAudioUnitComponent *comp in components) {
        NSString *name = comp.name.lowercaseString;
        NSString *mfg = comp.manufacturerName.lowercaseString;
        if ([name containsString:@"roughrider"] ||
            ([mfg containsString:@"audio damage"] && [name containsString:@"rough"])) {
            found = comp;
            break;
        }
    }

    if (!found) {
        _rtState.auReady.store(false, std::memory_order_release);
        _rtState.useFallbackCompressor.store(true, std::memory_order_release);
        [self publishStatusOnMain:PulseAUv3StatusNotInstalled unit:nil renderBlock:nil];
        if (completion) {
            dispatch_async(dispatch_get_main_queue(), ^{ completion(PulseAUv3StatusNotInstalled); });
        }
        return;
    }

    _isInstantiating = YES;
    AudioComponentDescription targetDesc = found.audioComponentDescription;
    __weak AUv3LifecycleGuard *weakSelf = self;

    [AUAudioUnit instantiateWithComponentDescription:targetDesc
                                             options:kAudioComponentInstantiation_LoadOutOfProcess
                                   completionHandler:^(AUAudioUnit * _Nullable audioUnit, NSError * _Nullable error) {
        AUv3LifecycleGuard *strongSelf = weakSelf;
        if (!strongSelf) return;

        dispatch_async(strongSelf->_controlQueue, ^{
            strongSelf->_isInstantiating = NO;
            if (strongSelf->_isShuttingDown) {
                if (audioUnit) {
                    [audioUnit deallocateRenderResources];
                }
                return;
            }

            if (error || !audioUnit) {
                strongSelf->_consecutiveRestartFailures++;
                strongSelf->_rtState.auReady.store(false, std::memory_order_release);
                strongSelf->_rtState.useFallbackCompressor.store(true, std::memory_order_release);
                [strongSelf publishStatusOnMain:PulseAUv3StatusLoadFailed unit:nil renderBlock:nil];
                if (completion) {
                    dispatch_async(dispatch_get_main_queue(), ^{ completion(PulseAUv3StatusLoadFailed); });
                }
                return;
            }

            const double sr = strongSelf->_sampleRate > 8000.0 ? strongSelf->_sampleRate : 48000.0;
            AVAudioFormat *stereoFormat = [[AVAudioFormat alloc] initStandardFormatWithSampleRate:sr channels:2];
            NSError *fmtErr = nil;
            if (audioUnit.inputBusses.count > 0) {
                [audioUnit.inputBusses[0] setFormat:stereoFormat error:&fmtErr];
            }
            if (audioUnit.outputBusses.count > 0) {
                [audioUnit.outputBusses[0] setFormat:stereoFormat error:&fmtErr];
            }
            audioUnit.maximumFramesToRender = strongSelf->_maxFramesPerSlice;

                        // Restore fullState snapshot BEFORE allocateRenderResources if user state exists
            const BOOL hadSavedState = (strongSelf->_savedFullState != nil);
            if (hadSavedState) {
                @try {
                    audioUnit.fullState = strongSelf->_savedFullState;
                } @catch (NSException * /*ex*/) {
                }
            }

            NSError *allocErr = nil;
            BOOL ok = [audioUnit allocateRenderResourcesAndReturnError:&allocErr];
            if (ok && !hadSavedState) {
                [strongSelf applyDefaultCompressorParametersToUnit:audioUnit];
                dispatch_after(dispatch_time(DISPATCH_TIME_NOW, (int64_t)(0.25 * NSEC_PER_SEC)),
                               dispatch_get_main_queue(), ^{
                    AUv3LifecycleGuard *s = weakSelf;
                    if (!s || s->_savedFullState) return;
                    [s applyDefaultCompressorParametersToUnit:audioUnit];
                });
            }
            AURenderBlock renderBlock = nil;
            if (ok) {
                renderBlock = audioUnit.renderBlock;
            }

            if (!ok || allocErr || !renderBlock || ![strongSelf probeCleanRenderBlocksForBlock:renderBlock]) {
                strongSelf->_consecutiveRestartFailures++;
                strongSelf->_rtState.auReady.store(false, std::memory_order_release);
                strongSelf->_rtState.useFallbackCompressor.store(true, std::memory_order_release);
                @try {
                    [audioUnit deallocateRenderResources];
                } @catch (NSException * /*ex*/) {
                }
                [strongSelf publishStatusOnMain:PulseAUv3StatusLoadFailed unit:nil renderBlock:nil];
                if (completion) {
                    dispatch_async(dispatch_get_main_queue(), ^{ completion(PulseAUv3StatusLoadFailed); });
                }
                return;
            }

            [strongSelf teardownActiveUnitLocked];
            strongSelf->_activeUnit = audioUnit;
            strongSelf->_activeRenderBlock = renderBlock;
            [strongSelf attachParameterObserverLocked:audioUnit];

            strongSelf->_consecutiveRestartFailures = 0;
            strongSelf->_rtState.activeRenderBlockPtr.store((__bridge const void *)renderBlock, std::memory_order_release);
            strongSelf->_rtState.auFailureCount.store(0, std::memory_order_release);
            strongSelf->_rtState.auCleanRenderCount.store(kProbeRenderBlockCount, std::memory_order_release);
            strongSelf->_rtState.auReady.store(true, std::memory_order_release);
            // Clear fallback ONLY after allocation + clean probe render blocks succeeded
            strongSelf->_rtState.useFallbackCompressor.store(false, std::memory_order_release);

            [strongSelf publishStatusOnMain:PulseAUv3StatusAvailable unit:audioUnit renderBlock:renderBlock];
            if (completion) {
                dispatch_async(dispatch_get_main_queue(), ^{ completion(PulseAUv3StatusAvailable); });
            }
        });
    }];
}

/// Runs kProbeRenderBlockCount silent render blocks on controlQueue while auReady == false
/// to confirm the out-of-process XPC connection renders cleanly before clearing fallback.
- (BOOL)probeCleanRenderBlocksForBlock:(AURenderBlock)renderBlock {
    if (!renderBlock) return NO;

    std::vector<float> inL(kProbeRenderFrames, 0.0f);
    std::vector<float> inR(kProbeRenderFrames, 0.0f);
    std::vector<float> outL(kProbeRenderFrames, 0.0f);
    std::vector<float> outR(kProbeRenderFrames, 0.0f);

    float *inLPtr = inL.data();
    float *inRPtr = inR.data();

    struct ProbeAudioBufferList {
        UInt32 mNumberBuffers;
        AudioBuffer mBuffers[2];
    };
    ProbeAudioBufferList abl{};
    abl.mNumberBuffers = 2;
    abl.mBuffers[0].mNumberChannels = 1;
    abl.mBuffers[0].mDataByteSize = kProbeRenderFrames * sizeof(float);
    abl.mBuffers[0].mData = outL.data();
    abl.mBuffers[1].mNumberChannels = 1;
    abl.mBuffers[1].mDataByteSize = kProbeRenderFrames * sizeof(float);
    abl.mBuffers[1].mData = outR.data();

    AURenderPullInputBlock pull = ^OSStatus(AudioUnitRenderActionFlags *actionFlags,
                                            const AudioTimeStamp *timestamp,
                                            AUAudioFrameCount frameCount,
                                            NSInteger inputBusNumber,
                                            AudioBufferList *inputData) {
        (void)actionFlags;
        (void)timestamp;
        (void)inputBusNumber;
        if (!inputData || inputData->mNumberBuffers < 2) return noErr;
        const UInt32 n = std::min<UInt32>(frameCount, kProbeRenderFrames);
        if (inputData->mBuffers[0].mData) {
            std::memcpy(inputData->mBuffers[0].mData, inLPtr, n * sizeof(float));
        }
        if (inputData->mBuffers[1].mData) {
            std::memcpy(inputData->mBuffers[1].mData, inRPtr, n * sizeof(float));
        }
        return noErr;
    };

    AudioTimeStamp ts{};
    ts.mFlags = kAudioTimeStampSampleTimeValid;
    ts.mSampleTime = 0.0;

    for (int i = 0; i < kProbeRenderBlockCount; ++i) {
        std::fill(outL.begin(), outL.end(), 0.0f);
        std::fill(outR.begin(), outR.end(), 0.0f);
        AudioUnitRenderActionFlags flags = 0;
        OSStatus err = renderBlock(&flags, &ts, kProbeRenderFrames, 0,
                                   reinterpret_cast<AudioBufferList *>(&abl), pull);
        if (err != noErr) {
            return NO;
        }
        ts.mSampleTime += static_cast<Float64>(kProbeRenderFrames);
    }
    return YES;
}

- (void)publishStatusOnMain:(NSInteger)status
                       unit:(nullable AUAudioUnit *)unit
                renderBlock:(nullable AURenderBlock)renderBlock {
    dispatch_async(dispatch_get_main_queue(), ^{
        self.status = status;
        if (self.onStateUpdated) {
            self.onStateUpdated(status, unit, renderBlock);
        }
    });
}

@end
