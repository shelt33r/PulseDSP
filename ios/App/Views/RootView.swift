import SwiftUI
import UIKit
import UniformTypeIdentifiers

// Re-enable native interactive edge-swipe back gesture on NavigationStack destinations
// even when `.toolbar(.hidden, for: .navigationBar)` is applied.
extension UINavigationController: UIGestureRecognizerDelegate {
    override open func viewDidLoad() {
        super.viewDidLoad()
        interactivePopGestureRecognizer?.delegate = self
    }

    public func gestureRecognizerShouldBegin(_ gestureRecognizer: UIGestureRecognizer) -> Bool {
        guard gestureRecognizer === interactivePopGestureRecognizer else {
            return true
        }
        return viewControllers.count > 1 && transitionCoordinator == nil
    }
}

enum AppTab: Int, CaseIterable, Sendable {
    case home = 0
    case library = 1
    case settings = 2

    func localizedTitle(_ strings: PulseStrings) -> String {
        switch self {
        case .home:     return strings.tabHome
        case .library:  return strings.tabLibrary
        case .settings: return strings.tabSettings
        }
    }

    var systemImage: String {
        switch self {
        case .home:     return "house.fill"
        case .library:  return "square.stack.fill"
        case .settings: return "gearshape.fill"
        }
    }
}

struct RootView: View {
    @EnvironmentObject private var library: LibraryManager
    @EnvironmentObject private var playback: PlaybackController
    @EnvironmentObject private var lyricsManager: LyricsManager
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass
    @StateObject private var incomingImporter = IncomingImportHandler()

    @AppStorage(PulseSettingsKeys.oledModeEnabled) private var oledModeEnabled: Bool = false
    @AppStorage(PulseSettingsKeys.powerSavingModeEnabled) private var powerSavingModeEnabled: Bool = false
    @AppStorage(PulseSettingsKeys.language) private var languageCode: String = AppLanguage.ru.rawValue
    @AppStorage(PulseSettingsKeys.importExternalLrcEnabled) private var importExternalLrcEnabled: Bool = false
    @AppStorage(PulseSettingsKeys.layoutMode) private var layoutModeRaw: String = PulseLayoutMode.auto.rawValue

    private var isTabletLayout: Bool {
        switch PulseLayoutMode(rawValue: layoutModeRaw) ?? .auto {
        case .tablet: return true
        case .phone: return false
        case .auto:
            if horizontalSizeClass == .compact {
                return false
            }
            if UserDefaults.standard.object(forKey: PulseSettingsKeys.detectedIsTablet) != nil {
                return UserDefaults.standard.bool(forKey: PulseSettingsKeys.detectedIsTablet)
            }
            return UIDevice.current.userInterfaceIdiom == .pad
        }
    }

    @State private var selectedTab: AppTab = .home
    @State private var libraryNavigationPath: [LibraryRoute] = []
    @State private var homeNavigationPath: [HomeRoute] = []
    @State private var isPlayerPresented: Bool = false
    @State private var isSettingsPresented: Bool = false
    @State private var isDSPPresented: Bool = false
    @State private var lrcEditorTrack: Track? = nil

    private var strings: PulseStrings {
        PulseStrings(languageCode)
    }

    var body: some View {
        rootLayout
            .sheet(isPresented: $isSettingsPresented) {
                settingsSheet
            }
            .sheet(isPresented: $isDSPPresented) {
                dspSheet
            }
            .sheet(item: $lrcEditorTrack) { track in
                lrcEditorSheet(track)
            }
            .onChange(of: isPlayerPresented) { _ in
                updateHighFrequencyProgress()
            }
            .onChange(of: lrcEditorTrack?.id) { _ in
                updateHighFrequencyProgress()
            }
            .onChange(of: powerSavingModeEnabled) { enabled in
                playback.setPowerSavingMode(enabled)
            }
            .onOpenURL { url in
                incomingImporter.handleIncomingURL(
                    url,
                    library: library,
                    playback: playback,
                    lyricsManager: lyricsManager
                )
            }
    }

    private var rootLayout: some View {
        GeometryReader { geo in
            let useSideNav = isTabletLayout || geo.size.width > geo.size.height
            ZStack(alignment: .bottom) {
                PulseTheme.background(oled: oledModeEnabled)
                    .ignoresSafeArea()
                if useSideNav {
                    HStack(spacing: 0) {
                        tabletSidebarRail
                            .padding(.leading, geo.safeAreaInsets.leading)
                            .background(
                                oledModeEnabled ? Color.black : Color(red: 0.08, green: 0.08, blue: 0.10)
                            )
                        ZStack(alignment: .bottom) {
                            tabContent
                            statusBanner
                            if playback.currentTrack != nil {
                                miniPlayer
                                    .padding(.trailing, geo.safeAreaInsets.trailing)
                                    .padding(.bottom, 10)
                            }
                        }
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                    }
                } else {
                    ZStack(alignment: .bottom) {
                        tabContent
                        statusBanner
                        bottomChrome
                    }
                }
                playerOverlay
            }
        }
        .ignoresSafeArea(.container, edges: .horizontal)
    }

    private var tabletSidebarRail: some View {
        VStack(spacing: 14) {
            Spacer().frame(height: 12)
            ForEach(AppTab.allCases, id: \.rawValue) { tab in
                let activeTab = isSettingsPresented ? .settings : selectedTab
                let isSelected = activeTab == tab
                Button {
                    selectTab(tab)
                } label: {
                    VStack(spacing: 4) {
                        Image(systemName: tab.systemImage)
                            .font(.system(size: 19, weight: .medium))
                        Text(tab.localizedTitle(strings))
                            .font(.system(size: 10.5, weight: isSelected ? .bold : .medium))
                            .lineLimit(1)
                    }
                    .foregroundColor(isSelected ? PulseTheme.accent : Color.white.opacity(0.68))
                    .frame(width: 68, height: 56)
                    .background(
                        RoundedRectangle(cornerRadius: 14, style: .continuous)
                            .fill(isSelected ? PulseTheme.accent.opacity(0.18) : Color.clear)
                    )
                }
            }
            Spacer()
        }
        .padding(.horizontal, 6)
        .background(oledModeEnabled ? Color.black : Color(red: 0.08, green: 0.08, blue: 0.10))
        .overlay(alignment: .trailing) {
            Rectangle()
                .fill(oledModeEnabled ? PulseTheme.oledBorderColor : Color.white.opacity(0.08))
                .frame(width: 0.5)
        }
    }

    @ViewBuilder
    private var tabContent: some View {
        Group {
            switch selectedTab {
            case .home, .settings:
                homeTabView
            case .library:
                libraryTabView
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }

    private var homeTabView: some View {
        HomeView(
            onOpenSettings: { isSettingsPresented = true },
            onOpenImport: { presentFileImport() },
            onOpenFolderPicker: { presentFolderImport() },
            onOpenOnThisDevice: {
                selectedTab = .library
                libraryNavigationPath = [.onThisDevice]
            },
            onOpenLrcEditor: { track in lrcEditorTrack = track },
            onOpenDSP: { isDSPPresented = true },
            navigationPath: $homeNavigationPath
        )
    }

    private var libraryTabView: some View {
        LibraryView(
            navigationPath: $libraryNavigationPath,
            onOpenFolderPicker: { presentFolderImport() },
            onOpenImportFiles: { presentFileImport() },
            onOpenSettings: { isSettingsPresented = true },
            onOpenSearch: {
                selectedTab = .home
                homeNavigationPath.append(.search)
            },
            onOpenLrcEditor: { track in lrcEditorTrack = track },
            onOpenDSP: { isDSPPresented = true }
        )
    }

    @ViewBuilder
    private var statusBanner: some View {
        if library.isImporting {
            importingBanner
        } else if let banner = incomingImporter.bannerMessage ?? library.importBannerMessage {
            messageBanner(banner)
        }
    }

    private var importingBanner: some View {
        let importLabel: String = {
            if let p = library.importProgress, p.totalCount > 1 {
                return "\(strings.importingProgress) \(p.processedCount)/\(p.totalCount)"
            }
            return strings.importingProgress
        }()

        return VStack {
            HStack(spacing: 8) {
                ProgressView()
                    .tint(.white)
                    .scaleEffect(0.85)
                Text(importLabel)
                    .font(.system(size: 13, weight: .semibold).monospacedDigit())
                    .foregroundColor(.white)
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 9)
            .background(Color.black.opacity(0.88))
            .clipShape(Capsule())
            .overlay(
                Capsule().stroke(Color.white.opacity(0.14), lineWidth: 0.5)
            )
            .padding(.top, 10)
            Spacer()
        }
        .allowsHitTesting(false)
    }

    private func messageBanner(_ banner: String) -> some View {
        VStack {
            HStack(spacing: 8) {
                Image(systemName: "checkmark.circle.fill")
                    .foregroundColor(PulseTheme.accent)
                    .font(.system(size: 15, weight: .semibold))
                Text(banner)
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundColor(.white)
                    .lineLimit(2)
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 9)
            .background(Color.black.opacity(0.88))
            .clipShape(Capsule())
            .overlay(
                Capsule().stroke(Color.white.opacity(0.14), lineWidth: 0.5)
            )
            .shadow(color: .black.opacity(0.45), radius: 12, y: 4)
            .padding(.top, 10)
            Spacer()
        }
        .allowsHitTesting(false)
        .transition(.move(edge: .top).combined(with: .opacity))
    }

    // Floating MiniPlayer + Capsule Tab Bar (matched to Android RootScreen.kt)
    private var bottomChrome: some View {
        VStack(spacing: 10) {
            miniPlayer
            tabBar
        }
        .padding(.bottom, 6)
    }

    @ViewBuilder
    private var miniPlayer: some View {
        if let track = playback.currentTrack {
            MiniPlayerView(
                track: track,
                oledModeEnabled: oledModeEnabled,
                showProgress: !isPlayerPresented,
                onTap: {
                    UIApplication.shared.sendAction(
                        #selector(UIResponder.resignFirstResponder),
                        to: nil,
                        from: nil,
                        for: nil
                    )
                    withAnimation(.spring(response: 0.34, dampingFraction: 0.90)) {
                        isPlayerPresented = true
                    }
                }
            )
            .padding(.horizontal, 12)
            .transition(.move(edge: .bottom).combined(with: .opacity))
        }
    }

    private var tabBar: some View {
        CapsuleTabBar(
            activeTab: isSettingsPresented ? .settings : selectedTab,
            oledModeEnabled: oledModeEnabled,
            strings: strings,
            onSelectTab: selectTab
        )
        .padding(.horizontal, 12)
    }

    @ViewBuilder
    private var playerOverlay: some View {
        if isPlayerPresented {
            FullPlayerView(
                onDismiss: dismissPlayer,
                onOpenAlbum: { albumKey in
                    navigateFromPlayerToAlbum(albumKey)
                },
                onOpenArtist: { artistName in
                    navigateFromPlayerToArtist(artistName)
                }
            )
                .environmentObject(library)
                .environmentObject(playback)
                .environmentObject(lyricsManager)
                .transition(.move(edge: .bottom))
                .zIndex(50)
        }
    }

    private func navigateFromPlayerToAlbum(_ albumKey: String) {
        var tx = Transaction()
        tx.disablesAnimations = true
        withTransaction(tx) {
            if selectedTab == .library {
                libraryNavigationPath = [.albumDetail(albumKey)]
            } else {
                selectedTab = .home
                homeNavigationPath = [.albumDetail(albumKey)]
            }
        }
        DispatchQueue.main.async {
            withAnimation(.easeOut(duration: 0.28)) {
                isPlayerPresented = false
            }
        }
    }

    private func navigateFromPlayerToArtist(_ artistName: String) {
        var tx = Transaction()
        tx.disablesAnimations = true
        withTransaction(tx) {
            if selectedTab == .library {
                libraryNavigationPath = [.artistDetail(artistName)]
            } else {
                selectedTab = .home
                homeNavigationPath = [.artistDetail(artistName)]
            }
        }
        DispatchQueue.main.async {
            withAnimation(.easeOut(duration: 0.28)) {
                isPlayerPresented = false
            }
        }
    }

    private var settingsSheet: some View {
        SettingsSheetView(
            onOpenFolderPicker: nil,
            onOpenImportFiles: {
                isSettingsPresented = false
                DispatchQueue.main.asyncAfter(deadline: .now() + 0.45) {
                    presentFileImport()
                }
            }
        )
        .environmentObject(library)
        .environmentObject(playback)
        .environmentObject(lyricsManager)
    }

    private var dspSheet: some View {
        DSPSheetView()
            .environmentObject(playback)
    }

    private func lrcEditorSheet(_ track: Track) -> some View {
        LrcEditorView(track: track)
            .environmentObject(playback)
            .environmentObject(lyricsManager)
    }

    private func selectTab(_ tab: AppTab) {
        if tab == .settings {
            isSettingsPresented = true
            return
        }
        if tab == .library && selectedTab == .library {
            libraryNavigationPath.removeAll()
        } else if tab != .library {
            libraryNavigationPath.removeAll()
        }
        if tab == .home && selectedTab == .home {
            homeNavigationPath.removeAll()
        } else if tab != .home {
            homeNavigationPath.removeAll()
        }
        withAnimation(.easeInOut(duration: 0.18)) {
            selectedTab = tab
        }
    }

    private func dismissPlayer() {
        var tx = Transaction()
        tx.disablesAnimations = true
        withTransaction(tx) {
            isPlayerPresented = false
        }
    }

    private func updateHighFrequencyProgress() {
        playback.setHighFrequencyProgressEnabled(isPlayerPresented || lrcEditorTrack != nil)
    }

    private func presentFileImport() {
        DocumentPickerPresenter.shared.presentFilePicker(includeLyrics: importExternalLrcEnabled) { urls in
            library.importFiles(from: urls)
        }
    }

    private func presentFolderImport() {
        DocumentPickerPresenter.shared.presentFolderPicker { folderURL in
            library.addBookmarkedFolder(folderURL)
        }
    }
}

struct MiniPlayerProgressBar: View {
    @ObservedObject var progress: PlaybackProgressModel

    private var ratio: Double {
        guard progress.duration > 0 else { return 0 }
        return min(1.0, max(0.0, progress.currentTime / progress.duration))
    }

    var body: some View {
        GeometryReader { geo in
            ZStack(alignment: .leading) {
                Rectangle().fill(Color.white.opacity(0.12))
                Rectangle()
                    .fill(PulseTheme.accent)
                    .frame(width: max(geo.size.width * 0.01, geo.size.width * ratio))
            }
            .drawingGroup()
        }
        .frame(height: 2.5)
    }
}

struct MiniPlayerView: View {
    @EnvironmentObject private var playback: PlaybackController
    let track: Track
    let oledModeEnabled: Bool
    var showProgress: Bool = true
    let onTap: () -> Void

    var body: some View {
        VStack(spacing: 0) {
            HStack(spacing: 12) {
                ArtworkImageView(track: track, cornerRadius: 8, size: 42)

                VStack(alignment: .leading, spacing: 3) {
                    Text(track.title)
                        .font(.system(size: 15, weight: .bold))
                        .foregroundColor(.white)
                        .lineLimit(1)
                    Text(track.artist)
                        .font(.system(size: 13, weight: .regular))
                        .foregroundColor(PulseTheme.secondaryText)
                        .lineLimit(1)
                }

                Spacer(minLength: 6)

                Button {
                    playback.previousTrack()
                } label: {
                    Image(systemName: "backward.fill")
                        .font(.system(size: 16, weight: .semibold))
                        .foregroundColor(.white)
                        .frame(width: 34, height: 34)
                }

                Button {
                    playback.togglePlayPause()
                } label: {
                    Image(systemName: playback.isPlaying ? "pause.fill" : "play.fill")
                        .font(.system(size: 20, weight: .semibold))
                        .foregroundColor(.white)
                        .frame(width: 36, height: 36)
                }

                Button {
                    playback.nextTrack()
                } label: {
                    Image(systemName: "forward.fill")
                        .font(.system(size: 16, weight: .semibold))
                        .foregroundColor(.white)
                        .frame(width: 34, height: 34)
                }
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 8)

            if showProgress {
                MiniPlayerProgressBar(progress: playback.progress)
            } else {
                Rectangle()
                    .fill(Color.white.opacity(0.12))
                    .frame(height: 2.5)
            }
        }
        .background(Color.black)
        .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 16, style: .continuous)
                .stroke(oledModeEnabled ? PulseTheme.oledBorderColor : Color.white.opacity(0.10), lineWidth: 0.5)
        )
        .contentShape(Rectangle())
        .onTapGesture(perform: onTap)
    }
}

struct CapsuleTabBar: View {
    let activeTab: AppTab
    let oledModeEnabled: Bool
    let strings: PulseStrings
    let onSelectTab: (AppTab) -> Void

    var body: some View {
        HStack(spacing: 4) {
            ForEach(AppTab.allCases, id: \.rawValue) { tab in
                let isSelected = activeTab == tab
                Button {
                    onSelectTab(tab)
                } label: {
                    VStack(spacing: 3) {
                        Image(systemName: tab.systemImage)
                            .font(.system(size: 18, weight: .medium))
                        Text(tab.localizedTitle(strings))
                            .font(.system(size: 10.5, weight: isSelected ? .bold : .medium))
                            .lineLimit(1)
                    }
                    .foregroundColor(isSelected ? PulseTheme.accent : Color.white.opacity(0.75))
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 7)
                    .background(
                        Capsule()
                            .fill(isSelected ? PulseTheme.accent.opacity(0.18) : Color.clear)
                    )
                }
            }
        }
        .padding(5)
        .background(Color.black)
        .clipShape(Capsule())
        .overlay(
            Capsule().stroke(oledModeEnabled ? PulseTheme.oledBorderColor : Color.white.opacity(0.10), lineWidth: 0.5)
        )
    }
}
