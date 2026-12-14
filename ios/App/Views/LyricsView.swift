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

    private var activeIndex: Int? {
        let currentMs = Int(playback.currentTime * 1000.0)
        var best: Int? = nil
        for (idx, line) in lines.enumerated() {
            if let ms = line.timeMs, ms <= currentMs {
                best = idx
            }
        }
        return best
    }

    var body: some View {
        ScrollViewReader { proxy in
            ScrollView(showsIndicators: false) {
                LazyVStack(spacing: 20) {
                    Spacer(minLength: 40)

                    ForEach(Array(lines.enumerated()), id: \.element.id) { index, line in
                        let isActive = (index == activeIndex)
                        let distance = activeIndex.map { abs(index - $0) } ?? 3
                        let opacity: Double = isActive ? 1.0 : (distance == 1 ? 0.55 : (distance == 2 ? 0.34 : 0.18))

                        Text(line.text.isEmpty ? "•••" : line.text)
                            .font(.system(size: isActive ? 25 : 21, weight: isActive ? .bold : .semibold))
                            .foregroundColor(.white.opacity(opacity))
                            .multilineTextAlignment(.center)
                            .shadow(color: isActive ? .white.opacity(0.25) : .clear, radius: 8)
                            .padding(.horizontal, 24)
                            .id(line.id)
                            .contentShape(Rectangle())
                            .onTapGesture {
                                if let sec = line.timeSeconds {
                                    playback.seek(to: sec)
                                }
                            }
                            .animation(.easeInOut(duration: 0.22), value: activeIndex)
                    }

                    Spacer(minLength: 60)
                }
            }
            .onChange(of: activeIndex) { newIdx in
                if let idx = newIdx, lines.indices.contains(idx) {
                    withAnimation(.easeInOut(duration: 0.35)) {
                        proxy.scrollTo(lines[idx].id, anchor: .center)
                    }
                }
            }
        }
    }
}
