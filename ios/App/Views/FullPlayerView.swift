import SwiftUI
import UIKit
import UniformTypeIdentifiers

struct FullPlayerView: View {
    var onDismiss: (() -> Void)? = nil
    var onOpenAlbum: ((String) -> Void)? = nil
    var onOpenArtist: ((String) -> Void)? = nil

    @Environment(\.dismiss) private var dismiss
    @Environment(\.scenePhase) private var scenePhase
    @EnvironmentObject private var library: LibraryManager
    @EnvironmentObject private var playback: PlaybackController
    @EnvironmentObject private var lyricsManager: LyricsManager

    @AppStorage(PulseSettingsKeys.artworkCornerRadius) private var artworkCornerRadius: Double = 16.0
    @AppStorage(PulseSettingsKeys.keepScreenOnPlayer) private var keepScreenOnPlayer: Bool = false
    @AppStorage(PulseSettingsKeys.keepScreenOnLyrics) private var keepScreenOnLyrics: Bool = false
    @AppStorage(PulseSettingsKeys.language) private var languageCode: String = AppLanguage.ru.rawValue

    @State private var displayMode: PlayerDisplayMode = .artwork
    @State private var accentColor: Color = PulseTheme.accent
    @State private var isDSPSheetPresented = false
    @State private var isLrcEditorPresented = false
    @State private var isLrcImporterPresented = false
    @State private var isSleepTimerDialogPresented = false
    @State private var isCustomSleepAlertPresented = false
    @State private var customSleepMinutesText = "20"
    @State private var playerDragOffset: CGFloat = 0
    @State private var lyricsDragOffset: CGFloat = 0
    @State private var artworkOffsetX: CGFloat = 0
    @State private var artworkAlpha: Double = 1.0
    @State private var isArtworkSwiping: Bool = false
    @State private var isArtworkHorizontalLock: Bool = false
    @State private var isArtworkTransitioning: Bool = false
    @State private var isDismissing: Bool = false

    private var dragCornerRadius: CGFloat {
        playerDragOffset > 0 ? min(36, playerDragOffset * 0.28) : 0
    }

    private var track: Track? { playback.currentTrack }
    private var isLyricsVisible: Bool { displayMode == .lyrics }
    private var strings: PulseStrings { PulseStrings(languageCode) }

    private var shouldKeepScreenOn: Bool {
        scenePhase == .active && (keepScreenOnPlayer || (keepScreenOnLyrics && displayMode == .lyrics))
    }

    var body: some View {
        GeometryReader { geo in
            let isTwoPane = geo.size.width > geo.size.height

            Group {
                if isTwoPane {
                    HStack(spacing: 28) {
                        // Left pane (0.45): Top-left dismiss button + centered high-res square artwork
                        ZStack {
                            ArtworkImageView(
                                track: track,
                                cornerRadius: CGFloat(artworkCornerRadius),
                                size: min(geo.size.width * 0.39, geo.size.height * 0.84)
                            )
                            .shadow(
                                color: .black.opacity(playback.isPlaying ? 0.55 : 0.30),
                                radius: playback.isPlaying ? 24 : 12,
                                x: 0,
                                y: 10
                            )
                            VStack {
                                HStack {
                                    Button {
                                        onDismiss()
                                    } label: {
                                        Image(systemName: "chevron.down")
                                            .font(.system(size: 18, weight: .bold))
                                            .foregroundColor(.white)
                                            .frame(width: 40, height: 40)
                                            .background(Circle().fill(Color.black.opacity(0.35)))
                                    }
                                    Spacer()
                                }
                                Spacer()
                            }
                        }
                        .frame(width: geo.size.width * 0.43)
                        .frame(maxHeight: .infinity)

                        // Right pane (0.55): Centered controls by default; smooth toggle to Lyrics or Queue
                        Group {
                            switch displayMode {
                            case .artwork:
                                ScrollView(showsIndicators: false) {
                                    VStack(spacing: 20) {
                                        // Balanced header: symmetric left spacer keeps title/artist optically centered
                                        HStack(alignment: .center, spacing: 8) {
                                            Color.clear.frame(width: 44, height: 44)
                                            VStack(spacing: 4) {
                                                Text(track?.title ?? "")
                                                    .font(.system(size: 23, weight: .bold))
                                                    .foregroundColor(.white)
                                                    .multilineTextAlignment(.center)
                                                    .lineLimit(2)
                                                Text(track?.artist ?? "")
                                                    .font(.system(size: 15, weight: .medium))
                                                    .foregroundColor(.white.opacity(0.72))
                                                    .multilineTextAlignment(.center)
                                                    .lineLimit(1)
                                            }
                                            .frame(maxWidth: .infinity)

                                            if let t = track {
                                                Button {
                                                    library.toggleFavorite(t)
                                                } label: {
                                                    Image(systemName: t.isFavorite ? "heart.fill" : "heart")
                                                        .font(.system(size: 20, weight: .semibold))
                                                        .foregroundColor(t.isFavorite ? Color(red: 1, green: 0.18, blue: 0.33) : .white.opacity(0.85))
                                                        .frame(width: 44, height: 44)
                                                }
                                            } else {
                                                Color.clear.frame(width: 44, height: 44)
                                            }
                                        }
                                        .padding(.horizontal, 12)

                                        PlayerControlsBar(
                                            displayMode: $displayMode,
                                            accentColor: accentColor,
                                            onOpenDSP: { isDSPSheetPresented = true },
                                            onOpenSleepTimer: { isSleepTimerDialogPresented = true },
                                            sleepTimerActive: playback.isSleepTimerActive
                                        )
                                        .padding(.horizontal, 12)
                                    }
                                    .frame(minHeight: max(0, geo.size.height - 28))
                                    .frame(maxWidth: .infinity, alignment: .center)
                                }
                                .transition(.opacity)

                            case .lyrics:
                                VStack(spacing: 8) {
                                    HStack(alignment: .center, spacing: 8) {
                                        Color.clear.frame(width: 40, height: 40)
                                        VStack(spacing: 2) {
                                            Text(track?.title ?? "")
                                                .font(.system(size: 18, weight: .bold))
                                                .foregroundColor(.white)
                                                .multilineTextAlignment(.center)
                                                .lineLimit(1)
                                            Text(track?.artist ?? "")
                                                .font(.system(size: 13.5, weight: .medium))
                                                .foregroundColor(.white.opacity(0.68))
                                                .multilineTextAlignment(.center)
                                                .lineLimit(1)
                                        }
                                        .frame(maxWidth: .infinity)
                                        if let t = track {
                                            Button {
                                                library.toggleFavorite(t)
                                            } label: {
                                                Image(systemName: t.isFavorite ? "heart.fill" : "heart")
                                                    .font(.system(size: 18, weight: .semibold))
                                                    .foregroundColor(t.isFavorite ? Color(red: 1, green: 0.18, blue: 0.33) : .white.opacity(0.8))
                                                    .frame(width: 40, height: 40)
                                            }
                                        } else {
                                            Color.clear.frame(width: 40, height: 40)
                                        }
                                    }
                                    .padding(.horizontal, 12)

                                    LyricsView(
                                        onOpenEditor: { isLrcEditorPresented = true },
                                        onRetrySearch: {
                                            lyricsManager.loadLyrics(for: track, forceNetworkRetry: true)
                                        }
                                    )
                                    .frame(maxWidth: .infinity, maxHeight: .infinity)

                                    PlayerSecondaryActionsRow(
                                        displayMode: $displayMode,
                                        onOpenDSP: { isDSPSheetPresented = true },
                                        onOpenSleepTimer: { isSleepTimerDialogPresented = true },
                                        sleepTimerActive: playback.isSleepTimerActive
                                    )
                                    .padding(.horizontal, 24)
                                    .padding(.bottom, 6)
                                }
                                .transition(.opacity)

                            case .queue:
                                VStack(spacing: 8) {
                                    Text(strings.queueLabel)
                                        .font(.system(size: 18, weight: .bold))
                                        .foregroundColor(.white)
                                        .frame(maxWidth: .infinity, alignment: .center)
                                        .padding(.horizontal, 12)

                                    QueueView()
                                        .frame(maxWidth: .infinity, maxHeight: .infinity)

                                    PlayerSecondaryActionsRow(
                                        displayMode: $displayMode,
                                        onOpenDSP: { isDSPSheetPresented = true },
                                        onOpenSleepTimer: { isSleepTimerDialogPresented = true },
                                        sleepTimerActive: playback.isSleepTimerActive
                                    )
                                    .padding(.horizontal, 24)
                                    .padding(.bottom, 6)
                                }
                                .transition(.opacity)
                            }
                        }
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                        .animation(.easeInOut(duration: 0.2), value: displayMode)
                    }
                    .padding(.horizontal, 24)
                    .padding(.vertical, 14)
                } else {
                    VStack(spacing: 0) {
                        headerBar

                        // Main Content Area
                        Group {
                            switch displayMode {
                            case .artwork:
                                artworkModeContent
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
                            accentColor: accentColor,
                            onOpenDSP: { isDSPSheetPresented = true }
                        )
                        .padding(.horizontal, 22)
                        .padding(.bottom, 16)
                        .padding(.top, 8)
                    }
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
        }
        .background {
            StaticBlurredBackdropView(
                track: track,
                onAccentColor: { newColor in
                    if accentColor != newColor {
                        accentColor = newColor
                    }
                }
            )
            .clipShape(RoundedRectangle(cornerRadius: dragCornerRadius, style: .continuous))
            .ignoresSafeArea()
        }
        .contentShape(Rectangle())
        .offset(y: playerDragOffset)
        .gesture(artworkDismissGesture)
        .onAppear {
            if let t = track,
               let cached = ArtworkBackdropCache.shared.cachedBackdrop(
                   for: t.artworkFileName ?? t.id,
                   blurIntensity: UserDefaults.standard.object(forKey: PulseSettingsKeys.playerBackdropBlurIntensity) as? Double ?? 0.67
               ) {
                accentColor = cached.accentColor
            }
            updateIdleTimer()
        }
        .onDisappear {
            UIApplication.shared.isIdleTimerDisabled = false
        }
        .onChange(of: shouldKeepScreenOn) { _ in
            updateIdleTimer()
        }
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
        .confirmationDialog(
            strings.isEnglish ? "Sleep Timer" : "Таймер сна",
            isPresented: $isSleepTimerDialogPresented,
            titleVisibility: .visible
        ) {
            ForEach([5, 10, 15, 30, 45, 60], id: \.self) { mins in
                Button("\(mins) \(strings.isEnglish ? "min" : "мин")") {
                    playback.startSleepTimer(minutes: mins)
                }
            }
            Button(strings.isEnglish ? "End of track" : "До конца трека") {
                playback.setSleepTimerEndOfTrack()
            }
            Button(strings.isEnglish ? "Custom…" : "Свой…") {
                customSleepMinutesText = "20"
                isCustomSleepAlertPresented = true
            }
            if playback.isSleepTimerActive {
                Button(strings.isEnglish ? "Turn off" : "Выключить", role: .destructive) {
                    playback.cancelSleepTimer()
                }
            }
            Button(strings.cancel, role: .cancel) {}
        }
        .alert(
            strings.isEnglish ? "Custom Sleep Timer" : "Свой таймер сна",
            isPresented: $isCustomSleepAlertPresented
        ) {
            TextField(strings.isEnglish ? "Minutes" : "Минуты", text: $customSleepMinutesText)
                .keyboardType(.numberPad)
            Button(strings.done) {
                if let mins = Int(customSleepMinutesText.trimmingCharacters(in: .whitespaces)), mins > 0 {
                    playback.startSleepTimer(minutes: mins)
                }
            }
            Button(strings.cancel, role: .cancel) {}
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
            allowedContentTypes: [.data],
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

    private var sleepTimerBadgeText: String {
        if playback.sleepTimerEndOfTrack {
            return strings.isEnglish ? "End" : "Конец"
        }
        let m = max(1, (playback.sleepTimerRemainingSeconds + 59) / 60)
        return "\(m)\(strings.isEnglish ? "m" : "м")"
    }

    @ViewBuilder
    private var sleepTimerBadgeButton: some View {
        let badgeContent = Button {
            isSleepTimerDialogPresented = true
        } label: {
            HStack(spacing: 4) {
                Image(systemName: "moon.zzz.fill")
                    .font(.system(size: 11, weight: .semibold))
                Text(sleepTimerBadgeText)
                    .font(.system(size: 12, weight: .bold).monospacedDigit())
            }
            .foregroundColor(.white)
            .padding(.horizontal, 9)
            .padding(.vertical, 5)
            .background(Color.white.opacity(0.14))
            .clipShape(Capsule())
        }
        .buttonStyle(.plain)

        Group {
            if scenePhase == .active {
                TimelineView(.periodic(from: .now, by: 60)) { _ in
                    badgeContent
                }
            } else {
                badgeContent
            }
        }
        .frame(minWidth: 48, minHeight: 36, maxHeight: 36, alignment: .trailing)
    }

    private var headerBar: some View {
        HStack {
            Button {
                dismissPlayer()
            } label: {
                Image(systemName: "chevron.down")
                    .font(.system(size: 16, weight: .semibold))
                    .foregroundColor(.white)
                    .frame(width: 36, height: 36)
                    .background(Color.white.opacity(0.14))
                    .clipShape(Circle())
            }
            .buttonStyle(.plain)
            .frame(width: 48, height: 36, alignment: .leading)

            Spacer()

            Capsule()
                .fill(Color.white.opacity(0.30))
                .frame(width: 38, height: 5)
                .frame(width: 72, height: 28)
                .contentShape(Rectangle())
                .onTapGesture {
                    dismissPlayer()
                }

            Spacer()

            if isLyricsVisible {
                lyricsMenuButton
                    .frame(width: 48, height: 36)
            } else if playback.isSleepTimerActive {
                sleepTimerBadgeButton
            } else {
                Color.clear.frame(width: 48, height: 36)
            }
        }
        .padding(.horizontal, 16)
        .padding(.top, 6)
        .padding(.bottom, 6)
        .contentShape(Rectangle())
        .gesture(headerSwipeGesture)
    }

    private func updateIdleTimer() {
        UIApplication.shared.isIdleTimerDisabled = shouldKeepScreenOn
    }

    private func dismissPlayer() {
        guard !isDismissing else { return }
        isDismissing = true
        let screenHeight = UIScreen.main.bounds.height + 80
        withAnimation(.easeOut(duration: 0.24)) {
            playerDragOffset = screenHeight
        }
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.25) {
            if let onDismiss {
                onDismiss()
            } else {
                dismiss()
            }
        }
    }

    private var headerSwipeGesture: some Gesture {
        DragGesture(minimumDistance: 10)
            .onChanged { value in
                guard !isDismissing else { return }
                let dy = max(0, value.translation.height)
                if isLyricsVisible || displayMode == .queue {
                    lyricsDragOffset = dy
                } else {
                    playerDragOffset = dy
                }
            }
            .onEnded { value in
                guard !isDismissing else { return }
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
                    if value.translation.height > 110 || value.predictedEndTranslation.height > 200 {
                        dismissPlayer()
                    } else {
                        withAnimation(.spring(response: 0.32, dampingFraction: 0.86)) {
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
                guard displayMode == .artwork, !isDismissing, !isArtworkHorizontalLock, abs(artworkOffsetX) < 1 else { return }
                let dx = value.translation.width
                let dy = value.translation.height
                guard dy > abs(dx) * 1.1 else { return }
                playerDragOffset = max(0, dy)
            }
            .onEnded { value in
                guard displayMode == .artwork, !isDismissing else { return }
                if isArtworkHorizontalLock || abs(artworkOffsetX) > 1 {
                    if playerDragOffset != 0 {
                        withAnimation(.spring(response: 0.25, dampingFraction: 0.88)) {
                            playerDragOffset = 0
                        }
                    }
                    return
                }
                if value.translation.height > 110 || value.predictedEndTranslation.height > 200 {
                    dismissPlayer()
                } else {
                    withAnimation(.spring(response: 0.32, dampingFraction: 0.86)) {
                        playerDragOffset = 0
                    }
                }
            }
    }

    private var nextTrackItem: Track? {
        guard !playback.queue.isEmpty else { return nil }
        if playback.currentIndex + 1 < playback.queue.count {
            return playback.queue[playback.currentIndex + 1]
        } else if playback.repeatMode == .all {
            return playback.queue.first
        }
        return nil
    }

    private var prevTrackItem: Track? {
        guard !playback.queue.isEmpty else { return nil }
        if playback.currentIndex - 1 >= 0 {
            return playback.queue[playback.currentIndex - 1]
        } else if playback.repeatMode == .all {
            return playback.queue.last
        }
        return nil
    }

    private var artworkModeContent: some View {
        let corner = CGFloat(artworkCornerRadius)
        let shadowRadius: CGFloat = playback.isPlaying ? 24 : 10
        let shadowOpacity: Double = playback.isPlaying ? 0.48 : 0.26
        let nextItem = nextTrackItem
        let prevItem = prevTrackItem

        return VStack(spacing: 18) {
            GeometryReader { geo in
                let cardWidth = min(630, min(geo.size.width, geo.size.height))
                let stride = cardWidth + 18

                ZStack {
                    // Left neighbor: next track (revealed when swiping right →)
                    if let nextT = nextItem, artworkOffsetX > 0.5 {
                        ArtworkImageView(track: nextT, cornerRadius: corner, size: cardWidth)
                            .offset(x: artworkOffsetX - stride)
                    }

                    // Right neighbor: previous track (revealed when swiping left ←)
                    if let prevT = prevItem, artworkOffsetX < -0.5 {
                        ArtworkImageView(track: prevT, cornerRadius: corner, size: cardWidth)
                            .offset(x: artworkOffsetX + stride)
                    }

                    // Center: active track artwork (solid rounded shadow avoids offscreen image shadow pass during animation)
                    ArtworkImageView(track: track, cornerRadius: corner, size: cardWidth)
                        .background(
                            RoundedRectangle(cornerRadius: corner, style: .continuous)
                                .fill(Color.black.opacity(0.01))
                                .shadow(color: .black.opacity(shadowOpacity), radius: shadowRadius, y: playback.isPlaying ? 12 : 6)
                        )
                        .offset(x: artworkOffsetX)
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .contentShape(Rectangle())
                .simultaneousGesture(
                    DragGesture(minimumDistance: 12)
                        .onChanged { value in
                            guard !isArtworkTransitioning else { return }
                            let dx = value.translation.width
                            let dy = value.translation.height
                            if !isArtworkSwiping {
                                isArtworkSwiping = true
                                isArtworkHorizontalLock = abs(dx) > abs(dy) * 1.3
                            }
                            if isArtworkHorizontalLock {
                                if playerDragOffset != 0 {
                                    playerDragOffset = 0
                                }
                                if dx > 0 && nextItem == nil {
                                    artworkOffsetX = dx * 0.25
                                } else if dx < 0 && prevItem == nil {
                                    artworkOffsetX = dx * 0.25
                                } else {
                                    artworkOffsetX = dx
                                }
                            }
                        }
                        .onEnded { value in
                            guard !isArtworkTransitioning else { return }
                            let wasHorizontal = isArtworkHorizontalLock
                            isArtworkSwiping = false
                            isArtworkHorizontalLock = false
                            guard wasHorizontal else { return }

                            let dx = value.translation.width
                            let predictedDx = value.predictedEndTranslation.width
                            let triggerRight = (dx >= 80 || predictedDx >= 170) && nextItem != nil
                            let triggerLeft = (dx <= -80 || predictedDx <= -170) && prevItem != nil

                            if triggerRight || triggerLeft {
                                isArtworkTransitioning = true
                                let targetOffset: CGFloat = triggerRight ? stride : -stride
                                withAnimation(.easeOut(duration: 0.16)) {
                                    artworkOffsetX = targetOffset
                                }
                                DispatchQueue.main.asyncAfter(deadline: .now() + 0.16) {
                                    if triggerRight {
                                        playback.nextTrack()
                                    } else {
                                        playback.previousTrackForce()
                                    }
                                    artworkOffsetX = 0
                                    isArtworkTransitioning = false
                                }
                            } else {
                                withAnimation(.spring(response: 0.24, dampingFraction: 0.86)) {
                                    artworkOffsetX = 0
                                }
                            }
                        }
                )
            }
            .aspectRatio(1.0, contentMode: .fit)
            .frame(maxWidth: 630)
            .padding(.horizontal, 22)
            .padding(.top, 24)

            Spacer(minLength: 12)

            // Title, Artist + Heart & ••• buttons (matching Android FullPlayerScreen.kt)
            HStack(alignment: .center, spacing: 12) {
                VStack(alignment: .leading, spacing: 3) {
                    if let t = track,
                       let albumKey = LibraryManager.normalizedAlbumKey(for: t.album),
                       library.albumGroup(forKey: albumKey) != nil,
                       let openAlbum = onOpenAlbum {
                        Text(t.title)
                            .font(PulseTheme.playerTitleFont)
                            .foregroundColor(.white)
                            .lineLimit(2)
                            .offset(x: -1)
                            .contentShape(Rectangle())
                            .onTapGesture {
                                openAlbum(albumKey)
                            }
                    } else {
                        Text(track?.title ?? strings.noTrack)
                            .font(PulseTheme.playerTitleFont)
                            .foregroundColor(.white)
                            .lineLimit(2)
                            .offset(x: -1)
                    }

                    if let t = track,
                       let artistName = LibraryManager.validArtistName(for: t.artist),
                       let openArtist = onOpenArtist {
                        Text(artistName)
                            .font(PulseTheme.playerSubtitleFont)
                            .foregroundColor(PulseTheme.secondaryText)
                            .lineLimit(1)
                            .contentShape(Rectangle())
                            .onTapGesture {
                                openArtist(artistName)
                            }
                    } else {
                        Text(track?.artist ?? "")
                            .font(PulseTheme.playerSubtitleFont)
                            .foregroundColor(PulseTheme.secondaryText)
                            .lineLimit(1)
                    }
                }

                Spacer(minLength: 8)

                if let t = track {
                    let isFav = library.isFavorite(t)
                    Button {
                        library.toggleFavorite(t)
                    } label: {
                        Circle()
                            .fill(Color.white.opacity(0.14))
                            .frame(width: 40, height: 40)
                            .overlay(
                                Image(systemName: isFav ? "heart.fill" : "heart")
                                    .font(.system(size: 17, weight: .semibold))
                                    .foregroundColor(isFav ? PulseTheme.pulseAccent : .white)
                            )
                    }

                    Menu {
                        Button {
                            isLrcEditorPresented = true
                        } label: {
                            Label(strings.lrcEditor, systemImage: "quote.bubble")
                        }
                        Button {
                            isLrcImporterPresented = true
                        } label: {
                            Label(strings.importLrc, systemImage: "doc.badge.plus")
                        }
                        Button {
                            isDSPSheetPresented = true
                        } label: {
                            Label(strings.dspAndEffects, systemImage: "slider.horizontal.3")
                        }
                        if !library.playlistManager.playlists.isEmpty {
                            Menu {
                                ForEach(library.playlistManager.playlists) { pl in
                                    Button(pl.name) {
                                        library.playlistManager.addTrack(t, toPlaylistId: pl.id)
                                    }
                                }
                            } label: {
                                Label(strings.isEnglish ? "Add to Playlist" : "Добавить в плейлист", systemImage: "music.note.list")
                            }
                        }
                        Button {
                            isSleepTimerDialogPresented = true
                        } label: {
                            let timerLabel: String = {
                                let base = strings.isEnglish ? "Sleep Timer" : "Таймер сна"
                                if playback.sleepTimerEndOfTrack {
                                    return "\(base) (\(strings.isEnglish ? "End" : "Конец"))"
                                }
                                let rem = playback.sleepTimerRemainingSeconds
                                if rem > 0 {
                                    let m = max(1, (rem + 59) / 60)
                                    return "\(base) (\(m) \(strings.isEnglish ? "m" : "м"))"
                                }
                                return base
                            }()
                            Label(timerLabel, systemImage: "moon.zzz")
                        }
                    } label: {
                        Circle()
                            .fill(Color.white.opacity(0.14))
                            .frame(width: 40, height: 40)
                            .overlay(
                                Image(systemName: "ellipsis")
                                    .font(.system(size: 17, weight: .semibold))
                                    .foregroundColor(.white)
                            )
                    }
                }
            }
            .padding(.horizontal, 22)
            .padding(.bottom, 10)
        }
        .contentShape(Rectangle())
    }

    private var lyricsMenuButton: some View {
        Menu {
            Button {
                isLrcEditorPresented = true
            } label: {
                Label(strings.lrcEditor, systemImage: "pencil")
            }
            Button {
                isLrcImporterPresented = true
            } label: {
                Label(strings.importLrc, systemImage: "doc.badge.plus")
            }
            if let t = track {
                switch lyricsManager.state {
                case .synced, .plain:
                    Button {
                        _ = lyricsManager.saveCurrentLyricsToFile(for: t)
                    } label: {
                        Label(strings.saveLyricsToLrc, systemImage: "square.and.arrow.down")
                    }
                    Button(role: .destructive) {
                        lyricsManager.deleteLyrics(for: t)
                    } label: {
                        Label(strings.deleteLyrics, systemImage: "trash")
                    }
                default:
                    EmptyView()
                }
            }
            Button {
                lyricsManager.loadLyrics(for: track, forceNetworkRetry: true)
            } label: {
                Label(strings.retryLyricsSearch, systemImage: "arrow.clockwise")
            }
        } label: {
            Circle()
                .fill(Color.white.opacity(0.16))
                .frame(width: 40, height: 40)
                .overlay(
                    Image(systemName: "ellipsis")
                        .font(.system(size: 16, weight: .semibold))
                        .foregroundColor(.white)
                )
        }
    }
}
