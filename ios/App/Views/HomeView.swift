import SwiftUI

struct HomeView: View {
    @EnvironmentObject private var library: LibraryManager
    @EnvironmentObject private var playback: PlaybackController

    let onOpenSettings: () -> Void
    let onOpenImport: () -> Void
    let onOpenOnThisDevice: () -> Void
    let onOpenLrcEditor: (Track) -> Void
    let onOpenDSP: () -> Void

    private let twoColumns = [
        GridItem(.flexible(), spacing: 14),
        GridItem(.flexible(), spacing: 14)
    ]

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 24) {
                // Header
                HStack(spacing: 12) {
                    ZStack {
                        RoundedRectangle(cornerRadius: 8, style: .continuous)
                            .fill(
                                LinearGradient(
                                    colors: [Color(red: 40/255, green: 20/255, blue: 60/255), PulseTheme.accent.opacity(0.75)],
                                    startPoint: .topLeading,
                                    endPoint: .bottomTrailing
                                )
                            )
                        Image(systemName: "waveform")
                            .font(.system(size: 16, weight: .bold))
                            .foregroundColor(.white)
                    }
                    .frame(width: 30, height: 30)

                    Text("Главная")
                        .font(.system(size: 30, weight: .bold))
                        .foregroundColor(.white)

                    Spacer()

                    Button {
                        library.rescan()
                    } label: {
                        Image(systemName: "arrow.clockwise")
                            .font(.system(size: 18, weight: .medium))
                            .foregroundColor(PulseTheme.accent)
                            .frame(width: 34, height: 34)
                    }

                    Button {
                        onOpenImport()
                    } label: {
                        Image(systemName: "plus")
                            .font(.system(size: 20, weight: .medium))
                            .foregroundColor(PulseTheme.accent)
                            .frame(width: 34, height: 34)
                    }

                    Button {
                        onOpenSettings()
                    } label: {
                        Image(systemName: "gearshape")
                            .font(.system(size: 18, weight: .medium))
                            .foregroundColor(PulseTheme.accent)
                            .frame(width: 34, height: 34)
                    }
                }
                .padding(.top, 8)

                if library.tracks.isEmpty {
                    EmptyLibraryCard(
                        onImport: onOpenImport,
                        onOpenFiles: { library.openInFilesApp() }
                    )
                } else {
                    // Section: Для вас
                    VStack(alignment: .leading, spacing: 12) {
                        Text("Для вас")
                            .font(.system(size: 21, weight: .bold))
                            .foregroundColor(.white)

                        LazyVGrid(columns: twoColumns, spacing: 14) {
                            let dailyTracks = library.dailyMixTracks
                            ForYouCollageCard(
                                title: "Ваши дни",
                                subtitle: "Что вы слушаете чаще · \(library.totalPlayCount) прослушиваний",
                                tracks: dailyTracks
                            ) {
                                if let first = dailyTracks.first {
                                    playback.playTrack(first, in: dailyTracks)
                                }
                            }

                            if let mix = library.topArtistMix {
                                ForYouCollageCard(
                                    title: "Микс:\n\(mix.artist)",
                                    subtitle: "Вокруг: \(mix.artist) · \(mix.totalPlays) прослушиваний",
                                    tracks: mix.tracks
                                ) {
                                    if let first = mix.tracks.first {
                                        playback.playTrack(first, in: mix.tracks)
                                    }
                                }
                            } else {
                                ForYouCollageCard(
                                    title: "Случайный микс",
                                    subtitle: "\(library.tracks.count) треков на устройстве",
                                    tracks: library.tracks
                                ) {
                                    if let first = library.tracks.randomElement() {
                                        playback.playTrack(first, in: library.tracks, startShuffled: true)
                                    }
                                }
                            }
                        }
                    }

                    // Section: Недавно добавленные
                    VStack(alignment: .leading, spacing: 12) {
                        HStack {
                            Text("Недавно добавленные")
                                .font(.system(size: 21, weight: .bold))
                                .foregroundColor(.white)
                            Spacer()
                            Button {
                                onOpenOnThisDevice()
                            } label: {
                                HStack(spacing: 4) {
                                    Text("Показать все")
                                    Image(systemName: "chevron.right")
                                        .font(.system(size: 12, weight: .semibold))
                                }
                                .font(.system(size: 14, weight: .medium))
                                .foregroundColor(PulseTheme.secondaryText)
                            }
                        }

                        LazyVGrid(columns: twoColumns, spacing: 16) {
                            ForEach(library.recentlyAddedTracks.prefix(6)) { track in
                                RecentTrackCard(track: track) {
                                    playback.playTrack(track, in: library.recentlyAddedTracks)
                                }
                            }
                        }
                    }
                }
            }
            .padding(.horizontal, 16)
            .padding(.bottom, playback.currentTrack != nil ? 150 : 95)
        }
    }
}

private struct ForYouCollageCard: View {
    let title: String
    let subtitle: String
    let tracks: [Track]
    let onTap: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            ZStack(alignment: .bottomLeading) {
                // 2x2 Artwork Collage
                VStack(spacing: 0) {
                    HStack(spacing: 0) {
                        ArtworkImageView(track: tracks.indices.contains(0) ? tracks[0] : nil, cornerRadius: 0)
                            .frame(maxWidth: .infinity, maxHeight: .infinity)
                        ArtworkImageView(track: tracks.indices.contains(1) ? tracks[1] : tracks.first, cornerRadius: 0)
                            .frame(maxWidth: .infinity, maxHeight: .infinity)
                    }
                    HStack(spacing: 0) {
                        ArtworkImageView(track: tracks.indices.contains(2) ? tracks[2] : tracks.first, cornerRadius: 0)
                            .frame(maxWidth: .infinity, maxHeight: .infinity)
                        ArtworkImageView(track: tracks.indices.contains(3) ? tracks[3] : tracks.first, cornerRadius: 0)
                            .frame(maxWidth: .infinity, maxHeight: .infinity)
                    }
                }
                .aspectRatio(1.0, contentMode: .fit)
                .overlay(
                    LinearGradient(
                        colors: [.clear, .black.opacity(0.65)],
                        startPoint: .center,
                        endPoint: .bottom
                    )
                )
                .overlay(alignment: .topTrailing) {
                    Circle()
                        .fill(Color.black.opacity(0.55))
                        .frame(width: 28, height: 28)
                        .overlay(
                            Image(systemName: "play.fill")
                                .font(.system(size: 11))
                                .foregroundColor(.white)
                                .offset(x: 1)
                        )
                        .padding(8)
                }
                .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))

                Text(title)
                    .font(.system(size: 18, weight: .bold))
                    .foregroundColor(.white)
                    .lineLimit(2)
                    .padding(12)
            }

            Text(subtitle)
                .font(.system(size: 12.5, weight: .regular))
                .foregroundColor(PulseTheme.secondaryText)
                .lineLimit(2)
        }
        .contentShape(Rectangle())
        .onTapGesture {
            onTap()
        }
    }
}

private struct RecentTrackCard: View {
    let track: Track
    let onTap: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            ZStack(alignment: .bottomTrailing) {
                ArtworkImageView(track: track, cornerRadius: 14)
                    .aspectRatio(1.0, contentMode: .fit)

                Circle()
                    .fill(Color.black.opacity(0.65))
                    .frame(width: 30, height: 30)
                    .overlay(
                        Image(systemName: "play.fill")
                            .font(.system(size: 12))
                            .foregroundColor(.white)
                            .offset(x: 1)
                    )
                    .padding(8)
            }

            Text(track.album != "Неизвестный альбом" ? track.album : track.title)
                .font(.system(size: 14.5, weight: .semibold))
                .foregroundColor(.white)
                .lineLimit(1)

            Text(track.artist)
                .font(.system(size: 13, weight: .regular))
                .foregroundColor(PulseTheme.secondaryText)
                .lineLimit(1)
        }
        .contentShape(Rectangle())
        .onTapGesture {
            onTap()
        }
    }
}

private struct EmptyLibraryCard: View {
    let onImport: () -> Void
    let onOpenFiles: () -> Void

    var body: some View {
        VStack(spacing: 16) {
            Image(systemName: "music.note.list")
                .font(.system(size: 44, weight: .light))
                .foregroundColor(PulseTheme.accent)

            Text("Медиатека пуста")
                .font(.system(size: 20, weight: .bold))
                .foregroundColor(.white)

            Text("Скопируйте MP3, FLAC, M4A, AAC или WAV в папку «На iPhone → PulseDSP» через приложение «Файлы» или импортируйте треки вручную.")
                .font(.system(size: 14))
                .foregroundColor(PulseTheme.secondaryText)
                .multilineTextAlignment(.center)

            HStack(spacing: 12) {
                Button {
                    onImport()
                } label: {
                    Text("Импорт файлов")
                        .font(.system(size: 15, weight: .semibold))
                        .foregroundColor(.white)
                        .padding(.horizontal, 16)
                        .padding(.vertical, 10)
                        .background(PulseTheme.accent)
                        .clipShape(Capsule())
                }

                Button {
                    onOpenFiles()
                } label: {
                    Text("Открыть «Файлы»")
                        .font(.system(size: 15, weight: .semibold))
                        .foregroundColor(PulseTheme.accent)
                        .padding(.horizontal, 16)
                        .padding(.vertical, 10)
                        .background(PulseTheme.cardSurface)
                        .clipShape(Capsule())
                }
            }
        }
        .padding(24)
        .frame(maxWidth: .infinity)
        .background(PulseTheme.cardSurface)
        .clipShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
    }
}
