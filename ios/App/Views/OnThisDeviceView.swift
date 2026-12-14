import SwiftUI

struct OnThisDeviceView: View {
    @Environment(\.dismiss) private var dismiss
    @EnvironmentObject private var library: LibraryManager
    @EnvironmentObject private var playback: PlaybackController

    let title: String
    let tracks: [Track]
    let showSortPicker: Bool
    let onOpenLrcEditor: (Track) -> Void
    let onOpenDSP: () -> Void

    private var summaryText: String {
        let totalSec = Int(tracks.reduce(0) { $0 + $1.duration })
        let hours = totalSec / 3600
        let mins = (totalSec % 3600) / 60
        if hours > 0 {
            return "\(tracks.count) песен · \(hours) ч \(mins) мин"
        }
        return "\(tracks.count) песен · \(mins) мин"
    }

    var body: some View {
        ZStack(alignment: .top) {
            PulseTheme.background.ignoresSafeArea()

            ScrollView {
                VStack(spacing: 16) {
                    // Header artwork
                    ArtworkImageView(track: tracks.first, cornerRadius: 14, size: 190)
                        .shadow(color: .black.opacity(0.5), radius: 18, y: 8)
                        .padding(.top, 56)

                    VStack(spacing: 4) {
                        Text(title)
                            .font(.system(size: 22, weight: .bold))
                            .foregroundColor(.white)
                        Text(summaryText)
                            .font(.system(size: 13, weight: .regular).monospacedDigit())
                            .foregroundColor(PulseTheme.secondaryText)
                    }

                    // Play & Shuffle pill buttons (Screenshot 3)
                    HStack(spacing: 12) {
                        Button {
                            if let first = tracks.first {
                                playback.playTrack(first, in: tracks, startShuffled: false)
                            }
                        } label: {
                            HStack(spacing: 8) {
                                Image(systemName: "play.fill")
                                    .font(.system(size: 15))
                                Text("Воспроизвести")
                                    .font(.system(size: 16, weight: .semibold))
                            }
                            .foregroundColor(PulseTheme.accent)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 12)
                            .background(PulseTheme.cardSurface)
                            .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                        }

                        Button {
                            if let random = tracks.randomElement() {
                                playback.playTrack(random, in: tracks, startShuffled: true)
                            }
                        } label: {
                            HStack(spacing: 8) {
                                Image(systemName: "shuffle")
                                    .font(.system(size: 15))
                                Text("Перемешать")
                                    .font(.system(size: 16, weight: .semibold))
                            }
                            .foregroundColor(PulseTheme.accent)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 12)
                            .background(PulseTheme.cardSurface)
                            .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                        }
                    }
                    .padding(.horizontal, 16)

                    // Track rows
                    LazyVStack(spacing: 0) {
                        ForEach(tracks) { track in
                            TrackRowView(
                                track: track,
                                onTap: { playback.playTrack(track, in: tracks) },
                                onEditLyrics: { onOpenLrcEditor(track) },
                                onOpenDSP: onOpenDSP
                            )
                            Divider().background(Color.white.opacity(0.08)).padding(.leading, 62)
                        }
                    }
                    .padding(.horizontal, 16)
                }
                .padding(.bottom, playback.currentTrack != nil ? 150 : 95)
            }

            // Custom Top Nav Bar
            HStack {
                Button {
                    dismiss()
                } label: {
                    Circle()
                        .fill(Color.white.opacity(0.12))
                        .frame(width: 36, height: 36)
                        .overlay(
                            Image(systemName: "chevron.left")
                                .font(.system(size: 15, weight: .semibold))
                                .foregroundColor(.white)
                        )
                }

                Spacer()

                Text(title)
                    .font(.system(size: 17, weight: .semibold))
                    .foregroundColor(.white)

                Spacer()

                if showSortPicker {
                    Menu {
                        ForEach(TrackSortOrder.allCases) { order in
                            Button {
                                library.sortOrder = order
                            } label: {
                                HStack {
                                    Text(order.displayTitle)
                                    if library.sortOrder == order {
                                        Image(systemName: "checkmark")
                                    }
                                }
                            }
                        }
                    } label: {
                        Circle()
                            .fill(Color.white.opacity(0.12))
                            .frame(width: 36, height: 36)
                            .overlay(
                                Image(systemName: "arrow.up.arrow.down")
                                    .font(.system(size: 14, weight: .semibold))
                                    .foregroundColor(.white)
                            )
                    }
                } else {
                    Color.clear.frame(width: 36, height: 36)
                }
            }
            .padding(.horizontal, 16)
            .padding(.top, 8)
        }
        .toolbar(.hidden, for: .navigationBar)
    }
}
