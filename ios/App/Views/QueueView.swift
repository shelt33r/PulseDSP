import SwiftUI

struct QueueView: View {
    @EnvironmentObject private var playback: PlaybackController

    var body: some View {
        ScrollViewReader { proxy in
            List {
                ForEach(Array(playback.queue.enumerated()), id: \.element.id) { index, track in
                    let isActive = (index == playback.currentIndex)
                    HStack(spacing: 12) {
                        ArtworkImageView(track: track, cornerRadius: 8, size: 46)

                        VStack(alignment: .leading, spacing: 2) {
                            HStack(spacing: 6) {
                                Text(track.title)
                                    .font(.system(size: 16.5, weight: .bold))
                                    .foregroundColor(.white)
                                    .lineLimit(1)
                                if isActive {
                                    Image(systemName: "speaker.wave.2.fill")
                                        .font(.system(size: 12))
                                        .foregroundColor(.white.opacity(0.9))
                                }
                            }
                            Text(track.artist)
                                .font(.system(size: 14, weight: .regular))
                                .foregroundColor(PulseTheme.secondaryText)
                                .lineLimit(1)
                        }

                        Spacer()

                        Image(systemName: "line.3.horizontal")
                            .font(.system(size: 15, weight: .medium))
                            .foregroundColor(.white.opacity(0.45))
                    }
                    .padding(.horizontal, 10)
                    .padding(.vertical, 8)
                    .background(
                        RoundedRectangle(cornerRadius: 14, style: .continuous)
                            .fill(isActive ? Color.white.opacity(0.16) : Color.clear)
                    )
                    .listRowBackground(Color.clear)
                    .listRowSeparator(.hidden)
                    .listRowInsets(EdgeInsets(top: 2, leading: 12, bottom: 2, trailing: 12))
                    .contentShape(Rectangle())
                    .onTapGesture {
                        playback.jumpToQueueIndex(index)
                    }
                    .id(index)
                }
                .onMove { source, destination in
                    playback.moveQueueItems(from: source, to: destination)
                }
            }
            .listStyle(.plain)
            .pulseHideScrollContentBackground()
            .onAppear {
                if playback.queue.indices.contains(playback.currentIndex) {
                    proxy.scrollTo(playback.currentIndex, anchor: .center)
                }
            }
            .onChange(of: playback.currentIndex) { idx in
                if playback.queue.indices.contains(idx) {
                    withAnimation(.easeInOut(duration: 0.25)) {
                        proxy.scrollTo(idx, anchor: .center)
                    }
                }
            }
        }
    }
}
