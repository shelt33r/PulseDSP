import SwiftUI

struct LibraryView: View {
    @EnvironmentObject private var library: LibraryManager
    @EnvironmentObject private var playback: PlaybackController

    let onOpenFolderPicker: () -> Void
    let onOpenLrcEditor: (Track) -> Void
    let onOpenDSP: () -> Void

    @State private var searchQuery: String = ""

    private var trimmedQuery: String {
        searchQuery.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private var displayedTracks: [Track] {
        guard !trimmedQuery.isEmpty else { return library.tracks }
        return library.tracks.filter {
            $0.title.localizedCaseInsensitiveContains(trimmedQuery) ||
            $0.artist.localizedCaseInsensitiveContains(trimmedQuery) ||
            $0.album.localizedCaseInsensitiveContains(trimmedQuery) ||
            $0.fileName.localizedCaseInsensitiveContains(trimmedQuery)
        }
    }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    Text("Медиатека")
                        .font(.system(size: 32, weight: .bold))
                        .foregroundColor(.white)
                        .padding(.top, 8)

                    // Embedded Search Bar
                    HStack(spacing: 10) {
                        Image(systemName: "magnifyingglass")
                            .foregroundColor(PulseTheme.secondaryText)
                        TextField("Поиск по трекам, артистам, альбомам", text: $searchQuery)
                            .foregroundColor(.white)
                            .autocorrectionDisabled()
                        if !searchQuery.isEmpty {
                            Button {
                                searchQuery = ""
                            } label: {
                                Image(systemName: "xmark.circle.fill")
                                    .foregroundColor(PulseTheme.secondaryText)
                            }
                        }
                    }
                    .padding(.horizontal, 12)
                    .padding(.vertical, 10)
                    .background(PulseTheme.cardSurface)
                    .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))

                    if trimmedQuery.isEmpty {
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
                                onOpenFolderPicker()
                            } label: {
                                LibraryCategoryRow(
                                    icon: "folder.badge.plus",
                                    title: "Импортировать папку в PulseDSP",
                                    countText: nil
                                )
                            }
                        }
                        .background(PulseTheme.cardSurface)
                        .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
                    }

                    if !displayedTracks.isEmpty {
                        HStack {
                            Text(trimmedQuery.isEmpty ? "Треки" : "Найдено: \(displayedTracks.count)")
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
                            ForEach(displayedTracks) { track in
                                TrackRowView(
                                    track: track,
                                    onTap: { playback.playTrack(track, in: displayedTracks) },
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
