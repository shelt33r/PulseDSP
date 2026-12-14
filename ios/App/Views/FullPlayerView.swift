import SwiftUI
import UniformTypeIdentifiers

struct FullPlayerView: View {
    @Environment(\.dismiss) private var dismiss
    @EnvironmentObject private var library: LibraryManager
    @EnvironmentObject private var playback: PlaybackController
    @EnvironmentObject private var lyricsManager: LyricsManager

    @State private var displayMode: PlayerDisplayMode = .artwork
    @State private var isDSPSheetPresented = false
    @State private var isLrcEditorPresented = false
    @State private var isLrcImporterPresented = false
    @State private var playerDragOffset: CGFloat = 0
    @State private var lyricsDragOffset: CGFloat = 0

    private var track: Track? { playback.currentTrack }
    private var isLyricsVisible: Bool { displayMode == .lyrics }

    var body: some View {
        ZStack {
            StaticBlurredBackdropView(track: track)

            VStack(spacing: 0) {
                // Top Header Bar (mode-aware swipe-down: closes only lyrics when lyrics visible)
                HStack {
                    Button {
                        dismiss()
                    } label: {
                        Circle()
                            .fill(Color.white.opacity(0.14))
                            .frame(width: 36, height: 36)
                            .overlay(
                                Image(systemName: "chevron.down")
                                    .font(.system(size: 15, weight: .semibold))
                                    .foregroundColor(.white)
                            )
                    }

                    Spacer()

                    Capsule()
                        .fill(Color.white.opacity(0.35))
                        .frame(width: 40, height: 5)

                    Spacer()

                    if isLyricsVisible {
                        lyricsMenuButton
                    } else {
                        Color.clear.frame(width: 36, height: 36)
                    }
                }
                .padding(.horizontal, 18)
                .padding(.top, 8)
                .padding(.bottom, 8)
                .contentShape(Rectangle())
                .gesture(headerSwipeGesture)

                // Main Content Area
                Group {
                    switch displayMode {
                    case .artwork:
                        artworkModeContent
                            .gesture(artworkDismissGesture)
                    case .lyrics:
                        ZStack(alignment: .top) {
                            LyricsView(
                                onOpenEditor: { isLrcEditorPresented = true },
                                onRetrySearch: {
                                    lyricsManager.loadLyrics(for: track, forceNetworkRetry: true)
                                }
                            )
                            // Upper swipe-down strip to close ONLY lyrics smoothly without dismissing player
                            Color.clear
                                .frame(height: 56)
                                .contentShape(Rectangle())
                                .gesture(lyricsOnlyDismissGesture)
                        }
                        .offset(y: lyricsDragOffset)
                        .opacity(max(0.25, 1.0 - Double(lyricsDragOffset / 240.0)))
                    case .queue:
                        QueueView()
                            .offset(y: lyricsDragOffset)
                    }
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)

                // Shared Bottom Controls Bar
                PlayerControlsBar(
                    displayMode: $displayMode,
                    onOpenDSP: { isDSPSheetPresented = true }
                )
                .padding(.horizontal, 22)
                .padding(.bottom, 18)
                .padding(.top, 8)
            }
        }
        .offset(y: playerDragOffset)
        .onChange(of: displayMode) { _ in
            lyricsDragOffset = 0
            if displayMode != .artwork {
                playerDragOffset = 0
            }
        }
        .sheet(isPresented: $isDSPSheetPresented) {
            DSPSheetView()
                .environmentObject(playback)
        }
        .sheet(isPresented: $isLrcEditorPresented) {
            if let t = track {
                LrcEditorView(track: t)
                    .environmentObject(playback)
                    .environmentObject(lyricsManager)
            }
        }
        .fileImporter(
            isPresented: $isLrcImporterPresented,
            allowedContentTypes: [UTType(filenameExtension: "lrc") ?? .plainText],
            allowsMultipleSelection: false
        ) { result in
            if case .success(let urls) = result,
               let url = urls.first,
               let t = track {
                let accessed = url.startAccessingSecurityScopedResource()
                defer { if accessed { url.stopAccessingSecurityScopedResource() } }
                if let content = try? String(contentsOf: url, encoding: .utf8) {
                    let parsed = lyricsManager.parseLrcWithCoreDSP(content)
                    lyricsManager.saveLrc(lines: parsed, for: t)
                }
            }
        }
    }

    private var headerSwipeGesture: some Gesture {
        DragGesture(minimumDistance: 10)
            .onChanged { value in
                guard value.translation.height > 0 else { return }
                if isLyricsVisible || displayMode == .queue {
                    lyricsDragOffset = value.translation.height
                } else {
                    playerDragOffset = value.translation.height
                }
            }
            .onEnded { value in
                if isLyricsVisible || displayMode == .queue {
                    if value.translation.height > 80 || value.predictedEndTranslation.height > 140 {
                        withAnimation(.spring(response: 0.38, dampingFraction: 0.82)) {
                            displayMode = .artwork
                            lyricsDragOffset = 0
                        }
                    } else {
                        withAnimation(.spring(response: 0.38, dampingFraction: 0.82)) {
                            lyricsDragOffset = 0
                        }
                    }
                } else {
                    if value.translation.height > 120 || value.predictedEndTranslation.height > 200 {
                        dismiss()
                    } else {
                        withAnimation(.spring(response: 0.35, dampingFraction: 0.82)) {
                            playerDragOffset = 0
                        }
                    }
                }
            }
    }

    private var lyricsOnlyDismissGesture: some Gesture {
        DragGesture(minimumDistance: 10)
            .onChanged { value in
                guard value.translation.height > 0 else { return }
                lyricsDragOffset = value.translation.height
            }
            .onEnded { value in
                if value.translation.height > 80 || value.predictedEndTranslation.height > 140 {
                    withAnimation(.spring(response: 0.38, dampingFraction: 0.82)) {
                        displayMode = .artwork
                        lyricsDragOffset = 0
                    }
                } else {
                    withAnimation(.spring(response: 0.38, dampingFraction: 0.82)) {
                        lyricsDragOffset = 0
                    }
                }
            }
    }

    private var artworkDismissGesture: some Gesture {
        DragGesture(minimumDistance: 12)
            .onChanged { value in
                guard value.translation.height > 0 else { return }
                playerDragOffset = value.translation.height
            }
            .onEnded { value in
                if value.translation.height > 120 || value.predictedEndTranslation.height > 200 {
                    dismiss()
                } else {
                    withAnimation(.spring(response: 0.35, dampingFraction: 0.82)) {
                        playerDragOffset = 0
                    }
                }
            }
    }

    private var artworkModeContent: some View {
        VStack(spacing: 24) {
            Spacer(minLength: 8)

            ArtworkImageView(track: track, cornerRadius: 16)
                .aspectRatio(1.0, contentMode: .fit)
                .frame(maxWidth: 340, maxHeight: 340)
                .shadow(color: .black.opacity(0.45), radius: 24, y: 12)
                .scaleEffect(playback.isPlaying ? 1.0 : 0.88)
                .animation(.spring(response: 0.35, dampingFraction: 0.78), value: playback.isPlaying)
                .padding(.horizontal, 26)

            Spacer(minLength: 8)

            // Title, Artist + Heart & ••• buttons
            HStack(alignment: .center, spacing: 12) {
                VStack(alignment: .leading, spacing: 4) {
                    Text(track?.title ?? "Нет трека")
                        .font(PulseTheme.playerTitleFont)
                        .foregroundColor(.white)
                        .lineLimit(2)

                    Text(track?.artist ?? "")
                        .font(PulseTheme.playerSubtitleFont)
                        .foregroundColor(PulseTheme.secondaryText)
                        .lineLimit(1)
                }

                Spacer(minLength: 8)

                if let t = track {
                    Button {
                        library.toggleFavorite(t)
                    } label: {
                        Circle()
                            .fill(Color.white.opacity(0.14))
                            .frame(width: 38, height: 38)
                            .overlay(
                                Image(systemName: library.isFavorite(t) ? "heart.fill" : "heart")
                                    .font(.system(size: 16, weight: .semibold))
                                    .foregroundColor(library.isFavorite(t) ? PulseTheme.accent : .white)
                            )
                    }

                    Menu {
                        Button {
                            isLrcEditorPresented = true
                        } label: {
                            Label("Редактор .lrc", systemImage: "quote.bubble")
                        }
                        Button {
                            isLrcImporterPresented = true
                        } label: {
                            Label("Импортировать .lrc", systemImage: "doc.badge.plus")
                        }
                        Button {
                            isDSPSheetPresented = true
                        } label: {
                            Label("DSP и RoughRider3", systemImage: "slider.horizontal.3")
                        }
                    } label: {
                        Circle()
                            .fill(Color.white.opacity(0.14))
                            .frame(width: 38, height: 38)
                            .overlay(
                                Image(systemName: "ellipsis")
                                    .font(.system(size: 16, weight: .semibold))
                                    .foregroundColor(.white)
                            )
                    }
                }
            }
            .padding(.horizontal, 24)
            .padding(.bottom, 6)
        }
    }

    private var lyricsMenuButton: some View {
        Menu {
            Button {
                isLrcEditorPresented = true
            } label: {
                Label("Редактор .lrc", systemImage: "pencil")
            }
            Button {
                isLrcImporterPresented = true
            } label: {
                Label("Импортировать .lrc", systemImage: "doc.badge.plus")
            }
            Button {
                lyricsManager.loadLyrics(for: track, forceNetworkRetry: true)
            } label: {
                Label("Найти текст заново", systemImage: "arrow.clockwise")
            }
        } label: {
            Circle()
                .fill(Color.white.opacity(0.14))
                .frame(width: 36, height: 36)
                .overlay(
                    Image(systemName: "ellipsis")
                        .font(.system(size: 15, weight: .semibold))
                        .foregroundColor(.white)
                )
        }
    }
}
