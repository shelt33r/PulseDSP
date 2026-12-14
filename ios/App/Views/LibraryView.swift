import SwiftUI

struct LibraryView: View {
    @EnvironmentObject private var library: LibraryManager
    @EnvironmentObject private var playback: PlaybackController

    let onOpenLrcEditor: (Track) -> Void
    let onOpenDSP: () -> Void

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 18) {
                    Text("Медиатека")
                        .font(.system(size: 32, weight: .bold))
                        .foregroundColor(.white)
                        .padding(.top, 8)

                    VStack(spacing: 0) {
                        NavigationLink {
                            OnThisDeviceView(
                                title: "На этом устройстве",
                                tracks: library.tracks,
                                showSortPicker: true,
                                onOpenLrcEditor: onOpenLrcEditor,
                                onOpenDSP: onOpenDSP
                            )
                        } label: {
                            LibraryCategoryRow(
                                icon: "iphone",
                                title: "На этом устройстве",
                                countText: "\(library.tracks.count)"
                            )
                        }

                        Divider().background(Color.white.opacity(0.08)).padding(.leading, 48)

                        NavigationLink {
                            OnThisDeviceView(
                                title: "Избранное",
                                tracks: library.favoriteTracks,
                                showSortPicker: false,
                                onOpenLrcEditor: onOpenLrcEditor,
                                onOpenDSP: onOpenDSP
                            )
                        } label: {
                            LibraryCategoryRow(
                                icon: "heart.fill",
                                title: "Избранное",
                                countText: "\(library.favoriteTracks.count)"
                            )
                        }

                        Divider().background(Color.white.opacity(0.08)).padding(.leading, 48)

                        Button {
                            library.openInFilesApp()
                        } label: {
                            LibraryCategoryRow(
                                icon: "folder",
                                title: "Открыть папку в «Файлах»",
                                countText: nil
                            )
                        }
                    }
                    .background(PulseTheme.cardSurface)
                    .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))

                    if !library.tracks.isEmpty {
                        HStack {
                            Text("Треки")
                                .font(.system(size: 20, weight: .bold))
                                .foregroundColor(.white)
                            Spacer()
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
                                HStack(spacing: 4) {
                                    Image(systemName: "arrow.up.arrow.down")
                                    Text(library.sortOrder.displayTitle)
                                }
                                .font(.system(size: 13, weight: .medium))
                                .foregroundColor(PulseTheme.accent)
                            }
                        }
                        .padding(.top, 4)

                        LazyVStack(spacing: 0) {
                            ForEach(library.tracks) { track in
                                TrackRowView(
                                    track: track,
                                    onTap: { playback.playTrack(track, in: library.tracks) },
                                    onEditLyrics: { onOpenLrcEditor(track) },
                                    onOpenDSP: onOpenDSP
                                )
                                Divider().background(Color.white.opacity(0.07)).padding(.leading, 62)
                            }
                        }
                    }
                }
                .padding(.horizontal, 16)
                .padding(.bottom, playback.currentTrack != nil ? 150 : 95)
            }
            .background(PulseTheme.background.ignoresSafeArea())
            .toolbar(.hidden, for: .navigationBar)
        }
    }
}

private struct LibraryCategoryRow: View {
    let icon: String
    let title: String
    let countText: String?

    var body: some View {
        HStack(spacing: 14) {
            Image(systemName: icon)
                .font(.system(size: 18, weight: .medium))
                .foregroundColor(PulseTheme.accent)
                .frame(width: 26)

            Text(title)
                .font(.system(size: 17, weight: .medium))
                .foregroundColor(.white)

            Spacer()

            if let countText = countText {
                Text(countText)
                    .font(.system(size: 14, weight: .medium).monospacedDigit())
                    .foregroundColor(PulseTheme.secondaryText)
            }

            Image(systemName: "chevron.right")
                .font(.system(size: 13, weight: .semibold))
                .foregroundColor(PulseTheme.tertiaryText)
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 14)
    }
}
