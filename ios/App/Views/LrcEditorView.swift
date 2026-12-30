import SwiftUI
import UniformTypeIdentifiers

struct LrcEditorView: View {
    @EnvironmentObject private var playback: PlaybackController

    let track: Track

    var body: some View {
        LrcEditorContentView(track: track, progress: playback.progress)
    }
}

private struct LrcEditorContentView: View {
    @Environment(\.dismiss) private var dismiss
    @EnvironmentObject private var playback: PlaybackController
    @EnvironmentObject private var lyricsManager: LyricsManager

    @AppStorage(PulseSettingsKeys.oledModeEnabled) private var oledModeEnabled: Bool = false
    @AppStorage(PulseSettingsKeys.language) private var languageCode: String = AppLanguage.ru.rawValue

    let track: Track
    @ObservedObject var progress: PlaybackProgressModel

    private var strings: PulseStrings { PulseStrings(languageCode) }

    @State private var lines: [LyricLine] = []
    @State private var selectedIndex: Int = 0
    @State private var isImporterPresented = false
    @State private var savedBannerText: String? = nil

    private var currentLatencyMs: Int {
        guard playback.isPlaying else { return 0 }
        let speed = playback.dspSettings.globalBypass ? 1.0 : max(0.5, min(2.0, Double(playback.dspSettings.speed)))
        return Int((min(1.5, max(0.0, playback.outputLatencySeconds)) * speed * 1000.0).rounded())
    }

    private var currentTimestampText: String {
        let ms = Int(max(0, progress.currentTime) * 1000.0)
        let dummy = LyricLine(timeMs: ms, text: "")
        return dummy.formattedTimestamp
    }

    var body: some View {
        PulseSimpleNavigationStack {
            VStack(spacing: 0) {
                // Mini Transport Bar
                HStack(spacing: 14) {
                    Button {
                        playback.seek(to: max(0, playback.currentTime - 3))
                    } label: {
                        Image(systemName: "gobackward.5")
                            .font(.system(size: 18))
                            .foregroundColor(.white)
                    }

                    Button {
                        playback.togglePlayPause()
                    } label: {
                        Image(systemName: playback.isPlaying ? "pause.circle.fill" : "play.circle.fill")
                            .font(.system(size: 32))
                            .foregroundColor(PulseTheme.accent)
                    }

                    Button {
                        playback.seek(to: playback.currentTime + 3)
                    } label: {
                        Image(systemName: "goforward.5")
                            .font(.system(size: 18))
                            .foregroundColor(.white)
                    }

                    Spacer()

                    Text(currentTimestampText)
                        .font(.system(size: 15, weight: .semibold).monospacedDigit())
                        .foregroundColor(.white)
                        .padding(.horizontal, 10)
                        .padding(.vertical, 5)
                        .background(PulseTheme.cardSurface)
                        .clipShape(RoundedRectangle(cornerRadius: 8))
                }
                .padding(.horizontal, 16)
                .padding(.vertical, 10)
                .background(Color(white: 0.10))

                // Global LRC timing offset controls (non-destructive, persisted per track)
                let offsetMs = lyricsManager.offsetMs(for: track.id)
                let offsetText = offsetMs == 0 ? "0.0s" : String(format: "%+.1fs", Double(offsetMs) / 1000.0)
                HStack(spacing: 10) {
                    Text(strings.isEnglish ? "Timing offset" : "Сдвиг тайминга")
                        .font(.system(size: 13.5, weight: .medium))
                        .foregroundColor(PulseTheme.secondaryText)

                    Spacer()

                    Button {
                        lyricsManager.adjustOffset(for: track.id, deltaMs: -100)
                    } label: {
                        Text("−0.1s")
                            .font(.system(size: 12.5, weight: .semibold).monospacedDigit())
                            .foregroundColor(.white)
                            .padding(.horizontal, 10)
                            .padding(.vertical, 5)
                            .background(Color.white.opacity(0.12))
                            .clipShape(Capsule())
                    }

                    Text(offsetText)
                        .font(.system(size: 13, weight: .bold).monospacedDigit())
                        .foregroundColor(offsetMs == 0 ? .white.opacity(0.8) : PulseTheme.accent)
                        .frame(minWidth: 44)

                    Button {
                        lyricsManager.adjustOffset(for: track.id, deltaMs: 100)
                    } label: {
                        Text("+0.1s")
                            .font(.system(size: 12.5, weight: .semibold).monospacedDigit())
                            .foregroundColor(.white)
                            .padding(.horizontal, 10)
                            .padding(.vertical, 5)
                            .background(Color.white.opacity(0.12))
                            .clipShape(Capsule())
                    }

                    if offsetMs != 0 {
                        Button {
                            let shifted = lines.map { line -> LyricLine in
                                guard let t = line.timeMs else { return line }
                                let shiftedWords = line.words?.map { w in
                                    LyricWord(timeMs: max(0, w.timeMs - offsetMs), text: w.text)
                                }
                                return LyricLine(
                                    timeMs: max(0, t - offsetMs),
                                    text: line.text,
                                    words: shiftedWords
                                )
                            }
                            lines = shifted
                            lyricsManager.saveLrc(lines: shifted, for: track)
                            lyricsManager.resetOffset(for: track.id)
                            withAnimation(.easeInOut(duration: 0.2)) {
                                savedBannerText = strings.offsetSavedToLrc
                            }
                            Task { @MainActor in
                                try? await Task.sleep(nanoseconds: 2_000_000_000)
                                withAnimation(.easeInOut(duration: 0.2)) {
                                    savedBannerText = nil
                                }
                            }
                        } label: {
                            Text(strings.saveOffsetToLrc)
                                .font(.system(size: 12, weight: .bold))
                                .foregroundColor(.white)
                                .padding(.horizontal, 9)
                                .padding(.vertical, 5)
                                .background(PulseTheme.accent)
                                .clipShape(Capsule())
                        }

                        Button {
                            lyricsManager.resetOffset(for: track.id)
                        } label: {
                            Image(systemName: "arrow.counterclockwise")
                                .font(.system(size: 12, weight: .bold))
                                .foregroundColor(.white.opacity(0.85))
                                .frame(width: 26, height: 26)
                                .background(Color.white.opacity(0.12))
                                .clipShape(Circle())
                        }
                    }
                }
                .padding(.horizontal, 16)
                .padding(.vertical, 8)
                .background(Color(white: 0.08))

                if let msg = savedBannerText {
                    Text(msg)
                        .font(.system(size: 12.5, weight: .bold))
                        .foregroundColor(.white)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 6)
                        .background(PulseTheme.accent)
                        .transition(.opacity)
                }

                // Editable LRC Lines with live playback sync preview (respects timing offset and output latency)
                let baseMs = Int(max(0, progress.currentTime) * 1000.0)
                let effectiveMs = max(0, baseMs - currentLatencyMs + offsetMs)
                let playingIndex: Int? = {
                    var best: Int? = nil
                    for (i, l) in lines.enumerated() {
                        if let t = l.timeMs, t <= effectiveMs {
                            best = i
                        }
                    }
                    return best
                }()

                ScrollViewReader { proxy in
                    List {
                        ForEach(Array(lines.enumerated()), id: \.element.id) { idx, line in
                            let isPlayingLine = (idx == playingIndex)
                            let isSelected = (idx == selectedIndex)
                            HStack(spacing: 8) {
                                Button {
                                    selectedIndex = idx
                                    if let t = line.timeMs {
                                        let seekMs = max(0, t - offsetMs)
                                        playback.seek(to: Double(seekMs) / 1000.0)
                                    }
                                } label: {
                                    Text(line.timeMs != nil ? line.formattedTimestamp : "[--:--.--]")
                                        .font(.system(size: 12.5, weight: .medium).monospacedDigit())
                                        .foregroundColor(isPlayingLine ? .white : (isSelected ? PulseTheme.accent : PulseTheme.secondaryText))
                                        .padding(.horizontal, 6)
                                        .padding(.vertical, 4)
                                        .background(isPlayingLine ? PulseTheme.accent : (isSelected ? PulseTheme.accent.opacity(0.18) : Color.white.opacity(0.06)))
                                        .clipShape(RoundedRectangle(cornerRadius: 6))
                                }
                                .buttonStyle(.plain)

                                TextField(strings.lineTextHint, text: Binding(
                                    get: { lines.indices.contains(idx) ? lines[idx].text : "" },
                                    set: { newVal in
                                        if lines.indices.contains(idx), lines[idx].text != newVal {
                                            lines[idx].text = newVal
                                            lines[idx].words = nil
                                        }
                                    }
                                ), onEditingChanged: { editing in
                                    if editing { selectedIndex = idx }
                                })
                                .font(.system(size: 15, weight: .regular))
                                .foregroundColor(.white)
                            }
                            .id(line.id)
                            .listRowBackground(
                                isPlayingLine
                                    ? PulseTheme.accent.opacity(0.16)
                                    : (isSelected ? Color.white.opacity(0.06) : Color.clear)
                            )
                        }
                        .onDelete { offsets in
                            lines.remove(atOffsets: offsets)
                            if lines.isEmpty {
                                lines.append(LyricLine(timeMs: nil, text: ""))
                            }
                            selectedIndex = min(selectedIndex, lines.count - 1)
                        }
                    }
                    .listStyle(.plain)
                    .pulseHideScrollContentBackground()
                    .onChange(of: playingIndex) { newIdx in
                        guard playback.isPlaying, let idx = newIdx, lines.indices.contains(idx) else { return }
                        proxy.scrollTo(lines[idx].id, anchor: .center)
                    }
                }

                // Bottom Action Bar: Вставить таймкод + Добавить строку
                HStack(spacing: 12) {
                    Button {
                        lines.append(LyricLine(timeMs: nil, text: ""))
                        selectedIndex = lines.count - 1
                    } label: {
                        Image(systemName: "plus")
                            .font(.system(size: 17, weight: .semibold))
                            .foregroundColor(.white)
                            .frame(width: 44, height: 44)
                            .background(PulseTheme.cardSurface)
                            .clipShape(Circle())
                    }

                    Button {
                        stampCurrentTimestamp()
                    } label: {
                        HStack(spacing: 8) {
                            Image(systemName: "clock.badge.checkmark")
                            Text("\(strings.insertTimecode) \(currentTimestampText)")
                                .font(.system(size: 15, weight: .semibold).monospacedDigit())
                        }
                        .foregroundColor(.white)
                        .frame(maxWidth: .infinity)
                        .frame(height: 44)
                        .background(PulseTheme.accent)
                        .clipShape(Capsule())
                    }
                }
                .padding(.horizontal, 16)
                .padding(.vertical, 12)
                .background(Color(white: 0.10))
            }
            .background(PulseTheme.background(oled: oledModeEnabled).ignoresSafeArea())
            .navigationTitle(strings.lrcEditor)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(strings.cancel) { dismiss() }
                }
                ToolbarItem(placement: .navigationBarTrailing) {
                    Button {
                        isImporterPresented = true
                    } label: {
                        Image(systemName: "doc.badge.plus")
                    }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(strings.save) {
                        lyricsManager.saveLrc(lines: lines, for: track)
                        dismiss()
                    }
                    .font(.body.weight(.semibold))
                    .foregroundColor(PulseTheme.accent)
                }
            }
            .fileImporter(
                isPresented: $isImporterPresented,
                allowedContentTypes: [UTType(filenameExtension: "lrc") ?? .plainText],
                allowsMultipleSelection: false
            ) { result in
                if case .success(let urls) = result, let url = urls.first {
                    let accessed = url.startAccessingSecurityScopedResource()
                    defer { if accessed { url.stopAccessingSecurityScopedResource() } }
                    if let content = try? String(contentsOf: url, encoding: .utf8) {
                        let parsed = lyricsManager.parseLrcWithCoreDSP(content)
                        if !parsed.isEmpty {
                            lines = parsed
                            selectedIndex = 0
                        }
                    }
                }
            }
            .onAppear {
                lines = lyricsManager.currentLinesForEditing()
                selectedIndex = 0
            }
        }
    }

    private func stampCurrentTimestamp() {
        guard lines.indices.contains(selectedIndex) else { return }
        let ms = max(0, Int(max(0, progress.currentTime) * 1000.0) - currentLatencyMs)
        if let oldMs = lines[selectedIndex].timeMs, let words = lines[selectedIndex].words {
            let delta = ms - oldMs
            lines[selectedIndex].words = words.map { w in
                LyricWord(timeMs: max(0, w.timeMs + delta), text: w.text)
            }
        }
        lines[selectedIndex].timeMs = ms
        if selectedIndex + 1 < lines.count {
            selectedIndex += 1
        }
    }
}
