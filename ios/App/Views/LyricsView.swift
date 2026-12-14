import SwiftUI

struct LyricsView: View {
    @EnvironmentObject private var playback: PlaybackController
    @EnvironmentObject private var lyricsManager: LyricsManager

    let onOpenEditor: () -> Void
    let onRetrySearch: () -> Void

    var body: some View {
        Group {
            switch lyricsManager.state {
            case .idle:
                emptyLyricsView(message: "Нет активного трека")
            case .loading:
                VStack(spacing: 12) {
                    ProgressView()
                        .tint(.white)
                    Text("Поиск текста песни...")
                        .font(.system(size: 15, weight: .medium))
                        .foregroundColor(.white.opacity(0.7))
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            case .synced(let lines):
                SyncedLyricsScrollView(lines: lines)
            case .plain(let text):
                ScrollView {
                    Text(text)
                        .font(.system(size: 20, weight: .semibold))
                        .foregroundColor(.white.opacity(0.9))
                        .multilineTextAlignment(.center)
                        .lineSpacing(8)
                        .padding(.horizontal, 24)
                        .padding(.vertical, 32)
                        .frame(maxWidth: .infinity)
                }
            case .notFound:
                emptyLyricsView(message: "Текст песни не найден")
            }
        }
    }

    private func emptyLyricsView(message: String) -> some View {
        VStack(spacing: 14) {
            Image(systemName: "quote.bubble")
                .font(.system(size: 38, weight: .light))
                .foregroundColor(.white.opacity(0.5))
            Text(message)
                .font(.system(size: 17, weight: .semibold))
                .foregroundColor(.white.opacity(0.85))
            HStack(spacing: 12) {
                Button {
                    onRetrySearch()
                } label: {
                    Text("Повторить поиск")
                        .font(.system(size: 14, weight: .semibold))
                        .foregroundColor(.white)
                        .padding(.horizontal, 14)
                        .padding(.vertical, 9)
                        .background(Color.white.opacity(0.16))
                        .clipShape(Capsule())
                }
                Button {
                    onOpenEditor()
                } label: {
                    Text("Редактор .lrc")
                        .font(.system(size: 14, weight: .semibold))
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

private struct SyncedLyricsScrollView: View {
    @EnvironmentObject private var playback: PlaybackController
    let lines: [LyricLine]

    @State private var activeLineIndex: Int? = nil
    @State private var userScrollPauseUntil: Date = .distantPast

    var body: some View {
        ScrollViewReader { proxy in
            ScrollView(showsIndicators: false) {
                LazyVStack(alignment: .leading, spacing: 22) {
                    Spacer(minLength: 44)

                    ForEach(Array(lines.enumerated()), id: \.element.id) { index, line in
                        let isActive = (index == activeLineIndex)
                        let distance = activeLineIndex.map { abs(index - $0) } ?? 2
                        let targetOpacity: Double = isActive ? 1.0 : (distance == 1 ? 0.45 : 0.25)
                        let targetScale: CGFloat = isActive ? 1.0 : 0.93

                        Text(line.text.isEmpty ? "•••" : line.text)
                            .font(.system(size: 25, weight: .bold))
                            .foregroundColor(.white.opacity(targetOpacity))
                            .multilineTextAlignment(.leading)
                            .lineSpacing(4)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .scaleEffect(targetScale, anchor: .leading)
                            .padding(.horizontal, 24)
                            .id(line.id)
                            .contentShape(Rectangle())
                            .onTapGesture {
                                if let sec = line.timeSeconds {
                                    userScrollPauseUntil = .distantPast
                                    playback.seek(to: sec)
                                    withAnimation(.spring(response: 0.38, dampingFraction: 0.82)) {
                                        activeLineIndex = index
                                    }
                                }
                            }
                    }

                    Spacer(minLength: 100)
                }
            }
            .mask(
                LinearGradient(
                    stops: [
                        .init(color: .clear, location: 0.0),
                        .init(color: .black, location: 0.09),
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
                    }
            )
            .onAppear {
                updateActiveLine(animated: false)
            }
            .onChange(of: playback.currentTime) { _ in
                updateActiveLine(animated: true)
            }
            .onChange(of: lines) { _ in
                activeLineIndex = nil
                updateActiveLine(animated: false)
            }
            .onChange(of: activeLineIndex) { newIdx in
                guard Date() >= userScrollPauseUntil,
                      let idx = newIdx,
                      lines.indices.contains(idx) else { return }
                withAnimation(.spring(response: 0.38, dampingFraction: 0.82)) {
                    proxy.scrollTo(lines[idx].id, anchor: UnitPoint(x: 0.5, y: 0.30))
                }
            }
        }
    }

    private func updateActiveLine(animated: Bool) {
        let currentMs = Int(playback.currentTime * 1000.0)
        let next = Self.findActiveLyricIndex(lines: lines, currentMs: currentMs)
        guard next != activeLineIndex else { return }
        if animated {
            withAnimation(.spring(response: 0.38, dampingFraction: 0.82)) {
                activeLineIndex = next
            }
        } else {
            activeLineIndex = next
        }
    }

    private static func findActiveLyricIndex(lines: [LyricLine], currentMs: Int) -> Int? {
        guard !lines.isEmpty else { return nil }
        var low = 0
        var high = lines.count - 1
        var best: Int? = nil

        while low <= high {
            let mid = (low + high) >> 1
            if let t = lines[mid].timeMs {
                if t <= currentMs {
                    best = mid
                    low = mid + 1
                } else {
                    high = mid - 1
                }
            } else {
                low = mid + 1
            }
        }
        return best
    }
}
