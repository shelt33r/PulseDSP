import SwiftUI

private struct HomePlaylistDestination: Hashable {
    let title: String
    let tracks: [Track]
}

struct HomeView: View {
    @EnvironmentObject private var library: LibraryManager
    @EnvironmentObject private var playback: PlaybackController

    @AppStorage(PulseSettingsKeys.oledModeEnabled) private var oledModeEnabled: Bool = false
    @AppStorage(PulseSettingsKeys.language) private var languageCode: String = AppLanguage.ru.rawValue
    @AppStorage(PulseSettingsKeys.customHomeTitle) private var customHomeTitle: String = ""

    let onOpenSettings: () -> Void
    let onOpenImport: () -> Void
    let onOpenFolderPicker: () -> Void
    let onOpenOnThisDevice: () -> Void
    let onOpenLrcEditor: (Track) -> Void
    let onOpenDSP: () -> Void

    @State private var quickStartTracks: [Track] = []
    @State private var randomMix1: [Track] = []
    @State private var randomMix2: [Track] = []
    @State private var navigationPath: [HomePlaylistDestination] = []

    private let twoColumns = [
        GridItem(.flexible(), spacing: 14),
        GridItem(.flexible(), spacing: 14)
    ]

    private var strings: PulseStrings {
        PulseStrings(languageCode)
    }

    private var headerTitle: String {
        let trimmed = customHomeTitle.trimmingCharacters(in: .whitespacesAndNewlines)
        return trimmed.isEmpty ? strings.tabHome : trimmed
    }

    private var bottomScrollPadding: CGFloat {
        playback.currentTrack != nil ? 154 : 95
    }

    var body: some View {
        NavigationStack(path: $navigationPath) {
            ZStack(alignment: .top) {
                PulseTheme.background(oled: oledModeEnabled)
                    .ignoresSafeArea()

                if !oledModeEnabled {
                    RadialGradient(
                        colors: [
                            PulseTheme.accent.opacity(0.16),
                            PulseTheme.accent.opacity(0.05),
                            PulseTheme.background
                        ],
                        center: .top,
                        startRadius: 10,
                        endRadius: 420
                    )
                    .ignoresSafeArea()
                } else {
                    RadialGradient(
                        colors: [
                            PulseTheme.accent.opacity(0.10),
                            Color.black
                        ],
                        center: .top,
                        startRadius: 10,
                        endRadius: 320
                    )
                    .ignoresSafeArea()
                }

                VStack(spacing: 0) {
                    PulseMainTopBar(
                        title: headerTitle,
                        strings: strings,
                        onRescan: { library.rescan() },
                        onOpenFolderPicker: onOpenFolderPicker,
                        onOpenImportFiles: onOpenImport,
                        onOpenSettings: onOpenSettings
                    )

                    ScrollView {
                        VStack(alignment: .leading, spacing: 22) {
                            if library.isScanning {
                                ScanProgressCardView(
                                    title: strings.scanningProgress,
                                    subtitle: library.scanProgress?.currentFileName,
                                    processedCount: library.scanProgress?.processedCount ?? 0,
                                    totalCount: library.scanProgress?.totalCount ?? 0
                                )
                            }

                            if library.tracks.isEmpty {
                                EmptyLibraryCard(
                                    strings: strings,
                                    oledModeEnabled: oledModeEnabled,
                                    onPickFolder: onOpenFolderPicker,
                                    onImport: onOpenImport,
                                    onOpenFiles: { library.openInFilesApp() }
                                )
                            } else {
                                // 1. Начать слушать / Quick Picks
                                quickStartSection

                                // 2. Для вас / For You (4 cards opening full playlist screen)
                                forYouSection

                                // 3. Любимые исполнители / Top Artists
                                let artists = library.topArtistsList(maxCount: 12)
                                if !artists.isEmpty {
                                    topArtistsSection(artists: artists)
                                }

                                // 4. Недавно добавленные / Recently Added
                                recentlyAddedSection
                            }
                        }
                        .padding(.horizontal, 16)
                        .padding(.top, 16)
                        .padding(.bottom, bottomScrollPadding)
                    }
                }
            }
            .navigationDestination(for: HomePlaylistDestination.self) { dest in
                OnThisDeviceView(
                    title: dest.title,
                    tracks: dest.tracks,
                    showSortPicker: false,
                    onOpenLrcEditor: onOpenLrcEditor,
                    onOpenDSP: onOpenDSP
                )
            }
            .toolbar(.hidden, for: .navigationBar)
        }
        .onAppear {
            if quickStartTracks.isEmpty && !library.tracks.isEmpty {
                refreshCollections()
            }
        }
        .onChange(of: library.tracks.count) { _ in
            refreshCollections()
        }
    }

    private var quickStartSection: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack {
                Text(strings.quickStart)
                    .font(.system(size: 21, weight: .bold))
                    .foregroundColor(.white)
                Spacer()
                Button {
                    quickStartTracks = Array(library.tracks.shuffled().prefix(8))
                } label: {
                    HStack(spacing: 5) {
                        Image(systemName: "shuffle")
                            .font(.system(size: 12, weight: .bold))
                        Text(strings.refresh)
                            .font(.system(size: 12.5, weight: .bold))
                    }
                    .foregroundColor(PulseTheme.accent)
                    .padding(.horizontal, 10)
                    .padding(.vertical, 5)
                    .background(Color.white.opacity(0.08))
                    .clipShape(Capsule())
                }
            }

            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 12) {
                    ForEach(quickStartTracks) { track in
                        QuickStartTrackCard(track: track) {
                            playback.playTrack(track, in: quickStartTracks)
                        }
                    }
                }
            }
        }
    }

    private var forYouSection: some View {
        let dailyTracks = library.dailyMixTracks
        let topArtist = library.topArtistMix
        let mix1 = randomMix1.isEmpty ? library.randomMixTracks(maxTracks: 14) : randomMix1
        let mix2 = randomMix2.isEmpty
            ? library.randomMixTracks(excludeIds: Set(mix1.map(\.id)), maxTracks: 14)
            : randomMix2

        return VStack(alignment: .leading, spacing: 12) {
            Text(strings.forYou)
                .font(.system(size: 21, weight: .bold))
                .foregroundColor(.white)

            LazyVGrid(columns: twoColumns, spacing: 14) {
                ForYouCollageCard(
                    title: strings.yourDays,
                    subtitle: strings.yourDaysSub(library.totalPlayCount),
                    tracks: dailyTracks
                ) {
                    navigationPath.append(HomePlaylistDestination(title: strings.yourDays, tracks: dailyTracks))
                }

                if let mix = topArtist {
                    let cardTitle = "\(strings.mixPrefix)\n\(mix.artist)"
                    let openTitle = "\(strings.mixPrefix) \(mix.artist)"
                    ForYouCollageCard(
                        title: cardTitle,
                        subtitle: strings.mixArtistSub(mix.artist, mix.totalPlays),
                        tracks: mix.tracks
                    ) {
                        navigationPath.append(HomePlaylistDestination(title: openTitle, tracks: mix.tracks))
                    }
                } else {
                    let fallback = library.randomMixTracks(maxTracks: 15)
                    let openTitle = strings.discoveryMix.replacingOccurrences(of: "\n", with: " ")
                    ForYouCollageCard(
                        title: strings.discoveryMix,
                        subtitle: strings.discoveryMixSub(fallback.count),
                        tracks: fallback
                    ) {
                        navigationPath.append(HomePlaylistDestination(title: openTitle, tracks: fallback))
                    }
                }

                let title1 = strings.discoveryMix.replacingOccurrences(of: "\n", with: " ")
                ForYouCollageCard(
                    title: strings.discoveryMix,
                    subtitle: strings.discoveryMixSub(mix1.count),
                    tracks: mix1
                ) {
                    navigationPath.append(HomePlaylistDestination(title: title1, tracks: mix1))
                }

                let title2 = strings.freshMix.replacingOccurrences(of: "\n", with: " ")
                ForYouCollageCard(
                    title: strings.freshMix,
                    subtitle: strings.freshMixSub(mix2.count),
                    tracks: mix2
                ) {
                    navigationPath.append(HomePlaylistDestination(title: title2, tracks: mix2))
                }
            }
        }
    }

    private func topArtistsSection(artists: [ArtistMix]) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(strings.topArtists)
                .font(.system(size: 21, weight: .bold))
                .foregroundColor(.white)

            ScrollView(.horizontal, showsIndicators: false) {
                HStack(alignment: .top, spacing: 14) {
                    ForEach(artists) { artistMix in
                        TopArtistCircleCard(artistMix: artistMix) {
                            navigationPath.append(
                                HomePlaylistDestination(
                                    title: artistMix.artist,
                                    tracks: artistMix.tracks
                                )
                            )
                        }
                    }
                }
            }
        }
    }

    private var recentlyAddedSection: some View {
        let recent = Array(library.recentlyAddedTracks.prefix(6))
        return VStack(alignment: .leading, spacing: 12) {
            HStack {
                Text(strings.recentlyAdded)
                    .font(.system(size: 21, weight: .bold))
                    .foregroundColor(.white)
                Spacer()
                Button {
                    onOpenOnThisDevice()
                } label: {
                    HStack(spacing: 4) {
                        Text(strings.showAll)
                        Image(systemName: "chevron.right")
                            .font(.system(size: 12, weight: .semibold))
                    }
                    .font(.system(size: 14, weight: .medium))
                    .foregroundColor(PulseTheme.secondaryText)
                }
            }

            LazyVGrid(columns: twoColumns, spacing: 16) {
                ForEach(recent) { track in
                    RecentTrackCard(track: track) {
                        playback.playTrack(track, in: recent)
                    }
                }
            }
        }
    }

    private func refreshCollections() {
        quickStartTracks = Array(library.tracks.shuffled().prefix(8))
        let first = library.randomMixTracks(maxTracks: 14)
        randomMix1 = first
        randomMix2 = library.randomMixTracks(excludeIds: Set(first.map(\.id)), maxTracks: 14)
    }
}

private struct TopArtistCircleCard: View {
    let artistMix: ArtistMix
    let onTap: () -> Void

    var body: some View {
        VStack(spacing: 8) {
            ArtworkImageView(
                track: artistMix.avatarTrack ?? artistMix.tracks.first,
                cornerRadius: 46,
                size: 92
            )
            .clipShape(Circle())

            Text(artistMix.artist)
                .font(.system(size: 13, weight: .bold))
                .foregroundColor(.white)
                .multilineTextAlignment(.center)
                .lineLimit(2)
        }
        .frame(width: 96)
        .contentShape(Rectangle())
        .onTapGesture(perform: onTap)
    }
}

private struct QuickStartTrackCard: View {
    let track: Track
    let onTap: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            ZStack(alignment: .bottomTrailing) {
                ArtworkImageView(track: track, cornerRadius: 12, size: 136)

                Circle()
                    .fill(Color.black.opacity(0.65))
                    .frame(width: 26, height: 26)
                    .overlay(
                        Image(systemName: "play.fill")
                            .font(.system(size: 10.5))
                            .foregroundColor(.white)
                            .offset(x: 1)
                    )
                    .padding(7)
            }

            Text(track.title)
                .font(.system(size: 14, weight: .bold))
                .foregroundColor(.white)
                .lineLimit(1)

            Text(track.artist)
                .font(.system(size: 12.5, weight: .regular))
                .foregroundColor(PulseTheme.secondaryText)
                .lineLimit(1)
        }
        .frame(width: 136)
        .contentShape(Rectangle())
        .onTapGesture(perform: onTap)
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
                        colors: [.clear, .black.opacity(0.68)],
                        startPoint: .center,
                        endPoint: .bottom
                    )
                )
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
        .onTapGesture(perform: onTap)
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
                .font(.system(size: 14.5, weight: .bold))
                .foregroundColor(.white)
                .lineLimit(1)

            Text(track.artist)
                .font(.system(size: 13, weight: .regular))
                .foregroundColor(PulseTheme.secondaryText)
                .lineLimit(1)
        }
        .contentShape(Rectangle())
        .onTapGesture(perform: onTap)
    }
}

private struct EmptyLibraryCard: View {
    let strings: PulseStrings
    let oledModeEnabled: Bool
    let onPickFolder: () -> Void
    let onImport: () -> Void
    let onOpenFiles: () -> Void

    var body: some View {
        VStack(spacing: 14) {
            Image(systemName: "music.note.list")
                .font(.system(size: 44, weight: .light))
                .foregroundColor(PulseTheme.accent)

            Text(strings.emptyLibraryTitle)
                .font(.system(size: 20, weight: .bold))
                .foregroundColor(.white)

            Text(strings.emptyLibraryDesc)
                .font(.system(size: 14))
                .foregroundColor(PulseTheme.secondaryText)
                .multilineTextAlignment(.center)

            HStack(spacing: 10) {
                Button(action: onPickFolder) {
                    Text(strings.addFolderAction)
                        .font(.system(size: 14.5, weight: .bold))
                        .foregroundColor(.white)
                        .padding(.horizontal, 14)
                        .padding(.vertical, 10)
                        .background(PulseTheme.accent)
                        .clipShape(Capsule())
                }

                Button(action: onImport) {
                    Text(strings.importFile)
                        .font(.system(size: 14.5, weight: .bold))
                        .foregroundColor(PulseTheme.accent)
                        .padding(.horizontal, 14)
                        .padding(.vertical, 10)
                        .background(PulseTheme.elevatedSurface(oled: oledModeEnabled))
                        .clipShape(Capsule())
                }
            }

            Button(action: onOpenFiles) {
                Text(strings.openInFiles)
                    .font(.system(size: 13.5, weight: .medium))
                    .foregroundColor(PulseTheme.secondaryText)
            }
        }
        .padding(24)
        .frame(maxWidth: .infinity)
        .pulseCardStyle(oled: oledModeEnabled, cornerRadius: 18)
    }
}
