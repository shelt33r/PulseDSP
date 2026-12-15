import SwiftUI
import UniformTypeIdentifiers

enum AppTab: Int, CaseIterable, Sendable {
    case home = 0
    case library = 1
    case settings = 2

    var title: String {
        switch self {
        case .home:     return "Главная"
        case .library:  return "Медиатека"
        case .settings: return "Настройки"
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
    @StateObject private var incomingImporter = IncomingImportHandler()

    @State private var selectedTab: AppTab = .home
    @State private var isPlayerPresented: Bool = false
    @State private var isSettingsPresented: Bool = false
    @State private var isDSPPresented: Bool = false
    @State private var isImporterPresented: Bool = false
    @State private var isFolderImporterPresented: Bool = false
    @State private var lrcEditorTrack: Track? = nil

    var body: some View {
        ZStack(alignment: .bottom) {
            PulseTheme.background.ignoresSafeArea()

            Group {
                switch selectedTab {
                case .home, .settings:
                    HomeView(
                        onOpenSettings: { isSettingsPresented = true },
                        onOpenImport: { isImporterPresented = true },
                        onOpenFolderPicker: { isFolderImporterPresented = true },
                        onOpenOnThisDevice: { selectedTab = .library },
                        onOpenLrcEditor: { track in lrcEditorTrack = track },
                        onOpenDSP: { isDSPPresented = true }
                    )
                case .library:
                    LibraryView(
                        onOpenFolderPicker: { isFolderImporterPresented = true },
                        onOpenLrcEditor: { track in lrcEditorTrack = track },
                        onOpenDSP: { isDSPPresented = true }
                    )
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)

            if library.isImporting {
                VStack {
                    HStack(spacing: 8) {
                        ProgressView()
                            .tint(.white)
                            .scaleEffect(0.85)
                        Text("Копирование в папку PulseDSP...")
                            .font(.system(size: 13, weight: .semibold))
                            .foregroundColor(.white)
                    }
                    .padding(.horizontal, 14)
                    .padding(.vertical, 8)
                    .background(.ultraThinMaterial)
                    .background(Color.black.opacity(0.65))
                    .clipShape(Capsule())
                    .padding(.top, 8)
                    Spacer()
                }
                .allowsHitTesting(false)
            } else if let banner = incomingImporter.bannerMessage {
                VStack {
                    HStack(spacing: 8) {
                        Image(systemName: "checkmark.circle.fill")
                            .foregroundColor(PulseTheme.accent)
                            .font(.system(size: 14, weight: .semibold))
                        Text(banner)
                            .font(.system(size: 13, weight: .semibold))
                            .foregroundColor(.white)
                            .lineLimit(1)
                    }
                    .padding(.horizontal, 14)
                    .padding(.vertical, 8)
                    .background(.ultraThinMaterial)
                    .background(Color.black.opacity(0.75))
                    .clipShape(Capsule())
                    .padding(.top, 8)
                    Spacer()
                }
                .allowsHitTesting(false)
                .transition(.move(edge: .top).combined(with: .opacity))
            }

            // Floating MiniPlayer + Capsule Tab Bar
            VStack(spacing: 10) {
                if let track = playback.currentTrack {
                    MiniPlayerView(track: track) {
                        isPlayerPresented = true
                    }
                    .padding(.horizontal, 12)
                    .transition(.move(edge: .bottom).combined(with: .opacity))
                }

                CapsuleTabBar(
                    activeTab: isSettingsPresented ? .settings : selectedTab,
                    onSelectTab: { tab in
                        if tab == .settings {
                            isSettingsPresented = true
                        } else {
                            withAnimation(.easeInOut(duration: 0.18)) {
                                selectedTab = tab
                            }
                        }
                    }
                )
                .padding(.horizontal, 12)
            }
            .padding(.bottom, 6)
        }
        .fullScreenCover(isPresented: $isPlayerPresented) {
            FullPlayerView()
                .environmentObject(library)
                .environmentObject(playback)
                .environmentObject(lyricsManager)
        }
        .sheet(isPresented: $isSettingsPresented) {
            SettingsSheetView(
                onOpenFolderPicker: {
                    isSettingsPresented = false
                    DispatchQueue.main.asyncAfter(deadline: .now() + 0.3) {
                        isFolderImporterPresented = true
                    }
                },
                onOpenImportFiles: {
                    isSettingsPresented = false
                    DispatchQueue.main.asyncAfter(deadline: .now() + 0.3) {
                        isImporterPresented = true
                    }
                }
            )
            .environmentObject(library)
            .environmentObject(playback)
        }
        .sheet(isPresented: $isDSPPresented) {
            DSPSheetView()
                .environmentObject(playback)
        }
        .sheet(item: $lrcEditorTrack) { track in
            LrcEditorView(track: track)
                .environmentObject(playback)
                .environmentObject(lyricsManager)
        }
        .sheet(isPresented: $isImporterPresented) {
            MusicFilePicker { urls in
                library.importFiles(from: urls)
            }
        }
        .sheet(isPresented: $isFolderImporterPresented) {
            MusicFolderPicker { folderURL in
                library.importFolder(from: folderURL)
            }
        }
        .onChange(of: playback.currentTrack?.id) { _ in
            lyricsManager.loadLyrics(for: playback.currentTrack)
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
}

struct MiniPlayerView: View {
    @EnvironmentObject private var playback: PlaybackController
    let track: Track
    let onTap: () -> Void

    private var progress: Double {
        guard playback.duration > 0 else { return 0 }
        return min(1.0, max(0.0, playback.currentTime / playback.duration))
    }

    var body: some View {
        VStack(spacing: 0) {
            HStack(spacing: 12) {
                ArtworkImageView(track: track, cornerRadius: 8, size: 42)

                VStack(alignment: .leading, spacing: 2) {
                    Text(track.title)
                        .font(.system(size: 15, weight: .semibold))
                        .foregroundColor(.white)
                        .lineLimit(1)
                    Text(track.artist)
                        .font(.system(size: 13, weight: .regular))
                        .foregroundColor(PulseTheme.secondaryText)
                        .lineLimit(1)
                }

                Spacer(minLength: 8)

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
                        .font(.system(size: 18, weight: .semibold))
                        .foregroundColor(.white)
                        .frame(width: 36, height: 36)
                }
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 8)

            GeometryReader { geo in
                ZStack(alignment: .leading) {
                    Rectangle().fill(Color.white.opacity(0.12))
                    Rectangle()
                        .fill(PulseTheme.accent)
                        .frame(width: geo.size.width * progress)
                }
            }
            .frame(height: 2.5)
        }
        .background(Color.black)
        .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 16, style: .continuous)
                .stroke(Color.white.opacity(0.10), lineWidth: 0.5)
        )
        .shadow(color: .black.opacity(0.45), radius: 14, y: 6)
        .contentShape(Rectangle())
        .onTapGesture {
            onTap()
        }
    }
}

struct CapsuleTabBar: View {
    let activeTab: AppTab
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
                        Text(tab.title)
                            .font(.system(size: 10.5, weight: .medium))
                    }
                    .foregroundColor(isSelected ? PulseTheme.accent : Color.white.opacity(0.75))
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 8)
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
            Capsule().stroke(Color.white.opacity(0.10), lineWidth: 0.5)
        )
        .shadow(color: .black.opacity(0.45), radius: 14, y: 6)
    }
}
