import SwiftUI
import UIKit

@MainActor
final class OrientationLock {
    static let shared = OrientationLock()
    var isLandscape: Bool = false

    func setLandscape(_ landscape: Bool) {
        isLandscape = landscape
        let mask: UIInterfaceOrientationMask = landscape ? .landscape : .portrait
        for scene in UIApplication.shared.connectedScenes {
            guard let windowScene = scene as? UIWindowScene else { continue }
            for window in windowScene.windows {
                window.rootViewController?.setNeedsUpdateOfSupportedInterfaceOrientations()
            }
            windowScene.requestGeometryUpdate(.iOS(interfaceOrientations: mask)) { _ in }
        }
    }
}

final class AppDelegate: NSObject, UIApplicationDelegate {
    func application(
        _ application: UIApplication,
        didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]? = nil
    ) -> Bool {
        PlaybackController.configureAudioSession()
        application.beginReceivingRemoteControlEvents()
        PlaybackController.registerRemoteCommandsIfNeeded()
        URLCache.shared = URLCache(memoryCapacity: 12 * 1024 * 1024, diskCapacity: 32 * 1024 * 1024)
        LibraryManager.ensureDocumentsFolderVisible()
        return true
    }

    func application(
        _ application: UIApplication,
        supportedInterfaceOrientationsFor window: UIWindow?
    ) -> UIInterfaceOrientationMask {
        OrientationLock.shared.isLandscape ? .landscape : .portrait
    }
}

@main
struct PulseDSPApp: App {
    @UIApplicationDelegateAdaptor(AppDelegate.self) var appDelegate
    @Environment(\.scenePhase) private var scenePhase

    @StateObject private var library: LibraryManager
    @StateObject private var playback: PlaybackController
    @StateObject private var lyricsManager: LyricsManager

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
                        library.rescanIfNeeded()
                    case .inactive, .background:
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
