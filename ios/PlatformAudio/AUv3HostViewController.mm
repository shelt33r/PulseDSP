#import "AUv3HostViewController.h"

@interface AUv3HostViewController ()
@property (nonatomic, strong) AUAudioUnit *audioUnit;
@property (nonatomic, strong, nullable) UIViewController *pluginViewController;
@property (nonatomic, strong) UIButton *closeButton;
@end

@implementation AUv3HostViewController

- (instancetype)initWithAudioUnit:(AUAudioUnit *)audioUnit {
    self = [super initWithNibName:nil bundle:nil];
    if (self) {
        _audioUnit = audioUnit;
        self.modalPresentationStyle = UIModalPresentationFullScreen;
    }
    return self;
}

- (UIInterfaceOrientationMask)supportedInterfaceOrientations {
    return UIInterfaceOrientationMaskLandscape;
}

- (BOOL)shouldAutorotate {
    return YES;
}

- (UIInterfaceOrientation)preferredInterfaceOrientationForPresentation {
    return UIInterfaceOrientationLandscapeRight;
}

- (BOOL)prefersStatusBarHidden {
    return YES;
}

- (void)viewDidLoad {
    [super viewDidLoad];
    self.view.backgroundColor = [UIColor colorWithWhite:0.06 alpha:1.0];

    [self setupCloseButton];

    __weak typeof(self) weakSelf = self;
    [self.audioUnit requestViewControllerWithCompletionHandler:^(UIViewController * _Nullable viewController) {
        dispatch_async(dispatch_get_main_queue(), ^{
            __strong typeof(weakSelf) strongSelf = weakSelf;
            if (!strongSelf) return;

            if (viewController) {
                strongSelf.pluginViewController = viewController;
                [strongSelf addChildViewController:viewController];
                viewController.view.translatesAutoresizingMaskIntoConstraints = NO;
                [strongSelf.view insertSubview:viewController.view belowSubview:strongSelf.closeButton];

                [NSLayoutConstraint activateConstraints:@[
                    [viewController.view.topAnchor constraintEqualToAnchor:strongSelf.view.safeAreaLayoutGuide.topAnchor],
                    [viewController.view.bottomAnchor constraintEqualToAnchor:strongSelf.view.safeAreaLayoutGuide.bottomAnchor],
                    [viewController.view.leadingAnchor constraintEqualToAnchor:strongSelf.view.safeAreaLayoutGuide.leadingAnchor],
                    [viewController.view.trailingAnchor constraintEqualToAnchor:strongSelf.view.safeAreaLayoutGuide.trailingAnchor]
                ]];
                [viewController didMoveToParentViewController:strongSelf];
            } else {
                UILabel *fallback = [[UILabel alloc] init];
                fallback.text = @"Интерфейс плагина недоступен";
                fallback.textColor = [UIColor whiteColor];
                fallback.textAlignment = NSTextAlignmentCenter;
                fallback.translatesAutoresizingMaskIntoConstraints = NO;
                [strongSelf.view insertSubview:fallback belowSubview:strongSelf.closeButton];
                [NSLayoutConstraint activateConstraints:@[
                    [fallback.centerXAnchor constraintEqualToAnchor:strongSelf.view.centerXAnchor],
                    [fallback.centerYAnchor constraintEqualToAnchor:strongSelf.view.centerYAnchor]
                ]];
            }
        });
    }];
}

- (void)setupCloseButton {
    UIButton *btn = [UIButton buttonWithType:UIButtonTypeSystem];
    UIImageSymbolConfiguration *cfg = [UIImageSymbolConfiguration configurationWithPointSize:15 weight:UIImageSymbolWeightBold];
    [btn setImage:[UIImage systemImageNamed:@"xmark" withConfiguration:cfg] forState:UIControlStateNormal];
    btn.tintColor = [UIColor whiteColor];
    btn.backgroundColor = [UIColor colorWithWhite:0.15 alpha:0.85];
    btn.layer.cornerRadius = 18;
    btn.layer.borderWidth = 1;
    btn.layer.borderColor = [UIColor colorWithWhite:1.0 alpha:0.2].CGColor;
    btn.translatesAutoresizingMaskIntoConstraints = NO;
    [btn addTarget:self action:@selector(closeTapped) forControlEvents:UIControlEventTouchUpInside];

    [self.view addSubview:btn];
    [NSLayoutConstraint activateConstraints:@[
        [btn.topAnchor constraintEqualToAnchor:self.view.safeAreaLayoutGuide.topAnchor constant:12],
        [btn.trailingAnchor constraintEqualToAnchor:self.view.safeAreaLayoutGuide.trailingAnchor constant:-16],
        [btn.widthAnchor constraintEqualToConstant:36],
        [btn.heightAnchor constraintEqualToConstant:36]
    ]];
    self.closeButton = btn;
}

- (void)closeTapped {
    if (self.onDismissRequested) {
        self.onDismissRequested();
    } else {
        [self dismissViewControllerAnimated:YES completion:nil];
    }
}

@end
