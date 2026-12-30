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
    @State private var artworkTransitionWorkItem: DispatchWorkItem? = nil
    @State private var pendingSwipeAction: Int = 0
    @State private var isDismissing: Bool = false
    @GestureState private var isDismissDragging: Bool = false
    @GestureState private var isHeaderDragging: Bool = false
    @GestureState private var isCarouselDragging: Bool = false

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
                    twoPaneContent(size: geo.size, safeAreaInsets: geo.safeAreaInsets)
                } else {
                    portraitContent
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
        }
        .background { playerBackdrop }
        .contentShape(Rectangle())
        .gesture(artworkDismissGesture)
        .offset(y: playerDragOffset)
        .onChange(of: isDismissDragging) { active in
            guard !active else { return }
            DispatchQueue.main.async {
                guard !isDismissDragging, !isHeaderDragging, !isDismissing, playerDragOffset != 0 else { return }
                withAnimation(.spring(response: 0.30, dampingFraction: 0.86)) {
                    playerDragOffset = 0
                }
            }
        }
        .onChange(of: isHeaderDragging) { active in
            guard !active else { return }
            DispatchQueue.main.async {
                guard !isHeaderDragging, !isDismissDragging, !isDismissing else { return }
                if playerDragOffset != 0 {
                    withAnimation(.spring(response: 0.30, dampingFraction: 0.86)) {
                        playerDragOffset = 0
                    }
                }
                if lyricsDragOffset != 0 {
                    withAnimation(.spring(response: 0.32, dampingFraction: 0.84)) {
                        lyricsDragOffset = 0
                    }
                }
            }
        }
        .onChange(of: isCarouselDragging) { active in
            guard !active else { return }
            DispatchQueue.main.async {
                guard !isCarouselDragging, pendingSwipeAction == 0 else { return }
                isArtworkSwiping = false
                isArtworkHorizontalLock = false
                if artworkOffsetX != 0 {
                    withAnimation(.spring(response: 0.22, dampingFraction: 0.86)) {
                        artworkOffsetX = 0
                    }
                }
            }
        }
        .onAppear(perform: handleAppear)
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
            sleepTimerDialogButtons
        }
        .alert(
            strings.isEnglish ? "Custom Sleep Timer" : "Свой таймер сна",
            isPresented: $isCustomSleepAlertPresented
        ) {
            customSleepAlertContent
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
            allowsMultipleSelection: false,
            onCompletion: handleLrcImport
        )
    }

    private func twoPaneContent(size: CGSize, safeAreaInsets: EdgeInsets) -> some View {
        let verticalBase: CGFloat = 14
        let opticalOffsetY = max(0, safeAreaInsets.bottom - safeAreaInsets.top) * 0.5
        let topPad = verticalBase + opticalOffsetY
        let bottomPad = verticalBase
        let availableHeight = max(0, size.height - topPad - bottomPad)

        return ZStack(alignment: .topLeading) {
            HStack(alignment: .center, spacing: 28) {
                twoPaneLeftPane(size: size, availableHeight: availableHeight)
                twoPaneRightPane(size: size, availableHeight: availableHeight)
            }
            .padding(.horizontal, 24)
            .padding(.top, topPad)
            .padding(.bottom, bottomPad)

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
            .padding(.leading, 12)
            .padding(.top, topPad)
        }
    }

    private func twoPaneLeftPane(size: CGSize, availableHeight: CGFloat) -> some View {
        let corner = CGFloat(artworkCornerRadius)
        let shadowRadius: CGFloat = playback.isPlaying ? 24 : 12
        let shadowOpacity: Double = playback.isPlaying ? 0.55 : 0.30
        let coverSize: CGFloat = availableHeight < 380
            ? min(size.width * 0.34, max(120, availableHeight - 44))
            : min(size.width * 0.36, availableHeight * 0.88)

        return swipeableArtworkCarousel(
            cardWidth: coverSize,
            corner: corner,
            shadowRadius: shadowRadius,
            shadowOpacity: shadowOpacity,
            shadowY: 10
        )
        .frame(width: size.width * 0.43)
        .frame(maxHeight: .infinity)
        .clipped()
    }

    private func twoPaneRightPane(size: CGSize, availableHeight: CGFloat) -> some View {
        Group {
            switch displayMode {
            case .artwork:
                twoPaneArtworkPane(availableHeight: availableHeight)
            case .lyrics:
                twoPaneLyricsPane
            case .queue:
                twoPaneQueuePane
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .animation(.easeInOut(duration: 0.2), value: displayMode)
    }

    private func twoPaneArtworkPane(availableHeight: CGFloat) -> some View {
        let isCompactHeight = availableHeight < 380

        return ScrollView(showsIndicators: false) {
            VStack(spacing: isCompactHeight ? 6 : 16) {
                twoPaneTrackHeader(
                    titleSize: 23,
                    artistSize: 15,
                    artistOpacity: 0.72,
                    titleLineLimit: 2,
                    spacing: 2,
                    buttonSize: 44,
                    heartSize: 20,
                    heartOpacity: 0.85,
                    centerHeartOnTitle: true
                )

                PlayerControlsBar(
                    displayMode: $displayMode,
                    accentColor: accentColor,
                    onOpenDSP: { isDSPSheetPresented = true },
                    onOpenSleepTimer: { isSleepTimerDialogPresented = true },
                    sleepTimerActive: playback.isSleepTimerActive,
                    compactVertical: isCompactHeight
                )
                .padding(.horizontal, 12)
            }
            .padding(.bottom, isCompactHeight ? 4 : 8)
            .frame(maxWidth: .infinity, minHeight: availableHeight, alignment: .center)
        }
        .scrollDisabled(availableHeight >= 300)
        .transition(.opacity)
    }

    private var twoPaneLyricsPane: some View {
        VStack(spacing: 8) {
            twoPaneTrackHeader(
                titleSize: 18,
                artistSize: 13.5,
                artistOpacity: 0.68,
                titleLineLimit: 1,
                spacing: 2,
                buttonSize: 40,
                heartSize: 18,
                heartOpacity: 0.8
            )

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
    }

    private var twoPaneQueuePane: some View {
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

    private func twoPaneTrackHeader(
        titleSize: CGFloat,
        artistSize: CGFloat,
        artistOpacity: Double,
        titleLineLimit: Int,
        spacing: CGFloat,
        buttonSize: CGFloat,
        heartSize: CGFloat,
        heartOpacity: Double,
        centerHeartOnTitle: Bool = false
    ) -> some View {
        let heartButton: some View = Group {
            if let t = track {
                let isFav = library.isFavorite(t)
                Button {
                    library.toggleFavorite(t)
                } label: {
                    Image(systemName: isFav ? "heart.fill" : "heart")
                        .font(.system(size: heartSize, weight: .semibold))
                        .foregroundColor(isFav ? Color(red: 1, green: 0.18, blue: 0.33) : .white.opacity(heartOpacity))
                        .frame(width: buttonSize, height: buttonSize)
                }
            } else {
                Color.clear.frame(width: buttonSize, height: buttonSize)
            }
        }

        return Group {
            if centerHeartOnTitle {
                VStack(spacing: spacing) {
                    HStack(alignment: .center, spacing: 8) {
                        Color.clear.frame(width: buttonSize, height: buttonSize)
                        Text(track?.title ?? "")
                            .font(.system(size: titleSize, weight: .bold))
                            .foregroundColor(.white)
                            .multilineTextAlignment(.center)
                            .lineLimit(titleLineLimit)
                            .frame(maxWidth: .infinity)
                        heartButton
                    }
                    Text(track?.artist ?? "")
                        .font(.system(size: artistSize, weight: .medium))
                        .foregroundColor(.white.opacity(artistOpacity))
                        .multilineTextAlignment(.center)
                        .lineLimit(1)
                        .padding(.horizontal, buttonSize)
                }
            } else {
                HStack(alignment: .center, spacing: 8) {
                    Color.clear.frame(width: buttonSize, height: buttonSize)
                    VStack(spacing: spacing) {
                        Text(track?.title ?? "")
                            .font(.system(size: titleSize, weight: .bold))
                            .foregroundColor(.white)
                            .multilineTextAlignment(.center)
                            .lineLimit(titleLineLimit)
                        Text(track?.artist ?? "")
                            .font(.system(size: artistSize, weight: .medium))
                            .foregroundColor(.white.opacity(artistOpacity))
                            .multilineTextAlignment(.center)
                            .lineLimit(1)
                    }
                    .frame(maxWidth: .infinity)
                    heartButton
                }
            }
        }
        .padding(.horizontal, 12)
    }

    private var portraitContent: some View {
        VStack(spacing: 0) {
            headerBar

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

    private var playerBackdrop: some View {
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

    @ViewBuilder
    private var sleepTimerDialogButtons: some View {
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

    @ViewBuilder
    private var customSleepAlertContent: some View {
        TextField(strings.isEnglish ? "Minutes" : "Минуты", text: $customSleepMinutesText)
            .keyboardType(.numberPad)
        Button(strings.done) {
            if let mins = Int(customSleepMinutesText.trimmingCharacters(in: .whitespaces)), mins > 0 {
                playback.startSleepTimer(minutes: mins)
            }
        }
        Button(strings.cancel, role: .cancel) {}
    }

    private func handleAppear() {
        if let t = track,
           let cached = ArtworkBackdropCache.shared.cachedBackdrop(
               for: t.artworkFileName ?? t.id,
               blurIntensity: UserDefaults.standard.object(forKey: PulseSettingsKeys.playerBackdropBlurIntensity) as? Double ?? 0.67
           ) {
            accentColor = cached.accentColor
        }
        updateIdleTimer()
    }

    private func handleLrcImport(_ result: Result<[URL], Error>) {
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
        DragGesture(minimumDistance: 10, coordinateSpace: .global)
            .updating($isHeaderDragging) { _, state, _ in
                state = true
            }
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
        DragGesture(minimumDistance: 12, coordinateSpace: .global)
            .updating($isDismissDragging) { _, state, _ in
                state = true
            }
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

    private func swipeableArtworkCarousel(
        cardWidth: CGFloat,
        corner: CGFloat,
        shadowRadius: CGFloat,
        shadowOpacity: Double,
        shadowY: CGFloat
    ) -> some View {
        let nextItem = nextTrackItem
        let prevItem = prevTrackItem
        let stride = cardWidth + 18

        return ZStack {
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
                        .shadow(color: .black.opacity(shadowOpacity), radius: shadowRadius, y: shadowY)
                )
                .offset(x: artworkOffsetX)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .contentShape(Rectangle())
        .simultaneousGesture(
            DragGesture(minimumDistance: 12, coordinateSpace: .global)
                .updating($isCarouselDragging) { _, state, _ in
                    state = true
                }
                .onChanged { value in
                    if let workItem = artworkTransitionWorkItem {
                        workItem.cancel()
                        artworkTransitionWorkItem = nil
                        let pending = pendingSwipeAction
                        pendingSwipeAction = 0
                        var tx = Transaction()
                        tx.disablesAnimations = true
                        withTransaction(tx) {
                            if pending > 0 {
                                playback.nextTrack()
                            } else if pending < 0 {
                                playback.previousTrackForce()
                            }
                            artworkOffsetX = 0
                        }
                        isArtworkSwiping = false
                        isArtworkHorizontalLock = false
                    }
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
                    let wasHorizontal = isArtworkHorizontalLock
                    isArtworkSwiping = false
                    isArtworkHorizontalLock = false
                    guard wasHorizontal else { return }

                    let dx = value.translation.width
                    let predictedDx = value.predictedEndTranslation.width
                    let triggerRight = (dx >= 80 || predictedDx >= 170) && nextItem != nil
                    let triggerLeft = (dx <= -80 || predictedDx <= -170) && prevItem != nil

                    if triggerRight || triggerLeft {
                        let targetOffset: CGFloat = triggerRight ? stride : -stride
                        let action = triggerRight ? 1 : -1
                        pendingSwipeAction = action
                        withAnimation(.easeOut(duration: 0.14)) {
                            artworkOffsetX = targetOffset
                        }
                        let workItem = DispatchWorkItem {
                            guard pendingSwipeAction != 0 else { return }
                            let pending = pendingSwipeAction
                            pendingSwipeAction = 0
                            artworkTransitionWorkItem = nil
                            var tx = Transaction()
                            tx.disablesAnimations = true
                            withTransaction(tx) {
                                if pending > 0 {
                                    playback.nextTrack()
                                } else {
                                    playback.previousTrackForce()
                                }
                                artworkOffsetX = 0
                            }
                        }
                        artworkTransitionWorkItem = workItem
                        DispatchQueue.main.asyncAfter(deadline: .now() + 0.14, execute: workItem)
                    } else {
                        withAnimation(.spring(response: 0.22, dampingFraction: 0.86)) {
                            artworkOffsetX = 0
                        }
                    }
                }
        )
    }

    private var artworkModeContent: some View {
        let corner = CGFloat(artworkCornerRadius)
        let shadowRadius: CGFloat = playback.isPlaying ? 24 : 10
        let shadowOpacity: Double = playback.isPlaying ? 0.48 : 0.26

        return VStack(spacing: 18) {
            GeometryReader { geo in
                let cardWidth = min(630, min(geo.size.width, geo.size.height))
                swipeableArtworkCarousel(
                    cardWidth: cardWidth,
                    corner: corner,
                    shadowRadius: shadowRadius,
                    shadowOpacity: shadowOpacity,
                    shadowY: playback.isPlaying ? 12 : 6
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
