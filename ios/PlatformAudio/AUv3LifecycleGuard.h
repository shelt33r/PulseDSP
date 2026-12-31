#pragma once

#import <Foundation/Foundation.h>
#import <AVFoundation/AVFoundation.h>
#import <AudioToolbox/AudioToolbox.h>

#ifdef __cplusplus
#include <atomic>
#include <cstdint>
#endif

NS_ASSUME_NONNULL_BEGIN

#ifdef __cplusplus
namespace pulsedsp_ios {

/// Lock-free real-time state read/updated exclusively via atomics inside AURenderCallback.
/// Never allocate, lock, or dispatch to main queue from the audio render thread.
struct AUv3RTState {
    std::atomic<bool> useFallbackCompressor{false};
    std::atomic<uint32_t> auFailureCount{0};
    std::atomic<uint32_t> auCleanRenderCount{0};
    std::atomic<uint32_t> activeRenderCalls{0};
    std::atomic<bool> auReady{false};
    std::atomic<bool> restartRequested{false};
    std::atomic<const void * _Nullable> activeRenderBlockPtr{nullptr};
    dispatch_source_t _Nullable restartTrigger{nullptr};
};

} // namespace pulsedsp_ios
#endif

@interface AUv3LifecycleGuard : NSObject

@property (nonatomic, readonly, nullable) AUAudioUnit *audioUnit;
@property (nonatomic, readonly, nullable) AURenderBlock renderBlock;
@property (nonatomic, readonly) NSInteger status; // Mirrors PulseAUv3Status

@property (nonatomic, copy, nullable) void (^onStateUpdated)(NSInteger status,
                                                         AUAudioUnit * _Nullable audioUnit,
                                                         AURenderBlock _Nullable renderBlock);
@property (nonatomic, copy, nullable) void (^onInterruptionBegan)(void);
@property (nonatomic, copy, nullable) void (^onInterruptionEnded)(BOOL shouldResume);
@property (nonatomic, copy, nullable) void (^onRouteChanged)(AVAudioSessionRouteChangeReason reason,
                                                         double sampleRate,
                                                         double ioBufferMs);

- (instancetype)initWithInitialSampleRate:(double)sampleRate
                       maxFramesPerSlice:(UInt32)maxFrames;
- (void)shutdown;

#ifdef __cplusplus
- (pulsedsp_ios::AUv3RTState *)rtState;
#endif

/// Finds RoughRider3 and instantiates it with kAudioComponentInstantiation_LoadOutOfProcess.
- (void)refreshOrInstantiateWithCompletion:(nullable void (^)(NSInteger status))completion;

/// Controls whether the out-of-process AUv3 instance should be kept alive.
/// When NO, any active unit is torn down to save power and IPC overhead.
- (void)setDesired:(BOOL)desired;

/// Checks RoughRider3 installation status without launching the out-of-process extension
/// when AUv3 is not currently desired.
- (void)checkAvailabilityWithoutInstantiating:(nullable void (^)(NSInteger status))completion;

/// Captures a snapshot of audioUnit.fullState asynchronously on controlQueue.
- (void)captureFullStateSnapshot;

/// Called when returning to foreground to recover AUv3 if it was invalidated while backgrounded.
- (void)handleAppDidBecomeActiveWithSampleRate:(double)sampleRate;

/// Reconfigures render resources for a new hardware sample rate (deallocate -> format -> allocate).
- (void)reconfigureForSampleRate:(double)sampleRate;

@end

NS_ASSUME_NONNULL_END
