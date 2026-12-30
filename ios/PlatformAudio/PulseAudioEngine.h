#import <Foundation/Foundation.h>
#import <AVFoundation/AVFoundation.h>
#import <AudioToolbox/AudioToolbox.h>

NS_ASSUME_NONNULL_BEGIN

typedef NS_ENUM(NSInteger, PulseCompressorMode) {
    PulseCompressorModeBuiltIn NS_SWIFT_NAME(builtIn) = 0,
    PulseCompressorModeAUv3 NS_SWIFT_NAME(auv3) = 1
};

typedef NS_ENUM(NSInteger, PulseAUv3Status) {
    PulseAUv3StatusNotChecked = 0,
    PulseAUv3StatusAvailable = 1,
    PulseAUv3StatusNotInstalled = 2,
    PulseAUv3StatusLoadFailed = 3
};

@interface PulseAudioEngine : NSObject

@property (nonatomic, readonly) BOOL isPlaying;
@property (nonatomic, readonly) double currentPositionSeconds;
@property (nonatomic, readonly) double durationSeconds;
@property (nonatomic, readonly) double hardwareSampleRate;
@property (nonatomic, readonly) double sourceSampleRate;
@property (nonatomic, readonly) double actualIOBufferMs;
@property (nonatomic, copy, readonly) NSString *sourceFormatLabel;

@property (nonatomic, readonly) PulseAUv3Status auv3Status;
@property (nonatomic, readonly, nullable) AUAudioUnit *auv3AudioUnit;
@property (nonatomic, readonly) BOOL isUsingAUv3Compressor;
@property (nonatomic, readonly) BOOL isUsingFallbackCompressor;

@property (nonatomic, copy, nullable) void (^onTrackFinished)(void);
@property (nonatomic, copy, nullable) void (^onPlaybackStateChanged)(BOOL isPlaying);
@property (nonatomic, copy, nullable) void (^onRoutePaused)(void);

- (instancetype)init;
- (void)shutdown;

- (BOOL)loadURL:(NSURL *)url startPlaying:(BOOL)autoPlay error:(NSError * _Nullable * _Nullable)error;
- (BOOL)loadURL:(NSURL *)url
initialPositionSeconds:(double)initialPositionSeconds
   startPlaying:(BOOL)autoPlay
          error:(NSError * _Nullable * _Nullable)error;
- (void)play;
- (void)pause;
- (void)stop;
- (void)seekToSeconds:(double)seconds;

- (void)updateBufferDurationForBackground:(BOOL)isBackground;
- (void)setPowerSavingMode:(BOOL)enabled;

// DSP Controls
- (void)setSpeed:(float)speed;
- (void)setReplayGainDb:(float)gainDb;
- (void)setFadeMultiplier:(float)multiplier;
- (void)setCompressorMode:(PulseCompressorMode)mode;
- (void)setCompressorPreset:(NSInteger)presetIndex;
- (void)setCompressorThresholdDb:(float)thresholdDb
                           ratio:(float)ratio
                        attackMs:(float)attackMs
                       releaseMs:(float)releaseMs
                             mix:(float)mix;
- (void)setCompressorBypass:(BOOL)bypass;
- (void)setCompressorOutputGainDb:(float)gainDb;
- (void)setCompressorMakeupDb:(float)makeupDb;
- (void)setCompressorSidechainHpfHz:(float)hz;
- (float)compressorGainReductionDb;
- (void)setPeakMeterEnabled:(BOOL)enabled;
- (float)outputPeakDb;
- (void)setPostEqOutputGainDb:(float)gainDb;
- (void)setEQBypass:(BOOL)bypass;
- (void)setEQBand:(NSInteger)bandIndex gainDb:(float)gainDb;
- (void)setGlobalBypass:(BOOL)bypass;
- (void)setLimiterEnabled:(BOOL)enabled;
- (void)setStereoWidth:(float)width;
- (void)setBassMonoHz:(float)hz;
- (void)setBalanceDb:(float)db;
- (void)setCrossfeedLevel:(float)level;
- (void)setAutoGainMatch:(BOOL)enabled;

- (void)refreshAUv3AvailabilityWithCompletion:(nullable void (^)(PulseAUv3Status status))completion;
- (void)saveAUv3StateSnapshot;

@end

NS_ASSUME_NONNULL_END
