import SwiftUI

struct SearchView: View {
    @EnvironmentObject private var library: LibraryManager
    @EnvironmentObject private var playback: PlaybackController

    @State private var query: String = ""

    let onOpenLrcEditor: (Track) -> Void
    let onOpenDSP: () -> Void

    private var filteredTracks: [Track] {
        let trimmed = query.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return library.tracks }
        return library.tracks.filter {
            $0.title.localizedCaseInsensitiveContains(trimmed) ||
            $0.artist.localizedCaseInsensitiveContains(trimmed) ||
            $0.album.localizedCaseInsensitiveContains(trimmed) ||
            $0.fileName.localizedCaseInsensitiveContains(trimmed)
        }
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text("Поиск")
                .font(.system(size: 32, weight: .bold))
                .foregroundColor(.white)
                .padding(.top, 8)
                .padding(.horizontal, 16)

            HStack(spacing: 10) {
                Image(systemName: "magnifyingglass")
                    .foregroundColor(PulseTheme.secondaryText)
                TextField("Треки, исполнители, альбомы", text: $query)
                    .foregroundColor(.white)
                    .autocorrectionDisabled()
                if !query.isEmpty {
                    Button {
                        query = ""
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
            .padding(.horizontal, 16)

            ScrollView {
                LazyVStack(spacing: 0) {
                    ForEach(filteredTracks) { track in
                        TrackRowView(
                            track: track,
                            onTap: { playback.playTrack(track, in: filteredTracks) },
                            onEditLyrics: { onOpenLrcEditor(track) },
                            onOpenDSP: onOpenDSP
                        )
                        Divider().background(Color.white.opacity(0.07)).padding(.leading, 62)
                    }
                }
                .padding(.horizontal, 16)
                .padding(.bottom, playback.currentTrack != nil ? 150 : 95)
            }
        }
        .background(PulseTheme.background.ignoresSafeArea())
    }
}
