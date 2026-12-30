import SwiftUI

struct LyricsView: View {
    @EnvironmentObject private var playback: PlaybackController
    @EnvironmentObject private var lyricsManager: LyricsManager

    @AppStorage(PulseSettingsKeys.lyricsFontFamily) private var fontFamilyRaw: String = LyricsFontFamilyOption.default.rawValue
    @AppStorage(PulseSettingsKeys.lyricsFontSize) private var fontSizeRaw: Double = 27.0
    @AppStorage(PulseSettingsKeys.lyricsAlignment) private var alignmentRaw: String = LyricsAlignmentOption.center.rawValue
    @AppStorage(PulseSettingsKeys.language) private var languageCode: String = AppLanguage.ru.rawValue
    @AppStorage(PulseSettingsKeys.lyricsOnlineLrclibEnabled) private var lyricsOnlineLrclibEnabled: Bool = false
    @AppStorage(PulseSettingsKeys.lyricsOnlineNeteaseEnabled) private var lyricsOnlineNeteaseEnabled: Bool = false

    let onOpenEditor: () -> Void
    let onRetrySearch: () -> Void

    private var strings: PulseStrings {
        PulseStrings(languageCode)
    }

    private var fontFamily: LyricsFontFamilyOption {
        LyricsFontFamilyOption(rawValue: fontFamilyRaw) ?? .default
    }

    private var alignmentOption: LyricsAlignmentOption {
        LyricsAlignmentOption(rawValue: alignmentRaw) ?? .center
    }

    private var clampedFontSize: CGFloat {
        CGFloat(min(36.0, max(14.0, fontSizeRaw)))
    }

    private var plainFontSize: CGFloat {
        max(14.0, (clampedFontSize * 0.85).rounded())
    }

    var body: some View {
        Group {
            switch lyricsManager.state {
            case .idle:
                emptyLyricsView(message: strings.noActiveTrack)
            case .loading:
                VStack(spacing: 12) {
                    ProgressView()
                        .tint(.white)
                    Text(strings.searchingLyrics)
                        .font(.system(size: 15, weight: .medium))
                        .foregroundColor(.white.opacity(0.7))
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            case .synced(let lines):
                SyncedLyricsScrollView(
                    trackId: lyricsManager.currentTrackID,
                    lines: lines,
                    fontDesign: fontFamily.fontDesign,
                    fontSize: clampedFontSize,
                    alignmentOption: alignmentOption
                )
            case .plain(let text):
                ScrollView {
                    Text(text)
                        .font(.system(size: plainFontSize, weight: .medium, design: fontFamily.fontDesign))
                        .foregroundColor(.white.opacity(0.9))
                        .multilineTextAlignment(alignmentOption.textAlignment)
                        .lineSpacing(6)
                        .padding(.horizontal, 24)
                        .padding(.vertical, 32)
                        .frame(maxWidth: .infinity, alignment: alignmentOption.frameAlignment)
                }
                .id(lyricsManager.currentTrackID)
            case .notFound:
                emptyLyricsView(
                    message: strings.lyricsNotFound,
                    hint: (!lyricsOnlineLrclibEnabled && !lyricsOnlineNeteaseEnabled) ? strings.onlineLyricsDisabledHint : nil
                )
            }
        }
    }

    private func emptyLyricsView(message: String, hint: String? = nil) -> some View {
        VStack(spacing: 14) {
            Image(systemName: "quote.bubble")
                .font(.system(size: 38, weight: .light))
                .foregroundColor(.white.opacity(0.5))
            Text(message)
                .font(.system(size: 17, weight: .bold))
                .foregroundColor(.white.opacity(0.85))
            if let hint = hint {
                Text(hint)
                    .font(.system(size: 13))
                    .foregroundColor(.white.opacity(0.55))
                    .multilineTextAlignment(.center)
                    .padding(.horizontal, 28)
            }
            HStack(spacing: 12) {
                Button(action: onRetrySearch) {
                    Text(strings.retryLyricsSearch)
                        .font(.system(size: 14, weight: .bold))
                        .foregroundColor(.white)
                        .padding(.horizontal, 14)
                        .padding(.vertical, 9)
                        .background(Color.white.opacity(0.16))
                        .clipShape(Capsule())
                }
                Button(action: onOpenEditor) {
                    Text(strings.lrcEditor)
                        .font(.system(size: 14, weight: .bold))
                        .foregroundColor(.white)
                        .padding(.horizontal, 14)
                        .padding(.vertical, 9)
                        .background(PulseTheme.accent)
                        .clipShape(Capsule())
                }
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }
}

private struct ActiveLineMidYKey: PreferenceKey {
    static var defaultValue: CGFloat? = nil

    static func reduce(value: inout CGFloat?, nextValue: () -> CGFloat?) {
        if let next = nextValue() {
            value = next
        }
    }
}

private struct SyncedLyricsScrollView: View {
    @Environment(\.scenePhase) private var scenePhase
    @EnvironmentObject private var playback: PlaybackController
    @EnvironmentObject private var lyricsManager: LyricsManager

    let trackId: String?
    let lines: [LyricLine]
    let fontDesign: Font.Design
    let fontSize: CGFloat
    let alignmentOption: LyricsAlignmentOption

    @AppStorage(PulseSettingsKeys.language) private var languageCode: String = AppLanguage.ru.rawValue
    @State private var activeLineIndex: Int? = nil
    @State private var userScrollPauseUntil: Date = .distantPast
    @State private var showJumpToCurrent: Bool = false
    @State private var activeLineMidY: CGFloat? = nil
    @State private var visibleIndices: Set<Int> = []
    @State private var nextLineTimer: Timer? = nil

    private var isEnglish: Bool {
        AppLanguage.from(code: languageCode) == .en
    }

    private var currentOffsetMs: Int {
        lyricsManager.offsetMs(for: trackId)
    }

    var body: some View {
        GeometryReader { outerGeo in
            let viewportHeight = outerGeo.size.height
            ScrollViewReader { proxy in
                ZStack(alignment: .bottom) {
                    ScrollView(showsIndicators: false) {
                        LazyVStack(alignment: alignmentOption.horizontalAlignment, spacing: 22) {
                            Spacer(minLength: 60)

                            ForEach(Array(lines.enumerated()), id: \.element.id) { index, line in
                                let isActive = (index == activeLineIndex)
                                let distance = activeLineIndex.map { abs(index - $0) } ?? 2
                                let targetOpacity: Double = isActive ? 1.0 : (distance == 1 ? 0.45 : 0.24)
                                let targetScale: CGFloat = isActive ? 1.0 : 0.90

                                Group {
                                    if let words = line.words, !words.isEmpty {
                                        WordSyncedLyricText(
                                            words: words,
                                            plainText: line.text.isEmpty ? "•••" : line.text,
                                            isActive: isActive,
                                            offsetMs: currentOffsetMs,
                                            fontDesign: fontDesign,
                                            fontSize: fontSize,
                                            alignmentOption: alignmentOption
                                        )
                                    } else {
                                        Text(line.text.isEmpty ? "•••" : line.text)
                                            .font(.system(size: fontSize, weight: .bold, design: fontDesign))
                                            .foregroundColor(.white)
                                            .multilineTextAlignment(alignmentOption.textAlignment)
                                            .lineSpacing(4)
                                    }
                                }
                                .frame(maxWidth: .infinity, alignment: alignmentOption.frameAlignment)
                                .opacity(targetOpacity)
                                .scaleEffect(targetScale, anchor: alignmentOption.scaleAnchor)
                                .padding(.horizontal, 24)
                                    .background {
                                        if isActive && showJumpToCurrent {
                                            GeometryReader { rowGeo in
                                                Color.clear.preference(
                                                    key: ActiveLineMidYKey.self,
                                                    value: rowGeo.frame(in: .named("lyricsScroll")).midY
                                                )
                                            }
                                        }
                                    }
                                    .onAppear {
                                        visibleIndices.insert(index)
                                    }
                                    .onDisappear {
                                        visibleIndices.remove(index)
                                        if isActive {
                                            activeLineMidY = nil
                                        }
                                    }
                                    .id(line.id)
                                    .contentShape(Rectangle())
                                    .onTapGesture {
                                        if let timeMs = line.timeMs {
                                            let seekMs = max(0, timeMs - currentOffsetMs)
                                            userScrollPauseUntil = .distantPast
                                            playback.seek(to: Double(seekMs) / 1000.0)
                                            withAnimation(.spring(response: 0.38, dampingFraction: 0.82)) {
                                                activeLineIndex = index
                                            }
                                            rescheduleOneShotTimer(animated: true)
                                        }
                                    }
                            }

                            Spacer(minLength: 140)
                        }
                    }
                    .coordinateSpace(name: "lyricsScroll")
                    .onPreferenceChange(ActiveLineMidYKey.self) { midY in
                        guard showJumpToCurrent else { return }
                        if activeLineMidY != midY {
                            activeLineMidY = midY
                        }
                    }
                    .mask(
                        LinearGradient(
                            stops: [
                                .init(color: .clear, location: 0.0),
                                .init(color: .black, location: 0.10),
                                .init(color: .black, location: 0.88),
                                .init(color: .clear, location: 1.0)
                            ],
                            startPoint: .top,
                            endPoint: .bottom
                        )
                    )
                    .simultaneousGesture(
                        DragGesture(minimumDistance: 6)
                            .onChanged { _ in
                                userScrollPauseUntil = Date().addingTimeInterval(2.5)
                                if activeLineIndex != nil && !showJumpToCurrent {
                                    withAnimation(.easeOut(duration: 0.18)) {
                                        showJumpToCurrent = true
                                    }
                                }
                            }
                    )
                    .onAppear {
                        rescheduleOneShotTimer(animated: false)
                    }
                    .onDisappear {
                        invalidateTimer()
                    }
                    .onChange(of: scenePhase) { newPhase in
                        if newPhase == .active {
                            rescheduleOneShotTimer(animated: false)
                        } else {
                            invalidateTimer()
                        }
                    }
                    .onChange(of: playback.isPlaying) { playing in
                        if playing {
                            rescheduleOneShotTimer(animated: true)
                        } else {
                            invalidateTimer()
                            syncActiveLine(animated: false)
                        }
                    }
                    .onChange(of: playback.seekRevision) { _ in
                        rescheduleOneShotTimer(animated: true)
                    }
                    .onChange(of: playback.dspSettings.speed) { _ in
                        rescheduleOneShotTimer(animated: false)
                    }
                    .onChange(of: currentOffsetMs) { _ in
                        rescheduleOneShotTimer(animated: true)
                    }
                    .onChange(of: lines) { _ in
                        activeLineIndex = nil
                        showJumpToCurrent = false
                        activeLineMidY = nil
                        visibleIndices.removeAll()
                        rescheduleOneShotTimer(animated: false)
                    }
                    .onChange(of: activeLineIndex) { newIdx in
                        guard Date() >= userScrollPauseUntil,
                              let idx = newIdx,
                              lines.indices.contains(idx) else { return }
                        showJumpToCurrent = false
                        withAnimation(.spring(response: 0.38, dampingFraction: 0.82)) {
                            proxy.scrollTo(lines[idx].id, anchor: UnitPoint(x: 0.5, y: 0.38))
                        }
                    }

                    if showJumpToCurrent, let idx = activeLineIndex, lines.indices.contains(idx) {
                        let isBelow: Bool = {
                            if let midY = activeLineMidY {
                                return midY > viewportHeight * 0.38
                            }
                            if let maxVis = visibleIndices.max(), idx > maxVis {
                                return true
                            }
                            if let minVis = visibleIndices.min(), idx < minVis {
                                return false
                            }
                            return false
                        }()
                        Button {
                            userScrollPauseUntil = .distantPast
                            activeLineMidY = nil
                            withAnimation(.easeOut(duration: 0.16)) {
                                showJumpToCurrent = false
                            }
                            withAnimation(.spring(response: 0.38, dampingFraction: 0.82)) {
                                proxy.scrollTo(lines[idx].id, anchor: UnitPoint(x: 0.5, y: 0.38))
                            }
                        } label: {
                            HStack(spacing: 6) {
                                Image(systemName: isBelow ? "arrow.down" : "arrow.up")
                                    .font(.system(size: 13, weight: .bold))
                                Text(isEnglish ? "Current line" : "К текущей строке")
                                    .font(.system(size: 12.5, weight: .bold))
                            }
                            .foregroundColor(.white)
                            .padding(.horizontal, 16)
                            .padding(.vertical, 10)
                            .background(Color.black.opacity(0.78))
                            .clipShape(Capsule())
                            .overlay(
                                Capsule().stroke(Color.white.opacity(0.22), lineWidth: 0.75)
                            )
                            .contentShape(Capsule())
                        }
                        .buttonStyle(.plain)
                        .contentShape(Capsule())
                        .padding(.bottom, 16)
                        .zIndex(10)
                        .transition(.opacity.combined(with: .scale(scale: 0.92)))
                    }
                }
            }
        }
    }

    @MainActor
    private func invalidateTimer() {
        nextLineTimer?.invalidate()
        nextLineTimer = nil
    }

    /// Event-driven one-shot scheduler: computes current audible position once,
    /// jumps to active line via binary search, and schedules a single timer
    /// strictly until the next lyric timestamp (zero 0.1s polling).
    @MainActor
    private func rescheduleOneShotTimer(animated: Bool) {
        invalidateTimer()
        guard scenePhase == .active else { return }

        let currentMs = syncActiveLine(animated: animated)
        guard playback.isPlaying else { return }

        let searchStart = (activeLineIndex ?? -1) + 1
        guard searchStart < lines.count else { return }

        var nextLineMs: Int? = nil
        for idx in max(0, searchStart)..<lines.count {
            if let candidate = lines[idx].timeMs, candidate > currentMs {
                nextLineMs = candidate
                break
            }
        }

        guard let targetMs = nextLineMs else { return }
        let speed = playback.dspSettings.globalBypass ? 1.0 : max(0.5, min(2.0, Double(playback.dspSettings.speed)))
        let delaySec = max(0.016, (Double(targetMs - currentMs) / 1000.0) / speed)

        nextLineTimer = Timer.scheduledTimer(withTimeInterval: delaySec, repeats: false) { _ in
            Task { @MainActor in
                rescheduleOneShotTimer(animated: true)
            }
        }
    }

    @MainActor
    @discardableResult
    private func syncActiveLine(animated: Bool) -> Int {
        let baseMs = Int((playback.precisePositionSeconds * 1000.0).rounded())
        let speed = playback.dspSettings.globalBypass ? 1.0 : max(0.5, min(2.0, Double(playback.dspSettings.speed)))
        let latencyMs = playback.isPlaying
            ? Int((min(1.5, max(0.0, playback.outputLatencySeconds)) * speed * 1000.0).rounded())
            : 0
        let currentMs = max(0, baseMs - latencyMs + currentOffsetMs)
        let next = Self.findActiveLyricIndex(lines: lines, currentMs: currentMs)
        if next != activeLineIndex {
            if animated {
                withAnimation(.spring(response: 0.38, dampingFraction: 0.82)) {
                    activeLineIndex = next
                }
            } else {
                activeLineIndex = next
            }
        }
        return currentMs
    }

    private static func findActiveLyricIndex(lines: [LyricLine], currentMs: Int) -> Int? {
        guard !lines.isEmpty else { return nil }
        var low = 0
        var high = lines.count - 1
        var best: Int? = nil

        while low <= high {
            let mid = (low + high) >> 1
            var probe = mid
            if lines[probe].timeMs == nil {
                var left = mid - 1
                var found = -1
                while left >= low {
                    if lines[left].timeMs != nil {
                        found = left
                        break
                    }
                    left -= 1
                }
                if found < 0 {
                    var right = mid + 1
                    while right <= high {
                        if lines[right].timeMs != nil {
                            found = right
                            break
                        }
                        right += 1
                    }
                }
                if found < 0 {
                    break
                }
                probe = found
            }
            if let t = lines[probe].timeMs {
                if t <= currentMs {
                    best = probe
                    low = probe + 1
                } else {
                    high = probe - 1
                }
            }
        }
        return best
    }
}

private struct WordSyncedLyricText: View {
    @Environment(\.scenePhase) private var scenePhase
    @EnvironmentObject private var playback: PlaybackController

    let words: [LyricWord]
    let plainText: String
    let isActive: Bool
    let offsetMs: Int
    let fontDesign: Font.Design
    let fontSize: CGFloat
    let alignmentOption: LyricsAlignmentOption

    @State private var activeWordIndex: Int = -1
    @State private var wordTimer: Timer? = nil

    var body: some View {
        let displayText: Text = {
            if !isActive {
                return Text(plainText)
                    .foregroundColor(.white)
            }
            return words.enumerated().reduce(Text("")) { acc, entry in
                let isLit = entry.offset <= activeWordIndex
                let piece = Text(entry.element.text)
                    .foregroundColor(.white.opacity(isLit ? 1.0 : 0.36))
                return acc + piece
            }
        }()

        displayText
            .font(.system(size: fontSize, weight: .bold, design: fontDesign))
            .multilineTextAlignment(alignmentOption.textAlignment)
            .lineSpacing(4)
            .onAppear { rescheduleWordTimer() }
            .onDisappear { invalidateWordTimer() }
            .onChange(of: isActive) { active in
                if active { rescheduleWordTimer() } else { invalidateWordTimer() }
            }
            .onChange(of: scenePhase) { phase in
                if phase == .active { rescheduleWordTimer() } else { invalidateWordTimer() }
            }
            .onChange(of: playback.isPlaying) { playing in
                if playing { rescheduleWordTimer() } else { invalidateWordTimer(); if isActive { syncActiveWord() } }
            }
            .onChange(of: playback.seekRevision) { _ in rescheduleWordTimer() }
            .onChange(of: playback.dspSettings.speed) { _ in rescheduleWordTimer() }
            .onChange(of: offsetMs) { _ in rescheduleWordTimer() }
            .onChange(of: words) { _ in rescheduleWordTimer() }
    }

    @MainActor
    private func invalidateWordTimer() {
        wordTimer?.invalidate()
        wordTimer = nil
    }

    @MainActor
    @discardableResult
    private func syncActiveWord() -> Int {
        let baseMs = Int((playback.precisePositionSeconds * 1000.0).rounded())
        let speed = playback.dspSettings.globalBypass ? 1.0 : max(0.5, min(2.0, Double(playback.dspSettings.speed)))
        let latencyMs = playback.isPlaying
            ? Int((min(1.5, max(0.0, playback.outputLatencySeconds)) * speed * 1000.0).rounded())
            : 0
        let effectiveMs = max(0, baseMs - latencyMs + offsetMs)
        var best = -1
        for (idx, w) in words.enumerated() {
            if w.timeMs <= effectiveMs {
                best = idx
            } else {
                break
            }
        }
        if best != activeWordIndex {
            activeWordIndex = best
        }
        return effectiveMs
    }

    @MainActor
    private func rescheduleWordTimer() {
        invalidateWordTimer()
        guard isActive, scenePhase == .active else { return }
        let currentMs = syncActiveWord()
        guard playback.isPlaying else { return }

        let nextIdx = activeWordIndex + 1
        guard nextIdx < words.count else { return }
        let targetMs = words[nextIdx].timeMs
        let speed = playback.dspSettings.globalBypass ? 1.0 : max(0.5, min(2.0, Double(playback.dspSettings.speed)))
        let delaySec = max(0.016, (Double(targetMs - currentMs) / 1000.0) / speed)

        wordTimer = Timer.scheduledTimer(withTimeInterval: delaySec, repeats: false) { _ in
            Task { @MainActor in
                rescheduleWordTimer()
            }
        }
    }
}
