#import <UIKit/UIKit.h>
#import <AudioToolbox/AudioToolbox.h>
#import <CoreAudioKit/CoreAudioKit.h>

NS_ASSUME_NONNULL_BEGIN

@interface AUv3HostViewController : UIViewController

@property (nonatomic, copy, nullable) void (^onDismissRequested)(void);

- (instancetype)initWithAudioUnit:(AUAudioUnit *)audioUnit;

@end

NS_ASSUME_NONNULL_END
