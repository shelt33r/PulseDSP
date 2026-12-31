import SwiftUI
import UIKit

@MainActor
final class OrientationLock {
    static let shared = OrientationLock()
    var isLandscape: Bool = false

    func setLandscape(_ landscape: Bool) {
        isLandscape = landscape
        let fallbackMask: UIInterfaceOrientationMask =
            UIDevice.current.userInterfaceIdiom == .pad ? .all : .allButUpsideDown
        let mask: UIInterfaceOrientationMask = landscape ? .landscape : fallbackMask
        if #available(iOS 16.0, *) {
            for scene in UIApplication.shared.connectedScenes {
                guard let windowScene = scene as? UIWindowScene else { continue }
                for window in windowScene.windows {
                    window.rootViewController?.setNeedsUpdateOfSupportedInterfaceOrientations()
                }
                windowScene.requestGeometryUpdate(.iOS(interfaceOrientations: mask)) { _ in }
            }
        } else {
            let targetOrientation: UIInterfaceOrientation = landscape ? .landscapeRight : .portrait
            UIDevice.current.setValue(targetOrientation.rawValue, forKey: "orientation")
            UIViewController.attemptRotationToDeviceOrientation()
        }
    }
}

final class AppDelegate: NSObject, UIApplicationDelegate {
    func application(
        _ application: UIApplication,
        didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]? = nil
    ) -> Bool {
        PlaybackController.configureAudioSessionCategory()
        application.beginReceivingRemoteControlEvents()
        PlaybackController.registerRemoteCommandsIfNeeded()
        URLCache.shared = URLCache(memoryCapacity: 12 * 1024 * 1024, diskCapacity: 32 * 1024 * 1024)
        Self.detectAndPersistTabletLayoutOnce()
        return true
    }

    /// Lightweight one-time device class check persisted permanently on first launch.
    /// The user can still override Layout Mode manually in Settings at any time.
    private static func detectAndPersistTabletLayoutOnce() {
        let defaults = UserDefaults.standard
        let isTablet: Bool
        if defaults.object(forKey: PulseSettingsKeys.detectedIsTablet) != nil {
            isTablet = defaults.bool(forKey: PulseSettingsKeys.detectedIsTablet)
        } else {
            isTablet = UIDevice.current.userInterfaceIdiom == .pad
            defaults.set(isTablet, forKey: PulseSettingsKeys.detectedIsTablet)
        }
        if defaults.object(forKey: PulseSettingsKeys.layoutMode) == nil {
            defaults.set(
                (isTablet ? PulseLayoutMode.tablet : PulseLayoutMode.phone).rawValue,
                forKey: PulseSettingsKeys.layoutMode
            )
        }
    }

    func application(
        _ application: UIApplication,
        supportedInterfaceOrientationsFor window: UIWindow?
    ) -> UIInterfaceOrientationMask {
        if OrientationLock.shared.isLandscape {
            return .landscape
        }
        return UIDevice.current.userInterfaceIdiom == .pad ? .all : .allButUpsideDown
    }
}

@main
struct PulseDSPApp: App {
    @UIApplicationDelegateAdaptor(AppDelegate.self) var appDelegate
    @Environment(\.scenePhase) private var scenePhase

    @StateObject private var library: LibraryManager
    @StateObject private var playback: PlaybackController
    @StateObject private var lyricsManager: LyricsManager
    @State private var wasInBackground: Bool = false

    init() {
        UserDefaults.standard.register(defaults: [
            PulseSettingsKeys.language: AppLanguage.systemDefault.rawValue
        ])
        let lib = LibraryManager()
        let pb = PlaybackController(library: lib)
        PlaybackController.bindRemoteCommands(to: pb)
        pb.setPowerSavingMode(UserDefaults.standard.bool(forKey: PulseSettingsKeys.powerSavingModeEnabled))
        let lyr = LyricsManager()
        pb.onTrackChangedForLyrics = { [weak lyr] track in
            lyr?.loadLyrics(for: track)
        }
        pb.restorePersistedQueue()
        _library = StateObject(wrappedValue: lib)
        _playback = StateObject(wrappedValue: pb)
        _lyricsManager = StateObject(wrappedValue: lyr)
    }

    var body: some Scene {
        WindowGroup {
            RootView()
                .environmentObject(library)
                .environmentObject(playback)
                .environmentObject(lyricsManager)
                .preferredColorScheme(.dark)
                .onChange(of: scenePhase) { newPhase in
                    switch newPhase {
                    case .active:
                        playback.handleScenePhaseChange(isActive: true)
                        lyricsManager.setForeground(true)
                        if wasInBackground {
                            wasInBackground = false
                            library.rescanIfNeeded()
                        }
                    case .inactive:
                        playback.handleScenePhaseChange(isActive: false)
                        lyricsManager.setForeground(false)
                        UIApplication.shared.isIdleTimerDisabled = false
                    case .background:
                        wasInBackground = true
                        playback.handleScenePhaseChange(isActive: false)
                        lyricsManager.setForeground(false)
                        UIApplication.shared.isIdleTimerDisabled = false
                    @unknown default:
                        break
                    }
                }
        }
    }
}
