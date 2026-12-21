import SwiftUI

struct LibraryAlbumsView: View {
    @Environment(\.dismiss) private var dismiss
    @EnvironmentObject private var library: LibraryManager
    @EnvironmentObject private var playback: PlaybackController

    @AppStorage(PulseSettingsKeys.oledModeEnabled) private var oledModeEnabled: Bool = false
    @AppStorage(PulseSettingsKeys.language) private var languageCode: String = AppLanguage.ru.rawValue

    let onSelectAlbum: (AlbumGroup) -> Void

    private var strings: PulseStrings {
        PulseStrings(languageCode)
    }

    var body: some View {
        let albums = library.albumGroups()

        ZStack {
            PulseTheme.background(oled: oledModeEnabled)
                .ignoresSafeArea()

            VStack(spacing: 0) {
                topBar

                ScrollView {
                    VStack(spacing: 14) {
                        if albums.isEmpty {
                            emptyStateView
                        } else {
                            albumListView(albums: albums)
                        }
                    }
                    .padding(.horizontal, 16)
                    .padding(.top, 8)
                    .padding(.bottom, playback.currentTrack != nil ? 154 : 95)
                }
            }
        }
        .toolbar(.hidden, for: .navigationBar)
    }

    @ViewBuilder
    private var emptyStateView: some View {
        VStack(spacing: 12) {
            Image(systemName: "opticaldisc")
                .font(.system(size: 40, weight: .light))
                .foregroundColor(PulseTheme.accent)

            Text(strings.noAlbumsTitle)
                .font(.system(size: 19, weight: .bold))
                .foregroundColor(.white)

            Text(strings.noAlbumsDesc)
                .font(.system(size: 14))
                .foregroundColor(PulseTheme.secondaryText)
                .multilineTextAlignment(.center)
        }
        .padding(24)
        .frame(maxWidth: .infinity)
        .pulseCardStyle(oled: oledModeEnabled, cornerRadius: 18)
    }

    @ViewBuilder
    private func albumListView(albums: [AlbumGroup]) -> some View {
        VStack(spacing: 0) {
            ForEach(Array(albums.enumerated()), id: \.element.id) { index, album in
                if index > 0 {
                    Divider()
                        .background(PulseTheme.dividerColor)
                        .padding(.leading, 76)
                }

                albumRow(for: album)
            }
        }
        .pulseCardStyle(oled: oledModeEnabled, cornerRadius: 16)
    }

    @ViewBuilder
    private func albumRow(for album: AlbumGroup) -> some View {
        let subtitleText: String = {
            if let artist = album.artistDisplay, !artist.isEmpty {
                return "\(artist) · \(strings.tracksCountShort(album.tracks.count))"
            }
            return strings.tracksCountShort(album.tracks.count)
        }()
        Button {
            onSelectAlbum(album)
        } label: {
            HStack(spacing: 12) {
                ArtworkImageView(track: album.coverTrack, cornerRadius: 8, size: 50)

                VStack(alignment: .leading, spacing: 3) {
                    Text(album.title)
                        .font(.system(size: 16, weight: .bold))
                        .foregroundColor(.white)
                        .lineLimit(1)

                    Text(subtitleText)
                        .font(.system(size: 13).monospacedDigit())
                        .foregroundColor(PulseTheme.secondaryText)
                        .lineLimit(1)
                }

                Spacer()

                Image(systemName: "chevron.right")
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundColor(PulseTheme.tertiaryText)
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 10)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    @ViewBuilder
    private var topBar: some View {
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

            Text(strings.albums)
                .font(.system(size: 17, weight: .bold))
                .foregroundColor(.white)

            Spacer()

            Color.clear.frame(width: 36, height: 36)
        }
        .padding(.horizontal, 16)
        .padding(.top, 10)
        .padding(.bottom, 10)
    }
}
