import SwiftUI
import UIKit

@MainActor
final class OrientationLock {
    static let shared = OrientationLock()
    var isLandscape: Bool = false
}

final class AppDelegate: NSObject, UIApplicationDelegate {
    func application(
        _ application: UIApplication,
        didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]? = nil
    ) -> Bool {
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
        let lib = LibraryManager()
        let pb = PlaybackController(library: lib)
        let lyr = LyricsManager()
        pb.onTrackChangedForLyrics = { [weak lyr] track in
            lyr?.loadLyrics(for: track)
        }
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
                        library.rescan()
                    case .background:
                        playback.handleScenePhaseChange(isActive: false)
                    default:
                        break
                    }
                }
                .onOpenURL { url in
                    library.importFile(from: url)
                }
        }
    }
}
